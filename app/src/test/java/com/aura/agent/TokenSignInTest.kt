package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TokenSignInTest : UiBase() {
    private fun click(n: SemanticsNodeInteraction) { n.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle() }

    @Test fun a_token_signs_in_when_the_normal_sign_in_cannot_be_reached_and_a_wrong_one_is_explained() {
        val good = "fake-test-token-not-real-0009"
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                if (request.path == "/user" && request.getHeader("Authorization") == "Bearer $good") MockResponse().setBody("""{"login":"octo-cat"}""").setHeader("X-OAuth-Scopes", "repo, workflow")
                else MockResponse().setResponseCode(401).setBody("""{"message":"Bad credentials"}""")
        }
        s.start()
        val app = vm().appRef
        app.cloudApi = s.url("/").toString().trimEnd('/')
        app.store.setGithub("", "")
        assertTrue(text("Sign in with GitHub"))
        click(rule.onNodeWithTag("token-signin-toggle"))
        rule.onNodeWithTag("token-signin-field").performTextInput("fake-test-token-wrong-0000"); click(rule.onNodeWithTag("token-signin-go"))
        val end = System.currentTimeMillis() + 6000
        while (System.currentTimeMillis() < end && rule.onAllNodesWithTag("token-signin-error").fetchSemanticsNodes().isEmpty()) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); Thread.sleep(50); rule.waitForIdle() }
        assertTrue(text("does not accept this token")); assertEquals("", app.store.githubToken.value)
        rule.onNodeWithTag("token-signin-field").performTextReplacement(good); click(rule.onNodeWithTag("token-signin-go"))
        val end2 = System.currentTimeMillis() + 6000
        while (System.currentTimeMillis() < end2 && app.store.githubToken.value.isBlank()) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); Thread.sleep(50); rule.waitForIdle() }
        assertEquals(good, app.store.githubToken.value); assertEquals("octo-cat", app.store.githubUser.value)
        s.shutdown()
        app.store.setGithub("", "")
    }
}
