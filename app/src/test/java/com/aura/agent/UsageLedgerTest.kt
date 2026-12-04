package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.*
import com.aura.agent.net.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

class TokenCountTest {
    private val s = MockWebServer().also { it.start() }
    @After fun stop() { s.shutdown() }
    private fun run(wire: String, body: String): Tokens {
        s.enqueue(MockResponse().setBody(body))
        var t: Tokens? = null
        val p = Provider("p", "P", s.url("/v1").toString().trimEnd('/'), "fake-test-key-not-real-0008", wire = wire)
        runBlocking { Llm.stream(p, "m", "sys", listOf(LlmMsg("user", "hi")), emptyList(), {}, maxRetries = 0, onTokens = { t = it }) }
        return t!!
    }

    @Test fun each_format_reports_the_providers_own_token_counts() {
        val chat = run("chat", """{"choices":[{"message":{"content":"hello there"}}],"usage":{"prompt_tokens":120,"completion_tokens":33}}""")
        assertEquals(120, chat.prompt); assertEquals(33, chat.completion); assertFalse(chat.estimated)
        val ant = run("anthropic", """{"type":"message","content":[{"type":"text","text":"hi"}],"usage":{"input_tokens":50,"output_tokens":7}}""")
        assertEquals(50, ant.prompt); assertEquals(7, ant.completion)
        val gem = run("gemini", """{"candidates":[{"content":{"parts":[{"text":"hi"}]}}],"usageMetadata":{"promptTokenCount":40,"candidatesTokenCount":9}}""")
        assertEquals(40, gem.prompt); assertEquals(9, gem.completion)
        val res = run("responses", """{"output":[{"type":"message","content":[{"type":"output_text","text":"hi"}]}]}""")
        assertTrue("no counts given: an estimate from the text", res.estimated && res.completion >= 1)
    }

    @Test fun prices_are_read_per_million_tokens_and_free_models_have_none() {
        val priced = Json.parseToJsonElement("""{"id":"m","pricing":{"prompt":"0.000003","completion":"0.000015"}}""").jsonObject
        val p = Pricing.pricesOf(priced)!!
        assertEquals(3.0, p[0], 1e-9); assertEquals(15.0, p[1], 1e-9)
        assertNull(Pricing.pricesOf(Json.parseToJsonElement("""{"id":"f","pricing":{"prompt":"0","completion":"0"}}""").jsonObject))
        assertNull(Pricing.pricesOf(Json.parseToJsonElement("""{"id":"x"}""").jsonObject))
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class UsageLedgerTest {
    @Test fun the_ledger_adds_tokens_and_cost_per_chat_and_in_total() {
        val m = Mock().start(); val app = Env.setup(m)
        app.extras.resetUsage(null)
        app.extras.addUsage("c1", 1000, 500, listOf(3.0, 15.0), estimated = false)        // 0.003 + 0.0075
        app.extras.addUsage("c1", 2000, 100, listOf(3.0, 15.0), estimated = true)         // 0.006 + 0.0015
        app.extras.addUsage("c2", 400, 50, null, estimated = false)                        // unknown price
        app.extras.addUsage("c2", 400, 50, null, estimated = false, free = true)           // free: costs nothing
        val c1 = app.extras.usageFor("c1")
        assertEquals(2, c1.requests); assertEquals(3000L, c1.tokensIn); assertEquals(600L, c1.tokensOut); assertEquals(0.018, c1.costUsd, 1e-9); assertTrue(c1.estimated)
        val c2 = app.extras.usageFor("c2"); assertEquals(1, c2.unpriced); assertEquals(0.0, c2.costUsd, 1e-9)
        assertEquals(4, app.extras.usageTotal().requests)
        app.extras.resetUsage("c1"); assertEquals(0, app.extras.usageFor("c1").requests); assertEquals(2, app.extras.usageTotal().requests)
        app.extras.resetUsage(null)
    }

    @Test fun a_real_run_is_counted_with_the_price_of_the_model_that_served_it() {
        val m = Mock().start(); val app = Env.setup(m)
        app.extras.resetUsage(null)
        app.store.upsertProvider(app.store.providers.value.first().copy(prices = mapOf("m" to listOf(2.0, 10.0))))
        m.script += MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
            "data: {\"choices\":[{\"delta\":{\"content\":\"all done\"}}]}\n\ndata: {\"choices\":[],\"usage\":{\"prompt_tokens\":1000000,\"completion_tokens\":100000}}\n\ndata: [DONE]\n\n")
        val r = Env.run(app, "hi")
        val u = app.extras.usageFor(r.chatId)
        assertTrue("at least the answer itself: ${u}", u.requests >= 1 && u.tokensIn >= 1_000_000 && u.tokensOut >= 100_000)
        assertEquals(2.0 + 1.0, u.costUsd, 1e-6)   // 1M in at $2 + 100k out at $10 per million
        app.extras.resetUsage(null)
    }

    @Test fun the_text_helpers_read_well() {
        assertEquals("999", com.aura.agent.ui.tokensText(999)); assertEquals("1.5k", com.aura.agent.ui.tokensText(1500)); assertEquals("25k", com.aura.agent.ui.tokensText(25_000)); assertEquals("1.20M", com.aura.agent.ui.tokensText(1_200_000))
        assertEquals("$0", com.aura.agent.ui.usdText(0.0)); assertEquals("<$0.01", com.aura.agent.ui.usdText(0.004)); assertEquals("$1.25", com.aura.agent.ui.usdText(1.249))
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class UsageUiTest : UiBase() {
    @Test fun the_chat_menu_shows_this_chats_usage_and_everything_and_can_reset() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        val app = rule.activity.application as com.aura.agent.App
        val click = { n: SemanticsNodeInteraction -> n.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle() }
        runBlocking { app.db.dao().upsertChat(ChatEntity("us1", "Usage chat", Ids.now(), Ids.now())) }
        app.extras.resetUsage(null)
        app.extras.addUsage("us1", 12_000, 3_000, listOf(1.0, 5.0), false)
        rule.runOnUiThread { vm().openChat("us1") }; rule.waitForIdle()
        click(rule.onNodeWithTag("chat-menu")); click(rule.onNodeWithTag("menu-usage"))
        assertTrue(text("This chat")); assertTrue(text("1 requests")); assertTrue(text("12k tokens in")); assertTrue(text("About $0.03"))
        click(rule.onNodeWithTag("usage-reset"))
        assertEquals(0, app.extras.usageTotal().requests)
    }
}
