package com.aura.agent.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File

/** One line in a task's history: what happened and when. */
@Serializable
data class TaskNote(val at: Long, val text: String)

/**
 * A task in a chat's task list: the AI writes its plan for long work as tasks and ticks them off as it goes, and the user can add
 * and tick their own. [active] is the task in the "-ing" form shown while it is being worked on ("Running the tests").
 */
@Serializable
data class ChatTask(
    val id: String,
    val subject: String,
    val description: String = "",
    val status: String = PENDING,
    val active: String = "",
    val byYou: Boolean = false,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    val notes: List<TaskNote> = emptyList(),
) {
    val done get() = status == DONE
    val working get() = status == WORKING

    companion object {
        const val PENDING = "pending"
        const val WORKING = "in_progress"
        const val DONE = "completed"
        const val DELETED = "deleted"
        val STATUSES = setOf(PENDING, WORKING, DONE)
    }
}

/** The rules of a task list, kept apart from storage so they are easy to check. Every change returns the new list. */
object TaskList {
    const val MAX = 60
    const val SUBJECT_MAX = 120
    const val DESCRIPTION_MAX = 2000
    const val HISTORY_MAX = 30

    /** the next free number: tasks are #1, #2, ... in the order they were made */
    fun nextId(list: List<ChatTask>): String = ((list.mapNotNull { it.id.toIntOrNull() }.maxOrNull() ?: 0) + 1).toString()

    private fun clean(s: String?, max: Int) = s.orEmpty().replace(Regex("\\s+"), " ").trim().take(max)

    fun status(s: String?): String? = when (s?.trim()?.lowercase()?.replace(' ', '_')?.replace('-', '_')) {
        "pending", "todo", "to_do", "open", "not_started" -> ChatTask.PENDING
        "in_progress", "working", "active", "started", "doing" -> ChatTask.WORKING
        "completed", "complete", "done", "finished" -> ChatTask.DONE
        "deleted", "delete", "removed", "remove", "cancelled", "canceled" -> ChatTask.DELETED
        else -> null
    }

    private fun who(byYou: Boolean) = if (byYou) "by you" else "by Zauric"

    private fun noted(t: ChatTask, text: String, now: Long) = t.copy(updatedAt = now, notes = (t.notes + TaskNote(now, text)).takeLast(HISTORY_MAX))

    /** a new task at the end of the list, or an error when it has no subject or the list is full */
    fun create(list: List<ChatTask>, subject: String?, description: String? = null, active: String? = null, byYou: Boolean = false, now: Long = System.currentTimeMillis()): Result<Pair<List<ChatTask>, ChatTask>> {
        val s = clean(subject, SUBJECT_MAX)
        if (s.isEmpty()) return Result.failure(IllegalArgumentException("subject required: a short title for the task"))
        if (list.size >= MAX) return Result.failure(IllegalStateException("the list already has $MAX tasks; finish or delete some first"))
        val t = ChatTask(nextId(list), s, description.orEmpty().trim().take(DESCRIPTION_MAX), ChatTask.PENDING, clean(active, SUBJECT_MAX), byYou, now, now,
            listOf(TaskNote(now, "Created " + who(byYou))))
        return Result.success((list + t) to t)
    }

    /**
     * Changes one task: its status, title, description or a note in its history. Deleting removes it. Only one task is in
     * progress at a time, so starting one puts any other back to pending.
     */
    fun update(
        list: List<ChatTask>, id: String?, status: String? = null, subject: String? = null, description: String? = null, note: String? = null,
        active: String? = null, byYou: Boolean = false, now: Long = System.currentTimeMillis(),
    ): Result<Pair<List<ChatTask>, ChatTask?>> {
        val key = id.orEmpty().trim().removePrefix("#")
        val old = list.firstOrNull { it.id == key } ?: return Result.failure(NoSuchElementException("no task #$key" + if (list.isEmpty()) " (the list is empty)" else "; the tasks are " + list.joinToString { "#" + it.id }))
        val st = if (status.isNullOrBlank()) null else (status(status) ?: return Result.failure(IllegalArgumentException("status must be pending, in_progress, completed or deleted")))
        if (st == ChatTask.DELETED) return Result.success(list.filterNot { it.id == key } to null)
        var t = old
        val s = subject?.let { clean(it, SUBJECT_MAX) }?.takeIf { it.isNotEmpty() && it != old.subject }
        if (s != null) t = noted(t.copy(subject = s), "Renamed " + who(byYou), now)
        val d = description?.trim()?.take(DESCRIPTION_MAX)?.takeIf { it != old.description }
        if (d != null) t = noted(t.copy(description = d), "Description changed " + who(byYou), now)
        active?.let { clean(it, SUBJECT_MAX) }?.takeIf { it.isNotEmpty() }?.let { t = t.copy(active = it) }
        if (st != null && st != old.status) t = noted(t.copy(status = st), when (st) {
            ChatTask.WORKING -> "Started " + who(byYou)
            ChatTask.DONE -> "Done" + if (byYou) " (ticked by you)" else ""
            else -> "Back to pending " + who(byYou)
        }, now)
        note?.trim()?.take(500)?.takeIf { it.isNotEmpty() }?.let { t = noted(t, it, now) }
        val out = list.map { o ->
            when {
                o.id == key -> t
                // one task at a time: another one in progress goes back to pending
                st == ChatTask.WORKING && o.working -> noted(o.copy(status = ChatTask.PENDING), "Paused while #$key is worked on", now)
                else -> o
            }
        }
        return Result.success(out to t)
    }

    /** the list without the finished tasks */
    fun clearDone(list: List<ChatTask>) = list.filterNot { it.done }

    fun open(list: List<ChatTask>) = list.filterNot { it.done }

    /** "3 of 7 done" */
    fun progress(list: List<ChatTask>) = "${list.count { it.done }} of ${list.size} done"

    /** the list as the AI reads it: one line per task, ids first */
    fun forModel(list: List<ChatTask>): String = if (list.isEmpty()) "The task list is empty." else list.joinToString("\n") {
        val mark = when (it.status) { ChatTask.DONE -> "[x]"; ChatTask.WORKING -> "[>]"; else -> "[ ]" }
        "#${it.id} $mark ${it.subject}" + (if (it.byYou) " (added by the user)" else "") + if (it.description.isNotBlank()) " - " + it.description.replace('\n', ' ').take(200) else ""
    } + "\n(" + progress(list) + ")"

    /** the prompt block for a chat whose list has open tasks (or "") */
    fun promptBlock(list: List<ChatTask>): String {
        if (list.isEmpty() || list.all { it.done }) return ""
        return "THIS CHAT'S TASK LIST ([x] done, [>] in progress, [ ] pending). Keep it true with task_update as you work; the user sees it live " +
            "and may have added or ticked tasks themselves:\n" + forModel(list)
    }

    /** a task the sandbox sent back, as JSON, or null when it is not one */
    fun fromServer(o: kotlinx.serialization.json.JsonObject): ChatTask? = runCatching { com.aura.agent.net.AppJsonLenient.decodeFromJsonElement(ChatTask.serializer(), o) }.getOrNull()
        ?.takeIf { it.id.isNotBlank() && it.subject.isNotBlank() }
}

/**
 * Each chat's task list, one small file per chat, loaded the first time it is asked for. The screen watches [flow]; the agent's
 * tools and the user's taps change it through [edit], one change at a time.
 */
class ChatTasks(private val dir: File) {
    private val all = MutableStateFlow<Map<String, List<ChatTask>>>(emptyMap())

    private fun file(chatId: String) = File(dir, chatId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json")

    @Synchronized fun of(chatId: String): List<ChatTask> {
        all.value[chatId]?.let { return it }
        val loaded = runCatching { com.aura.agent.net.AppJsonLenient.decodeFromString<List<ChatTask>>(file(chatId).readText()) }.getOrDefault(emptyList())
        all.value = all.value + (chatId to loaded)
        return loaded
    }

    fun flow(chatId: String): Flow<List<ChatTask>> { of(chatId); return all.map { it[chatId].orEmpty() }.distinctUntilChanged() }

    /** one change to a chat's list, saved at once; returns the new list */
    @Synchronized fun edit(chatId: String, change: (List<ChatTask>) -> List<ChatTask>): List<ChatTask> {
        val next = change(of(chatId))
        all.value = all.value + (chatId to next)
        runCatching {
            dir.mkdirs()
            if (next.isEmpty()) file(chatId).delete() else file(chatId).writeText(AppJson.encodeToString(next))
        }
        return next
    }

    /** a task as the sandbox's copy of the list now has it: put in place, or added (a clash with a task the user added meanwhile renumbers theirs) */
    fun fromSandbox(chatId: String, t: ChatTask?, deletedId: String? = null) = edit(chatId) { list ->
        val same = t?.let { n -> list.firstOrNull { it.id == n.id } }
        when {
            t == null -> if (deletedId != null) list.filterNot { it.id == deletedId } else list
            same == null -> list + t
            // the same task (made at the same moment), or one of the AI's own: the sandbox's copy is the newer one
            same.createdAt == t.createdAt || !same.byYou || t.byYou -> list.map { if (it.id == t.id) t else it }
            // a task the user added while the sandbox worked took the same number: theirs moves to the next free one
            else -> list.map { if (it.id == t.id) it.copy(id = TaskList.nextId(list + t)) else it } + t
        }.sortedBy { it.id.toIntOrNull() ?: Int.MAX_VALUE }
    }

    fun forget(chatId: String) = edit(chatId) { emptyList() }
}
