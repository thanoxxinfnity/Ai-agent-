package com.aura.agent.agent

import com.aura.agent.App
import com.aura.agent.data.Attachment
import com.aura.agent.data.ImageFiles
import com.aura.agent.data.Previewable
import com.aura.agent.data.SandboxConn
import com.aura.agent.net.CloudClient
import com.aura.agent.net.SandboxAddress
import com.aura.agent.net.ToolDef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.*
import java.io.File

/**
 * The 3D studio (Settings > Headless Blender & Godot Studio): the user's own machine with Blender and Godot running headless. The AI
 * sculpts and exports models there (Blender's Python, .glb out), builds scenes and scripts and exports APKs (Godot), and gives the
 * user the files in the chat. Any address works (Zauric's server behind a tunnel, a web terminal, the same machine as the sandbox);
 * a username and password are optional (HTTP Basic). In safe mode Blender and Godot never run at the same time there, so a
 * machine with 8 GB of memory is not asked to do two heavy things at once; the setup also installs them one after the other.
 */
class StudioHub(private val app: App) {
    enum class Conn { NONE, CHECKING, CONNECTED, DISCONNECTED }

    /** what the studio machine has: versions are null when the tool is not installed there */
    data class Info(val blender: String?, val godot: String?, val apk: Boolean, val ramMb: Int?, val disk: String?)

    private val _conn = MutableStateFlow(Conn.NONE)
    val conn: StateFlow<Conn> = _conn.asStateFlow()
    private val _info = MutableStateFlow<Info?>(null)
    val info: StateFlow<Info?> = _info.asStateFlow()
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem.asStateFlow()
    private val _log = MutableStateFlow("")
    /** what the setup printed so far (the last lines) */
    val log: StateFlow<String> = _log.asStateFlow()
    private val _settingUp = MutableStateFlow(false)
    val settingUp: StateFlow<Boolean> = _settingUp.asStateFlow()
    private val _note = MutableStateFlow("")
    /** how the last setup ended, for Settings (the setup goes on when Settings is closed) */
    val note: StateFlow<String> = _note.asStateFlow()

    /** the setup in the background: it is not stopped by leaving Settings */
    fun startSetup() {
        if (_settingUp.value) return
        _note.value = ""
        app.background { _note.value = setup(app.extras.studioApk.value) }
    }

    /**
     * Looks for newer Blender and Godot releases on a saved studio, at most once a day, and installs them there. Only what is already
     * installed is updated; a studio that is busy or does not answer is asked again the next time the app starts. Returns what happened,
     * or null when there was nothing to do.
     */
    suspend fun autoUpdate(now: Long = System.currentTimeMillis()): String? {
        val m = machine() ?: return null
        if (!app.extras.studioUpdate.value || _settingUp.value || now - app.extras.studioLooked(m.url) in 0 until DAY) return null
        val script = SETUP_SCRIPT?.invoke() ?: return null
        val c = client() ?: return null
        _settingUp.value = true
        try {
            if (c.healthProblem() != null) return null
            c.upload("~/.aura/studio_setup.sh", script.toByteArray())
            val r = c.execStream("bash ~/.aura/studio_setup.sh update 2>&1", 3600, null, emptyMap()) { }
            val all = r.stdout + r.stderr
            if (r.exit != 0) return null
            app.extras.setStudioLooked(m.url, now)
            parse(all)?.let { _info.value = it }
            val done = updated(all)
            if (done.isNotBlank()) _note.value = "Updated by itself: $done."
            return done.ifBlank { "Everything is up to date." }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (_: Exception) { return null
        } finally { _settingUp.value = false }
    }

    fun machine(): SandboxConn? = app.extras.studio()
    fun configured() = machine() != null

    /** the studio's own client: the user's keys are not sent there (it may be another machine than the sandbox) */
    fun client(): CloudClient? = machine()?.let { m -> CloudClient(m.url, "", m.auth()) { emptyMap() } }

    /** the tools the AI gets while a studio is set */
    fun defs(): List<ToolDef> = if (configured()) DEFS else emptyList()

    /**
     * Where the studio is, for a task that runs on [sandbox] (sandbox mode): the sandbox drives the studio itself, so Blender and
     * Godot go on working when the phone loses its network. Its address and login, safe mode, whether it is the sandbox's own machine
     * (same address), and the relay a web terminal needs. The phone runs a studio tool only when the sandbox cannot reach the studio.
     */
    fun forSandbox(sandbox: SandboxConn?): JsonObject? {
        val m = machine() ?: return null
        val a = SandboxAddress.parse(m.url)
        if (a.base.isBlank()) return null
        val login = m.auth() ?: a.basic
        val same = sandbox != null && SandboxAddress.parse(sandbox.url).base.trimEnd('/').equals(a.base.trimEnd('/'), ignoreCase = true)
        return buildJsonObject {
            put("base", a.base)
            login?.let { (u, p) -> put("auth", okhttp3.Credentials.basic(u, p)) }
            a.token?.let { put("token", it) }
            put("safe", app.extras.studioSafe.value)
            put("same", same)
            com.aura.agent.net.TermBridges.relayScript?.invoke()?.let { put("relay", it) }
            // the studio's own commands (aura-apk), put in ~/aura-studio/bin by whoever drives the studio
            helpers().takeIf { it.isNotEmpty() }?.let { h -> put("helpers", buildJsonObject { h.forEach { (k, v) -> put(k, v) } }) }
        }
    }

    /** the helpers were put on this studio (its address and their text) in this run of the app */
    @Volatile private var helpersOn: String? = null

    /** puts this app's game commands on the studio, when it answers */
    suspend fun syncHelpers() {
        val c = client() ?: return
        try { if (c.healthProblem() == null) ensureHelpers(c) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
    }

    private suspend fun ensureHelpers(c: CloudClient) {
        val h = helpers().ifEmpty { return }
        val key = (machine()?.url ?: "") + "|" + h.values.sumOf { it.hashCode().toLong() }
        if (helpersOn == key) return
        h.forEach { (name, text) -> c.upload("~/aura-studio/bin/$name", text.toByteArray()) }
        helpersOn = key
    }

    /** Connects and reads what is installed there. The result is also kept for the badge in Settings. */
    suspend fun check(): Conn {
        val c = client() ?: run { _conn.value = Conn.NONE; _info.value = null; _problem.value = null; return Conn.NONE }
        _conn.value = Conn.CHECKING; _problem.value = null
        val why = try { c.healthProblem() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { e.message ?: "it did not answer" }
        if (why != null) { _conn.value = Conn.DISCONNECTED; _problem.value = why; return Conn.DISCONNECTED }
        _conn.value = Conn.CONNECTED
        try {
            val r = c.exec(STATUS_CMD, 90, withKeys = false)
            _info.value = parse(r.stdout)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { _problem.value = "Connected, but the tools could not be checked: ${e.message}" }
        return _conn.value
    }

    /**
     * Auto-setup: installs or checks Blender, then Godot, then (with [apk]) the APK export kit, one after the other, and shows what
     * the machine prints while it works. Returns the last line for the user.
     */
    suspend fun setup(apk: Boolean, godotVersion: String = "latest"): String {
        val c = client() ?: return "Save the studio address first."
        if (_settingUp.value) return "The setup is already running."
        val script = SETUP_SCRIPT?.invoke() ?: return "The setup script is missing from the app."
        _settingUp.value = true; _log.value = ""
        try {
            if (c.healthProblem()?.let { _problem.value = it; _conn.value = Conn.DISCONNECTED; it } != null) return "Your studio did not answer: ${_problem.value}"
            _conn.value = Conn.CONNECTED
            c.upload("~/.aura/studio_setup.sh", script.toByteArray())
            val ver = godotVersion.trim().ifBlank { "latest" }.replace(Regex("[^A-Za-z0-9._-]"), "")
            val r = c.execStream("APK=${if (apk) 1 else 0} UPDATE=${if (app.extras.studioUpdate.value) 1 else 0} GODOT_VERSION=$ver bash ~/.aura/studio_setup.sh all 2>&1", 3600, null, emptyMap()) { chunk ->
                _log.value = (_log.value + chunk).takeLast(6000)
            }
            val all = r.stdout + r.stderr
            if (_log.value.isBlank()) _log.value = all.takeLast(6000)
            parse(all)?.let { _info.value = it }
            val failed = all.lines().filter { it.contains("FAILED:") }.map { it.substringAfter("FAILED:").trim() }
            return when {
                failed.isNotEmpty() -> "Setup finished with problems: " + failed.joinToString(" ")
                r.exit != 0 -> "Setup stopped (exit ${r.exit}). See the log above."
                else -> "Setup finished: " + summary(_info.value) + updated(all).let { if (it.isBlank()) "" else " Updated: $it." }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { return "Setup could not run: ${e.message}"
        } finally { _settingUp.value = false }
    }

    fun forget() { _conn.value = Conn.NONE; _info.value = null; _problem.value = null; _log.value = ""; _note.value = "" }

    /**
     * Runs one of the studio tools for the AI. [give] receives a file to show in the chat; [emit] the live output. Returns the text the
     * AI reads and whether it is an error.
     */
    suspend fun run(name: String, a: JsonObject, emit: (String) -> Unit = {}, give: (Attachment) -> Unit = {}): Pair<String, Boolean> {
        val c = client() ?: return "ERROR: no 3D studio is connected. The user adds one in Settings > Headless Blender & Godot Studio." to true
        fun s(k: String) = (a[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val timeout = ((a["timeout_seconds"] as? JsonPrimitive)?.intOrNull ?: 900).coerceIn(10, 3600)
        val safe = app.extras.studioSafe.value
        if (name == "studio_shell" || name == "studio_godot") {
            try { ensureHelpers(c) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
        }
        // one heavy tool at a time on the machine (Blender and Godot are never run together) when safe mode is on
        fun locked(cmd: String) = if (safe) "if command -v flock >/dev/null 2>&1; then flock -w 3600 \"\$S/.run.lock\" $cmd; else $cmd; fi" else cmd
        return try {
            when (name) {
                "studio_blender" -> {
                    val script = (a["script"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    if (script.isBlank()) return "ERROR: script required (Blender Python using bpy)." to true
                    val file = "~/aura-studio/work/blender-${System.currentTimeMillis()}.py"
                    c.upload(file, script.toByteArray())
                    val r = c.execStream(PRE + locked("blender -b --factory-startup -noaudio --python-exit-code 1 --python $file") + " 2>&1", timeout, null, emptyMap()) { emit(it) }
                    finish(c, r.exit, clean(r.stdout + r.stderr), s("output"), give)
                }
                "studio_godot" -> {
                    val args = s("args")
                    if (args.isBlank()) return "ERROR: args required, for example: --path ~/aura-studio/projects/mygame --export-debug \"Android\" ~/aura-studio/out/mygame.apk" to true
                    val project = s("project").replace(Regex("[^A-Za-z0-9._-]"), "")
                    val path = if (project.isNotBlank() && "--path" !in args) " --path \"\$S/projects/$project\"" else ""
                    val cmd = PRE + locked("godot --headless$path ${guard(args)}") + " 2>&1"
                    var r = c.execStream(cmd, timeout, null, emptyMap()) { emit(it) }
                    // each Godot version wants its own Android build tools: what it asks for is added once, then the export runs again
                    val missing = sdkPackages(r.stdout + r.stderr)
                    if (r.exit != 0 && missing.isNotEmpty()) {
                        emit("\nAdding the Android SDK packages this Godot asks for: ${missing.joinToString(", ")}...\n")
                        c.execStream(PRE + "JAVA_HOME=\"\$S/jdk17\" \"\$S/android-sdk/cmdline-tools/latest/bin/sdkmanager\" --sdk_root=\"\$S/android-sdk\" " +
                            missing.joinToString(" ") { "'$it'" } + " 2>&1 | tail -5", 1800, null, emptyMap()) { emit(it) }
                        r = c.execStream(cmd, timeout, null, emptyMap()) { emit(it) }
                    }
                    val out = clean(r.stdout + r.stderr)
                    // Godot exits with 0 after a script error: the run did not do its job all the same
                    if (r.exit == 0 && scriptErrors(out)) return "exit 0, but with script errors\n$out\n\n$SCRIPT_NOTE" to true
                    finish(c, r.exit, out, s("output"), give)
                }
                "studio_shell" -> {
                    val cmd = (a["command"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    if (cmd.isBlank()) return "ERROR: command required" to true
                    val file = "~/aura-studio/work/shell-${System.currentTimeMillis()}.sh"
                    c.upload(file, cmd.toByteArray())
                    val r = c.execStream("${PRE}bash $file 2>&1", timeout, null, emptyMap()) { emit(it) }
                    finish(c, r.exit, clean(r.stdout + r.stderr), s("output"), give)
                }
                "studio_send_file" -> {
                    val path = s("path").ifBlank { return "ERROR: path required" to true }
                    fetch(c, path, give)
                }
                else -> "ERROR: unknown studio tool $name" to true
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { "ERROR: the studio could not be used: ${e.message}" to true }
    }

    private suspend fun finish(c: CloudClient, exit: Int, out: String, output: String, give: (Attachment) -> Unit): Pair<String, Boolean> {
        val head = "exit $exit\n" + out.ifBlank { "(no output)" }
        if (exit != 0 || output.isBlank()) return head to (exit != 0)
        val (sent, err) = fetch(c, output, give)
        return "$head\n\n$sent" to err
    }

    /** a file on the studio machine becomes a card in the chat (Download, Share, Preview where the app can show it) */
    private suspend fun fetch(c: CloudClient, path: String, give: (Attachment) -> Unit): Pair<String, Boolean> {
        val name = ImageFiles.safeName(path.substringAfterLast('/').ifBlank { "file" })
        val dir = File(app.filesDir, "generated").also { it.mkdirs() }
        var dest = File(dir, name); var i = 2
        val stem = name.substringBeforeLast('.', name); val ext = if ('.' in name) "." + name.substringAfterLast('.') else ""
        while (dest.exists()) { dest = File(dir, "$stem ($i)$ext"); i++ }
        try { c.downloadTo(path, dest) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            dest.delete(); return "ERROR: could not read $path on the studio: ${e.message}" to true
        }
        if (dest.length() > 150L * 1024 * 1024) { dest.delete(); return "ERROR: $path is over 150 MB, too big to give in the chat." to true }
        val mime = when {
            dest.name.endsWith(".apk", true) -> "application/vnd.android.package-archive"
            dest.name.endsWith(".glb", true) -> "model/gltf-binary"
            dest.name.endsWith(".gltf", true) -> "model/gltf+json"
            else -> AndroidActions.mimeOf(dest)
        }
        val headBytes = dest.inputStream().use { st -> ByteArray(8192).let { b -> b.copyOf(maxOf(0, st.read(b))) } }
        val kind = Previewable.kind(dest.name, mime, headBytes)
        give(Attachment(dest.name, mime, dest.length(), dest.absolutePath, if (kind == "image") "image" else "file"))
        return "Gave the user ${dest.name} (${com.aura.agent.data.Attachments.human(dest.length())}) in the chat, as a card they can download, share or open." to false
    }

    companion object {
        /** the setup script bundled in the app (assets/cloud/studio_setup.sh) */
        @Volatile var SETUP_SCRIPT: (() -> String?)? = null

        /** aura-apk (assets/cloud/aura_apk.sh): builds, checks and signs a game's APK on the studio in one step */
        @Volatile var APK_TOOL: (() -> String?)? = null

        /** aura-game (assets/cloud/aura_game.sh): playable 3D games to start from, and packs of real models */
        @Volatile var GAME_TOOL: (() -> String?)? = null

        fun helpers(): Map<String, String> = listOfNotNull(APK_TOOL?.invoke()?.let { "aura-apk" to it }, GAME_TOOL?.invoke()?.let { "aura-game" to it }).toMap()

        val NAMES = setOf("studio_blender", "studio_godot", "studio_shell", "studio_send_file")

        /** every studio command starts in ~/aura-studio/projects with the studio's own Blender and Godot first on the PATH */
        const val PRE = "S=\$HOME/aura-studio; export PATH=\"\$S/bin:\$PATH\"; mkdir -p \"\$S/projects\" \"\$S/work\" \"\$S/out\"; chmod +x \"\$S\"/bin/aura-* 2>/dev/null; cd \"\$S/projects\"; "

        // a machine with a disk limit of its own (SERVER_DISK) says nothing here: df would show the host's whole disk
        const val STATUS_CMD = "S=\$HOME/aura-studio; export PATH=\"\$S/bin:\$PATH\"; " +
            "b=\$(blender -b --factory-startup -noaudio --python-expr \"import bpy; print('AURA_BLENDER', bpy.app.version_string)\" 2>/dev/null | grep -m1 AURA_BLENDER | cut -d' ' -f2- | tr ' ' '_'); " +
            "g=\$(godot --headless --version 2>/dev/null | grep -m1 -E '^[0-9]+\\.[0-9]+'); " +
            "echo \"STUDIO_STATUS blender=\${b:-none} godot=\${g:-none} apk=\$([ -f \"\$S/.android-ready\" ] && echo yes || echo no) ram_mb=\$(free -m 2>/dev/null | awk '/Mem/{print \$2}') disk_free=\$(grep -qs SERVER_DISK= /proc/1/environ || df -h \"\$HOME\" 2>/dev/null | tail -1 | awk '{print \$4}')\""

        private const val DAY = 24 * 3600_000L

        /** "Blender 5.0.0 to 5.0.1, Godot 4.5 to 4.5.1" from what the setup printed; blank when nothing changed */
        fun updated(out: String): String = out.lines().filter { "UPDATED:" in it }.joinToString(", ") { it.substringAfter("UPDATED:").trim() }

        /** the machine's answer to the status line the setup and the check print */
        fun parse(out: String): Info? {
            val line = out.lines().lastOrNull { it.startsWith("STUDIO_STATUS ") } ?: return null
            val kv = line.removePrefix("STUDIO_STATUS ").split(' ').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
            fun v(k: String) = kv[k]?.takeIf { it.isNotBlank() && it != "none" }
            return Info(v("blender")?.replace('_', ' '), v("godot"), kv["apk"] == "yes", kv["ram_mb"]?.toIntOrNull(), v("disk_free"))
        }

        fun summary(i: Info?): String {
            if (i == null) return "unknown"
            return listOf(
                "Blender " + (i.blender ?: "not installed"),
                "Godot " + (i.godot?.substringBefore(".official")?.substringBefore(".custom") ?: "not installed"),
                if (i.apk) "APK export ready" else "APK export not set up",
            ).joinToString(" · ")
        }

        /**
         * A tool script that fails before its quit() leaves Godot running until the timeout: a --script run gets a frame limit of
         * its own (a few seconds of headless frames), unless it is only a check or already has one.
         */
        fun guard(args: String): String =
            if ("--script" in args && "--check-only" !in args && "--quit-after" !in args) args.replace(Regex("--script\\s+(\\S+)")) { "${it.value} --quit-after 10000" } else args

        /** what Godot prints when a script did not compile or stopped with an error */
        fun scriptErrors(out: String): Boolean = Regex("SCRIPT ERROR|SHADER ERROR|Parse Error:|Compile Error:|Failed to load script").containsMatchIn(out)

        const val SCRIPT_NOTE = "NOTE: Godot printed script or shader errors (above), so this step did not work even though it exited with 0. Fix the file and line it names, then run it again."

        /** "Unable to find Android SDK package 'build-tools/36.1.0'" -> build-tools;36.1.0, the name sdkmanager takes */
        fun sdkPackages(out: String): Set<String> = Regex("Android SDK package '([A-Za-z0-9._/;-]+)'").findAll(out).map { it.groupValues[1].replace('/', ';') }.toSet()

        private fun clean(s: String): String {
            // Godot colours its progress lines; the AI and the chat read plain text
            var t = s.replace("\r", "").replace(Regex("\u001B\\[[0-9;?]*[A-Za-z]"), "")
            // an APK export lists every file it packs; one line says how many
            val packed = t.lines().count { it.startsWith("ADDING: ") }
            if (packed > 5) t = t.lines().filterNot { it.startsWith("ADDING: ") }.joinToString("\n").replaceFirst("[   0% ] export", "(packed $packed files)\n[   0% ] export")
            return if (t.length <= 12_000) t else "...(earlier output cut)\n" + t.takeLast(12_000)
        }

        private fun prop(type: String, desc: String) = buildJsonObject { put("type", type); put("description", desc) }

        val DEFS = listOf(
            ToolDef(
                "studio_blender",
                "Run a Blender Python script (bpy) headless on the user's 3D studio machine (Settings > Headless Blender & Godot Studio): model, sculpt, " +
                    "texture, render or convert, then export. Start from an empty scene with bpy.ops.wm.read_factory_settings(use_empty=True). Export a model with " +
                    "bpy.ops.export_scene.gltf(filepath='/home/.../aura-studio/out/name.glb', export_format='GLB') (use os.path.expanduser('~/aura-studio/out/name.glb')), " +
                    "and pass that path as output so the user gets the file in the chat. Print what you made. The script runs with the folder ~/aura-studio/projects as current directory. " +
                    "Load the skill blender-models (use_skill) before your first Blender script in a chat.",
                buildJsonObject {
                    put("type", "object")
                    putJsonObject("properties") {
                        put("script", prop("string", "The whole Python script for Blender (import bpy ...)"))
                        put("output", prop("string", "A file the script writes (e.g. ~/aura-studio/out/robot.glb) to give the user in the chat when it succeeds"))
                        put("timeout_seconds", prop("integer", "Longest the run may take, default 900, at most 3600"))
                    }
                    putJsonArray("required") { add("script") }
                },
            ),
            ToolDef(
                "studio_godot",
                "Run Godot (newest stable, headless) on the user's 3D studio machine with these command-line arguments, e.g. to import a project " +
                    "(--path P --import) or run a tool script (--path P --script res://tool.gd). To build a game's APK use studio_shell with the command " +
                    "aura-apk <project> (or aura-apk <project> release) and output ~/aura-studio/out/<project>.apk: it imports, checks, exports, verifies and signs in one step " +
                    "(the studio's APK kit must be set up). Projects live in ~/aura-studio/projects/<name> " +
                    "(write project.godot, .tscn scenes and .gd scripts there with studio_shell). Pass output to give the user a file it made (an .apk). " +
                    "Godot exits with 0 even after a script error: this tool reports such a run as an error. A --script run without --quit-after gets --quit-after 10000. " +
                    "Load the skill godot-games (use_skill) before making or changing a game; godot-editor for tile maps, animation, particles, shaders, UI themes and screenshots; godot-ads for ads.",
                buildJsonObject {
                    put("type", "object")
                    putJsonObject("properties") {
                        put("args", prop("string", "Arguments after godot --headless"))
                        put("project", prop("string", "Project folder name under ~/aura-studio/projects, used as --path when args has none"))
                        put("output", prop("string", "A file to give the user in the chat when it succeeds (e.g. ~/aura-studio/out/game.apk)"))
                        put("timeout_seconds", prop("integer", "Longest the run may take, default 900, at most 3600"))
                    }
                    putJsonArray("required") { add("args") }
                },
            ),
            ToolDef(
                "studio_shell",
                "Run a bash command on the user's 3D studio machine (in ~/aura-studio/projects, with blender and godot on the PATH): write Godot scenes and scripts, " +
                    "list or check files, unzip assets. Use studio_blender and studio_godot for the heavy runs. " +
                    "Start every new 3D game with: aura-game new <project> \"Title\" (an empty frame with menu, touch controls, end screen and test; the game itself you design and write, no ready-made game is handed out); " +
                    "get realistic scanned models, surfaces and skies with: aura-game real find <word> [models|textures|hdris], aura-game real add <project> <name>...; cartoon models with: aura-game packs, aura-game models <pack> [word], aura-game add <project> <pack> <model>...; take a picture while it is played with: aura-game look <project> [seconds] [hold=forward,left]; let the test player find its bugs with: aura-game test <project> (it refuses a copy of an example or an older game). " +
                    "Build a game's APK with: aura-apk <project> [debug|release] (output ~/aura-studio/out/<project>.apk; the last line says AURA_APK_OK or AURA_APK_FAILED and why).",
                buildJsonObject {
                    put("type", "object")
                    putJsonObject("properties") {
                        put("command", prop("string", "The bash command or script"))
                        put("output", prop("string", "A file to give the user in the chat when it succeeds"))
                        put("timeout_seconds", prop("integer", "Longest the run may take, default 900, at most 3600"))
                    }
                    putJsonArray("required") { add("command") }
                },
            ),
            ToolDef(
                "studio_send_file",
                "Give the user a file from the 3D studio machine in the chat (a .glb model, an .apk, a render): it shows as a card with Download and Share.",
                buildJsonObject {
                    put("type", "object")
                    putJsonObject("properties") { put("path", prop("string", "Path of the file on the studio machine, e.g. ~/aura-studio/out/robot.glb")) }
                    putJsonArray("required") { add("path") }
                },
            ),
        )

        /** the tool definitions in the shape a sandbox task takes (window mode: the sandbox asks this phone to run them) */
        fun forWindow(defs: List<ToolDef>): JsonArray = buildJsonArray {
            for (d in defs) add(buildJsonObject {
                put("type", "function")
                putJsonObject("function") { put("name", d.name); put("description", d.description); put("parameters", d.params) }
            })
        }

        /** checks a typed address the same way as a sandbox address */
        fun problem(url: String): String? = if (url.isBlank()) "Type the studio address first." else SandboxAddress.problem(url)
    }
}
