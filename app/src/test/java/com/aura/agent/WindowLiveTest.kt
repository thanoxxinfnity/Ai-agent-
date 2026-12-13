package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.SandboxWindow
import com.aura.agent.data.*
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

/** The real exec_server.py with a scripted model: watches wake the agent, send_file, and messages typed mid-task (with a photo). */
class WindowLiveServerTest {
    private fun has(cmd: String) = runCatching { ProcessBuilder(cmd, "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false)

    @Test fun watch_file_and_mid_task_messages_on_the_real_server() {
        Assume.assumeTrue(has("python3"))
        val dir = Files.createTempDirectory("live").toFile()
        try {
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            val script = File(javaClass.classLoader!!.getResource("window_live_check.py")!!.toURI())
            val p = ProcessBuilder("python3", script.absolutePath, dir.absolutePath).directory(dir).start()
            val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
            assertTrue(p.waitFor(200, TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
            val o = Json.parseToJsonElement(out.trim().lines().last()).jsonObject
            fun texts(k: String) = o[k]!!.jsonObject["texts"]!!.jsonArray.map { it.jsonPrimitive.content }
            fun done(k: String) = o[k]!!.jsonObject["done"]!!.jsonPrimitive.boolean

            // a watch: the agent ends its turn, and is woken the moment the line comes
            assertTrue(done("watch"))
            assertEquals(listOf("I will tell you when the build is done.", "The build is done."), texts("watch"))
            val msg = o["watch"]!!.jsonObject["msg"]!!.jsonPrimitive.content
            assertTrue(msg, msg.startsWith("[watch w1: the build]") && "BUILD DONE" in msg && "ended" in msg)

            // send_file: a kept copy the phone can fetch, under the name the agent chose
            val f = o["file"]!!.jsonObject
            val file = f["file"]!!.jsonObject
            assertEquals("MyApp.apk", file["name"]!!.jsonPrimitive.content)
            assertTrue(file["path"]!!.jsonPrimitive.content.contains("/.aura-sent/"))
            assertEquals("hello apk", f["content"]!!.jsonPrimitive.content)

            // a message (with a photo) typed while a command ran: answered, and the work went on to the end
            val say = o["say"]!!.jsonObject
            assertTrue(done("say")); assertEquals(listOf("It is noon.", "All done"), texts("say"))
            assertEquals(listOf("what time is it?"), say["heard"]!!.jsonArray.map { it.jsonPrimitive.content })
            assertTrue("it was told to go on", say["go_on"]!!.jsonPrimitive.boolean)
            assertTrue("the second command ran", say["results"]!!.jsonArray.any { "step2" in it.jsonPrimitive.content })
            val parts = say["content"]!!.jsonArray.map { it.jsonObject }
            assertTrue(parts.first()["text"]!!.jsonPrimitive.content.contains("keep calling the tools"))
            assertTrue("the photo reached the model", parts.any { it["type"]!!.jsonPrimitive.content == "image_url" })

            // "stop please": its "(nothing left)" never shows
            assertTrue(done("stop")); assertEquals(listOf("OK, stopping."), texts("stop"))
        } finally { dir.deleteRecursively() }
    }
}

/** The phone's side of window mode: photos go to the model and the sandbox, a file the agent sends becomes a card, a watch shows as a step. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WindowLiveAppTest {
    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test fun a_photo_is_shown_to_the_model_and_saved_on_the_sandbox() {
        val img = File.createTempFile("cat", ".jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val doc = File.createTempFile("spec", ".pdf").apply { writeBytes(byteArrayOf(9, 9)) }
        val atts = Attachments.toJson(listOf(Attachment("cat.jpg", "image/jpeg", 4, img.path, "image"), Attachment("spec.pdf", "application/pdf", 2, doc.path, "file")))
        val m = MessageEntity("u1", "c", "user", "use this photo as the app icon", 1L, attachments = atts)
        val c = SandboxWindow.userContent(m, mapOf(img.path to "~/aura-work/uploads/cat-1.jpg"), withImages = true) as JsonArray
        val text = c[0].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(text, text.startsWith("use this photo as the app icon") && "saved on this machine at ~/aura-work/uploads/cat-1.jpg" in text)
        assertTrue(text, "spec.pdf" in text && "could not be copied" in text)
        assertEquals("data:image/jpeg;base64,AQIDBA==", c[1].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content)
        // older photos are a line, not an image: only the newest few go as pictures
        val many = (1..5).map { MessageEntity("u$it", "c", "user", "photo $it", it.toLong(), attachments = Attachments.toJson(listOf(Attachment("p$it.jpg", "image/jpeg", 4, img.path, "image")))) }
        val h = SandboxWindow.history(many, false)
        val withPics = h.count { it.jsonObject["content"] is JsonArray }
        assertEquals(SandboxWindow.IMAGE_TURNS, withPics)
        assertTrue(h.first().jsonObject["content"]!!.jsonPrimitive.content.contains("[The user attached the image p1.jpg."))
    }

    @Test fun the_agent_sends_a_file_and_a_watch_wakes_it() {
        val app = ApplicationProvider.getApplicationContext<App>()
        val starts = CopyOnWriteArrayList<String>()
        val uploads = CopyOnWriteArrayList<String>()
        val events = """{"events":[
            {"i":0,"t":"tool","id":"c1","name":"send_file","args":"{\"path\":\"out/app.apk\"}"},
            {"i":1,"t":"result","id":"c1","d":"Sent MyApp.apk (9 bytes) to the user's chat","err":false,"file":{"path":"/h/.aura-sent/x-1-MyApp.apk","name":"MyApp.apk","size":9}},
            {"i":2,"t":"watch","d":"[watch w1: the build]\nBUILD DONE\nended (the command finished, exit 0)"},
            {"i":3,"t":"text","d":"The build is done."}],"done":true,"next":4,"live":""}"""
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val p = r.path.orEmpty()
                return when {
                    p == "/health" -> json("{\"ok\":true,\"version\":\"999\",\"busy\":0}")
                    p == "/agent/start" -> { starts += r.body.readUtf8(); json("{\"task\":\"t1\"}") }
                    p.startsWith("/agent/events") -> json(events)
                    p.startsWith("/file") && r.method == "PUT" -> { uploads += java.net.URLDecoder.decode(p.substringAfter("path="), "UTF-8"); json("{\"ok\":true}") }
                    p.startsWith("/file?path=" + java.net.URLEncoder.encode("/h/.aura-sent/x-1-MyApp.apk", "UTF-8")) -> MockResponse().setBody("hello apk")
                    p.startsWith("/v1/chat/completions") -> json("{}", 500)
                    else -> json("{}", 404)
                }
            }
        }
        s.start()
        try {
            app.store.setSupabase("", "", false)
            app.store.upsertProvider(Provider("p", "T", s.url("/v1").toString(), "sk-1", models = listOf("m"), defaultModel = "m"))
            app.store.select("p", "m")
            app.extras.setSandboxUrl(s.url("/").toString().trimEnd('/'))
            app.extras.setWindowMode(true)
            app.window.online = { true }; app.window.schedule = {}
            val img = File(app.filesDir, "photo.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val dao = app.db.dao(); val id = Ids.id()
            runBlocking {
                dao.upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now()))
                dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "build it and send me the apk", Ids.now(),
                    attachments = Attachments.toJson(listOf(Attachment("photo.jpg", "image/jpeg", 3, img.path, "image")))))
                app.window.submit(id)
                app.window.poll(id)
            }
            // the photo went to the model as an image, and to the sandbox as a file the agent can use
            val sent = Json.parseToJsonElement(starts.single()).jsonObject["messages"]!!.jsonArray.last().jsonObject["content"]!!
            assertTrue(sent.toString(), sent is JsonArray && sent.toString().contains("data:image/jpeg;base64,AQID"))
            assertTrue(uploads.toString(), uploads.single().startsWith("~/aura-work/uploads/photo-") && uploads.single().endsWith(".jpg"))
            assertTrue(sent.toString(), sent.toString().contains(uploads.single()))
            val msgs = runBlocking { dao.messagesOnce(id) }
            // the file is a card in the chat, fetched from the sandbox
            val card = msgs.single { it.role == "tool" && it.toolName == "send_file" }
            val a = Attachments.parse(card.attachments).single()
            assertEquals("MyApp.apk", a.name); assertEquals("application/vnd.android.package-archive", a.mime)
            assertEquals("hello apk", File(a.path).readText())
            // what the watch saw is a step of its own
            val w = msgs.single { it.role == "tool" && it.toolName == "watch_event" }
            assertTrue(w.content.contains("BUILD DONE")); assertTrue(w.toolArgs!!.contains("the build"))
            assertEquals("The build is done.", msgs.last { it.role == "assistant" && it.toolCalls == null }.content)
            app.extras.setWindowMode(false)
        } finally { s.shutdown() }
    }
}
