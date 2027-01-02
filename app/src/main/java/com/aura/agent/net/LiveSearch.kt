package com.aura.agent.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * Live web search for research: one service that asks several search engines and answers with clean JSON (no key needed; a free key
 * saved in Settings > Environment variables as [KEY] raises the daily quota). Answers are kept for a while so the same question does
 * not use the quota twice. When the quota is used up the service says how long to wait; until then it is not asked at all and the other
 * engines in [Web.search] take over. The twin for the sandbox is `grex_search` in exec_server.py.
 */
object LiveSearch {
    const val KEY = "GREXLABS_API_KEY"
    const val TTL_MS = 20 * 60_000L
    private const val KEEP = 100
    private const val MAX_BODY = 1_500_000L

    /** the user's own key, or empty; the app sets it */
    @Volatile var key: () -> String = { "" }
    /** tests turn the clock */
    @Volatile var now: () -> Long = { System.currentTimeMillis() }

    private class Kept(val at: Long, val limit: Int, val results: List<WebResult>)
    private val cache = object : LinkedHashMap<String, Kept>(32, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Kept>?) = size > KEEP
    }
    private var pausedUntil = 0L
    private var pausedKey = ""

    fun clear() = synchronized(cache) { cache.clear(); pausedUntil = 0; pausedKey = "" }

    /** Redirects are not followed, so the key never reaches another address. */
    private val client: OkHttpClient by lazy {
        Http.client.newBuilder().followRedirects(false).followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS).build()
    }

    private fun wait(ms: Long): String { val m = (ms + 59_999) / 60_000; return if (m < 90) "$m min" else "${(m + 30) / 60} h" }

    /** Seconds or a date, as the header allows; a quarter of an hour when the service does not say. */
    internal fun retryAfterMs(h: String?, now: Long): Long {
        val t = h?.trim().orEmpty()
        val ms = t.toLongOrNull()?.let { it.coerceIn(0, 172_800) * 1000 }
            ?: runCatching { Instant.from(ZonedDateTime.parse(t, DateTimeFormatter.RFC_1123_DATE_TIME)).toEpochMilli() - now }.getOrNull() ?: 900_000L
        return ms.coerceIn(1_000, 172_800_000)
    }

    suspend fun search(query: String, limit: Int = 10): List<WebResult> {
        val q = query.trim().replace(Regex("\\s+"), " ")
        if (q.isEmpty()) throw WebException("The search query is empty.")
        val base = Web.config.live.toHttpUrlOrNull() ?: return emptyList()
        val n = limit.coerceIn(1, 1000); val id = q.lowercase(); val token = key().trim()
        synchronized(cache) {
            val t = now()
            cache[id]?.let { if (t - it.at in 0 until TTL_MS && it.limit >= n) return it.results.take(n) }
            if (t < pausedUntil && token == pausedKey) throw WebException("the live search limit is reached, free again in about ${wait(pausedUntil - t)}")
        }
        val req = Request.Builder().url(base.newBuilder().addQueryParameter("q", q).addQueryParameter("limit", n.toString()).build())
            .header("Accept", "application/json").header("User-Agent", "AuraAndroid/1.0")
            .apply { if (token.isNotEmpty() && token.all { it in '!'..'~' }) header("Authorization", "Bearer $token") }.build()
        var tries = 0
        while (true) {
            val (code, hint, body) = try {
                withContext(Dispatchers.IO) { client.newCall(req).execute().use { r -> Triple(r.code, r.header("Retry-After"), r.peekBody(MAX_BODY).string()) } }
            } catch (e: IOException) { Triple(0, null, e.message ?: "no connection") }
            when {
                code == 200 -> {
                    val out = parse(body)
                    synchronized(cache) { cache[id] = Kept(now(), n, out) }
                    return out.take(n)
                }
                code == 429 -> {
                    val ms = retryAfterMs(hint, now())
                    synchronized(cache) { pausedUntil = now() + ms; pausedKey = token }
                    throw WebException("the live search limit is reached, free again in about ${wait(ms)}")
                }
                (code == 0 || code >= 500) && tries == 0 -> { tries++; delay(Web.config.backoffMs * 2) }
                code == 0 -> throw WebException("live search did not answer ($body)")
                code == 400 -> throw WebException("live search did not understand the query")
                code == 401 || code == 403 -> throw WebException("live search refused access (HTTP $code)" + if (token.isNotEmpty()) "; check $KEY" else "")
                else -> throw WebException("live search is not available now (HTTP $code)")
            }
        }
    }

    /** Only entries with a title and a web address count. */
    internal fun parse(body: String): List<WebResult> {
        val o = runCatching { Json.parseToJsonElement(body) as JsonObject }.getOrNull() ?: throw WebException("live search did not answer with JSON")
        if ((o["success"] as? JsonPrimitive)?.booleanOrNull == false) throw WebException("live search found nothing")
        val list = o["items"] as? JsonArray ?: o["results"] as? JsonArray ?: throw WebException("live search answered in an unknown form")
        return list.mapNotNull { e ->
            val x = e as? JsonObject ?: return@mapNotNull null
            fun s(k: String) = (x[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            val url = s("url").takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: return@mapNotNull null
            WebResult(s("title").ifEmpty { return@mapNotNull null }, url, s("snippet").take(600))
        }.distinctBy { it.url }
    }
}
