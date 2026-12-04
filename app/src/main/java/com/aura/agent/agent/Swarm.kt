package com.aura.agent.agent

import android.app.ActivityManager
import android.content.Context

/**
 * The rules and the merge of the parallel worker swarm: how many workers may run at once on this phone, and how their answers are combined.
 * The workers themselves are in [SubAgents]; they can only read and research, so a task split across them never changes anything by itself.
 */
object Swarm {
    const val MAX_TASKS = 6
    const val WORKER_TIMEOUT_MS = 150_000L

    /** One worker's outcome. */
    class Result(val index: Int, val task: String, val text: String, val status: Status) {
        enum class Status { OK, FAILED, TIMEOUT }
    }

    /** At most this many workers run at the same time: 2 on a phone with little memory (every worker keeps its own conversation), otherwise 3. */
    fun parallelism(ctx: Context?): Int {
        val am = ctx?.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val low = am?.isLowRamDevice == true || (am?.memoryClass ?: 256) < 192
        return if (low) 2 else 3
    }

    private val fileRef = Regex("""(?<![\w/.-])((?:[\w.-]+/)+[\w.-]+\.[A-Za-z0-9]{1,6})(?::(\d+))?""")

    /** Files that two or more workers (or one worker twice) pointed at, most mentioned first: the places most worth reading. */
    fun commonFiles(results: List<Result>, max: Int = 12): List<Pair<String, Int>> {
        val count = LinkedHashMap<String, Int>()
        for (r in results) fileRef.findAll(r.text).map { it.groupValues[1] }.distinct().forEach { count[it] = (count[it] ?: 0) + 1 }
        return count.entries.sortedByDescending { it.value }.take(max).map { it.key to it.value }
    }

    /** The combined report the main agent receives: a status line, each worker's summary under its task, and the files several workers agree on. */
    fun merge(results: List<Result>, skipped: Int = 0): String {
        val ok = results.count { it.status == Result.Status.OK }
        val b = StringBuilder("Swarm finished: $ok of ${results.size} workers answered")
        if (skipped > 0) b.append(", $skipped task(s) were not started (the limit is $MAX_TASKS)")
        b.append(".\n")
        results.sortedBy { it.index }.forEach { r ->
            b.append("\n### Worker ${r.index + 1}: ${r.task.take(80)}")
            when (r.status) { Result.Status.OK -> {}; Result.Status.FAILED -> b.append(" (failed)"); Result.Status.TIMEOUT -> b.append(" (took too long and was stopped)") }
            b.append('\n').append(r.text.trim()).append('\n')
        }
        val shared = commonFiles(results).filter { it.second > 1 }
        if (shared.isNotEmpty()) b.append("\nMentioned by more than one worker (read these first): ").append(shared.joinToString(", ") { "${it.first} (x${it.second})" }).append('\n')
        val failed = results.filter { it.status != Result.Status.OK }
        if (failed.isNotEmpty()) b.append("\nNot answered: ").append(failed.joinToString("; ") { "worker ${it.index + 1}" }).append(". Ask again with a narrower task or do it yourself.")
        return b.toString().trimEnd()
    }
}
