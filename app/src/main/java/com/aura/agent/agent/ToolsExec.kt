package com.aura.agent.agent

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** What Termux reported for one command. */
class TermuxResult(val stdout: String, val stderr: String, val exitCode: Int?, val error: String?, val truncated: Boolean)

/**
 * Runs bash and python on the phone through Termux's RUN_COMMAND service. Zauric only sends the command and waits for Termux's answer
 * (a PendingIntent that comes back to [TermuxResultReceiver]); the command itself runs inside Termux, with Termux's own files and permissions.
 *
 * Setup the user does once: install Termux, add  allow-external-apps = true  to ~/.termux/termux.properties, and allow
 * "Run commands in Termux environment" for Zauric in the phone's app permissions.
 */
object TermuxBridge {
    const val PACKAGE = "com.termux"
    const val PERMISSION = "com.termux.permission.RUN_COMMAND"
    const val ACTION_RUN = "com.termux.RUN_COMMAND"
    const val ACTION_RESULT = "com.aura.agent.TERMUX_RESULT"
    const val EXTRA_ID = "aura_request_id"
    private const val SERVICE = "com.termux.app.RunCommandService"
    const val BIN = "/data/data/com.termux/files/usr/bin"
    const val HOME = "/data/data/com.termux/files/home"
    const val MAX_OUTPUT = 12_000

    private val nextId = AtomicInteger(1)
    private val waiting = ConcurrentHashMap<Int, CompletableDeferred<TermuxResult>>()

    /** how the intent leaves the app (tests replace it) */
    @Volatile var launcher: (Context, Intent) -> Unit = { ctx, i -> ContextCompat.startForegroundService(ctx, i) }

    fun installed(ctx: Context): Boolean = runCatching { ctx.packageManager.getPackageInfo(PACKAGE, 0); true }.getOrDefault(false)
    fun permitted(ctx: Context): Boolean = ctx.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** What is missing, as instructions the user can follow; null when everything is ready. */
    fun setupProblem(ctx: Context): String? = when {
        !installed(ctx) -> "Termux is not installed. Install Termux from F-Droid (the Play Store version is outdated), open it once, then try again."
        !permitted(ctx) -> "Zauric may not run commands in Termux yet. Open the phone's Settings > Apps > Zauric > Permissions > Additional permissions and allow \"Run commands in Termux environment\" (or use Settings > Termux in Zauric), then try again."
        else -> null
    }

    /** The intent Termux expects: which program, its arguments, where to run, and where to send the result. */
    fun buildIntent(ctx: Context, program: String, args: List<String>, workdir: String, id: Int): Intent {
        val back = android.app.PendingIntent.getBroadcast(
            ctx, id, Intent(ACTION_RESULT).setPackage(ctx.packageName).putExtra(EXTRA_ID, id),
            android.app.PendingIntent.FLAG_ONE_SHOT or (if (Build.VERSION.SDK_INT >= 31) android.app.PendingIntent.FLAG_MUTABLE else 0),
        )
        return Intent(ACTION_RUN).setClassName(PACKAGE, SERVICE)
            .putExtra("com.termux.RUN_COMMAND_PATH", "$BIN/$program")
            .putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args.toTypedArray())
            .putExtra("com.termux.RUN_COMMAND_WORKDIR", workdir)
            .putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)   // no terminal window pops up
            .putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", back)
    }

    /** Runs [code] with bash or python in Termux and waits for the result (or [timeoutSec]). */
    suspend fun run(ctx: Context, language: String, code: String, workdir: String, timeoutSec: Int): TermuxResult {
        val id = nextId.getAndIncrement()
        val done = CompletableDeferred<TermuxResult>()
        waiting[id] = done
        try {
            val (program, args) = if (language == "python") "python" to listOf("-c", code) else "bash" to listOf("-c", code)
            launcher(ctx, buildIntent(ctx, program, args, workdir, id))
            return withTimeout(timeoutSec * 1000L) { done.await() }
        } catch (e: TimeoutCancellationException) {
            return TermuxResult("", "", null, "Timed out after $timeoutSec seconds. Termux may still be running it.", false)
        } catch (e: SecurityException) {
            return TermuxResult("", "", null, "Android refused: Zauric does not have the Termux permission yet. ${setupProblem(ctx) ?: ""}".trim(), false)
        } catch (e: IllegalStateException) {
            return TermuxResult("", "", null, "Android would not start Termux from the background: ${e.message}. Open Termux once and try again.", false)
        } finally { waiting.remove(id) }
    }

    /** Called by the receiver with what Termux sent back. */
    fun deliver(id: Int, result: Bundle?) {
        val d = waiting[id] ?: return
        val out = result?.getString("stdout").orEmpty(); val err = result?.getString("stderr").orEmpty()
        val code = if (result?.containsKey("exitCode") == true) result.getInt("exitCode") else null
        val errCode = if (result?.containsKey("err") == true) result.getInt("err", -1) else -1
        val errMsg = result?.getString("errmsg").orEmpty()
        d.complete(TermuxResult(out, err, code, if (errCode > 0 || errMsg.isNotBlank()) errMsg.ifBlank { "Termux reported error $errCode" } else null, (result?.getInt("stdout_original_length", 0) ?: 0) > out.length))
    }

    /** the tool's reply for the model: exit code, then output and errors, cut to a size that does not flood the context */
    fun render(r: TermuxResult): String {
        val b = StringBuilder()
        if (r.error != null) b.append("ERROR: ").append(r.error).append('\n')
        r.exitCode?.let { b.append("exit code: ").append(it).append('\n') }
        if (r.stdout.isNotBlank()) b.append(clip("output:\n" + r.stdout.trimEnd())).append('\n')
        if (r.stderr.isNotBlank()) b.append(clip("errors:\n" + r.stderr.trimEnd())).append('\n')
        if (r.truncated) b.append("(Termux cut the output; print less, or write it to a file and read parts of it.)\n")
        if (r.stdout.isBlank() && r.stderr.isBlank() && r.error == null) b.append("(no output)\n")
        return b.toString().trimEnd().let { if (r.error != null || (r.exitCode ?: 0) != 0) (if (it.startsWith("ERROR")) it else "ERROR: command failed.\n$it") else it }
    }

    private fun clip(s: String) = if (s.length <= MAX_OUTPUT) s else s.take(MAX_OUTPUT / 2) + "\n... [${s.length - MAX_OUTPUT} characters cut] ...\n" + s.takeLast(MAX_OUTPUT / 2)
}

/** Receives Termux's answer and hands it to the waiting tool call. */
class TermuxResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val id = intent?.getIntExtra(TermuxBridge.EXTRA_ID, -1) ?: return
        TermuxBridge.deliver(id, intent.getBundleExtra("result"))
    }
}

/** The tool the model sees: run bash or python on the phone through Termux. */
object ToolsExec {
    val NAMES = setOf("termux_run")
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    val defs: List<com.aura.agent.net.ToolDef> = listOf(
        com.aura.agent.net.ToolDef(
            "termux_run",
            "Run a bash or python command on the user's phone through Termux and get its output. Use it for quick scripts, data processing, calculations, file tasks and tools installed in Termux (pkg install ...), when no codespace is needed. The user approves each run. It runs with Termux's own permissions and files, not Zauric's. Keep output small (print summaries, not whole files). If Termux is not set up the tool says what the user must do.",
            buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("code") { put("type", "string"); put("description", "The bash command or the python program") }
                    putJsonObject("language") { put("type", "string"); put("description", "bash (default) or python") }
                    putJsonObject("workdir") { put("type", "string"); put("description", "Folder to run in, default Termux's home") }
                    putJsonObject("timeout_seconds") { put("type", "number"); put("description", "5 to 600, default 120") }
                }
                putJsonArray("required") { add("code") }
            },
        ),
    )

    suspend fun run(ctx: ToolCtx, name: String, a: JsonObject): String {
        val code = a.s("code")?.trim().orEmpty()
        if (code.isBlank()) return "ERROR: code required."
        val language = if (a.s("language")?.trim()?.lowercase() in setOf("python", "py", "python3")) "python" else "bash"
        TermuxBridge.setupProblem(ctx.app)?.let { return "ERROR: $it" }
        SecretScan.find(code)?.let { return "BLOCKED: the command contains $it. Secrets are never put into commands. Read it from an environment variable or ask the user to type it in Termux." }
        val danger = if (language == "bash") Guard.dangerous(code) else Guard.dangerous("python -c \"$code\"")
        val title = if (danger != null) "Dangerous command in Termux: $danger" else "Run in Termux ($language)"
        if (ctx.store.guardrails.value || danger != null) {
            if (!ctx.approve(title, code.take(1500))) return "DENIED: the user did not approve running this in Termux. Do not retry it; choose a safer approach or ask the user."
        }
        val timeout = ((a["timeout_seconds"] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt() ?: 120).coerceIn(5, 600)
        val dir = a.s("workdir")?.takeIf { it.startsWith("/") } ?: TermuxBridge.HOME
        ctx.emit("$ ${code.take(300)}\n")
        return TermuxBridge.render(TermuxBridge.run(ctx.app, language, code, dir, timeout))
    }
}
