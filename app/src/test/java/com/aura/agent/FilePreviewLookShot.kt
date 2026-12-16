package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renders the file preview for several kinds of file and saves pictures (build/preview-*.png) so the look can be checked by eye. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FilePreviewLookShot : UiBase() {
    private fun res(name: String) = File(javaClass.classLoader!!.getResource(name)!!.toURI()).readBytes()

    @Test fun each_kind_of_file_looks_right() {
        rule.mainClock.autoAdvance = false
        fun settle() { repeat(20) { rule.mainClock.advanceTimeBy(100); org.robolectric.shadows.ShadowLooper.idleMainLooper() }; Thread.sleep(300); repeat(5) { rule.mainClock.advanceTimeBy(100); org.robolectric.shadows.ShadowLooper.idleMainLooper() } }
        settle()
        rule.onNodeWithText("Skip for now").performClick(); settle()
        val app = rule.activity.application as App
        val font = listOf("/usr/share/fonts/truetype/crosextra/Carlito-Regular.ttf", "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf").map(::File).firstOrNull { it.isFile }
        val cases = listOfNotNull(
            "photos.rar" to ByteArray(2048) { 7 },
            "budget.xlsx" to res("office/budget.xlsx"),
            "plan.docx" to res("office/plan.docx"),
            "bundle.zip" to java.io.ByteArrayOutputStream().also { b ->
                java.util.zip.ZipOutputStream(b).use { z -> for (n in listOf("res/", "res/icon.png", "src/Main.kt", "README.md")) { z.putNextEntry(java.util.zip.ZipEntry(n)); if (!n.endsWith("/")) z.write(ByteArray(300)); z.closeEntry() } }
            }.toByteArray(),
            font?.let { "Sample.ttf" to it.readBytes() },
        )
        for ((name, bytes) in cases) {
            val f = File(app.filesDir, "generated/$name").apply { parentFile!!.mkdirs(); writeBytes(bytes) }
            val att = Attachment(f.name, AndroidActionsMime.of(f), f.length(), f.absolutePath, "file")
            rule.runOnUiThread { vm().openPreview(att) }
            settle()
            assertTrue(name, rule.onAllNodesWithTag("file-preview-dialog").fetchSemanticsNodes().isNotEmpty())
            screenAll("build/preview-${name.substringBefore('.')}.png")
            rule.runOnUiThread { vm().closePreview() }; settle()
        }
    }
}

private object AndroidActionsMime { fun of(f: File) = com.aura.agent.agent.AndroidActions.mimeOf(f) }
