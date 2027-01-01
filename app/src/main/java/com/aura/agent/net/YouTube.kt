package com.aura.agent.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import java.io.IOException
import java.util.concurrent.TimeUnit

/** What Zauric found out about one YouTube video. */
data class YtVideo(
    val id: String,
    val title: String,
    val channel: String,
    val durationSec: Long? = null,
    val published: String = "",
    val description: String = "",
    /** what is said in the video, with a [m:ss] mark about every half minute; empty when the video has no captions */
    val transcript: String = "",
    val transcriptLang: String = "",
    val autoCaptions: Boolean = false,
    /** the transcript was longer than [YouTube.MAX_TRANSCRIPT] and was cut */
    val cut: Boolean = false,
    /** where it came from: "YouTube API", "phone", "your gateway" */
    val source: String = "",
    /** why something is missing (no captions, key refused ...) */
    val note: String = "",
) {
    val link get() = "https://www.youtube.com/watch?v=$id"
}

class YtException(msg: String, val network: Boolean = false) : Exception(msg)

/**
 * Reads a YouTube video without a browser: its title, channel and the words spoken in it (the captions). Light on purpose, so
 * it runs on a 4 GB phone: only small JSON and caption files are downloaded (never the video or the 1 MB watch page), a long
 * transcript is cut, and the last few videos are kept in memory so asking again costs nothing.
 *
 * Title and channel: the YouTube Data API when the user saved a key, else YouTube's own public endpoints. The transcript always
 * comes from the public captions (the API cannot download captions of other people's videos without a Google sign-in).
 * When the phone cannot reach YouTube, the user's own gateway (aura_gateway.js, /api/youtube) does the same work as a backup.
 */
object YouTube {
    const val MAX_TRANSCRIPT = 24_000
    /** the most the AI gets about one video: the transcript, what was seen in it and the details */
    const val MAX_FOR_MODEL = MAX_TRANSCRIPT + VideoWatch.MAX_NOTES + 2000
    private const val MAX_BODY = 3 * 1024 * 1024
    private const val CACHE = 12
    private const val CACHE_MS = 30 * 60_000L

    class Config(
        var watchBase: String = "https://www.youtube.com",
        var apiBase: String = "https://www.googleapis.com",
        var retries: Int = 2,
        var backoffMs: Long = 800,
    )
    val config = Config()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val http: OkHttpClient by lazy {
        Http.client.newBuilder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(50, TimeUnit.SECONDS).build()
    }

    // ------------------------------------------------------------ links

    private val ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val LINK = Regex(
        """(?i)(?:https?://)?(?:www\.|m\.|music\.)?(?:youtube\.com/(?:watch/?\?(?:[^\s#"'<>]*?&)?v=|shorts/|live/|embed/|v/)|youtube-nocookie\.com/embed/|youtu\.be/)([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])""",
    )

    /** The video id in a link (or a bare 11-character id), or null. */
    fun videoId(text: String): String? {
        val t = text.trim()
        if (ID.matches(t)) return t
        return LINK.find(t)?.groupValues?.get(1)
    }

    /** Every YouTube video linked in [text], first ones first, without repeats. */
    fun links(text: String, max: Int = 3): List<String> = LINK.findAll(text).map { it.groupValues[1] }.distinct().take(max).toList()

    // ------------------------------------------------------------ cache

    private val cache = object : LinkedHashMap<String, Pair<Long, YtVideo>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, YtVideo>>?) = size > CACHE
    }
    private fun cached(key: String): YtVideo? = synchronized(cache) { cache[key]?.takeIf { System.currentTimeMillis() - it.first < CACHE_MS }?.second }
    private fun remember(key: String, v: YtVideo) = synchronized(cache) { cache[key] = System.currentTimeMillis() to v }
    fun clearCache() = synchronized(cache) { cache.clear() }

    // ------------------------------------------------------------ network, with retries for a slow or dropping connection

    private class Reply(val code: Int, val body: String)

    private fun readLimited(resp: okhttp3.Response): String {
        val src = resp.body?.source() ?: return ""
        val buf = Buffer()
        while (buf.size < MAX_BODY && src.read(buf, 8192) != -1L) { /* keep reading */ }
        return buf.readUtf8()
    }

    /** One request, tried again after a network error, a timeout, 429 or 5xx (up to [Config.retries] more times). */
    private suspend fun call(req: Request, what: String, onStatus: (String) -> Unit): Reply = withContext(Dispatchers.IO) {
        var attempt = 0
        while (true) {
            val r: Reply? = try {
                http.newCall(req).execute().use { resp ->
                    if ((resp.code == 429 || resp.code in 500..599) && attempt < config.retries) null else Reply(resp.code, readLimited(resp))
                }
            } catch (e: IOException) {
                if (attempt >= config.retries) throw YtException("Could not reach $what: ${e.message ?: "network error"}", network = true)
                null
            }
            if (r != null) return@withContext r
            attempt++
            onStatus("Slow network: trying $what again (${attempt + 1} of ${config.retries + 1})")
            delay(config.backoffMs shl (attempt - 1))
        }
        @Suppress("UNREACHABLE_CODE") throw YtException("unreachable")
    }

    private fun get(url: String) = Request.Builder().url(url).header("Accept-Language", "en-US,en;q=0.8").header("User-Agent", UA).get().build()
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    private fun obj(s: String): JsonObject? = runCatching { json.parseToJsonElement(s) as? JsonObject }.getOrNull()
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    private fun JsonObject.o(k: String) = this[k] as? JsonObject

    // ------------------------------------------------------------ the pieces

    /** Title, channel, length and description from the YouTube Data API (needs the user's key). */
    internal suspend fun apiDetails(id: String, key: String, onStatus: (String) -> Unit = {}): YtVideo {
        val url = "${config.apiBase.trimEnd('/')}/youtube/v3/videos".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("part", "snippet,contentDetails").addQueryParameter("id", id).addQueryParameter("key", key).build()
        val r = call(Request.Builder().url(url).header("Accept", "application/json").get().build(), "the YouTube API", onStatus)
        val o = obj(r.body)
        if (r.code != 200) {
            val reason = ((o?.o("error")?.get("errors") as? JsonArray)?.firstOrNull() as? JsonObject)?.s("reason").orEmpty()
            throw YtException(when {
                reason == "quotaExceeded" || reason == "dailyLimitExceeded" -> "Your YouTube API key has used up today's quota."
                r.code == 400 || r.code == 403 -> "Your YouTube API key was refused (${reason.ifBlank { "HTTP ${r.code}" }}). Check it in Settings > YouTube."
                else -> "The YouTube API answered HTTP ${r.code}."
            })
        }
        val item = (o?.get("items") as? JsonArray)?.firstOrNull() as? JsonObject ?: throw YtException("YouTube has no public video with the id $id (it may be private or deleted).")
        val sn = item.o("snippet")
        return YtVideo(
            id, sn?.s("title").orEmpty(), sn?.s("channelTitle").orEmpty(),
            durationSec = isoSeconds(item.o("contentDetails")?.s("duration").orEmpty()),
            published = sn?.s("publishedAt").orEmpty().take(10), description = sn?.s("description").orEmpty(), source = "YouTube API",
        )
    }

    /** Title and channel from YouTube's oEmbed address: tiny, needs no key, works for every public video. */
    internal suspend fun oembed(id: String, onStatus: (String) -> Unit = {}): YtVideo? {
        val url = "${config.watchBase.trimEnd('/')}/oembed".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("url", "https://www.youtube.com/watch?v=$id").addQueryParameter("format", "json").build()
        val r = call(get(url.toString()), "YouTube", onStatus)
        if (r.code == 401 || r.code == 403) throw YtException("This video is private or cannot be embedded, so YouTube does not share its details.")
        if (r.code == 404 || r.code == 400) throw YtException("YouTube has no public video with the id $id.")
        val o = obj(r.body) ?: return null
        return YtVideo(id, o.s("title").orEmpty(), o.s("author_name").orEmpty(), source = "phone")
    }

    class Track(val url: String, val lang: String, val name: String, val auto: Boolean)
    class Player(val video: YtVideo?, val tracks: List<Track>, val blocked: String?)

    /** The player data the YouTube app itself asks for: details and the list of caption tracks (one small JSON request). */
    internal suspend fun player(id: String, onStatus: (String) -> Unit = {}): Player {
        val body = buildJsonObject {
            putJsonObject("context") { putJsonObject("client") { put("clientName", "ANDROID"); put("clientVersion", "20.10.38"); put("androidSdkVersion", 34); put("hl", "en") } }
            put("videoId", id)
        }.toString()
        val req = Request.Builder().url("${config.watchBase.trimEnd('/')}/youtubei/v1/player?prettyPrint=false")
            .header("User-Agent", "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip").header("Accept-Language", "en-US,en;q=0.8")
            .post(body.toRequestBody(Http.JSON)).build()
        val r = call(req, "YouTube", onStatus)
        if (r.code != 200) throw YtException("YouTube answered HTTP ${r.code}.")
        val o = obj(r.body) ?: throw YtException("YouTube sent an answer Zauric cannot read.")
        val play = o.o("playabilityStatus")
        val status = play?.s("status").orEmpty()
        val blocked = if (status.isNotBlank() && status != "OK") (play?.s("reason") ?: status) else null
        val vd = o.o("videoDetails")
        val video = vd?.let {
            YtVideo(id, it.s("title").orEmpty(), it.s("author").orEmpty(), durationSec = it.s("lengthSeconds")?.toLongOrNull(), description = it.s("shortDescription").orEmpty(), source = "phone")
        }?.takeIf { it.title.isNotBlank() }
        val tracks = (o.o("captions")?.o("playerCaptionsTracklistRenderer")?.get("captionTracks") as? JsonArray).orEmpty().mapNotNull { t ->
            val to = t as? JsonObject ?: return@mapNotNull null
            val u = to.s("baseUrl") ?: return@mapNotNull null
            val name = to.o("name")?.let { n -> n.s("simpleText") ?: ((n["runs"] as? JsonArray)?.firstOrNull() as? JsonObject)?.s("text") }.orEmpty()
            Track(u, to.s("languageCode").orEmpty(), name, to.s("kind") == "asr")
        }
        return Player(video, tracks, blocked)
    }

    /** The best caption track: hand-made ones in the user's languages first, then the spoken language (auto captions), then any. */
    fun pick(tracks: List<Track>, langs: List<String>): Track? {
        fun base(l: String) = l.substringBefore('-').lowercase()
        val want = langs.map { base(it) }
        return tracks.firstOrNull { !it.auto && base(it.lang) in want }
            ?: tracks.firstOrNull { it.auto }
            ?: tracks.firstOrNull { !it.auto }
    }

    /** Downloads a caption track and turns it into plain text. */
    internal suspend fun captions(t: Track, onStatus: (String) -> Unit = {}): String {
        val url = t.url.replace(Regex("&fmt=[a-z0-9]+"), "")
        val r = call(get(url), "the captions", onStatus)
        if (r.code != 200) throw YtException("YouTube refused the captions (HTTP ${r.code}).")
        return parseCaptions(r.body)
    }

    /** Both caption formats YouTube serves (<text start=..> and srv3 <p t=..>) to text with a [m:ss] mark about every 30 seconds. */
    fun parseCaptions(xml: String): String {
        val lines = ArrayList<Pair<Double, String>>()
        Regex("""<text\b([^>]*)>(.*?)</text>""", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { m ->
            val start = Regex("""start="([\d.]+)"""").find(m.groupValues[1])?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
            lines += start to m.groupValues[2]
        }
        if (lines.isEmpty()) Regex("""<p\b([^>]*)>(.*?)</p>""", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { m ->
            val t = Regex("""\bt="(\d+)"""").find(m.groupValues[1])?.groupValues?.get(1)?.toDoubleOrNull()?.div(1000) ?: 0.0
            lines += t to m.groupValues[2]
        }
        val sb = StringBuilder()
        var lastMark = -1000.0
        for ((at, raw) in lines) {
            val text = unescape(raw.replace(Regex("<[^>]+>"), "")).replace(Regex("\\s+"), " ").trim()
            if (text.isEmpty()) continue
            if (at - lastMark >= 30) {
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append('[').append(clock(at.toLong())).append("] ")
                lastMark = at
            } else sb.append(' ')
            sb.append(text)
        }
        return sb.toString()
    }

    /** HTML entities, twice: YouTube escapes some of them two times (&amp;#39;). */
    fun unescape(s: String): String {
        var out = s
        repeat(2) {
            if ('&' !in out) return out
            out = Regex("&(#x[0-9a-fA-F]+|#\\d+|amp|lt|gt|quot|apos|nbsp);").replace(out) { m ->
                val e = m.groupValues[1]
                when {
                    e.startsWith("#x") -> e.drop(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
                    e.startsWith("#") -> e.drop(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
                    e == "amp" -> "&"; e == "lt" -> "<"; e == "gt" -> ">"; e == "quot" -> "\""; e == "apos" -> "'"; else -> " "
                }
            }
        }
        return out
    }

    fun clock(sec: Long): String = if (sec >= 3600) "%d:%02d:%02d".format(sec / 3600, sec % 3600 / 60, sec % 60) else "%d:%02d".format(sec / 60, sec % 60)

    /** "PT1H2M3S" -> 3723 */
    fun isoSeconds(d: String): Long? {
        val m = Regex("""P(?:(\d+)D)?T?(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?""").matchEntire(d) ?: return null
        val (dd, h, mi, s) = m.destructured
        return (dd.toLongOrNull() ?: 0) * 86400 + (h.toLongOrNull() ?: 0) * 3600 + (mi.toLongOrNull() ?: 0) * 60 + (s.toLongOrNull() ?: 0)
    }

    /** Same answer from the user's gateway (aura_gateway.js GET /api/youtube). */
    internal suspend fun fromGateway(base: String, login: Pair<String, String>?, id: String, langs: List<String>, onStatus: (String) -> Unit = {}): YtVideo {
        val root = Gateway.normalize(base) ?: throw YtException("The gateway address is not valid.")
        val url = "$root/api/youtube".toHttpUrlOrNull()!!.newBuilder().addQueryParameter("v", id).addQueryParameter("lang", langs.joinToString(",")).build()
        val b = Request.Builder().url(url).header("Accept", "application/json").get()
        login?.let { (u, p) -> b.header("Authorization", okhttp3.Credentials.basic(u, p)) }
        val r = call(b.build(), "your gateway", onStatus)
        val o = obj(r.body)
        if (r.code == 404 && o?.s("error") == "not found") throw YtException("Your gateway is older and has no YouTube route yet (update aura_gateway.js).")
        if (r.code != 200 || (o?.get("ok") as? JsonPrimitive)?.booleanOrNull != true) throw YtException(o?.s("error") ?: "Your gateway answered HTTP ${r.code}.")
        val transcript = o.s("transcript").orEmpty()
        return YtVideo(
            id, o.s("title").orEmpty(), o.s("channel").orEmpty(), durationSec = o.s("lengthSeconds")?.toLongOrNull(),
            description = o.s("description").orEmpty(), transcript = transcript.take(MAX_TRANSCRIPT), transcriptLang = o.s("lang").orEmpty(),
            autoCaptions = (o["auto"] as? JsonPrimitive)?.booleanOrNull == true, cut = transcript.length > MAX_TRANSCRIPT, source = "your gateway",
            note = o.s("note").orEmpty(),
        )
    }

    // ------------------------------------------------------------ everything together

    class Options(
        val apiKey: String = "",
        /** the languages to prefer for captions, for example the app language and English */
        val langs: List<String> = listOf("en"),
        /** the user's gateway (address and login), used when the phone cannot get the video itself */
        val gateway: Pair<String, Pair<String, String>?>? = null,
        val onStatus: (String) -> Unit = {},
    )

    /** Title, channel and transcript of one video, by every way available. Throws only when nothing at all could be found. */
    suspend fun read(id: String, o: Options = Options()): YtVideo {
        cached(id + "|" + o.langs.joinToString(","))?.let { return it }
        val notes = ArrayList<String>()
        var meta: YtVideo? = null
        var transcript = ""; var lang = ""; var auto = false; var cut = false
        var reachable = true
        var noCaptions = false
        if (o.apiKey.isNotBlank()) {
            o.onStatus("Asking the YouTube API")
            meta = try { apiDetails(id, o.apiKey, o.onStatus) } catch (e: YtException) { notes += e.message.orEmpty(); null }
        }
        o.onStatus("Reading the video's captions")
        val p = try { player(id, o.onStatus) } catch (e: YtException) { if (e.network) reachable = false; notes += e.message.orEmpty(); null }
        if (p != null) {
            if (meta == null) meta = p.video
            else if (meta.durationSec == null) meta = meta.copy(durationSec = p.video?.durationSec)
            val t = pick(p.tracks, o.langs)
            if (t == null) {
                if (p.blocked != null) notes += "YouTube did not share this video's captions with the phone (${p.blocked.take(120)})."
                else { noCaptions = true; notes += "This video has no captions, so there is no transcript." }
            } else try {
                val full = captions(t, o.onStatus)
                if (full.isBlank()) notes += "The captions came back empty." else {
                    transcript = full.take(MAX_TRANSCRIPT); cut = full.length > MAX_TRANSCRIPT
                    lang = t.name.ifBlank { t.lang }; auto = t.auto
                }
            } catch (e: YtException) { if (e.network) reachable = false; notes += e.message.orEmpty() }
        }
        if (meta == null) meta = try { oembed(id, o.onStatus) } catch (e: YtException) { if (e.network) reachable = false; notes += e.message.orEmpty(); null }
        // the phone could not get the video (no signal to YouTube, blocked, or no captions for this client): the gateway tries
        val gw = o.gateway
        if (gw != null && (meta == null || (transcript.isBlank() && !noCaptions))) {
            o.onStatus("Asking your gateway")
            try {
                val g = fromGateway(gw.first, gw.second, id, o.langs, o.onStatus)
                if (meta == null || meta.title.isBlank()) meta = g.copy(transcript = "")
                if (transcript.isBlank() && g.transcript.isNotBlank()) {
                    transcript = g.transcript; lang = g.transcriptLang; auto = g.autoCaptions; cut = g.cut
                    notes.clear(); notes += "The transcript came from your gateway."
                }
            } catch (e: YtException) { notes += "Gateway: " + e.message.orEmpty() }
        }
        if (meta == null) {
            throw YtException(notes.distinct().joinToString(" ").ifBlank { "Could not read this video." }, network = !reachable)
        }
        val v = meta.copy(transcript = transcript, transcriptLang = lang, autoCaptions = auto, cut = cut,
            note = notes.distinct().filter { it.isNotBlank() }.joinToString(" "))
        if (v.title.isNotBlank()) remember(id + "|" + o.langs.joinToString(","), v)
        return v
    }

    const val SEEN = "Seen in the video (Zauric watched it, picture and sound):"

    /** The text the AI reads. */
    fun describe(v: YtVideo, maxDescription: Int = 600, seen: String = ""): String = buildString {
        append("YouTube video: ").append(v.title.ifBlank { "(title unknown)" }).append('\n')
        append("Channel: ").append(v.channel.ifBlank { "(unknown)" }).append('\n')
        append("Link: ").append(v.link).append('\n')
        val facts = listOfNotNull(v.durationSec?.let { "Length: " + clock(it) }, v.published.takeIf { it.isNotBlank() }?.let { "Published: $it" })
        if (facts.isNotEmpty()) append(facts.joinToString(" | ")).append('\n')
        val d = v.description.trim()
        if (d.isNotBlank()) append("Description: ").append(if (d.length > maxDescription) d.take(maxDescription) + "..." else d).append('\n')
        if (seen.isNotBlank()) append("\n").append(SEEN).append("\n").append(seen).append("\n")
        if (v.transcript.isNotBlank()) {
            val words = v.transcript.split(Regex("\\s+")).count { it.isNotBlank() && !it.startsWith("[") }
            append("\nTranscript (").append(listOf(v.transcriptLang.ifBlank { "captions" }, if (v.autoCaptions && !v.transcriptLang.contains("auto", true)) "auto-generated" else null).filterNotNull().joinToString(", "))
            append(", about ").append(words).append(" words):\n").append(v.transcript)
            if (v.cut) append("\n[The transcript is longer: only the first ${MAX_TRANSCRIPT / 1000}k characters are shown.]")
            append('\n')
        } else append("\nTranscript: not available.\n")
        if (v.note.isNotBlank()) append("Note: ").append(v.note).append('\n')
        append("Source: ").append(v.source.ifBlank { "phone" })
    }
}
