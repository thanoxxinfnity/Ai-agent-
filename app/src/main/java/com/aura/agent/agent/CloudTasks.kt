package com.aura.agent.agent

import android.app.NotificationManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.aura.agent.App
import com.aura.agent.R
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import com.aura.agent.net.Gateway
import com.aura.agent.net.GatewayException

/**
 * Sends a chat message to the user's Cloud Agent Gateway and brings the answer back, without any background service or polling loop:
 * the app asks every 2 seconds only while the chat is on screen (see the chat screen), and WorkManager wakes Aura once when the phone is back online.
 * The waiting state lives in the chat itself as a status row (role "switch", tool name "gateway", tool call id = the gateway's task id).
 * The row never holds a key: the request is built from the saved chat and the active provider at the moment it is sent.
 */
class CloudTasks(private val app: App) {
    private val dao get() = app.db.dao()

    /** tests replace these */
    @Volatile var online: () -> Boolean = { isOnline(app) }
    @Volatile var schedule: () -> Unit = { scheduleWake(app) }

    fun enabled() = app.extras.gatewayUrl.value.isNotBlank()

    suspend fun pending(chatId: String): MessageEntity? = dao.messagesOnce(chatId).lastOrNull { it.role == "switch" && it.toolName == "gateway" }

    private suspend fun setStatus(m: MessageEntity, text: String, taskId: String? = m.toolCallId): MessageEntity {
        val n = m.copy(content = text, toolCallId = taskId)
        dao.upsertMessage(n); return n
    }

    /** The user's message is already saved: add the status row and send it, or wait for the network. */
    suspend fun submit(chatId: String) {
        val row = MessageEntity(Ids.id(), chatId, "switch", SENDING, Ids.now() + 1, toolName = "gateway")
        dao.upsertMessage(row)
        send(row)
    }

    /** POST the job. Offline or unreachable means "waiting for the network", never an error message. */
    private suspend fun send(row: MessageEntity) {
        if (!online()) { setStatus(row, WAITING); schedule(); return }
        val base = app.extras.gatewayUrl.value
        try {
            val body = buildBody(row.chatId) ?: return fail(row, "Pick a model in Settings first: the gateway needs a provider to run your message.")
            val id = Gateway.submit(base, body)
            setStatus(row, PROCESSING, id)
        } catch (e: GatewayException) {
            if (e.network) { setStatus(row, WAITING); schedule() } else fail(row, e.message ?: "The gateway refused the task.")
        } catch (e: kotlinx.coroutines.CancellationException) {
            // the screen or the app went away mid-call: leave it waiting, WorkManager or the next visit sends it
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { setStatus(row, WAITING); schedule() }
            throw e
        }
    }

    private suspend fun buildBody(chatId: String): kotlinx.serialization.json.JsonObject? {
        val (p, model) = app.store.current() ?: return null
        val chat = dao.messagesOnce(chatId).filter { (it.role == "user" || it.role == "assistant") && it.toolCalls == null && it.content.isNotBlank() && !it.compacted }
            .takeLast(40).map { it.role to it.content }
        val system = "You are Aura, a helpful assistant inside an Android app. Answer in the language the user writes in. Write any web search query as short English keywords." +
            (if (app.extras.cloudMcpUrl.value.isBlank()) " You cannot open links or run tools in this chat: if asked to, say so in one short sentence. " else " Use the connected tools for real; never write a tool call as JSON in your answer. ") +
            app.store.thinkMode.value.let { m -> if (m.thinks) " " + m.prompt + " " + ThinkMode.TAG_PROMPT else " " + m.prompt }
        // the search and browser addresses come from the three Settings fields, nothing is built in
        return Gateway.body(listOf("system" to system) + chat, p, model, app.extras.searchUrl.value.trim(), app.extras.cloudMcpUrl.value.trim())
    }

    /**
     * One step for this chat: send it if it was never sent, otherwise ask for the result. Returns true when nothing is pending any more.
     * A lost connection is not an error: the row just says the work is going on in the cloud.
     */
    suspend fun poll(chatId: String): Boolean {
        val row = pending(chatId) ?: return true
        val id = row.toolCallId
        if (id == null) { send(row); return pending(chatId) == null }
        val base = app.extras.gatewayUrl.value
        if (base.isBlank()) { fail(row, "The Cloud Agent Gateway address was removed, so the answer cannot be fetched."); return true }
        if (!online()) { if (row.content != PROCESSING) setStatus(row, PROCESSING); return false }
        return try {
            val t = Gateway.fetch(base, id)
            when {
                t.status == "completed" -> { deliver(row, t.result.orEmpty().ifBlank { "(The cloud returned an empty answer.)" }, error = false, extra = t.thinking); true }
                t.failed -> { deliver(row, t.error?.takeIf { it.isNotBlank() } ?: "The cloud could not finish this task.", error = true); true }
                else -> { if (row.content != PROCESSING) setStatus(row, PROCESSING); false }
            }
        } catch (e: GatewayException) {
            if (e.network) { if (row.content != PROCESSING) setStatus(row, PROCESSING); false }
            else { fail(row, e.message ?: "The gateway could not be asked."); true }
        }
    }

    /** Every chat that is waiting (called when the app opens and by WorkManager). Returns true when some message still has not reached the gateway. */
    suspend fun resumeAll(): Boolean {
        for (row in dao.gatewayPending()) poll(row.chatId)
        return dao.gatewayPending().any { it.toolCallId == null }
    }

    /** Stop waiting for this chat's answer (the server forgets the task on its own schedule). */
    suspend fun cancel(chatId: String) { pending(chatId)?.let { dao.deleteMessage(it.id) } }

    private suspend fun fail(row: MessageEntity, text: String) = deliver(row, text, error = true)

    /** Saves the answer into the chat at once (the gateway deletes it the moment it is read) and tells the user if the app is closed. */
    private suspend fun deliver(row: MessageEntity, raw: String, error: Boolean, extra: String? = null) {
        // a model that reasons inside think tags: the reasoning goes to the Thinking card, the answer stays clean
        val ans = StringBuilder(); val th = StringBuilder()
        if (!error) com.aura.agent.net.ThinkSplit({ ans.append(it) }, { th.append(it) }).also { it.feed(raw); it.finish() } else ans.append(raw)
        var text = ans.toString().trim().ifBlank { raw }
        // the model wrote a tool call as its answer ({"tool": ...}) instead of using one: show a plain explanation, not the JSON
        if (!error && looksLikeToolCall(text)) {
            text = if (app.extras.cloudMcpUrl.value.isBlank()) "The cloud model tried to open a link or use a tool, but no browser is connected. Add a Cloud Browser MCP URL in Settings > Cloud services, then ask again."
            else "The cloud model asked for a search or tool but the gateway did not run it. Please send the message again, or pick another model."
        }
        val thought = listOfNotNull(extra?.trim()?.ifBlank { null }, th.toString().trim().ifBlank { null }).joinToString("\n\n").ifBlank { null }
        dao.upsertMessage(MessageEntity(Ids.id(), row.chatId, "assistant", text, Ids.now() + 2, isError = error, thinking = thought))
        dao.deleteMessage(row.id)
        dao.touch(row.chatId, Ids.now())
        val chat = dao.chat(row.chatId)
        if (chat != null && !chat.titled) {
            val users = dao.messagesOnce(row.chatId).filter { it.role == "user" }.map { it.content }.filter { it.isNotBlank() }
            if (!TitleMaker.onlySmallTalk(users)) dao.setTitle(row.chatId, TitleMaker.fallback(users), true)
        }
        if (!app.foreground && !error) notifyDone(chat?.title ?: "Aura")
    }

    /** Every non-empty line is a JSON object that names a tool, with no other text: the model wrote tool calls instead of running them. */
    private fun looksLikeToolCall(t: String): Boolean {
        val x = t.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        if (x.isEmpty()) return false
        return x.lines().filter { it.isNotBlank() }.all { line ->
            val o = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(line.trim()) as? kotlinx.serialization.json.JsonObject }.getOrNull()
            o != null && o.size <= 6 && ("tool" in o || "tool_call" in o || "function_call" in o) && o.keys.none { it == "answer" || it == "result" }
        }
    }

    private fun notifyDone(title: String) {
        runCatching {
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val open = android.app.PendingIntent.getActivity(app, 7, app.packageManager.getLaunchIntentForPackage(app.packageName), android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
            nm.notify(7_001, NotificationCompat.Builder(app, App.CH_ASK).setSmallIcon(R.drawable.ic_sparkle).setContentTitle("Your answer is ready").setContentText(title.take(80)).setContentIntent(open).setAutoCancel(true).build())
        }
    }

    companion object {
        const val SENDING = "Sending to the cloud..."
        const val WAITING = "Waiting for hotspot..."
        const val PROCESSING = "Processing in cloud..."

        fun isOnline(ctx: Context): Boolean = runCatching {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }.getOrDefault(true)

        /** One work request that waits for any network, then sends or fetches everything pending. No service, no loop. */
        fun scheduleWake(ctx: Context) {
            runCatching {
                val req = OneTimeWorkRequestBuilder<GatewayWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
                WorkManager.getInstance(ctx).enqueueUniqueWork("aura-gateway", ExistingWorkPolicy.KEEP, req)
            }
        }
    }
}

class GatewayWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? App ?: return Result.success()
        return try {
            // a message that still could not be sent (the network dropped again) is tried again later with WorkManager's own back-off;
            // an answer that is simply not ready yet is fetched when the app is opened
            if (app.cloud.resumeAll()) Result.retry() else Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Result.retry() }
    }
}
