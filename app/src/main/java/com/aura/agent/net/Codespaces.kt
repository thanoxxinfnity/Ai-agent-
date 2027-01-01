package com.aura.agent.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64
import java.util.concurrent.TimeUnit

/** The terminal (sandbox or codespace) that makes AI provider calls for one task. With [keep] the key config is pulled in once and stays in [dir] until the task ends; without it everything is deleted after each call. */
class TerminalLink(val client: CloudClient, val dir: String, val keep: Boolean) {
    val pulled: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
}

class TaskGone : Exception("the sandbox does not know this task (it probably restarted)")
/** [live] = what the sandbox's agent is doing right now ("Running npm test", "Planning the layout"); [unread] = messages it got too late to read */
class AgentPoll(val events: List<JsonObject>, val done: Boolean, val next: Int, val live: String = "", val unread: List<String> = emptyList(),
                val asks: List<RelayAsk> = emptyList(),
                /** whether the task needs this phone now (it keeps itself awake for it only then); null = an older sandbox that does not say */
                val phone: Boolean? = null,
                /** the task's browser needs this phone to carry its traffic to sites the sandbox cannot reach ([PhoneTunnel]) */
                val tunnel: Boolean = false,
    /** what the task does on the web right now (site, step, why); null when it has not been there or the server is older */
    val web: JsonObject? = null,
    /** what the task's next request carries: prompt, tools, n (how many tools), used, exact; null when the server is older */
    val ctx: JsonObject? = null)

/**
 * Something a sandbox task waits for this phone to do: a model call it cannot make itself (it cannot reach the provider; [url] is the
 * provider's), or ([kind] "tool") a tool the app runs, such as the 3D studio's ([name], [args], [call] = the step's call id).
 */
/**
 * The browser the sandbox agent is using, as the app's live view shows it: [img] = the page as base64 JPEG, [user] = the user has it now,
 * [ask] = what the agent asked the user to do in it (a login, a code).
 */
data class LiveScreen(val on: Boolean, val img: String = "", val at: Long = 0, val url: String = "", val title: String = "", val user: Boolean = false, val ask: String = "", val done: Boolean = false,
    /** the picture's fingerprint; [same] when it is the one the app said it has (then [img] is empty) */
    val sig: String = "", val same: Boolean = false)

data class RelayAsk(val id: String, val url: String, val kind: String = "model", val name: String = "", val args: JsonObject? = null, val call: String = "")

/** A command the agent left running on the sandbox (a dev server, a watcher, a long build). [tail] = its last lines, secrets hidden. */
data class BgJob(val id: String, val cmd: String, val running: Boolean, val exit: Int?, val started: Long, val ended: Long, val tail: String) {
    companion object {
        fun of(o: JsonObject?): BgJob? {
            o ?: return null
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
            return BgJob(s("id").ifBlank { return null }, s("cmd"), (o["running"] as? JsonPrimitive)?.booleanOrNull == true,
                (o["exit"] as? JsonPrimitive)?.intOrNull, (o["started"] as? JsonPrimitive)?.longOrNull ?: 0L, (o["ended"] as? JsonPrimitive)?.longOrNull ?: 0L, s("tail"))
        }
    }
}

class ExecResult(val exit: Int, val stdout: String, val stderr: String) {
    fun render(): String = buildString {
        if (stdout.isNotBlank()) append(stdout.trimEnd()).append('\n')
        if (stderr.isNotBlank()) append("[stderr]\n").append(stderr.trimEnd()).append('\n')
        append("[exit ").append(exit).append(']')
    }
}

/** The address answers but the sandbox behind it does not (it restarts, or its tunnel dropped); treated like a lost connection. */
class SandboxAway(val code: Int) : java.io.IOException("Your sandbox is not answering right now (HTTP $code). It may be restarting; if this stays, start Zauric's server on it again.")

/** Talks to the exec server inside a codespace through its private forwarded port, or a user's own tunnelled sandbox. GitHub authenticates
 * the PAT header for a codespace; a sandbox the user runs themselves can instead require a username and password (HTTP Basic). */
class CloudClient(
    address: String, private val pat: String, login: Pair<String, String>? = null,
    /** the user's keys (GitHub, Vercel, API keys...) as environment variables for every command on their own sandbox: in the request body, never in a command line */
    private val keyEnv: () -> Map<String, String> = { emptyMap() },
) {
    /** the address in whatever form it was typed: a login or token written into it is taken out and sent the proper way */
    private val parsed = SandboxAddress.parse(address)
    private val base: String = parsed.base.ifBlank { address.trim().trimEnd('/') }
    private val basicAuth: Pair<String, String>? = login ?: parsed.basic
    private val token: String? = parsed.token

    companion object {
        /** the exec_server.py shipped inside this app (set by App) */
        @Volatile var bundledScript: (() -> String?)? = null
        /** when an update was last tried per address: a failed one is tried again after a while, not only after an app restart */
        private val updateTried = java.util.concurrent.ConcurrentHashMap<String, Long>()
        private const val RETRY_UPDATE_MS = 10 * 60_000L
        fun resetUpdateTries() = updateTried.clear()
        /** one update at a time per address: whoever comes second waits until the server is back instead of sending into the restart */
        private val updating = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()

        /**
         * What an answer that is not a success means. A page from the tunnel (502, 503, 504, "offline") says that the sandbox cannot be
         * reached right now: a [SandboxAway], handled like a lost connection (wait and try again). Anything else is the server's own refusal.
         */
        fun refused(code: Int, body: String, what: String = "Cloud"): Exception {
            if (away(code, body)) return SandboxAway(code)
            val html = body.trimStart().let { it.startsWith("<") }
            val said = if (html) Regex("<title[^>]*>([^<]{1,120})", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1)?.trim() ?: "it answered with a web page" else body.take(300)
            return LlmError(if (what == "Cloud") "Cloud $code: $said" else "$what ($code): $said", code)
        }
        fun away(code: Int, body: String) = !body.trimStart().startsWith("{") && (code in setOf(502, 503, 504, 520, 521, 522, 523, 524, 530) || code >= 400 && "ERR_NGROK" in body)
        /** git asks this helper for the GitHub token, so it never goes into a URL, a file or the git config */
        val GIT_HELPER = mapOf(
            "GIT_TERMINAL_PROMPT" to "0", "GIT_CONFIG_COUNT" to "2",
            "GIT_CONFIG_KEY_0" to "credential.https://github.com.helper", "GIT_CONFIG_VALUE_0" to "",
            "GIT_CONFIG_KEY_1" to "credential.https://github.com.helper",
            "GIT_CONFIG_VALUE_1" to "!f() { test \"\$1\" = get && echo username=x-access-token && echo \"password=\$GH_TOKEN\"; }; f",
        )
        @Volatile var lastUpdateError: String? = null
        private const val NEW_SCRIPT = "/tmp/aura-exec-new.py"
        /** run by the old server itself: its own process is the parent of this shell, so its script, folder, interpreter and settings are known */
        private const val RESTART = "P=\$PPID; S=\$(tr '\\0' '\\n' </proc/\$P/cmdline | grep -m1 '\\.py\$'); W=\$(readlink -f /proc/\$P/cwd); " +
            "case \"\$S\" in /*) ;; *) S=\"\$W/\$S\";; esac; PY=\$(readlink -f /proc/\$P/exe); " +
            "[ -n \"\$S\" ] && cp $NEW_SCRIPT \"\$S\" && rm -f $NEW_SCRIPT && " +
            "{ setsid nohup sh -c \"sleep 2; kill \$P; sleep 1; cd '\$W'; exec '\$PY' '\$S'\" >/dev/null 2>&1 </dev/null & } && echo restarting"
    }

    private fun req(path: String): Request.Builder {
        // tagged with the address and path, so a sandbox that is a web terminal can be answered through it (TermBridges)
        val b = Request.Builder().url(base.trimEnd('/') + path).header("X-Github-Token", pat).tag(SandboxBase::class.java, SandboxBase(base.trimEnd('/'), path, token))
        // the free plans of common tunnels show a warning page instead of the sandbox unless told not to
        for ((k, v) in TermBridges.TUNNEL_HEADERS) b.header(k, v)
        return basicAuth?.let { (u, p) -> b.header("Authorization", okhttp3.Credentials.basic(u, p)) } ?: b
    }

    private fun client(readSeconds: Long) = Http.client.newBuilder().readTimeout(readSeconds, TimeUnit.SECONDS).addInterceptor(TermBridges.interceptor).build()

    suspend fun health(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            client(15).newCall(req("/health").get().build()).execute().use { it.isSuccessful && it.body?.string().orEmpty().contains("ok") }
        }.getOrDefault(false)
    }

    /** The version the exec server reports on /health, or null when it cannot be read. */
    /** How many agent tasks the sandbox is running now, or null when it does not say (an older server). */
    suspend fun serverBusy(): Int? = withContext(Dispatchers.IO) {
        runCatching {
            client(15).newCall(req("/health").get().build()).execute().use { r ->
                if (!r.isSuccessful) null
                else (AppJsonLenient.parseToJsonElement(r.body?.string().orEmpty()) as? JsonObject)?.get("busy")?.jsonPrimitive?.intOrNull
            }
        }.getOrNull()
    }

    /** "13.0 of 15.0 GB used" on the sandbox (its own limit, where it has one), or null when it does not say. */
    suspend fun serverDisk(): String? = withContext(Dispatchers.IO) {
        runCatching {
            client(15).newCall(req("/health").get().build()).execute().use { r ->
                val d = (AppJsonLenient.parseToJsonElement(r.body?.string().orEmpty()) as? JsonObject)?.get("disk") as? JsonObject
                fun gb(k: String) = d?.get(k)?.jsonPrimitive?.intOrNull?.let { String.format(java.util.Locale.US, "%.1f", it / 1024.0) }
                val used = gb("used"); val limit = gb("limit")
                if (used == null || limit == null) null else "$used of $limit GB used"
            }
        }.getOrNull()
    }

    /** The variable names set on the sandbox itself (its shell files and its own keys); null when the server is too old to say. */
    suspend fun envNames(): List<String>? = withContext(Dispatchers.IO) {
        client(15).newCall(req("/env/names").get().build()).execute().use { r ->
            if (r.code == 404) return@use null
            if (!r.isSuccessful) throw LlmError("Cloud ${r.code}")
            (AppJsonLenient.parseToJsonElement(r.body?.string().orEmpty()) as? JsonObject)?.get("names")?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }
        }
    }

    suspend fun serverVersion(): Int? = withContext(Dispatchers.IO) {
        runCatching {
            client(15).newCall(req("/health").get().build()).execute().use { r ->
                if (!r.isSuccessful) null
                else (AppJsonLenient.parseToJsonElement(r.body?.string().orEmpty()) as? JsonObject)?.get("version")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
            }
        }.getOrNull()
    }

    /**
     * The user's own sandbox runs whatever exec_server.py they once copied there. When it is older than the one inside this app,
     * the new one is put in its place and the server restarts itself (same file, folder, port and login settings), so a fix never
     * waits for the user to update it by hand. Tried once per address per app run. True when the sandbox now runs the new version.
     */
    suspend fun updateServerIfOld(busyHere: Boolean = false, force: Boolean = false, onStatus: suspend (String) -> Unit = {}): Boolean {
        val one = updating.getOrPut(base) { kotlinx.coroutines.sync.Mutex() }
        one.lock()
        try { return updateNow(busyHere, force, onStatus) } finally { one.unlock() }
    }

    private suspend fun updateNow(busyHere: Boolean, force: Boolean, onStatus: suspend (String) -> Unit): Boolean {
        val script = bundledScript?.invoke() ?: run { lastUpdateError = "no bundled script"; return false }
        val want = Regex("VERSION = \"(\\d+)\"").find(script)?.groupValues?.get(1)?.toIntOrNull() ?: run { lastUpdateError = "no version in bundled script"; return false }
        val have = serverVersion() ?: run { lastUpdateError = "the sandbox does not report a version"; return false }
        if (have >= want) { lastUpdateError = "up to date (have v$have, app has v$want)"; return false }
        // a restart would cut off a task that is running there (it lives in the server's memory): the update waits for a quiet moment
        // a server that counts its own running tasks is trusted; an older one that does not is asked about through this phone's own rows
        val running = serverBusy() ?: if (busyHere) 1 else 0
        if (running > 0) { lastUpdateError = "the sandbox is busy with a task; updating later"; return false }
        val last = updateTried[base]
        if (!force && last != null && System.currentTimeMillis() - last < RETRY_UPDATE_MS) { lastUpdateError = "already tried for $base a moment ago"; return false }
        updateTried[base] = System.currentTimeMillis()
        onStatus("Updating the Zauric server on your sandbox (v$have to v$want)...")
        return try {
            upload(NEW_SCRIPT, script.toByteArray())
            // the old server is stopped a moment after it answers; if the answer itself is lost, the polling below still tells
            // without the user's keys: the restarted server would otherwise keep them in its own environment for good
            val r = try { exec(RESTART, 30, withKeys = false) } catch (e: java.io.IOException) { ExecResult(-1, "", e.toString()) }
            var ok = false
            for (i in 0 until 40) { kotlinx.coroutines.delay(750); if ((serverVersion() ?: 0) >= want) { ok = true; break } }
            if (!ok) lastUpdateError = "restart did not come back as v$want (exit ${r.exit}: ${(r.stdout + r.stderr).take(300)}; now ${serverVersion()})"
            ok
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { lastUpdateError = e.toString(); false }
    }

    /** null when the exec server answers; otherwise a plain reason (wrong login, tunnel up but nothing behind it, wrong address, no network). */
    suspend fun healthProblem(): String? = withContext(Dispatchers.IO) {
        try {
            client(15).newCall(req("/health").get().build()).execute().use { r ->
                val t = r.body?.string().orEmpty()
                when {
                    r.isSuccessful && t.contains("ok") -> null
                    r.code == 401 || r.code == 403 -> "the login was refused (HTTP ${r.code}): the sandbox username/password in Settings are missing or wrong (the username is case-sensitive: type it exactly as on the tunnel), or the tunnel has its own login (for example ngrok --basic-auth) that does not match"
                    "ERR_NGROK" in t || r.code in setOf(502, 503, 504) -> "the tunnel is up but nothing answers behind it (HTTP ${r.code}): exec_server.py is not running on your machine, or it listens on another port"
                    r.code == 404 -> {
                        val other = r.header("Server").orEmpty().takeIf { it.isNotBlank() }
                        "this address is not the Zauric exec server (HTTP 404${other?.let { ", it is answering as $it" }.orEmpty()}): the tunnel points at another program. Zauric works with its own server and with web terminals (ttyd, GoTTY, Jupyter); for anything else run exec_server.py (the one inside the Zauric app files) and point the tunnel at its port (8787 unless AURA_PORT is set)"
                    }
                    else -> "unexpected answer (HTTP ${r.code}): ${t.take(120).trim()}"
                }
            }
        } catch (e: TermBridgeError) {
            e.message
        } catch (e: Exception) {
            if (TermBridges.isTerminal(base)) "the web terminal at this address could not be used (${e.javaClass.simpleName}: ${e.message?.take(160)})"
            else "no connection to the tunnel (${e.javaClass.simpleName}: ${e.message?.take(100)}): check the address and that your phone has internet to reach it"
        }
    }

    private suspend fun json(path: String, body: JsonObject, readSeconds: Long): JsonElement = withContext(Dispatchers.IO) {
        val r = req(path).post(body.toString().toRequestBody(Http.JSON)).build()
        client(readSeconds).newCall(r).execute().use { resp ->
            val t = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw CloudClient.refused(resp.code, t)
            AppJsonLenient.parseToJsonElement(t)
        }
    }

    /** window mode: the sandbox runs the agent loop; the phone starts a task, asks for new events, and deletes it when read */
    suspend fun agentStart(body: JsonObject): String = json("/agent/start", body, 30).jsonObject["task"]!!.jsonPrimitive.content

    suspend fun agentEvents(task: String, after: Int): AgentPoll = withContext(Dispatchers.IO) {
        val enc = java.net.URLEncoder.encode(task, "UTF-8")
        client(30).newCall(req("/agent/events?task=$enc&after=$after").get().build()).execute().use { r ->
            val t = r.body?.string().orEmpty()
            if (r.code == 404 && !away(404, t)) throw TaskGone()
            if (!r.isSuccessful) throw CloudClient.refused(r.code, t)
            val o = AppJsonLenient.parseToJsonElement(t).jsonObject
            AgentPoll((o["events"] as? JsonArray).orEmpty().map { it.jsonObject }, o["done"]?.jsonPrimitive?.booleanOrNull == true, o["next"]?.jsonPrimitive?.intOrNull ?: after,
                o["live"]?.jsonPrimitive?.contentOrNull.orEmpty(), (o["unread"] as? JsonArray).orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull },
                (o["asks"] as? JsonArray).orEmpty().mapNotNull { a ->
                    val j = a as? JsonObject ?: return@mapNotNull null
                    val id = j["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    RelayAsk(id, j["url"]?.jsonPrimitive?.contentOrNull.orEmpty(), j["kind"]?.jsonPrimitive?.contentOrNull ?: "model",
                        j["name"]?.jsonPrimitive?.contentOrNull.orEmpty(), j["args"] as? JsonObject, j["call"]?.jsonPrimitive?.contentOrNull.orEmpty())
                }, (o["phone"] as? JsonPrimitive)?.booleanOrNull, (o["tunnel"] as? JsonPrimitive)?.booleanOrNull == true, o["web"] as? JsonObject, o["ctx"] as? JsonObject)
        }
    }

    /** the request body of a model call the sandbox waits for the phone to make; null when it was answered or the task ended */
    suspend fun llmRequest(task: String, id: String): JsonObject? = withContext(Dispatchers.IO) {
        val enc = java.net.URLEncoder.encode(task, "UTF-8"); val i = java.net.URLEncoder.encode(id, "UTF-8")
        client(120).newCall(req("/agent/llm_req?task=$enc&id=$i").get().build()).execute().use { r ->
            if (r.code == 404) return@use null
            val t = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw CloudClient.refused(r.code, t)
            AppJsonLenient.parseToJsonElement(t).jsonObject
        }
    }

    /** what the sandbox's browser wants this phone to carry now (waits up to [wait] seconds); null from an older sandbox without it */
    suspend fun tunnelPull(wait: Int): JsonObject? = withContext(Dispatchers.IO) {
        client(wait + 20L).newCall(req("/tunnel/pull?wait=$wait").get().build()).execute().use { r ->
            if (r.code == 404) return@use null
            val t = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw CloudClient.refused(r.code, t)
            AppJsonLenient.parseToJsonElement(t).jsonObject
        }
    }

    /** what this phone did for the sandbox's browser: connections it opened, bytes from the sites, connections that closed */
    suspend fun tunnelPush(body: JsonObject) { json("/tunnel/push", body, 60) }

    /** the provider's answer (status and body as it came) or why the phone could not get one */
    suspend fun llmAnswer(task: String, id: String, code: Int, text: String?, error: String?, err: Boolean = false): Boolean =
        json("/agent/llm_answer", buildJsonObject {
            put("task", task); put("id", id); put("code", code)
            text?.let { put("text", it) }; error?.let { put("error", it) }
            if (err) put("err", true)
        }, 120).jsonObject["ok"]?.jsonPrimitive?.booleanOrNull == true

    /** The background jobs the agent started in this chat (dev servers, long builds): running or recently finished. Empty on an older server. */
    suspend fun bgList(chat: String): List<BgJob> = withContext(Dispatchers.IO) {
        val enc = java.net.URLEncoder.encode(chat, "UTF-8")
        client(15).newCall(req("/bg/list?chat=$enc").get().build()).execute().use { r ->
            if (!r.isSuccessful) return@use emptyList()
            ((AppJsonLenient.parseToJsonElement(r.body?.string().orEmpty()) as? JsonObject)?.get("jobs") as? JsonArray).orEmpty().mapNotNull { BgJob.of(it as? JsonObject) }
        }
    }

    suspend fun bgStop(id: String): Boolean = withContext(Dispatchers.IO) {
        val body = buildJsonObject { put("id", id) }.toString().toRequestBody(Http.JSON)
        client(20).newCall(req("/bg/stop").post(body).build()).execute().use { it.isSuccessful }
    }

    /** Hands a message to a running task, which reads it after its current step. False when the task already ended. */
    /** [content]: the whole message for the model when it has files or photos (text with the files' paths, image parts) */
    suspend fun agentSay(task: String, text: String, content: JsonElement? = null): Boolean = withContext(Dispatchers.IO) {
        val body = buildJsonObject { put("task", task); put("text", text); if (content != null) put("content", content) }.toString().toRequestBody(Http.JSON)
        client(20).newCall(req("/agent/say").post(body).build()).execute().use { r ->
            if (r.code == 404) {
                val t = r.body?.string().orEmpty()
                if (t.contains("unknown task")) throw TaskGone() else throw LlmError("This sandbox runs an older Zauric server that cannot take messages during a task.", 404)
            }
            val t = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw CloudClient.refused(r.code, t)
            (AppJsonLenient.parseToJsonElement(t) as? JsonObject)?.get("ok")?.jsonPrimitive?.booleanOrNull == true
        }
    }

    /** The browser of a sandbox task, for the live view. Null when the server is older or does not know the task. */
    suspend fun agentScreen(task: String, page: Boolean = true, have: String = ""): LiveScreen? = withContext(Dispatchers.IO) {
        val enc = java.net.URLEncoder.encode(task, "UTF-8")
        val known = if (have.isNotBlank()) "&have=" + java.net.URLEncoder.encode(have, "UTF-8") else ""
        client(30).newCall(req("/agent/screen?task=$enc&page=${if (page) 1 else 0}$known").get().build()).execute().use { r ->
            if (!r.isSuccessful) return@use null
            val o = (AppJsonLenient.parseToJsonElement(r.body?.string().orEmpty()) as? JsonObject) ?: return@use null
            fun s(k: String) = o[k]?.jsonPrimitive?.contentOrNull.orEmpty()
            LiveScreen(o["on"]?.jsonPrimitive?.booleanOrNull == true, s("img"), o["at"]?.jsonPrimitive?.longOrNull ?: 0, s("url"), s("title"),
                o["user"]?.jsonPrimitive?.booleanOrNull == true, s("ask"), o["done"]?.jsonPrimitive?.booleanOrNull == true,
                s("sig"), o["same"]?.jsonPrimitive?.booleanOrNull == true)
        }
    }

    /** The user takes the browser (the agent's browser steps wait) or hands it back. True when the server took it. */
    suspend fun agentHandoff(task: String, on: Boolean): Boolean =
        json("/agent/handoff", buildJsonObject { put("task", task); put("on", on) }, 20).jsonObject["ok"]?.jsonPrimitive?.booleanOrNull == true

    /** A tap (x and y as parts of the page, 0 to 1), typed text, a key, a scroll, back or an address, while the user has the browser. */
    suspend fun agentScreenInput(task: String, input: JsonObject): Boolean =
        json("/agent/screen_input", buildJsonObject { put("task", task); input.forEach { (k, v) -> put(k, v) } }, 60).jsonObject["ok"]?.jsonPrimitive?.booleanOrNull == true

    /** The Company's Pause ("pause": no new ticket starts, the running ones stop at their next step) or its undo ("go"). */
    suspend fun agentCompany(task: String, action: String): Boolean =
        json("/agent/company", buildJsonObject { put("task", task); put("action", action) }, 20).jsonObject["ok"]?.jsonPrimitive?.booleanOrNull == true

    suspend fun agentCancel(task: String) { json("/agent/cancel", buildJsonObject { put("task", task) }, 15) }
    suspend fun agentDelete(task: String) { json("/agent/delete", buildJsonObject { put("task", task) }, 15) }

    /** the token and every key this client sends: none of them is ever shown in an output */
    private fun secrets(): List<String> = (listOf(pat) + keyEnv().values).filter { it.length >= 8 }.distinct().sortedByDescending { it.length }
    private fun mask(t: String, s: List<String> = secrets()) = s.fold(t) { acc, v -> acc.replace(v, if (v == pat) "***" else "[hidden]") }
    /** how much of the end of [masked] could still be the start of a secret (held back until the next piece of output) */
    private fun heldBack(masked: String, s: List<String>): Int {
        var keep = 0
        for (v in s) for (k in minOf(masked.length, v.length - 1) downTo keep + 1) {
            if (v.startsWith(masked.substring(masked.length - k))) { keep = k; break }
        }
        return keep
    }

    /** The user's own Codespace PAT is passed as GH_TOKEN so `gh` and git inside the codespace act as that user; on the user's own sandbox their keys go along. */
    private fun body(cmd: String, timeoutSec: Int, cwd: String?, env: Map<String, String>, withKeys: Boolean = true) = buildJsonObject {
        put("cmd", cmd); put("timeout", timeoutSec); cwd?.let { put("cwd", it) }
        putJsonObject("env") {
            // an empty token is never sent: it would blank one the user set on the sandbox
            if (pat.isNotBlank()) { put("GH_TOKEN", pat); put("GITHUB_TOKEN", pat) }
            val keys = if (withKeys) keyEnv() else emptyMap()
            keys.forEach { (k, v) -> put(k, v) }
            if (!keys["GH_TOKEN"].isNullOrBlank()) GIT_HELPER.forEach { (k, v) -> put(k, v) }
            env.forEach { (k, v) -> put(k, v) }
        }
    }

    suspend fun exec(cmd: String, timeoutSec: Int = 300, cwd: String? = null, env: Map<String, String> = emptyMap(), withKeys: Boolean = true): ExecResult {
        val j = json("/exec", body(cmd, timeoutSec, cwd, env, withKeys), timeoutSec + 30L).jsonObject
        return ExecResult(
            j["exit"]?.jsonPrimitive?.intOrNull ?: -1, mask(j["stdout"]?.jsonPrimitive?.contentOrNull.orEmpty()),
            mask(j["stderr"]?.jsonPrimitive?.contentOrNull.orEmpty()),
        )
    }

    private class JobGone : Exception("job unknown; the server may have restarted")
    private class PollResult(val done: Boolean, val exit: Int?, val offset: Int, val output: String)

    private suspend fun execStart(cmd: String, timeoutSec: Int, cwd: String?, env: Map<String, String>): String =
        json("/exec_start", body(cmd, timeoutSec, cwd, env), 30).jsonObject["job_id"]!!.jsonPrimitive.content

    private suspend fun execPoll(jobId: String, offset: Int): PollResult = withContext(Dispatchers.IO) {
        val enc = java.net.URLEncoder.encode(jobId, "UTF-8")
        client(60).newCall(req("/exec_poll?job=$enc&offset=$offset").get().build()).execute().use { r ->
            val t = r.body?.string().orEmpty()
            if (r.code == 404 && !away(404, t)) throw JobGone()
            if (!r.isSuccessful) throw CloudClient.refused(r.code, t)
            val o = AppJsonLenient.parseToJsonElement(t).jsonObject
            PollResult(o["done"]?.jsonPrimitive?.booleanOrNull == true, o["exit"]?.jsonPrimitive?.intOrNull, o["offset"]?.jsonPrimitive?.intOrNull ?: offset, o["output"]?.jsonPrimitive?.contentOrNull.orEmpty())
        }
    }

    /**
     * Runs a command as a job on the server (codespace or the user's own sandbox) and reports output as it is produced.
     * The job runs in its own thread on the server, detached from this connection, so it keeps going - and finishes -
     * even if the phone's own network or hotspot drops for a while; this just keeps asking "is it done yet" and quietly
     * retries on a network error instead of failing the whole command. Falls back to the older streaming/one-shot
     * endpoints against a server that predates job polling.
     */
    suspend fun execStream(cmd: String, timeoutSec: Int = 300, cwd: String? = null, env: Map<String, String> = emptyMap(), onChunk: (String) -> Unit): ExecResult =
        withContext(Dispatchers.IO) {
            val jobId = try {
                execStart(cmd, timeoutSec, cwd, env)
            } catch (e: LlmError) {
                if (e.message?.startsWith("Cloud 404") == true) return@withContext execStreamLegacy(cmd, timeoutSec, cwd, env, onChunk)
                throw e
            }
            val full = StringBuilder()
            var pending = StringBuilder()
            val sec = secrets()
            var offset = 0
            var netFails = 0
            val deadline = System.currentTimeMillis() + (timeoutSec + 60) * 1000L
            while (true) {
                val poll = try {
                    execPoll(jobId, offset)
                } catch (e: JobGone) {
                    throw LlmError("The sandbox lost track of this job (it probably restarted). It may or may not have finished; try the command again.")
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // a network blip on the phone's side, not a failure of the job itself: it keeps running on the
                    // server regardless, so just keep asking instead of losing the whole command over it
                    netFails++
                    if (System.currentTimeMillis() > deadline) throw LlmError("Lost the connection to the sandbox and could not reconnect in time: ${e.message}")
                    delay(minOf(2000L * netFails, 15_000L)); continue
                }
                netFails = 0
                if (poll.output.isNotEmpty()) {
                    offset = poll.offset
                    // mask first, then hold back only a tail that could still be the start of a key
                    val masked = mask(pending.toString() + poll.output, sec)
                    val keep = heldBack(masked, sec)
                    val safe = masked.substring(0, masked.length - keep)
                    pending = StringBuilder(masked.substring(masked.length - keep))
                    if (safe.isNotEmpty()) { full.append(safe); onChunk(safe) }
                }
                if (poll.done) {
                    // everything is read: the server can forget the job and its output now (best effort, it also expires on its own)
                    runCatching { json("/exec_delete", buildJsonObject { put("job", jobId) }, 15) }
                    if (pending.isNotEmpty()) { val m = mask(pending.toString(), sec); full.append(m); onChunk(m) }
                    return@withContext ExecResult(poll.exit ?: -1, full.toString(), "")
                }
                delay(700)
            }
            @Suppress("UNREACHABLE_CODE") ExecResult(-1, "", "")
        }

    private suspend fun execStreamLegacy(cmd: String, timeoutSec: Int, cwd: String?, env: Map<String, String>, onChunk: (String) -> Unit): ExecResult =
        withContext(Dispatchers.IO) {
            val req = req("/exec_stream").post(body(cmd, timeoutSec, cwd, env).toString().toRequestBody(Http.JSON)).build()
            val call = client(timeoutSec + 30L).newCall(req)
            val handle = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]!!.invokeOnCompletion { if (it != null) call.cancel() }
            try {
                call.execute().use { resp ->
                    if (resp.code == 404) {
                        val r = exec(cmd, timeoutSec, cwd, env)
                        onChunk(r.render()); return@withContext r
                    }
                    if (!resp.isSuccessful) throw CloudClient.refused(resp.code, resp.body?.string().orEmpty())
                    val full = StringBuilder()
                    var pending = StringBuilder()
                    val sec = secrets()
                    var exit = -1
                    val src = resp.body!!.source()
                    while (true) {
                        val line = src.readUtf8Line() ?: break
                        val o = runCatching { AppJsonLenient.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: continue
                        o["o"]?.jsonPrimitive?.contentOrNull?.let { chunk ->
                            val masked = mask(pending.toString() + chunk, sec)
                            val keep = heldBack(masked, sec)
                            val safe = masked.substring(0, masked.length - keep)
                            pending = StringBuilder(masked.substring(masked.length - keep))
                            if (safe.isNotEmpty()) { full.append(safe); onChunk(safe) }
                        }
                        o["exit"]?.jsonPrimitive?.intOrNull?.let { exit = it }
                    }
                    if (pending.isNotEmpty()) { val m = mask(pending.toString(), sec); full.append(m); onChunk(m) }
                    ExecResult(exit, full.toString(), "")
                }
            } finally { handle.dispose() }
        }

    suspend fun download(path: String): ByteArray = withContext(Dispatchers.IO) {
        val enc = java.net.URLEncoder.encode(path, "UTF-8")
        client(120).newCall(req("/file?path=$enc").get().build()).execute().use { r ->
            if (!r.isSuccessful) throw CloudClient.refused(r.code, r.body?.string().orEmpty(), "Download failed")
            r.body!!.bytes()
        }
    }

    /** a file from the sandbox straight to [dest], without holding it all in memory (an APK can be large) */
    suspend fun downloadTo(path: String, dest: java.io.File) = withContext(Dispatchers.IO) {
        val enc = java.net.URLEncoder.encode(path, "UTF-8")
        client(300).newCall(req("/file?path=$enc").get().build()).execute().use { r ->
            if (!r.isSuccessful) throw CloudClient.refused(r.code, r.body?.string().orEmpty(), "Download failed")
            dest.outputStream().use { out -> r.body!!.byteStream().copyTo(out) }
        }
    }

    suspend fun upload(path: String, bytes: ByteArray) = withContext(Dispatchers.IO) {
        val enc = java.net.URLEncoder.encode(path, "UTF-8")
        client(120).newCall(req("/file?path=$enc").put(bytes.toRequestBody()).build()).execute().use { r ->
            if (!r.isSuccessful) throw CloudClient.refused(r.code, r.body?.string().orEmpty(), "Upload failed")
        }
    }

    /** a file from the phone, sent without holding it all in memory */
    suspend fun uploadFile(path: String, file: java.io.File) = withContext(Dispatchers.IO) {
        val enc = java.net.URLEncoder.encode(path, "UTF-8")
        client(300).newCall(req("/file?path=$enc").put(file.asRequestBody()).build()).execute().use { r ->
            if (!r.isSuccessful) throw CloudClient.refused(r.code, r.body?.string().orEmpty(), "Upload failed")
        }
    }

    suspend fun mcpTools(): String = withContext(Dispatchers.IO) {
        client(330).newCall(req("/mcp/tools").get().build()).execute().use { r ->
            val t = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw LlmError("MCP ${r.code}: ${t.take(300)}")
            (AppJsonLenient.parseToJsonElement(t) as JsonArray).joinToString("\n") {
                "- ${it.jsonObject["name"]?.jsonPrimitive?.content}: ${it.jsonObject["description"]?.jsonPrimitive?.content} schema=${it.jsonObject["inputSchema"]}"
            }.take(7000)
        }
    }

    suspend fun mcpCall(name: String, args: JsonObject): String =
        json("/mcp/call", buildJsonObject { put("name", name); put("arguments", args) }, 200).jsonObject["result"]?.jsonPrimitive?.contentOrNull.orEmpty()
}

/** Codespace lifecycle through the official REST API (the phone cannot run the gh CLI or ssh). */
class Codespaces(
    private val pat: String,
    private val api: String = "https://api.github.com",
    private val portUrl: (String, Int) -> String = { n, p -> "https://$n-$p.app.github.dev" },
    private val pollMs: Long = 5000,
) {
    private val gh = GitHub(pat, api)

    companion object {
        const val REPO = "aura-workspace"
        const val EXEC_PORT = 8787

        /** Verifies a classic PAT: valid, has the codespace scope, and can call GET /user/codespaces. Returns the login. */
        suspend fun verify(pat: String, api: String = "https://api.github.com"): String {
            val gh = GitHub(pat, api)
            val (login, scopes) = gh.userWithScopes()
            if (scopes != null) {
                val have = scopes.split(",").map { it.trim() }
                if ("codespace" !in have) throw GhError(403, "This token is valid but has no 'codespace' permission. Create a classic token with the codespace and repo scopes.")
            }
            try {
                gh.call("GET", "/user/codespaces?per_page=1")
            } catch (e: GhError) {
                if (e.code == 401) throw GhError(401, "Bad credentials: GitHub rejected this token.")
                throw GhError(e.code, "This token cannot use Codespaces (${e.message}). Give it the codespace and repo scopes.")
            }
            return login
        }
    }

    suspend fun login() = gh.login()

    /** Creates the private workspace repo and keeps its devcontainer files current. Returns "owner/aura-workspace". */
    suspend fun ensureWorkspace(files: Map<String, String>): String {
        val full = "${gh.login()}/$REPO"
        try {
            gh.call("GET", "/repos/$full")
        } catch (e: GhError) {
            if (e.code != 404) throw e
            gh.call("POST", "/user/repos", buildJsonObject {
                put("name", REPO); put("description", "Zauric cloud workspace"); put("private", true); put("auto_init", true)
            })
            delay(pollMs.coerceAtMost(2000))
        }
        for ((path, content) in files) {
            var sha: String? = null
            var same = false
            try {
                val cur = gh.call("GET", "/repos/$full/contents/$path").jsonObject
                sha = cur["sha"]?.jsonPrimitive?.contentOrNull
                same = String(Base64.getMimeDecoder().decode(cur["content"]?.jsonPrimitive?.contentOrNull.orEmpty())) == content
            } catch (e: GhError) {
                if (e.code != 404) throw e
            }
            if (!same) gh.call("PUT", "/repos/$full/contents/$path", buildJsonObject {
                put("message", "Zauric: update $path")
                put("content", Base64.getEncoder().encodeToString(content.toByteArray()))
                sha?.let { put("sha", it) }
            })
        }
        return full
    }

    private suspend fun state(name: String) = gh.call("GET", "/user/codespaces/$name").jsonObject["state"]?.jsonPrimitive?.contentOrNull.orEmpty()

    private suspend fun waitFor(name: String, want: String, maxMs: Long, onStatus: (String) -> Unit = {}) {
        var waited = 0L
        var lastNote = -1L
        while (true) {
            val s = state(name)
            if (s == want) return
            if (waited / 10_000 != lastNote) { lastNote = waited / 10_000; onStatus("Codespace is $s, waiting for $want (${waited / 1000}s so far; the first start can take a few minutes)") }
            if (s == "Failed" || s == "Deleted") throw LlmError("Codespace $name is $s")
            if (waited >= maxMs) throw LlmError("Codespace $name did not reach $want in time (state $s)")
            delay(pollMs); waited += pollMs
        }
    }

    /** Equivalent of: gh codespace list, then start the stopped one or create a new one. Returns the codespace name. */
    suspend fun ensureRunning(repoFull: String, maxMs: Long = 480_000, onStatus: (String) -> Unit = {}): String {
        val list = (gh.call("GET", "/user/codespaces?per_page=100").jsonObject["codespaces"] as? JsonArray).orEmpty()
            .map { it.jsonObject }
            .filter { it["repository"]?.jsonObject?.get("full_name")?.jsonPrimitive?.contentOrNull.equals(repoFull, true) }
        val cs = list.firstOrNull { it["state"]?.jsonPrimitive?.contentOrNull == "Available" }
            ?: list.firstOrNull { it["state"]?.jsonPrimitive?.contentOrNull in setOf("Shutdown", "ShuttingDown", "Starting", "Queued", "Provisioning") }
        if (cs != null) {
            val name = cs["name"]!!.jsonPrimitive.content
            when (cs["state"]!!.jsonPrimitive.content) {
                "Available" -> {}
                "Shutdown" -> gh.call("POST", "/user/codespaces/$name/start")
                "ShuttingDown" -> { waitFor(name, "Shutdown", maxMs, onStatus); gh.call("POST", "/user/codespaces/$name/start") }
            }
            waitFor(name, "Available", maxMs, onStatus)
            return name
        }
        onStatus("Creating a new codespace (the very first time takes the longest)...")
        val created = gh.call("POST", "/repos/$repoFull/codespaces", buildJsonObject {
            put("display_name", "aura-workspace"); put("idle_timeout_minutes", 10)
        }).jsonObject
        val name = created["name"]!!.jsonPrimitive.content
        waitFor(name, "Available", maxMs, onStatus)
        return name
    }

    /** Equivalent of: gh codespace stop -c NAME. */
    suspend fun stop(name: String) {
        gh.call("POST", "/user/codespaces/$name/stop")
    }

    fun client(name: String) = CloudClient(portUrl(name, EXEC_PORT), pat)

    suspend fun waitHealthy(c: CloudClient, maxMs: Long = 240_000, onStatus: (String) -> Unit = {}) {
        var waited = 0L
        while (!c.health()) {
            if (waited % 10_000 < pollMs) onStatus("Codespace is up, starting its command server (${waited / 1000}s)...")
            if (waited >= maxMs) throw LlmError("The codespace is running but its exec server did not answer. Check the port 8787 forwarding.")
            delay(pollMs); waited += pollMs
        }
    }
}
