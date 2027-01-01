package com.aura.agent.agent

import com.aura.agent.data.Store
import com.aura.agent.net.CloudClient
import com.aura.agent.net.Codespaces
import com.aura.agent.net.TerminalLink
import com.aura.agent.net.LlmError
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class NoCodespaceToken : Exception("NO_CODESPACE_TOKEN")

/**
 * One cloud session per agent run. The user's own codespace is started lazily on the first cloud tool call and is
 * always stopped in [stop], which the runner calls from a finally block (error, crash or user stop).
 */
class CloudSession(
    private val store: Store,
    private val patProvider: suspend () -> String?,
    private val workspaceFiles: () -> Map<String, String>,
    private val api: String = "https://api.github.com",
    private val portUrl: (String, Int) -> String = { n, p -> "https://$n-$p.app.github.dev" },
    private val pollMs: Long = 5000,
    /** the user's own tunnel to a machine already running the app's exec_server.py; when non-blank, GitHub Codespaces is skipped entirely */
    private val sandboxUrlProvider: () -> String = { "" },
    /** optional username/password the sandbox itself checks (HTTP Basic), so a guessed tunnel URL cannot run commands on it */
    private val sandboxAuthProvider: () -> Pair<String, String>? = { null },
    private val sandboxKeysProvider: () -> Map<String, String> = { emptyMap() },
    /** with more than one sandbox: the one this chat uses (it may ask the user); null = the address above */
    private val sandboxPick: (suspend () -> com.aura.agent.data.SandboxConn?)? = null,
    /** told when this run starts and stops using a sandbox, so another chat sees it as busy */
    private val onSandbox: (String, Boolean) -> Unit = { _, _ -> },
) {
    private var heldSandbox: String? = null
    private var cs: Codespaces? = null
    private var name: String? = null
    private var client: CloudClient? = null
    private var ownSandbox = false
    private var link: TerminalLink? = null
    var browserReady = false

    val isOpen get() = name != null

    private val mutex = Mutex()

    /** where progress lines go while the codespace starts (set by the tool that is running) */
    @Volatile var progress: (String) -> Unit = {}

    private var failedAt = 0L
    private var failedWhy = ""

    suspend fun client(): CloudClient = mutex.withLock {
        client?.let { return@withLock it }
        // a start that just failed is not repeated for a while: every try can take minutes, and the agent would loop on it
        if (failedAt > 0 && System.currentTimeMillis() - failedAt < failureCooldownMs) {
            throw LlmError("The codespace could not be started a moment ago ($failedWhy). Not trying again right now. Do not use cloud_exec or other codespace tools: work with the GitHub tools or the phone workspace, or tell the user what blocks you.")
        }
        try {
            // with more than one sandbox this can be a question for the user first
            val picked = sandboxPick?.invoke()
            val sandbox = picked?.url?.trim() ?: if (sandboxPick != null) "" else sandboxUrlProvider().trim()
            val auth = if (picked != null) picked.auth() else sandboxAuthProvider()
            val cl = if (sandbox.isNotEmpty()) {
                // the user already has a machine running: just connect, no GitHub Codespace to provision or own
                progress("Connecting to your sandbox...")
                val c = CloudClient(sandbox, patProvider()?.trim().orEmpty(), auth, sandboxKeysProvider)
                // the user's own machine is already running: if it does not answer within seconds say exactly why instead of waiting minutes
                var why = c.healthProblem()
                var tries = 0
                while (why != null && tries < 3) { delay(pollMs.coerceAtMost(2000)); why = c.healthProblem(); tries++ }
                if (why != null) throw LlmError("Your sandbox at $sandbox did not answer: $why.")
                c.updateServerIfOld { progress(it) }
                ownSandbox = true
                name = "sandbox"
                picked?.let { heldSandbox = it.id; onSandbox(it.id, true) }
                c
            } else {
                ownSandbox = false
                val pat = patProvider()?.takeIf { it.isNotBlank() } ?: throw NoCodespaceToken()
                val c = Codespaces(pat, api, portUrl, pollMs)
                cs = c
                val repo = c.ensureWorkspace(workspaceFiles())
                val n = c.ensureRunning(repo, onStatus = progress)
                name = n
                store.activeCodespace = n   // lets the next app start stop it if this process dies
                val cc = c.client(n)
                c.waitHealthy(cc, onStatus = progress)
                cc
            }
            client = cl
            failedAt = 0
            cl
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            failedAt = System.currentTimeMillis(); failedWhy = (e.message ?: e.javaClass.simpleName).take(160)
            throw e
        }
    }

    /**
     * The terminal for this task's AI provider calls. With [keep] (the default) the key config is pulled in at the first call and stays
     * until [stop] deletes it at the end of the task; without it each call cleans up after itself.
     */
    suspend fun terminalLink(keep: Boolean = true): TerminalLink {
        val c = client()
        val dir = "/tmp/aura-run-" + java.util.UUID.randomUUID().toString().take(12)
        if (!keep) return TerminalLink(c, dir, false)
        return link ?: TerminalLink(c, dir, true).also { link = it }
    }

    /** Idempotent. Retries because a failed stop would waste the user's free core-hours; a sandbox is the user's own machine, so Zauric just disconnects. */
    suspend fun stop() = withContext(NonCancellable) {
        // the task is over: the pulled-in key config and any request left in the terminal's task folder are deleted
        link?.let { l -> link = null; runCatching { kotlinx.coroutines.withTimeout(10_000) { l.client.exec("rm -rf ${l.dir}", 10) } } }
        if (ownSandbox) {
            ownSandbox = false; name = null; client = null
            heldSandbox?.let { heldSandbox = null; onSandbox(it, false) }
            return@withContext
        }
        val c = cs ?: return@withContext
        val n = name ?: return@withContext
        var ok = false
        repeat(3) { i ->
            if (!ok) {
                ok = runCatching { c.stop(n) }.isSuccess
                if (!ok && i < 2) delay(2000)
            }
        }
        if (ok) { store.activeCodespace = ""; name = null; client = null }
    }

    companion object {
        /** how long a failed codespace start is remembered (0 = always try again) */
        @Volatile var failureCooldownMs = 5 * 60_000L

        /** Used at app start to stop a codespace left running by a process that died. */
        suspend fun recover(store: Store, patProvider: suspend () -> String?, api: String = "https://api.github.com") {
            val n = store.activeCodespace.takeIf { it.isNotBlank() } ?: return
            val pat = patProvider()?.takeIf { it.isNotBlank() } ?: return
            if (runCatching { Codespaces(pat, api).stop(n) }.isSuccess) store.activeCodespace = ""
        }
    }
}
