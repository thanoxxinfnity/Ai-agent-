package com.aura.agent.net

import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

class GatewayArtifact(val title: String, val type: String, val language: String, val content: String)

class GatewayTask(
    val id: String, rawStatus: String, val result: String?, val error: String?, val thinking: String? = null,
    val answer: String? = null, val artifacts: List<GatewayArtifact> = emptyList(),
    /** what the cloud is doing right now ("Running: npm test"), when the gateway says */
    val activity: String? = null,
) {
    /** gateways spell it "completed", "COMPLETED", "done", "succeeded"...: one of running, completed, failed */
    val status: String = when (rawStatus.trim().lowercase()) {
        "completed", "complete", "done", "succeeded", "success", "finished" -> "completed"
        "failed", "failure", "error", "errored", "cancelled", "canceled", "expired" -> "failed"
        else -> "running"
    }
    val done get() = status == "completed" || status == "failed"
    val failed get() = status == "failed"

    /**
     * The text to save in the chat: the full answer with its artifacts as artifact tags (the chat draws them as cards).
     * A gateway that only sends the answer without the tags plus a separate artifacts list gets the tags put back.
     */
    fun chatText(): String {
        val full = result?.takeIf { it.isNotBlank() }
        if (full != null && (artifacts.isEmpty() || full.contains("<artifact", ignoreCase = true))) return full
        val base = answer?.takeIf { it.isNotBlank() } ?: full.orEmpty()
        if (artifacts.isEmpty()) return base
        return (listOf(base.trim()) + artifacts.map { a ->
            val lang = if (a.language.isNotBlank()) " language=\"${a.language.replace("\"", "")}\"" else ""
            "<artifact title=\"${a.title.replace("\"", "'")}\" type=\"${a.type.ifBlank { "code" }.replace("\"", "")}\"$lang>\n${a.content}\n</artifact>"
        }).filter { it.isNotBlank() }.joinToString("\n\n")
    }
}

/** [network] = the request never reached a decision (no signal, hotspot off): not an error to show, try again later. */
class GatewayException(msg: String, val network: Boolean = false, val gone: Boolean = false) : Exception(msg)

/**
 * Client for a Cloud Agent Gateway the user runs: POST /api/tasks queues a job, GET /api/tasks/{id} reads it back (the server then forgets it).
 * Nothing here runs by itself: callers ask when the user is looking, or when the phone is back online.
 */
object Gateway {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val http get() = Http.client.newBuilder().callTimeout(25, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build()

    /**
     * The address to use, or null. The request carries the user's provider key, so only https (or this phone itself) is accepted.
     * A login written into the address (https://user:pass@host) is taken out here and sent as a header instead, see [login].
     */
    fun normalize(raw: String): String? {
        val u = raw.trim().trimEnd('/').toHttpUrlOrNull() ?: return null
        val local = u.host == "localhost" || u.host == "127.0.0.1" || u.host == "::1" || u.host == "[::1]"
        if (u.scheme != "https" && !(u.scheme == "http" && local)) return null
        return u.newBuilder().username("").password("").build().toString().trimEnd('/')
    }

    /** The username and password written into the address (https://user:pass@host), if any. */
    fun login(raw: String): Pair<String, String>? {
        val u = raw.trim().toHttpUrlOrNull() ?: return null
        return if (u.username.isNotEmpty()) u.username to u.password else null
    }

    /** the aura_gateway.js shipped inside this app (set by App): installed on the user's sandbox when it is missing or older */
    @Volatile var bundledScript: (() -> String?)? = null
    private val installTried = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun resetInstallTries() = installTried.clear()
    @Volatile var lastInstallNote: String? = null

    fun problem(raw: String): String? = when {
        raw.isBlank() -> null
        normalize(raw) == null -> "The gateway address must start with https:// (http:// only for this phone itself)."
        else -> null
    }

    /** The body the gateway expects. Only chat roles are sent; the provider key goes to this server for the task and is not stored by Zauric anywhere new. */
    fun body(messages: List<Pair<String, String>>, p: com.aura.agent.data.Provider, model: String, searchUrl: String, mcpUrl: String, sandboxTools: Boolean = false, env: Map<String, String> = emptyMap()): JsonObject = buildJsonObject {
        putJsonArray("messages") { messages.forEach { (r, c) -> add(buildJsonObject { put("role", r); put("content", c) }) } }
        putJsonObject("provider") {
            put("baseUrl", p.baseUrl); put("apiKey", p.apiKey); put("model", model)
            putJsonArray("fallbackModels") { Llm.fallbackModels(p, model).forEach { add(it) } }
            putJsonObject("headers") { p.headers.forEach { (k, v) -> put(k, v) } }
        }
        if (searchUrl.isNotBlank()) put("searchUrl", searchUrl)
        if (mcpUrl.isNotBlank()) put("mcpUrl", mcpUrl)
        // the instructions also travel on their own, and the gateway runs the whole loop itself: streamed, and an answer cut off by
        // the output limit is continued up to 4 times, so long answers neither time out nor stop half way
        messages.firstOrNull { it.first == "system" }?.let { put("system", it.second) }
        put("stream", true); put("autoContinue", true); put("maxContinues", 4)
        // the user's own sandbox: the cloud may also run commands and edit files there (bash, read/write/edit files)
        if (sandboxTools) put("sandboxTools", true)
        // the user's keys, as environment variables for the commands on their own sandbox (kept in memory there, never on disk)
        if (sandboxTools && env.isNotEmpty()) putJsonObject("env") { env.forEach { (k, v) -> put(k, v) } }
    }

    private suspend fun <T> guard(block: suspend () -> T): T = try { block() } catch (e: IOException) {
        throw GatewayException("Could not reach the gateway: ${e.message ?: "network error"}", network = true)
    }

    /** Runs the call so that cancelling the coroutine (screen closed, app gone) cancels the network call at once. */
    private suspend fun okhttp3.Call.go(): okhttp3.Response = kotlinx.coroutines.suspendCancellableCoroutine { c ->
        c.invokeOnCancellation { runCatching { cancel() } }
        enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: IOException) { if (!c.isCancelled) c.resumeWith(Result.failure(e)) }
            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) { c.resumeWith(Result.success(response)) }
        })
    }

    private fun readBody(resp: okhttp3.Response): JsonObject? = runCatching { json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonObject }.getOrNull()

    private fun Request.Builder.auth(login: Pair<String, String>?) = apply { login?.let { (u, p) -> header("Authorization", okhttp3.Credentials.basic(u, p)) } }

    private fun errorOf(o: JsonObject?, code: Int): String =
        (o?.get("error") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: "The gateway answered HTTP $code."

    /** Queues the job and returns its task id. */
    suspend fun submit(base: String, body: JsonObject, login: Pair<String, String>? = login(base)): String = run {
        val url = normalize(base) ?: throw GatewayException("The gateway address is not valid.")
        val req = Request.Builder().url("$url/api/tasks").header("Accept", "application/json").auth(login).post(body.toString().toRequestBody(Http.JSON)).build()
        guard {
            http.newCall(req).go().use { r ->
                val o = readBody(r)
                if (r.code == 401 || r.code == 403) throw GatewayException("The gateway refused the login (HTTP ${r.code}): put the username and password in the address (https://user:pass@host) or use the same address and login as your sandbox.")
                if (r.code in 500..599 && r.code != 501) throw GatewayException(errorOf(o, r.code), network = true)   // server trouble: try again later
                if (!r.isSuccessful || (o?.get("ok") as? JsonPrimitive)?.booleanOrNull == false) throw GatewayException(errorOf(o, r.code))
                (o?.get("taskId") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: throw GatewayException("The gateway did not return a task id.")
            }
        }
    }

    /** Reads the job. When it is completed or failed the gateway deletes it, so the caller must save the result at once. */
    suspend fun fetch(base: String, taskId: String, login: Pair<String, String>? = login(base)): GatewayTask = run {
        val url = normalize(base) ?: throw GatewayException("The gateway address is not valid.")
        val enc = java.net.URLEncoder.encode(taskId, "UTF-8")
        val req = Request.Builder().url("$url/api/tasks/$enc").header("Accept", "application/json").auth(login).get().build()
        guard {
            http.newCall(req).go().use { r ->
                val o = readBody(r)
                if (r.code == 404) throw GatewayException("The gateway no longer has this task (it may already have been delivered or deleted).", gone = true)
                if (r.code in 500..599) throw GatewayException(errorOf(o, r.code), network = true)
                if (!r.isSuccessful) throw GatewayException(errorOf(o, r.code))
                val t = o?.get("task") as? JsonObject
                    ?: throw GatewayException(errorOf(o, r.code).takeIf { (o?.get("ok") as? JsonPrimitive)?.booleanOrNull == false } ?: "The gateway sent an answer Zauric cannot read.")
                fun s(k: String) = (t[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
                fun s(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull.orEmpty()
                val arts = (t["artifacts"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map {
                    GatewayArtifact(s(it, "title").ifBlank { "Untitled" }, s(it, "type"), s(it, "language"), s(it, "content").ifBlank { s(it, "body") })
                }
                GatewayTask(s("id") ?: taskId, s("status") ?: "running", s("result"), s("error"), s("thinking") ?: s("reasoning") ?: s("think"), s("answer"), arts, s("activity"))
            }
        }
    }

    /** Tells the gateway the answer is saved, so it can forget the task now instead of after a day. Best effort. */
    suspend fun delete(base: String, taskId: String, login: Pair<String, String>? = login(base)) {
        val url = normalize(base) ?: return
        val enc = java.net.URLEncoder.encode(taskId, "UTF-8")
        runCatching { http.newCall(Request.Builder().url("$url/api/tasks/$enc").auth(login).delete().build()).go().close() }
    }

    private fun versionOf(o: JsonObject?) = (o?.get("version") as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

    /**
     * When the gateway address is the user's own Zauric sandbox (exec_server.py behind a tunnel), the gateway runs next to it as
     * aura_gateway.js. A missing or older one is installed from the copy inside this app and restarted, and an exec_server too old
     * to pass /api/tasks on is updated first. Once per address per app run; any other gateway is left alone.
     */
    suspend fun ensureInstalled(base: String, login: Pair<String, String>?, onStatus: suspend (String) -> Unit = {}) {
        val url = normalize(base) ?: return
        val script = bundledScript?.invoke() ?: return
        val want = Regex("const VERSION = '(\\d+)'").find(script)?.groupValues?.get(1)?.toIntOrNull() ?: return
        if (!installTried.add(url)) return
        suspend fun get(path: String): Pair<Int, JsonObject?>? = runCatching {
            guard { http.newCall(Request.Builder().url(url + path).auth(login).get().build()).go().use { it.code to readBody(it) } }
        }.getOrNull()
        val gw = get("/api/health") ?: return
        val have = if (gw.first == 200) versionOf(gw.second) else null
        if (have != null && have >= want) { lastInstallNote = "gateway v$have is current"; return }
        // is this a Zauric sandbox at all? exec_server answers /health with its own version
        val ex = get("/health") ?: return
        val exVersion = if (ex.first == 200) versionOf(ex.second) else null
        if (exVersion == null) { lastInstallNote = "not a Zauric sandbox: left alone"; return }
        val sandbox = CloudClient(url, "", login)
        // an exec_server older than the app's own copy is updated first (it checks the version itself, once per app run)
        sandbox.updateServerIfOld(onStatus = onStatus)
        // a gateway in the middle of a task is not restarted; the next app run tries again
        if (have != null && ((gw.second?.get("running") as? JsonPrimitive)?.intOrNull ?: 0) > 0) { lastInstallNote = "gateway busy, update later"; return }
        onStatus(if (have == null) "Installing the Cloud Gateway on your sandbox..." else "Updating the Cloud Gateway on your sandbox (v$have to v$want)...")
        runCatching {
            sandbox.upload("~/aura_gateway.js", script.toByteArray())
            guard { http.newCall(Request.Builder().url("$url/gateway/restart").auth(login).post("{}".toRequestBody(Http.JSON)).build()).go().close() }
            lastInstallNote = "gateway installed (v$want)"
        }.onFailure { lastInstallNote = "install failed: $it" }
    }
}
