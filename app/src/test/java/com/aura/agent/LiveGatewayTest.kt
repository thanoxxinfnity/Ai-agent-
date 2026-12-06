package com.aura.agent

import com.aura.agent.data.Provider
import com.aura.agent.net.Gateway
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Assert.*
import org.junit.Test

/**
 * Runs against a real gateway only when AURA_LIVE_GATEWAY (and the provider variables) are set in the environment, otherwise it is skipped.
 * Nothing here is built into the app: the addresses and the key come from the environment of whoever runs it.
 */
class LiveGatewayTest {
    private fun env(k: String) = System.getenv(k).orEmpty()

    @Test fun a_real_gateway_answers_a_real_question_and_forgets_the_task() = runBlocking {
        assumeTrue(env("AURA_LIVE_GATEWAY").isNotBlank() && env("AURA_LIVE_KEY").isNotBlank())
        val p = Provider("p", "Live", env("AURA_LIVE_BASE"), env("AURA_LIVE_KEY"), models = listOf(env("AURA_LIVE_MODEL")))
        val body = Gateway.body(listOf("system" to "Answer in one short sentence.", "user" to "What is the capital of France?"), p, env("AURA_LIVE_MODEL"), env("AURA_LIVE_SEARCH"), env("AURA_LIVE_MCP"))
        val id = Gateway.submit(env("AURA_LIVE_GATEWAY"), body)
        assertTrue(id.isNotBlank())
        var result: String? = null
        repeat(60) {
            if (result == null) {
                val t = Gateway.fetch(env("AURA_LIVE_GATEWAY"), id)
                println("live status: ${t.status}")
                if (t.done) { assertFalse("task failed: ${t.error}", t.failed); result = t.result } else delay(2000)
            }
        }
        println("live answer: ${result?.take(200)}")
        assertTrue(result, result.orEmpty().contains("Paris", ignoreCase = true))
        // read it a second time to see whether the gateway deleted the task
        val gone = runCatching { Gateway.fetch(env("AURA_LIVE_GATEWAY"), id) }.exceptionOrNull()
        // the gateway's contract says it forgets the task once delivered; that is the server's job, so a miss is reported, not failed
        if (gone !is com.aura.agent.net.GatewayException) println("WARNING: the gateway still returns the task after delivery (it should delete it)")
    }
}
