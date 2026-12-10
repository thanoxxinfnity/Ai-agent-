package com.aura.agent

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.net.Llm
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

class WireRulesTest {
    @Test fun the_error_text_decides_which_api_style_to_try_next() {
        assertTrue(Llm.wantsOtherWire(false, 400, """{"error":{"code":"chat_completions_disabled","message":"use /v1/responses"}}"""))
        assertTrue(Llm.wantsOtherWire(false, 404, "404 page not found"))
        assertTrue(Llm.wantsOtherWire(true, 404, "404 page not found"))
        assertTrue(Llm.wantsOtherWire(true, 400, "this endpoint only supports /chat/completions"))
        assertFalse("a client restriction is not a wire problem", Llm.wantsOtherWire(false, 403, """{"error":{"code":"client_not_allowed"}}"""))
        assertFalse(Llm.wantsOtherWire(false, 401, "bad key")); assertFalse(Llm.wantsOtherWire(false, 429, "slow down")); assertFalse(Llm.wantsOtherWire(false, 503, "x"))
        assertFalse(Llm.wantsOtherWire(false, 400, "model not found"))
    }
}

class WireNegotiationRulesTest {
    @Test fun errors_name_the_style_the_server_wants() {
        assertEquals("anthropic", Llm.nextWire("chat", setOf("chat"), 400, "this endpoint expects the Anthropic Messages format at /v1/messages"))
        assertEquals("gemini", Llm.nextWire("chat", setOf("chat"), 404, "models/x:generateContent is the method to call"))
        assertEquals("responses", Llm.nextWire("chat", setOf("chat"), 404, "not found"))
        assertNull("a style already tried is not tried again", Llm.nextWire("responses", setOf("chat", "responses"), 404, "not found"))
        assertNull(Llm.nextWire("chat", setOf("chat"), 401, "use /v1/messages")); assertNull(Llm.nextWire("chat", setOf("chat"), 503, "use /v1/messages"))
    }

    @Test fun a_field_the_server_refuses_by_name_is_found_but_never_an_essential_one() {
        assertEquals("tools", Llm.offendingField(400, """{"error":{"message":"Unrecognized request argument supplied: tools"}}""".replace("argument supplied: tools", "argument supplied: 'tools'")))
        assertEquals("stream_options", Llm.offendingField(422, """{"detail":[{"type":"extra_forbidden","loc":["body","stream_options"],"msg":"Extra inputs are not permitted"}]}"""))
        assertEquals("reasoning_effort", Llm.offendingField(400, """{"error":{"message":"Unknown parameter","param":"reasoning_effort"}}"""))
        assertNull(Llm.offendingField(400, """{"error":{"message":"Invalid value for 'model'"}}"""))
        assertNull(Llm.offendingField(401, """{"error":"unknown 'tools'"}"""))
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AdaptiveWireTest {
    @Test fun a_server_that_refuses_a_field_gets_the_same_request_without_it_and_answers() {
        val m = Mock().start(); val app = Env.setup(m)
        m.script += MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Unrecognized request argument supplied: 'tools'"}}""")
        val r = Env.run(app)
        assertEquals("ok", r.lastAssistant.content)
        assertFalse(r.lastAssistant.isError)
        val main = m.bodies.filter { it.first.startsWith("POST /v1/chat/completions") }
        assertTrue("first try carried tools", main.first().second.contains("\"tools\""))
        assertFalse("the retry left them out", main[1].second.contains("\"tools\""))
    }

    @Test fun a_server_that_disabled_chat_completions_is_switched_to_responses_and_remembered() {
        val m = Mock().start(); val app = Env.setup(m)
        m.script += MockResponse().setResponseCode(400).setBody("""{"error":{"code":"chat_completions_disabled","message":"use /v1/responses instead"}}""")
        val r = Env.run(app)
        assertEquals("responses ok", r.lastAssistant.content)
        assertFalse(r.lastAssistant.isError)
        assertEquals("one try on chat, then the same request on responses", 1, m.mainRequests.size - m.log.count { it.startsWith("POST /v1/responses") })
        assertTrue(m.log.any { it.startsWith("POST /v1/responses") })
        assertEquals("responses", app.store.providers.value.first().wire)
    }

    @Test fun a_restricted_client_error_is_not_worked_around() {
        val m = Mock().start(); val app = Env.setup(m)
        m.script += MockResponse().setResponseCode(403).setBody("""{"error":{"code":"client_not_allowed","message":"only coding clients","type":"permission_error"}}""")
        val e = Env.run(app).lastAssistant
        assertTrue(e.content, e.isError && e.content.contains("blocks chat apps"))
        assertFalse("no second style is tried and nothing pretends to be another client", m.log.any { it.startsWith("POST /v1/responses") })
        assertEquals(1, m.mainRequests.size)
    }
}
