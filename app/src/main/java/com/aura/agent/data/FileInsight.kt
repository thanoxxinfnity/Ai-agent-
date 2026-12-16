package com.aura.agent.data

import java.io.File
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile

/** What is inside an archive (ZIP, JAR, APK, AAB, EPUB, TAR, TAR.GZ), read without unpacking it. */
object ArchiveList {
    data class Entry(val name: String, val size: Long, val dir: Boolean)
    data class Listing(val entries: List<Entry>, val total: Int, val bytes: Long)

    const val MAX = 2000

    fun read(file: File, name: String = file.name): Listing {
        val n = name.lowercase()
        return if (n.endsWith(".tar") || n.endsWith(".tgz") || n.endsWith(".tar.gz")) tar(file, gz = !n.endsWith(".tar")) else zip(file)
    }

    private fun zip(file: File): Listing = ZipFile(file).use { z ->
        val out = ArrayList<Entry>(); var total = 0; var bytes = 0L
        for (e in z.entries()) {
            total++; if (!e.isDirectory) bytes += maxOf(e.size, 0)
            if (out.size < MAX) out += Entry(e.name, maxOf(e.size, 0), e.isDirectory)
        }
        Listing(out, total, bytes)
    }

    /** a TAR file (plain or gzipped): 512-byte headers, each followed by its data; long names in GNU "L" entries */
    private fun tar(file: File, gz: Boolean): Listing {
        val raw: InputStream = file.inputStream().buffered().let { if (gz) GZIPInputStream(it) else it }
        raw.use { s ->
            val out = ArrayList<Entry>(); var total = 0; var bytes = 0L
            val h = ByteArray(512); var longName: String? = null
            while (true) {
                if (!full(s, h)) break
                if (h.all { it.toInt() == 0 }) break
                fun str(off: Int, len: Int) = String(h, off, len, Charsets.UTF_8).substringBefore('\u0000')
                val size = str(124, 12).trim().ifEmpty { "0" }.let { runCatching { it.toLong(8) }.getOrDefault(0L) }
                val type = h[156].toInt().toChar()
                val data = (size + 511) / 512 * 512
                if (type == 'L') {   // the next entry's long name
                    val b = ByteArray(size.toInt().coerceAtMost(4096)); full(s, b); skip(s, data - b.size)
                    longName = String(b, Charsets.UTF_8).substringBefore('\u0000'); continue
                }
                if (type == 'x' || type == 'g') { skip(s, data); continue }   // extended headers
                val prefix = if (str(257, 6).startsWith("ustar")) str(345, 155) else ""
                val nm = longName ?: (if (prefix.isNotEmpty()) "$prefix/" else "") + str(0, 100)
                longName = null
                val dir = type == '5' || nm.endsWith("/")
                total++; if (!dir) bytes += size
                if (out.size < MAX) out += Entry(nm, size, dir)
                skip(s, data)
            }
            return Listing(out, total, bytes)
        }
    }

    private fun full(s: InputStream, b: ByteArray): Boolean {
        var off = 0
        while (off < b.size) { val r = s.read(b, off, b.size - off); if (r < 0) return false; off += r }
        return true
    }

    private fun skip(s: InputStream, n: Long) {
        var left = n
        val buf = ByteArray(8192)
        while (left > 0) { val r = s.read(buf, 0, minOf(left, buf.size.toLong()).toInt()); if (r < 0) return; left -= r }
    }
}

/**
 * The words of an office file, for a quick look on the phone: a Word or OpenDocument text as paragraphs, a presentation slide by
 * slide, a spreadsheet as its tables. Layout, pictures and formatting are not shown.
 */
object OfficeText {
    data class Sheet(val name: String, val rows: List<List<String>>)
    class Doc(val text: String = "", val sheets: List<Sheet> = emptyList(), val cut: Boolean = false)

    const val MAX_ROWS = 500
    const val MAX_COLS = 40
    private const val MAX_XML = 30 * 1024 * 1024

    fun read(file: File, name: String = file.name): Doc = ZipFile(file).use { z ->
        fun entry(path: String): String? = z.getEntry(path)?.takeIf { it.size <= MAX_XML }?.let { e -> z.getInputStream(e).use { String(it.readBytes(), Charsets.UTF_8) } }
        when (name.substringAfterLast('.').lowercase()) {
            "docx" -> words(entry("word/document.xml") ?: error("this is not a Word document"), "w")
            "pptx" -> {
                val slides = z.entries().toList().mapNotNull { e -> Regex("ppt/slides/slide(\\d+)\\.xml").matchEntire(e.name)?.groupValues?.get(1)?.toInt()?.let { it to e.name } }.sortedBy { it.first }
                if (slides.isEmpty()) error("this presentation has no slides")
                cut(slides.joinToString("\n\n") { (n, path) -> "Slide $n\n" + words(entry(path).orEmpty(), "a").text.ifBlank { "(no text)" } })
            }
            "xlsx" -> xlsx(::entry)
            "odt", "odp" -> {
                val xml = (entry("content.xml") ?: error("this is not an OpenDocument file"))
                    .replace(Regex("<table:table-row[\\s>][\\s\\S]*?</table:table-row>")) { m -> m.value.replace("</text:p>", "<text:tab/>") + "</text:p>" }
                cut(paras(xml, Regex("</text:(?:p|h)>")).map { it.trimEnd('\t') }.joinToString("\n"))
            }
            "ods" -> ods(entry("content.xml") ?: error("this is not an OpenDocument spreadsheet"))
            else -> error("unknown document type")
        }
    }

    private fun cut(text: String) = if (text.length > Previewable.MAX_TEXT) Doc(text.take(Previewable.MAX_TEXT), cut = true) else Doc(text)

    /** paragraphs of WordprocessingML ("w") or DrawingML ("a"): each paragraph's text runs, tabs and line breaks */
    private fun words(xml: String, ns: String): Doc {
        // a table row reads as one line, its cells apart by tabs
        val rows = Regex("<$ns:tr[\\s>][\\s\\S]*?</$ns:tr>").replace(xml) { m -> m.value.replace("</$ns:p>", "<$ns:tab/>") + "</$ns:p>" }
        val paras = rows.split("</$ns:p>").map { p ->
            Regex("<$ns:t(?:\\s[^>]*)?>([^<]*)</$ns:t>|<$ns:tab\\s*/>|<$ns:br\\s*/>|<w:cr\\s*/>").findAll(p).joinToString("") { m ->
                when {
                    m.value.startsWith("<$ns:tab") -> "\t"
                    m.value.startsWith("<$ns:br") || m.value.startsWith("<w:cr") -> "\n"
                    else -> unescape(m.groupValues[1])
                }
            }
        }
        return cut(paras.map { it.trimEnd('\t') }.dropLastWhile { it.isBlank() }.joinToString("\n").trim('\n'))
    }

    private fun paras(xml: String, end: Regex): List<String> = xml.split(end).map { unescape(it.replace(Regex("<text:tab\\s*/>"), "\t").replace(Regex("<text:line-break\\s*/>"), "\n").replace(Regex("<[^>]+>"), "")) }
        .dropLastWhile { it.isBlank() }

    private fun xlsx(entry: (String) -> String?): Doc {
        val shared = entry("xl/sharedStrings.xml")?.let { x ->
            x.split("</si>").dropLast(1).map { si -> Regex("<t(?:\\s[^>]*)?>([^<]*)</t>").findAll(si).joinToString("") { unescape(it.groupValues[1]) } }
        }.orEmpty()
        val wb = entry("xl/workbook.xml").orEmpty()
        val names = Regex("<sheet\\s[^>]*name=\"([^\"]*)\"[^>]*r:id=\"([^\"]*)\"").findAll(wb).map { unescape(it.groupValues[1]) to it.groupValues[2] }.toList()
        val rels = entry("xl/_rels/workbook.xml.rels").orEmpty()
        val target = Regex("<Relationship\\s[^>]*Id=\"([^\"]*)\"[^>]*Target=\"([^\"]*)\"").findAll(rels).associate { it.groupValues[1] to it.groupValues[2] } +
            Regex("<Relationship\\s[^>]*Target=\"([^\"]*)\"[^>]*Id=\"([^\"]*)\"").findAll(rels).associate { it.groupValues[2] to it.groupValues[1] }
        val sheets = names.ifEmpty { listOf("Sheet1" to "") }.mapIndexedNotNull { i, (name, rid) ->
            val path = target[rid]?.let { t -> if (t.startsWith("/")) t.drop(1) else "xl/" + t.removePrefix("./") } ?: "xl/worksheets/sheet${i + 1}.xml"
            val xml = entry(path) ?: return@mapIndexedNotNull null
            val rows = ArrayList<List<String>>()
            for (row in Regex("<row[^>]*/>|<row[\\s>][\\s\\S]*?</row>").findAll(xml)) {
                if (rows.size >= MAX_ROWS) break
                // rows with nothing in them are left out of the file: r="5" after r="3" means row 4 is empty
                Regex("^<row\\s[^>]*?\\br=\"(\\d+)\"").find(row.value)?.groupValues?.get(1)?.toIntOrNull()?.let { r -> while (rows.size < minOf(r - 1, MAX_ROWS)) rows += emptyList<String>() }
                if (rows.size >= MAX_ROWS) break
                val cells = ArrayList<String>()
                for (c in Regex("<c\\s([^>]*?)(?:/>|>([\\s\\S]*?)</c>)").findAll(row.value)) {
                    val attrs = c.groupValues[1]; val body = c.groupValues[2]
                    val col = Regex("r=\"([A-Z]+)\\d+\"").find(attrs)?.groupValues?.get(1)?.let(::colIndex) ?: cells.size
                    if (col >= MAX_COLS) continue
                    while (cells.size < col) cells += ""
                    val t = Regex("t=\"([^\"]*)\"").find(attrs)?.groupValues?.get(1)
                    val v = Regex("<v>([^<]*)</v>").find(body)?.groupValues?.get(1)?.let(::unescape)
                    cells += when (t) {
                        "s" -> v?.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                        "inlineStr" -> Regex("<t(?:\\s[^>]*)?>([^<]*)</t>").findAll(body).joinToString("") { unescape(it.groupValues[1]) }
                        "b" -> if (v == "1") "TRUE" else "FALSE"
                        else -> v.orEmpty()
                    }
                }
                rows += cells
            }
            Sheet(name, rows.dropLastWhile { r -> r.all { it.isBlank() } })
        }
        return Doc(sheets = sheets, cut = sheets.any { it.rows.size >= MAX_ROWS })
    }

    private fun ods(xml: String): Doc {
        val sheets = Regex("<table:table\\s[^>]*table:name=\"([^\"]*)\"[^>]*>([\\s\\S]*?)</table:table>").findAll(xml).map { t ->
            val rows = ArrayList<List<String>>()
            for (r in Regex("<table:table-row([^>]*)>([\\s\\S]*?)</table:table-row>").findAll(t.groupValues[2])) {
                if (rows.size >= MAX_ROWS) break
                // the same row many times over (usually the empty rest of the sheet, a million rows): kept to the limit, blanks at the end dropped below
                val again = Regex("table:number-rows-repeated=\"(\\d+)\"").find(r.groupValues[1])?.groupValues?.get(1)?.toIntOrNull() ?: 1
                val cells = ArrayList<String>()
                for (c in Regex("<table:(?:covered-)?table-cell([^>]*?)(?:/>|>([\\s\\S]*?)</table:(?:covered-)?table-cell>)").findAll(r.groupValues[2])) {
                    val rep = Regex("table:number-columns-repeated=\"(\\d+)\"").find(c.groupValues[1])?.groupValues?.get(1)?.toIntOrNull() ?: 1
                    val text = paras(c.groupValues[2], Regex("</text:p>")).joinToString("\n")
                    repeat(minOf(rep, MAX_COLS - cells.size)) { cells += text }
                    if (cells.size >= MAX_COLS) break
                }
                val row = cells.dropLastWhile { it.isBlank() }
                repeat(minOf(again, MAX_ROWS - rows.size)) { rows += row }
            }
            Sheet(unescape(t.groupValues[1]), rows.dropLastWhile { row -> row.all { it.isBlank() } })
        }.toList()
        return Doc(sheets = sheets, cut = sheets.any { it.rows.size >= MAX_ROWS })
    }

    private fun colIndex(letters: String) = letters.fold(0) { n, ch -> n * 26 + (ch - 'A' + 1) } - 1

    fun unescape(s: String): String = if ('&' !in s) s else Regex("&(amp|lt|gt|quot|apos|#\\d+|#x[0-9a-fA-F]+);").replace(s) { m ->
        when (val e = m.groupValues[1]) {
            "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"
            else -> runCatching { String(Character.toChars(if (e.startsWith("#x")) e.drop(2).toInt(16) else e.drop(1).toInt())) }.getOrDefault(m.value)
        }
    }
}
