package com.aura.agent.agent

import com.aura.agent.App
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import com.aura.agent.net.CloudClient
import com.aura.agent.net.Llm
import com.aura.agent.net.LlmError
import com.aura.agent.net.TaskGone
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Window mode: the user's own sandbox is the server and this phone is only a window onto it. A message is sent to the sandbox as a task;
 * the sandbox runs the whole agent loop (model calls, commands, files) and keeps going whatever the phone's signal does. The phone asks
 * for new events (every 2 seconds while the chat is open, and by WorkManager when the network is back) and shows them as chat messages.
 * The waiting state is a status row (role "switch", tool name "window", tool call id = the sandbox task id, tool args = how many events were read).
 * Every message made from an event has a fixed id, so reading the same events twice never duplicates anything.
 */
class SandboxWindow(private val app: App) {
    private val dao get() = app.db.dao()

    /** tests replace these */
    @Volatile var online: () -> Boolean = { CloudTasks.isOnline(app) }
    @Volatile var schedule: () -> Unit = { CloudTasks.scheduleWake(app) }

    fun enabled() = app.extras.windowMode.value && app.extras.sandboxUrl.value.isNotBlank()

    suspend fun pending(chatId: String): MessageEntity? = dao.messagesOnce(chatId).lastOrNull { it.role == "switch" && it.toolName == WINDOW }

    private fun client(): CloudClient =
        CloudClient(app.extras.sandboxUrl.value, "", app.extras.sandboxUser.value.takeIf { it.isNotBlank() }?.let { it to app.extras.sandboxPass.value })

    private suspend fun setStatus(m: MessageEntity, text: String, taskId: String? = m.toolCallId, cursor: String? = m.toolArgs, at: Long = m.createdAt): MessageEntity {
        val n = m.copy(content = text, toolCallId = taskId, toolArgs = cursor, createdAt = at)
        dao.upsertMessage(n); return n
    }

    /** The user's message is already saved: add the status row and send the task, or wait for signal. */
    suspend fun submit(chatId: String) {
        val row = MessageEntity(Ids.id(), chatId, "switch", SENDING, Ids.now() + 1, toolName = WINDOW, toolArgs = "0")
        dao.upsertMessage(row)
        send(row)
    }

    private suspend fun send(row: MessageEntity) {
        if (!online()) { setStatus(row, WAITING); schedule(); return }
        val body = buildBody(row.chatId) ?: return fail(row, "Window mode needs a model from an OpenAI-style provider (one that answers /chat/completions). Pick one in Settings, or switch window mode off.")
        try {
            // an older server on the sandbox is brought up to the app's version first, so new fixes reach it without the user doing anything
            client().updateServerIfOld { setStatus(row, it) }
            val id = client().agentStart(body)
            setStatus(row, WORKING, id, "0")
        } catch (e: IOException) {
            setStatus(row, WAITING); schedule()
        } catch (e: LlmError) {
            fail(row, "Your sandbox refused the task: ${e.message}")
        } catch (e: kotlinx.coroutines.CancellationException) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { setStatus(row, WAITING); schedule() }
            throw e
        }
    }

    private suspend fun buildBody(chatId: String): JsonObject? {
        val (p, model) = app.store.current() ?: return null
        val spec = Llm.windowSpec(p, model) ?: return null
        val chat = dao.messagesOnce(chatId).filter { !it.compacted && it.content.isNotBlank() && (it.role == "user" || it.role == "assistant") && it.toolCalls == null }.takeLast(40)
        return buildJsonObject {
            put("spec", spec)
            put("system", app.runner.windowPrompt())
            putJsonArray("messages") { for (m in chat) add(buildJsonObject { put("role", m.role); put("content", m.content) }) }
        }
    }

    private val locks = ConcurrentHashMap<String, Mutex>()

    /** One step for this chat: send the task if it was never sent, otherwise read what is new. Returns true when nothing is pending any more. */
    suspend fun poll(chatId: String): Boolean = locks.getOrPut(chatId) { Mutex() }.withLock { pollOnce(chatId) }

    private suspend fun pollOnce(chatId: String): Boolean {
        val row = pending(chatId) ?: return true
        val id = row.toolCallId
        if (id == null) { send(row); return pending(chatId) == null }
        if (!app.extras.sandboxUrl.value.isNotBlank()) { fail(row, "The sandbox address was removed, so the work cannot be read."); return true }
        if (!online()) { if (row.content != WAITING) setStatus(row, WAITING); return false }
        val cursor = row.toolArgs?.toIntOrNull() ?: 0
        val p = try {
            client().agentEvents(id, cursor)
        } catch (e: IOException) {
            if (row.content != WAITING) setStatus(row, WAITING); schedule(); return false
        } catch (e: TaskGone) {
            fail(row, "The sandbox lost this task (it probably restarted). Send the message again."); return true
        } catch (e: LlmError) {
            fail(row, e.message ?: "The sandbox could not be asked."); return true
        }
        var t = maxOf(Ids.now(), row.createdAt)
        var failedText: String? = null
        for (ev in p.events) {
            val i = ev["i"]?.jsonPrimitive?.intOrNull ?: continue
            fun s(k: String) = ev[k]?.jsonPrimitive?.contentOrNull.orEmpty()
            when (s("t")) {
                "text" -> {
                    // reasoning the model wrote inside think tags goes to the thinking row, the answer stays clean
                    val ans = StringBuilder(); val th = StringBuilder()
                    com.aura.agent.net.ThinkSplit({ ans.append(it) }, { th.append(it) }).also { it.feed(s("d")); it.finish() }
                    val shown = ans.toString().trim()
                    val thought = th.toString().trim().ifBlank { null }
                    if (shown.isNotBlank() || thought != null) dao.upsertMessage(MessageEntity("w-$id-$i", chatId, "assistant", shown, ++t, thinking = thought))
                }
                "tool" -> {
                    val calls = buildJsonArray { add(buildJsonObject { put("id", s("id")); put("name", s("name")); put("args", s("args")) }) }.toString()
                    dao.upsertMessage(MessageEntity("w-$id-$i", chatId, "assistant", "", ++t, toolCalls = calls))
                    dao.upsertMessage(MessageEntity("w-$id-$i-r", chatId, "tool", "", ++t, toolCallId = s("id"), toolName = s("name"), toolArgs = s("args")))
                }
                "result" -> {
                    val call = dao.messagesOnce(chatId).lastOrNull { it.role == "tool" && it.toolCallId == s("id") }
                    if (call != null) dao.upsertMessage(call.copy(content = s("d"), isError = ev["err"]?.jsonPrimitive?.booleanOrNull == true))
                }
                "error" -> failedText = s("d")
            }
        }
        val after = setStatus(row, WORKING, id, p.next.toString(), at = t + 1)
        if (p.done) { deliver(after, id, failedText); return true }
        return false
    }

    suspend fun resumeAll(): Boolean {
        for (row in dao.windowPending()) poll(row.chatId)
        return dao.windowPending().isNotEmpty()
    }

    /** Stop waiting for this chat: the sandbox is told to stop the task and forget it. */
    suspend fun cancel(chatId: String) {
        val row = pending(chatId) ?: return
        row.toolCallId?.let { id -> runCatching { client().agentCancel(id); client().agentDelete(id) } }
        dao.deleteMessage(row.id)
    }

    private suspend fun fail(row: MessageEntity, text: String) {
        dao.upsertMessage(MessageEntity(Ids.id(), row.chatId, "assistant", text, Ids.now() + 2, isError = true))
        dao.deleteMessage(row.id)
        dao.touch(row.chatId, Ids.now())
    }

    /** Everything was read: show the end of the task, remove the task (and its key) from the sandbox, and tell the user if the app is closed. */
    private suspend fun deliver(row: MessageEntity, taskId: String, error: String?) {
        if (error != null) dao.upsertMessage(MessageEntity("w-$taskId-end", row.chatId, "assistant", error, row.createdAt + 1, isError = true))
        dao.deleteMessage(row.id)
        dao.touch(row.chatId, Ids.now())
        runCatching { client().agentDelete(taskId) }
        val chat = dao.chat(row.chatId)
        if (chat != null && !chat.titled) {
            val users = dao.messagesOnce(row.chatId).filter { it.role == "user" }.map { it.content }.filter { it.isNotBlank() }
            if (!TitleMaker.onlySmallTalk(users)) dao.setTitle(row.chatId, TitleMaker.fallback(users), true)
        }
        if (!app.foreground && error == null) app.cloud.notifyDone(chat?.title ?: "Aura")
    }

    companion object {
        const val WINDOW = "window"
        const val SENDING = "Sending to your sandbox..."
        const val WAITING = "Waiting for signal..."
        const val WORKING = "Working in your sandbox..."
    }
}
