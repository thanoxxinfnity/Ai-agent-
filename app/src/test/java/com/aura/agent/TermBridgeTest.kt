package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.*
import com.aura.agent.net.CloudClient
import com.aura.agent.net.SandboxAddress
import com.aura.agent.net.TermBridges
import com.aura.agent.net.TermKind
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** Sandbox addresses in every form people paste them. */
class SandboxAddressTest {
    @Test fun every_form_is_understood() {
        fun p(s: String) = SandboxAddress.parse(s)
        assertEquals("https://abc.ngrok-free.app", p("abc.ngrok-free.app").base)
        assertEquals("https://abc.ngrok-free.app", p("  https://abc.ngrok-free.app/ ").base)
        assertEquals("https://box.example.com:8080", p("box.example.com:8080/").base)
        assertEquals("http://10.0.0.5:8787", p("http://10.0.0.5:8787").base)
        val login = p("https://demo:secret@8080-abc.daytonaproxy01.net/")
        assertEquals("https://8080-abc.daytonaproxy01.net", login.base); assertEquals("demo" to "secret", login.basic)
        val jup = p("https://nb.example.com/user/me/lab/tree/work?token=abc123")
        assertEquals("https://nb.example.com/user/me", jup.base); assertEquals("abc123", jup.token)
        assertEquals("https://term.example.com", p("wss://term.example.com/ws").base)
        assertEquals("https://term.example.com/shell", p("https://term.example.com/shell/index.html").base)
        assertNull(SandboxAddress.problem("my-box.trycloudflare.com"))
        assertNotNull(SandboxAddress.problem("not an address at all"))
        assertEquals("https://my-box.trycloudflare.com", SandboxAddress.tidy("my-box.trycloudflare.com/"))
    }
}

/**
 * A real ttyd web terminal as the sandbox (the kind Daytona and others give): Zauric types its relay in, starts its own server there
 * and everything works through the terminal. Needs a ttyd binary (TTYD_BIN or ttyd on the PATH); skipped without one.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TermBridgeTest {
    private fun ttyd(): String? = System.getenv("TTYD_BIN")?.takeIf { File(it).canExecute() }
        ?: runCatching { ProcessBuilder("sh", "-c", "command -v ttyd").start().inputStream.bufferedReader().readText().trim() }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun startTtyd(bin: String, home: File, port: Int, writable: Boolean): Process {
        val args = mutableListOf(bin, "-p", port.toString(), "-c", "tuser:tpass")
        if (writable) args += "-W"
        args += listOf("bash")   // ttyd reads options after the command too, so the shell gets none
        val pb = ProcessBuilder(args).redirectErrorStream(true).redirectOutput(File(home, "ttyd.log"))
        pb.environment()["HOME"] = home.absolutePath
        pb.environment()["PS1"] = "$ "
        val proc = pb.start()
        repeat(50) { if (runCatching { java.net.Socket("127.0.0.1", port).close() }.isSuccess) return proc else Thread.sleep(100) }
        return proc
    }

    private fun killServers(home: File) { Runtime.getRuntime().exec(arrayOf("sh", "-c", "pkill -f '${home.absolutePath}/.aura/' ; true")).waitFor() }

    @Test fun a_web_terminal_works_as_a_sandbox() { runBlocking {
        val bin = ttyd(); assumeTrue("no ttyd here", bin != null)
        val app = ApplicationProvider.getApplicationContext<App>()
        TermBridges.reset()
        val home = java.nio.file.Files.createTempDirectory("aura-ttyd").toFile()
        val port = java.net.ServerSocket(0).use { it.localPort }
        Runtime.getRuntime().exec(arrayOf("sh", "-c", "pkill -f '/.aura/exec_server.py' ; true")).waitFor()
        val proc = startTtyd(bin!!, home, port, writable = true)
        val llm = MockWebServer()
        var n = 0
        llm.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val body = r.body.readUtf8()
                if (!body.contains("\"tools\"")) return MockResponse().setBody("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Terminal test\"}}]}")
                return if (++n == 1) MockResponse().setBody("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"\",\"tool_calls\":[{\"id\":\"c1\",\"type\":\"function\",\"function\":{\"name\":\"bash\",\"arguments\":\"{\\\"command\\\":\\\"echo via-terminal-$((6*7))\\\"}\"}}]}}]}")
                else MockResponse().setBody("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Done through ttyd\"}}]}")
            }
        }
        llm.start()
        try {
            val base = "http://127.0.0.1:$port"
            // the wrong login is refused with a plain reason
            CloudClient(base, "", "tuser" to "nope").healthProblem().let { assertTrue("wrong login: $it / " + File(home, "ttyd.log").readText().takeLast(1500), it!!.contains("login", true)) }
            TermBridges.reset()
            val c = CloudClient(base, "", "tuser" to "tpass")
            assertNull("health through the terminal: " + c.healthProblem(), c.healthProblem())
            assertEquals(TermKind.TTYD, TermBridges.kindOf(base))
            val want = Regex("VERSION = \"(\\d+)\"").find(File("src/main/assets/cloud/exec_server.py").readText())!!.groupValues[1].toInt()
            assertEquals(want, c.serverVersion())
            assertTrue("the server Zauric started is in its folder", File(home, ".aura/exec_server.py").isFile)
            val r = c.exec("echo hello-from-ttyd && echo \$HOME", 30)
            assertEquals(0, r.exit); assertTrue(r.stdout.contains("hello-from-ttyd")); assertTrue(r.stdout.contains(home.absolutePath))
            // a file both ways, bigger than one piece
            val bytes = ByteArray(300_000) { (it * 31 % 251).toByte() }
            c.upload(home.absolutePath + "/blob.bin", bytes)
            assertArrayEquals(bytes, c.download(home.absolutePath + "/blob.bin"))
            // a command whose output arrives bit by bit
            val chunks = ArrayList<String>()
            val s = c.execStream("for i in 1 2 3; do echo line-\$i; sleep 0.3; done", 30) { chunks += it }
            assertEquals(0, s.exit); assertTrue(s.stdout.contains("line-3"))
            // several at once
            val many = kotlinx.coroutines.coroutineScope { (1..5).map { i -> async(kotlinx.coroutines.Dispatchers.IO) { c.exec("echo n$i", 30).stdout.trim() } }.map { it.await() } }
            assertEquals((1..5).map { "n$it" }, many)

            // window mode: the whole task runs on the machine behind the terminal
            app.store.setSupabase("", "", false)
            app.store.upsertProvider(Provider("p", "T", llm.url("/v1").toString().trimEnd('/'), "k", models = listOf("m"), defaultModel = "m"))
            app.store.select("p", "m")
            app.extras.setSandboxUrl(base)
            app.extras.setSandboxAuth("tuser", "tpass")
            app.extras.setWindowMode(true)
            app.window.online = { true }
            app.window.schedule = {}
            val dao = app.db.dao()
            val id = Ids.id()
            dao.upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now()))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "run it", Ids.now()))
            app.window.submit(id)
            var done = false
            repeat(200) { if (!done) { done = app.window.poll(id); if (!done) Thread.sleep(100) } }
            assertTrue("window task finished", done)
            val msgs = dao.messagesOnce(id)
            assertTrue(msgs.any { it.role == "tool" && it.content.contains("via-terminal-42") })
            assertTrue(msgs.any { it.role == "assistant" && it.content == "Done through ttyd" })
        } finally {
            TermBridges.reset(); proc.destroy(); llm.shutdown(); killServers(home); home.deleteRecursively()
        }
    } }

    @Test fun a_read_only_terminal_is_explained() { runBlocking {
        val bin = ttyd(); assumeTrue("no ttyd here", bin != null)
        ApplicationProvider.getApplicationContext<App>()
        TermBridges.reset()
        val home = java.nio.file.Files.createTempDirectory("aura-ttyd-ro").toFile()
        val port = java.net.ServerSocket(0).use { it.localPort }
        val proc = startTtyd(bin!!, home, port, writable = false)
        try {
            val why = CloudClient("127.0.0.1:$port".let { "http://$it" }, "", "tuser" to "tpass").healthProblem()
            assertNotNull(why); assertTrue(why, why!!.contains("read-only"))
        } finally { TermBridges.reset(); proc.destroy(); killServers(home); home.deleteRecursively() }
    } }
}
