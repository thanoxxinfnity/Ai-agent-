package com.aura.agent

import com.aura.agent.data.Provider
import com.aura.agent.net.Cooldowns
import com.aura.agent.net.Llm
import com.aura.agent.net.Quota
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class FreeTierSurvivalTest {
    private val p = Provider("p1", "T", "https://x.test/v1", "k", models = listOf("m"), defaultModel = "m")

    @Before @After fun clean() { Cooldowns.reset(); Quota.reset(); Quota.clock = { System.currentTimeMillis() } }

    @Test fun a_provider_that_keeps_failing_is_left_alone_for_longer_each_time_up_to_an_hour() {
        val k = "p1|m"
        val first = Cooldowns.markFailure(k)
        val second = Cooldowns.markFailure(k)
        val third = Cooldowns.markFailure(k)
        assertEquals(15_000L, first); assertEquals(30_000L, second); assertEquals(60_000L, third)
        repeat(20) { Cooldowns.markFailure(k) }
        assertEquals(3_600_000L, Cooldowns.markFailure(k))
        assertTrue(Cooldowns.remaining(k) > 3_000_000L)
    }

    @Test fun a_provider_hint_is_never_shortened_and_one_success_forgives_everything() {
        val k = "p1|m"
        assertEquals(90_000L, Cooldowns.markFailure(k, 90_000L))
        Cooldowns.succeeded(k)
        assertEquals(0L, Cooldowns.remaining(k)); assertEquals(0, Cooldowns.failures(k))
        assertEquals(15_000L, Cooldowns.markFailure(k))
    }

    @Test fun the_quota_counts_requests_per_minute_and_per_utc_day_and_resets_at_midnight() {
        var now = 86_400_000L * 100 + 1_000
        Quota.clock = { now }
        repeat(3) { Quota.request(p) }
        Quota.tokens(p, 500); Quota.tokens(p, 250)
        var s = Quota.snapshot(p)
        assertEquals(3, s.lastMinute); assertEquals(3, s.today); assertEquals(750L, s.tokensToday)
        now += 61_000
        s = Quota.snapshot(p)
        assertEquals("the minute window moved on", 0, s.lastMinute); assertEquals(3, s.today)
        now = 86_400_000L * 101 + 5
        s = Quota.snapshot(p)
        assertEquals("a new UTC day starts from zero", 0, s.today); assertEquals(0L, s.tokensToday)
    }

    @Test fun a_missing_or_retired_model_is_told_apart_from_a_wrong_address() {
        assertTrue(Llm.modelGone(404, "{\"error\":{\"message\":\"The model `gpt-9` does not exist\"}}"))
        assertTrue(Llm.modelGone(404, "models/gemini-old is not found for API version v1beta"))
        assertTrue(Llm.modelGone(410, "This model has been deprecated and is no longer available"))
        assertFalse("a wrong base URL has no model in it", Llm.modelGone(404, "Cannot POST /chat/completions"))
        assertFalse(Llm.modelGone(401, "model not found"))
        assertFalse(Llm.modelGone(400, "model parameter is deprecated"))
    }
}
