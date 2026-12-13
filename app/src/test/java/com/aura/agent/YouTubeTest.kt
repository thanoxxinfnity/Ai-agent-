package com.aura.agent

import com.aura.agent.net.YouTube
import com.aura.agent.net.YtException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A stand-in for YouTube (player, captions, oEmbed, Data API) and for the user's gateway, on one local server.
 * [prefix] is where it is mounted, so the same routes also work behind the test LLM server's /web/ routes.
 */
class FakeYouTube(val prefix: String = "") {
    val server = MockWebServer()
    val seen = CopyOnWriteArrayList<RecordedRequest>()
    @Volatile var playerDown = false
    @Volatile var captionsDown = false
    @Volatile var noCaptions = false
    @Volatile var privateVideo = false
    @Volatile var apiKey = "good-key"
    @Volatile var gatewayAnswer: String? = null
    val title = "How Rockets Work"
    val channel = "Space Lab"
    val words = "Rockets push gas out of the back &amp;#39;so&amp;#39; they move forward"

    fun base() = server.url(prefix).toString().trimEnd('/')

    fun reply(r: RecordedRequest, path: String): MockResponse? {
        val p = path.removePrefix(prefix)
        return when {
            p.startsWith("/youtubei/v1/player") -> when {
                playerDown -> MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                privateVideo -> json("""{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"This video is private"}}""")
                else -> json("""{"playabilityStatus":{"status":"OK"},"videoDetails":{"title":"$title","author":"$channel","lengthSeconds":"125","shortDescription":"All about rockets."},""" +
                    (if (noCaptions) """"captions":{}}""" else """"captions":{"playerCaptionsTracklistRenderer":{"captionTracks":[""" +
                        """{"baseUrl":"${base()}/api/timedtext?v=dQw4w9WgXcQ&lang=de&fmt=srv3","languageCode":"de","name":{"simpleText":"German"}},""" +
                        """{"baseUrl":"${base()}/api/timedtext?v=dQw4w9WgXcQ&lang=en&kind=asr&fmt=srv3","languageCode":"en","kind":"asr","name":{"runs":[{"text":"English (auto-generated)"}]}}]}}}"""))
            }
            p.startsWith("/api/timedtext") -> when {
                captionsDown -> MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                r.path.orEmpty().contains("fmt=") -> MockResponse().setResponseCode(400)   // the app asks for the plain format
                r.path.orEmpty().contains("lang=de") -> xml("""<transcript><text start="0">Raketen</text></transcript>""")
                else -> xml("""<?xml version="1.0" encoding="utf-8" ?><transcript><text start="1.5" dur="2">$words</text><text start="3" dur="2">and keep going.</text><text start="40.2" dur="3">In space there is no air.</text></transcript>""")
            }
            p.startsWith("/oembed") -> if (privateVideo) MockResponse().setResponseCode(401) else json("""{"title":"$title","author_name":"$channel"}""")
            p.startsWith("/youtube/v3/videos") -> if (r.requestUrl?.queryParameter("key") != apiKey)
                json("""{"error":{"code":400,"errors":[{"reason":"keyInvalid"}]}}""", 400)
                else json("""{"items":[{"snippet":{"title":"$title (API)","channelTitle":"$channel","publishedAt":"2024-05-01T10:00:00Z","description":"From the API."},"contentDetails":{"duration":"PT2M5S"}}]}""")
            p.startsWith("/api/youtube") -> gatewayAnswer?.let { json(it) } ?: json("""{"ok":false,"error":"not found"}""", 404)
            else -> null
        }
    }

    private fun json(b: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(b)
    private fun xml(b: String) = MockResponse().setHeader("Content-Type", "text/xml; charset=UTF-8").setBody(b)

    fun start(): FakeYouTube {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse { seen += request; return reply(request, request.path.orEmpty().substringBefore('?')) ?: MockResponse().setResponseCode(404) }
        }
        server.start()
        return this
    }

    /** points the app's YouTube reader at this server */
    fun use(): FakeYouTube { YouTube.config.watchBase = base(); YouTube.config.apiBase = base(); YouTube.config.backoffMs = 5; YouTube.clearCache(); return this }
    fun count(path: String) = seen.count { it.path.orEmpty().startsWith(path) }
}

class YouTubeTest {
    private lateinit var yt: FakeYouTube

    @Before fun setUp() { yt = FakeYouTube().start().use() }
    @After fun tearDown() { runCatching { yt.server.shutdown() }; YouTube.config.watchBase = "https://www.youtube.com"; YouTube.config.apiBase = "https://www.googleapis.com"; YouTube.clearCache() }

    @Test fun every_kind_of_youtube_link_gives_the_video_id() {
        val id = "dQw4w9WgXcQ"
        for (u in listOf(
            "https://www.youtube.com/watch?v=$id", "https://youtube.com/watch?feature=share&v=$id&t=42", "http://m.youtube.com/watch?v=$id",
            "https://youtu.be/$id?si=abc", "youtu.be/$id", "https://www.youtube.com/shorts/$id", "https://www.youtube.com/live/$id",
            "https://www.youtube.com/embed/$id", "https://www.youtube-nocookie.com/embed/$id", "https://music.youtube.com/watch?v=$id&list=x", id,
        )) assertEquals(u, id, YouTube.videoId(u))
        assertNull(YouTube.videoId("https://www.youtube.com/@SomeChannel"))
        assertNull(YouTube.videoId("https://example.com/watch?v=$id"))
        assertNull("an id must be exactly 11 characters", YouTube.videoId("https://youtu.be/${id}XYZ"))
        assertEquals(listOf(id, "abcdefghijk"), YouTube.links("see https://youtu.be/$id and https://www.youtube.com/watch?v=abcdefghijk, again youtu.be/$id"))
        assertTrue(YouTube.links("no video here, just https://example.com").isEmpty())
    }

    @Test fun captions_in_both_formats_become_text_with_time_marks() {
        val a = YouTube.parseCaptions("""<transcript><text start="0">Hi &amp;amp; welcome</text><text start="5">to the show</text><text start="31">Part two</text><text start="3700">Late</text></transcript>""")
        assertEquals("[0:00] Hi & welcome to the show\n[0:31] Part two\n[1:01:40] Late", a)
        val b = YouTube.parseCaptions("""<timedtext format="3"><body><p t="1000" d="900">We&amp;#39;re <s>here</s></p><p t="45000" d="1">next</p></body></timedtext>""")
        assertEquals("[0:01] We're here\n[0:45] next", b)
        assertEquals("", YouTube.parseCaptions("<transcript></transcript>"))
        assertEquals("a \"b\" <c> ' ü", YouTube.unescape("a &quot;b&quot; &lt;c&gt; &#39; &#xFC;"))
        assertEquals(125L, YouTube.isoSeconds("PT2M5S")); assertEquals(3723L, YouTube.isoSeconds("PT1H2M3S")); assertEquals(30L, YouTube.isoSeconds("PT30S"))
    }

    @Test fun without_a_key_the_phone_reads_title_channel_and_transcript() = runBlocking {
        val v = YouTube.read("dQw4w9WgXcQ", YouTube.Options(langs = listOf("hi", "en")))
        assertEquals(yt.title, v.title); assertEquals(yt.channel, v.channel); assertEquals(125L, v.durationSec)
        assertTrue(v.transcript, v.transcript.startsWith("[0:01] Rockets push gas out of the back 'so' they move forward and keep going.\n[0:40] In space"))
        assertTrue("the spoken language (auto captions) is chosen over another hand-made language", v.autoCaptions)
        assertEquals("English (auto-generated)", v.transcriptLang)
        assertEquals("no API call without a key", 0, yt.count("/youtube/v3"))
        val text = YouTube.describe(v)
        assertTrue(text, text.contains("YouTube video: How Rockets Work") && text.contains("Channel: Space Lab") && text.contains("Length: 2:05") && Regex("Transcript \\(English \\(auto-generated\\), about \\d+ words\\):").containsMatchIn(text))
    }

    @Test fun a_hand_made_caption_in_the_users_language_wins() = runBlocking {
        val v = YouTube.read("dQw4w9WgXcQ", YouTube.Options(langs = listOf("de", "en")))
        assertEquals("[0:00] Raketen", v.transcript); assertFalse(v.autoCaptions)
    }

    @Test fun with_a_key_the_details_come_from_the_api_and_a_bad_key_is_explained_but_not_fatal() = runBlocking {
        val v = YouTube.read("dQw4w9WgXcQ", YouTube.Options(apiKey = "good-key"))
        assertEquals("How Rockets Work (API)", v.title); assertEquals("2024-05-01", v.published); assertEquals("YouTube API", v.source)
        assertTrue("the transcript still comes from the captions", v.transcript.contains("Rockets push gas"))
        YouTube.clearCache()
        val bad = YouTube.read("dQw4w9WgXcQ", YouTube.Options(apiKey = "wrong"))
        assertEquals(yt.title, bad.title)
        assertTrue(bad.note, bad.note.contains("YouTube API key was refused"))
        try { runBlocking { YouTube.apiDetails("dQw4w9WgXcQ", "wrong") }; fail() } catch (e: YtException) { assertTrue(e.message!!.contains("Settings > YouTube")) }
    }

    @Test fun a_dropping_network_is_tried_again_and_said_on_the_status_line() = runBlocking {
        yt.captionsDown = true
        val lines = CopyOnWriteArrayList<String>()
        val v = YouTube.read("dQw4w9WgXcQ", YouTube.Options(onStatus = { lines += it }))
        assertEquals("the title is still there", yt.title, v.title)
        assertEquals("", v.transcript)
        assertTrue(v.note, v.note.contains("Could not reach the captions"))
        assertTrue(lines.toString(), lines.contains("Slow network: trying the captions again (2 of 3)") && lines.contains("Slow network: trying the captions again (3 of 3)"))
        assertTrue("first try + 2 retries (the HTTP client may add its own)", yt.count("/api/timedtext") >= 3)
    }

    @Test fun when_the_phone_cannot_reach_youtube_the_gateway_reads_it() = runBlocking {
        yt.playerDown = true; yt.captionsDown = true
        yt.gatewayAnswer = """{"ok":true,"title":"Via gateway","channel":"GW","lengthSeconds":"61","transcript":"[0:00] from the gateway","lang":"English","auto":true}"""
        val v = YouTube.read("dQw4w9WgXcQ", YouTube.Options(langs = listOf("hi", "en"), gateway = yt.base() to ("tejas" to "pw")))
        assertEquals("the phone's oEmbed still named it", yt.title, v.title)
        assertEquals("[0:00] from the gateway", v.transcript); assertTrue(v.autoCaptions)
        val gw = yt.seen.first { it.path.orEmpty().startsWith("/api/youtube") }
        assertEquals("/api/youtube?v=dQw4w9WgXcQ&lang=hi%2Cen", gw.path)
        assertEquals(okhttp3.Credentials.basic("tejas", "pw"), gw.getHeader("Authorization"))
    }

    @Test fun a_video_without_captions_does_not_bother_the_gateway() = runBlocking {
        yt.noCaptions = true
        val v = YouTube.read("dQw4w9WgXcQ", YouTube.Options(gateway = yt.base() to null))
        assertEquals(yt.title, v.title); assertEquals("", v.transcript)
        assertTrue(v.note.contains("no captions")); assertEquals(0, yt.count("/api/youtube"))
        assertTrue(YouTube.describe(v).contains("Transcript: not available."))
    }

    @Test fun an_older_gateway_without_the_route_is_explained() = runBlocking {
        yt.playerDown = true; yt.captionsDown = true
        val v = YouTube.read("dQw4w9WgXcQ", YouTube.Options(gateway = yt.base() to null))
        assertTrue(v.note, v.note.contains("Gateway: Your gateway is older and has no YouTube route yet"))
    }

    @Test fun a_private_video_says_so() = runBlocking {
        yt.privateVideo = true
        try { YouTube.read("dQw4w9WgXcQ"); fail("nothing could be read") } catch (e: YtException) {
            assertTrue(e.message, e.message!!.contains("private"))
        }
    }

    @Test fun asking_again_is_answered_from_memory_and_a_long_transcript_is_cut() = runBlocking {
        YouTube.read("dQw4w9WgXcQ"); YouTube.read("dQw4w9WgXcQ")
        assertEquals("the second read costs no request", 1, yt.count("/youtubei/v1/player"))
        val long = com.aura.agent.net.YtVideo("abcdefghijk", "T", "C", transcript = "x".repeat(10), cut = true)
        assertTrue(YouTube.describe(long).contains("only the first 24k characters are shown"))
    }
}
