package com.aura.agent

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

class SwarmMergeTest {
    private fun r(i: Int, text: String, s: Swarm.Result.Status = Swarm.Result.Status.OK) = Swarm.Result(i, "task $i", text, s)

    @Test fun the_merged_report_has_every_worker_the_shared_files_and_the_failures() {
        val out = Swarm.merge(listOf(
            r(0, "Login is in app/src/Login.kt:42 and uses app/src/Session.kt:10"),
            r(1, "The session is stored by app/src/Session.kt and read in app/src/Home.kt:7"),
            r(2, "The worker was stopped after 150 seconds.", Swarm.Result.Status.TIMEOUT),
            r(3, "The worker failed: boom", Swarm.Result.Status.FAILED),
        ), skipped = 2)
        assertTrue(out, out.startsWith("Swarm finished: 2 of 4 workers answered, 2 task(s) were not started (the limit is ${Swarm.MAX_TASKS})."))
        assertTrue(out.contains("### Worker 1: task 0") && out.contains("### Worker 3: task 2 (took too long and was stopped)") && out.contains("### Worker 4: task 3 (failed)"))
        assertTrue("a file two workers found is pointed out", out.contains("Mentioned by more than one worker (read these first): app/src/Session.kt (x2)"))
        assertTrue(out.contains("Not answered: worker 3; worker 4"))
        assertEquals(listOf("app/src/Session.kt" to 2), Swarm.commonFiles(listOf(r(0, "app/src/Session.kt:10"), r(1, "app/src/Session.kt and app/src/Home.kt"))).filter { it.second > 1 })
        assertEquals("one worker repeating a file is not agreement", emptyList<Pair<String, Int>>(), Swarm.commonFiles(listOf(r(0, "a/b.kt a/b.kt a/b.kt"))).filter { it.second > 1 })
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SwarmRunTest {
    @Test fun parallelism_is_small_on_every_phone_and_tasks_beyond_the_limit_are_reported_not_silently_dropped() {
        val m = Mock().start(); val app = Env.setup(m)
        val p = Swarm.parallelism(app); assertTrue("$p", p in 2..3)
        val many = (1..9).joinToString(",") { "\"question number $it\"" }
        m.script += m.tool("delegate", "{\"tasks\":[$many]}")
        m.script += m.text("merged and done")
        val r = Env.run(app, "investigate everything")
        val d = r.tools.first { it.toolName == "delegate" }
        assertTrue(d.content, d.content.contains("were not started") && d.content.contains("Swarm finished:"))
        assertEquals("workers ran in parallel groups no bigger than the limit", true, d.content.contains("### Worker ${Swarm.MAX_TASKS}:") && !d.content.contains("### Worker ${Swarm.MAX_TASKS + 1}:"))
    }
}
