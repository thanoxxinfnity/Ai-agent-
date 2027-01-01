package com.aura.agent.net

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import okio.BufferedSource
import okio.ByteString
import okio.ByteString.Companion.toByteString
import okio.buffer
import java.io.IOException
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** What a sandbox request was sent to: the address the user gave, the path on it, and a token that came in the address (put on each request by [CloudClient]). */
class SandboxBase(val base: String, val path: String, val token: String? = null)

/**
 * A sandbox address in whatever form the user typed or copied it: "host", "host:8080", "https://user:pass@host/x", a link copied from
 * a browser tab ("/lab?token=...", ".../index.html", ".../ws"), or a wss:// link. [base] is where the sandbox answers, [basic] a login
 * written into the address, [token] a token written into it.
 */
class SandboxAddress(val base: String, val basic: Pair<String, String>?, val token: String?) {
    companion object {
        fun parse(raw: String): SandboxAddress {
            var t = raw.trim()
            if (t.isEmpty()) return SandboxAddress("", null, null)
            t = t.replaceFirst(Regex("^wss://", RegexOption.IGNORE_CASE), "https://").replaceFirst(Regex("^ws://", RegexOption.IGNORE_CASE), "http://")
            if (!Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(t)) t = "https://$t"
            val u = t.toHttpUrlOrNull() ?: return SandboxAddress(raw.trim().trimEnd('/'), null, null)
            val basic = if (u.username.isNotEmpty()) u.username to u.password else null
            val token = u.queryParameter("token")?.takeIf { it.isNotBlank() }
            var path = u.encodedPath.trimEnd('/')
            // a link copied from a browser tab: the page part is not where the sandbox answers
            if (token != null) path = path.replace(Regex("/(lab|tree|notebooks|terminals|edit|view|doc|consoles|retro)(/.*)?$"), "")
            path = path.replace(Regex("/(index\\.html?|ws)$"), "")
            val b = u.newBuilder().username("").password("").query(null).fragment(null).encodedPath(if (path.isEmpty()) "/" else "$path/").build().toString().trimEnd('/')
            return SandboxAddress(b, basic, token)
        }

        /** null when [raw] can be used as a sandbox address, else why not */
        fun problem(raw: String): String? = when {
            raw.isBlank() -> null
            parse(raw).base.toHttpUrlOrNull() == null -> "That does not look like an address. Paste the link of your sandbox or tunnel (for example https://abc.ngrok-free.app)."
            else -> null
        }

        /** the address saved for the user: as typed, with https:// added when it had no scheme */
        fun tidy(raw: String): String {
            val t = raw.trim().trimEnd('/')
            if (t.isEmpty()) return t
            return if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(t)) t.replaceFirst(Regex("^wss://", RegexOption.IGNORE_CASE), "https://").replaceFirst(Regex("^ws://", RegexOption.IGNORE_CASE), "http://") else "https://$t"
        }
    }
}

/** A web terminal that cannot be used as a sandbox, with a plain reason for the user. */
class TermBridgeError(msg: String) : IOException(msg)

/** The kinds of web terminal Zauric can work through. */
enum class TermKind(val label: String, val writable: String) {
    TTYD("ttyd", "ttyd -W ..."),
    GOTTY("GoTTY", "gotty -w ..."),
    JUPYTER("Jupyter", "a Jupyter server with terminals on"),
}

/**
 * Sandboxes that are web terminals. Many hosts give a sandbox as a terminal in the browser (ttyd, for example on Daytona; GoTTY;
 * a Jupyter server's terminal) instead of a program that answers Zauric. When the address answers as such a terminal, Zauric opens it
 * the way the browser does (its WebSocket), types in a small relay (assets/cloud/aura_relay.py), starts its own exec server on that
 * machine (listening on 127.0.0.1 only) and from then on sends every sandbox request through the terminal. Nothing else changes:
 * window mode, cloud tools, files and updates work the same. The user only gives the address (any form) and, if it has one, a login.
 */
object TermBridges {
    /** the relay inside this app (set by App) */
    @Volatile var relayScript: (() -> String?)? = null

    private val bridges = ConcurrentHashMap<String, TermBridge>()
    /** addresses known to be web terminals, and of which kind */
    private val kinds = ConcurrentHashMap<String, TermKind>()
    /** addresses found not to be terminals a moment ago (so an unknown 404 is not looked into again on every request) */
    private val plain = ConcurrentHashMap<String, Long>()

    /** tests: forget every bridge (closing them) */
    fun reset() { bridges.values.forEach { it.close() }; bridges.clear(); kinds.clear(); plain.clear() }

    /** the kind of web terminal [base] was found to be, or null */
    fun kindOf(base: String): TermKind? = kinds[base.trimEnd('/')]
    fun isTerminal(base: String) = kindOf(base) != null

    val interceptor = Interceptor { chain ->
        val req = chain.request()
        val tag = req.tag(SandboxBase::class.java) ?: return@Interceptor chain.proceed(req)
        val base = tag.base.trimEnd('/')
        val auth = req.header("Authorization")
        val key = base + "|" + (auth ?: "") + "|" + (tag.token ?: "")
        val timeout = chain.readTimeoutMillis().toLong().takeIf { it > 0 } ?: (30 * 60_000L)
        bridges[key]?.let { return@Interceptor it.call(req, tag.path, timeout) }
        kinds[base]?.let { return@Interceptor bridgeFor(key, base, auth, tag.token, it).call(req, tag.path, timeout) }
        val resp = chain.proceed(req)
        val kind = detect(resp, base, auth, tag.token, chain) ?: return@Interceptor resp
        resp.close()
        kinds[base] = kind
        bridgeFor(key, base, auth, tag.token, kind).call(req, tag.path, timeout)
    }

    private fun bridgeFor(key: String, base: String, auth: String?, token: String?, kind: TermKind): TermBridge =
        bridges.getOrPut(key) { TermBridge(base, auth, token, kind) }

    /** what the answer says the address is: a Zauric server answers its own paths, so only an answer that is not Zauric's is looked into */
    private fun detect(r: Response, base: String, auth: String?, token: String?, chain: Interceptor.Chain): TermKind? {
        val server = r.header("Server").orEmpty()
        if (server.startsWith("ttyd", true)) return TermKind.TTYD
        if (server.contains("Tornado", true)) return TermKind.JUPYTER
        // Zauric's server (old or new) answers in JSON, also for a path it does not have
        if (r.header("Content-Type").orEmpty().contains("json")) return null
        if (r.code != 404 && r.code != 405 && r.code != 403 && r.code != 401) return null
        val peek = runCatching { r.peekBody(8192).string() }.getOrDefault("")
        if (peek.contains("jupyter", true)) return TermKind.JUPYTER
        if (peek.contains("gotty", true)) return TermKind.GOTTY
        if (peek.contains("ttyd", true)) return TermKind.TTYD
        // an empty answer comes from an API, never from a terminal's page
        if (peek.isBlank()) return null
        // a terminal answers its own page at the root: one look there, remembered for a minute
        val seen = plain[base]
        if (seen != null && System.currentTimeMillis() - seen < 60_000) return null
        plain[base] = System.currentTimeMillis()
        val b = Request.Builder().url("$base/").get()
        auth?.let { b.header("Authorization", it) }
        token?.let { b.header("Authorization", "token $it") }
        for ((k, v) in TUNNEL_HEADERS) b.header(k, v)
        return runCatching {
            Http.client.newBuilder().readTimeout(15, TimeUnit.SECONDS).build().newCall(b.build()).execute().use { root ->
                val s = root.header("Server").orEmpty()
                val page = root.peekBody(16384).string()
                when {
                    s.startsWith("ttyd", true) || page.contains("<title>ttyd", true) -> TermKind.TTYD
                    page.contains("gotty", true) -> TermKind.GOTTY
                    s.contains("Tornado", true) || page.contains("jupyter", true) -> TermKind.JUPYTER
                    else -> null
                }
            }
        }.getOrNull()
    }

    /** sent with every sandbox request: the free plans of common tunnels show a warning page to browsers unless told not to */
    val TUNNEL_HEADERS = listOf(
        "ngrok-skip-browser-warning" to "true",   // ngrok
        "bypass-tunnel-reminder" to "1",          // localtunnel (loca.lt)
        "X-Pinggy-No-Screen" to "1",              // pinggy
        "X-Daytona-Skip-Preview-Warning" to "true", // Daytona previews
    )
}

/** One open web terminal with the relay running in it. Requests go in as lines and come back as framed lines; many at once. */
class TermBridge(private val base: String, private val auth: String?, private val token: String?, private val kind: TermKind) {
    private class Frame(val kind: Char, val a: String, val b: String)
    private class Pending { val frames = LinkedBlockingQueue<Frame>() }

    private val ws0: OkHttpClient = Http.client.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(20, TimeUnit.SECONDS).build()
    private val pending = ConcurrentHashMap<String, Pending>()
    private val ids = AtomicLong()
    private val sendLock = Any()
    private val openLock = Any()
    @Volatile private var ws: WebSocket? = null
    @Volatile private var ready = false
    @Volatile private var closedWhy: String? = null
    /** what the terminal printed that was not an answer (the shell, errors): the end of it explains a failed start */
    private val noise = StringBuilder()
    private val acc = StringBuilder()
    @Volatile private var outputs = 0L
    private val readyLatch = java.util.concurrent.atomic.AtomicReference(java.util.concurrent.CountDownLatch(1))
    /** the Jupyter terminal this bridge made */
    private var jupyterName: String? = null

    fun close() { runCatching { ws?.close(1000, null) }; ws = null; ready = false }

    // ------------------------------------------------------------ the terminal

    private fun http(path: String): Request.Builder {
        val b = Request.Builder().url(base + path)
        for ((k, v) in TermBridges.TUNNEL_HEADERS) b.header(k, v)
        if (token != null) b.header("Authorization", "token $token") else auth?.let { b.header("Authorization", it) }
        return b
    }

    private fun refused(code: Int): Nothing = throw TermBridgeError("this address is a web terminal (${kind.label}) and it refused the login (HTTP $code): enter its username and password (or the link with its token) for this sandbox in Settings")

    /** what the terminal wants before it opens: ttyd and GoTTY a token, Jupyter a terminal made for Zauric */
    private fun prepare(): String = when (kind) {
        TermKind.TTYD -> Http.client.newCall(http("/token").build()).execute().use { r ->
            if (r.code == 401 || r.code == 403) refused(r.code)
            if (!r.isSuccessful) return@use ""
            Regex("\"token\"\\s*:\\s*\"([^\"]*)\"").find(r.body?.string().orEmpty())?.groupValues?.get(1).orEmpty()
        }
        TermKind.GOTTY -> Http.client.newCall(http("/auth_token.js").build()).execute().use { r ->
            if (r.code == 401 || r.code == 403) refused(r.code)
            Regex("auth_token\\s*=\\s*['\"]([^'\"]*)['\"]").find(r.body?.string().orEmpty())?.groupValues?.get(1).orEmpty()
        }
        TermKind.JUPYTER -> {
            // a terminal of Zauric's own (an old one is closed first, so a relay left in it does not get in the way)
            runCatching { Http.client.newCall(http("/api/terminals/aura-relay").delete().build()).execute().close() }
            Http.client.newCall(http("/api/terminals").post("{\"name\":\"aura-relay\"}".toRequestBody(Http.JSON)).build()).execute().use { r ->
                if (r.code == 401 || r.code == 403) refused(r.code)
                if (r.code == 404) throw TermBridgeError("this Jupyter server has no terminals (they are switched off there), so Zauric cannot use it")
                if (!r.isSuccessful) throw TermBridgeError("the Jupyter server did not open a terminal (HTTP ${r.code})")
                Regex("\"name\"\\s*:\\s*\"([^\"]+)\"").find(r.body?.string().orEmpty())?.groupValues?.get(1) ?: throw TermBridgeError("the Jupyter server did not name its terminal")
            }.also { jupyterName = it }
        }
    }

    private fun onOutput(text: String) {
        outputs++
        val lines = ArrayList<String>()
        synchronized(acc) {
            acc.append(text)
            while (true) {
                val nl = acc.indexOf("\n")
                if (nl < 0) break
                lines += acc.substring(0, nl).replace("\r", "")
                acc.delete(0, nl + 1)
            }
            // a prompt has no newline: it stays in acc and is looked at by [tail]
        }
        for (line in lines) {
            val at = line.indexOf('\u001e')
            if (at < 0) { synchronized(noise) { noise.append(line).append('\n'); if (noise.length > 4000) noise.delete(0, noise.length - 4000) }; continue }
            val parts = line.substring(at + 1).trim().split(' ')
            when (parts[0]) {
                "READY" -> { ready = true; readyLatch.get().countDown() }
                "H" -> if (parts.size >= 4) pending[parts[1]]?.frames?.add(Frame('H', parts[2], parts[3]))
                "D" -> if (parts.size >= 3) pending[parts[1]]?.frames?.add(Frame('D', parts[2], ""))
                "E" -> if (parts.size >= 2) pending[parts[1]]?.frames?.add(Frame('E', "", ""))
                "X" -> if (parts.size >= 3) pending[parts[1]]?.frames?.add(Frame('X', parts[2], ""))
            }
        }
    }

    /** the end of what the terminal shows now, without colours and control codes */
    private fun tail(): String {
        val t = synchronized(noise) { noise.toString() } + synchronized(acc) { acc.toString() }
        return t.replace(Regex("\u001b\\[[0-9;?]*[ -/]*[@-~]"), "").replace(Regex("\u001b\\][^\u0007]*\u0007"), "").replace(Regex("[\u0000-\u0008\u000b-\u001f]"), "").takeLast(600)
    }

    /** one piece of typing, framed the way this kind of terminal takes it */
    private fun frame(w: WebSocket, piece: String): Boolean = when (kind) {
        TermKind.TTYD -> w.send(("0" + piece).toByteArray().toByteString())
        TermKind.GOTTY -> w.send("1$piece")
        TermKind.JUPYTER -> w.send(kotlinx.serialization.json.buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("stdin")); add(kotlinx.serialization.json.JsonPrimitive(piece)) }.toString())
    }

    private fun type(text: String) {
        val w = ws ?: throw IOException(closedWhy ?: "the web terminal is closed")
        synchronized(sendLock) {
            for (piece in text.chunked(CHUNK)) if (!frame(w, piece)) throw IOException("the web terminal closed while Zauric was typing")
        }
    }

    /** waits until [cond] is true or [ms] pass; true when it became true */
    private fun waitFor(ms: Long, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            if (cond()) return true
            closedWhy?.let { throw TermBridgeError(it) }
            Thread.sleep(50)
        }
        return cond()
    }

    private fun wsRequest(prep: String): Request {
        val b = when (kind) {
            TermKind.TTYD -> http("/ws").header("Sec-WebSocket-Protocol", "tty")
            TermKind.GOTTY -> http("/ws").header("Sec-WebSocket-Protocol", "webtty")
            TermKind.JUPYTER -> http("/terminals/websocket/$prep" + (token?.let { "?token=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""))
        }
        return b.build()
    }

    private fun open() {
        close()
        ready = false; closedWhy = null; outputs = 0
        synchronized(acc) { acc.clear() }; synchronized(noise) { noise.clear() }
        readyLatch.set(java.util.concurrent.CountDownLatch(1))
        val prep = prepare()
        val opened = java.util.concurrent.CountDownLatch(1)
        ws = ws0.newWebSocket(wsRequest(prep), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                when (kind) {
                    TermKind.TTYD -> webSocket.send("{\"AuthToken\":${kotlinx.serialization.json.JsonPrimitive(prep)},\"columns\":200,\"rows\":50}".toByteArray().toByteString())
                    TermKind.GOTTY -> { webSocket.send("{\"Arguments\":\"\",\"AuthToken\":${kotlinx.serialization.json.JsonPrimitive(prep)}}"); webSocket.send("3{\"columns\":200,\"rows\":50}") }
                    TermKind.JUPYTER -> webSocket.send("[\"set_size\",50,200,600,1600]")
                }
                opened.countDown()
            }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (kind == TermKind.TTYD && bytes.size > 0 && bytes[0] == '0'.code.toByte()) onOutput(bytes.substring(1).string(Charsets.ISO_8859_1))
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                when (kind) {
                    TermKind.TTYD -> if (text.startsWith("0")) onOutput(text.substring(1))
                    TermKind.GOTTY -> if (text.startsWith("1")) runCatching { onOutput(String(Base64.getDecoder().decode(text.substring(1)), Charsets.ISO_8859_1)) }
                    TermKind.JUPYTER -> runCatching {
                        val a = AppJsonLenient.parseToJsonElement(text) as kotlinx.serialization.json.JsonArray
                        val k = (a[0] as kotlinx.serialization.json.JsonPrimitive).content
                        if (k == "stdout") onOutput((a[1] as kotlinx.serialization.json.JsonPrimitive).content)
                        else if (k == "disconnect") gone("the Jupyter terminal ended")
                    }
                }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { gone("the web terminal closed ($code${if (reason.isNotBlank()) ": $reason" else ""})") }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val why = when (response?.code) {
                    401, 403 -> "the web terminal refused the login (HTTP ${response.code}): enter its username and password for this sandbox in Settings"
                    null -> "the web terminal could not be reached (${t.javaClass.simpleName}: ${t.message?.take(120)})"
                    else -> "the web terminal did not open (HTTP ${response.code})"
                }
                gone(why); opened.countDown()
            }
        })
        if (!opened.await(30, TimeUnit.SECONDS)) throw TermBridgeError("the web terminal did not open within 30 seconds")
        closedWhy?.let { throw TermBridgeError(it) }
        // the shell starts and shows its prompt (or a login)
        waitFor(8000) { outputs > 0 }
        Thread.sleep(600)
        login()
        // a terminal that ignores typing is read-only (ttyd and GoTTY start that way unless told otherwise)
        val before = outputs
        type(" stty -echo 2>/dev/null; mkdir -p ~/.aura && rm -f ~/.aura/relay.b64\r")
        if (!waitFor(6000) { outputs > before }) throw TermBridgeError("this web terminal is read-only: it does not take typing. Start it so it can be typed into (${kind.writable}), then try again")
        val relay = TermBridges.relayScript?.invoke() ?: throw TermBridgeError("the relay is missing from the app")
        val b64 = Base64.getEncoder().encodeToString(relay.toByteArray())
        for (part in b64.chunked(800)) type("printf %s '$part' >> ~/.aura/relay.b64\r")
        type("(base64 -d ~/.aura/relay.b64 2>/dev/null || python3 -m base64 -d ~/.aura/relay.b64) > ~/.aura/relay.py && exec python3 ~/.aura/relay.py || echo AURA_RELAY_\"\"FAILED\r")
        if (!readyLatch.get().await(40, TimeUnit.SECONDS)) {
            closedWhy?.let { throw TermBridgeError(it) }
            val t = tail()
            throw TermBridgeError(when {
                "python3" in t && ("not found" in t || "No such file" in t) -> "this web terminal has no python3, which Zauric needs there. Install it (for example: apt-get install -y python3) and try again"
                "AURA_RELAY_FAILED" in t -> "Zauric could not start its relay in the web terminal: ${t.takeLast(200).trim()}"
                else -> "Zauric could not start its relay in the web terminal (it shows: ${t.takeLast(200).trim().ifBlank { "nothing" }})"
            })
        }
        ensureServer()
    }

    /** a terminal that asks for a system login gets the username and password the user gave for this sandbox */
    private fun login() {
        val (user, pass) = basicPair() ?: return
        repeat(3) {
            val t = tail().trimEnd()
            val before = outputs
            when {
                Regex("(?i)login:$").containsMatchIn(t) -> type("$user\r")
                Regex("(?i)password:$").containsMatchIn(t) -> type("$pass\r")
                else -> return
            }
            waitFor(4000) { outputs > before }
            Thread.sleep(800)
        }
    }

    private fun basicPair(): Pair<String, String>? {
        val a = auth ?: return null
        if (!a.startsWith("Basic ", true)) return null
        val dec = runCatching { String(Base64.getDecoder().decode(a.substring(6).trim())) }.getOrNull() ?: return null
        return dec.substringBefore(':') to dec.substringAfter(':', "")
    }

    /** the Zauric server on that machine: the running one, else the app's own started now (on 127.0.0.1) */
    private fun ensureServer() {
        for (port in listOf(8787, 8797, 8807)) {
            val h = op("""{"op":"health","port":$port}""")
            if (h.contains("\"ok\": true") || h.contains("\"ok\":true")) return
            // something else answers on that port: the next one
            if (!h.contains("refused", true) && !h.contains("Errno 111") && !h.contains("Connection reset", true)) continue
            val script = CloudClient.bundledScript?.invoke() ?: throw TermBridgeError("the server is missing from the app")
            val s = Base64.getEncoder().encodeToString(script.toByteArray())
            val started = op("""{"op":"start","port":$port,"s":"$s"}""", 60_000)
            if (started.contains("\"ok\": true") || started.contains("\"ok\":true")) return
            throw TermBridgeError("Zauric could not start its server in the web terminal: ${started.take(200)}")
        }
        throw TermBridgeError("the ports Zauric uses on that machine (8787, 8797, 8807) are all taken by other programs")
    }

    private fun op(json: String, timeoutMs: Long = 20_000): String {
        val id = "o" + ids.incrementAndGet()
        val p = Pending(); pending[id] = p
        try {
            type(id + " " + Base64.getEncoder().encodeToString(json.toByteArray()) + "\n")
            val out = StringBuilder()
            val end = System.currentTimeMillis() + timeoutMs
            while (true) {
                val left = end - System.currentTimeMillis()
                if (left <= 0) throw TermBridgeError("the web terminal did not answer in time")
                val f = p.frames.poll(minOf(left, 500), TimeUnit.MILLISECONDS)
                if (f == null) { closedWhy?.let { throw TermBridgeError(it) }; continue }
                when (f.kind) {
                    'D' -> out.append(String(Base64.getDecoder().decode(f.a)))
                    'E' -> return out.toString()
                    'X' -> throw TermBridgeError(String(Base64.getDecoder().decode(f.a)))
                }
            }
        } finally { pending.remove(id) }
    }

    private fun gone(why: String) {
        if (closedWhy == null) closedWhy = why
        ready = false; ws = null
        readyLatch.get().countDown()
        // every request still waiting learns at once
        for (p in pending.values) p.frames.add(Frame('X', Base64.getEncoder().encodeToString(why.toByteArray()), ""))
    }

    private fun ensureOpen() {
        if (ready && ws != null) return
        synchronized(openLock) {
            if (ready && ws != null) return
            try { open() } catch (e: Exception) { close(); throw if (e is IOException) e else TermBridgeError(e.message ?: e.javaClass.simpleName) }
        }
    }

    // ------------------------------------------------------------ requests

    /** [req] as Zauric built it for [path] on the sandbox, answered by the server on the terminal's machine */
    fun call(req: Request, path: String, timeoutMs: Long): Response {
        ensureOpen()
        val id = "r" + ids.incrementAndGet()
        val p = Pending(); pending[id] = p
        try {
            val body = req.body?.let { rb -> Buffer().also { rb.writeTo(it) }.readByteArray() }
            val head = kotlinx.serialization.json.buildJsonObject {
                put("m", kotlinx.serialization.json.JsonPrimitive(req.method))
                put("p", kotlinx.serialization.json.JsonPrimitive(path))
                put("t", kotlinx.serialization.json.JsonPrimitive((timeoutMs / 1000).coerceIn(30, 3600)))
                put("h", kotlinx.serialization.json.buildJsonObject {
                    for ((k, v) in req.headers) if (!k.equals("Authorization", true) && !k.equals("Host", true) && !k.equals("Content-Length", true)) put(k, kotlinx.serialization.json.JsonPrimitive(v))
                    req.body?.contentType()?.let { put("Content-Type", kotlinx.serialization.json.JsonPrimitive(it.toString())) }
                })
                if (body != null) put("b", kotlinx.serialization.json.JsonPrimitive(Base64.getEncoder().encodeToString(body)))
            }.toString()
            type(id + " " + Base64.getEncoder().encodeToString(head.toByteArray()) + "\n")
            val first = p.frames.poll(timeoutMs, TimeUnit.MILLISECONDS) ?: throw java.net.SocketTimeoutException("the sandbox did not answer through the web terminal in time")
            if (first.kind == 'X') throw IOException(String(Base64.getDecoder().decode(first.a)))
            if (first.kind != 'H') throw IOException("the web terminal answered out of order")
            val code = first.a.toIntOrNull() ?: 502
            val headers = runCatching {
                (AppJsonLenient.parseToJsonElement(String(Base64.getDecoder().decode(first.b))) as kotlinx.serialization.json.JsonObject)
                    .mapValues { (it.value as kotlinx.serialization.json.JsonPrimitive).content }
            }.getOrDefault(emptyMap())
            val type = headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value?.toMediaTypeOrNull()
            val source = FrameSource(p, timeoutMs) { pending.remove(id) }.buffer()
            val rb = object : ResponseBody() {
                override fun contentType() = type
                override fun contentLength() = -1L
                override fun source(): BufferedSource = source
            }
            val hb = okhttp3.Headers.Builder()
            for ((k, v) in headers) if (!k.equals("Content-Length", true) && !k.equals("Transfer-Encoding", true)) runCatching { hb.add(k, v) }
            return Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message(if (code in 200..299) "OK" else "Error")
                .headers(hb.build()).body(rb).build()
        } catch (e: Exception) {
            pending.remove(id); throw e
        }
    }

    /** the answer's body, read from its data lines as they come (a long command's output streams the same way) */
    private class FrameSource(private val p: Pending, private val timeoutMs: Long, private val done: () -> Unit) : okio.Source {
        private var ended = false
        private val buf = Buffer()
        override fun read(sink: Buffer, byteCount: Long): Long {
            while (buf.size == 0L) {
                if (ended) return -1
                val f = p.frames.poll(timeoutMs, TimeUnit.MILLISECONDS) ?: throw java.net.SocketTimeoutException("the sandbox stopped answering through the web terminal")
                when (f.kind) {
                    'D' -> buf.write(Base64.getDecoder().decode(f.a))
                    'E' -> { ended = true; done() }
                    'X' -> { ended = true; done(); throw IOException(String(Base64.getDecoder().decode(f.a))) }
                }
            }
            return buf.read(sink, minOf(byteCount, buf.size))
        }
        override fun timeout() = okio.Timeout.NONE
        override fun close() { if (!ended) { ended = true; done() } }
    }

    companion object { private const val CHUNK = 16 * 1024 }
}
