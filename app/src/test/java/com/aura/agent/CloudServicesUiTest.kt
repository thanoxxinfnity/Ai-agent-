package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.net.Web
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CloudServicesUiTest : UiBase() {
    private val ex get() = vm().extras
    private fun open() {
        if (rule.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()) { rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle() }
        ex.setGatewayUrl(""); ex.setSearch("", ""); ex.setCloudMcpUrl("")
        rule.runOnUiThread { vm().go(Route.Settings) }; rule.waitForIdle()
    }
    private fun scrollTo(tag: String) { settingsList().performScrollToNode(hasTestTag(tag)); rule.waitForIdle() }
    private fun click(n: SemanticsNodeInteraction) { n.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle() }
    @After fun cleanup() { runCatching { ex.setGatewayUrl(""); ex.setSearch("", ""); ex.setCloudMcpUrl("") } }

    @Test fun all_three_start_empty_and_only_dummy_examples_are_shown() {
        open(); scrollTo("gateway-url")
        assertEquals("", ex.gatewayUrl.value); assertEquals("", ex.searchUrl.value); assertEquals("", ex.cloudMcpUrl.value)
        assertNull("no search service is built in", Web.custom)
        assertTrue(text("Cloud Agent Gateway URL")); assertTrue(text("https://your-gateway-name.workers.dev"))
        scrollTo("search-url"); assertTrue(text("Cloud Web Search URL")); assertTrue(text("https://your-search-api.workers.dev"))
        scrollTo("mcp-url"); assertTrue(text("Cloud Browser MCP URL")); assertTrue(text("https://your-browser-mcp.workers.dev/sse"))
    }

    @Test fun saving_keeps_each_users_own_three_addresses() {
        open(); scrollTo("gateway-url")
        rule.onNodeWithTag("gateway-url").performTextInput("https://gw.test.example")
        scrollTo("search-url"); rule.onNodeWithTag("search-url").performTextInput("https://search.test.example/search")
        scrollTo("mcp-url"); rule.onNodeWithTag("mcp-url").performTextInput("https://browser.test.example/sse")
        scrollTo("cloud-save"); click(rule.onNodeWithTag("cloud-save"))
        assertEquals("https://gw.test.example", ex.gatewayUrl.value)
        assertEquals("https://search.test.example/search", ex.searchUrl.value)
        assertEquals("https://browser.test.example/sse", ex.cloudMcpUrl.value)
        assertEquals("https://search.test.example/search", Web.custom?.url)
    }

    @Test fun an_unsafe_gateway_address_is_refused_and_nothing_is_saved() {
        open(); scrollTo("gateway-url")
        rule.onNodeWithTag("gateway-url").performTextInput("http://gw.test.example")
        scrollTo("cloud-save"); click(rule.onNodeWithTag("cloud-save"))
        assertTrue(text("must start with https")); assertEquals("", ex.gatewayUrl.value)
    }
}
