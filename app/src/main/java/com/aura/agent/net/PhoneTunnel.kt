package com.aura.agent.net

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.*
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong

/**
 * Carries the sandbox browser's traffic to sites the sandbox cannot reach (sandbox hosts that let only a few sites through).
 * The sandbox's browser goes through a proxy there; a connection it cannot make itself is opened here, on the phone, and the
 * bytes go back and forth through the sandbox's own address ([CloudClient.tunnelPull] and [CloudClient.tunnelPush]).
 * TLS stays end to end between the browser and the site: this phone only passes the bytes on.
 *
 * Only web ports, and only public addresses: a name that points into the phone's own network (the router, other devices,
 * the phone itself) is refused, so the sandbox can never reach anything behind the phone.
 */
class PhoneTunnel(
    private val c: CloudClient,
    /** tests use their own: which ports and addresses may be opened, and how long it keeps asking once nothing is needed */
    private val ports: Set<Int> = PORTS, private val allow: (InetAddress) -> Boolean = { public(it) }, private val idleMs: Long = IDLE_MS,
) {
    private class Conn(val sock: Socket) { val out = Channel<ByteArray>(Channel.UNLIMITED) }

    private val conns = ConcurrentHashMap<String, Conn>()
    private val opened = ConcurrentLinkedQueue<String>()
    private val failed = ConcurrentLinkedQueue<Pair<String, String>>()
    private val data = ConcurrentLinkedQueue<Pair<String, ByteArray>>()
    private val closes = ConcurrentLinkedQueue<String>()
    private val queued = AtomicLong(0)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    /** why the last look at the sandbox failed (it is tried again), for the logs and tests */
    @Volatile var lastError: String? = null
    /** bytes carried so far, both ways */
    val carried = AtomicLong(0)

    companion object {
        val PORTS = setOf(80, 443, 8080, 8443)
        private const val PUSH_MAX = 512 * 1024
        private const val QUEUE_MAX = 8L * 1024 * 1024
        /** how long it keeps asking once the sandbox says the browser needs nothing more */
        private const val IDLE_MS = 30_000L

        /** a public address: never this phone, its own network, link-local, multicast or a carrier's shared range */
        fun public(a: InetAddress): Boolean {
            if (a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return false
            val b = a.address
            if (a is Inet4Address) {
                val x = b[0].toInt() and 0xff; val y = b[1].toInt() and 0xff
                if (x == 0 || x >= 240 || (x == 100 && y in 64..127) || (x == 198 && y in 18..19) || (x == 192 && y == 0 && (b[2].toInt() and 0xff) == 0)) return false
            }
            if (a is Inet6Address && (b[0].toInt() and 0xfe) == 0xfc) return false   // unique local fc00::/7
            return true
        }
    }

    private fun poke() { wake.trySend(Unit) }

    /** runs while the sandbox's browser needs this phone; ends on its own once it does not */
    suspend fun run(): Unit = coroutineScope {
        val pusher = launch(Dispatchers.IO) { for (u in wake) push() }
        var idleSince = System.currentTimeMillis()
        var misses = 0
        try {
            while (isActive) {
                val r = try { c.tunnelPull(20) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    lastError = e.toString().take(300)
                    if (++misses > 8) break
                    delay(1500L * misses); continue
                } ?: break   // an older sandbox that cannot do this
                misses = 0
                for (o in (r["opens"] as? JsonArray).orEmpty()) {
                    val j = o as? JsonObject ?: continue
                    val sid = j.s("sid") ?: continue
                    launch(Dispatchers.IO) { open(this@coroutineScope, sid, j.s("host").orEmpty(), (j["port"] as? JsonPrimitive)?.intOrNull ?: 0) }
                }
                for (x in (r["data"] as? JsonArray).orEmpty()) {
                    val j = x as? JsonObject ?: continue
                    val b = runCatching { Base64.getDecoder().decode(j.s("b").orEmpty()) }.getOrNull() ?: continue
                    carried.addAndGet(b.size.toLong())
                    conns[j.s("sid") ?: continue]?.out?.trySend(b)
                }
                for (x in (r["closes"] as? JsonArray).orEmpty()) conns[(x as? JsonPrimitive)?.contentOrNull ?: continue]?.out?.close()
                val active = (r["active"] as? JsonPrimitive)?.booleanOrNull == true
                val now = System.currentTimeMillis()
                if (active || conns.isNotEmpty()) idleSince = now else if (now - idleSince > idleMs) break
            }
        } finally {
            for (k in conns.values) runCatching { k.sock.close() }
            conns.clear()
            wake.close(); pusher.cancel()
            coroutineContext.cancelChildren()
        }
    }

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    private fun open(scope: CoroutineScope, sid: String, host: String, port: Int) {
        val sock = try {
            if (port !in ports) throw IllegalArgumentException("only web ports are carried")
            val addr = InetAddress.getAllByName(host).firstOrNull(allow) ?: throw IllegalArgumentException("$host is not a public site")
            Socket().apply { connect(InetSocketAddress(addr, port), 10_000); tcpNoDelay = true }
        } catch (e: Exception) {
            failed += sid to (e.message ?: e.javaClass.simpleName).take(200); poke(); return
        }
        val conn = Conn(sock)
        conns[sid] = conn
        opened += sid; poke()
        scope.launch(Dispatchers.IO) {
            try {
                val o = sock.getOutputStream()
                for (b in conn.out) { o.write(b); o.flush() }
                runCatching { sock.shutdownOutput() }
            } catch (_: Exception) { runCatching { sock.close() } }
        }
        scope.launch(Dispatchers.IO) {
            val buf = ByteArray(32 * 1024)
            try {
                val i = sock.getInputStream()
                while (true) {
                    while (queued.get() > QUEUE_MAX) delay(50)   // the sandbox is slower than the site: wait for it
                    val n = i.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    data += sid to buf.copyOf(n); queued.addAndGet(n.toLong()); carried.addAndGet(n.toLong()); poke()
                }
            } catch (_: Exception) {}
            closes += sid; poke()
            conns.remove(sid); conn.out.close(); runCatching { sock.close() }
        }
    }

    /** sends what is waiting, in pieces; a close goes only after all its bytes */
    private suspend fun push() {
        while (true) {
            val body = buildJsonObject {
                val op = generateSequence { opened.poll() }.toList()
                if (op.isNotEmpty()) putJsonArray("opened") { op.forEach { add(it) } }
                val fl = generateSequence { failed.poll() }.toList()
                if (fl.isNotEmpty()) putJsonArray("failed") { fl.forEach { (s, e) -> addJsonObject { put("sid", s); put("error", e) } } }
                var size = 0
                val ds = ArrayList<Pair<String, ByteArray>>()
                while (size < PUSH_MAX) { val d = data.poll() ?: break; ds += d; size += d.second.size }
                queued.addAndGet(-size.toLong())
                if (ds.isNotEmpty()) putJsonArray("data") { ds.forEach { (s, b) -> addJsonObject { put("sid", s); put("b", Base64.getEncoder().encodeToString(b)) } } }
                if (data.isEmpty()) {
                    val cl = generateSequence { closes.poll() }.toList()
                    if (cl.isNotEmpty()) putJsonArray("closes") { cl.forEach { add(it) } }
                }
            }
            if (body.isEmpty()) return
            for (i in 0 until 5) {
                try { c.tunnelPush(body); break }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { if (i == 4) return; delay(1000L * (i + 1)) }
            }
            if (opened.isEmpty() && failed.isEmpty() && data.isEmpty() && closes.isEmpty()) return
        }
    }
}
