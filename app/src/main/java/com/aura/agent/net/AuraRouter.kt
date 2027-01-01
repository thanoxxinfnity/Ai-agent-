package com.aura.agent.net

import android.content.SharedPreferences
import com.aura.agent.data.AppJson
import com.aura.agent.data.Provider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

/** The built-in choice: chatting works at once, with no account and no key. For the rest of the app it is a provider like any other. */
object AuraOne {
    const val ID = "aura-one"
    const val MODEL = "Zauric 1.0"
    /** never resolves: a sandbox task that uses it hands its model calls to this phone, which routes them */
    const val URL = "https://aura-one.invalid/v1"
    val provider = Provider(ID, "Zauric", URL, models = listOf(MODEL), defaultModel = MODEL, free = listOf(MODEL), priced = true, contexts = mapOf(MODEL to 128_000), reasoning = "off")
    val pair = provider to MODEL

    const val BUSY = "Zauric 1.0 is experiencing a temporary service issue. Please try again in a moment."
    const val OFFLINE = "No internet connection. Please check your network and try again."
    const val INPUT = "Couldn't process this message. Please rephrase and try again."
    const val CONNECTING = "Zauric 1.0 connecting..."
    const val RETRYING = "Zauric 1.0 retrying..."
    private val DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
    fun exhausted(today: LocalDate) = "Your quota has been exhausted. Please wait until ${today.plusDays(1).format(DAY)}."

    /** An error text from a sandbox task on this model, as the user reads it: no codes, addresses or JSON. Errors that are not the model's stay. */
    fun clean(text: String): String {
        Regex("Your quota has been exhausted\\. Please wait until [^.]{4,30}\\.").find(text)?.let { return it.value }
        for (m in listOf(OFFLINE, INPUT, BUSY)) if (m in text) return m
        return if (Regex("HTTP \\d{3}|provider|aura-one", RegexOption.IGNORE_CASE).containsMatchIn(text)) BUSY else text
    }
}

@Serializable data class RouteModel(val id: String, val ctx: Int = 32_000, val vision: Boolean = false, val weight: Int = 1)
@Serializable data class RouteHost(
    val id: String, val base: String, val key: String = "", val on: Boolean = true, val tier: Int = 1, val weight: Int = 1,
    /** what one 429 rests: "host" = every model there (one shared limit), "model" = only that one */
    val scope: String = "host", val timeout: Int = 10,
    /** "free": the live list adds new free models and drops gone ones, "drop": it only drops gone ones, "": never read */
    val sync: String = "", val models: List<RouteModel> = emptyList(),
)
@Serializable data class RouteConfig(val version: Int = 0, val remote: String = "", val limit: Int = 28_800, val attempts: Int = 4, val hosts: List<RouteHost> = emptyList()) {
    fun usable() = attempts in 1..8 && limit > 0 && hosts.any { it.on && it.models.isNotEmpty() } && hosts.all { it.base.startsWith("https://") }
}
@Serializable data class Health(val ok: Int = 0, val fail: Int = 0, val row: Int = 0, val latencyMs: Long = 0, val cooldownUntil: Long = 0) {
    val rate get() = (ok + 1.0) / (ok + fail + 1.0)
}

/**
 * Sends each request of Zauric 1.0 from this phone to one of several free endpoints (assets/providers.json): spread by weight over the
 * healthy ones, silently on to the next when one is busy, slow, empty or down, at most [RouteConfig.attempts] per request.
 */
class AuraRouter(
    bundled: String, private val prefs: SharedPreferences, private val clock: () -> Clock = { Clock.systemDefaultZone() },
    private val agent: String = "AuraAndroid/1.0", private val online: () -> Boolean = { true },
) {
    class Route(val host: RouteHost, val model: RouteModel) { val key get() = host.id + "|" + model.id }

    private val built = AppJson.decodeFromString<RouteConfig>(bundled)
    @Volatile var config: RouteConfig = read(prefs.getString("config", null))?.takeIf { it.version > built.version } ?: built
        private set
    private val health = HashMap<String, Health>(runCatching { AppJson.decodeFromString<Map<String, Health>>(prefs.getString("health", "{}")!!) }.getOrDefault(emptyMap()))
    /** host -> its models as last read from its own list */
    private val synced = HashMap<String, List<RouteModel>>(runCatching { AppJson.decodeFromString<Map<String, List<RouteModel>>>(prefs.getString("synced", "{}")!!) }.getOrDefault(emptyMap()))
    private val turn = HashMap<String, Double>()

    /** what the status line says while a request looks for an answer; "" once one is coming */
    val note = MutableStateFlow("")
    private val _used = MutableStateFlow(0)
    /** answers today, counted on this phone; starts again at local midnight */
    val used = _used.asStateFlow()

    init { refresh() }

    // ---------------------------------------------------------------- daily counter

    private fun today(): LocalDate = LocalDate.now(clock())
    /** reads the counter again (a new day starts at 0) */
    @Synchronized fun refresh(): Int {
        _used.value = if (prefs.getString("day", "") == today().toString()) prefs.getInt("used", 0) else 0
        return _used.value
    }
    @Synchronized internal fun count() {
        val n = refresh() + 1
        prefs.edit().putString("day", today().toString()).putInt("used", n).apply(); _used.value = n
    }
    fun isExhausted() = refresh() >= config.limit
    fun exhaustedText() = AuraOne.exhausted(today())
    fun msToMidnight(): Long = LocalDateTime.now(clock()).let { Duration.between(it, it.toLocalDate().plusDays(1).atStartOfDay()).toMillis() }

    // ---------------------------------------------------------------- health

    private fun now() = clock().millis()
    @Synchronized fun healthOf(key: String): Health = health[key] ?: Health()
    @Synchronized private fun put(key: String, h: Health) { health[key] = h; prefs.edit().putString("health", AppJson.encodeToString<Map<String, Health>>(health)).apply() }
    private fun resting(r: Route) = maxOf(healthOf(r.key).cooldownUntil, healthOf(r.host.id).cooldownUntil)

    private fun worked(r: Route, ms: Long) {
        val h = healthOf(r.key)
        put(r.key, Health(minOf(h.ok + 1, 50), h.fail / (if (h.ok >= 50) 2 else 1), 0, if (h.latencyMs == 0L) ms else (h.latencyMs * 3 + ms) / 4, 0))
        if (healthOf(r.host.id).let { it.row > 0 || it.cooldownUntil > 0 }) put(r.host.id, Health())
    }

    private fun failed(r: Route, code: Int, retryAfterSec: Long?) {
        val wide = code in listOf(401, 402, 403) || code == 429 && r.host.scope == "host"
        val row = healthOf(if (wide) r.host.id else r.key).row + 1
        val rest = when (code) {
            429 -> maxOf((retryAfterSec ?: 0) * 1000, 5 * 60_000L * row).coerceIn(5 * 60_000L, 15 * 60_000L)
            401, 402, 403 -> 6 * 3_600_000L          // it does not take this app (now)
            404, 410 -> 24 * 3_600_000L              // the model is gone
            400, 413, 422 -> 0L                      // may be this one message
            else -> 60_000L * minOf(row, 5)
        }
        val h = healthOf(r.key)
        put(r.key, h.copy(fail = minOf(h.fail + 1, 50), row = if (wide) h.row else row, cooldownUntil = if (wide || rest == 0L) h.cooldownUntil else now() + rest))
        if (wide) put(r.host.id, Health(row = row, cooldownUntil = now() + rest))
    }

    // ---------------------------------------------------------------- choosing a route

    private fun routes() = config.hosts.filter { it.on }.flatMap { h -> (synchronized(this) { synced[h.id] } ?: h.models).map { Route(h, it) } }

    /**
     * The next route: smooth weighted round robin over the healthy ones, with a host this request has not asked yet first. The slow
     * last tier is used only when nothing else is left. When everything rests, the one that is ready soonest is asked once.
     */
    @Synchronized internal fun next(chars: Int, images: Boolean, tried: Set<String>, triedHosts: Set<String>): Route? {
        val fit = routes().filter { it.key !in tried && it.model.ctx * 3L >= chars && (!images || it.model.vision) }
        val well = fit.filter { resting(it) <= now() }
        val pool = well.filter { it.host.tier < 3 }.let { a -> a.filter { it.host.id !in triedHosts }.ifEmpty { a } }.ifEmpty { well }
        if (pool.isEmpty()) return if (tried.isEmpty()) fit.minByOrNull { resting(it) } else null
        fun weight(r: Route): Double = r.host.weight.toDouble() * r.model.weight / routes().filter { it.host.id == r.host.id }.sumOf { it.model.weight }.coerceAtLeast(1) * healthOf(r.key).rate
        var total = 0.0
        for (r in pool) { val w = weight(r); total += w; turn[r.key] = (turn[r.key] ?: 0.0) + w }
        return pool.maxByOrNull { turn[it.key]!! }!!.also { turn[it.key] = turn[it.key]!! - total }
    }

    // ---------------------------------------------------------------- one request

    private class Refused(val code: Int, val after: Long?) : Exception()

    /** Asks route after route until one answers. [read] turns the answer into a result and says when the first word came; null = it was empty. */
    private suspend fun <T : Any> ask(body: JsonObject, read: (okhttp3.Response, () -> Unit) -> T?, started: () -> Boolean): T = withContext(Dispatchers.IO) {
        if (isExhausted()) throw LlmError(exhaustedText(), 403)
        if (!online()) throw LlmError(AuraOne.OFFLINE)
        val text = body["messages"].toString()
        val images = "\"image_url\"" in text
        val chars = if (images) text.replace(Regex("data:image/[^\"]+"), "").length + 6000 else text.length + (body["tools"]?.toString()?.length ?: 0)
        val tried = HashSet<String>(); val hosts = HashSet<String>(); var badInput = 0
        try {
            for (i in 0 until config.attempts) {
                val r = next(chars, images, tried, hosts) ?: break
                tried += r.key; hosts += r.host.id
                note.value = if (i == 0) AuraOne.CONNECTING else AuraOne.RETRYING
                val t0 = System.nanoTime(); var firstMs = 0L
                try {
                    // a long conversation takes a little longer to be read before the first word
                    val out = once(r, JsonObject(body + ("model" to JsonPrimitive(r.model.id))), r.host.timeout * 1000L + minOf(chars / 20L, 15_000L)) { resp, first ->
                        read(resp) { if (firstMs == 0L) { firstMs = (System.nanoTime() - t0) / 1_000_000; note.value = "" }; first() }
                    }
                    if (out != null) { worked(r, firstMs); count(); return@withContext out }
                    failed(r, 0, null)
                } catch (e: CancellationException) { throw e }
                catch (e: Refused) { failed(r, e.code, e.after); if (e.code in listOf(400, 413, 422)) badInput++ }
                catch (e: Exception) {   // timeout, no connection, a broken or refused stream
                    if (!online()) throw LlmError(AuraOne.OFFLINE)
                    failed(r, (e as? LlmError)?.code ?: 0, null)
                }
                if (started()) throw LlmError(AuraOne.BUSY, 503)   // words are on the screen already: another model would start over
            }
            throw if (badInput >= 2 || badInput > 0 && badInput == tried.size) LlmError(AuraOne.INPUT, 400) else LlmError(AuraOne.BUSY, 503)
        } finally { note.value = "" }
    }

    private val client by lazy { Http.client.newBuilder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).retryOnConnectionFailure(false).build() }

    private suspend fun <T> once(r: Route, body: JsonObject, firstWord: Long, read: (okhttp3.Response, () -> Unit) -> T): T = coroutineScope {
        val req = Request.Builder().url(r.host.base.trimEnd('/') + "/chat/completions").post(body.toString().toRequestBody(Http.JSON))
            .header("Accept", "text/event-stream").header("User-Agent", agent).apply { if (r.host.key.isNotBlank()) header("Authorization", "Bearer " + r.host.key) }.build()
        val call = client.newCall(req)
        val watch = launch { delay(firstWord); call.cancel() }
        val gone = coroutineContext[Job]!!.let { j -> launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { if (!j.isActive) call.cancel() } } }
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) throw Refused(resp.code, resp.header("Retry-After")?.toLongOrNull())
                if ("html" in resp.header("Content-Type").orEmpty()) throw Refused(403, null)
                read(resp) { watch.cancel() }
            }
        } catch (e: IOException) { ensureActive(); throw e }
        finally { watch.cancel(); gone.cancel() }
    }

    /** One turn of the chat, streamed. */
    suspend fun stream(system: String, msgs: List<LlmMsg>, tools: List<ToolDef>, onText: (String) -> Unit, onUsage: (Int) -> Unit = {}, onTokens: (Tokens) -> Unit = {}, onThinking: (String) -> Unit = {}): List<ToolCall> {
        val said = StringBuilder()
        return ask(Llm.chatBody(AuraOne.MODEL, system, msgs, tools, null), { resp, first ->
            val calls = Llm.readResponse(resp, WireBodies.CHAT, { if (it.isNotEmpty()) { first(); said.append(it); onText(it) } }, onUsage, onTokens, { first(); onThinking(it) }, onChunk = { if (speaks(it)) first() })
                .ifEmpty { CallMarkup.calls(AdStrip.strip(said.toString()), tools) }
            if (calls.isEmpty() && said.isBlank()) null else calls
        }, { said.isNotBlank() })
    }

    /** A model call a sandbox task built: routed like the chat's own, the whole answer goes back as (status, text). */
    suspend fun post(body: String): Pair<Int, String> {
        val req = AppJsonLenient.parseToJsonElement(body) as JsonObject
        return try {
            200 to ask(req, { resp, first ->
                val src = resp.body!!.source(); val sb = StringBuilder(); var spoke = false
                while (true) {
                    val line = src.readUtf8Line() ?: break
                    sb.append(line).append('\n')
                    val o = runCatching { AppJsonLenient.parseToJsonElement(line.removePrefix("data:").trim()) as? JsonObject }.getOrNull() ?: continue
                    if ("error" in o && o["error"] !is JsonNull) throw LlmError("error")
                    if (speaks(o)) { first(); spoke = spoke || speaks(o, thinking = false) }
                }
                if (spoke) sb.toString() else null
            }, { false })
        } catch (e: LlmError) {
            if (e.message == AuraOne.OFFLINE) throw IOException(e.message)   // the call stays open and is made again when there is a network
            e.code to buildJsonObject { putJsonObject("error") { put("message", e.message) } }.toString()
        }
    }

    /** whether a piece of an answer holds words, a tool call or (with [thinking]) reasoning */
    private fun speaks(o: JsonObject, thinking: Boolean = true): Boolean {
        val c = (o["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return false
        val d = (c["delta"] ?: c["message"]) as? JsonObject ?: return false
        fun has(k: String) = (d[k] as? JsonPrimitive)?.contentOrNull?.isNotEmpty() == true
        return has("content") || (d["tool_calls"] as? JsonArray)?.isNotEmpty() == true || thinking && (has("reasoning") || has("reasoning_content"))
    }

    // ---------------------------------------------------------------- keeping the list current

    private fun read(text: String?): RouteConfig? = text?.let { t -> runCatching { AppJson.decodeFromString<RouteConfig>(t) }.getOrNull()?.takeIf { it.usable() } }

    /** Once a day: a newer list from the configured address, then which of its models each endpoint still has. Whatever fails leaves things as they are. */
    suspend fun update(force: Boolean = false) = withContext(Dispatchers.IO) {
        if (!force && now() - prefs.getLong("updated", 0) < 20 * 3_600_000L || !online()) return@withContext
        prefs.edit().putLong("updated", now()).apply()
        if (config.remote.startsWith("https://")) get(config.remote)?.let { t -> read(t)?.takeIf { it.version > config.version }?.let { config = it; prefs.edit().putString("config", t).apply() } }
        for (h in config.hosts.filter { it.on && it.sync.isNotBlank() }) {
            val list = (runCatching { AppJsonLenient.parseToJsonElement(get(h.base.trimEnd('/') + "/models", h.key) ?: "") as? JsonObject }.getOrNull()?.get("data") as? JsonArray)?.mapNotNull { it as? JsonObject } ?: continue
            val m = merge(h, list)
            if (m.isNotEmpty()) synchronized(this@AuraRouter) { synced[h.id] = m; prefs.edit().putString("synced", AppJson.encodeToString<Map<String, List<RouteModel>>>(synced)).apply() }
        }
    }

    internal fun merge(h: RouteHost, list: List<JsonObject>): List<RouteModel> {
        val ids = list.associateBy { (it["id"] as? JsonPrimitive)?.contentOrNull.orEmpty() }
        val kept = h.models.filter { it.id in ids }
        if (h.sync != "free") return kept
        val more = ids.filter { (id, o) -> id.endsWith(":free") && !id.startsWith("~") && kept.none { it.id == id } && !SMALL.containsMatchIn(id) && ModelGuard.heuristic(id) == null && Pricing.nonTextReason(o) == null }
            .map { (id, o) -> RouteModel(id, Pricing.contextOf(o) ?: 32_000) }.filter { it.ctx >= 32_000 }.take(12)
        return kept + more
    }

    private fun get(url: String, key: String = ""): String? = runCatching {
        client.newCall(Request.Builder().url(url).header("User-Agent", agent).apply { if (key.isNotBlank()) header("Authorization", "Bearer $key") }.build()).execute().use { if (it.isSuccessful) it.body?.string() else null }
    }.getOrNull()

    companion object {
        @Volatile var shared: AuraRouter? = null
        /** too small for a good answer, or made for one narrow job */
        private val SMALL = Regex("(?<![\\d.])(\\d(\\.\\d+)?)b(?![a-z])|toolcall|nano|(?<![a-z])tiny", RegexOption.IGNORE_CASE)
    }
}
