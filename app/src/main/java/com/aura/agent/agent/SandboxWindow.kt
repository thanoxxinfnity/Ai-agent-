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
 * The waiting state is a status row (role "switch", tool name "window", tool call id = the sandbox task id, tool args = how many events were read);
 * its text is what the sandbox is doing right now ("Running npm test", "Planning the layout"), so the user always sees progress.
 * Every message made from an event has a fixed id, so reading the same events twice never duplicates anything.
 *
 * Messages typed while the sandbox works are queued (a user message with tool name [QUEUED]) and handed to the running task, which reads
 * them after its current step ([GIVEN] until it does). A task the sandbox lost (it restarted) is started again by itself with what was
 * already done, so the work goes on without the user sending anything.
 */
class SandboxWindow(private val app: App) {
    private val dao get() = app.db.dao()

    /** tests replace these */
    @Volatile var online: () -> Boolean = { CloudTasks.isOnline(app) }
    @Volatile var schedule: () -> Unit = { CloudTasks.scheduleWake(app) }

    fun enabled() = app.extras.windowMode.value && app.extras.sandboxUrl.value.isNotBlank()

    suspend fun pending(chatId: String): MessageEntity? = dao.messagesOnce(chatId).lastOrNull { it.role == "switch" && it.toolName == WINDOW }

    fun client(): CloudClient =
        CloudClient(app.extras.sandboxUrl.value, "", app.extras.sandboxUser.value.takeIf { it.isNotBlank() }?.let { it to app.extras.sandboxPass.value }) { SandboxKeys.env(SandboxKeys.of(app)) }

    /**
     * Settings > Update the sandbox server: brings the server on the sandbox up to the app's version now. Never while a task runs there.
     * Returns a line for the user.
     */
    suspend fun updateServerNow(): String {
        val c = client()
        c.healthProblem()?.let { return "Your sandbox did not answer: $it." }
        val before = c.serverVersion()
        val ok = c.updateServerIfOld(busyHere = busyElsewhere(null), force = true)
        val after = c.serverVersion()
        return when {
            ok -> "Updated: your sandbox now runs Aura server v$after (it was v$before)."
            before != null && after != null && CloudClient.lastUpdateError?.startsWith("up to date") == true -> "Your sandbox already runs the newest Aura server (v$after)."
            else -> "Not updated: ${CloudClient.lastUpdateError ?: "unknown reason"}."
        }
    }

    /** another chat's task that this phone still waits for (recent ones only: a row left from days ago does not block updates) */
    private suspend fun busyElsewhere(rowId: String?): Boolean {
        val since = System.currentTimeMillis() - 6 * 3600_000L
        return dao.windowPending().any { it.id != rowId && it.toolCallId != null && it.createdAt > since }
    }

    /** status rows the user stopped: a poll that was already on its way must not bring them back */
    private val stopped = ConcurrentHashMap.newKeySet<String>()
    /** how often each status row was started again after the sandbox lost its task */
    private val resumes = ConcurrentHashMap<String, Int>()

    private suspend fun setStatus(m: MessageEntity, text: String, taskId: String? = m.toolCallId, cursor: String? = m.toolArgs, at: Long = m.createdAt): MessageEntity {
        val n = m.copy(content = text, toolCallId = taskId, toolArgs = cursor, createdAt = at)
        if (m.id in stopped) return n
        dao.upsertMessage(n); return n
    }

    /** The user's message is already saved: add the status row and send the task, or wait for signal. */
    suspend fun submit(chatId: String) {
        val row = MessageEntity(Ids.id(), chatId, "switch", SENDING, Ids.now() + 1, toolName = WINDOW, toolArgs = "0")
        dao.upsertMessage(row)
        nameChat(chatId)
        send(row)
    }

    /**
     * A message typed while the sandbox is working: it shows at once as queued, and the running task gets it after its current step.
     * If the task already ended, it is sent as the next task once the current one is delivered.
     */
    suspend fun enqueue(chatId: String, text: String, attachments: String?) {
        val msg = MessageEntity(Ids.id(), chatId, "user", text, Ids.now(), attachments = attachments, toolName = QUEUED)
        dao.upsertMessage(msg)
        dao.touch(chatId, Ids.now())
        val id = pending(chatId)?.toolCallId ?: return   // not sent yet: the message goes with the task when it is sent
        if (!online()) return
        // marked as handed over first: the task can read it (and say so) before this call even returns
        dao.upsertMessage(msg.copy(toolName = GIVEN))
        val ok = try { client().agentSay(id, text) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { false }
        if (!ok) dao.message(msg.id)?.takeIf { it.toolName == GIVEN }?.let { dao.upsertMessage(it.copy(toolName = QUEUED)) }   // sent with the next task
    }

    private suspend fun send(row: MessageEntity, resume: Boolean = false) {
        if (!online()) { setStatus(row, WAITING); schedule(); return }
        val included = dao.messagesOnce(row.chatId).filter { it.role == "user" && (it.toolName == QUEUED || it.toolName == GIVEN) }
        val body = buildBody(row.chatId, resume) ?: return fail(row, "Window mode needs a model from an OpenAI-style provider (one that answers /chat/completions). Pick one in Settings, or switch window mode off.")
        try {
            // an older server on the sandbox is brought up to the app's version first, so new fixes reach it without the user doing
            // anything; never while another chat's task runs there, because a restart would cut it off
            client().updateServerIfOld(busyElsewhere(row.id)) { setStatus(row, it) }
            val id = client().agentStart(body)
            setStatus(row, if (resume) RESUMED else WORKING, id, "0")
            // every queued message that was in the conversation went with this task
            for (m in included) dao.upsertMessage(m.copy(toolName = null))
        } catch (e: IOException) {
            setStatus(row, WAITING); schedule()
        } catch (e: LlmError) {
            fail(row, "Your sandbox refused the task: ${e.message}")
        } catch (e: kotlinx.coroutines.CancellationException) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { setStatus(row, WAITING); schedule() }
            throw e
        }
    }

    private suspend fun buildBody(chatId: String, resume: Boolean): JsonObject? {
        val (p, model) = app.store.current() ?: return null
        val spec = Llm.windowSpec(p, model) ?: return null
        val ghToken = app.store.githubToken.value
        return buildJsonObject {
            put("spec", spec)
            put("system", app.runner.windowPrompt(github = ghToken.isNotBlank()))
            put("messages", history(dao.messagesOnce(chatId), resume))
            put("chat", chatId)
            // the sandbox is the user's own machine: with GitHub connected, git push and the build tools work there too.
            // The token stays in that task's memory only and is hidden from every output.
            if (ghToken.isNotBlank()) putJsonObject("github") { put("token", ghToken); put("user", app.store.githubUser.value) }
            // every key the user gave the app, as environment variables for this task's commands (values hidden from the model and outputs)
            val keys = SandboxKeys.of(app)
            if (keys.isNotEmpty()) {
                putJsonObject("env") { keys.forEach { put(it.env, it.value) } }
                put("keys", SandboxKeys.info(keys))
            }
            putJsonArray("skills") {
                for (sk in app.store.enabledSkills()) add(buildJsonObject { put("name", sk.name); put("description", sk.description); put("content", sk.instructions.take(30_000)) })
            }
        }
    }

    private val locks = ConcurrentHashMap<String, Mutex>()

    /** One step for this chat: send the task if it was never sent, otherwise read what is new. Returns true when nothing is pending any more. */
    suspend fun poll(chatId: String): Boolean = locks.getOrPut(chatId) { Mutex() }.withLock { pollOnce(chatId) }

    private suspend fun pollOnce(chatId: String): Boolean {
        val row = pending(chatId) ?: return true
        val id = row.toolCallId
        if (id == null) { send(row, resume = (resumes[row.id] ?: 0) > 0); return pending(chatId) == null }
        if (!app.extras.sandboxUrl.value.isNotBlank()) { fail(row, "The sandbox address was removed, so the work cannot be read."); return true }
        if (!online()) { if (row.content != WAITING) setStatus(row, WAITING); return false }
        val cursor = row.toolArgs?.toIntOrNull() ?: 0
        val p = try {
            client().agentEvents(id, cursor)
        } catch (e: IOException) {
            if (row.content != WAITING) setStatus(row, WAITING); schedule(); return false
        } catch (e: TaskGone) {
            // the sandbox restarted and forgot the task: start it again with what was already done (files it wrote are still there)
            val n = (resumes[row.id] ?: 0) + 1
            if (n > MAX_RESUMES) { fail(row, "The sandbox lost this task $MAX_RESUMES times in a row (it keeps restarting). Check that it is running, then send \"continue\"."); return true }
            resumes[row.id] = n
            send(setStatus(row, RESTARTED, null, "0"), resume = true)
            return pending(chatId) == null
        } catch (e: LlmError) {
            fail(row, e.message ?: "The sandbox could not be asked."); return true
        }
        if (row.id in stopped) return true
        var t = maxOf(Ids.now(), row.createdAt)
        var failedText: String? = null
        for (ev in p.events) {
            val i = ev["i"]?.jsonPrimitive?.intOrNull ?: continue
            fun s(k: String) = ev[k]?.jsonPrimitive?.contentOrNull.orEmpty()
            when (s("t")) {
                "text" -> {
                    // reasoning (sent apart by the provider, or inside think tags, even tags split across steps) goes to the thinking
                    // card, the answer stays clean
                    val (shown, tagThought) = com.aura.agent.net.ThinkSplit.whole(s("d"))
                    val thought = listOfNotNull(s("think").trim().ifBlank { null }, tagThought).joinToString("\n\n").ifBlank { null }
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
                "heard" -> {
                    // the task read a message the user typed while it worked: it is no longer waiting
                    val heard = s("d")
                    dao.messagesOnce(chatId).firstOrNull { it.role == "user" && (it.toolName == GIVEN || it.toolName == QUEUED) && it.content.take(200) == heard }
                        ?.let { dao.upsertMessage(it.copy(toolName = null)) }
                }
                "summary" -> app.extras.addWorkLog(chatId, s("d"))
                "error" -> failedText = s("d")
            }
        }
        val live = p.live.trim().ifBlank { WORKING }
        val after = setStatus(row, live, id, p.next.toString(), at = t + 1)
        if (p.done) { deliver(after, id, failedText); return true }
        return false
    }

    suspend fun resumeAll(): Boolean {
        for (row in dao.windowPending()) poll(row.chatId)
        return dao.windowPending().isNotEmpty()
    }

    /**
     * Stop: the chat stops waiting at once, whatever the network does; the sandbox is then told to stop the task (it ends the model
     * request or command it is running right away) and to forget it. Queued messages stay in the chat as normal messages.
     */
    suspend fun cancel(chatId: String, quiet: Boolean = false) {
        val row = pending(chatId) ?: return
        stopped += row.id
        dao.deleteMessage(row.id)
        for (m in dao.messagesOnce(chatId)) if (m.role == "user" && (m.toolName == QUEUED || m.toolName == GIVEN)) dao.upsertMessage(m.copy(toolName = null))
        if (!quiet) dao.upsertMessage(MessageEntity(Ids.id(), chatId, "assistant", "Stopped.", Ids.now(), isError = true))
        row.toolCallId?.let { id ->
            runCatching { kotlinx.coroutines.withTimeout(20_000) { client().agentCancel(id) } }
            runCatching { kotlinx.coroutines.withTimeout(20_000) { client().agentDelete(id) } }
        }
    }

    /** "Send now": the running task is stopped (its finished steps stay in the chat) and a new one starts with the waiting messages */
    suspend fun sendNow(chatId: String) {
        if (pending(chatId) == null) return
        cancel(chatId, quiet = true)
        submit(chatId)
    }

    /** a waiting message the sandbox has not been given yet goes back out (removed, or back to the input to edit); null when it was already read */
    suspend fun unqueue(messageId: String): MessageEntity? {
        val m = dao.message(messageId) ?: return null
        if (m.toolName != QUEUED) return null
        dao.deleteMessage(m.id)
        return m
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
        resumes.remove(row.id)
        dao.touch(row.chatId, Ids.now())
        runCatching { client().agentDelete(taskId) }
        nameChat(row.chatId)
        // messages that came too late for this task are the next task (unless the user stopped it)
        val waiting = dao.messagesOnce(row.chatId).filter { it.role == "user" && (it.toolName == QUEUED || it.toolName == GIVEN) }
        if (waiting.isNotEmpty() && error != STOPPED) { submit(row.chatId); return }
        for (m in waiting) dao.upsertMessage(m.copy(toolName = null))
        val chat = dao.chat(row.chatId)
        if (!app.foreground && error == null) app.cloud.notifyDone(chat?.title ?: "Aura")
    }

    /** A chat still named after the first words of its prompt gets a real title, the way the phone's own runs name chats. */
    private suspend fun nameChat(chatId: String) {
        val chat = dao.chat(chatId) ?: return
        val users = dao.messagesOnce(chatId).filter { it.role == "user" }.map { it.content }.filter { it.isNotBlank() }
        if (TitleMaker.onlySmallTalk(users)) return
        if (chat.titled && chat.title != TitleMaker.fallback(users) && chat.title != "New chat") return
        app.background { runCatching { app.runner.makeTitle(chatId) } }
    }

    companion object {
        const val WINDOW = "window"
        const val SENDING = "Sending to your sandbox..."
        const val WAITING = "Waiting for signal..."
        const val WORKING = "Working in your sandbox..."
        const val RESTARTED = "The sandbox restarted. Picking up where it stopped..."
        const val RESUMED = "Picking up where it stopped..."
        const val STOPPED = "Stopped."
        /** a user message waiting to be handed to the sandbox, and one handed over but not read yet */
        const val QUEUED = "queued"
        const val GIVEN = "given"
        const val MAX_RESUMES = 3
        private const val STEP_CHARS = 9000

        /**
         * The conversation for the sandbox: the user's messages and the answers, plus the steps already taken (commands, files and
         * their results, shortened), so "continue" or a restarted task goes on from where it was instead of starting over.
         */
        fun history(all: List<MessageEntity>, resume: Boolean): JsonArray {
            val msgs = all.filter { !it.compacted && it.role in setOf("user", "assistant", "tool") }.takeLast(160)
            val out = ArrayList<Pair<String, String>>()
            val steps = StringBuilder()
            fun flush() {
                if (steps.isBlank()) return
                out += "assistant" to ("Steps I already took (results shortened):\n" + steps.toString().let { if (it.length > STEP_CHARS) "...\n" + it.takeLast(STEP_CHARS) else it }.trim())
                steps.clear()
            }
            for (m in msgs) when {
                m.role == "tool" -> {
                    val res = m.content.trim().replace(Regex("\\s+"), " ").let { if (it.length > 300) it.take(300) + "..." else it }
                    steps.append("- ").append(m.toolName).append(' ').append(m.toolArgs.orEmpty().take(240)).append(if (m.isError) " -> FAILED: " else " -> ").append(res.ifBlank { "(no result)" }).append('\n')
                }
                m.role == "assistant" && m.toolCalls != null -> if (m.content.isNotBlank()) steps.append("(note) ").append(m.content.take(300)).append('\n')
                m.role == "assistant" && (m.isError || m.content.isBlank()) -> {}
                else -> { flush(); out += m.role to m.content }
            }
            flush()
            if (resume) out += "user" to "The sandbox restarted and your previous run was cut off in the middle. The files you wrote are still on disk. " +
                "Continue the same task from where it stopped (check the current state first if you are unsure); do not start over."
            // the model must answer a user message last: an assistant message at the end means the run was cut; ask it to go on
            if (out.lastOrNull()?.first == "assistant") out += "user" to "Continue."
            return buildJsonArray { out.takeLast(60).forEach { (r, c) -> add(buildJsonObject { put("role", r); put("content", c) }) } }
        }
    }
}
