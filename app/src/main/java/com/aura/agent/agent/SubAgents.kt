package com.aura.agent.agent

import com.aura.agent.App
import com.aura.agent.net.LlmRouter
import com.aura.agent.net.LlmMsg
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.withPermit

/** Lightweight read-only research workers. Their transcripts are thrown away; only a concise summary returns. */
class SubAgents(private val app: App) {
    private val defs get() = Tools.defs.filter { it.name in ToolsPro.READ_ONLY }

    /**
     * Splits the work: up to [Swarm.MAX_TASKS] tasks run in parallel (2 or 3 at a time, by the phone's memory), each worker is stopped if it takes too long,
     * one worker failing never loses the others, and the answers come back merged into one report.
     */
    suspend fun run(tasks: List<String>, parent: ToolCtx): String = coroutineScope {
        val todo = tasks.map { it.trim() }.filter { it.isNotBlank() }
        val start = todo.take(Swarm.MAX_TASKS)
        val gate = kotlinx.coroutines.sync.Semaphore(maxParallel)
        val results = start.mapIndexed { i, t ->
            async {
                gate.withPermit {
                    try {
                        val text = kotlinx.coroutines.withTimeout(Swarm.WORKER_TIMEOUT_MS) { runOne(t, parent) }
                        Swarm.Result(i, t, text, Swarm.Result.Status.OK)
                    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                        Swarm.Result(i, t, "The worker was stopped after ${Swarm.WORKER_TIMEOUT_MS / 1000} seconds.", Swarm.Result.Status.TIMEOUT)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Swarm.Result(i, t, "The worker failed: ${e.message ?: e.javaClass.simpleName}", Swarm.Result.Status.FAILED)
                    }
                }
            }
        }.awaitAll()
        Swarm.merge(results, skipped = todo.size - start.size)
    }

    /** how many workers may run at the same time on this phone (tests set it) */
    @Volatile var maxParallel: Int = Swarm.parallelism(app)

    private suspend fun runOne(task: String, parent: ToolCtx): String {
        val ctx = ToolCtx(app, parent.chatId, parent.turnId, parent.cloud, parent.outDir, RunState(), readOnly = true, approve = { _, _ -> false }, activeRepo = parent.activeRepo)
        val msgs = ArrayList<LlmMsg>().apply { add(LlmMsg("user", task)) }
        var lastText = ""
        repeat(MAX_STEPS) {
            val sb = StringBuilder()
            val calls = LlmRouter.stream(app.store, WORKER_SYSTEM, msgs, defs) { sb.append(it) }
            lastText = sb.toString()
            if (calls.isEmpty()) return lastText.trim().take(1800).ifBlank { "(worker returned nothing)" }
            msgs += LlmMsg("assistant", lastText, calls)
            for (c in calls) msgs += LlmMsg("tool", Tools.execute(ctx, c.name, c.args).take(3500), toolCallId = c.id, toolName = c.name)
        }
        return ("Worker ran out of steps. Last notes: " + lastText.trim()).take(1800)
    }

    companion object {
        const val MAX_STEPS = 8
        const val WORKER_SYSTEM = "You are a read-only research worker for a coding agent. Use search_code and find_files first, then read_lines for only the relevant lines. " +
            "You cannot change anything. Finish with a concise summary (under 250 words) listing file paths, line numbers and what matters for the task. No emoji."
    }
}
