package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.SandboxWindow
import com.aura.agent.data.ChatEntity
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import com.aura.agent.data.Provider
import com.aura.agent.net.Llm
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** With a sandbox connected the work runs there: on by default, every kind of model can run there, and a lost sandbox is waited for. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SandboxFirstTest {
    @Test fun the_sandbox_runs_the_work_by_default() {
        val app = ApplicationProvider.getApplicationContext<App>()
        assertTrue(app.extras.windowMode.value)
        // it is no switch any more: an "off" from an older version no longer counts
        app.extras.setWindowMode(false)
        assertTrue(com.aura.agent.data.Extras(app).windowMode.value)
        app.extras.setWindowMode(true)
    }

    @Test fun gemini_anthropic_and_openai_style_models_all_run_on_the_sandbox() {
        fun spec(p: Provider, m: String) = Llm.windowSpec(p, m)
        val gem = spec(Provider("g", "Gemini", "https://generativelanguage.googleapis.com/v1beta", "AQ.Ab8RN6FAKEFAKEFAKE", wire = "gemini"), "models/gemini-2.5-flash")!!
        assertEquals("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions", gem["url"]!!.jsonPrimitive.content)
        assertEquals("gemini-2.5-flash", gem["model"]!!.jsonPrimitive.content)
        val gh = gem["headers"]!!.jsonObject
        assertEquals("Bearer AQ.Ab8RN6FAKEFAKEFAKE", gh["Authorization"]!!.jsonPrimitive.content)
        assertNull("that address refuses a key in Google's own header", gh["x-goog-api-key"])
        // when the phone makes the call for the sandbox, it finds the provider at that address, and the one that has a key
        val g = Provider("g", "Gemini", "https://generativelanguage.googleapis.com/v1beta", "AIzaFAKE", wire = "gemini")
        assertEquals("g", Llm.providerAt(listOf(g.copy(id = "empty", apiKey = ""), g), gem["url"]!!.jsonPrimitive.content)!!.id)
        assertNull(Llm.providerAt(listOf(g), "https://integrate.api.nvidia.com/v1/chat/completions"))
        val ant = spec(Provider("a", "Anthropic", "https://api.anthropic.com", "sk-ant-FAKE", wire = "anthropic"), "claude-x")!!
        assertEquals("https://api.anthropic.com/v1/chat/completions", ant["url"]!!.jsonPrimitive.content)
        assertEquals("Bearer sk-ant-FAKE", ant["headers"]!!.jsonObject["Authorization"]!!.jsonPrimitive.content)
        val nv = spec(Provider("n", "NVIDIA", "https://integrate.api.nvidia.com/v1", "nvapi-FAKE"), "meta/llama")!!
        assertEquals("https://integrate.api.nvidia.com/v1/chat/completions", nv["url"]!!.jsonPrimitive.content)
        // a proxy that only speaks the Anthropic format has no address the sandbox can use
        assertNull(spec(Provider("x", "Proxy", "https://api.example.com/anthropic", "k", wire = "anthropic"), "m"))
    }

    @Test fun a_sandbox_that_does_not_answer_is_waited_for_and_the_phone_never_takes_over() {
        val app = ApplicationProvider.getApplicationContext<App>()
        app.store.setSupabase("", "", false)
        app.store.upsertProvider(Provider("p", "T", "https://integrate.api.nvidia.com/v1", "nvapi-FAKE", models = listOf("m"), defaultModel = "m"))
        app.store.select("p", "m")
        app.extras.setSandboxUrl("http://127.0.0.1:1")   // nothing listens there: the sandbox is down
        var scheduled = 0
        app.window.schedule = { scheduled++ }
        val dao = app.db.dao(); val id = Ids.id()
        runBlocking {
            dao.upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now()))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "build the app", Ids.now()))
            // signal, but no sandbox: it waits and keeps reconnecting
            app.window.online = { true }
            app.window.submit(id)
            assertEquals(SandboxWindow.RECONNECTING, app.window.pending(id)!!.content)
            assertNull("not sent anywhere yet", app.window.pending(id)!!.toolCallId)
            // no signal at all: the same task waits for signal
            app.window.online = { false }
            assertFalse(app.window.poll(id))
            assertEquals(SandboxWindow.WAITING, app.window.pending(id)!!.content)
        }
        assertTrue("a background retry is scheduled", scheduled >= 1)
        assertFalse("the phone never runs it itself", app.runner.isActive(id))
        app.extras.setSandboxUrl("")
    }
}
