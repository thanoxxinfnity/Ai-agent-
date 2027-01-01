package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.PaidAsk
import com.aura.agent.agent.Tools3d
import com.aura.agent.net.*
import com.aura.agent.ui.mcpFailure
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.*
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList

/** 3D models against stand-ins of the services: finding, packing into one .glb, the user's keys, credits asked first, own services. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class Models3dTest {
    private lateinit var server: MockWebServer
    private val seen = CopyOnWriteArrayList<RecordedRequest>()
    private val app get() = ApplicationProvider.getApplicationContext<App>()
    private val base get() = server.url("/").toString().trimEnd('/')
    private val out get() = File(app.cacheDir, "m3d-out")
    private val glb = "glTF".toByteArray() + ByteArray(40) { it.toByte() }
    @Volatile private var polls = 0

    private fun json(s: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(s)
    private fun bytes(b: ByteArray) = MockResponse().setBody(Buffer().write(b))
    private val gltf = """{"asset":{"version":"2.0"},"buffers":[{"uri":"chair.bin","byteLength":6}],"bufferViews":[{"buffer":0,"byteLength":4},{"buffer":0,"byteOffset":4,"byteLength":2}],"images":[{"uri":"textures/a%20b.jpg"}]}"""

    @Before fun start() {
        server = MockWebServer(); server.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                seen += r; val p = r.path!!.substringBefore('?'); val auth = r.getHeader("Authorization").orEmpty()
                return when {
                    p == "/ph/assets" -> json("""{"wood_chair":{"name":"Wooden Chair","tags":["seat"],"categories":["furniture"],"authors":{"Some Artist":"All"}},"carpet_1":{"name":"Carpet","tags":["rug"],"categories":[]}}""")
                    p == "/ph/files/wood_chair" -> json("""{"gltf":{"1k":{"gltf":{"url":"$base/f/c.gltf","include":{"chair.bin":{"url":"$base/f/c.bin"},"textures/a b.jpg":{"url":"$base/f/a.jpg"}}}}}}""")
                    p == "/f/c.gltf" -> bytes(gltf.toByteArray())
                    p == "/f/c.bin" -> bytes(byteArrayOf(1, 2, 3, 4, 5, 6))
                    p == "/f/a.jpg" -> bytes(byteArrayOf(9, 8, 7))
                    p == "/f/m.glb" -> bytes(glb)
                    p == "/sk/v3/search" -> json("""{"results":[{"uid":"abcdef123456","name":"Robot","user":{"displayName":"A Maker"},"license":{"label":"CC Attribution"},"faceCount":1200,"animationCount":2}]}""")
                    p == "/sk/v3/me" -> if (auth == "Token good") json("{}") else json("""{"detail":"Invalid API token"}""", 401)
                    p == "/sk/v3/models/abcdef123456" -> json("""{"name":"Robot","user":{"displayName":"A Maker"},"license":{"label":"CC Attribution"}}""")
                    p == "/sk/v3/models/abcdef123456/download" -> if (auth == "Token good") json("""{"glb":{"url":"$base/f/m.glb"}}""") else json("{}", 401)
                    p == "/me/openapi/v2/balance" -> if (auth == "Bearer good") json("""{"balance":1000}""") else json("{}", 401)
                    p == "/me/openapi/v2/text-to-3d" -> json("""{"id":"t1","status":"PENDING"}""", 202)
                    p == "/me/openapi/v2/tasks/t1" -> if (++polls < 3) json("""{"status":"IN_PROGRESS","progress":40}""") else json("""{"status":"SUCCEEDED","output":{"model_urls":{"glb":"$base/f/m.glb"}}}""")
                    p == "/tr/generation/text-to-model" -> json("""{"code":0,"data":{"task_id":"x9"}}""")
                    p == "/tr/tasks/x9" -> json("""{"code":0,"data":{"status":"failed","error_message":"not allowed"}}""")
                    p == "/nv" -> if (auth != "Bearer good") json("{}", 403) else if ("prompt" !in r.body.readUtf8()) json("{}", 422) else json("""{"artifacts":[{"base64":"${java.util.Base64.getEncoder().encodeToString(glb)}"}]}""")
                    p == "/own/direct" -> bytes(glb)
                    p == "/own/job" -> json("""{"id":"j-7","status":"queued"}""")
                    p == "/own/job/j-7" -> if (++polls < 2) json("""{"id":"j-7","status":"running"}""") else json("""{"id":"j-7","status":"completed","output":{"glb":"$base/f/m.glb"}}""")
                    p == "/own/broke" -> json("""{"error":"out of credits"}""", 402)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        Web.config = WebConfig(allowPrivate = true, backoffMs = 10)
        Models3d.config = Models3dConfig("$base/ph", "$base/sk", "$base/nv", "$base/nvs/", "$base/me", "$base/tr", pollMs = 5, maxWaitMs = 5_000); Models3d.forgetList()
        app.extras.setStudio("", "", ""); Models3d.SERVICES.forEach { app.extras.setModelKey(it.id, "") }
        app.extras.modelEndpoints.value.forEach { app.extras.removeModelEndpoint(it.id) }; app.extras.paidAllowed.value.forEach { app.extras.setPaidAllowed(it, false) }
    }
    @After fun stop() { server.shutdown(); Web.config = WebConfig(); Models3d.config = Models3dConfig(); out.deleteRecursively() }

    private fun tool(name: String, vararg a: Pair<String, String>, paid: suspend (PaidAsk) -> Boolean = { fail("nothing to pay here"); false }) =
        runBlocking { Tools3d.run(app, name, buildJsonObject { a.forEach { (k, v) -> put(k, v) } }, out, null, paid) }

    @Test fun finds_models_and_tells_maker_and_licence() {
        val r = tool(Tools3d.SEARCH, "query" to "car"); assertFalse("car is not carpet", "Carpet" in r.text); assertTrue(r.text, "A Maker" in r.text && "CC Attribution" in r.text && "2 animations" in r.text)
        val c = tool(Tools3d.SEARCH, "query" to "chairs"); assertTrue(c.text, "id wood_chair" in c.text && "CC0" in c.text && "own free token" in c.text)
    }

    @Test fun a_model_in_parts_becomes_one_glb() {
        val r = tool(Tools3d.GET, "source" to "polyhaven", "id" to "wood_chair"); assertFalse(r.text, r.error); assertTrue("CC0" in r.text)
        val f = File(r.files.single().path); val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("the size in the head is the file's size", f.length().toInt(), b.getInt(8))
        val n = b.getInt(12); val o = Json.parseToJsonElement(String(f.readBytes(), 20, n)).jsonObject
        val img = o["images"]!!.jsonArray[0].jsonObject; assertNull(img["uri"]); assertEquals("image/jpeg", img["mimeType"]!!.jsonPrimitive.content)
        val v = o["bufferViews"]!!.jsonArray.map { it.jsonObject }; assertEquals(3, v.size); assertEquals(1, o["buffers"]!!.jsonArray.size)
        fun part(i: Int) = v[i]["byteOffset"]!!.jsonPrimitive.int.let { at -> f.readBytes().copyOfRange(28 + n + at, 28 + n + at + v[i]["byteLength"]!!.jsonPrimitive.int).toList() }
        assertEquals(listOf<Byte>(1, 2, 3, 4), part(0)); assertEquals(listOf<Byte>(5, 6), part(1)); assertEquals(listOf<Byte>(9, 8, 7), part(2))
    }

    @Test fun sketchfab_needs_the_users_own_token() {
        val no = tool(Tools3d.GET, "source" to "sketchfab", "id" to "abcdef123456"); assertTrue(no.error && "Settings > 3D Models" in no.text)
        app.extras.setModelKey("sketchfab", "good")
        val r = tool(Tools3d.GET, "source" to "sketchfab", "id" to "abcdef123456"); assertFalse(r.text, r.error)
        assertTrue(r.text, "A Maker" in r.text && "provided by Sketchfab" in r.text); assertFalse("good" in r.text)
        assertNull("the file's address never gets the token", seen.last { it.path == "/f/m.glb" }.getHeader("Authorization"))
    }

    @Test fun a_key_is_checked_before_it_is_kept() = runBlocking {
        for (s in listOf("sketchfab", "nvidia", "meshy")) {
            assertTrue(s, runCatching { Models3d.check(s, "bad") }.exceptionOrNull() is Model3dError); assertTrue(s, Models3d.check(s, "good").startsWith("Saved"))
        }
        assertTrue("1000 credits left" in Models3d.check("meshy", "good"))
    }

    @Test fun credits_are_used_only_after_a_yes() {
        app.extras.setModelKey("meshy", "good")
        val no = tool(Tools3d.MAKE, "prompt" to "a stone well") { false }
        assertTrue(no.text, no.error && no.text.startsWith("DENIED")); assertTrue("nothing was ordered", seen.isEmpty())
        var asked: PaidAsk? = null
        val r = tool(Tools3d.MAKE, "prompt" to "a stone well") { asked = it; true }
        assertFalse(r.text, r.error); assertEquals("a stone well", asked!!.what); assertTrue("30" in asked!!.cost)
        assertArrayEquals(glb, File(r.files.single().path).readBytes())
        app.extras.setModelKey("meshy", ""); app.extras.setModelKey("tripo", "good")
        val bad = tool(Tools3d.MAKE, "prompt" to "x") { true }; assertTrue(bad.text, bad.error && "not allowed" in bad.text)
    }

    @Test fun the_trial_service_takes_short_descriptions_without_a_card() {
        app.extras.setModelKey("nvidia", "good")
        assertTrue(tool(Tools3d.MAKE, "prompt" to "x".repeat(78)).text.contains("at most 77"))
        assertFalse(tool(Tools3d.MAKE, "prompt" to "a red apple").error)
    }

    @Test fun any_service_of_the_user_works_when_it_follows_the_rules() {
        fun own(path: String) { app.extras.modelEndpoints.value.forEach { app.extras.removeModelEndpoint(it.id) }; app.extras.upsertModelEndpoint(ModelEndpoint("e1", "Mine", "$base$path", "k1", "m1")) }
        own("/own/direct"); assertFalse(tool(Tools3d.MAKE, "prompt" to "a boat") { true }.error)
        val sent = seen.last(); assertEquals("Bearer k1", sent.getHeader("Authorization")); assertTrue(sent.body.readUtf8().let { "a boat" in it && "m1" in it })
        own("/own/job"); val r = tool(Tools3d.MAKE, "prompt" to "a boat", "service" to "mine") { true }; assertFalse(r.text, r.error)
        own("/own/broke"); assertTrue(tool(Tools3d.MAKE, "prompt" to "a boat") { true }.text.contains("no credits left"))
    }

    @Test fun a_link_elsewhere_and_an_archive_cannot_do_harm() {
        val zip = File(app.cacheDir, "bad.zip"); java.util.zip.ZipOutputStream(zip.outputStream()).use { it.putNextEntry(java.util.zip.ZipEntry("../../evil.txt")); it.write(1); it.closeEntry() }
        assertTrue(runCatching { Models3d.unzip(zip, File(app.cacheDir, "unz")) }.exceptionOrNull() is Model3dError)
        Web.config = WebConfig(); assertNotNull(Models3d.endpointProblem("http://example.com/x")); assertNull(Models3d.endpointProblem("https://example.com/x"))
    }

    @Test fun always_allow_is_remembered_for_one_service_and_can_be_taken_back() {
        val p = PaidAsk("meshy", "Meshy", "a well", "about 30 credits"); var answer: Boolean? = null
        fun ask(chat: String, tap: ((String) -> Unit)?) {
            answer = null; val t = Thread { runBlocking { answer = app.runner.askPaid(chat, p) } }.also { it.start() }
            if (tap != null) { val end = System.currentTimeMillis() + 5000; while (app.runner.approval.value == null && System.currentTimeMillis() < end) Thread.sleep(10); tap(app.runner.approval.value!!.id) }
            t.join(5000)
        }
        app.runner.alwaysApprove += "c"   // a yes to everything else in this chat does not spend credits
        ask("c") { app.runner.resolveApproval(it, false) }; assertEquals(false, answer)
        ask("c") { app.runner.resolveApproval(it, true, always = true) }; assertEquals(true, answer); assertEquals(setOf("meshy"), app.extras.paidAllowed.value)
        ask("other", null); assertEquals(true, answer)
        app.extras.setPaidAllowed("meshy", false); ask("c") { app.runner.resolveApproval(it, false) }; assertEquals(false, answer)
        app.runner.alwaysApprove.clear()
    }

    @Test fun a_server_that_wants_a_sign_in_is_told_apart() {
        assertTrue(mcpFailure("HTTP 401").startsWith("This server needs a sign-in")); assertTrue(mcpFailure("The server did not answer in time.").startsWith("Not connected"))
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])   // a dialog with text fields never settles in a test window of phone size, so the small default
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class Models3dUiTest : UiBase() {
    private val ex get() = vm().extras
    private fun scrollTo(tag: String) { settingsList().performScrollToNode(hasTestTag(tag)); rule.waitForIdle() }
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle() }
    private fun shot(n: String) { System.getenv("AURA_SHOTS")?.let { screenAll("$it/$n.png") } }

    @Test fun the_section_has_keys_an_own_service_and_an_own_server() {
        if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle() }
        ex.modelEndpoints.value.forEach { ex.removeModelEndpoint(it.id) }; ex.setModelKey("meshy", "fake-key-not-real"); ex.setPaidAllowed("meshy", true)
        rule.runOnUiThread { vm().go(Route.Settings) }; rule.waitForIdle()
        scrollTo("m3d-own-add"); shot("m3d-keys")
        assertFalse(text("fake-key-not-real")); click("m3d-ask-again-meshy"); assertTrue(ex.paidAllowed.value.isEmpty()); click("m3d-remove-meshy"); assertEquals("", ex.modelKey("meshy"))
        click("m3d-own-add"); rule.onNodeWithTag("m3d-own-name").performTextInput("Mine"); rule.onNodeWithTag("m3d-own-url").performTextReplacement("ftp://x"); click("m3d-own-save")
        assertTrue(ex.modelEndpoints.value.isEmpty()); shot("m3d-own")
        rule.onNodeWithTag("m3d-own-url").performTextReplacement("https://example.com/make"); click("m3d-own-save"); assertEquals("Mine", ex.modelEndpoints.value.single().name)
        scrollTo("m3d-mcp-connect"); shot("m3d-mcp"); assertTrue(text("without sign-in")); assertTrue(text("no OAuth"))
        rule.onNodeWithTag("m3d-mcp-url").performTextInput("example.com"); click("m3d-mcp-connect"); assertTrue(text("must be complete"))
        ex.modelEndpoints.value.forEach { ex.removeModelEndpoint(it.id) }
    }

    @Test fun the_card_says_what_and_how_much() {
        val r = java.util.concurrent.atomic.AtomicReference<Boolean>()
        if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle() }
        ex.setPaidAllowed("meshy", false); rule.runOnUiThread { vm().go(Route.Chat) }
        val runner = vm().runner
        Thread { runBlocking { r.set(runner.askPaid("x", PaidAsk("meshy", "Meshy", "a stone well with moss", "about 30 Meshy credits"))) } }.start()
        val end = System.currentTimeMillis() + 5000; while (vm().runner.approval.value == null && System.currentTimeMillis() < end) Thread.sleep(20); rule.waitForIdle()
        assertNotNull(vm().runner.approval.value); repeat(3) { step() }; shot("m3d-card")
        for (t in listOf("a stone well with moss", "about 30 Meshy credits", "Always allow", "Deny")) assertTrue(t, text(t))
        click("paid-allow"); Thread.sleep(200); assertEquals(true, r.get()); assertTrue(ex.paidAllowed.value.isEmpty())
    }
}
