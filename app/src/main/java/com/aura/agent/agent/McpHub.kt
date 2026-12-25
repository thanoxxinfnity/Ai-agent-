package com.aura.agent.agent

import com.aura.agent.data.Extras
import com.aura.agent.data.Ids
import com.aura.agent.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.*
import java.util.concurrent.ConcurrentHashMap

/** Where one MCP server stands right now, as shown in Settings. */
sealed class McpStatus {
    object Off : McpStatus()
    object Connecting : McpStatus()
    class Connected(val tools: Int) : McpStatus()
    class Failed(val reason: String) : McpStatus()
}

/**
 * Keeps the MCP servers the user connected and gives their tools to the agent as ordinary tools named mcp__server__tool.
 * Connecting and disconnecting is instant for the user; a server that is switched off is never contacted.
 */
class McpHub(private val extras: Extras) {
    companion object {
        /** the browser MCP address from Settings > Cloud services, connected for the phone's agent too */
        const val CLOUD_BROWSER = "cloud-browser"
        /** a slow or dropping network: connecting is tried this many more times, and so is a tool call when that is safe */
        const val RETRIES = 2
        /** a server that just failed is not tried again by every message for this long (Settings can still connect it at once) */
        const val FAILED_PAUSE_MS = 60_000L
    }
    /** connects run here, so a slow server never holds up an answer for long: it keeps connecting and its tools join the next step */
    private val bg = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = HashMap<String, Deferred<Result<Int>>>()
    private val failedAt = ConcurrentHashMap<String, Long>()
    /** wait before the first retry (doubled for the next one) */
    @Volatile var retryDelayMs = 1500L

    private class Conn(val server: McpServer, val client: McpClient, val tools: List<McpTool>)

    private val conns = ConcurrentHashMap<String, Conn>()
    private val _status = MutableStateFlow<Map<String, McpStatus>>(emptyMap())
    val status: StateFlow<Map<String, McpStatus>> = _status.asStateFlow()
    @Volatile private var names: Map<String, Pair<Conn, McpTool>> = emptyMap()
    /** servers whose tools the user already approved during this run of the app */
    private val trusted = java.util.Collections.synchronizedSet(HashSet<String>())

    private fun setStatus(id: String, s: McpStatus) { _status.value = _status.value + (id to s) }

    private fun slug(s: String) = s.lowercase().replace(Regex("[^a-z0-9_]+"), "_").trim('_').ifBlank { "x" }

    private fun rebuildNames() {
        val out = LinkedHashMap<String, Pair<Conn, McpTool>>()
        for (c in conns.values.sortedBy { it.server.name }) for (t in c.tools) {
            var n = "mcp__${slug(c.server.name).take(20)}__${slug(t.name)}".take(64)
            var i = 2
            while (n in out) n = (n.take(60) + "_" + i++)
            out[n] = c to t
        }
        names = out
    }

    /**
     * The browser MCP server from Settings > Cloud services (the user's own, for example on Altare), as one more server for the
     * phone's agent. Left out when the same address is already in the MCP list.
     */
    fun cloudBrowser(): McpServer? {
        val u = extras.cloudMcpUrl.value.trim()
        if (!(u.startsWith("https://") || u.startsWith("http://"))) return null
        if (extras.mcpServers.value.any { it.url.trim().trimEnd('/') == u.trimEnd('/') }) return null
        return McpServer(CLOUD_BROWSER, "Cloud browser", u, enabled = extras.cloudMcpOn.value)
    }

    /** every server the agent may use: the cloud browser first, then the ones added in Settings > MCP */
    fun servers(): List<McpServer> = listOfNotNull(cloudBrowser()) + extras.mcpServers.value

    /**
     * Connects one server; the result is the number of tools it offers. A slow or dropped network is tried again [RETRIES] times
     * (a wrong address or a refused token is not), and [onRetry] says so.
     */
    suspend fun connect(s: McpServer, client: McpClient = McpClient(s), onRetry: (String) -> Unit = {}): Result<Int> {
        if (McpPay.blocked(s.name, s.url)) { conns.remove(s.id)?.client?.close(); client.close(); rebuildNames(); setStatus(s.id, McpStatus.Failed(McpPay.MSG)); return Result.failure(McpException(McpPay.MSG)) }
        setStatus(s.id, McpStatus.Connecting)
        var attempt = 0
        while (true) {
            try {
                val tools = withTimeout(25_000) { client.connect() }
                conns.put(s.id, Conn(s, client, tools))?.client?.close()
                rebuildNames()
                failedAt.remove(s.id)
                setStatus(s.id, McpStatus.Connected(tools.size))
                return Result.success(tools.size)
            } catch (e: Throwable) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                if ((e is McpNetwork || e is TimeoutCancellationException) && attempt < RETRIES) {
                    attempt++
                    onRetry("Slow network: connecting ${s.name} again (${attempt + 1} of ${RETRIES + 1})")
                    client.close()
                    delay(retryDelayMs shl (attempt - 1))
                    continue
                }
                conns.remove(s.id)?.client?.close(); client.close(); rebuildNames()
                val msg = if (e is TimeoutCancellationException) "The server did not answer in time." else e.message ?: "Could not connect."
                failedAt[s.id] = System.currentTimeMillis()
                setStatus(s.id, McpStatus.Failed(msg))
                return Result.failure(McpException(msg))
            }
        }
    }

    fun disconnect(id: String) {
        synchronized(inFlight) { inFlight.remove(id)?.cancel() }
        failedAt.remove(id)
        conns.remove(id)?.client?.close(); rebuildNames(); trusted.remove(id)
        setStatus(id, McpStatus.Off)
    }

    fun forget(id: String) { disconnect(id); _status.value = _status.value - id }

    /**
     * Brings every enabled server up (in parallel); anything switched off is disconnected. Safe to call before every step: it waits
     * at most [waitMs] for the servers, then lets the slow ones finish in the background. A server that failed within the last
     * minute is left alone (the Settings switch still connects it at once).
     */
    suspend fun ensureConnected(waitMs: Long = 10_000, onRetry: (String) -> Unit = {}) {
        val want = servers().filter { it.enabled && !McpPay.blocked(it.name, it.url) }
        conns.keys.filter { id -> want.none { it.id == id } }.forEach { disconnect(it) }
        val now = System.currentTimeMillis()
        val jobs = want.filter { w -> conns[w.id]?.server != w && (failedAt[w.id]?.let { now - it > FAILED_PAUSE_MS } ?: true) }.map { s ->
            synchronized(inFlight) {
                inFlight[s.id]?.takeIf { it.isActive } ?: bg.async(start = CoroutineStart.LAZY) { connect(s, onRetry = onRetry) }.also { d ->
                    inFlight[s.id] = d
                    d.invokeOnCompletion { synchronized(inFlight) { if (inFlight[s.id] === d) inFlight.remove(s.id) } }
                    d.start()
                }
            }
        }
        if (jobs.isNotEmpty()) withTimeoutOrNull(waitMs) { jobs.awaitAll() }
    }

    fun connectedCount() = conns.size
    fun toolNames(id: String): List<String> = conns[id]?.tools?.map { it.name }.orEmpty()
    /** name and description of each tool a connected server offers (what the Tools list on the MCP screen shows) */
    fun toolInfo(id: String): List<Pair<String, String>> = conns[id]?.tools?.map { it.name to it.description }.orEmpty()

    /** Tool definitions for every connected server. */
    fun defs(): List<ToolDef> = defsOf(names)

    private fun defsOf(m: Map<String, Pair<Conn, McpTool>>): List<ToolDef> = m.map { (n, p) ->
        val (c, t) = p
        val schema = if ((t.schema["type"] as? JsonPrimitive)?.contentOrNull == "object") t.schema else buildJsonObject { put("type", "object"); putJsonObject("properties") { } }
        ToolDef(n, "[MCP server ${c.server.name}] ${t.description}".take(1000), schema)
    }

    /**
     * The servers a sandbox task uses itself (Settings > MCP, the ones switched on): their address and headers go with the task, so the
     * sandbox calls them without the phone. The cloud browser stays on the phone: the sandbox has a browser of its own.
     */
    fun forSandbox(): List<McpServer> = extras.mcpServers.value.filter { it.enabled && !McpPay.blocked(it.name, it.url) }

    /** the same servers' tools as this phone knows them: the sandbox gives the phone only those it cannot reach itself */
    fun sandboxDefs(): List<ToolDef> = defsOf(names.filterValues { it.first.server.id != CLOUD_BROWSER })

    /** A tool the sandbox could not reach: run here for that task (the user started it, so it needs no approval of its own). */
    suspend fun runFor(name: String, args: JsonObject): Pair<String, Boolean> {
        if (names[name] == null) ensureConnected()
        val (conn, tool) = names[name] ?: return "ERROR: the MCP tool $name is not connected on the phone either. The user can check it in Settings > MCP." to true
        return try {
            val text = conn.client.call(tool.name, args)
            text to text.startsWith("ERROR:")
        } catch (e: McpException) { "ERROR: ${e.message}" to true }
    }

    fun owns(name: String) = name.startsWith("mcp__")

    suspend fun call(ctx: ToolCtx, name: String, args: JsonObject): String {
        val (conn, tool) = names[name] ?: return "ERROR: the MCP tool $name is not connected any more. Use mcp_list to see what is connected."
        if (ctx.readOnly) return "ERROR: workers are read-only and cannot use MCP tools."
        if (!tool.readOnly && conn.server.id !in trusted) {
            if (!ctx.approve("Use ${conn.server.name} (MCP)", "${tool.name}\n${args.toString().take(500)}")) {
                return "DENIED: the user did not approve using the MCP server ${conn.server.name}. Do not retry; ask what they would like instead."
            }
            trusted += conn.server.id
        }
        ctx.emit("MCP ${conn.server.name}: ${tool.name}\n")
        var attempt = 0
        while (true) {
            try {
                return conn.client.call(tool.name, args)
            } catch (e: McpNetwork) {
                // repeated only when that is safe: the request never left the phone, or the tool only reads
                if (attempt >= RETRIES || (e.sent && !tool.readOnly)) {
                    return "ERROR: ${e.message}" + if (e.sent && !tool.readOnly) " (the network dropped while the tool ran: check whether it took effect before calling it again)" else " (the network looks slow or offline)"
                }
                attempt++
                val line = "Slow network: trying ${conn.server.name} again (${attempt + 1} of ${RETRIES + 1})"
                ctx.onStatus(line); ctx.emit(line + "\n")
                delay(retryDelayMs shl (attempt - 1))
            } catch (e: McpException) { return "ERROR: ${e.message}" }
        }
    }

    fun summary(): String {
        val all = servers()
        if (all.isEmpty()) return "No MCP servers are added yet. Use mcp_search to find one, or ask the user to add it in Settings > MCP."
        return all.joinToString("\n") { s ->
            val st = when (val x = _status.value[s.id]) {
                is McpStatus.Connected -> "connected, tools: " + toolNames(s.id).joinToString(", ").ifBlank { "none" }
                is McpStatus.Failed -> "failed: ${x.reason}"
                McpStatus.Connecting -> "connecting"
                else -> if (s.enabled) "not connected yet" else "disconnected by the user"
            }
            "- ${s.name} (${s.url}): $st"
        }
    }

    /** Adds and connects a server without any secret (used by the agent; secrets are entered only by the user in Settings). */
    suspend fun addAndConnect(name: String, url: String): Result<Int> {
        val s = McpServer(Ids.id(), name.trim().ifBlank { url.substringAfter("://").substringBefore('/') }, url.trim())
        extras.upsertMcp(s)
        val r = connect(s)
        if (r.isFailure) { extras.removeMcp(s.id); forget(s.id) }
        return r
    }
}

object ToolsMcp {
    val NAMES = setOf("mcp_list", "mcp_search", "mcp_connect", "mcp_disconnect")

    private fun prop(type: String, desc: String) = buildJsonObject { put("type", type); put("description", desc) }
    private fun schema(required: List<String>, vararg props: Pair<String, JsonObject>) = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { props.forEach { (k, v) -> put(k, v) } }
        putJsonArray("required") { required.forEach { add(it) } }
    }

    val defs: List<ToolDef> = listOf(
        ToolDef("mcp_list", "Show the MCP servers the user added, whether each is connected, and the tools each one offers (tools appear to you as mcp__server__tool).", schema(emptyList())),
        ToolDef("mcp_search", "Search the public MCP registry for servers you can connect (remote servers only). Shows name, what it does, its address and which secret headers it needs.", schema(listOf("query"), "query" to prop("string", "What you need, for example github, search, docs, database"))),
        ToolDef(
            "mcp_connect", "Connect a remote MCP server that needs NO secret (public address). The user approves first. If the registry says a token or header is required, do not connect: tell the user to add it themselves in Settings > MCP > Browse, and never ask them to paste a key in chat.",
            schema(listOf("url"), "url" to prop("string", "The Streamable HTTP address, https://..."), "name" to prop("string", "A short name")),
        ),
        ToolDef("mcp_disconnect", "Disconnect an MCP server (it stays in the list and the user can reconnect it).", schema(listOf("name"), "name" to prop("string", "The server name from mcp_list"))),
    )

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    suspend fun run(ctx: ToolCtx, name: String, a: JsonObject): String {
        val hub = ctx.app.mcp
        if (ctx.readOnly && name != "mcp_list") return "ERROR: workers are read-only and cannot use $name."
        return when (name) {
            "mcp_list" -> { hub.ensureConnected(); hub.summary() }
            "mcp_search" -> try {
                val hits = McpRegistry.search(a.s("query").orEmpty(), 12)
                if (hits.isEmpty()) "No remote MCP server in the registry matches. Try other words."
                else hits.joinToString("\n\n") { h ->
                    val need = h.headers.filter { it.required }
                    "- ${h.name}: ${h.description.take(160)}\n  address: ${h.url}\n  " + if (need.isEmpty()) "needs no secret: you can connect it with mcp_connect" else "needs: ${need.joinToString { it.name }} (the user must add it in Settings > MCP > Browse)"
                }
            } catch (e: McpException) { "ERROR: ${e.message}" }
            "mcp_connect" -> {
                val url = a.s("url") ?: return "ERROR: url required"
                if (!url.startsWith("https://") && !url.startsWith("http://")) return "ERROR: the address must start with https://"
                if (McpPay.blocked(a.s("name").orEmpty(), url)) return "ERROR: ${McpPay.MSG} Tell the user; do not look for a way around it."
                if (!ctx.approve("Connect MCP server", url)) return "DENIED: the user did not approve connecting $url."
                hub.addAndConnect(a.s("name").orEmpty(), url).fold(
                    { "Connected. It offers $it tools: " + hub.summary() },
                    { "ERROR: ${it.message}" },
                )
            }
            "mcp_disconnect" -> {
                val n = a.s("name") ?: return "ERROR: name required"
                val s = hub.servers().firstOrNull { it.name.equals(n, true) } ?: return "ERROR: no MCP server named $n. Use mcp_list."
                if (s.id == McpHub.CLOUD_BROWSER) ctx.app.extras.setCloudMcpOn(false) else ctx.app.extras.setMcpEnabled(s.id, false)
                hub.disconnect(s.id)
                "Disconnected ${s.name}. The user can connect it again in Settings > MCP."
            }
            else -> "ERROR: unknown tool $name"
        }
    }
}
