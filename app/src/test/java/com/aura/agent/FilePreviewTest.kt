package com.aura.agent

import android.net.Uri
import androidx.compose.ui.test.*
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.*
import com.aura.agent.ui.Viewer3D
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Office files made by real tools (python-docx, openpyxl, python-pptx, LibreOffice), read the way the preview reads them. */
class OfficeTextTest {
    private fun res(name: String) = File(javaClass.classLoader!!.getResource("office/$name")!!.toURI())

    @Test fun a_word_document_and_its_opendocument_copy_give_their_text() {
        for (f in listOf("plan.docx", "plan.odt")) {
            val t = OfficeText.read(res(f)).text
            assertTrue("$f: $t", t.contains("Launch plan")); assertTrue("$f run joined: $t", t.contains("Ship the viewer this week & test it."))
            assertTrue("$f tab: $t", t.contains("Second line\twith a tab")); assertTrue("$f table: $t", t.contains("Asha") && t.contains("92"))
            assertTrue("$f: a table row is one line: $t", t.contains("Name\tScore\nAsha\t92"))
        }
    }

    @Test fun a_presentation_gives_its_slides_in_order() {
        val t = OfficeText.read(res("deck.pptx")).text
        assertTrue(t, t.indexOf("Slide 1") < t.indexOf("Hello deck") && t.indexOf("Hello deck") < t.indexOf("Slide 2") && t.contains("First point") && t.contains("Numbers: 1 < 2"))
        val o = OfficeText.read(res("deck.odp")).text
        assertTrue(o, o.contains("Hello deck") && o.indexOf("Hello deck") < o.indexOf("Second slide") && o.contains("Numbers: 1 < 2"))
    }

    @Test fun a_spreadsheet_keeps_its_sheets_rows_and_columns_where_they_are() {
        for (f in listOf("budget.xlsx", "budget.ods")) {
            val d = OfficeText.read(res(f))
            assertEquals(f, listOf("Budget", "Notes"), d.sheets.map { it.name })
            val rows = d.sheets[0].rows
            assertEquals(f, listOf("Item", "Cost", "Paid"), rows[0])
            assertEquals(f, "Domain", rows[1][0]); assertEquals(f, "12.5", rows[1][1]); assertEquals(f, "TRUE", rows[1][2].uppercase())
            assertTrue("$f: the empty row 4 stays empty, so E5 is on row 5: $rows", rows[3].all { it.isBlank() })
            assertEquals(f, "far cell", rows[4][4]); assertEquals(f, "R&D <x>", rows[5][0])
            assertEquals(f, "Second sheet", d.sheets[1].rows[0][0])
            assertFalse(f, d.cut)
        }
    }

    @Test fun files_that_are_not_office_files_are_refused_not_shown_as_garbage() {
        val dir = createTempDir("office")
        val junk = File(dir, "x.docx").apply { writeBytes(ByteArray(300) { it.toByte() }) }
        assertTrue(runCatching { OfficeText.read(junk) }.isFailure)
        val zip = File(dir, "y.docx").also { f -> ZipOutputStream(f.outputStream()).use { z -> z.putNextEntry(ZipEntry("hello.txt")); z.write("hi".toByteArray()); z.closeEntry() } }
        assertTrue(runCatching { OfficeText.read(zip) }.isFailure)
        dir.deleteRecursively()
    }
}

class ArchiveListTest {
    private fun tarHeader(name: String, size: Long, type: Char, prefix: String = ""): ByteArray {
        val h = ByteArray(512)
        fun put(off: Int, s: String) { s.toByteArray().copyInto(h, off) }
        put(0, name.take(100)); put(100, "0000644\u0000"); put(108, "0000000\u0000"); put(116, "0000000\u0000")
        put(124, String.format("%011o", size) + "\u0000"); put(136, "00000000000\u0000")
        for (i in 148 until 156) h[i] = ' '.code.toByte()
        h[156] = type.code.toByte(); put(257, "ustar\u0000"); put(263, "00"); put(345, prefix)
        put(148, String.format("%06o", h.sumOf { it.toInt() and 0xff }) + "\u0000 ")
        return h
    }
    private fun ByteArrayOutputStream.entry(name: String, data: ByteArray, type: Char = '0', prefix: String = "") {
        write(tarHeader(name, data.size.toLong(), type, prefix)); write(data); write(ByteArray(((data.size + 511) / 512 * 512) - data.size))
    }

    @Test fun a_zip_lists_its_files_and_folders() {
        val f = File.createTempFile("pack", ".zip")
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("assets/")); z.closeEntry()
            z.putNextEntry(ZipEntry("assets/a.txt")); z.write("hello".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("b.bin")); z.write(ByteArray(1000)); z.closeEntry()
        }
        val l = ArchiveList.read(f, "pack.zip")
        assertEquals(3, l.total); assertEquals(1005L, l.bytes)
        assertEquals(listOf("assets/", "assets/a.txt", "b.bin"), l.entries.map { it.name }); assertTrue(l.entries[0].dir); assertFalse(l.entries[1].dir)
        f.delete()
    }

    @Test fun a_tar_gz_lists_long_names_prefixed_names_and_skips_extended_headers() {
        val long = "src/" + "deep/".repeat(30) + "Main.kt"
        val tar = ByteArrayOutputStream().apply {
            entry("src/", ByteArray(0), '5')
            entry("././@LongLink", (long + "\u0000").toByteArray(), 'L'); entry(long.take(100), "fun main() {}".toByteArray())
            entry("PaxHeaders/x", "30 mtime=1700000000.123456789\n".toByteArray(), 'x'); entry("readme.txt", "read me".toByteArray())
            entry("file.txt", "abc".toByteArray(), prefix = "very/long/prefix")
            write(ByteArray(1024))
        }.toByteArray()
        val f = File.createTempFile("pack", ".tar.gz").apply { GZIPOutputStream(outputStream()).use { it.write(tar) } }
        val l = ArchiveList.read(f, "pack.tar.gz")
        assertEquals(listOf("src/", long, "readme.txt", "very/long/prefix/file.txt"), l.entries.map { it.name })
        assertEquals(4, l.total); assertEquals(13L + 7 + 3, l.bytes); assertTrue(l.entries[0].dir)
        val plain = File.createTempFile("pack", ".tar").apply { writeBytes(tar) }
        assertEquals(4, ArchiveList.read(plain, "pack.tar").total)
        f.delete(); plain.delete()
    }

    @Test fun a_damaged_archive_is_an_error() {
        val f = File.createTempFile("bad", ".zip").apply { writeBytes(byteArrayOf(80, 75, 3, 4, 1, 2)) }
        assertTrue(runCatching { ArchiveList.read(f, "bad.zip") }.isFailure)
        f.delete()
    }
}

/** The 3D viewer's files and the model are served to its WebView by the app; nothing else is. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class Viewer3DServeTest {
    private val assets = ApplicationProvider.getApplicationContext<android.content.Context>().assets
    private fun get(model: File, url: String) = Viewer3D.respond(assets, model, Uri.parse(url))
    private val base = "https://${Viewer3D.HOST}"

    @Test fun the_viewer_page_scripts_and_decoder_come_from_the_app() {
        val m = File.createTempFile("model", ".glb")
        get(m, "$base/assets/viewer3d/index.html").let { assertEquals(200, it.status); assertEquals("text/html", it.mime); assertTrue(it.body!!.readBytes().decodeToString().contains("viewer.js")) }
        get(m, "$base/assets/viewer3d/viewer.js").let { assertEquals(200, it.status); assertEquals("text/javascript", it.mime); assertTrue(it.body!!.readBytes().size > 100_000) }
        get(m, "$base/assets/viewer3d/draco/draco_decoder.wasm").let { assertEquals(200, it.status); assertEquals("application/wasm", it.mime) }
        get(m, "$base/assets/viewer3d/THIRD_PARTY.txt").let { assertEquals(200, it.status); assertTrue(it.body!!.readBytes().decodeToString().contains("MIT")) }
        // nothing else in the app's assets, and no way out of the viewer's folder
        assertEquals(404, get(m, "$base/assets/viewer3d/../cloud/exec_server.py").status)
        assertEquals(404, get(m, "$base/assets/cloud/exec_server.py").status)
        assertEquals(404, get(m, "$base/assets/viewer3d/missing.js").status)
        m.delete()
    }

    @Test fun the_model_and_its_own_files_are_served_and_nothing_outside_its_folder() {
        val root = createTempDir("v3d"); val dir = File(root, "generated").apply { mkdirs() }
        val gltf = File(dir, "ship.gltf").apply { writeText("""{"buffers":[{"uri":"ship.bin"}]}""") }
        File(dir, "ship.bin").writeBytes(ByteArray(36) { 1 }); File(root, "secret.txt").writeText("private")
        get(gltf, "$base/model/ship.gltf").let { assertEquals(200, it.status); assertTrue(it.body!!.readBytes().decodeToString().contains("ship.bin")) }
        get(gltf, "$base/model/ship.bin").let { assertEquals(200, it.status); assertEquals(36, it.body!!.readBytes().size) }
        for (bad in listOf("$base/model/../secret.txt", "$base/model/%2E%2E/secret.txt", "$base/model/..%2Fsecret.txt", "$base/model/missing.bin", "$base/model/"))
            assertEquals(bad, 404, get(gltf, bad).status)
        // only the app's own made-up address answers: the internet and plain http get nothing
        assertEquals(403, get(gltf, "https://example.com/model/ship.gltf").status)
        assertEquals(403, get(gltf, "http://${Viewer3D.HOST}/model/ship.gltf").status)
        root.deleteRecursively()
    }

    @Test fun the_page_address_names_the_model_its_type_and_the_theme() {
        val u = Uri.parse(Viewer3D.url(File("/data/x/generated/my ship (2).glb"), 0xFF1A1A1A.toInt(), 0xFFE8E6E3.toInt()))
        assertEquals(Viewer3D.HOST, u.host); assertEquals("/assets/viewer3d/index.html", u.path)
        assertEquals("/model/my ship (2).glb", u.getQueryParameter("model")); assertEquals("glb", u.getQueryParameter("ext"))
        assertEquals("1a1a1a", u.getQueryParameter("bg")); assertEquals("e8e6e3", u.getQueryParameter("fg"))
        // the copy on the phone may have another name; the file's own name picks the loader
        assertEquals("fbx", Uri.parse(Viewer3D.url(File("/x/download-1"), 0, 0, "rig.FBX")).getQueryParameter("ext"))
    }
}

/** Every file card opens a preview; what the app can show is shown, the rest says so plainly. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FilePreviewKindsUiTest : UiBase() {
    private fun seed(id: String, name: String, mime: String, bytes: ByteArray) {
        val app = rule.activity.application as App
        val f = File(app.filesDir, "generated/$name").apply { parentFile!!.mkdirs(); writeBytes(bytes) }
        val att = Attachment(f.name, mime, f.length(), f.absolutePath, "file")
        runBlocking {
            val dao = app.db.dao(); dao.upsertChat(ChatEntity(id, "Chat $id", Ids.now(), Ids.now(), titled = true))
            dao.upsertMessage(MessageEntity("u$id", id, "user", "give me $name", Ids.now()))
            dao.upsertMessage(MessageEntity("t$id", id, "tool", "Gave the user $name", Ids.now(), toolCallId = "c$id", toolName = "send_file", toolArgs = "{}", attachments = Attachments.toJson(listOf(att))))
        }
        rule.runOnUiThread { vm().openChat(id) }; rule.waitForIdle()
        assertTrue(text(name))
    }
    private fun tap(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle() }
    private fun has(tag: String): Boolean {
        val end = System.currentTimeMillis() + 3000
        while (true) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper(); rule.waitForIdle()
            if (rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()) return true
            if (System.currentTimeMillis() > end) return false
            Thread.sleep(50)
        }
    }
    private fun res(name: String) = File(javaClass.classLoader!!.getResource(name)!!.toURI()).readBytes()
    private fun dump(): String { val roots = rule.onAllNodes(isRoot()); return (0 until roots.fetchSemanticsNodes().size).joinToString("\n") { roots[it].printToString(maxDepth = 30) } }

    @Test fun models_pages_archives_office_files_and_unknown_files_each_get_the_right_preview() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        // a 3D model opens in the 3D viewer
        seed("m1", "ship.glb", "model/gltf-binary", res("viewer3d_cube_draco.glb"))
        tap("file-preview"); assertTrue(text("3D model (glTF)")); assertTrue("the 3D viewer", has("file-preview-3d")); assertTrue("Open with", has("file-preview-open-with")); tap("file-preview-close")
        // a web page is drawn, and its code is a tap away
        seed("h1", "page.html", "text/html", "<html><body><h1>Hello page</h1></body></html>".toByteArray())
        tap("file-preview"); assertTrue(text("Web page (HTML)")); assertTrue("the page", has("file-preview-page"))
        tap("file-preview-mode"); assertTrue("the code", text("<h1>Hello page</h1>")); tap("file-preview-close")
        // an archive lists what is inside
        val zip = ByteArrayOutputStream().also { b -> ZipOutputStream(b).use { z -> z.putNextEntry(ZipEntry("docs/readme.txt")); z.write("hi".toByteArray()); z.closeEntry() } }.toByteArray()
        seed("z1", "bundle.zip", "application/zip", zip)
        tap("file-preview"); assertTrue(has("file-preview-archive")); assertTrue(text("docs/readme.txt")); assertTrue(text("1 item")); tap("file-preview-close")
        // a Word file shows its text, a spreadsheet its cells
        seed("d1", "plan.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", res("office/plan.docx"))
        tap("file-preview"); assertTrue(text("Word document (DOCX)")); assertTrue(text("Launch plan")); assertTrue(text("Text only")); tap("file-preview-close")
        seed("x1", "budget.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", res("office/budget.xlsx"))
        tap("file-preview"); assertTrue(dump(), has("file-preview-sheet")); assertTrue(dump(), text("Domain"))
        // rows are laid out as they scroll into view; E5 is on row 5 (a header row comes first)
        rule.onNodeWithTag("sheet-rows").performScrollToIndex(5); assertTrue(dump(), text("far cell"))
        tap("sheet-tab-1"); assertTrue(text("Second sheet")); tap("file-preview-close")
        // a type the app can't show says so, with what it is, what to do, and another app to open it
        seed("r1", "photos.rar", "application/vnd.rar", ByteArray(64) { 7 })
        tap("file-preview"); assertTrue(text("This file can't be previewed")); assertTrue(text("RAR archive")); assertTrue(text("unpack")); assertTrue(has("file-open-with"))
        tap("file-preview-close")
        seed("b1", "scene.blend", "application/octet-stream", ByteArray(64) { 3 })
        tap("file-preview"); assertTrue(text("This file can't be previewed")); assertTrue(text("Blender file")); assertTrue(text("Export it from Blender as GLB")); tap("file-preview-close")
        // a damaged file of a known type says what went wrong
        seed("p1", "broken.pdf", "application/pdf", "not a pdf".toByteArray())
        tap("file-preview"); assertTrue(text("This file can't be previewed")); assertTrue(text("PDF could not be opened")); tap("file-preview-close")
    }
}

/**
 * The real viewer in a real browser (Chromium through Playwright, when this machine has it): every test model loads and is drawn,
 * Draco-compressed geometry included, animations are found, the wireframe switch works and a damaged file gets a plain message.
 */
class Viewer3DBrowserTest {
    @Test fun every_model_type_loads_and_is_drawn() {
        assumeTrue("node with playwright", runCatching {
            ProcessBuilder("node", "-e", "require('playwright')").redirectErrorStream(true).start().let { it.waitFor(60, TimeUnit.SECONDS) && it.exitValue() == 0 }
        }.getOrDefault(false))
        val work = createTempDir("viewer3d"); val models = File(work, "models").apply { mkdirs() }
        val res = File(javaClass.classLoader!!.getResource("viewer3d_check.js")!!.toURI()).parentFile
        File(res, "viewer3d_check.js").copyTo(File(work, "check.js")); File(res, "viewer3d_models.py").copyTo(File(work, "models.py"))
        File(res, "viewer3d_cube_draco.glb").copyTo(File(models, "cube_draco.glb"))
        val gen = ProcessBuilder("python3", File(work, "models.py").path, models.path).directory(work).redirectErrorStream(true).start()
        assertTrue(gen.waitFor(60, TimeUnit.SECONDS)); assertEquals(gen.inputStream.bufferedReader().readText(), 0, gen.exitValue())
        val assets = File("src/main/assets/viewer3d").absoluteFile
        assertTrue(assets.path, File(assets, "viewer.js").isFile)
        val p = ProcessBuilder("node", File(work, "check.js").path, assets.path, models.path).directory(work).start()
        val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
        assertTrue("timed out", p.waitFor(240, TimeUnit.SECONDS)); assertEquals(err, 0, p.exitValue())
        // org.json is only a stub outside Android, so the result is read with kotlinx.serialization
        val r = Json.parseToJsonElement(out.trim().lines().last()).jsonObject
        fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
        for (m in listOf("cube.glb", "cube_draco.glb", "cube.gltf", "cube.obj", "cube.stl", "cube_ascii.stl", "cube.ply", "cube.dae", "cube.3mf")) {
            val o = r.getValue(m).jsonObject
            assertEquals("$m: $o", "ready", o.str("status")); assertTrue("$m is drawn: $o", o.getValue("lit").jsonPrimitive.double > 0.3)
            assertTrue("$m has its triangles: $o", o.str("text").contains("12 triangles"))
        }
        for (m in listOf("cloud.ply", "cloud.xyz")) { val o = r.getValue(m).jsonObject; assertEquals("$m: $o", "ready", o.str("status")); assertTrue("$m: $o", o.str("text").contains("100 points")) }
        assertTrue("animation found: ${r["cube.glb"]}", r.getValue("cube.glb").jsonObject.str("text").contains("1 animation"))
        r.getValue("broken.glb").jsonObject.let { assertEquals("$it", "error", it.str("status")); assertTrue("$it", it.str("error").contains("could not be opened")) }
        assertTrue("wireframe switch", r.getValue("wireframe").jsonPrimitive.boolean)
        work.deleteRecursively()
    }
}
