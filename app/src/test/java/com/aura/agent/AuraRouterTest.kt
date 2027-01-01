package com.aura.agent

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.net.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.*

/** The built-in model: silent failover, cooldowns, the daily counter, and only plain words for the user. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AuraRouterTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private var time = ZonedDateTime.of(2026, 12, 31, 10, 0, 0, 0, zone)
    private val servers = ArrayList<MockWebServer>()
    private var net = true
    private fun prefs() = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("aura_router_test", 0)
    private fun server(vararg r: MockResponse) = MockWebServer().also { s -> r.forEach(s::enqueue); s.start(); servers += s }
    private fun says(t: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"choices\":[{\"delta\":{\"content\":\"$t\"}}]}\n\ndata: [DONE]\n\n")
    private fun code(c: Int, b: String = "{\"error\":{\"message\":\"secret upstream text\"}}") = MockResponse().setResponseCode(c).setBody(b)
    private fun busy(after: Int? = null) = code(429).apply { after?.let { setHeader("Retry-After", it) } }

    /** a = the first server (heaviest, so it is asked first), b, c ... after it */
    private fun router(vararg s: MockWebServer, tier: (Int) -> Int = { 1 }, timeout: Int = 10, limit: Int = 28_800, models: Int = 1): AuraRouter {
        val hosts = s.mapIndexed { i, w -> RouteHost("h$i", w.url("/v1").toString(), tier = tier(i), weight = 100 / (i * 10 + 1), timeout = timeout, models = List(models) { RouteModel("m$i-$it", 100_000) }) }
        return AuraRouter(Json.encodeToString(RouteConfig.serializer(), RouteConfig(1, limit = limit, hosts = hosts)), prefs(), { Clock.fixed(time.toInstant(), zone) }, online = { net })
    }
    private fun ask(r: AuraRouter): String { val sb = StringBuilder(); runBlocking { r.stream("s", listOf(LlmMsg("user", "hi")), emptyList(), { sb.append(it) }) }; return sb.toString() }
    private fun fails(r: AuraRouter): String = try { ask(r); fail("no error"); "" } catch (e: LlmError) { e.message!! }

    @After fun end() { servers.forEach { runCatching { it.shutdown() } }; prefs().edit().clear().commit() }

    @Test fun a_busy_endpoint_is_passed_over_silently_and_rests_5_to_15_minutes() {
        val a = server(busy(), says("back")); val b = server(says("Hello"), says("Again"))
        val r = router(a, b)
        assertEquals("Hello", ask(r)); assertEquals(1, a.requestCount); assertEquals(1, r.used.value)
        val rest = r.healthOf("h0").cooldownUntil - time.toInstant().toEpochMilli()
        assertTrue("$rest", rest in 5 * 60_000L..15 * 60_000L)
        assertEquals("Again", ask(r)); assertEquals("it rests", 1, a.requestCount)
        // the rest is remembered when the app starts again, and ends
        assertTrue(router(a, b).healthOf("h0").cooldownUntil > 0)
        time = time.plusMinutes(16); assertEquals("back", ask(router(a, b)))
    }

    @Test fun a_long_retry_after_is_capped_at_15_minutes() {
        val r = router(server(busy(86_400)), server(says("ok"))); ask(r)
        assertEquals(15 * 60_000L, r.healthOf("h0").cooldownUntil - time.toInstant().toEpochMilli())
    }

    @Test fun empty_broken_and_failing_answers_move_on_too() {
        for (bad in listOf(says(""), code(503), code(401), code(404), MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START), MockResponse().setHeader("Content-Type", "text/html").setBody("<html>check</html>"),
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"error\":{\"message\":\"boom\"}}\n\n"))) {
            prefs().edit().clear().commit()
            assertEquals("fine", ask(router(server(bad), server(says("fine")))))
        }
    }

    @Test fun a_slow_endpoint_is_left_before_its_first_word() {
        val t = System.currentTimeMillis()
        assertEquals("quick", ask(router(server(says("late").setHeadersDelay(8, java.util.concurrent.TimeUnit.SECONDS)), server(says("quick")), timeout = 1)))
        assertTrue(System.currentTimeMillis() - t < 6000)
    }

    @Test fun at_most_four_attempts_then_one_plain_message() {
        val all = List(6) { server(code(500), code(500)) }
        val r = router(*all.toTypedArray())
        assertEquals("Zauric 1.0 is experiencing a temporary service issue. Please try again in a moment.", fails(r))
        assertEquals(4, all.sumOf { it.requestCount }); assertEquals("only answers count", 0, r.used.value); assertEquals("", r.note.value)
    }

    @Test fun the_slow_tier_is_used_only_when_the_others_rest() {
        val slow = server(says("slow")); val quick = server(says("1"), says("2"), busy())
        val r = router(slow, quick, tier = { if (it == 0) 3 else 1 })
        assertEquals("1", ask(r)); assertEquals("2", ask(r)); assertEquals(0, slow.requestCount)
        assertEquals("slow", ask(r))
    }

    @Test fun offline_and_refused_messages_have_their_own_words() {
        net = false; val a = server(says("x")); val r = router(a)
        assertEquals("No internet connection. Please check your network and try again.", fails(r))
        assertEquals(0, a.requestCount); assertEquals("a dead network is nobody's fault", 0L, r.healthOf("h0|m0-0").cooldownUntil)
        net = true
        assertEquals("Couldn't process this message. Please rephrase and try again.", fails(router(server(code(400)), server(code(400)))))
    }

    @Test fun the_counter_counts_answers_and_starts_again_at_local_midnight() {
        val r = router(server(*Array(3) { says("a") }))
        ask(r); ask(r); assertEquals(2, r.refresh())
        time = time.withHour(23).withMinute(59); assertEquals(2, r.refresh()); assertEquals(60_000L, r.msToMidnight())
        time = time.plusMinutes(1); assertEquals(0, r.refresh()); ask(r); assertEquals(1, r.used.value)
    }

    @Test fun at_28_800_the_message_names_tomorrow() {
        val a = server(says("last"), says("new day")); val r = router(a)
        prefs().edit().putString("day", time.toLocalDate().toString()).putInt("used", 28_799).commit()
        assertEquals("last", ask(r)); assertEquals(28_800, r.used.value); assertTrue(r.isExhausted())
        assertEquals("Your quota has been exhausted. Please wait until 1 January 2027.", fails(r)); assertEquals("nothing was sent", 1, a.requestCount)
        time = time.plusDays(1).withHour(0); assertFalse(r.isExhausted()); assertEquals("new day", ask(r))
    }

    @Test fun a_sandbox_task_is_answered_through_the_phone() = runBlocking {
        val r = router(server(busy()), server(says("from here")))
        val body = """{"model":"Zauric 1.0","stream":true,"messages":[{"role":"user","content":"hi"}]}"""
        val (code, text) = r.post(body)
        assertEquals(200, code); assertTrue(text, "from here" in text && text.startsWith("data:"))
        assertEquals("\"m1-0\"", Json.parseToJsonElement(servers[1].takeRequest().body.readUtf8()).jsonObject["model"].toString())
        val (c2, t2) = router(server(code(500))).also { prefs() }.post(body)
        assertEquals(503, c2); assertTrue(AuraOne.BUSY in t2)
    }

    @Test fun a_pictures_needs_a_model_that_sees_and_a_long_chat_a_big_one() {
        val cfg = RouteConfig(1, hosts = listOf(RouteHost("x", "https://x.example/v1", weight = 50, models = listOf(RouteModel("small", 1000), RouteModel("big", 100_000))), RouteHost("y", "https://y.example/v1", models = listOf(RouteModel("eyes", 100_000, vision = true)))))
        val r = AuraRouter(Json.encodeToString(RouteConfig.serializer(), cfg), prefs())
        repeat(5) { assertEquals("eyes", r.next(100, true, emptySet(), emptySet())!!.model.id); assertNotEquals("small", r.next(50_000, false, emptySet(), emptySet())!!.model.id) }
        assertNull(r.next(900_000, false, emptySet(), emptySet()))
    }

    @Test fun a_live_list_adds_free_models_and_drops_gone_ones() {
        val r = router(server()); val h = RouteHost("k", "https://k.example/v1", sync = "free", models = listOf(RouteModel("old:free"), RouteModel("auto/free")))
        val list = listOf("auto/free", "new/one:free", "paid/two", "some/embed:free", "x/lfm-3-1.7b:free", "x/gemma-4b:free", "x/big-120b:free").map { buildJsonObject { put("id", it); put("context_length", 200_000) } }
        assertEquals(listOf("auto/free", "new/one:free", "x/big-120b:free"), r.merge(h, list).map { it.id })
        assertEquals(listOf("auto/free"), r.merge(h.copy(sync = "drop"), list).map { it.id })
    }

    @Test fun the_bundled_list_is_valid_and_no_outside_name_reaches_the_screens() {
        val cfg = Json { ignoreUnknownKeys = true }.decodeFromString(RouteConfig.serializer(), File("src/main/assets/providers.json").readText())
        assertTrue(cfg.usable()); assertEquals(28_800, cfg.limit); assertTrue(cfg.hosts.count { it.on } >= 5)
        val mine = listOf(AuraOne.BUSY, AuraOne.OFFLINE, AuraOne.INPUT, AuraOne.CONNECTING, AuraOne.RETRYING, AuraOne.exhausted(time.toLocalDate()), AuraOne.provider.toString())
        val ui = (File("src/main/java/com/aura/agent/ui").listFiles()!!.filter { it.name in listOf("Chat.kt", "Settings.kt") } + File("src/main/res/values/strings.xml")).map { it.readText() }
        for (h in cfg.hosts) {
            val host = java.net.URI(h.base).host
            for (t in mine + ui) { assertFalse(host, host in t); if (h.id in listOf("blockrun", "grex", "llm7", "ovh", "wiki", "horde", "apisfree", "opencode", "airforce")) assertFalse(h.id, Regex("\"[^\"\\n]*\\b${h.id}", RegexOption.IGNORE_CASE).containsMatchIn(t) && h.id != "wiki") }
            for (m in h.models) for (t in ui) assertFalse(m.id, m.id.length > 6 && m.id in t)
        }
    }

    @Test fun an_error_of_a_sandbox_task_is_put_in_plain_words() {
        assertEquals(AuraOne.BUSY, AuraOne.clean("The AI provider answered HTTP 503: {\"error\":1}"))
        assertEquals(AuraOne.OFFLINE, AuraOne.clean("x: " + AuraOne.OFFLINE + " y")); assertEquals("Stopped by you.", AuraOne.clean("Stopped by you."))
        assertEquals("Your quota has been exhausted. Please wait until 1 January 2027.", AuraOne.clean("HTTP 403: Your quota has been exhausted. Please wait until 1 January 2027.\"}"))
    }
}
