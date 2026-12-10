package com.aura.agent.agent

import kotlinx.coroutines.*
import java.util.concurrent.ConcurrentHashMap

/**
 * Background sub-agent jobs: the main agent starts research workers, keeps working (writing code, running tools), and collects the merged
 * report when it needs it. Only a few jobs live at a time and each is stopped after a time limit, so a forgotten job cannot keep the phone busy.
 */
object BackgroundWork {
    private const val MAX_JOBS = 3
    private const val LIMIT_MS = Swarm.WORKER_TIMEOUT_MS + 30_000
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Deferred<String>>()
    private var n = 0

    @Synchronized
    fun start(work: suspend () -> String): String {
        // the oldest finished jobs make room first, then the oldest running one is stopped
        if (jobs.size >= MAX_JOBS) jobs.entries.sortedBy { it.key }.firstOrNull { it.value.isCompleted }?.let { jobs.remove(it.key) }
        if (jobs.size >= MAX_JOBS) jobs.entries.minByOrNull { it.key }?.let { it.value.cancel(); jobs.remove(it.key) }
        val id = "job" + (++n)
        jobs[id] = scope.async {
            try { withTimeout(LIMIT_MS) { work() } } catch (e: TimeoutCancellationException) { "The background workers were stopped after ${LIMIT_MS / 1000} seconds." }
            catch (e: CancellationException) { throw e } catch (e: Exception) { "The background workers failed: ${e.message ?: e.javaClass.simpleName}" }
        }
        return id
    }

    suspend fun collect(id: String): String {
        val d = jobs[id] ?: return "ERROR: no background job $id (it was already collected, or never started)"
        return try { d.await().also { jobs.remove(id) } } catch (e: CancellationException) { if (d.isCancelled) { jobs.remove(id); "ERROR: job $id was stopped" } else throw e }
    }

    fun cancelAll() { jobs.values.forEach { it.cancel() }; jobs.clear() }
}
