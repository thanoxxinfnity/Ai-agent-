package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.SandboxKeys
import com.aura.agent.data.*
import com.aura.agent.net.CloudClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** How the user's keys are named on the sandbox, which one wins, and how they are hidden. */
class SandboxKeysNamesTest {
    @Test fun names_follow_what_the_tools_read() {
        assertEquals("OPENWEATHER_API_KEY", SandboxKeys.envName("openweather"))
        assertEquals("VERCEL_TOKEN", SandboxKeys.envName("vercel"))
        assertEquals("GITHUB_TOKEN", SandboxKeys.envName("github"))
        assertEquals("DATABASE_URL", SandboxKeys.envName("database_url"))
        assertEquals("STRIPE_SECRET_KEY", SandboxKeys.envName("stripe"))
        assertEquals("MY_SERVICE_TOKEN", SandboxKeys.envName("my-service-token"))
        assertEquals("KEY_2CAPTCHA_API_KEY", SandboxKeys.envName("2captcha"))
        assertEquals("OPENAI_API_KEY", SandboxKeys.envName("openai_key"))
    }

    @Test fun every_key_in_the_app_becomes_one_variable() {
        val vault = listOf(
            VaultKey("1", "openweather", "https://api.openweathermap.org", "ow-1234567890", "query", "appid"),
            VaultKey("2", "github", "https://api.github.com", "ghp_FROMVAULT_999", "bearer"),   // the GitHub connection wins
            VaultKey("3", "empty", "https://x.io", ""),
        )
        val providers = listOf(
            Provider("p1", "My OpenAI", "https://api.openai.com/v1", "sk-openai-123456"),
            Provider("p2", "Groq", "https://api.groq.com/openai/v1", "gsk_groq_123456"),
            Provider("p3", "Kilo", "https://kilo.example/v1", ""),
        )
        val keys = SandboxKeys.build("gho_APP_123456", "octo", "", "vercel-tok-123456", vault, providers, "AIza-voice-123456")
        val env = SandboxKeys.env(keys)
        assertEquals("gho_APP_123456", env["GITHUB_TOKEN"]); assertEquals("gho_APP_123456", env["GH_TOKEN"])
        assertEquals("ow-1234567890", env["OPENWEATHER_API_KEY"])
        assertEquals("vercel-tok-123456", env["VERCEL_TOKEN"])
        assertEquals("sk-openai-123456", env["OPENAI_API_KEY"]); assertEquals("gsk_groq_123456", env["GROQ_API_KEY"])
        assertEquals("AIza-voice-123456", env["GEMINI_API_KEY"])
        assertFalse("a key without a value is not sent", env.containsKey("EMPTY_API_KEY"))
        assertFalse(env.values.any { it.isBlank() })
        val note = SandboxKeys.promptNote(keys)
        assertTrue(note, note.contains("\$OPENWEATHER_API_KEY") && note.contains("send it as ?appid=") && note.contains("signed in as octo"))
        assertTrue("the model gets names, never values", keys.none { note.contains(it.value) })
        val info = SandboxKeys.info(keys).toString()
        assertTrue(keys.none { info.contains(it.value) })
        assertEquals("show [hidden] and [hidden]", SandboxKeys.redact("show ow-1234567890 and gho_APP_123456", keys))
        // a variable the user set in Settings comes first and wins over the app's key of the same name
        val own = SandboxKeys.build("gho_APP_123456", "octo", "", "", emptyList(), emptyList(), "",
            listOf(com.aura.agent.data.EnvVar("e1", "GITHUB_TOKEN", "ghp_MINE_999999"), com.aura.agent.data.EnvVar("e2", "DATABASE_URL", "postgres://u:p@h/db")))
        assertEquals(listOf("GITHUB_TOKEN", "DATABASE_URL", "GH_TOKEN"), own.map { it.env })
        assertEquals("ghp_MINE_999999", SandboxKeys.env(own)["GITHUB_TOKEN"]); assertEquals("Your variable", own[0].source)
        // no GitHub connection: the codespace token is the GitHub key
        assertEquals("ghp_cs_123456", SandboxKeys.env(SandboxKeys.build("", "", "ghp_cs_123456", "", emptyList(), emptyList(), ""))["GITHUB_TOKEN"])
    }
}

/** The real exec_server.py: keys from the app and from the user's shell files reach the agent's commands; no value shows. */
class WindowKeysTest {
    private fun has(cmd: String) = runCatching { ProcessBuilder(cmd, "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false)

    @Test fun app_keys_and_machine_keys_work_and_stay_hidden() {
        Assume.assumeTrue(has("python3") && has("git"))
        val dir = Files.createTempDirectory("keys").toFile()
        try {
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            val script = File(javaClass.classLoader!!.getResource("window_keys_check.py")!!.toURI())
            val p = ProcessBuilder("python3", script.absolutePath, dir.absolutePath).directory(dir).start()
            val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
            assertTrue(p.waitFor(150, TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
            val o = Json.parseToJsonElement(out.trim().lines().last()).jsonObject
            fun s(k: String) = o[k]!!.jsonPrimitive.content
            val bash = s("a_bash")
            assertTrue("the app's key reached the command: $bash", bash.contains("app-key-ok"))
            assertTrue("a token exported in ~/.bashrc after its interactive guard is found: $bash", bash.contains("machine-key-ok"))
            assertTrue("every value printed is hidden: $bash", bash.contains("show [hidden] [hidden] [hidden]"))
            assertTrue("the server's own password is not given to the agent", bash.contains("pass=none"))
            assertTrue("PATH gets the folder the user added in ~/.bashrc: $bash", bash.contains("first=" + s("home") + "/mybin"))
            assertTrue("git asks the helper for the token", bash.contains("!f()"))
            assertTrue(o["gh_tools_a"]!!.jsonPrimitive.boolean); assertTrue("GitHub tools with only the machine's token", o["gh_tools_b"]!!.jsonPrimitive.boolean)
            assertEquals(listOf("Bearer ghs_APPTOKEN_123456", "Bearer ghp_MACHINETOKEN_654321"), o["gh_auth"]!!.jsonArray.map { it.jsonPrimitive.content })
            assertTrue(s("b_release"), s("b_release").startsWith("Release build-1"))
            val sysA = s("sys_a"); val sysB = s("sys_b")
            assertTrue(sysA, sysA.contains("- \$OPENWEATHER_API_KEY: the user's 'openweather' key") && sysA.contains("- \$MACHINE_SECRET_TOKEN: set on this machine"))
            assertFalse("only valid names with values", sysA.contains("BAD NAME") || sysA.contains("EMPTY_KEY"))
            assertTrue(sysB, sysB.contains("- \$GITHUB_TOKEN: set on this machine"))
            val ex = s("exec")
            assertTrue("an empty GH_TOKEN from the app does not blank the machine's: $ex", ex.contains("gh=ghp_MACHINETOKEN_654321"))
            assertTrue("git's empty helper reset still passes: $ex", ex.contains("v0=[] n=1"))
            assertFalse("no key in any event, result or prompt", o["leak"]!!.jsonPrimitive.boolean)
            assertEquals(listOf("Done A"), o["a_text"]!!.jsonArray.map { it.jsonPrimitive.content })
            // Settings lists the names set on the sandbox (never values), without the server's own login
            val names = o["env_names"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertTrue(names.toString(), "MACHINE_SECRET_TOKEN" in names && "GITHUB_TOKEN" in names)
            assertFalse(names.toString(), "AURA_PASS" in names || "AURA_USER" in names || "PATH" in names)
        } finally { dir.deleteRecursively() }
    }

    @Test fun the_gateway_gives_keys_to_commands_and_hides_them() {
        Assume.assumeTrue(has("node"))
        val js = File("src/main/assets/cloud/aura_gateway.js").absolutePath
        val code = """
            const g = require('${js.replace('\\', '/')}');
            const t = { env: { OPENWEATHER_API_KEY: 'ow-1234567890', GITHUB_TOKEN: 'ghs_APP_123456' }, provider: { apiKey: 'sk-prov-123456' } };
            const e = g.taskEnv(t);
            console.log(JSON.stringify({ hidden: g.hideKeys('a ow-1234567890 b ghs_APP_123456 c sk-prov-123456 d short', t),
              gh: e.GH_TOKEN, helper: e.GIT_CONFIG_KEY_1, pass: e.AURA_PASS }));
        """.trimIndent()
        val p = ProcessBuilder("node", "-e", code).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(30, TimeUnit.SECONDS)); assertEquals(out, 0, p.exitValue())
        val o = Json.parseToJsonElement(out.trim().lines().last()).jsonObject
        assertEquals("a [hidden] b [hidden] c [hidden] d short", o["hidden"]!!.jsonPrimitive.content)
        assertEquals("ghs_APP_123456", o["gh"]!!.jsonPrimitive.content)
        assertEquals("credential.https://github.com.helper", o["helper"]!!.jsonPrimitive.content)
        assertEquals("", o["pass"]!!.jsonPrimitive.content)
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SandboxKeysAppTest {
    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)
    private fun sseText(text: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
        "data: {\"choices\":[{\"delta\":{\"content\":${org.json.JSONObject.quote(text)}}}]}\n\ndata: [DONE]\n\n")
    private fun sseTool(name: String, args: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c1\",\"function\":{\"name\":\"$name\",\"arguments\":${org.json.JSONObject.quote(args)}}}]}}]}\n\ndata: [DONE]\n\n")

    private fun app(base: String): App {
        val app = ApplicationProvider.getApplicationContext<App>()
        app.store.setSupabase("", "", false)
        app.store.setCodespace("", "")
        app.store.upsertProvider(Provider("p", "T", "$base/v1", "sk-provider-123456", models = listOf("m"), defaultModel = "m"))
        app.store.select("p", "m")
        app.store.setGithub("gho_APPTOKEN_123456", "octo")
        app.extras.vault.value.forEach { app.extras.removeVault(it.id) }
        app.extras.upsertVault(VaultKey("v1", "openweather", "https://api.openweathermap.org", "ow-APPKEY-1234567890", "query", "appid"))
        app.extras.setSandboxKeys(true)
        app.extras.setSandboxUrl("$base/sb")
        return app
    }

    /** Phone mode: cloud_exec on the sandbox carries the keys as environment variables; the model sees names and [hidden] only. */
    @Test fun phone_mode_commands_get_the_keys_and_never_show_them() {
        val execBodies = CopyOnWriteArrayList<String>()
        val llmBodies = CopyOnWriteArrayList<String>()
        var llm = 0
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val p = r.path.orEmpty()
                return when {
                    p.startsWith("/v1/chat/completions") -> { llmBodies += r.body.readUtf8(); llm++
                        when (llm) { 1 -> sseTool("cloud_exec", "{\"command\":\"echo key=\$OPENWEATHER_API_KEY gh=\$GH_TOKEN\"}"); 2 -> sseText("All done"); else -> sseText("Keys check title") } }
                    p == "/sb/health" -> json("{\"ok\":true}")
                    p == "/sb/exec" || p == "/sb/exec_start" -> { execBodies += r.body.readUtf8()
                        if (p == "/sb/exec") json("{\"exit\":0,\"stdout\":\"key=ow-APPKEY-1234567890 gh=gho_APPTOKEN_123456\\n\",\"stderr\":\"\"}") else json("{}", 404) }
                    p.startsWith("/sb/exec_poll") -> json("{}", 404)
                    p == "/sb/exec_stream" -> json("{}", 404)
                    else -> json("{}", 404)
                }
            }
        }
        s.start()
        try {
            val app = app(s.url("/").toString().trimEnd('/'))
            val dao = app.db.dao()
            val id = Ids.id()
            runBlocking {
                dao.upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now()))
                dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "check the weather key on the sandbox", Ids.now()))
            }
            app.runner.start(id)
            val end = System.currentTimeMillis() + 30000
            while (System.currentTimeMillis() < end && app.runner.active.value.isNotEmpty()) Thread.sleep(50)
            Thread.sleep(300)
            val msgs = runBlocking { dao.messagesOnce(id) }
            val tool = msgs.first { it.role == "tool" }
            assertTrue(tool.content, tool.content.contains("key=[hidden] gh=[hidden]"))
            val body = Json.parseToJsonElement(execBodies.first()).jsonObject["env"]!!.jsonObject
            fun v(k: String) = body[k]?.jsonPrimitive?.content
            assertEquals("ow-APPKEY-1234567890", v("OPENWEATHER_API_KEY")); assertEquals("gho_APPTOKEN_123456", v("GH_TOKEN")); assertEquals("gho_APPTOKEN_123456", v("GITHUB_TOKEN"))
            assertEquals("sk-provider-123456", v("T_API_KEY"))
            assertEquals("git asks the helper for the token", "2", v("GIT_CONFIG_COUNT"))
            val sys = llmBodies.first { it.contains("\"tools\"") }
            assertTrue("the model is told the names", sys.contains("\$OPENWEATHER_API_KEY") && sys.contains("\$GITHUB_TOKEN"))
            assertFalse("never a value", llmBodies.any { it.contains("ow-APPKEY-1234567890") || it.contains("gho_APPTOKEN_123456") })

            // switched off in Settings: nothing goes, and no empty GH_TOKEN is sent that could blank the machine's own
            app.extras.setSandboxKeys(false)
            execBodies.clear()
            runBlocking { app.newCloudSession().client().exec("echo hi", 10) }
            val off = Json.parseToJsonElement(execBodies.single()).jsonObject["env"]!!.jsonObject
            assertTrue(off.toString(), off.isEmpty())
        } finally { s.shutdown() }
    }

    /** Window mode: the task body carries the keys (values) and their names with what each is for; the names list holds no value. */
    @Test fun window_mode_sends_the_keys_with_the_task() {
        val starts = CopyOnWriteArrayList<String>()
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val p = r.path.orEmpty()
                return when {
                    p == "/sb/health" -> json("{\"ok\":true,\"version\":\"999\",\"busy\":0}")
                    p == "/sb/agent/start" -> { starts += r.body.readUtf8(); json("{\"task\":\"t1\"}") }
                    p.startsWith("/v1/chat/completions") -> sseText("Keys title here")
                    else -> json("{}", 404)
                }
            }
        }
        s.start()
        try {
            val app = app(s.url("/").toString().trimEnd('/'))
            app.extras.setWindowMode(true)
            app.window.online = { true }
            app.window.schedule = {}
            val dao = app.db.dao()
            val id = Ids.id()
            runBlocking {
                dao.upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now()))
                dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "deploy it", Ids.now()))
                app.window.submit(id)
            }
            val b = Json.parseToJsonElement(starts.single()).jsonObject
            val env = b["env"]!!.jsonObject
            assertEquals("ow-APPKEY-1234567890", env["OPENWEATHER_API_KEY"]!!.jsonPrimitive.content)
            assertEquals("gho_APPTOKEN_123456", env["GITHUB_TOKEN"]!!.jsonPrimitive.content)
            val names = b["keys"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
            assertTrue(names.toString(), "OPENWEATHER_API_KEY" in names && "GH_TOKEN" in names)
            assertFalse(b["keys"].toString().contains("ow-APPKEY-1234567890"))
            app.extras.setWindowMode(false)
        } finally { s.shutdown() }
    }

    /**
     * An old server is updated even when this phone still has a status row from another chat (the server itself says nothing runs),
     * the restart command never carries the user's keys (the new server would keep them in its environment), and "Update now" says what happened.
     */
    @Test fun the_server_update_trusts_the_server_and_never_carries_keys() = runBlocking {
        val execBodies = CopyOnWriteArrayList<String>()
        var version = 11
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val p = r.path.orEmpty()
                return when {
                    p == "/health" -> json("{\"ok\":true,\"version\":\"$version\",\"busy\":0}")
                    p.startsWith("/file") -> json("{\"ok\":true}")
                    p == "/exec" -> { execBodies += r.body.readUtf8(); version = 999; json("{\"exit\":0,\"stdout\":\"restarting\\n\",\"stderr\":\"\"}") }
                    else -> json("{}", 404)
                }
            }
        }
        s.start()
        val before = CloudClient.bundledScript
        try {
            CloudClient.bundledScript = { "VERSION = \"14\"\nprint('x')" }
            CloudClient.resetUpdateTries()
            val c = CloudClient(s.url("/").toString().trimEnd('/'), "", null) { mapOf("OPENWEATHER_API_KEY" to "ow-APPKEY-1234567890", "GH_TOKEN" to "gho_APPTOKEN_123456") }
            assertTrue(CloudClient.lastUpdateError, c.updateServerIfOld(busyHere = true))
            val env = Json.parseToJsonElement(execBodies.single()).jsonObject["env"]!!.jsonObject
            assertTrue("restart carries no key: $env", env.isEmpty())
            // a normal command does carry them
            execBodies.clear()
            c.exec("echo hi", 10)
            assertTrue(execBodies.single().contains("OPENWEATHER_API_KEY"))
        } finally { s.shutdown(); CloudClient.resetUpdateTries(); CloudClient.bundledScript = before }
    }

    @Test fun the_users_own_variables_are_kept_and_always_go() {
        val app = ApplicationProvider.getApplicationContext<App>()
        app.extras.envVars.value.forEach { app.extras.removeEnv(it.id) }
        app.store.setGithub("gho_APPTOKEN_123456", "octo")
        app.extras.upsertEnv(com.aura.agent.data.EnvVar("a", "my-db url", "postgres://x"))
        assertEquals("a name a shell accepts", listOf("MY_DB_URL"), app.extras.envVars.value.map { it.name })
        app.extras.upsertEnv(com.aura.agent.data.EnvVar("b", "MY_DB_URL", "postgres://y"))
        assertEquals("the same name replaces, no copy", listOf("a" to "postgres://y"), app.extras.envVars.value.map { it.id to it.value })
        app.extras.upsertEnv(com.aura.agent.data.EnvVar("a", "MY_DB_URL", ""))
        assertEquals("editing without retyping keeps the value", "postgres://y", app.extras.envVars.value.single().value)
        app.extras.upsertEnv(com.aura.agent.data.EnvVar("c", "  ", "v"))
        assertEquals(1, app.extras.envVars.value.size)
        app.extras.setSandboxKeys(true)
        assertTrue(SandboxKeys.env(SandboxKeys.of(app)).keys.containsAll(listOf("MY_DB_URL", "GITHUB_TOKEN")))
        app.extras.setSandboxKeys(false)
        assertEquals("with the app's keys off, only the user's own go", mapOf("MY_DB_URL" to "postgres://y"), SandboxKeys.env(SandboxKeys.of(app)))
        app.extras.removeEnv("a"); app.extras.setSandboxKeys(true)
        assertTrue(app.extras.envVars.value.isEmpty())
    }

    @Test fun update_now_reports_an_up_to_date_server() = runBlocking {
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse =
                if (r.path == "/sb/health") json("{\"ok\":true,\"version\":\"999\",\"busy\":0}") else json("{}", 404)
        }
        s.start()
        val before = CloudClient.bundledScript
        try {
            val app = app(s.url("/").toString().trimEnd('/'))
            CloudClient.bundledScript = { "VERSION = \"14\"" }
            val msg = app.window.updateServerNow()
            assertTrue(msg, msg.startsWith("Your sandbox already runs the newest Zauric server (v999)"))
        } finally { s.shutdown(); CloudClient.bundledScript = before }
    }
}
