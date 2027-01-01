package com.aura.agent.agent

import android.content.Context
import com.android.apksig.ApkSigner
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Turns one HTML game into an Android app on the phone itself, with no sandbox and no build tools.
 *
 * Zauric carries a tiny ready-made player app (module gameplayer, assets/gameplayer/template.apk) that shows assets/game/index.html
 * full screen. Packing a game: copy that APK, put the game in, give the app its own name, package and version (by editing the
 * compiled manifest's string pool), then sign it with a key made on this phone. The same key signs every later version, so a new
 * build installs over the old one. The ply2d library (MIT) is already inside the player, so ply2d games work offline.
 */
object GameApk {
    const val TEMPLATE_ASSET = "gameplayer/template.apk"
    private const val TEMPLATE_PACKAGE = "com.aura.gameplayer.template"
    private const val TEMPLATE_LABEL = "Aura Game Template"
    private val CDN_PLY2D = listOf("https://cdn.jsdelivr.net/npm/ply2d@0.1.1/dist/", "https://unpkg.com/ply2d@0.1.1/dist/")
    const val MAX_HTML = 8 * 1024 * 1024

    class Result(val file: File, val packageId: String, val title: String, val versionCode: Int, val offlineLibrary: Boolean)

    /** A valid Android package name for the game: the one given, else one made from the title (the same title gives the same app). */
    fun packageFor(title: String, wanted: String?): String {
        wanted?.trim()?.takeIf { it.isNotEmpty() }?.let {
            require(it.length <= 100 && Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$").matches(it)) {
                "package_id must look like com.example.mygame: lowercase letters, digits and _, at least two parts, each starting with a letter."
            }
            return it
        }
        val ascii = title.lowercase(Locale.ROOT).filter { it in 'a'..'z' || it in '0'..'9' }.take(24)
        val slug = if (ascii.length >= 3 && ascii[0] in 'a'..'z') ascii
            else "g" + Integer.toUnsignedString(title.trim().hashCode(), 36).take(7) + ascii.filter { it in 'a'..'z' }.take(10)
        return "com.aura.game.$slug"
    }

    fun cleanTitle(title: String): String = title.filter { !it.isISOControl() }.trim().replace(Regex("\\s+"), " ").take(30)

    /** CDN addresses of the bundled ply2d version become the local copy, so the game needs no internet */
    fun localizeLibraries(html: String): Pair<String, Boolean> {
        var out = html
        for (cdn in CDN_PLY2D) out = out.replace(cdn, "./ply2d/")
        return out to (out != html)
    }

    /** minutes since 2024: always grows, so each new build counts as an update */
    fun nextVersionCode(now: Long = System.currentTimeMillis()): Int = ((now / 60_000L) - 28_401_120L).coerceIn(2L, Int.MAX_VALUE.toLong()).toInt()

    fun pack(context: Context, html: String, title: String, packageId: String?, outDir: File, signer: Pair<PrivateKey, X509Certificate> = Keys.get(context)): Result {
        val name = cleanTitle(title)
        require(name.isNotEmpty()) { "Give the game a name (the title under its icon)." }
        require(html.length <= MAX_HTML) { "The game is too big (over 8 MB of HTML)." }
        require(html.contains("<", ignoreCase = true)) { "That does not look like an HTML page." }
        val pkg = packageFor(name, packageId)
        val (page, offline) = localizeLibraries(html)
        val version = nextVersionCode()
        val work = File(context.cacheDir, "gameapk").also { it.mkdirs() }
        val template = File(work, "template.apk")
        context.assets.open(TEMPLATE_ASSET).use { input -> template.outputStream().use { input.copyTo(it) } }
        val unsigned = File(work, "unsigned.apk")
        ZipFile(template).use { zip ->
            ZipOutputStream(unsigned.outputStream().buffered()).use { out ->
                for (e in zip.entries()) {
                    if (e.isDirectory || e.name.startsWith("META-INF/") || e.name == "assets/game/index.html") continue
                    var bytes = zip.getInputStream(e).use { it.readBytes() }
                    if (e.name == "AndroidManifest.xml") {
                        bytes = Axml.rewrite(bytes, { s -> when {
                            s == TEMPLATE_LABEL -> name
                            s == TEMPLATE_PACKAGE -> pkg
                            s.startsWith("$TEMPLATE_PACKAGE.") -> pkg + s.removePrefix(TEMPLATE_PACKAGE)
                            else -> s
                        } }, versionCode = version)
                    }
                    out.putEntry(e.name, bytes, stored = e.method == ZipEntry.STORED)
                }
                out.putEntry("assets/game/index.html", page.toByteArray(Charsets.UTF_8), stored = false)
            }
        }
        outDir.mkdirs()
        val safe = name.replace(Regex("[^A-Za-z0-9 _().-]"), "").trim().ifEmpty { pkg.substringAfterLast('.') }
        var dest = File(outDir, "$safe.apk"); var i = 2
        while (dest.exists()) { dest = File(outDir, "$safe ($i).apk"); i++ }
        val (key, cert) = signer
        ApkSigner.Builder(listOf(ApkSigner.SignerConfig.Builder("aura", key, listOf(cert)).build()))
            .setInputApk(unsigned).setOutputApk(dest)
            .setV1SigningEnabled(false).setV2SigningEnabled(true).setV3SigningEnabled(true)
            .setCreatedBy("Zauric")
            .build().sign()
        unsigned.delete(); template.delete()
        return Result(dest, pkg, name, version, offline)
    }

    private fun ZipOutputStream.putEntry(name: String, bytes: ByteArray, stored: Boolean) {
        val e = ZipEntry(name)
        e.time = 315_532_800_000L // 1980-01-01: the same bytes give the same file
        if (stored) {
            e.method = ZipEntry.STORED
            e.size = bytes.size.toLong(); e.compressedSize = bytes.size.toLong()
            e.crc = CRC32().apply { update(bytes) }.value
        } else e.method = ZipEntry.DEFLATED
        putNextEntry(e); write(bytes); closeEntry()
    }

    /** The phone's own key for the games it packs: made once (RSA 2048 with a self-signed certificate), kept in app-private storage. */
    object Keys {
        @Volatile private var cached: Pair<PrivateKey, X509Certificate>? = null

        fun get(context: Context): Pair<PrivateKey, X509Certificate> = synchronized(this) {
            cached?.let { return it }
            val dir = File(context.noBackupFilesDir, "game-signer").also { it.mkdirs() }
            val keyFile = File(dir, "key.p8"); val certFile = File(dir, "cert.der")
            val pair = if (keyFile.exists() && certFile.exists()) runCatching { load(keyFile.readBytes(), certFile.readBytes()) }.getOrNull() else null
            (pair ?: make().also { (k, c) -> keyFile.writeBytes(k.encoded); certFile.writeBytes(c.encoded) }).also { cached = it }
        }

        fun load(key: ByteArray, cert: ByteArray): Pair<PrivateKey, X509Certificate> =
            KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(key)) to
                (CertificateFactory.getInstance("X.509").generateCertificate(cert.inputStream()) as X509Certificate)

        fun make(commonName: String = "Zauric game"): Pair<PrivateKey, X509Certificate> {
            val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, SecureRandom()) }.generateKeyPair()
            val alg = Der.seq(Der.oid("1.2.840.113549.1.1.11"), byteArrayOf(0x05, 0x00)) // sha256WithRSAEncryption
            val nameDer = Der.seq(Der.set(Der.seq(Der.oid("2.5.4.3"), Der.tlv(0x0C, commonName.toByteArray(Charsets.UTF_8)))))
            val now = System.currentTimeMillis()
            val tbs = Der.seq(
                Der.tlv(0xA0, Der.int(BigInteger.valueOf(2))),
                Der.int(BigInteger(62, SecureRandom()).add(BigInteger.ONE)),
                alg, nameDer,
                Der.seq(Der.utc(Date(now - 86_400_000L)), Der.utc(Date(2_524_607_999_000L))), // valid until the end of 2049
                nameDer,
                kp.public.encoded,
            )
            val sig = Signature.getInstance("SHA256withRSA").apply { initSign(kp.private); update(tbs) }.sign()
            val der = Der.seq(tbs, alg, Der.tlv(0x03, byteArrayOf(0) + sig))
            return kp.private to (CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate)
        }
    }

    /** just enough DER to write one X.509 certificate */
    object Der {
        fun tlv(tag: Int, body: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(tag)
            val n = body.size
            when {
                n < 0x80 -> out.write(n)
                n < 0x100 -> { out.write(0x81); out.write(n) }
                n < 0x10000 -> { out.write(0x82); out.write(n shr 8); out.write(n and 0xFF) }
                else -> { out.write(0x83); out.write(n shr 16); out.write((n shr 8) and 0xFF); out.write(n and 0xFF) }
            }
            out.write(body)
            return out.toByteArray()
        }
        fun seq(vararg parts: ByteArray) = tlv(0x30, parts.fold(ByteArray(0)) { a, b -> a + b })
        fun set(vararg parts: ByteArray) = tlv(0x31, parts.fold(ByteArray(0)) { a, b -> a + b })
        fun int(v: BigInteger) = tlv(0x02, v.toByteArray())
        fun oid(dotted: String): ByteArray {
            val arcs = dotted.split('.').map { it.toLong() }
            val out = ByteArrayOutputStream()
            out.write((arcs[0] * 40 + arcs[1]).toInt())
            for (a in arcs.drop(2)) {
                val chunks = mutableListOf<Int>(); var v = a
                do { chunks.add((v and 0x7F).toInt()); v = v shr 7 } while (v > 0)
                for (i in chunks.indices.reversed()) out.write(if (i > 0) chunks[i] or 0x80 else chunks[i])
            }
            return tlv(0x06, out.toByteArray())
        }
        fun utc(d: Date): ByteArray {
            val f = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            return tlv(0x17, f.format(d).toByteArray(Charsets.US_ASCII))
        }
    }

    /**
     * Android's compiled (binary) XML: read its strings, change some of them, and set the manifest's versionCode.
     * Only the string pool is rebuilt; every other chunk keeps its bytes, so indexes into the pool stay valid.
     */
    object Axml {
        private const val STRING_POOL = 0x0001
        private const val START_ELEMENT = 0x0102
        private const val UTF8 = 0x100

        private fun ByteArray.u16(at: Int) = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)
        private fun ByteArray.u32(at: Int) = u16(at) or (u16(at + 2) shl 16)

        class Pool(val strings: List<String>, val utf8: Boolean, val start: Int, val size: Int)

        fun pool(b: ByteArray): Pool {
            val at = b.u16(2) // the file header's own size (8)
            require(b.u16(0) == 0x0003 && b.u16(at) == STRING_POOL) { "not a compiled Android XML file" }
            val headerSize = b.u16(at + 2); val size = b.u32(at + 4)
            val count = b.u32(at + 8); val flags = b.u32(at + 16); val stringsStart = b.u32(at + 20)
            val utf8 = flags and UTF8 != 0
            val strings = (0 until count).map { i ->
                var p = at + stringsStart + b.u32(at + headerSize + i * 4)
                if (utf8) {
                    p += if (b[p].toInt() and 0x80 != 0) 2 else 1 // length in UTF-16 units
                    var n = b[p].toInt() and 0xFF
                    if (n and 0x80 != 0) { n = ((n and 0x7F) shl 8) or (b[p + 1].toInt() and 0xFF); p += 2 } else p += 1
                    String(b, p, n, Charsets.UTF_8)
                } else {
                    var n = b.u16(p)
                    if (n and 0x8000 != 0) { n = ((n and 0x7FFF) shl 16) or b.u16(p + 2); p += 4 } else p += 2
                    String(b, p, n * 2, Charsets.UTF_16LE)
                }
            }
            return Pool(strings, utf8, at, size)
        }

        fun strings(b: ByteArray): List<String> = pool(b).strings

        private fun encode(s: String, utf8: Boolean): ByteArray {
            val out = ByteArrayOutputStream()
            fun len8(n: Int) { if (n > 0x7F) { out.write(((n shr 8) and 0x7F) or 0x80); out.write(n and 0xFF) } else out.write(n) }
            if (utf8) {
                val bytes = s.toByteArray(Charsets.UTF_8)
                require(s.length <= 0x7FFF && bytes.size <= 0x7FFF)
                len8(s.length); len8(bytes.size); out.write(bytes); out.write(0)
            } else {
                val n = s.length
                require(n <= 0x7FFF)
                out.write(n and 0xFF); out.write(n shr 8)
                out.write(s.toByteArray(Charsets.UTF_16LE)); out.write(0); out.write(0)
            }
            return out.toByteArray()
        }

        fun rewrite(b: ByteArray, change: (String) -> String, versionCode: Int? = null): ByteArray {
            val p = pool(b)
            val at = p.start
            val headerSize = b.u16(at + 2)
            val count = b.u32(at + 8); val styles = b.u32(at + 12)
            val stylesStart = b.u32(at + 20 + 4)
            val newStrings = p.strings.map(change)
            val data = ByteArrayOutputStream(); val offsets = IntArray(count)
            newStrings.forEachIndexed { i, s -> offsets[i] = data.size(); data.write(encode(s, p.utf8)) }
            while (data.size() % 4 != 0) data.write(0)
            val styleBytes = if (styles > 0 && stylesStart > 0) b.copyOfRange(at + stylesStart, at + p.size) else ByteArray(0)
            val newStringsStart = headerSize + count * 4 + styles * 4
            val newSize = newStringsStart + data.size() + styleBytes.size
            val chunk = ByteBuffer.allocate(newSize).order(ByteOrder.LITTLE_ENDIAN)
            chunk.put(b, at, headerSize)
            chunk.putInt(4, newSize)
            chunk.putInt(20, newStringsStart)
            chunk.putInt(24, if (styleBytes.isEmpty()) 0 else newStringsStart + data.size())
            chunk.position(headerSize)
            offsets.forEach { chunk.putInt(it) }
            chunk.put(b, at + headerSize + count * 4, styles * 4) // style offsets are relative to the styles: unchanged
            chunk.put(data.toByteArray())
            chunk.put(styleBytes)
            val rest = b.copyOfRange(at + p.size, b.size)
            val out = ByteBuffer.allocate(at + newSize + rest.size).order(ByteOrder.LITTLE_ENDIAN)
            out.put(b, 0, at); out.put(chunk.array()); out.put(rest)
            out.putInt(4, out.capacity())
            val bytes = out.array()
            if (versionCode != null) setVersionCode(bytes, newStrings, at + newSize, versionCode)
            return bytes
        }

        /** finds <manifest android:versionCode=...> and sets its number */
        private fun setVersionCode(b: ByteArray, strings: List<String>, from: Int, code: Int) {
            var p = from
            val buf = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            while (p + 8 <= b.size) {
                val type = b.u16(p); val hs = b.u16(p + 2); val size = b.u32(p + 4)
                if (size <= 0) break
                if (type == START_ELEMENT && strings.getOrNull(b.u32(p + hs + 4)) == "manifest") {
                    val ext = p + hs
                    val attrStart = b.u16(ext + 8); val attrSize = b.u16(ext + 10); val attrCount = b.u16(ext + 12)
                    for (i in 0 until attrCount) {
                        val a = ext + attrStart + i * attrSize
                        if (strings.getOrNull(b.u32(a + 4)) == "versionCode") { buf.put(a + 15, 0x10); buf.putInt(a + 16, code); return }
                    }
                    return
                }
                p += size
            }
        }

        /** the manifest's versionCode, for checks */
        fun versionCode(b: ByteArray): Int? {
            val strings = strings(b)
            var p = b.u16(2) + b.u32(b.u16(2) + 4)
            while (p + 8 <= b.size) {
                val type = b.u16(p); val hs = b.u16(p + 2); val size = b.u32(p + 4)
                if (size <= 0) break
                if (type == START_ELEMENT && strings.getOrNull(b.u32(p + hs + 4)) == "manifest") {
                    val ext = p + hs
                    for (i in 0 until b.u16(ext + 12)) {
                        val a = ext + b.u16(ext + 8) + i * b.u16(ext + 10)
                        if (strings.getOrNull(b.u32(a + 4)) == "versionCode") return b.u32(a + 16)
                    }
                    return null
                }
                p += size
            }
            return null
        }
    }
}
