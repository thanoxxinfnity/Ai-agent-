package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.apksig.ApkVerifier
import com.aura.agent.agent.GameApk
import com.aura.agent.agent.LocalTools
import com.aura.agent.agent.ToolCtx
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** An HTML game becomes a signed, installable APK on the phone, with its own name, package and version. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class GameApkTest {
    private val app get() = ApplicationProvider.getApplicationContext<App>()
    private val html = """<!doctype html><html><head><title>Test</title>
        <script type="importmap">{ "imports": { "ply2d/": "https://cdn.jsdelivr.net/npm/ply2d@0.1.1/dist/" } }</script></head>
        <body><canvas id="c"></canvas><script type="module">import { createScene } from "ply2d/scene.js"; createScene(64, 64);</script></body></html>"""

    private fun manifest(apk: File) = ZipFile(apk).use { z -> z.getInputStream(z.getEntry("AndroidManifest.xml")).readBytes() }

    /** where each stored entry's data starts, from the central directory and local headers */
    private fun storedOffsets(apk: File): Map<String, Long> {
        val out = mutableMapOf<String, Long>()
        RandomAccessFile(apk, "r").use { f ->
            val len = f.length(); val tail = ByteArray(minOf(len, 65_557L).toInt()); f.seek(len - tail.size); f.readFully(tail)
            fun le(b: ByteArray, at: Int, n: Int) = (0 until n).fold(0L) { acc, i -> acc or ((b[at + i].toLong() and 0xFF) shl (8 * i)) }
            val eocd = (tail.size - 22 downTo 0).first { le(tail, it, 4) == 0x06054b50L }
            val count = le(tail, eocd + 10, 2).toInt(); var p = le(tail, eocd + 16, 4)
            repeat(count) {
                val h = ByteArray(46); f.seek(p); f.readFully(h)
                val method = le(h, 10, 2).toInt(); val nl = le(h, 28, 2).toInt(); val el = le(h, 30, 2).toInt(); val cl = le(h, 32, 2).toInt()
                val name = ByteArray(nl).also { f.readFully(it) }.toString(Charsets.UTF_8)
                val lho = le(h, 42, 4)
                if (method == 0) {
                    val lh = ByteArray(30); f.seek(lho); f.readFully(lh)
                    out[name] = lho + 30 + le(lh, 26, 2) + le(lh, 28, 2)
                }
                p += 46 + nl + el + cl
            }
        }
        return out
    }

    @Test fun a_game_becomes_a_signed_app_with_its_own_name_package_and_version() {
        val out = File(app.filesDir, "out-test").also { it.deleteRecursively() }
        val r = GameApk.pack(app, html, "Ember Run", null, out)
        assertEquals("com.aura.game.emberrun", r.packageId)
        assertTrue("ply2d is served from inside the app", r.offlineLibrary)

        // signed: Android's own verifier accepts it (v2 + v3)
        val v = ApkVerifier.Builder(r.file).build().verify()
        assertTrue("verify errors: ${v.errors} ${v.v2SchemeSigners.flatMap { it.errors }}", v.isVerified)
        assertTrue(v.isVerifiedUsingV2Scheme)

        // the manifest carries the new name, package and version; nothing of the template is left
        val m = manifest(r.file)
        val strings = GameApk.Axml.strings(m)
        assertTrue("Ember Run" in strings); assertTrue("com.aura.game.emberrun" in strings)
        assertTrue(strings.none { "template" in it.lowercase() })
        assertTrue("the player class keeps its full name", "com.aura.gameplayer.PlayActivity" in strings)
        assertEquals(r.versionCode, GameApk.Axml.versionCode(m))

        ZipFile(r.file).use { z ->
            val page = z.getInputStream(z.getEntry("assets/game/index.html")).readBytes().toString(Charsets.UTF_8)
            assertTrue(page.contains("\"ply2d/\": \"./ply2d/\""))
            assertFalse(page.contains("cdn.jsdelivr.net"))
            for (f in listOf("index.js", "scene.js", "fx.js", "math.js", "raster.js", "stage.js", "volume.js", "cache.js", "controller.js", "types.js", "LICENSE.txt"))
                assertNotNull("ply2d/$f is inside", z.getEntry("assets/game/ply2d/$f"))
            assertEquals("resources.arsc stays uncompressed (Android 11+ needs it)", ZipEntry.STORED, z.getEntry("resources.arsc").method)
        }
        assertEquals("and 4-byte aligned", 0L, storedOffsets(r.file).getValue("resources.arsc") % 4)
        // a real game can be packed the same way for a manual install check
        System.getenv("AURA_GAMEAPK_OUT")?.let { dest ->
            val game = System.getenv("AURA_GAMEAPK_HTML")?.let { File(it).readText() }
            val apk = if (game == null) r.file else GameApk.pack(app, game, System.getenv("AURA_GAMEAPK_NAME") ?: "Game", null, File(app.filesDir, "out-manual")).file
            apk.copyTo(File(dest), overwrite = true)
        }
    }

    @Test fun the_next_build_updates_the_same_app_with_the_same_key() {
        val out = File(app.filesDir, "out-test2").also { it.deleteRecursively() }
        val keys = GameApk.Keys.get(app)
        val a = GameApk.pack(app, html, "Ember Run", "com.example.ember", out, keys)
        val b = GameApk.pack(app, html.replace("Test", "Test 2"), "Ember Run", "com.example.ember", out, keys)
        assertNotEquals(a.file, b.file)
        assertEquals("com.example.ember", b.packageId)
        val ca = ApkVerifier.Builder(a.file).build().verify().signerCertificates.single()
        val cb = ApkVerifier.Builder(b.file).build().verify().signerCertificates.single()
        assertEquals("same signing key, so it installs over the old one", ca, cb)
        assertEquals(keys.second, GameApk.Keys.get(app).second)
        assertTrue(GameApk.Axml.versionCode(manifest(b.file))!! >= GameApk.Axml.versionCode(manifest(a.file))!!)
    }

    @Test fun names_and_packages_are_checked() {
        assertEquals("com.aura.game.emberrun", GameApk.packageFor("Ember Run!", null))
        assertTrue(GameApk.packageFor("अंगारा दौड़", null).matches(Regex("com\\.aura\\.game\\.g[a-z0-9]+")))
        assertEquals(GameApk.packageFor("अंगारा दौड़", null), GameApk.packageFor("अंगारा दौड़", null))
        for (bad in listOf("Com.Bad", "single", "com.9bad", "com..bad", "com.bad-name"))
            assertThrows(IllegalArgumentException::class.java) { GameApk.packageFor("x", bad) }
        assertEquals("A long name that keeps going f", GameApk.cleanTitle("  A long name that keeps going forever and ever "))
        val (same, changed) = GameApk.localizeLibraries("<script src=\"https://cdn.example/x.js\"></script>")
        assertFalse(changed); assertTrue(same.contains("cdn.example"))
    }

    @Test fun the_phone_tool_puts_the_app_in_the_chat() {
        val ctx = ToolCtx(app, "c", "t", app.newCloudSession(), File(app.filesDir, "o"))
        val text = runBlocking { LocalTools.run(ctx, "make_game_apk", buildJsonObject { put("name", "Tiny Game"); put("content", html) }) }
        assertTrue(text, text.startsWith("Made Tiny Game.apk"))
        assertTrue(text, "com.aura.game.tinygame" in text)
        val card = ctx.produced.single()
        assertEquals("application/vnd.android.package-archive", card.mime)
        assertTrue(File(card.path).length() > 20_000)
        val bad = runBlocking { LocalTools.run(ctx, "make_game_apk", buildJsonObject { put("name", "X") }) }
        assertTrue(bad, bad.startsWith("ERROR"))
    }
}
