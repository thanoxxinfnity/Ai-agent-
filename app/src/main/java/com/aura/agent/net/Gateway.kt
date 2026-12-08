package com.aura.agent.net

import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

class GatewayTask(val id: String, val status: String, val result: String?, val error: String?, val thinking: String? = null) {
    val done get() = status == "completed" || status == "failed"
    val failed get() = status == "failed"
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

    /** The address to use, or null. The request carries the user's provider key, so only https (or this phone itself) is accepted. */
    fun normalize(raw: String): String? {
        val u = raw.trim().trimEnd('/').toHttpUrlOrNull() ?: return null
        val local = u.host == "localhost" || u.host == "127.0.0.1" || u.host == "::1" || u.host == "[::1]"
        if (u.scheme != "https" && !(u.scheme == "http" && local)) return null
        return u.toString().trimEnd('/')
    }

    fun problem(raw: String): String? = when {
        raw.isBlank() -> null
        normalize(raw) == null -> "The gateway address must start with https:// (http:// only for this phone itself)."
        else -> null
    }

    /** The body the gateway expects. Only chat roles are sent; the provider key goes to this server for the task and is not stored by Aura anywhere new. */
    fun body(messages: List<Pair<String, String>>, p: com.aura.agent.data.Provider, model: String, searchUrl: String, mcpUrl: String): JsonObject = buildJsonObject {
        putJsonArray("messages") { messages.forEach { (r, c) -> add(buildJsonObject { put("role", r); put("content", c) }) } }
        putJsonObject("provider") {
            put("baseUrl", p.baseUrl); put("apiKey", p.apiKey); put("model", model)
            putJsonObject("headers") { p.headers.forEach { (k, v) -> put(k, v) } }
        }
        if (searchUrl.isNotBlank()) put("searchUrl", searchUrl)
        if (mcpUrl.isNotBlank()) put("mcpUrl", mcpUrl)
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

    private fun errorOf(o: JsonObject?, code: Int): String =
        (o?.get("error") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: "The gateway answered HTTP $code."

    /** Queues the job and returns its task id. */
    suspend fun submit(base: String, body: JsonObject): String = run {
        val url = normalize(base) ?: throw GatewayException("The gateway address is not valid.")
        val req = Request.Builder().url("$url/api/tasks").header("Accept", "application/json").post(body.toString().toRequestBody(Http.JSON)).build()
        guard {
            http.newCall(req).go().use { r ->
                val o = readBody(r)
                if (r.code in 500..599 && r.code != 501) throw GatewayException(errorOf(o, r.code), network = true)   // server trouble: try again later
                if (!r.isSuccessful || (o?.get("ok") as? JsonPrimitive)?.booleanOrNull == false) throw GatewayException(errorOf(o, r.code))
                (o?.get("taskId") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: throw GatewayException("The gateway did not return a task id.")
            }
        }
    }

    /** Reads the job. When it is completed or failed the gateway deletes it, so the caller must save the result at once. */
    suspend fun fetch(base: String, taskId: String): GatewayTask = run {
        val url = normalize(base) ?: throw GatewayException("The gateway address is not valid.")
        val enc = java.net.URLEncoder.encode(taskId, "UTF-8")
        val req = Request.Builder().url("$url/api/tasks/$enc").header("Accept", "application/json").get().build()
        guard {
            http.newCall(req).go().use { r ->
                val o = readBody(r)
                if (r.code == 404) throw GatewayException("The gateway no longer has this task (it may already have been delivered or deleted).", gone = true)
                if (r.code in 500..599) throw GatewayException(errorOf(o, r.code), network = true)
                if (!r.isSuccessful) throw GatewayException(errorOf(o, r.code))
                val t = o?.get("task") as? JsonObject
                    ?: throw GatewayException(errorOf(o, r.code).takeIf { (o?.get("ok") as? JsonPrimitive)?.booleanOrNull == false } ?: "The gateway sent an answer Aura cannot read.")
                fun s(k: String) = (t[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
                GatewayTask(s("id") ?: taskId, s("status") ?: "running", s("result"), s("error"), s("thinking") ?: s("reasoning"))
            }
        }
    }
}
