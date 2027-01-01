package com.aura.agent.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class GhError(val code: Int, msg: String) : Exception(msg)

class GitHub(private val token: String, private val api: String = "https://api.github.com") {
    private fun builder(path: String) = Request.Builder()
        .url(if (path.startsWith("http")) path else "$api$path")
        .header("Authorization", "Bearer ${token.trim()}")
        .header("Accept", "application/vnd.github+json")
        .header("X-GitHub-Api-Version", "2022-11-28")
        .header("User-Agent", "Zauric-Agent")

    companion object {
        /** base of the exponential backoff for retrying temporary GitHub errors (tests make it tiny) */
        var backoffMs = 600L
        private val temporary = setOf(429, 500, 502, 503, 504)
    }

    /** Reads (GET) are retried 2 times with exponential backoff on 429 and temporary 5xx or network errors; writes are never repeated. */
    suspend fun call(method: String, path: String, body: JsonElement? = null, accept: String? = null): JsonElement = withContext(Dispatchers.IO) {
        val rb = body?.let { it.toString().toRequestBody(Http.JSON) } ?: if (method == "GET" || method == "HEAD") null else "{}".toRequestBody(Http.JSON)
        val req = builder(path).also { if (accept != null) it.header("Accept", accept) }.method(method, rb).build()
        var attempt = 0
        while (true) {
            try {
                Http.client.newCall(req).execute().use { r ->
                    val text = r.body?.string().orEmpty()
                    if (r.code in temporary && method == "GET" && attempt < 2) {
                        val hinted = r.header("Retry-After")?.toLongOrNull()?.times(1000)
                        attempt++
                        kotlinx.coroutines.delay((hinted ?: (backoffMs shl (attempt - 1))).coerceIn(10, 20_000))
                        return@use
                    }
                    if (!r.isSuccessful) {
                        val j = runCatching { AppJsonLenient.parseToJsonElement(text) as? JsonObject }.getOrNull()
                        val msg = (j?.get("message") as? JsonPrimitive)?.contentOrNull ?: text.take(300)
                        val extra = j?.get("errors")?.toString()?.take(300).orEmpty()
                        throw GhError(r.code, "GitHub ${r.code}: $msg $extra".trim())
                    }
                    return@withContext if (text.isBlank()) JsonNull else AppJsonLenient.parseToJsonElement(text)
                }
            } catch (e: java.io.IOException) {
                if (method != "GET" || attempt >= 2) throw GhError(0, "Could not reach GitHub (${e.message}). Check the connection and try again.")
                attempt++
                kotlinx.coroutines.delay((backoffMs shl (attempt - 1)).coerceIn(10, 20_000))
            }
        }
        @Suppress("UNREACHABLE_CODE") JsonNull
    }

    /** Downloads a binary resource (for example a repository tarball), following redirects, capped in size. */
    suspend fun bytes(path: String, maxBytes: Int = 60 * 1024 * 1024, accept: String? = null): ByteArray = withContext(Dispatchers.IO) {
        Http.client.newCall(builder(path).also { if (accept != null) it.header("Accept", accept) }.get().build()).execute().use { r ->
            if (!r.isSuccessful) throw GhError(r.code, "GitHub ${r.code}: ${r.body?.string().orEmpty().take(200)}")
            val len = r.body?.contentLength() ?: -1
            if (len > maxBytes) throw GhError(413, "The repository is larger than ${maxBytes / 1024 / 1024} MB.")
            r.body!!.bytes().also { if (it.size > maxBytes) throw GhError(413, "The repository is larger than ${maxBytes / 1024 / 1024} MB.") }
        }
    }

    suspend fun raw(path: String): String = withContext(Dispatchers.IO) {
        Http.client.newCall(builder(path).get().build()).execute().use { r ->
            val t = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw GhError(r.code, "GitHub ${r.code}: ${t.take(200)}")
            t
        }
    }

    /** Returns login and the X-OAuth-Scopes header (null for fine-grained tokens). */
    suspend fun userWithScopes(): Pair<String, String?> = withContext(Dispatchers.IO) {
        Http.client.newCall(builder("/user").get().build()).execute().use { r ->
            val t = r.body?.string().orEmpty()
            if (!r.isSuccessful) {
                val m = runCatching { (AppJsonLenient.parseToJsonElement(t) as JsonObject)["message"]?.jsonPrimitive?.content }.getOrNull()
                throw GhError(r.code, if (r.code == 401) "Bad credentials: GitHub rejected this token." else "GitHub ${r.code}: ${m ?: t.take(150)}")
            }
            (AppJsonLenient.parseToJsonElement(t) as JsonObject)["login"]!!.jsonPrimitive.content to r.header("X-OAuth-Scopes")
        }
    }

    suspend fun login(): String = (call("GET", "/user") as JsonObject)["login"]!!.jsonPrimitive.content
}

