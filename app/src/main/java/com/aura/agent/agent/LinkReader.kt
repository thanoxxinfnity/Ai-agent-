package com.aura.agent.agent

import com.aura.agent.App
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import com.aura.agent.net.ToolCall
import com.aura.agent.net.YouTube
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Reads the YouTube links a user sends before the AI answers. Each link becomes a step in the chat ("Read the YouTube video")
 * that the user can open, and the AI gets its text as part of the user's turn, so it answers already knowing the video.
 * The step is saved as a tool message whose call id starts with [PREFIX]: no model ever asked for it, so it is sent to the
 * model as a user note rather than as a tool result (no provider has to accept a tool call it did not make).
 */
object LinkReader {
    const val PREFIX = "auto-yt-"
    private const val MAX_PER_TURN = 3

    fun isAuto(m: MessageEntity) = m.role == "tool" && m.toolCallId?.startsWith(PREFIX) == true

    fun callId(userMsgId: String, videoId: String) = PREFIX + userMsgId.takeLast(12) + "-" + videoId

    /** The links in the user's newest messages (since the last answer) that were not read yet, as tool calls to run. */
    fun todo(msgs: List<MessageEntity>): List<ToolCall> {
        val live = msgs.filter { !it.compacted }
        val lastAnswer = live.indexOfLast { it.role == "assistant" && it.toolCalls == null && it.content.isNotBlank() && !it.isError }
        val done = live.mapNotNullTo(HashSet()) { it.toolCallId?.takeIf { id -> id.startsWith(PREFIX) } }
        val out = ArrayList<ToolCall>()
        for (u in live.drop(lastAnswer + 1)) {
            if (u.role != "user") continue
            for (vid in YouTube.links(u.content)) {
                val id = callId(u.id, vid)
                if (id in done || out.any { it.id == id }) continue
                out += ToolCall(id, "youtube_info", buildJsonObject {
                    put("url", "https://www.youtube.com/watch?v=$vid")
                    // what the user wants to know, so the right things in the picture are looked at
                    val ask = u.content.replace(Regex("\\S*youtu\\S*"), " ").replace(Regex("\\s+"), " ").trim().take(500)
                    if (ask.isNotBlank()) put("question", ask)
                }.toString())
            }
        }
        return out.take(MAX_PER_TURN)
    }

    /** What the model reads for one such step. */
    fun forModel(m: MessageEntity): String =
        if (m.isError || m.content.startsWith("ERROR")) "[Zauric tried to read the YouTube link in the message above before your answer, but could not: " +
            m.content.removePrefix("ERROR:").trim().take(600) + " You may call youtube_info once more, or answer without it and say so.]"
        else "[Zauric read the YouTube link in the message above before your answer. Use this; do not call youtube_info for this video again, unless the user asks about something in the picture that is not covered here: then call it with that question.]\n" +
            m.content.take(YouTube.MAX_FOR_MODEL)

    private fun arg(c: ToolCall, k: String) = runCatching {
        ((kotlinx.serialization.json.Json.parseToJsonElement(c.args) as JsonObject)[k] as? JsonPrimitive)?.contentOrNull
    }.getOrNull().orEmpty()

    /**
     * For the modes where the phone does not run the agent itself (window mode, Cloud Agent Gateway): reads the links now and
     * saves the steps, before the task is sent. Returns the text the model should get with the message.
     */
    suspend fun readNow(app: App, chatId: String): String {
        if (!app.extras.youtubeAuto.value) return ""
        val dao = app.db.dao()
        val calls = todo(dao.messagesOnce(chatId))
        if (calls.isEmpty()) return ""
        val texts = ArrayList<String>()
        for (c in calls) {
            val ph = MessageEntity(Ids.id(), chatId, "tool", "", Ids.now(), toolCallId = c.id, toolName = c.name, toolArgs = c.args)
            dao.upsertMessage(ph)
            app.runner.live.update { it + (ph.id to "") }
            try {
                val res = LocalTools.youtube(app, arg(c, "url"), question = arg(c, "question")) { line -> app.runner.live.update { m -> if (ph.id in m) m + (ph.id to line) else m } }
                val done = ph.copy(content = res, isError = res.startsWith("ERROR"))
                dao.upsertMessage(done)
                texts += forModel(done)
            } finally {
                withContext(NonCancellable) {
                    app.runner.live.update { it - ph.id }
                    dao.message(ph.id)?.takeIf { it.content.isBlank() }?.let { dao.upsertMessage(it.copy(content = "Stopped before the video was read.", isError = true)) }
                }
            }
        }
        return texts.joinToString("\n\n")
    }
}
