package com.aura.agent.net

import com.aura.agent.data.Ids
import com.aura.agent.data.Provider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import java.io.IOException
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

object Http {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    val JSON = "application/json".toMediaType()
}

class LlmError(msg: String, val code: Int = 0, val retryAfterSec: Long? = null, val dead: Boolean = false) : Exception(msg)

data class ToolCall(val id: String, val name: String, val args: String)
/** An image sent to a vision model, already downscaled. */
class ImagePart(val mime: String, val base64: String) { val dataUrl get() = "data:$mime;base64,$base64" }

data class LlmMsg(
    val role: String,
    val content: String,
    val toolCalls: List<ToolCall> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
    val images: List<ImagePart> = emptyList(),
    /** what the model thought before this answer (Claude needs it, with its signature, sent back during a tool loop) */
    val thinking: String = "",
    val thinkSig: String = "",
)
class ToolDef(val name: String, val description: String, val params: JsonObject)

/** [free] = models the provider's own list says cost nothing; [priced] = the list carried price information at all (otherwise nothing is known about cost). */
class ModelList(
    val models: List<String>, val blocked: Map<String, String>, val free: Set<String> = emptySet(), val priced: Boolean = false,
    /** the model's own context window in tokens, where the provider says */
    val contexts: Map<String, Int> = emptyMap(),
    /** the list was cut to the free models because no key is set (paid ones cannot be used without a key) */
    val limitedToFree: Boolean = false,
    /** price per million tokens as [input, output] in US dollars, where the provider lists prices */
    val prices: Map<String, List<Double>> = emptyMap(),
)

/** One /models answer, read. */
class Fetched(val names: List<String>, val free: Set<String>, val priced: Boolean, val contexts: Map<String, Int>, val nonText: Map<String, String>, val prices: Map<String, List<Double>> = emptyMap())

/** What one answer cost in tokens: the provider's own counts when it gives them, otherwise an estimate from the text. */
class Tokens(val prompt: Int, val completion: Int, val estimated: Boolean)

/** Reads "is this model free?" out of a /models entry. true = free, false = costs money, null = the entry says nothing about price. */
object Pricing {
    private fun num(e: JsonElement?): Double? = (e as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()

    /** The model's own context window, from whichever field the provider uses (OpenRouter and Kilo: context_length; Gemini: inputTokenLimit). */
    fun contextOf(o: JsonObject): Int? {
        fun i(e: JsonElement?) = (e as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }
        return i(o["context_length"]) ?: i((o["top_provider"] as? JsonObject)?.get("context_length")) ?: i(o["inputTokenLimit"]) ?: i(o["context_window"]) ?: i(o["max_context_length"])
    }

    /** Models whose answers are not text (pictures, audio): the list says so in architecture.output_modalities. */
    fun nonTextReason(o: JsonObject): String? {
        val out = ((o["architecture"] as? JsonObject)?.get("output_modalities") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: return null
        return if (out.isNotEmpty() && "text" !in out) "Makes ${out.joinToString(" and ")}, not text" else null
    }

    /** [input, output] dollars per million tokens from a /models entry (OpenRouter and Kilo give them per token), or null */
    fun pricesOf(o: JsonObject): List<Double>? {
        val pr = o["pricing"] as? JsonObject ?: return null
        val p = num(pr["prompt"]); val c = num(pr["completion"])
        return if (p != null && c != null && (p > 0 || c > 0)) listOf(p * 1_000_000, c * 1_000_000) else null
    }

    fun isFree(o: JsonObject, id: String): Boolean? {
        (o["isFree"] as? JsonPrimitive)?.booleanOrNull?.let { return it }
        val pr = o["pricing"] as? JsonObject
        if (pr != null) {
            val p = num(pr["prompt"]); val c = num(pr["completion"])
            if (p != null && c != null) {
                if (p == 0.0 && c == 0.0) return true
                if (p > 0 || c > 0) return false
            }
        }
        if (id.endsWith(":free") || id.endsWith("-free")) return true
        return if (pr != null) false else null
    }
}

object Llm {
    /** base of the exponential backoff for 429/5xx/network errors (tests make it tiny) */
    var backoffBaseMs = 3000L

    /** Wire format learned at run time (chat vs responses), keyed by provider id + base url. Survives restarts through [onWireLearned]. */
    private val learnedWire = java.util.concurrent.ConcurrentHashMap<String, String>()
    var onWireLearned: (providerId: String, wire: String) -> Unit = { _, _ -> }
    private val learnedDrops = java.util.concurrent.ConcurrentHashMap<String, MutableSet<String>>()
    fun resetLearnedWire() { learnedWire.clear(); learnedDrops.clear() }
    private fun wireKey(p: Provider) = p.id + "|" + p.baseUrl.trimEnd('/')

    /** Does this error say the other API style is the one to use? (never triggered by auth or client restrictions) */
    internal fun wantsOtherWire(usingResponses: Boolean, code: Int, body: String): Boolean {
        val b = body.lowercase()
        if ("client_not_allowed" in b || code == 401 || code == 429 || code in 500..599) return false
        return if (!usingResponses) {
            code == 404 || code == 405 || "chat_completions_disabled" in b || "/v1/responses" in b || "responses api" in b || "use the responses" in b || "use /responses" in b
        } else {
            code == 404 || code == 405 || ("/chat/completions" in b && (code == 400 || code == 403))
        }
    }

    /** Which other request style the server's error asks for (never after auth, rate-limit, server errors or client restrictions); null = none left to try. */
    internal fun nextWire(cur: String, tried: Set<String>, code: Int, body: String): String? {
        val b = body.lowercase()
        if ("client_not_allowed" in b || code == 401 || code == 429 || code in 500..599) return null
        val hints = listOfNotNull(
            WireBodies.ANTHROPIC.takeIf { "/v1/messages" in b || "anthropic-version" in b || "anthropic api" in b },
            WireBodies.GEMINI.takeIf { "generatecontent" in b || "gemini api" in b },
            WireBodies.RESPONSES.takeIf { "/v1/responses" in b || "responses api" in b || "use /responses" in b || "use the responses" in b || "chat_completions_disabled" in b },
            WireBodies.CHAT.takeIf { "/chat/completions" in b && code in setOf(400, 403, 404, 405, 422) },
        )
        hints.firstOrNull { it !in tried && it != cur }?.let { return it }
        if (cur == WireBodies.CHAT || cur == WireBodies.RESPONSES) {
            val other = if (cur == WireBodies.CHAT) WireBodies.RESPONSES else WireBodies.CHAT
            if (other !in tried && (code == 404 || code == 405)) return other
        }
        return null
    }

    /** Top-level request fields that must stay; everything else the server names as unknown can be left out. */
    private val ESSENTIAL = setOf("model", "messages", "contents", "input", "max_tokens", "system", "system_instruction", "stream")

    /** A server that rejects one field by name ("Unknown parameter: 'stream_options'", pydantic extra_forbidden, {"param":"x"}): the field to leave out, or null. */
    internal fun offendingField(code: Int, body: String): String? {
        if (code != 400 && code != 422) return null
        val b = body.lowercase()
        if (!("unknown" in b || "unrecognized" in b || "unsupported" in b || "unexpected" in b || "extra" in b || "not permitted" in b || "not allowed" in b || "invalid" in b)) return null
        val cands = listOfNotNull(
            Regex("\"loc\"\\s*:\\s*\\[\\s*\"body\"\\s*,\\s*\"([A-Za-z_][A-Za-z0-9_]*)\"").find(body)?.groupValues?.get(1),
            Regex("\"param\"\\s*:\\s*\"([A-Za-z_][A-Za-z0-9_]*)\"").find(body)?.groupValues?.get(1),
            Regex("(?:unknown|unrecognized|unsupported|unexpected|extra|invalid)[^'\"`\\n]{0,60}['\"`]([A-Za-z_][A-Za-z0-9_]*)['\"`]", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1),
        )
        return cands.firstOrNull { it !in ESSENTIAL }
    }

    /** Names the user's own headers may not replace while a key is set: they carry the key, so the key cannot be redirected or dropped. */
    private val PROTECTED = setOf("authorization", "x-api-key", "x-goog-api-key", "api-key", "content-type", "content-length", "host")

    /**
     * Default headers for the format, then the user's own headers on top (a custom User-Agent or API version wins), then the key in
     * the header this format uses. A header with bad characters is reported instead of crashing.
     */
    private fun Request.Builder.auth(p: Provider, fmt: String = WireBodies.detect(p)): Request.Builder {
        val key = p.apiKey.trim()
        if (fmt == WireBodies.ANTHROPIC) header("anthropic-version", "2023-06-01")
        p.headers.forEach { (k, v) ->
            val name = k.trim()
            if (name.isEmpty() || (key.isNotEmpty() && name.lowercase() in PROTECTED)) return@forEach
            try { header(name, v.trim()) } catch (e: IllegalArgumentException) {
                throw LlmError("The header \"${name.take(40)}\" in this provider's settings is not valid (no spaces in names, no line breaks or special characters). Fix it in Settings.")
            }
        }
        if (key.isNotEmpty()) when (fmt) {
            WireBodies.ANTHROPIC -> header("x-api-key", key)
            WireBodies.GEMINI -> header("x-goog-api-key", key)
            else -> header("Authorization", "Bearer $key")
        }
        return this
    }

    private fun straighten(t: String) = t.replace('\u201C', '"').replace('\u201D', '"').replace('\u2018', '\'').replace('\u2019', '\'').replace('\u00A0', ' ')
    private val NAME_OK = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
    private fun valueOk(v: String) = v.none { it.code < 32 && it != '\t' || it.code > 126 }

    /**
     * Custom headers typed or pasted in any of the usual shapes: one "Name: value" per line, a JSON object {"Name": "value"},
     * lines copied out of JSON ("Name": "value",) or out of curl (-H 'Name: value'). Phone keyboards' curly quotes are straightened.
     * Returns the headers and, when something cannot be used, what is wrong.
     */
    class HeaderParse(val headers: Map<String, String>, val problem: String?)

    fun parseHeaderText(text: String): HeaderParse {
        val t = straighten(text).trim()
        if (t.isEmpty()) return HeaderParse(emptyMap(), null)
        val out = LinkedHashMap<String, String>()
        if (t.startsWith("{")) {
            val obj = runCatching { AppJsonLenient.parseToJsonElement(t) as? JsonObject }.getOrNull()
                ?: return HeaderParse(emptyMap(), "That JSON could not be read. Write it like  {\"User-Agent\": \"my-app/1.0\"}  or one  Name: value  per line.")
            for ((k, v) in obj) {
                val value = (v as? JsonPrimitive)?.contentOrNull ?: return HeaderParse(emptyMap(), "\"${k.take(30)}\": the value must be text or a number")
                val bad = checkPair(k.trim(), value.trim(), "\"${k.take(30)}\""); if (bad != null) return HeaderParse(emptyMap(), bad)
                out[k.trim()] = value.trim()
            }
            return HeaderParse(out, null)
        }
        t.lines().forEachIndexed { i, raw ->
            var l = raw.trim().trimEnd(',').trim(); if (l.isEmpty() || l == "{" || l == "}") return@forEachIndexed
            if (l.startsWith("-H ") || l.startsWith("--header ")) l = l.substringAfter(' ').trim().trim('\'', '"')
            val parts = l.split(":", limit = 2)
            if (parts.size < 2 || parts[0].isBlank()) return HeaderParse(emptyMap(), "Line ${i + 1}: write it as  Name: value")
            val name = parts[0].trim().trim('"', '\'').trim(); val value = parts[1].trim().trim('"', '\'').trim()
            val bad = checkPair(name, value, "Line ${i + 1}"); if (bad != null) return HeaderParse(emptyMap(), bad)
            out[name] = value
        }
        return HeaderParse(out, null)
    }

    private fun checkPair(name: String, value: String, where: String): String? = when {
        !NAME_OK.matches(name) -> "$where: \"${name.take(30)}\" is not a valid header name (letters, digits and - only)"
        !valueOk(value) -> "$where: the value has a character headers cannot carry (use plain English letters and digits)"
        else -> null
    }

    /** What is wrong with the custom-header text, or null. Checked in the editor so a bad line never reaches a request. */
    fun headerProblem(text: String): String? = parseHeaderText(text).problem

    /** The headers in the text (lines or JSON); lines that cannot be used are left out. */
    fun parseHeaders(text: String): Map<String, String> = parseHeaderText(text).headers

    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

    /** Model ids plus the models that cannot do normal chat. Gemini's own list tells exactly which methods each model supports. */
    suspend fun listModelsFull(p: Provider): ModelList {
        val f = fetchModels(p)
        val blocked = LinkedHashMap<String, String>()
        f.names.forEach { n -> ModelGuard.heuristic(n)?.let { blocked[n] = it } }
        blocked.putAll(f.nonText)
        // without a key only the free models can be used: list only those
        val limited = p.apiKey.isBlank() && f.priced && f.free.isNotEmpty()
        val names = if (limited) f.names.filter { it in f.free } else f.names
        val free = f.free; val priced = f.priced
        val contexts = LinkedHashMap(f.contexts)
        if ("/v1beta/openai" in p.baseUrl && p.apiKey.isNotBlank()) runCatching {
            val url = p.baseUrl.trimEnd('/').removeSuffix("/openai") + "/models?pageSize=1000"
            val body = withContext(Dispatchers.IO) {
                Http.client.newCall(Request.Builder().url(url).header("x-goog-api-key", p.apiKey.trim()).get().build()).execute().use { r -> if (r.isSuccessful) r.body?.string().orEmpty() else "" }
            }
            ((AppJsonLenient.parseToJsonElement(body) as? JsonObject)?.get("models") as? JsonArray)?.forEach { e ->
                val o = e as? JsonObject ?: return@forEach
                val id = o["name"].str()?.removePrefix("models/") ?: return@forEach
                val methods = (o["supportedGenerationMethods"] as? JsonArray)?.mapNotNull { it.str() }.orEmpty()
                (o["inputTokenLimit"] as? JsonPrimitive)?.intOrNull?.let { contexts[id] = it }
                if (methods.isNotEmpty() && "generateContent" !in methods) {
                    blocked[id] = if ("bidiGenerateContent" in methods) "Live model: it only works over a WebSocket (bidiGenerateContent), not normal chat" else "Not a chat model (no generateContent)"
                }
            }
        }
        return ModelList(names, blocked.filterKeys { it in names }, free.filter { it in names }.toSet(), priced, contexts.filterKeys { it in names }, limited, f.prices.filterKeys { it in names })
    }

    suspend fun listModels(p: Provider): List<String> = fetchModels(p).names

    /** Model ids, the ids the provider calls free, and whether it said anything about price. */
    private suspend fun fetchModels(p: Provider): Fetched = withContext(Dispatchers.IO) {
        val fmt = WireBodies.detect(p)
        val url = p.modelsUrl.ifBlank {
            when (fmt) {
                WireBodies.ANTHROPIC -> WireBodies.anthropicModelsUrl(p) + "?limit=1000"
                WireBodies.GEMINI -> WireBodies.geminiUrl(p, "x").substringBefore("/models/") + "/models?pageSize=1000"
                else -> p.baseUrl.trimEnd('/') + "/models"
            }
        }
        val req = Request.Builder().url(url).get().auth(p, fmt).build()
        Http.client.newCall(req).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw LlmError("HTTP ${r.code}: ${body.take(300)}")
            val root = AppJsonLenient.parseToJsonElement(body)
            val arr = when {
                root is JsonArray -> root
                root is JsonObject && root["data"] is JsonArray -> root["data"] as JsonArray
                root is JsonObject && root["models"] is JsonArray -> root["models"] as JsonArray
                else -> JsonArray(emptyList())
            }
            val free = LinkedHashSet<String>(); var priced = false
            val contexts = LinkedHashMap<String, Int>(); val nonText = LinkedHashMap<String, String>(); val prices = LinkedHashMap<String, List<Double>>()
            val names = arr.mapNotNull { e ->
                val id = when (e) {
                    is JsonPrimitive -> e.contentOrNull
                    is JsonObject -> e["id"].str() ?: e["name"].str() ?: e["model"].str()
                    else -> null
                }?.removePrefix("models/")
                if (id != null && e is JsonObject) {
                    Pricing.isFree(e, id)?.let { priced = true; if (it) free += id }
                    Pricing.contextOf(e)?.let { contexts[id] = it }
                    Pricing.pricesOf(e)?.let { prices[id] = it }
                    Pricing.nonTextReason(e)?.let { nonText[id] = it }
                }
                id
            }.filter { it.isNotBlank() }.distinct().sorted()
            Fetched(names, free.filter { it in names }.toSet(), priced, contexts.filterKeys { it in names }, nonText.filterKeys { it in names }, prices.filterKeys { it in names })
        }
    }

    /** Streams a completion. Returns tool calls requested by the model (empty = final answer). */
    suspend fun stream(
        p: Provider,
        model: String,
        system: String,
        msgs: List<LlmMsg>,
        tools: List<ToolDef>,
        onText: (String) -> Unit,
        maxRetries: Int = 3,
        onWait: suspend (Int) -> Unit = {},
        effort: String? = null,
        onUsage: (Int) -> Unit = {},
        onTokens: (Tokens) -> Unit = {},
        think: com.aura.agent.agent.ThinkMode? = null,
        onThinking: (String) -> Unit = {},
        onThinkSig: (String) -> Unit = {},
        terminal: (suspend () -> TerminalLink?)? = null,
    ): List<ToolCall> = withContext(Dispatchers.IO) {
        // the built-in model: this phone picks a free endpoint for each request
        if (p.id == AuraOne.ID) return@withContext (AuraRouter.shared ?: throw LlmError(AuraOne.BUSY)).stream(
            if (think?.thinks == true) system + "\n\n" + com.aura.agent.agent.ThinkMode.TAG_PROMPT else system, msgs, tools, onText, onUsage, onTokens, onThinking)
        ModelGuard.reason(p, model)?.let { throw LlmError(ModelGuard.warning(p, model, it), 400) }
        var fmt = learnedWire[wireKey(p)] ?: WireBodies.detect(p)
        val tried = mutableSetOf(fmt)        // request styles already asked for in this call: each is tried once, steered by what the server's errors say
        var switched = false
        val dropped = learnedDrops.getOrPut(wireKey(p)) { java.util.concurrent.ConcurrentHashMap.newKeySet() }   // fields this server refused before
        var droppedNow = 0
        val effortKey = p.id + "|" + model
        var useEffort = effort != null && supportsEffort(p) && effortKey !in noEffort
        // Thinking mode: Claude and Gemini take a thinking budget, OpenAI-style hosts a reasoning effort; anything else is asked to reason inside <think> tags
        val level = think?.takeIf { it.thinks }
        var useBudget = level != null && (fmt == WireBodies.ANTHROPIC || fmt == WireBodies.GEMINI) && effortKey !in noEffort
        fun makeReq(): Request {
            val e = if (useEffort) effort else null
            val native = useBudget || e != null
            val sys = if (level != null && !native) system + "\n\n" + com.aura.agent.agent.ThinkMode.TAG_PROMPT else system
            val budget = if (useBudget && level != null) level.budget else 0
            val (body0, url) = when (fmt) {
                WireBodies.ANTHROPIC -> WireBodies.anthropic(model, sys, msgs, tools, budget) to WireBodies.anthropicUrl(p)
                WireBodies.GEMINI -> WireBodies.gemini(sys, msgs, tools, budget) to WireBodies.geminiUrl(p, model)
                WireBodies.RESPONSES -> responsesBody(model, sys, msgs, tools, e) to p.baseUrl.trimEnd('/') + "/responses"
                else -> chatBody(model, sys, msgs, tools, e) to p.baseUrl.trimEnd('/') + "/chat/completions"
            }
            val body = if (dropped.isEmpty()) body0 else JsonObject(body0.filterKeys { it !in dropped })
            return Request.Builder().url(url).post(body.toString().toRequestBody(Http.JSON)).header("Accept", "text/event-stream").auth(p, fmt).build()
        }
        var req = makeReq()
        val job = coroutineContext[Job]!!
        var attempt = 0
        var emitted = false
        val said = StringBuilder()
        val guarded: (String) -> Unit = { emitted = true; said.append(it); onText(it) }
        var result: List<ToolCall>? = null
        var terminalWhy: String? = null
        while (result == null) {
            RateLimiter.acquire(p)   // spaces requests so one message cannot burst past the provider's limit
            val call = Http.client.newCall(req)
            val handle = job.invokeOnCompletion { if (it != null) call.cancel() }
            var waitMs = -1L
            try {
                // when the user turned on "AI calls through the terminal", the sandbox/codespace makes the call; no terminal reachable means a normal direct call
                val term = if (terminal != null) try { terminal() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { terminalWhy = e.message ?: e.javaClass.simpleName; null } else null
                val response = if (term != null) viaTerminal(term, req) else call.execute()
                result = response.use { resp ->
                    if (!resp.isSuccessful) {
                        val code = resp.code
                        val errBody = resp.body?.string().orEmpty()
                        val hinted = retryAfterSeconds(resp.header("Retry-After")) ?: parseRetryDelay(errBody)
                        if (code == 400 && (useEffort || useBudget) && looksLikeReasoningRejection(errBody)) {
                            // this model or host does not take a reasoning level or thinking budget: remember it and ask again without
                            noEffort += effortKey; useEffort = false; useBudget = false; req = makeReq(); waitMs = 0
                            null
                        } else if (tried.size < 4 && nextWire(fmt, tried, code, errBody) != null) {
                            // this server speaks another API style (the error says which): switch and ask again right away, each style once
                            fmt = nextWire(fmt, tried, code, errBody)!!; tried += fmt; switched = true
                            if (fmt == WireBodies.ANTHROPIC || fmt == WireBodies.GEMINI) useEffort = false
                            req = makeReq(); waitMs = 0
                            null
                        } else if (droppedNow < 3 && offendingField(code, errBody)?.let { it !in dropped } == true) {
                            // the server refuses one field by name: leave it out, remember that for this server and ask again
                            dropped += offendingField(code, errBody)!!; droppedNow++; req = makeReq(); waitMs = 0
                            null
                        } else if (code in RETRYABLE && attempt < maxRetries) {
                            waitMs = if (hinted != null) hinted * 1000 else jitter(backoffBaseMs shl attempt)
                            attempt++
                            null
                        } else if (Llm.modelGone(code, errBody)) {
                            throw LlmError("The model $model is no longer offered by ${p.name} (removed or renamed). Pick another model in Settings.", code, hinted, dead = true)
                        } else throw LlmError(friendly(code, errBody, req.url.toString()), code, hinted)
                    } else readResponse(resp, fmt, guarded, onUsage, onTokens, onThinking, onThinkSig).also {
                        if (switched) { learnedWire[wireKey(p)] = fmt; onWireLearned(p.id, fmt) }
                    }
                }
            } catch (e: IOException) {
                if (!job.isActive) throw kotlinx.coroutines.CancellationException("cancelled")
                // a dropped connection before any text arrived is retried like a 5xx; a drop mid-answer is not
                if (emitted || attempt >= maxRetries) throw LlmError("Could not reach the provider (network problem or timeout). Check the connection and try again." + (terminalWhy?.let { "\n\nThe terminal route (Settings > Cloud services) was on but could not be used, so the phone tried the provider itself: $it" } ?: ""), 0)
                waitMs = jitter(backoffBaseMs shl attempt)
                attempt++
            } finally {
                handle.dispose()
            }
            if (waitMs > 0) {
                val capped = waitMs.coerceIn(10, 90_000)
                if (capped >= 1000) { for (left in (capped / 1000).toInt() downTo 1) { onWait(left); delay(1000) } } else delay(capped)
            }
        }
        // a call the model wrote into its answer as text is run like a real one
        result.ifEmpty { CallMarkup.calls(AdStrip.strip(said.toString()), tools) }
    }

    private fun curlQuote(v: String) = "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\""

    /**
     * Makes the provider call with curl inside the user's sandbox/codespace and hands back the answer as a normal response.
     * When the task starts the key config is pulled into a private folder there once; every call then sends only its own request,
     * and the whole folder is deleted when the task ends (CloudSession.stop; a sweep also removes stale ones after 2 hours).
     * curl runs as a detached job that survives a dropped phone connection and the job is forgotten once its answer is read.
     */
    private suspend fun viaTerminal(l: TerminalLink, req: Request): okhttp3.Response {
        val c = l.client
        val id = java.util.UUID.randomUUID().toString().take(12)
        val body = okio.Buffer().also { req.body?.writeTo(it) }.readByteArray()
        val config = buildString {
            append("url = ").append(curlQuote(req.url.toString())).append('\n')
            for ((n, v) in req.headers) append("header = ").append(curlQuote("$n: $v")).append('\n')
            // okhttp adds the body's Content-Type only when it sends; curl would otherwise say form-urlencoded and the provider answers 415
            if (req.header("Content-Type") == null) append("header = ").append(curlQuote("Content-Type: " + (req.body?.contentType()?.toString() ?: "application/json"))).append('\n')
        }
        val cfgName = if (l.keep) "h-" + java.security.MessageDigest.getInstance("SHA-256").digest(config.toByteArray()).take(6).joinToString("") { "%02x".format(it) } + ".cfg" else "h-$id.cfg"
        val cfg = "${l.dir}/$cfgName"; val data = "${l.dir}/b-$id.json"
        if (!l.keep || l.pulled.add(cfgName)) {
            try { c.upload(cfg, config.toByteArray()) } catch (e: Exception) { l.pulled.remove(cfgName); throw e }
        }
        c.upload(data, body)
        val mark = "__AURA_HTTP__"
        val gone = if (l.keep) data else "$data $cfg"
        val sweep = "find /tmp -maxdepth 1 -name 'aura-run-*' -mmin +120 -exec rm -rf {} + 2>/dev/null"
        val cmd = "$sweep; trap 'rm -f $gone' EXIT; curl -sS --max-time 900 -X POST -K $cfg --data-binary @$data -w '\\n$mark%{http_code} %{content_type}'"
        val out = c.execStream(cmd, 960, null, emptyMap()) {}.stdout
        val at = out.lastIndexOf(mark)
        if (at < 0) {
            l.pulled.remove(cfgName)   // the config may have been swept away: pull it in again on the retry
            throw IOException("The terminal could not reach the provider: " + out.take(300).trim())
        }
        val tail = out.substring(at + mark.length).trim()
        val code = tail.substringBefore(' ').toIntOrNull() ?: throw IOException("The terminal got no HTTP answer from the provider")
        val ct = tail.substringAfter(' ', "application/json").ifBlank { "application/json" }
        return okhttp3.Response.Builder().request(req).protocol(okhttp3.Protocol.HTTP_1_1).code(code).message("via terminal")
            .header("Content-Type", ct)
            .body(out.substring(0, at).trimEnd('\n').toResponseBody(ct.toMediaTypeOrNull())).build()
    }

    /** Seconds the provider asks us to wait ("retry in 17.2s", "retryDelay":"17s"). */
    /** Retry-After is either seconds or an HTTP date; capped so a bad value cannot freeze the app. */
    fun retryAfterSeconds(h: String?): Long? {
        val v = h?.trim().orEmpty(); if (v.isEmpty()) return null
        v.toLongOrNull()?.let { return it.coerceIn(0, 120) }
        val t = runCatching { java.time.ZonedDateTime.parse(v, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull() ?: return null
        return Math.ceil((t - System.currentTimeMillis()) / 1000.0).toLong().coerceIn(0, 120)
    }

    /** +0..25% random spread so parallel chats do not retry in the same instant (small waits, as in tests, stay unchanged). */
    private fun jitter(ms: Long) = if (ms < 1000) ms else ms + (Math.random() * ms * 0.25).toLong()

    fun parseRetryDelay(body: String): Long? {
        Regex("retry in ([0-9.]+)\\s*s", RegexOption.IGNORE_CASE).find(body)?.let { return Math.ceil(it.groupValues[1].toDouble()).toLong() }
        Regex("\"retryDelay\"\\s*:\\s*\"([0-9.]+)s\"").find(body)?.let { return Math.ceil(it.groupValues[1].toDouble()).toLong() }
        return null
    }

    private val noEffort = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun supportsEffort(p: Provider): Boolean = when (p.reasoning) {
        "on" -> true
        "off" -> false
        else -> listOf("api.openai.com", "generativelanguage.googleapis.com", "api.groq.com", "api.x.ai").any { it in p.baseUrl }
    }

    fun looksLikeReasoningRejection(body: String): Boolean {
        val b = body.lowercase()
        return "reasoning" in b || "thinking" in b || "thought" in b || "budget" in b || ("unknown" in b && "param" in b) || "unrecognized" in b || "unsupported parameter" in b
    }

    fun resetEffortMemory() = noEffort.clear()

    private val RETRYABLE = setOf(408, 429, 500, 502, 503, 504)

    /** What the sandbox needs to call this provider itself (address, headers with the key, model); null when the provider is not OpenAI chat style. */
    /**
     * Up to 3 backup models from the same provider for a busy main model (429, 503, Cloudflare 524 on free models): other usable
     * text models of that provider, free ones first when the main model is free, so a free chat never turns into a paid one.
     */
    fun fallbackModels(p: Provider, model: String): List<String> {
        val free = { m: String -> m.contains("free", ignoreCase = true) }
        val others = (listOf(p.defaultModel) + p.models).filter { it.isNotBlank() && it != model }.distinct()
            .filter { ModelGuard.reason(p, it) == null }
        val pool = if (free(model)) others.filter(free) else others
        return IntentRouter.nearest(model, pool).take(3)
    }

    /** the user's provider whose chat address is [url] (as [windowSpec] gave it to the sandbox), or null */
    fun providerAt(providers: List<Provider>, url: String): Provider? =
        providers.filter { windowUrl(it)?.trimEnd('/') == url.trimEnd('/') }.let { at -> at.firstOrNull { it.apiKey.isNotBlank() } ?: at.firstOrNull() }

    private val relayClient by lazy { Http.client.newBuilder().readTimeout(10, TimeUnit.MINUTES).build() }

    /**
     * A model call the sandbox built but cannot make (its network does not reach the provider): this phone sends it as it is, with the
     * key of the user's provider [p] at that address, so a key only ever goes to the provider it belongs to. Returns the status and the
     * whole answer (a stream of events or one JSON body) as the provider sent it; the sandbox reads it as if it had called itself.
     */
    suspend fun relayPost(p: Provider, url: String, body: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        if (p.id == AuraOne.ID) return@withContext (AuraRouter.shared ?: throw LlmError(AuraOne.BUSY)).post(body)
        RateLimiter.acquire(p)
        val req = Request.Builder().url(url).post(body.toRequestBody(Http.JSON)).header("Accept", "text/event-stream, application/json").auth(p, WireBodies.CHAT).build()
        val call = relayClient.newCall(req)
        val h = coroutineContext[Job]?.invokeOnCompletion { if (it != null) call.cancel() }
        try { call.execute().use { r -> r.code to r.body?.string().orEmpty() } } finally { h?.dispose() }
    }

    /** where the sandbox sends its model calls for [p]: it speaks chat/completions, which Gemini and Anthropic answer too at their own addresses */
    private fun windowUrl(p: Provider): String? {
        val base = p.baseUrl.trim().trimEnd('/')
        val origin = runCatching { java.net.URI(base).let { "${it.scheme}://${it.authority}" } }.getOrNull() ?: return null
        return when (WireBodies.detect(p)) {
            WireBodies.CHAT, WireBodies.RESPONSES -> "$base/chat/completions"
            WireBodies.GEMINI -> "$origin/v1beta/openai/chat/completions".takeIf { "generativelanguage.googleapis.com" in origin }
            WireBodies.ANTHROPIC -> "$origin/v1/chat/completions".takeIf { "api.anthropic.com" in origin }
            else -> null
        }
    }

    fun windowSpec(p: Provider, model: String): JsonObject? {
        val url = windowUrl(p) ?: return null
        // these addresses all read the key as a bearer token, whatever header the provider's own format uses: Google answers
        // "Missing or invalid Authorization header" there to a key sent as x-goog-api-key
        val h = Request.Builder().url(url).auth(p, WireBodies.CHAT).build().headers
        return buildJsonObject {
            put("url", url); put("model", if (WireBodies.detect(p) == WireBodies.GEMINI) model.removePrefix("models/") else model)
            putJsonArray("fallbacks") { fallbackModels(p, model).forEach { add(it) } }
            putJsonObject("headers") { for ((n, v) in h) put(n, v) }
            if (supportsEffort(p)) put("thinks", true)   // it has a setting for how deeply it thinks; the task says the level
        }
    }

    /** The first model of [chain] the sandbox can call, with the others as its backups: the sandbox goes on with the next one when a model gives no answer. */
    fun windowSpec(chain: List<Pair<Provider, String>>): JsonObject? {
        val specs = chain.mapNotNull { (p, m) ->
            windowSpec(p, m)?.let { s -> JsonObject(s + mapOf("name" to JsonPrimitive("$m (${p.name})"), "say" to JsonPrimitive(ModelIdentity.line(m, p.name)))) }
        }
        val first = specs.firstOrNull() ?: return null
        return if (specs.size == 1) first else JsonObject(first + ("backups" to JsonArray(specs.drop(1).take(12))))
    }

    /** The provider says this model id does not exist (any more): a missing or retired model, not a wrong address or key. */
    fun modelGone(code: Int, body: String): Boolean {
        if (code != 404 && code != 410) return false
        val b = body.lowercase()
        return "model" in b && ("not found" in b || "does not exist" in b || "no longer" in b || "deprecated" in b || "decommissioned" in b)
    }

    /** an empty balance or a used-up quota: asking the same model again does not help */
    fun noMoney(code: Int, body: String): Boolean {
        val b = body.lowercase()
        return code == 402 || (code in setOf(400, 403, 429) && listOf("insufficient balance", "insufficient_balance", "insufficient_quota", "insufficient_user_quota", "insufficient credit", "insufficient funds",
            "exceeded your current quota", "please recharge", "out of credit", "credit balance is too low", "balance or quota of this provider is used up").any { it in b })
    }

    /** Short, readable explanation instead of a raw HTTP dump. */
    fun friendly(code: Int, body: String, url: String? = null): String {
        val b = body.lowercase()
        val at = url?.let { u -> runCatching { java.net.URI(u) }.getOrNull()?.let { "${it.host}${it.path.orEmpty()}" } }
        return when {
            (code == 404 || code == 405) && at != null && (code == 405 || "cannot post" in b || "not found" in b || b.isBlank() || "<html" in b || "<!doctype" in b) ->
                "HTTP $code: $at does not accept chat requests. The Base URL of this provider is probably wrong: a website or a gateway address does not work here (the Cloud Agent Gateway goes under Settings > Cloud services). For Google AI use https://generativelanguage.googleapis.com/v1beta, for services with the standard chat API the address that ends in /v1."
            "client_not_allowed" in b || (code == 403 && "permission_error" in b) ->
                "This provider blocks chat apps like Zauric (it only allows its own approved coding clients). The key is fine, but the provider refuses this app. Use a provider that allows API access, such as Google AI or NVIDIA."
            "missing or invalid authorization header" in b -> "No API key reached the provider${at?.let { " ($it)" }.orEmpty()}. Add the key in Settings > provider."
            noMoney(code, body) -> "The balance or quota of this provider is used up (HTTP $code). Add credit there, or pick another model."
            code == 401 -> "The provider rejected the API key (401). Check the key in Settings > provider."
            code == 429 -> "The provider is rate limiting requests (429). Wait a moment and try again."
            code in 500..599 -> "The provider had a problem (HTTP $code). Try again shortly."
            else -> "HTTP $code: ${body.take(400)}"
        }
    }

    /** Reads any answer: a stream of events or one JSON body, in OpenAI chat, OpenAI responses, Anthropic or Gemini shape. The shape is recognised from the data itself, the format only breaks ties. */
    internal fun readResponse(resp: okhttp3.Response, fmt: String, onText: (String) -> Unit, onUsage: (Int) -> Unit = {}, onTokens: (Tokens) -> Unit = {}, onThinking: (String) -> Unit = {}, onThinkSig: (String) -> Unit = {}, onChunk: (JsonObject) -> Unit = {}): List<ToolCall> {
        val ct = resp.headers["Content-Type"].orEmpty()
        val acc = Acc(onText, onUsage, onThinking, onThinkSig)
        if (ct.contains("event-stream")) {
            val src = resp.body!!.source()
            while (true) {
                val line = src.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val data = line.substring(5).trim()
                if (data == "[DONE]") break
                if (data.isEmpty()) continue
                val obj = runCatching { AppJsonLenient.parseToJsonElement(data) as? JsonObject }.getOrNull() ?: continue
                onChunk(obj)
                acc.event(obj, fmt)
            }
        } else {
            val text = resp.body!!.string()
            if (text.isBlank()) throw IOException("empty response")   // connection dropped before the answer: retried like a network error
            val trimmed = text.trim()
            // some servers send an event stream without saying so
            if (trimmed.startsWith("data:") || trimmed.startsWith("event:")) {
                trimmed.lineSequence().filter { it.startsWith("data:") }.map { it.substring(5).trim() }.filter { it.isNotEmpty() && it != "[DONE]" }.forEach { d ->
                    (runCatching { AppJsonLenient.parseToJsonElement(d) as? JsonObject }.getOrNull())?.let { acc.event(it, fmt) }
                }
            } else {
                val obj = runCatching { AppJsonLenient.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
                    ?: throw LlmError(
                        if (trimmed.startsWith("<")) "The server answered with a web page, not an AI reply (wrong address, a login or block page?). Check the Base URL. Start of it: ${trimmed.replace(Regex("\\s+"), " ").take(160)}"
                        else "The server did not answer in a format Zauric can read. Start of it: ${trimmed.replace(Regex("\\s+"), " ").take(160)}", resp.code)
                acc.full(obj, fmt)
            }
        }
        acc.finish()
        onTokens(acc.tokens())
        return acc.result()
    }

    // ---------- request bodies ----------

    internal fun chatBody(model: String, system: String, msgs: List<LlmMsg>, tools: List<ToolDef>, effort: String?) = buildJsonObject {
        put("model", model)
        put("stream", true)
        effort?.let { put("reasoning_effort", it) }
        putJsonArray("messages") {
            add(buildJsonObject { put("role", "system"); put("content", system) })
            for (m in msgs) add(buildJsonObject {
                put("role", m.role)
                if (m.images.isNotEmpty()) putJsonArray("content") {
                    add(buildJsonObject { put("type", "text"); put("text", m.content.ifBlank { "(see the attached image)" }) })
                    m.images.forEach { im -> add(buildJsonObject { put("type", "image_url"); putJsonObject("image_url") { put("url", im.dataUrl) } }) }
                } else put("content", m.content)
                if (m.role == "assistant" && m.toolCalls.isNotEmpty()) putJsonArray("tool_calls") {
                    m.toolCalls.forEach { c ->
                        add(buildJsonObject {
                            put("id", c.id); put("type", "function")
                            putJsonObject("function") { put("name", c.name); put("arguments", c.args.ifBlank { "{}" }) }
                        })
                    }
                }
                if (m.role == "tool") { put("tool_call_id", m.toolCallId.orEmpty()); m.toolName?.let { put("name", it) } }
            })
        }
        if (tools.isNotEmpty()) putJsonArray("tools") {
            tools.forEach { t ->
                add(buildJsonObject {
                    put("type", "function")
                    putJsonObject("function") { put("name", t.name); put("description", t.description); put("parameters", t.params) }
                })
            }
        }
    }

    private fun responsesBody(model: String, system: String, msgs: List<LlmMsg>, tools: List<ToolDef>, effort: String?) = buildJsonObject {
        put("model", model)
        put("stream", true)
        effort?.let { e -> putJsonObject("reasoning") { put("effort", e) } }
        put("store", false)
        put("instructions", system)
        putJsonArray("input") {
            for (m in msgs) when (m.role) {
                "user" -> add(buildJsonObject {
                    put("role", "user")
                    if (m.images.isEmpty()) put("content", m.content) else putJsonArray("content") {
                        add(buildJsonObject { put("type", "input_text"); put("text", m.content.ifBlank { "(see the attached image)" }) })
                        m.images.forEach { im -> add(buildJsonObject { put("type", "input_image"); put("image_url", im.dataUrl) }) }
                    }
                })
                "assistant" -> {
                    if (m.content.isNotBlank()) add(buildJsonObject {
                        put("role", "assistant")
                        putJsonArray("content") { add(buildJsonObject { put("type", "output_text"); put("text", m.content) }) }
                    })
                    m.toolCalls.forEach { c ->
                        add(buildJsonObject {
                            put("type", "function_call"); put("call_id", c.id); put("name", c.name)
                            put("arguments", c.args.ifBlank { "{}" })
                        })
                    }
                }
                "tool" -> add(buildJsonObject {
                    put("type", "function_call_output"); put("call_id", m.toolCallId.orEmpty()); put("output", m.content)
                })
            }
        }
        if (tools.isNotEmpty()) putJsonArray("tools") {
            tools.forEach { t ->
                add(buildJsonObject {
                    put("type", "function"); put("name", t.name); put("description", t.description); put("parameters", t.params)
                })
            }
        }
    }

    // ---------- stream accumulation ----------

    private val ANTHROPIC_EVENTS = setOf("message_start", "content_block_start", "content_block_delta", "content_block_stop", "message_delta", "message_stop", "ping")

    private class Slot(var id: String = "", var name: String = "", val args: StringBuilder = StringBuilder())

    private class Acc(val onTextRaw: (String) -> Unit, val onUsageRaw: (Int) -> Unit = {}, val onThinking: (String) -> Unit = {}, val onSig: (String) -> Unit = {}) {
        var promptT = 0; var completionT = 0; var chars = 0
        // answers that carry their reasoning inside <think> tags (DeepSeek, Qwen, local models, or any model asked to) are split here
        private val split = ThinkSplit({ t -> chars += t.length; onTextRaw(t) }, onThinking)
        val onText: (String) -> Unit = { t -> split.feed(t) }
        fun finish() = split.finish()
        val onUsage: (Int) -> Unit = { n -> promptT = n; onUsageRaw(n) }
        private fun out(e: JsonElement?) { ((e as? JsonPrimitive)?.intOrNull)?.takeIf { it > 0 }?.let { completionT = it } }
        fun tokens(): Tokens = if (completionT > 0) Tokens(promptT, completionT, promptT == 0) else Tokens(promptT, Math.ceil(chars / 3.5).toInt(), true)
        val slots = LinkedHashMap<Int, Slot>()
        val done = ArrayList<ToolCall>()

        fun chatChunk(obj: JsonObject) {
            (obj["error"] as? JsonObject)?.let { throw LlmError(it["message"].str() ?: it.toString()) }
            (obj["usage"] as? JsonObject)?.let { u -> ((u["prompt_tokens"] ?: u["input_tokens"]) as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }?.let(onUsage); out(u["completion_tokens"] ?: u["output_tokens"]) }   // the provider's own count of the prompt
            val choice = (obj["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return
            val delta = (choice["delta"] as? JsonObject) ?: (choice["message"] as? JsonObject) ?: return
            (delta["reasoning_content"].str() ?: delta["reasoning"].str())?.takeIf { it.isNotEmpty() }?.let(onThinking)
            delta["content"].str()?.takeIf { it.isNotEmpty() }?.let(onText)
            (delta["tool_calls"] as? JsonArray)?.forEachIndexed { pos, e ->
                val o = e as? JsonObject ?: return@forEachIndexed
                val fn = o["function"] as? JsonObject
                val id = o["id"].str()
                val name = fn?.get("name").str()
                var idx = (o["index"] as? JsonPrimitive)?.intOrNull
                if (idx == null) idx = if (name != null || id != null) slots.size else maxOf(slots.size - 1, 0)
                val s = slots.getOrPut(idx) { Slot() }
                if (!id.isNullOrBlank()) s.id = id
                if (!name.isNullOrBlank()) s.name = name
                fn?.get("arguments").str()?.let { s.args.append(it) }
            }
        }

        /** One streamed event in any known shape. */
        fun event(obj: JsonObject, hint: String) {
            val t = obj["type"].str().orEmpty()
            when {
                t.startsWith("response.") || (t == "error" && hint == WireBodies.RESPONSES) -> responsesEvent(obj)
                t in ANTHROPIC_EVENTS -> anthropicEvent(obj)
                "candidates" in obj || "usageMetadata" in obj || "promptFeedback" in obj -> geminiChunk(obj)
                else -> chatChunk(obj)
            }
        }

        /** One whole (not streamed) answer in any known shape. */
        fun full(obj: JsonObject, hint: String) {
            when {
                obj["error"] != null && obj["choices"] == null -> chatChunk(obj)   // throws with the server's own message
                "choices" in obj -> chatChunk(obj)
                "output" in obj -> responsesFull(obj)
                "candidates" in obj || "promptFeedback" in obj -> geminiChunk(obj)
                obj["content"] is JsonArray -> anthropicFull(obj)
                obj["type"].str() == "error" -> throw LlmError(((obj["error"] as? JsonObject)?.get("message")).str() ?: obj.toString().take(300))
                else -> throw LlmError("The server answered, but not in a format Zauric knows (hint: $hint). Start of it: ${obj.toString().take(160)}")
            }
        }

        fun anthropicEvent(obj: JsonObject) {
            when (obj["type"].str()) {
                "message_start" -> (((obj["message"] as? JsonObject)?.get("usage") as? JsonObject)?.get("input_tokens") as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }?.let(onUsage)
                "message_delta" -> out((obj["usage"] as? JsonObject)?.get("output_tokens"))
                "content_block_start" -> {
                    val b = obj["content_block"] as? JsonObject ?: return
                    val idx = (obj["index"] as? JsonPrimitive)?.intOrNull ?: slots.size
                    when (b["type"].str()) {
                        "tool_use" -> slots[idx] = Slot(b["id"].str().orEmpty(), b["name"].str().orEmpty())
                        "thinking" -> { b["thinking"].str()?.takeIf { it.isNotEmpty() }?.let(onThinking); b["signature"].str()?.takeIf { it.isNotEmpty() }?.let(onSig) }
                        "text" -> b["text"].str()?.takeIf { it.isNotEmpty() }?.let(onText)
                    }
                }
                "content_block_delta" -> {
                    val d = obj["delta"] as? JsonObject ?: return
                    val idx = (obj["index"] as? JsonPrimitive)?.intOrNull ?: 0
                    when (d["type"].str()) {
                        "text_delta" -> d["text"].str()?.takeIf { it.isNotEmpty() }?.let(onText)
                        "thinking_delta" -> d["thinking"].str()?.takeIf { it.isNotEmpty() }?.let(onThinking)
                        "signature_delta" -> d["signature"].str()?.takeIf { it.isNotEmpty() }?.let(onSig)
                        "input_json_delta" -> d["partial_json"].str()?.let { slots.getOrPut(idx) { Slot() }.args.append(it) }
                    }
                }
                "error" -> throw LlmError(((obj["error"] as? JsonObject)?.get("message")).str() ?: obj.toString().take(300))
            }
        }

        fun anthropicFull(obj: JsonObject) {
            (((obj["usage"] as? JsonObject)?.get("input_tokens")) as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }?.let(onUsage)
            out((obj["usage"] as? JsonObject)?.get("output_tokens"))
            (obj["content"] as? JsonArray)?.forEach { e ->
                val b = e as? JsonObject ?: return@forEach
                when (b["type"].str()) {
                    "thinking" -> { b["thinking"].str()?.takeIf { it.isNotEmpty() }?.let(onThinking); b["signature"].str()?.takeIf { it.isNotEmpty() }?.let(onSig) }
                    "text" -> b["text"].str()?.takeIf { it.isNotEmpty() }?.let(onText)
                    "tool_use" -> done += ToolCall(b["id"].str() ?: "call_${Ids.id().take(8)}", b["name"].str().orEmpty(), (b["input"] ?: JsonObject(emptyMap())).toString())
                }
            }
        }

        fun geminiChunk(obj: JsonObject) {
            (obj["error"] as? JsonObject)?.let { throw LlmError(it["message"].str() ?: it.toString().take(300)) }
            (((obj["usageMetadata"] as? JsonObject)?.get("promptTokenCount")) as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }?.let(onUsage)
            out((obj["usageMetadata"] as? JsonObject)?.get("candidatesTokenCount"))
            (obj["promptFeedback"] as? JsonObject)?.get("blockReason").str()?.let { throw LlmError("Google AI blocked this request ($it).") }
            val cand = (obj["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return
            ((cand["content"] as? JsonObject)?.get("parts") as? JsonArray)?.forEach { e ->
                val part = e as? JsonObject ?: return@forEach
                if ((part["thought"] as? JsonPrimitive)?.booleanOrNull == true) { part["text"].str()?.takeIf { it.isNotEmpty() }?.let(onThinking); return@forEach }   // the model's reasoning summary
                part["text"].str()?.takeIf { it.isNotEmpty() }?.let(onText)
                (part["functionCall"] as? JsonObject)?.let { fc -> done += ToolCall("call_${Ids.id().take(8)}", fc["name"].str().orEmpty(), (fc["args"] ?: JsonObject(emptyMap())).toString()) }
            }
        }

        fun responsesEvent(obj: JsonObject) {
            when (obj["type"].str()) {
                "response.output_text.delta" -> obj["delta"].str()?.let(onText)
                "response.reasoning_summary_text.delta", "response.reasoning_text.delta" -> obj["delta"].str()?.takeIf { it.isNotEmpty() }?.let(onThinking)
                "response.output_item.done" -> {
                    val item = obj["item"] as? JsonObject ?: return
                    if (item["type"].str() == "function_call") {
                        done += ToolCall(
                            item["call_id"].str() ?: item["id"].str() ?: "call_${Ids.id().take(8)}",
                            item["name"].str().orEmpty(), item["arguments"].str().orEmpty(),
                        )
                    }
                }
                "response.completed" -> { val u = (obj["response"] as? JsonObject)?.get("usage") as? JsonObject; (u?.get("input_tokens") as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }?.let(onUsage); out(u?.get("output_tokens")) }
                "response.failed", "error" -> {
                    val e = (obj["response"] as? JsonObject)?.get("error") ?: obj["error"] ?: obj
                    throw LlmError((e as? JsonObject)?.get("message").str() ?: e.toString().take(300))
                }
            }
        }

        fun responsesFull(obj: JsonObject) {
            (obj["output"] as? JsonArray)?.forEach { e ->
                val item = e as? JsonObject ?: return@forEach
                when (item["type"].str()) {
                    "reasoning" -> (item["summary"] as? JsonArray)?.forEach { c -> (c as? JsonObject)?.get("text").str()?.takeIf { it.isNotEmpty() }?.let(onThinking) }
                    "message" -> (item["content"] as? JsonArray)?.forEach { c ->
                        (c as? JsonObject)?.get("text").str()?.let(onText)
                    }
                    "function_call" -> done += ToolCall(
                        item["call_id"].str() ?: "call_${Ids.id().take(8)}",
                        item["name"].str().orEmpty(), item["arguments"].str().orEmpty(),
                    )
                }
            }
        }

        fun result(): List<ToolCall> {
            val fromSlots = slots.values.filter { it.name.isNotBlank() }.map {
                ToolCall(it.id.ifBlank { "call_${Ids.id().take(8)}" }, it.name, it.args.toString().ifBlank { "{}" })
            }
            return (fromSlots + done).filter { it.name.isNotBlank() }
        }
    }
}

/** Splits a streamed answer into the part inside <think>...</think> (the model's reasoning) and the rest, even when a tag arrives in two pieces. */
class ThinkSplit(private val answer: (String) -> Unit, private val think: (String) -> Unit) {
    private var inThink = false
    private val buf = StringBuilder()
    fun feed(s: String) { buf.append(s); drain(false) }
    fun finish() { drain(true) }
    private fun emit(t: String) { if (t.isNotEmpty()) if (inThink) think(t) else answer(t) }
    private fun drain(end: Boolean) {
        while (true) {
            val tags = if (inThink) CLOSE else OPEN
            var idx = -1; var len = 0
            for (t in tags) { val i = buf.indexOf(t); if (i >= 0 && (idx < 0 || i < idx)) { idx = i; len = t.length } }
            if (idx >= 0) { emit(buf.substring(0, idx)); buf.delete(0, idx + len); inThink = !inThink; continue }
            // no whole tag: hold back only what could be the start of one
            var keep = 0
            if (!end) for (t in tags) for (k in minOf(t.length - 1, buf.length) downTo 1) if (buf.endsWith(t.substring(0, k))) { keep = maxOf(keep, k); break }
            emit(buf.substring(0, buf.length - keep)); buf.delete(0, buf.length - keep)
            return
        }
    }
    private fun StringBuilder.endsWith(s: String) = length >= s.length && substring(length - s.length) == s
    companion object {
        val OPEN = listOf("<think>", "<thinking>"); val CLOSE = listOf("</think>", "</thinking>")
        /** the text with its think tags and what is inside them removed */
        fun strip(s: String): String = whole(s).first.ifBlank { s }

        private val TAG = Regex("<(/?)(think|thinking)>", RegexOption.IGNORE_CASE)
        /** a tool result the model wrote itself (no tool ran): it is invented, so it never reaches the answer */
        private val FAKE_RESULT = Regex("<(function_results|tool_results?|tool_response)>", RegexOption.IGNORE_CASE)
        private val FAKE_BLOCK = Regex("<(function_results|function_calls|tool_results?|tool_response)>[\\s\\S]*?(</\\1>|$)", RegexOption.IGNORE_CASE)
        private val FAKE_TAG = Regex("</?(function_results|function_calls|tool_results?|tool_response|result|output)>", RegexOption.IGNORE_CASE)

        /** true when the text has a tool result the model made up (it wrote the result instead of calling the tool) */
        fun faked(s: String): Boolean = FAKE_RESULT.findAll(s).any { !inCode(s, it.range.first, it.range.last + 1) }

        /** a tag written inside `code` or a ``` block is text the model is showing, not a real tag */
        private fun inCode(s: String, from: Int, to: Int): Boolean {
            if (from > 0 && s[from - 1] == '`' && to < s.length && s[to] == '`') return true
            var n = 0; var i = s.indexOf("```")
            while (i in 0 until from) { n++; i = s.indexOf("```", i + 3) }
            return n % 2 == 1
        }

        /**
         * A whole message split into (answer, reasoning or null). Unlike streaming, it also understands closing tags that have no
         * opening one: the model opened its reasoning in an earlier step (or the provider put the opening tag in the prompt), so
         * everything before such a closing tag is reasoning too, however many of them there are. A tool result the model wrote
         * itself is cut from the answer, and a stray tag never reaches it.
         */
        fun whole(s: String): Pair<String, String?> {
            val tags = TAG.findAll(s).filter { !inCode(s, it.range.first, it.range.last + 1) }.toList()
            if (tags.isEmpty() && !faked(s) && !CallMarkup.has(s) && !AdStrip.has(s) && !StepEcho.has(s)) return s to null
            val ans = StringBuilder(); val th = ArrayList<String>(); var inside = false; var last = 0
            for (m in tags) {
                val seg = s.substring(last, m.range.first); last = m.range.last + 1
                if (inside) th += seg else ans.append(seg)
                if (m.groupValues[1] == "/") { if (inside) inside = false else { th += ans.toString(); ans.clear() } }
                else inside = true
            }
            s.substring(last).let { if (inside) th += it else ans.append(it) }
            var answer = ans.toString()
            FAKE_RESULT.findAll(answer).firstOrNull { !inCode(answer, it.range.first, it.range.last + 1) }?.let { answer = answer.substring(0, it.range.first) }
            answer = AdStrip.strip(StepEcho.strip(CallMarkup.strip(answer)))
            answer = FAKE_BLOCK.replace(answer) { if (CallMarkup.quoted(answer, it.range.first)) it.value else "" }
            val thought = th.joinToString("\n\n") { FAKE_TAG.replace(FAKE_BLOCK.replace(CallMarkup.strip(it), ""), "").trim() }.replace(Regex("\n{3,}"), "\n\n").trim()
            return answer.trim() to thought.ifBlank { null }
        }
    }
}

val AppJsonLenient = Json { ignoreUnknownKeys = true; isLenient = true }
