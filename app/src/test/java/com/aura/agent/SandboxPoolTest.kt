package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.SandboxPool
import com.aura.agent.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** A pretend sandbox: answers /health with how busy it is, starts a task, and finishes it at the first look. */
class FakeSandbox(val tag: String, @Volatile var busy: Int = 0) {
    /** this many answers come from the tunnel in front of it, because the server behind it is restarting */
    val away = java.util.concurrent.atomic.AtomicInteger()
    val server = MockWebServer()
    val starts = CopyOnWriteArrayList<String>()
    private val version = Regex("VERSION = \"(\\d+)\"").find(File("src/main/assets/cloud/exec_server.py").readText())!!.groupValues[1]
    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val p = r.path.orEmpty()
                return when {
                    p.startsWith("/agent/") && away.getAndUpdate { maxOf(0, it - 1) } > 0 -> MockResponse().setResponseCode(502).setHeader("Content-Type", "text/html").setBody("<!DOCTYPE html>\n<html class=\"h-full\"><head><title>ngrok</title></head>ERR_NGROK_8012</html>")
                    p.startsWith("/health") -> MockResponse().setBody("{\"ok\":true,\"version\":\"$version\",\"busy\":$busy}")
                    p.startsWith("/agent/start") -> { starts += r.body.readUtf8(); MockResponse().setBody("{\"task\":\"t-$tag-${starts.size}\"}") }
                    p.startsWith("/agent/events") -> MockResponse().setBody("{\"events\":[{\"i\":0,\"t\":\"text\",\"d\":\"Done on $tag\"}],\"next\":1,\"done\":true,\"live\":\"\"}")
                    p.startsWith("/agent/") -> MockResponse().setBody("{\"ok\":true}")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }
    val url get() = server.url("/").toString().trimEnd('/')
    fun stop() = server.shutdown()
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SandboxPoolTest {
    private fun opt(id: String, name: String, busy: Int = 0, problem: String? = null, mine: Boolean = false) =
        SandboxPool.Option(SandboxConn(id, name, "https://$id.example.com"), busy, problem, mine)

    @Test fun added_sandboxes_are_tidy() {
        val app = ApplicationProvider.getApplicationContext<App>()
        val x = app.extras
        assertTrue(x.allSandboxes().isEmpty())
        x.setSandboxUrl("https://one.example.com")
        val two = x.saveSandbox(SandboxConn("b", "", "https://two.example.com/", "", "ignored"))
        assertEquals("Sandbox 2", two.name)
        assertEquals("https://two.example.com", two.url)
        assertEquals("a password without a username is not kept", "", two.pass)
        val three = x.saveSandbox(SandboxConn("c", "sandbox 2", "https://three.example.com", "me", "secret1"))
        assertEquals("a name already used becomes another one", "Sandbox 3", three.name)
        assertEquals(listOf("Sandbox 1", "Sandbox 2", "Sandbox 3"), x.allSandboxes().map { it.name })
        // editing without typing the password again keeps it
        x.saveSandbox(three.copy(name = "Build box", pass = ""))
        assertEquals("secret1", x.sandbox("c")!!.pass)
        assertEquals("Build box", x.sandbox("c")!!.name)
        assertEquals("me" to "secret1", x.sandbox("c")!!.auth())
        assertNull("no login by default", x.sandbox("b")!!.auth())
        x.setSandboxName("Home PC")
        assertEquals("Home PC", x.allSandboxes().first().name)
        x.bindSandbox("chat1", "c")
        assertEquals("c", x.sandboxOf("chat1")!!.id)
        x.removeSandbox("c")
        assertNull("a removed sandbox is no chat's sandbox any more", x.sandboxOf("chat1"))
        assertNull(app.sandboxes.of("chat1"))
        assertEquals("a chat that never had one uses the first", Extras.MAIN_SANDBOX, app.sandboxes.of("other")!!.id)
    }

    @Test fun typed_answers_are_understood() {
        val opts = listOf(opt("a", "Sandbox 1", busy = 1), opt("b", "Build box"), opt("c", "Sandbox 10"))
        fun c(t: String) = SandboxPool.choiceFromText(t, opts)
        assertEquals("b", c("use build box"))
        assertEquals("c", c("sandbox 10"))
        assertEquals("a", c("Sandbox 1 please"))
        assertEquals("the name wins over free", "b", c("build box, it is free"))
        assertEquals(SandboxPool.FREE, c("jo khali hai wo use karo"))
        assertEquals(SandboxPool.FREE, c("any free one"))
        assertEquals(SandboxPool.FREE, c("koi bhi"))
        assertEquals(SandboxPool.FREE, c("खाली वाला ले लो"))
        assertEquals("a number is the sandbox called so", "c", c("10"))
        assertEquals("b", c("2"))
        assertNull(c("please write a python script that sorts a list of numbers and prints it"))
        assertNull(c("hello"))
        assertTrue(SandboxPool.summary(opts).startsWith("Sandbox 1 is busy with 1 task, Build box is free"))
    }

    @Test fun one_sandbox_never_asks_and_more_ask_or_take_a_free_one() { runBlocking {
        val app = ApplicationProvider.getApplicationContext<App>()
        val pool = app.sandboxes
        val busy = HashMap<String, Int>()
        val down = HashSet<String>()
        pool.probe = { sb -> (busy[sb.id] ?: 0) to (if (sb.id in down) "no connection" else null) }
        app.extras.setSandboxUrl("https://one.example.com")
        busy[Extras.MAIN_SANDBOX] = 3
        assertEquals("one sandbox: no question even when busy", Extras.MAIN_SANDBOX, pool.forChat("c1")!!.id)
        assertNull(pool.ask.value)
        assertEquals(Extras.MAIN_SANDBOX, app.extras.chatSandbox.value["c1"])

        app.extras.saveSandbox(SandboxConn("b", "Build box", "https://two.example.com"))
        // the chat's own sandbox is busy: the user is asked, with the free one on top
        val job = async(Dispatchers.IO) { pool.forChat("c1") }
        var ask: SandboxPool.Ask? = null
        repeat(750) { if (ask == null) { ask = pool.ask.value; if (ask == null) Thread.sleep(20) } }
        assertNotNull("asked", ask)
        assertEquals(listOf("Build box", "Sandbox 1"), ask!!.options.map { it.sb.name })
        assertEquals(listOf("Free", "Busy with 3 tasks"), ask!!.options.map { it.label() })
        assertTrue(ask!!.options.single { it.sb.name == "Sandbox 1" }.mine)
        assertFalse("another chat's text is not an answer", pool.answerByText("c2", "build box"))
        assertTrue(pool.answerByText("c1", "build box"))
        assertEquals("b", job.await()!!.id)
        assertNull(pool.ask.value)
        assertEquals("the chat now works there", "b", app.extras.chatSandbox.value["c1"])

        // its own sandbox is free: no question
        assertEquals("b", pool.forChat("c1")!!.id)
        assertNull(pool.ask.value)

        // "a free one" with Settings on: no question, the free one (not the one that does not answer)
        busy["b"] = 1; busy[Extras.MAIN_SANDBOX] = 0
        app.extras.setSandboxPick("free")
        down += Extras.MAIN_SANDBOX
        app.extras.saveSandbox(SandboxConn("c", "Spare", "https://three.example.com"))
        assertEquals("c", pool.forChat("c3")!!.id)
        assertNull(pool.ask.value)
        // nothing free at all: the least busy one that answers
        busy["c"] = 2
        assertEquals("b", pool.forChat("c4")!!.id)

        // no answer in time: a free one is used
        app.extras.setSandboxPick("ask")
        down.clear(); busy[Extras.MAIN_SANDBOX] = 0
        pool.askTimeoutMs = 300
        assertEquals(Extras.MAIN_SANDBOX, pool.forChat("c5")!!.id)
        pool.askTimeoutMs = 10 * 60_000L
    } }

    @Test fun this_phone_counts_its_own_runs_as_busy() { runBlocking {
        val app = ApplicationProvider.getApplicationContext<App>()
        val a = FakeSandbox("A"); val b = FakeSandbox("B")
        try {
            app.extras.setSandboxUrl(a.url)
            app.extras.saveSandbox(SandboxConn("b", "Build box", b.url))
            app.extras.setSandboxPick("free")
            // a phone run (cloud_* tools) in chat 1 holds the first sandbox while it runs
            val cloud = app.newCloudSession("chat1")
            app.extras.bindSandbox("chat1", Extras.MAIN_SANDBOX)
            val c = cloud.client()
            assertTrue(c.health())
            val opts = app.sandboxes.options("chat2")
            assertEquals(1, opts.single { it.sb.id == Extras.MAIN_SANDBOX }.busy)
            assertEquals("chat 2 gets the other one", "b", app.sandboxes.forChat("chat2")!!.id)
            cloud.stop()
            assertEquals(0, app.sandboxes.options("chat2").single { it.sb.id == Extras.MAIN_SANDBOX }.busy)
        } finally { a.stop(); b.stop() }
    } }
}
