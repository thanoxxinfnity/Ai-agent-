package com.aura.agent

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.DriveAuth
import com.aura.agent.agent.FileStores
import com.aura.agent.agent.FreeHost
import com.aura.agent.agent.S3Sign
import com.aura.agent.agent.ThinkMode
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
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files
import java.util.Date
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

/** The sandbox side for real: exec_server.py puts files into GitHub, Drive, S3-style storage and free hosts (fake ones). */
class FileStoreServerTest {
    private fun has(cmd: String) = runCatching { ProcessBuilder(cmd, "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false)

    @Test fun the_sandbox_uploads_to_each_place_and_falls_back_to_the_phone() {
        Assume.assumeTrue(has("python3"))
        val dir = Files.createTempDirectory("store").toFile()
        try {
            File("src/main/assets/cloud/exec_server.py").copyTo(File(dir, "exec_server.py"))
            val script = File(javaClass.classLoader!!.getResource("file_store_check.py")!!.toURI())
            val p = ProcessBuilder("python3", script.absolutePath, dir.absolutePath).directory(dir).start()
            val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
            assertTrue(p.waitFor(120, TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
            val o = Json.parseToJsonElement(out.trim().lines().last()).jsonObject
            assertTrue(o["ok"]!!.jsonPrimitive.boolean)
            assertEquals("github", o["res"]!!.jsonObject["github"]!!.jsonObject["where"]!!.jsonPrimitive.content)
        } finally { dir.deleteRecursively() }
    }
}

/** The phone side: signed storage links, the Drive sign-in, free hosts, downloads of files kept outside the phone. */
@RunWith(AndroidJUnit4::class)
class FileStoreTest {
    private val app get() = ApplicationProvider.getApplicationContext<App>()

    @Test fun storage_links_are_signed_the_way_s3_checks_them() {
        // AWS's own published example of a signed link
        val url = S3Sign.presignRaw("https", "examplebucket.s3.amazonaws.com", "/test.txt", "GET", "AKIAIOSFODNN7EXAMPLE",
            "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY", "us-east-1", "20130524T000000Z", 86400)
        assertEquals("https://examplebucket.s3.amazonaws.com/test.txt?X-Amz-Algorithm=AWS4-HMAC-SHA256&X-Amz-Credential=AKIAIOSFODNN7EXAMPLE%2F20130524%2Fus-east-1%2Fs3%2Faws4_request" +
            "&X-Amz-Date=20130524T000000Z&X-Amz-Expires=86400&X-Amz-SignedHeaders=host&X-Amz-Signature=aeeed9bbccd4d02ee5c0109b86d86835f995330da4c265957d157751f604d404", url)
        // path style with a port, and a key that needs encoding
        val c = FileStoreConfig(kind = "s3", s3Endpoint = "http://127.0.0.1:9000/", s3Bucket = "my files", s3Access = "AK", s3Secret = "SK")
        val u = S3Sign.presign(c, "GET", "aura/2026-12/a b.apk", 60, Date(0))
        assertTrue(u, u.startsWith("http://127.0.0.1:9000/my%20files/aura/2026-12/a%20b.apk?X-Amz-Algorithm=AWS4-HMAC-SHA256&X-Amz-Credential=AK%2F19700101%2Fauto%2Fs3%2Faws4_request&X-Amz-Date=19700101T000000Z"))
    }

    @Test fun the_sandbox_is_told_where_files_go_only_when_that_place_is_ready() {
        val e = app.extras
        e.setFileStore(FileStoreConfig()); assertNull("the phone, as before", FileStores.forSandbox(app))
        e.setFileStore(FileStoreConfig(kind = "github", repo = " https://github.com/u/my-files/ ", repoPublic = true))
        assertEquals("u/my-files", e.fileStore.value.repo)
        assertEquals(buildJsonObject { put("kind", "github"); put("repo", "u/my-files"); put("public", true) }, FileStores.forSandbox(app))
        e.setFileStore(FileStoreConfig(kind = "drive", driveClientId = "cid", driveSecret = "sec"))
        assertNull("Drive without a sign-in: still the phone", FileStores.forSandbox(app))
        e.updateFileStore { it.copy(driveRefresh = "rt", driveFolder = "F") }
        assertEquals("rt", FileStores.forSandbox(app)!!["refresh_token"]!!.jsonPrimitive.content)
        e.setFileStore(FileStoreConfig(kind = "s3", s3Endpoint = "e", s3Bucket = "b", s3Access = "a", s3Secret = "s"))
        assertEquals("auto", FileStores.forSandbox(app)!!["region"]!!.jsonPrimitive.content)
        e.setFileStore(FileStoreConfig(kind = "host")); assertEquals(buildJsonObject { put("kind", "host") }, FileStores.forSandbox(app))
        e.setFileStore(FileStoreConfig(kind = "nonsense")); assertEquals("phone", e.fileStore.value.kind)
    }

    @Test fun drive_sign_in_with_a_code_then_files_come_back_from_drive() {
        val tokens = CopyOnWriteArrayList<Map<String, String>>()
        var polls = 0
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val p = r.path.orEmpty()
                val form = r.body.readUtf8().split('&').filter { '=' in it }.associate { java.net.URLDecoder.decode(it.substringBefore('='), "UTF-8") to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }
                return when {
                    p == "/device/code" -> if (form["scope"] == DriveAuth.SCOPE && form["client_id"] == "cid") json("""{"device_code":"DC","user_code":"ABCD-EFGH","verification_url":"https://www.google.com/device","interval":1,"expires_in":60}""")
                        else json("""{"error":"invalid_client"}""", 401)
                    p == "/token" -> { tokens += form
                        when (form["grant_type"]) {
                            DriveAuth.DEVICE_GRANT -> if (++polls < 2) json("""{"error":"authorization_pending"}""", 428) else json("""{"access_token":"AT","refresh_token":"RT","expires_in":3599}""")
                            "refresh_token" -> if (form["refresh_token"] == "RT") json("""{"access_token":"AT2","expires_in":3599}""") else json("""{"error":"invalid_grant"}""", 400)
                            else -> json("{}", 400)
                        } }
                    p == "/drive/v3/files?fields=id" && r.getHeader("Authorization") == "Bearer AT2" -> json("""{"id":"FOLDER1"}""")
                    p == "/drive/v3/about?fields=user" -> json("""{"user":{"emailAddress":"me@example.com"}}""")
                    p == "/drive/v3/files/F1?alt=media" && r.getHeader("Authorization") == "Bearer AT2" -> MockResponse().setBody("drive bytes")
                    else -> json("{}", 404)
                }
            }
        }
        s.start()
        val old = DriveAuth.oauth to DriveAuth.api
        try {
            DriveAuth.oauth = s.url("").toString().trimEnd('/'); DriveAuth.api = DriveAuth.oauth
            val err = runCatching { runBlocking { DriveAuth.begin("wrong") } }.exceptionOrNull()!!.message!!
            assertTrue(err, err.contains("does not know this client ID"))
            val code = runBlocking { DriveAuth.begin("cid") }
            assertEquals("ABCD-EFGH", code.user); assertEquals("https://www.google.com/device", code.url)
            val refresh = runBlocking { DriveAuth.await("cid", "sec", code) { 10L } }
            assertEquals("RT", refresh); assertEquals(2, polls)
            assertEquals("sec", tokens.first()["client_secret"]); assertEquals("DC", tokens.first()["device_code"])
            val ready = runBlocking { DriveAuth.setup(FileStoreConfig(kind = "drive", driveClientId = "cid", driveSecret = "sec", driveRefresh = "RT")) }
            assertEquals("FOLDER1", ready.driveFolder); assertEquals("me@example.com", ready.driveEmail)
            app.extras.setFileStore(ready)
            val a = Attachment("report.pdf", "application/pdf", 11, "", "file", url = "https://drive.google.com/file/d/F1/view", where = "drive", ref = "F1")
            assertTrue(a.remoteOnly)
            val f = runBlocking { FileStores.download(app, a, FileStores.cacheFile(app, a)) }
            assertEquals("drive bytes", f.readText())
            assertEquals("the access token is reused, not asked for again", 1, tokens.count { it["grant_type"] == "refresh_token" })
        } finally { DriveAuth.oauth = old.first; DriveAuth.api = old.second; s.shutdown(); app.extras.setFileStore(FileStoreConfig()) }
    }

    @Test fun a_free_host_that_refuses_is_skipped_and_files_download_from_each_place() {
        val seen = CopyOnWriteArrayList<String>()
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val p = r.path.orEmpty(); val body = r.body.readUtf8()
                seen += "${r.method} ${p.substringBefore('?')} ${r.getHeader("Authorization").orEmpty()} ${r.getHeader("Accept").orEmpty()}"
                return when {
                    p == "/catbox" -> MockResponse().setResponseCode(412).setBody("Invalid uploader")
                    p == "/tempsh" -> if ("hello zip" in body && "name=\"file\"; filename=\"app.zip\"" in body) MockResponse().setBody("https://temp.sh/abc/app.zip\n") else json("{}", 400)
                    p == "/asset/9" -> MockResponse().setBody("from github")
                    p.startsWith("/bucket/aura/x.apk?X-Amz-Algorithm=AWS4-HMAC-SHA256") && "X-Amz-Signature=" in p -> MockResponse().setBody("from storage")
                    p == "/t/app.zip" && r.method == "POST" -> MockResponse().setBody("from temp.sh")
                    else -> json("{}", 404)
                }
            }
        }
        s.start()
        val old = Triple(FreeHost.catbox, FreeHost.tempsh, FreeHost.gofile)
        try {
            FreeHost.catbox = s.url("/catbox").toString(); FreeHost.tempsh = s.url("/tempsh").toString(); FreeHost.gofile = s.url("/gofile").toString()
            val zip = File(app.filesDir, "generated/app.zip").apply { parentFile!!.mkdirs(); writeText("hello zip") }
            val up = runBlocking { FreeHost.upload(zip, "application/zip") }
            assertEquals("https://temp.sh/abc/app.zip", up.url); assertEquals("post", up.ref)
            assertEquals(listOf("/catbox", "/tempsh"), seen.map { it.split(' ')[1] })
            seen.clear()

            app.store.setGithub("ghs_TOKEN", "u")
            val gh = Attachment("a.apk", "application/vnd.android.package-archive", 1, "", "file", url = "https://github.com/u/aura-files/releases/download/x/a.apk", where = "github", ref = s.url("/asset/9").toString())
            assertEquals("from github", runBlocking { FileStores.download(app, gh, File(app.cacheDir, "g")) }.readText())
            assertTrue(seen.last(), seen.last().contains("Bearer ghs_TOKEN application/octet-stream"))
            app.extras.setFileStore(FileStoreConfig(kind = "s3", s3Endpoint = s.url("/").toString(), s3Bucket = "bucket", s3Access = "AK", s3Secret = "SK"))
            val s3 = Attachment("x.apk", "application/vnd.android.package-archive", 1, "", "file", url = "x", where = "s3", ref = "aura/x.apk")
            assertEquals("from storage", runBlocking { FileStores.download(app, s3, File(app.cacheDir, "s")) }.readText())
            val t = Attachment("app.zip", "application/zip", 1, "", "file", url = s.url("/t/app.zip").toString(), where = "host", ref = "post")
            assertEquals("from temp.sh", runBlocking { FileStores.download(app, t, File(app.cacheDir, "t")) }.readText())
            val page = Attachment("app.zip", "application/zip", 1, "", "file", url = "https://gofile.io/d/x", where = "host", ref = "page")
            assertTrue(runCatching { runBlocking { FileStores.download(app, page, File(app.cacheDir, "p")) } }.exceptionOrNull()!!.message!!.contains("Open link"))
            assertEquals("Kept in GitHub", FileStores.keptIn(gh))
        } finally {
            FreeHost.catbox = old.first; FreeHost.tempsh = old.second; FreeHost.gofile = old.third
            s.shutdown(); app.extras.setFileStore(FileStoreConfig()); app.store.setGithub("", "")
        }
    }

    @Test fun a_file_kept_in_github_is_a_link_card_and_one_the_sandbox_could_not_upload_goes_up_from_the_phone() {
        val starts = CopyOnWriteArrayList<String>()
        val hostHits = CopyOnWriteArrayList<String>()
        val events = """{"events":[
            {"i":0,"t":"tool","id":"c1","name":"send_file","args":"{\"path\":\"out/app.apk\"}"},
            {"i":1,"t":"result","id":"c1","d":"Sent MyApp.apk (9 MB) to the user's chat: it is kept in GitHub","err":false,"file":{"name":"MyApp.apk","size":9437184,"where":"github","url":"https://github.com/u/aura-files/releases/download/files-2026-12/1-MyApp.apk","ref":"https://api.github.com/repos/u/aura-files/releases/assets/9","label":"GitHub (u/aura-files)"}},
            {"i":2,"t":"tool","id":"c2","name":"send_file","args":"{\"path\":\"out/big.zip\"}"},
            {"i":3,"t":"result","id":"c2","d":"Sent big.zip","err":false,"file":{"path":"/h/.aura-sent/x-2-big.zip","name":"big.zip","size":9,"store_failed":"host","reason":"blocked"}},
            {"i":4,"t":"text","d":"Here they are."}],"done":true,"next":5,"live":""}"""
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val p = r.path.orEmpty()
                return when {
                    p == "/health" -> json("{\"ok\":true,\"version\":\"999\",\"busy\":0}")
                    p == "/agent/start" -> { starts += r.body.readUtf8(); json("{\"task\":\"t1\"}") }
                    p.startsWith("/agent/events") -> json(events)
                    p.startsWith("/file?path=" + java.net.URLEncoder.encode("/h/.aura-sent/x-2-big.zip", "UTF-8")) -> MockResponse().setBody("hello zip")
                    p == "/catbox" -> { hostHits += r.body.readUtf8(); MockResponse().setBody("https://files.catbox.moe/abc.zip") }
                    else -> json("{}", 404)
                }
            }
        }
        s.start()
        val old = FreeHost.catbox
        try {
            FreeHost.catbox = s.url("/catbox").toString()
            app.store.setSupabase("", "", false)
            app.store.upsertProvider(Provider("p", "T", s.url("/v1").toString(), "sk-1", models = listOf("m"), defaultModel = "m"))
            app.store.select("p", "m")
            app.store.setGithub("ghs_T", "u")
            app.extras.setSandboxUrl(s.url("/").toString().trimEnd('/'))
            app.extras.setWindowMode(true)
            app.extras.setFileStore(FileStoreConfig(kind = "host"))
            app.window.online = { true }; app.window.schedule = {}
            val dao = app.db.dao(); val id = Ids.id()
            runBlocking {
                dao.upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now()))
                dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "send me the files", Ids.now()))
                app.window.submit(id)
                app.window.poll(id)
            }
            assertEquals("the sandbox is told where files go", "host", Json.parseToJsonElement(starts.single()).jsonObject["store"]!!.jsonObject["kind"]!!.jsonPrimitive.content)
            val cards = runBlocking { dao.messagesOnce(id) }.filter { it.role == "tool" && it.toolName == "send_file" }.map { Attachments.parse(it.attachments).single() }
            val apk = cards[0]
            assertTrue("only a link on the phone", apk.remoteOnly); assertEquals("", apk.path)
            assertEquals("github", apk.where); assertEquals("GitHub (u/aura-files)", apk.label); assertEquals(9437184L, apk.size)
            assertEquals("application/vnd.android.package-archive", apk.mime)
            assertFalse(File(app.filesDir, "generated/MyApp.apk").exists())
            val zip = cards[1]
            assertEquals("the phone put it on the free host itself", "https://files.catbox.moe/abc.zip", zip.url)
            assertTrue(hostHits.single().contains("hello zip")); assertTrue(zip.remoteOnly)
            assertFalse("and kept no copy", File(app.filesDir, "generated/big.zip").exists())
        } finally {
            FreeHost.catbox = old; s.shutdown(); app.extras.setWindowMode(false); app.extras.setFileStore(FileStoreConfig()); app.store.setGithub("", "")
        }
    }
}

/** Settings > Files Zauric sends, the link card in the chat, whole pictures, and the model chip showing the model's own name. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FileStoreUiTest : UiBase() {
    private fun settle() { repeat(20) { rule.mainClock.advanceTimeBy(100); org.robolectric.shadows.ShadowLooper.idleMainLooper() } }
    private fun textOf(tag: String) = (rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
        ?: rule.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text) ?: emptyList()).joinToString("")

    @Test fun settings_offer_each_place_and_drive_shows_how_to_get_its_keys() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        val ex = vm().extras
        ex.setFileStore(FileStoreConfig())
        rule.runOnUiThread { vm().go(Route.Settings) }; rule.waitForIdle()
        rule.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("files-store-drive")); rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTag("files-phone-note", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithTag("files-store-drive").performClick(); rule.waitForIdle()
        assertEquals("drive", ex.fileStore.value.kind)
        rule.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("files-drive-help")); rule.waitForIdle()
        assertTrue(textOf("files-drive-why").contains("A Drive API key alone cannot save files"))
        for (i in 1..4) rule.onNodeWithTag("files-drive-step-$i", useUnmergedTree = true).assertExists()
        assertTrue(textOf("files-drive-step-4").contains("TVs and Limited Input devices"))
        rule.onNodeWithTag("files-drive-help").assertExists()
        rule.onNodeWithTag("files-drive-signin").assertIsNotEnabled()
        rule.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("files-store-s3")); rule.waitForIdle()
        rule.onNodeWithTag("files-store-s3").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("files-s3-save")); rule.waitForIdle()
        rule.onNodeWithTag("files-s3-r2").assertExists(); rule.onNodeWithTag("files-s3-secret").assertExists()
        rule.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("files-store-host")); rule.waitForIdle()
        rule.onNodeWithTag("files-store-host").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("files-host-note")); rule.waitForIdle()
        assertTrue(textOf("files-host-note").contains("Anyone who has the link can download"))
        rule.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("files-store-github")); rule.waitForIdle()
        rule.onNodeWithTag("files-store-github").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("files-github-note")); rule.waitForIdle()
        assertTrue(textOf("files-github-note").contains("release download"))
        screenAll("build/files-settings.png")
        ex.setFileStore(FileStoreConfig())
    }

    @Test fun link_cards_whole_pictures_and_the_model_name_on_the_chip() {
        rule.mainClock.autoAdvance = false
        settle()
        rule.onNodeWithText("Skip for now").performClick(); settle()
        val app = rule.activity.application as App
        // a long model id behind a provider path, with a team and an effort on: the model's own name still shows
        app.store.upsertProvider(Provider("pp", "Some Provider", "https://example.com/v1", "k", models = listOf("accounts/fireworks/models/glm-4p6"), defaultModel = "accounts/fireworks/models/glm-4p6"))
        app.store.select("pp", "accounts/fireworks/models/glm-4p6")
        app.store.setThinkMode(ThinkMode.HIGH)
        vm().extras.setActiveTeam(com.aura.agent.agent.Teams.AUTO)
        // a wide picture (a toolbar) and a file kept in GitHub
        val wide = File(app.filesDir, "generated/toolbar.png").apply {
            parentFile!!.mkdirs()
            val b = android.graphics.Bitmap.createBitmap(1200, 200, android.graphics.Bitmap.Config.ARGB_8888); android.graphics.Canvas(b).drawColor(android.graphics.Color.rgb(40, 120, 200))
            outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        val dao = app.db.dao(); val id = Ids.id(); var t = Ids.now()
        runBlocking {
            dao.upsertChat(ChatEntity(id, "Files", t, t))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "send me the screenshot and the apk", ++t))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "tool", "Sent toolbar.png", ++t, toolName = "send_file", toolArgs = "{}", toolCallId = "c1",
                attachments = Attachments.toJson(listOf(Attachment("toolbar.png", "image/png", wide.length(), wide.path, "image")))))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "tool", "Sent MyApp.apk", ++t, toolName = "send_file", toolArgs = "{}", toolCallId = "c2",
                attachments = Attachments.toJson(listOf(Attachment("MyApp.apk", "application/vnd.android.package-archive", 9437184, "", "file",
                    url = "https://github.com/u/aura-files/releases/download/files-2026-12/1-MyApp.apk", where = "github", ref = "https://api.github.com/x", label = "GitHub (u/aura-files)")))))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "assistant", "Here they are.", ++t))
        }
        rule.runOnUiThread { vm().openChat(id) }
        settle(); Thread.sleep(600); settle()
        val label = textOf("model-label")
        assertEquals("only the model's own name, then the effort", "glm-4p6 · High", label)
        val chip = rule.onNodeWithTag("model-label", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue("the name has room: ${chip.size}", chip.size.width > 60 * 3)
        rule.onNodeWithTag("team-chip").assertExists()
        assertEquals("Kept in GitHub (u/aura-files)", textOf("file-where"))
        rule.onNodeWithTag("file-open-link").assertExists()
        val img = rule.onNodeWithTag("chat-image", useUnmergedTree = true).fetchSemanticsNode().size
        assertTrue("the wide picture is shown whole, wide: $img", img.width > img.height * 4)
        var bmp: android.graphics.Bitmap? = null
        rule.runOnUiThread { val v = rule.activity.window.decorView; bmp = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888).also { v.draw(android.graphics.Canvas(it)) } }
        File("build/files-chat.png").outputStream().use { bmp!!.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        vm().extras.setActiveTeam(""); app.store.setThinkMode(ThinkMode.DEFAULT)
    }
}
