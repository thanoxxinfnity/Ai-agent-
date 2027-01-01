package com.aura.agent.agent

import android.content.ClipData
import android.content.Context
import com.aura.agent.App
import com.aura.agent.net.ToolDef
import com.aura.agent.net.VideoWatch
import com.aura.agent.net.YouTube
import com.aura.agent.net.YtException
import kotlinx.serialization.json.*

/**
 * Tools that run inside the phone itself: no server, no codespace, no MCP. Each one is small and only uses what Android already
 * has, so it works on a 4 GB phone and offline-first (only youtube_info needs the internet). Shown in Settings > MCP under
 * "On this phone", and offered to the AI next to the MCP tools.
 */
object LocalTools {
    class Tool(val def: ToolDef, val label: String, val readOnly: Boolean, val exec: suspend (ToolCtx, JsonObject) -> String) {
        val name get() = def.name
    }

    private fun prop(type: String, desc: String) = buildJsonObject { put("type", type); put("description", desc) }
    private fun schema(required: List<String>, vararg props: Pair<String, JsonObject>) = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { props.forEach { (k, v) -> put(k, v) } }
        putJsonArray("required") { required.forEach { add(it) } }
    }
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    val all: List<Tool> = listOf(
        Tool(
            ToolDef(
                "youtube_info",
                "Read and watch a YouTube video without a browser: its title, channel, length, description, the full transcript of what is said in it, and, when the user has a Google AI key, notes on what is seen in it (scenes, actions, text on the screen). " +
                    "Use it whenever the user mentions a YouTube video you have not read yet, then answer from the result (quote the [m:ss] times). " +
                    "Links in the user's message are usually read for you already: look for the result above before calling this.",
                schema(listOf("url"), "url" to prop("string", "The video link (youtube.com/watch?v=..., youtu.be/..., /shorts/...) or its 11-character id"),
                    "question" to prop("string", "What to look for in the picture and sound, for example: which tools does he use at 2:10 (optional)"),
                    "language" to prop("string", "Preferred caption language code, for example hi or en (optional)")),
            ),
            "Reading the YouTube video", readOnly = true,
        ) { ctx, a -> youtube(ctx.app, a.s("url").orEmpty(), a.s("language"), a.s("question").orEmpty(), ctx.onStatus) },
        Tool(
            ToolDef("phone_status", "This phone right now: battery level and charging, free storage, free memory (RAM), network (Wi-Fi, mobile data, offline), local time and time zone, Android version and model.", schema(emptyList())),
            "Checking the phone", readOnly = true,
        ) { ctx, _ -> phoneStatus(ctx.app) },
        Tool(
            ToolDef("clipboard_copy", "Put text on the phone's clipboard so the user can paste it anywhere (a command, an address, a reply). Tell them it is copied.", schema(listOf("text"), "text" to prop("string", "The text to copy"))),
            "Copying to the clipboard", readOnly = false,
        ) { ctx, a -> copy(ctx.app, a.s("text").orEmpty()) },
        Tool(
            ToolDef(
                "make_game_apk",
                "Turn a one-file HTML game (or any one-page web app) into an Android app, right here on the phone: no sandbox, no build tools. " +
                    "The APK opens the page full screen and works offline (ply2d@0.1.1 from the CDN is swapped for a copy inside the app). " +
                    "It appears in the chat as a file the user downloads and opens to install. Give the HTML as content, or read it from a phone folder or the sandbox. " +
                    "Building the same game again with the same package_id installs over the old version.",
                schema(listOf("name"),
                    "name" to prop("string", "The app's name under its icon, up to 30 characters, e.g. Ember Run"),
                    "content" to prop("string", "The whole HTML file"),
                    "folder" to prop("string", "A connected phone folder to read the HTML from"),
                    "folder_path" to prop("string", "Path of the HTML file inside that phone folder"),
                    "cloud_path" to prop("string", "Absolute path of the HTML file on the sandbox"),
                    "package_id" to prop("string", "Optional Android package such as com.aura.game.emberrun; reuse the one from the last build to update the same app")),
            ),
            "Packing the game into an app", readOnly = false,
        ) { ctx, a -> gameApk(ctx, a) },
    )

    val NAMES: Set<String> = all.map { it.name }.toSet()
    val READ_ONLY: Set<String> = all.filter { it.readOnly }.map { it.name }.toSet()
    val defs: List<ToolDef> get() = all.map { it.def }
    fun label(name: String): String? = all.firstOrNull { it.name == name }?.label

    suspend fun run(ctx: ToolCtx, name: String, a: JsonObject): String {
        val t = all.firstOrNull { it.name == name } ?: return "ERROR: unknown local tool $name"
        if (ctx.readOnly && !t.readOnly) return "ERROR: workers are read-only and cannot use $name."
        return t.exec(ctx, a)
    }

    // ------------------------------------------------------------ YouTube

    /** the user's gateway for the YouTube backup: the Cloud Agent Gateway address, else their own sandbox (it passes /api/youtube on) */
    fun ytGateway(app: App): Pair<String, Pair<String, String>?>? {
        val gw = app.extras.gatewayUrl.value.trim()
        if (gw.isNotBlank()) return gw to app.cloud.login(gw)
        val sb = app.extras.allSandboxes().firstOrNull() ?: return null
        return sb.url to (com.aura.agent.net.Gateway.login(sb.url) ?: sb.auth())
    }

    fun ytLangs(app: App, asked: String? = null): List<String> =
        listOfNotNull(asked?.trim()?.lowercase()?.takeIf { it.matches(Regex("[a-z]{2,3}(-[a-z0-9]+)?")) }, app.extras.language.value, "en").distinct()

    suspend fun youtube(app: App, url: String, language: String? = null, question: String = "", onStatus: (String) -> Unit = {}): String {
        val id = YouTube.videoId(url) ?: return "ERROR: that is not a YouTube video link. Give a link like https://www.youtube.com/watch?v=... or https://youtu.be/..."
        val read = runCatching { YouTube.read(id, YouTube.Options(app.extras.youtubeKey.value, ytLangs(app, language), ytGateway(app), onStatus)) }
            .onFailure { if (it !is YtException) throw it }
        val key = app.store.voiceKey()
        val e = read.exceptionOrNull() as YtException?
        var seen = ""
        val note = when {
            !app.extras.youtubeWatch.value -> "Zauric did not watch the picture (switched off in Settings > YouTube), so what is only seen is not known."
            key.isBlank() -> "Zauric only read the words. To also watch the picture it needs a Google AI key (free at aistudio.google.com, saved in Settings as the Google AI provider)."
            else -> try { seen = VideoWatch.watch(key, id, question, read.getOrNull()?.durationSec, onStatus); "" }
                catch (w: VideoWatch.WatchException) { "Zauric could not watch the picture: ${w.message}" }
        }
        val v = read.getOrNull()
        if (v == null) return if (seen.isNotBlank()) "YouTube video: https://www.youtube.com/watch?v=$id\n\n${YouTube.SEEN}\n$seen"
            else "ERROR: could not read the YouTube video $id: ${e?.message}" + if (e?.network == true) " (the network looks slow or offline; it can be tried again)" else ""
        return YouTube.describe(v, seen = seen) + if (note.isNotBlank()) "\n$note" else ""
    }

    // ------------------------------------------------------------ the phone

    private fun gb(b: Long) = "%.1f GB".format(b / 1_073_741_824.0)

    fun phoneStatus(ctx: Context): String {
        val out = ArrayList<String>()
        runCatching {
            val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
            val level = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val charging = bm.isCharging
            if (level in 0..100) out += "Battery: $level%" + if (charging) ", charging" else ", not charging"
        }
        runCatching {
            val st = android.os.StatFs(ctx.filesDir.absolutePath)
            out += "Storage: ${gb(st.availableBytes)} free of ${gb(st.totalBytes)}"
        }
        runCatching {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            val mi = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            out += "Memory (RAM): ${gb(mi.availMem)} free of ${gb(mi.totalMem)}" + if (mi.lowMemory) " (low)" else ""
        }
        runCatching {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            out += "Network: " + when {
                caps == null -> "offline"
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                else -> "connected"
            } + if (caps != null && !caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) " (metered)" else ""
        }
        val tz = java.util.TimeZone.getDefault()
        out += "Local time: " + java.text.SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", java.util.Locale.ENGLISH).format(java.util.Date()) + " (${tz.id})"
        out += "Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}), ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
        return out.joinToString("\n")
    }

    private suspend fun gameApk(ctx: ToolCtx, a: JsonObject): String {
        val name = a.s("name")?.let(GameApk::cleanTitle).orEmpty()
        if (name.isEmpty()) return "ERROR: give the app a name (the title under its icon)."
        val bytes: ByteArray = try {
            when {
                a.s("content") != null -> a.s("content")!!.toByteArray()
                a.s("folder_path") != null -> {
                    val (f, fs) = ToolsFolders.resolve(ctx, a.s("folder")) ?: return "ERROR: pass folder with the name of a connected phone folder (folder_list shows them)."
                    fs.read(a.s("folder_path")!!, GameApk.MAX_HTML + 1) ?: return "ERROR: ${a.s("folder_path")} does not exist in ${f.name}."
                }
                a.s("cloud_path") != null -> ctx.cloud.client().download(a.s("cloud_path")!!)
                else -> return "ERROR: give the HTML as content, or folder + folder_path, or cloud_path."
            }
        } catch (e: java.io.IOException) { return "ERROR: could not read the game: ${e.message}" }
        if (bytes.size > GameApk.MAX_HTML) return "ERROR: the HTML is over 8 MB. Keep the game in one small file; make images and sounds in code."
        ctx.onStatus("Packing $name into an app")
        val r = try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                GameApk.pack(ctx.app, String(bytes, Charsets.UTF_8), name, a.s("package_id"), java.io.File(ctx.app.filesDir, "generated"))
            }
        } catch (e: IllegalArgumentException) { return "ERROR: ${e.message}"
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            return "ERROR: could not make the app: ${e.message ?: e.javaClass.simpleName}"
        }
        ctx.produced += com.aura.agent.data.Attachment(r.file.name, "application/vnd.android.package-archive", r.file.length(), r.file.absolutePath, "file")
        return "Made ${r.file.name} (${com.aura.agent.data.Attachments.human(r.file.length())}): app name \"${r.title}\", package ${r.packageId}, version ${r.versionCode}. " +
            (if (r.offlineLibrary) "ply2d now loads from inside the app, so it works offline. " else "") +
            "It is in the chat: the user taps Download, then opens the file (from the download notification or the Files app) to install it; " +
            "the first time, Android asks them to allow installs from that app. To update it later, build again with package_id ${r.packageId}: " +
            "it installs over this one because it is signed with this phone's own key."
    }

    private fun copy(ctx: Context, text: String): String {
        if (text.isEmpty()) return "ERROR: text required"
        if (text.length > 100_000) return "ERROR: the text is too long for the clipboard (over 100,000 characters)."
        return try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Zauric", text))
            "Copied ${text.length} characters to the clipboard."
        } catch (e: Exception) { "ERROR: could not copy: ${e.message}" }
    }
}
