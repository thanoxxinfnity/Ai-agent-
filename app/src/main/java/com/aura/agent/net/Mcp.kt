package com.aura.agent.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One MCP server the user added. Headers (often a token) are stored only in the app's encrypted storage. */
@Serializable
data class McpServer(
    val id: String,
    val name: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    /** connected = used by the agent; turned off = disconnected but kept in the list */
    val enabled: Boolean = true,
)

class McpTool(val name: String, val description: String, val schema: JsonObject, val readOnly: Boolean)

open class McpException(msg: String) : Exception(msg)

/**
 * The network failed (no signal, a timeout, a dropped connection), not the server. [sent] = the request may have reached the
 * server, so repeating a tool that changes something could do it twice.
 */
class McpNetwork(msg: String, val sent: Boolean) : McpException(msg)

internal fun mcpNetwork(e: IOException): McpNetwork {
    val notSent = e is java.net.ConnectException || e is java.net.UnknownHostException || e is java.net.NoRouteToHostException ||
        (e is java.net.SocketTimeoutException && e.message.orEmpty().contains("connect", ignoreCase = true))
    return McpNetwork("Could not reach the server: ${e.message ?: "network error"}", sent = !notSent)
}

/** The address answered, but not as a Streamable HTTP MCP server (the caller may try the older SSE transport). */
class McpNotStreamable(msg: String) : McpException(msg)

/**
 * Minimal MCP client: initialize, tools/list, tools/call. Speaks Streamable HTTP (the current remote transport; a reply can be plain JSON
 * or a short event stream) and the older SSE transport (an address ending in /sse, or one that does not answer Streamable HTTP).
 */
class McpClient(private val server: McpServer, private val http: OkHttpClient = defaultHttp) {
    private var sessionId: String? = null
    private var nextId = 1
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun builder(): Request.Builder {
        val b = Request.Builder().url(server.url)
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", PROTOCOL)
        sessionId?.let { b.header("Mcp-Session-Id", it) }
        return withUserHeaders(b)
    }

    private fun withUserHeaders(b: Request.Builder): Request.Builder {
        server.headers.forEach { (k, v) ->
            if (k.isBlank()) return@forEach
            // a header name or value with a space, a line break or a non-ASCII character would crash OkHttp: say which one instead
            try { b.header(k.trim(), v.trim()) } catch (e: IllegalArgumentException) {
                throw McpException("The header \"${k.trim().take(40)}\" is not valid (names may not contain spaces, and neither names nor values may contain line breaks or special characters). Fix it in the server's settings.")
            }
        }
        return b
    }

    private fun readReply(resp: okhttp3.Response, id: Int): JsonObject {
        val ct = resp.header("Content-Type").orEmpty()
        val body = resp.body?.string().orEmpty()
        val candidates: List<String> = if (ct.contains("event-stream")) {
            body.replace("\r\n", "\n").split("\n\n").mapNotNull { ev ->
                ev.lines().filter { it.startsWith("data:") }.joinToString("\n") { it.removePrefix("data:").trim() }.takeIf { it.isNotBlank() }
            }
        } else listOf(body)
        for (c in candidates) {
            val el = runCatching { json.parseToJsonElement(c) }.getOrNull() ?: continue
            val objs = if (el is JsonArray) el.mapNotNull { it as? JsonObject } else listOfNotNull(el as? JsonObject)
            objs.firstOrNull { (it["id"] as? JsonPrimitive)?.intOrNull == id || (it["id"] as? JsonPrimitive)?.contentOrNull == id.toString() }?.let { return it }
        }
        throw McpException("The server sent no answer for the request.")
    }

    private fun initParams() = buildJsonObject {
        put("protocolVersion", PROTOCOL)
        putJsonObject("capabilities") { }
        putJsonObject("clientInfo") { put("name", "Zauric"); put("version", "1.0") }
    }

    private fun initialize() {
        sessionId = null
        close()
        if (looksLikeSse()) openSse()
        else try {
            rpc("initialize", initParams(), retried = true)
        } catch (e: McpNotStreamable) {
            // not a Streamable HTTP address: the same address may be an old-style SSE server
            try { openSse(); rpc("initialize", initParams(), retried = true) } catch (e2: McpException) { throw McpException(e.message.orEmpty()) }
            notify("notifications/initialized"); return
        }
        if (sse != null) rpc("initialize", initParams(), retried = true)
        notify("notifications/initialized")
    }

    private fun looksLikeSse() = runCatching { server.url.toHttpUrl().encodedPath.trimEnd('/').endsWith("/sse") }.getOrDefault(false)

    // ------------------------------------------------------------ older SSE transport: GET opens an event stream that names a POST address; answers come back on the stream

    @Volatile private var sse: SseLink? = null

    private inner class SseLink {
        val pending = java.util.concurrent.ConcurrentHashMap<Int, java.util.concurrent.CompletableFuture<JsonObject>>()
        val ready = java.util.concurrent.CountDownLatch(1)
        @Volatile var postUrl: String? = null
        @Volatile var failure: String? = null
        @Volatile var closing = false
        @Volatile var call: okhttp3.Call? = null
        val dead get() = failure != null

        fun open() {
            val req = withUserHeaders(Request.Builder().url(server.url).header("Accept", "text/event-stream").header("Cache-Control", "no-cache")).get().build()
            val c = http.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).callTimeout(0, TimeUnit.MILLISECONDS).build().newCall(req)
            call = c
            Thread {
                try {
                    c.execute().use { resp ->
                        if (!resp.isSuccessful) { failure = "HTTP ${resp.code}"; return@use }
                        val src = resp.body?.source() ?: run { failure = "empty reply"; return@use }
                        var event = ""; val data = StringBuilder()
                        while (true) {
                            val line = src.readUtf8Line() ?: break
                            when {
                                line.isEmpty() -> { dispatch(event, data.toString()); event = ""; data.clear() }
                                line.startsWith("event:") -> event = line.substring(6).trim()
                                line.startsWith("data:") -> { if (data.isNotEmpty()) data.append('\n'); data.append(line.substring(5).trim()) }
                            }
                        }
                        if (failure == null) failure = "the server closed the stream"
                    }
                } catch (e: Exception) { if (!closing && failure == null) failure = e.message ?: "network error" }
                finally {
                    if (failure == null) failure = "the stream ended"
                    ready.countDown()
                    pending.values.forEach { it.completeExceptionally(McpException("The connection to the server was lost.")) }
                }
            }.apply { isDaemon = true; name = "aura-mcp-sse" }.start()
            if (!ready.await(15, TimeUnit.SECONDS) && postUrl == null) { c.cancel(); throw McpNotStreamable("The server did not announce a message address (older SSE MCP servers must send an endpoint event).") }
            if (postUrl == null) throw McpNotStreamable("This address does not speak Streamable HTTP MCP or the older SSE transport (${failure ?: "no endpoint event"}).")
        }

        fun dispatch(event: String, data: String) {
            if (event == "endpoint") {
                // only the server's own host may receive our messages
                val base = server.url.toHttpUrl()
                val target = base.resolve(data.trim())
                if (target != null && target.host == base.host) postUrl = target.toString()
                ready.countDown()
                return
            }
            if (!data.startsWith("{") && !data.startsWith("[")) return
            val el = runCatching { json.parseToJsonElement(data) }.getOrNull() ?: return
            val objs = if (el is JsonArray) el.mapNotNull { it as? JsonObject } else listOfNotNull(el as? JsonObject)
            for (o in objs) {
                val id = (o["id"] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() } ?: continue
                pending.remove(id)?.complete(o)
            }
        }
    }

    private fun openSse() {
        val l = SseLink()
        try { l.open() } catch (e: McpException) { l.call?.cancel(); throw e }
        sse = l
    }

    private fun postSse(l: SseLink, body: JsonObject): Int {
        val url = l.postUrl ?: throw McpException("The server did not announce a message address.")
        val req = withUserHeaders(Request.Builder().url(url).header("Content-Type", "application/json")).post(body.toString().toRequestBody(Http.JSON)).build()
        http.newCall(req).execute().use { r ->
            if (r.code == 401 || r.code == 403) throw McpException("The server refused access (${r.code}). Check the token or header you entered.")
            return r.code
        }
    }

    private fun rpcSse(l: SseLink, method: String, params: JsonObject?, retried: Boolean): JsonObject {
        if (l.dead && !retried && method != "initialize") { initialize(); return rpc(method, params, retried = true) }
        val id = nextId++
        val fut = java.util.concurrent.CompletableFuture<JsonObject>()
        l.pending[id] = fut
        val body = buildJsonObject { put("jsonrpc", "2.0"); put("id", id); put("method", method); if (params != null) put("params", params) }
        try {
            val code = postSse(l, body)
            if (code in 400..599) {
                l.pending.remove(id)
                if ((code == 404 || code == 410) && !retried && method != "initialize") { initialize(); return rpc(method, params, retried = true) }
                throw McpException("HTTP $code from the server's message address.")
            }
            val msg = try { fut.get(SSE_WAIT_SECONDS, TimeUnit.SECONDS) } catch (e: java.util.concurrent.TimeoutException) {
                l.pending.remove(id); throw McpNetwork("The server did not answer in time.", sent = true)
            } catch (e: java.util.concurrent.ExecutionException) { throw (e.cause as? McpException ?: McpException("The connection to the server was lost.")) }
            (msg["error"] as? JsonObject)?.let { throw McpException((it["message"] as? JsonPrimitive)?.contentOrNull ?: "The server returned an error.") }
            return (msg["result"] as? JsonObject) ?: buildJsonObject { }
        } catch (e: IOException) {
            l.pending.remove(id)
            throw mcpNetwork(e)
        }
    }

    /** Ends an open SSE stream (a no-op for Streamable HTTP). */
    fun close() { sse?.let { it.closing = true; it.call?.cancel() }; sse = null }

    private fun rpc(method: String, params: JsonObject?, retried: Boolean = false): JsonObject {
        sse?.let { return rpcSse(it, method, params, retried) }
        val hadSession = sessionId != null
        val id = nextId++
        val body = buildJsonObject { put("jsonrpc", "2.0"); put("id", id); put("method", method); if (params != null) put("params", params) }
        val req = builder().post(body.toString().toRequestBody(Http.JSON)).build()
        try {
            http.newCall(req).execute().use { resp ->
                if (method == "initialize") resp.header("Mcp-Session-Id")?.let { sessionId = it }
                if (!resp.isSuccessful) {
                    val b = resp.body?.string().orEmpty().take(300)
                    // the server forgot our session (it restarted or it expired): start a new one once and repeat the call
                    if (resp.code == 404 && hadSession && !retried && method != "initialize") { initialize(); return rpc(method, params, retried = true) }
                    throw McpException(when (resp.code) {
                        401, 403 -> "The server refused access (${resp.code}). Check the token or header you entered."
                        404, 405 -> if (method == "initialize") throw McpNotStreamable("This address does not speak Streamable HTTP MCP (HTTP ${resp.code}), nor the older SSE transport. Use the server's /mcp address, or its /sse address.") else "HTTP ${resp.code}: $b"
                        else -> "HTTP ${resp.code}: $b"
                    })
                }
                val msg = readReply(resp, id)
                (msg["error"] as? JsonObject)?.let { throw McpException((it["message"] as? JsonPrimitive)?.contentOrNull ?: "The server returned an error.") }
                return (msg["result"] as? JsonObject) ?: buildJsonObject { }
            }
        } catch (e: IOException) {
            throw mcpNetwork(e)
        }
    }

    private fun notify(method: String) {
        val body = buildJsonObject { put("jsonrpc", "2.0"); put("method", method) }
        sse?.let { l -> runCatching { postSse(l, body) }; return }
        runCatching { http.newCall(builder().post(body.toString().toRequestBody(Http.JSON)).build()).execute().use { } }
    }

    suspend fun connect(): List<McpTool> = withContext(Dispatchers.IO) {
        initialize()
        listTools()
    }

    private fun listTools(): List<McpTool> {
        val out = ArrayList<McpTool>()
        var cursor: String? = null
        repeat(10) {
            val r = rpc("tools/list", cursor?.let { c -> buildJsonObject { put("cursor", c) } })
            (r["tools"] as? JsonArray)?.forEach { t ->
                val o = t as? JsonObject ?: return@forEach
                val name = (o["name"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
                val schema = (o["inputSchema"] as? JsonObject) ?: buildJsonObject { put("type", "object"); putJsonObject("properties") { } }
                val ro = ((o["annotations"] as? JsonObject)?.get("readOnlyHint") as? JsonPrimitive)?.booleanOrNull == true
                out += McpTool(name, (o["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(), schema, ro)
            }
            cursor = (r["nextCursor"] as? JsonPrimitive)?.contentOrNull
            if (cursor.isNullOrBlank()) return out
        }
        return out
    }

    /** Runs one tool and returns its text. Errors from the tool come back as text beginning with ERROR so the agent can react. */
    suspend fun call(tool: String, args: JsonObject): String = withContext(Dispatchers.IO) {
        val r = rpc("tools/call", buildJsonObject { put("name", tool); put("arguments", args) })
        val isError = (r["isError"] as? JsonPrimitive)?.booleanOrNull == true
        val text = (r["content"] as? JsonArray).orEmpty().joinToString("\n") { c ->
            val o = c as? JsonObject
            when ((o?.get("type") as? JsonPrimitive)?.contentOrNull) {
                "text" -> (o["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                "image" -> "[image ${(o["mimeType"] as? JsonPrimitive)?.contentOrNull.orEmpty()} omitted]"
                "resource" -> ((o["resource"] as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull ?: "[resource]"
                else -> o?.toString().orEmpty()
            }
        }.ifBlank { (r["structuredContent"] as? JsonObject)?.toString().orEmpty() }.ifBlank { "(the tool returned no text)" }
        val capped = if (text.length > MAX_RESULT) text.take(MAX_RESULT) + "\n... [cut at $MAX_RESULT characters]" else text
        if (isError) "ERROR: $capped" else capped
    }

    companion object {
        const val PROTOCOL = "2025-06-18"
        const val MAX_RESULT = 20_000
        const val SSE_WAIT_SECONDS = 100L
        val defaultHttp: OkHttpClient = Http.client.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()
    }
}

/** One server entry of the public MCP registry (registry.modelcontextprotocol.io). */
class RegistryHeader(val name: String, val description: String, val required: Boolean, val secret: Boolean)
class RegistryEntry(
    val name: String, val description: String, val version: String, val url: String, val headers: List<RegistryHeader>, val repo: String,
    /** the project's home page and an icon address, when the registry lists them (used for the logo) */
    val website: String = "", val icon: String = "",
    /** shown with the Featured ones: a readable title and a group (Docs, Developer, Search ...) */
    val title: String = "", val category: String = "",
) {
    val shownName get() = title.ifBlank { name.substringAfterLast('/') }
    /** places a logo may live, best first: the listed icon, then the favicon of the project's site, of the server's own host and of its main domain */
    fun logoCandidates(): List<String> {
        val out = LinkedHashSet<String>()
        if (icon.startsWith("https://")) out += icon
        listOf(website, url, repo.takeIf { !it.contains("github.com") }.orEmpty()).forEach { u ->
            val host = runCatching { java.net.URI(u).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: return@forEach
            out += "https://$host/favicon.ico"
            val parts = host.split('.'); if (parts.size > 2) out += "https://${parts.takeLast(2).joinToString(".")}/favicon.ico"
        }
        return out.toList()
    }
}

/**
 * Well-known remote servers shown first in Browse. Open ones need nothing; "token" ones need the key or token from the provider's account,
 * which goes in the header named here and stays on the phone. Servers that only offer a browser sign-in (OAuth) are not listed because Zauric cannot sign in for you yet.
 */
object McpFeatured {
    private fun e(name: String, title: String, desc: String, url: String, cat: String, site: String, vararg hdr: RegistryHeader) =
        RegistryEntry(name, desc, "", url, hdr.toList(), "", website = site, title = title, category = cat)
    private fun token(name: String, hint: String) = RegistryHeader(name, hint, true, true)
    val CATEGORIES = listOf("All", "Docs", "Developer", "Search", "Data")
    val all: List<RegistryEntry> = listOf(
        e("featured/deepwiki", "DeepWiki", "Ask questions about any public GitHub repository and read its generated wiki.", "https://mcp.deepwiki.com/mcp", "Developer", "https://deepwiki.com"),
        e("featured/context7", "Context7", "Up-to-date documentation and code examples for libraries and frameworks.", "https://mcp.context7.com/mcp", "Docs", "https://context7.com"),
        e("featured/cloudflare-docs", "Cloudflare Docs", "Search the Cloudflare developer documentation.", "https://docs.mcp.cloudflare.com/mcp", "Docs", "https://developers.cloudflare.com"),
        e("featured/microsoft-learn", "Microsoft Learn", "Search official Microsoft and Azure documentation.", "https://learn.microsoft.com/api/mcp", "Docs", "https://learn.microsoft.com"),
        e("featured/gitmcp", "GitMCP", "Turn any GitHub repository's docs and code into context (use gitmcp.io/owner/repo).", "https://gitmcp.io/docs", "Developer", "https://gitmcp.io"),
        e("featured/exa", "Exa Search", "Web search and page content for AI agents.", "https://mcp.exa.ai/mcp", "Search", "https://exa.ai"),
        e("featured/huggingface", "Hugging Face", "Search models, datasets, Spaces and papers on the Hub. Works without a token; add one for private items.", "https://huggingface.co/mcp", "Data", "https://huggingface.co"),
        e("featured/github", "GitHub", "Repositories, issues, pull requests and code search with your own token.", "https://api.githubcopilot.com/mcp/", "Developer", "https://github.com", token("Authorization", "Bearer YOUR_GITHUB_TOKEN")),
        e("featured/linear", "Linear", "Issues and projects with a Linear API key.", "https://mcp.linear.app/mcp", "Developer", "https://linear.app", token("Authorization", "Bearer YOUR_LINEAR_API_KEY")),
    )
    fun matching(query: String, category: String): List<RegistryEntry> = all.filter { f ->
        (category == "All" || f.category == category) &&
            (query.isBlank() || query.trim().lowercase().split(Regex("\\s+")).all { w -> w in f.title.lowercase() || w in f.description.lowercase() || w in f.category.lowercase() })
    }
}

/**
 * Payment services are not offered as MCP servers and cannot be connected: a leaked key or a wrong step there costs real money. This looks
 * at the server's address and its own name, not at every description that mentions a price.
 */
object McpPay {
    const val MSG = "Payment services cannot be connected in Zauric, to keep your money safe."
    private val names = "stripe|paypal|razorpay|square(?:up)?|adyen|braintree|plaid|paddle|payu|paytm|phonepe|cashfree|mollie|klarna|payoneer|wise|venmo|revolut|gocardless|checkoutcom|lemonsqueezy|flutterwave|paystack|mercadopago|xendit|worldpay|instamojo|coinbase|binance|x402|alipay"
    private val word = Regex("(?:^|[^a-z0-9])(?:$names|payments?|wallets?|checkout|billing|invoic(?:e|es|ing))(?:$|[^a-z0-9])")
    private val about = Regex("(?:accept|process|collect|make|send|manage|create)\\w*\\s+(?:\\w+\\s+){0,2}(?:payments?|payouts?|refunds?|money)|payment (?:gateway|processing|links?|provider)|(?:crypto|bitcoin|usdc) (?:wallet|payments?|transfers?)")
    fun blocked(name: String, url: String, description: String = ""): Boolean =
        word.containsMatchIn(name.lowercase().substringBefore(" (")) || word.containsMatchIn(url.lowercase().substringAfter("://").substringBefore('?')) || about.containsMatchIn(description.lowercase())
}

object McpRegistry {
    @Volatile var base = "https://registry.modelcontextprotocol.io"

    class Page(val entries: List<RegistryEntry>, val next: String?)

    /** Servers that offer a Streamable HTTP address. Others (local packages) cannot run on a phone and are left out. */
    suspend fun search(query: String, limit: Int = 30): List<RegistryEntry> = searchPage(query, null).entries.take(limit)

    /** One page of the registry; [Page.next] is the cursor for the page after it (null at the end). */
    suspend fun searchPage(query: String, cursor: String?): Page = withContext(Dispatchers.IO) {
        val url = "${base.trimEnd('/')}/v0/servers".toHttpUrl().newBuilder().addQueryParameter("limit", "100").addQueryParameter("version", "latest")
            .apply { if (query.isNotBlank()) addQueryParameter("search", query.trim()); if (!cursor.isNullOrBlank()) addQueryParameter("cursor", cursor) }.build()
        val req = Request.Builder().url(url).header("Accept", "application/json").build()
        val body = try {
            Http.client.newCall(req).execute().use {
                if (!it.isSuccessful) throw McpException("The MCP registry answered HTTP ${it.code}.")
                it.body?.string().orEmpty()
            }
        } catch (e: IOException) { throw McpException("Could not reach the MCP registry: ${e.message ?: "network error"}") }
        val next = (((runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull())?.get("metadata") as? JsonObject)?.get("nextCursor") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        Page(parse(body), next)
    }

    internal fun parse(body: String): List<RegistryEntry> {
        val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return emptyList()
        val out = ArrayList<RegistryEntry>()
        for (item in (root["servers"] as? JsonArray).orEmpty()) {
            val s = ((item as? JsonObject)?.get("server") as? JsonObject) ?: (item as? JsonObject) ?: continue
            val remotes = (s["remotes"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val r = remotes.firstOrNull { (it["type"] as? JsonPrimitive)?.contentOrNull == "streamable-http" } ?: remotes.firstOrNull { (it["type"] as? JsonPrimitive)?.contentOrNull == "sse" } ?: continue
            val url = (r["url"] as? JsonPrimitive)?.contentOrNull ?: continue
            if ('{' in url) continue   // templated addresses need values Zauric cannot guess
            val headers = (r["headers"] as? JsonArray).orEmpty().mapNotNull { h ->
                val o = h as? JsonObject ?: return@mapNotNull null
                val n = (o["name"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                RegistryHeader(n, (o["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(), (o["isRequired"] as? JsonPrimitive)?.booleanOrNull == true, (o["isSecret"] as? JsonPrimitive)?.booleanOrNull == true)
            }
            out += RegistryEntry(
                (s["name"] as? JsonPrimitive)?.contentOrNull ?: continue,
                (s["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                (s["version"] as? JsonPrimitive)?.contentOrNull.orEmpty(), url, headers,
                ((s["repository"] as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull.orEmpty(),
                website = (s["websiteUrl"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                icon = ((s["icons"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("src").let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
            )
        }
        return out.distinctBy { it.name }.filterNot { McpPay.blocked(it.name, it.url, it.description) }
    }
}
