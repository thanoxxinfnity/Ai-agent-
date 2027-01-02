package com.aura.agent.agent

import com.aura.agent.App
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import com.aura.agent.net.CloudClient
import com.aura.agent.net.Llm
import com.aura.agent.net.LlmError
import com.aura.agent.net.RelayAsk
import com.aura.agent.net.TaskGone
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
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

    fun enabled() = app.extras.windowMode.value && app.extras.hasSandbox()

    suspend fun pending(chatId: String): MessageEntity? = dao.messagesOnce(chatId).lastOrNull { it.role == "switch" && it.toolName == WINDOW }

    /** the sandbox of this chat (each chat keeps the one it was given, its files are there); without a chat, the first one */
    fun sandboxOf(chatId: String?): com.aura.agent.data.SandboxConn? =
        if (chatId != null) app.sandboxes.of(chatId) else app.extras.allSandboxes().firstOrNull()

    fun client(chatId: String? = null): CloudClient {
        val sb = sandboxOf(chatId) ?: app.extras.allSandboxes().firstOrNull()
            ?: com.aura.agent.data.SandboxConn(com.aura.agent.data.Extras.MAIN_SANDBOX, "", app.extras.sandboxUrl.value, app.extras.sandboxUser.value, app.extras.sandboxPass.value)
        return app.sandboxes.client(sb)
    }

    /**
     * Settings > Update the sandbox server: brings the server on every sandbox up to the app's version now. Never while a task runs
     * there. Returns a line for the user (one per sandbox when there are more).
     */
    suspend fun updateServerNow(): String {
        val all = app.extras.allSandboxes()
        if (all.size <= 1) return updateOne(client(), all.firstOrNull()?.id)
        val lines = ArrayList<String>()
        for (sb in all) lines += sb.name + ": " + updateOne(app.sandboxes.client(sb), sb.id)
        return lines.joinToString("\n")
    }

    /**
     * Brings every machine the user connected up to this app's tools by itself: the server on each sandbox and on the 3D studio, and the
     * studio's game commands. Called when the app starts and when a machine is added or changed. A machine that is busy or does not
     * answer is left alone; it is brought up to date when its next task starts.
     */
    suspend fun syncTools() {
        suspend fun one(c: CloudClient, busy: Boolean) {
            try { if (c.healthProblem() == null) c.updateServerIfOld(busyHere = busy) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
        }
        for (sb in app.extras.allSandboxes()) one(app.sandboxes.client(sb), busyElsewhere(null, sb.id))
        app.studio.client()?.let { c -> one(c, false); app.studio.syncHelpers() }
    }

    private suspend fun updateOne(c: CloudClient, sandboxId: String?): String {
        c.healthProblem()?.let { return "Your sandbox did not answer: $it." }
        val before = c.serverVersion()
        val ok = c.updateServerIfOld(busyHere = busyElsewhere(null, sandboxId), force = true)
        val after = c.serverVersion()
        return when {
            ok -> "Updated: your sandbox now runs Zauric server v$after (it was v$before)."
            before != null && after != null && CloudClient.lastUpdateError?.startsWith("up to date") == true -> "Your sandbox already runs the newest Zauric server (v$after)."
            else -> "Not updated: ${CloudClient.lastUpdateError ?: "unknown reason"}."
        }
    }

    /** another chat's task on the same sandbox that this phone still waits for (recent ones only: a row left from days ago does not block updates) */
    private suspend fun busyElsewhere(rowId: String?, sandboxId: String?): Boolean {
        val since = System.currentTimeMillis() - 6 * 3600_000L
        return dao.windowPending().any { it.id != rowId && it.toolCallId != null && it.createdAt > since && (sandboxId == null || sandboxOf(it.chatId)?.id == sandboxId) }
    }

    /** chats whose task is being sent right now (the sandbox may be asked for first): a poll in between leaves them alone */
    private val sending = ConcurrentHashMap.newKeySet<String>()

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
        // a YouTube link in the message is read on the phone first, so the sandbox model gets the video with the message
        runCatching { LinkReader.readNow(app, chatId) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
        closeBrowser(chatId)   // the finished browser card belongs to the task before
        Tandem.began(app, chatId)
        val row = MessageEntity(Ids.id(), chatId, "switch", SENDING, Ids.now() + 1, toolName = WINDOW, toolArgs = "0")
        dao.upsertMessage(row)
        nameChat(chatId)
        sending += chatId
        try { send(row) } finally { sending -= chatId }
    }

    /**
     * A message typed while the sandbox is working: it shows at once as queued, and the running task gets it after its current step.
     * If the task already ended, it is sent as the next task once the current one is delivered.
     */
    suspend fun enqueue(chatId: String, text: String, attachments: String?) {
        val msg = MessageEntity(Ids.id(), chatId, "user", text, Ids.now(), attachments = attachments, toolName = QUEUED)
        dao.upsertMessage(msg)
        dao.touch(chatId, Ids.now())
        if (pending(chatId)?.toolCallId == null) return   // not sent yet: the message goes with the task when it is sent
        if (!online()) return
        // a YouTube link in it is read first and travels with it
        val videos = try { LinkReader.readNow(app, chatId) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { "" }
        val id = pending(chatId)?.toolCallId ?: return
        // marked as handed over first: the task can read it (and say so) before this call even returns
        dao.upsertMessage(msg.copy(toolName = GIVEN))
        // its files go to the sandbox first, and its photos with it as images
        val content = withExtra(if (attachments != null) userContent(msg, saveAttachments(chatId, listOf(msg)), withImages = true) else null, videos)
        val said = if (videos.isBlank()) text else text + "\n\n" + videos
        val ok = try { client(chatId).agentSay(id, said, content) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { false }
        if (!ok) dao.message(msg.id)?.takeIf { it.toolName == GIVEN }?.let { dao.upsertMessage(it.copy(toolName = QUEUED)) }   // sent with the next task
    }

    private suspend fun send(row: MessageEntity, resume: Boolean = false) {
        if (!online()) { setStatus(row, WAITING); schedule(); return }
        // which sandbox: a task cut off by a restart goes on where its files are; a new one is given the chat's own sandbox when it is
        // free, otherwise (with more than one) the user picks one or a free one is taken
        val many = app.extras.allSandboxes().size > 1
        val sb = (if (resume) app.extras.sandboxOf(row.chatId) else null)
            ?: app.sandboxes.forChat(row.chatId) { setStatus(row, it) }
            ?: return fail(row, "No sandbox is connected. Add one in Settings > Cloud services, or switch window mode off.")
        if (row.id in stopped) return
        if (many) setStatus(row, "Sending to ${sb.name}...")
        val included = dao.messagesOnce(row.chatId).filter { it.role == "user" && (it.toolName == QUEUED || it.toolName == GIVEN) }
        val body = buildBody(row.chatId, resume, sb) ?: return fail(row, "Window mode needs a model from a provider with the standard chat API (one that answers /chat/completions). Pick one in Settings, or switch window mode off.")
        try {
            // an older server on the sandbox is brought up to the app's version first, so new fixes reach it without the user doing
            // anything; never while another chat's task runs there, because a restart would cut it off
            val c = app.sandboxes.client(sb)
            c.updateServerIfOld(busyElsewhere(row.id, sb.id)) { setStatus(row, it) }
            val id = c.agentStart(body)
            setStatus(row, if (resume) RESUMED else WORKING, id, "0")
            // every queued message that was in the conversation went with this task
            for (m in included) dao.upsertMessage(m.copy(toolName = null))
        } catch (e: IOException) {
            // the phone has signal but the sandbox does not answer (stopped, restarting, a tunnel that dropped): the task waits for it
            // and starts there as soon as it answers; it never moves to the phone
            setStatus(row, if (online()) RECONNECTING else WAITING); schedule()
        } catch (e: LlmError) {
            fail(row, "Your sandbox refused the task: ${e.message}")
        } catch (e: kotlinx.coroutines.CancellationException) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { setStatus(row, WAITING); schedule() }
            throw e
        }
    }

    private suspend fun buildBody(chatId: String, resume: Boolean, sb: com.aura.agent.data.SandboxConn? = null): JsonObject? {
        val team = Teams.active(app)
        // a team whose lead has its own model runs on it; else the chat's model, or in Auto mode the one that suits the message. What may
        // take over when it gives no answer (Auto mode's other models, a backup provider) goes with the task
        val said = dao.messagesOnce(chatId).filter { it.role == "user" }.map { it.content }.takeLast(4).asReversed(); val ask = said.firstOrNull().orEmpty()
        val spec = Llm.windowSpec(com.aura.agent.net.LlmRouter.chain(app.store, Teams.leadOf(team, app.store) ?: Company.ceoModel(app) ?: Iris.lead(app), ask, said.drop(1))) ?: return null
        val ghToken = app.store.githubToken.value
        return buildJsonObject {
            put("spec", spec)
            // CoreCode: on the sandbox no step limit but hard brakes, backups and rollback, LESSONS.md, and a review before the end
            // Core Killer: the same guard with the 2-strike rollback
            val game = GameDev.active(app, chatId)
            val mode = CoreCode.mode(app.store, team, game)
            if (CoreCode.guarded(mode)) put("corecode", true)
            if (mode == ThinkMode.KILLER) put("killer", true)
            mode.effort?.let { put("effort", it) }
            // Game Dev: a game is not handed over before it was played and looked at
            if (game) put("gamedev", true)
            val tasks = app.tasks.of(chatId)
            val tandem = Tandem.toolFor(app, chatId)
            put("system", app.runner.windowPrompt(github = ghToken.isNotBlank(), team = team, tandem = tandem, game = game,
                tasks = listOf(Tandem.prompt(app, chatId), Canvas.prompt(app, chatId), com.aura.agent.data.TaskList.promptBlock(tasks)).filter { it.isNotBlank() }.joinToString("\n\n")) + if (Iris.on(app)) "" else app.runner.skillHint(chatId))
            if (tandem.isNotBlank()) put("tandem", tandem)
            // the chat's task list: the sandbox keeps its own copy while it works and sends back each task it changes
            put("tasks", com.aura.agent.data.AppJson.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(com.aura.agent.data.ChatTask.serializer()), tasks))
            // the AI team the lead runs on the sandbox: each member's instructions and, where the sandbox can call it, its own model
            if (team != null) put("team", Teams.forWindow(team, app.store, dao.chat(chatId)?.repo.orEmpty(), TEAM_NOTE))
            // the Company: its seats on their models, the limits; the sandbox keeps the board in the project
            if (team == null && Company.on(app)) put("company", Company.forWindow(app.extras.company.value, app.store))
            // Iris: the boss only plans; the sandbox starts a fresh agent for every step, on the quick or the strong model
            if (Iris.on(app)) put("iris", Iris.forWindow(app, ask, app.runner.irisPlace("", window = true, github = ghToken.isNotBlank()), app.runner.irisCraft(chatId)))
            put("messages", history(dao.messagesOnce(chatId), resume, saveAttachments(chatId, dao.messagesOnce(chatId).filter { it.role == "user" && !it.compacted }.takeLast(12))))
            put("chat", chatId)
            // a sandbox that cannot reach the model's provider (a host that lets only a few sites through) gives its model calls to this
            // phone, which makes them with the user's key and hands the answers back
            put("relay", true)
            // the sandbox drives everything itself: the 3D studio (its address and login), the user's MCP servers (address and headers)
            // and the image generator go with the task. Only a studio or an MCP server the sandbox cannot reach is run by this phone.
            app.studio.forSandbox(sb)?.let { put("studio", it) }
            val mcp = app.mcp.forSandbox()
            if (mcp.isNotEmpty()) {
                putJsonArray("mcp") {
                    for (m in mcp) add(buildJsonObject { put("name", m.name); put("url", m.url); putJsonObject("headers") { m.headers.forEach { (k, v) -> put(k, v) } } })
                }
                try { app.mcp.ensureConnected(waitMs = 4000) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
            }
            // make_game_apk always goes with the task: the phone packs a game the sandbox wrote into an installable app
            (app.studio.defs() + (if (mcp.isNotEmpty()) app.mcp.sandboxDefs() else emptyList()) + LocalTools.defs.filter { it.name in PHONE_PACKS } + Tools3d.defs)
                .let { put("phone_tools", StudioHub.forWindow(it)) }
            app.extras.activeImage()?.let { ep ->
                putJsonObject("image") { put("name", ep.name); put("base", ep.baseUrl); put("key", ep.key); put("model", ep.model) }
            }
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
            put("light", app.extras.lightBrowser.value)
            if (app.extras.skillLibrary.value) { put("library", com.aura.agent.data.SkillLibrary.packed(app)); put("library_online", app.extras.skillOnline.value) }
            // where the files it gives the user are kept (Settings > Files Zauric sends): uploaded from there, the chat keeps a link
            FileStores.forSandbox(app)?.let { put("store", it) }
        }
    }

    private val locks = ConcurrentHashMap<String, Mutex>()

    /** files already copied to the sandbox: "<sandbox address>|<phone path>" -> path there */
    private val savedOnSandbox = ConcurrentHashMap<String, String>()

    /**
     * The files the user attached are copied to the sandbox (~/aura-work/uploads), so the agent can open and use them (a photo as an
     * app icon, a PDF to read). Returns phone path -> sandbox path for every file that is there.
     */
    private suspend fun saveAttachments(chatId: String, msgs: List<MessageEntity>): Map<String, String> {
        val base = sandboxOf(chatId)?.url?.trim().orEmpty()
        val out = HashMap<String, String>()
        for (a in msgs.flatMap { com.aura.agent.data.Attachments.parse(it.attachments) }) {
            val key = "$base|${a.path}"
            val known = savedOnSandbox[key]
            if (known != null) { out[a.path] = known; continue }
            val f = java.io.File(a.path)
            if (!f.isFile || f.length() > 50L * 1024 * 1024) continue
            val there = "~/aura-work/uploads/" + f.nameWithoutExtension.take(60) + "-" + Integer.toHexString(a.path.hashCode()) + (if (f.extension.isNotBlank()) "." + f.extension else "")
            try { client(chatId).upload(there, f.readBytes()); savedOnSandbox[key] = there; out[a.path] = there }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {}
        }
        return out
    }

    /** One step for this chat: send the task if it was never sent, otherwise read what is new. Returns true when nothing is pending any more. */
    suspend fun poll(chatId: String): Boolean = locks.getOrPut(chatId) { Mutex() }.withLock { pollOnce(chatId) }

    private suspend fun pollOnce(chatId: String): Boolean {
        val row = pending(chatId) ?: return true
        val id = row.toolCallId
        if (id == null) {
            if (chatId in sending) return false   // being sent right now (perhaps waiting for the user to pick a sandbox)
            send(row, resume = (resumes[row.id] ?: 0) > 0); return pending(chatId) == null
        }
        if (!app.extras.hasSandbox()) { fail(row, "The sandbox address was removed, so the work cannot be read."); return true }
        if (sandboxOf(chatId) == null) { fail(row, "The sandbox this chat worked on was removed, so the work cannot be read."); return true }
        if (!online()) { if (row.content != WAITING) setStatus(row, WAITING); return false }
        val cursor = row.toolArgs?.toIntOrNull() ?: 0
        val p = try {
            client(chatId).agentEvents(id, cursor).also { lastRead[chatId] = Ids.now(); if (it.phone == null) needsPhone.remove(chatId) else needsPhone[chatId] = it.phone }
        } catch (e: IOException) {
            // the sandbox keeps working without the phone: only the reading is tried again (every poll, and in the background)
            val waitText = if (online()) RECONNECTING else WAITING
            if (row.content != waitText) setStatus(row, waitText); schedule(); return false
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
                    if (call != null) {
                        // a file the agent gave the user (send_file): fetched from the sandbox and shown as a card with Download and Share
                        val file = ev["file"] as? JsonObject
                        val got = file?.let { fetchFile(chatId, it) }
                        val note = if (file != null && got == null) "\n(The file could not be fetched from the sandbox. Ask the AI to send it again.)" else ""
                        // a task the sandbox added or changed (task_create / task_update): the chat's list shows it at once
                        (ev["tasks"] as? JsonArray)?.forEach { o -> (o as? JsonObject)?.let { app.tasks.fromSandbox(chatId, com.aura.agent.data.TaskList.fromServer(it)) } }
                        // work handed over to Tandem, or how the handed-over work of this chat stands
                        (ev["tandem"] as? JsonObject)?.let { o -> runCatching { Tandem.run(app, chatId, call.toolName.orEmpty(), o, key = "$id-$i") } }
                        ev["task_gone"]?.jsonPrimitive?.contentOrNull?.let { app.tasks.fromSandbox(chatId, null, deletedId = it) }
                        dao.upsertMessage(call.copy(content = s("d") + note, isError = ev["err"]?.jsonPrimitive?.booleanOrNull == true || (file != null && got == null),
                            attachments = got?.let { com.aura.agent.data.Attachments.toJson(listOf(it)) } ?: call.attachments))
                    }
                }
                "watch" -> {
                    // something a watch was waiting for happened: a step of its own, so the user sees why the work went on
                    val first = s("d").lineSequence().firstOrNull().orEmpty()
                    val desc = Regex("^\\[watch \\w+: (.*)]$").find(first)?.groupValues?.get(1) ?: "a watch"
                    val args = buildJsonObject { put("description", desc) }.toString()
                    val calls = buildJsonArray { add(buildJsonObject { put("id", "watch-$id-$i"); put("name", "watch_event"); put("args", args) }) }.toString()
                    dao.upsertMessage(MessageEntity("w-$id-$i", chatId, "assistant", "", ++t, toolCalls = calls))
                    dao.upsertMessage(MessageEntity("w-$id-$i-r", chatId, "tool", s("d"), ++t, toolCallId = "watch-$id-$i", toolName = "watch_event", toolArgs = args))
                }
                "heard" -> {
                    // the task read a message the user typed while it worked: it is no longer waiting
                    val heard = s("d")
                    dao.messagesOnce(chatId).firstOrNull { it.role == "user" && (it.toolName == GIVEN || it.toolName == QUEUED) && it.content.take(200) == heard }
                        ?.let { dao.upsertMessage(it.copy(toolName = null)) }
                }
                "switch" -> dao.upsertMessage(MessageEntity("w-$id-$i", chatId, "switch", s("d"), ++t))
                "game_lesson" -> app.store.addGameLesson(s("d"))
                "summary" -> app.extras.addWorkLog(chatId, s("d"))
                "iris" -> (ev["d"] as? JsonObject)?.let { Iris.update(chatId, it) }
                "company" -> (ev["d"] as? JsonObject)?.let { Company.update(chatId, it) }
                "browser" -> {
                    // the task opened a browser: the chat shows it live; when the agent needs the user there, they are told
                    val ask = s("ask")
                    browsers.update { it + (chatId to LiveBrowser(id, ask)) }
                    if (ask.isNotBlank()) dao.chat(chatId)?.let { c -> app.notifyApproval(chatId, ask, heading = "Zauric needs you in the browser" + (if (c.title.isNotBlank()) " (${c.title.take(40)})" else "")) }
                }
                "error" -> failedText = s("d").let { if (app.store.onAura()) com.aura.agent.net.AuraOne.clean(it) else it }
            }
        }
        p.ctx?.let { c ->
            fun n(k: String) = (c[k] as? JsonPrimitive)?.intOrNull ?: 0
            val count = dao.messagesOnce(chatId).count { it.role != "switch" && !it.compacted }
            app.runner.sandboxCount(chatId, ContextMeter.Fixed(n("prompt"), n("tools"), n("n")), ContextMeter.Real(n("used"), count, (c["exact"] as? JsonPrimitive)?.booleanOrNull == true))
        }
        p.web?.let { w -> browsers.update { it + (chatId to LiveBrowser.of(id, w)) } }
        if (p.tunnel && !p.done) tunnel(chatId)
        if (p.asks.isNotEmpty() && !p.done) relay(chatId, id, p.asks)
        else if (p.phone == true && !p.done) follow(chatId)   // its model is reached only through this phone: be ready for the next call
        val live = LiveStatus.fromServer(p.live).ifBlank { WORKING }
        val after = setStatus(row, live, id, p.next.toString(), at = t + 1)
        if (p.done) { deliver(after, id, failedText); return true }
        return false
    }

    /**
     * The Company's Pause on the sandbox: no new ticket starts and the running ones stop at their next step, their changes rolled
     * back, all of them waiting on the board ("go" takes the pause back while the run has not stopped yet). False when no task runs.
     */
    suspend fun companyControl(chatId: String, action: String): Boolean {
        val id = pending(chatId)?.toolCallId ?: return false
        return try { client(chatId).agentCompany(id, action) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { false }
    }

    /** the live view: the browser's page now (null when it cannot be read just now) */
    suspend fun screen(chatId: String, page: Boolean = true): com.aura.agent.net.LiveScreen? {
        val b = browsers.value[chatId] ?: return null
        val key = chatId + "|" + b.task
        val last = lastScreens[key]
        val s = try { client(chatId).agentScreen(b.task, page, last?.sig.orEmpty()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
            ?: return null
        // the sandbox sends the picture only when it changed
        val full = if (s.same && last != null) s.copy(img = last.img) else s
        if (full.img.isNotBlank()) { lastScreens.keys.removeIf { it.startsWith("$chatId|") && it != key }; lastScreens[key] = full }
        return full
    }

    /** the last picture of each chat's browser (by chat and task), so an unchanged page is not downloaded again */
    private val lastScreens = java.util.concurrent.ConcurrentHashMap<String, com.aura.agent.net.LiveScreen>()

    /** the user takes the browser or hands it back */
    suspend fun handoff(chatId: String, on: Boolean): Boolean {
        val b = browsers.value[chatId] ?: return false
        val ok = try { client(chatId).agentHandoff(b.task, on) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { false }
        if (ok && !on) browsers.update { m -> m[chatId]?.let { m + (chatId to it.copy(ask = "")) } ?: m }
        if (ok && !on) app.clearApprovalNotification(chatId)
        return ok
    }

    /** what the user does in the browser while they have it: tap, type, key, scroll, back, go */
    suspend fun screenInput(chatId: String, input: JsonObject): Boolean {
        val b = browsers.value[chatId] ?: return false
        return try { client(chatId).agentScreenInput(b.task, input) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { false }
    }

    /** a browser a sandbox task is using: the live view reads it from [task]; [ask] = what the agent asked the user to do in it */
    data class LiveBrowser(
        val task: String, val ask: String = "",
        /** the step now: "Opening github.com", why the AI does it, and whether it uses the browser, reads a page or searches */
        val act: String = "", val why: String = "", val url: String = "", val kind: String = "browser",
        val steps: List<WebStep> = emptyList(),
        /** the task ended: the last picture and the steps stay until the next message or until the user closes the card */
        val done: Boolean = false,
        /** where on the page the last step was, for the pointer; null when the sandbox does not say */
        val at: PagePoint? = null,
    ) {
        companion object {
            private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
            fun of(task: String, w: JsonObject) = LiveBrowser(task, w.s("ask"), w.s("act"), w.s("why"), w.s("url"), w.s("kind").ifBlank { "browser" },
                (w["steps"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { WebStep(it.s("act"), it.s("why"), it.s("kind")) },
                at = (w["at"] as? JsonObject)?.let { p -> PagePoint(p.s("x").toFloatOrNull() ?: return@let null, p.s("y").toFloatOrNull() ?: return@let null, p.s("k"), p.s("n").toIntOrNull() ?: 0) })
        }
    }

    /** a place on the page, 0 to 1 from its left and top edge, what was done there (click, type, hand, move) and the number of the step */
    data class PagePoint(val x: Float, val y: Float, val kind: String, val n: Int)

    data class WebStep(val act: String, val why: String, val kind: String)

    /** the user closed the card of a finished task */
    fun closeBrowser(chatId: String) { browsers.update { if (it[chatId]?.done == true) it - chatId else it } }

    /** the last picture the card showed */
    fun lastScreen(chatId: String): com.aura.agent.net.LiveScreen? = browsers.value[chatId]?.let { lastScreens["$chatId|${it.task}"] }

    /** chats whose sandbox task has a browser open, shown live above the message box until the task ends */
    val browsers = MutableStateFlow<Map<String, LiveBrowser>>(emptyMap())

    /** model calls for a sandbox that this phone could not make because its own network dropped: call id -> tries */
    private val relayMisses = ConcurrentHashMap<String, Int>()

    /** model calls this phone is making for a sandbox that cannot reach the provider: "<task>|<call id>" */
    private val relaying: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val followers = ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    /** chats whose sandbox task needs this phone for its model calls: followed every 2 seconds, open or not, until the task ends */
    val relayChats = MutableStateFlow<Set<String>>(emptySet())

    /** tests replace this: how often a followed chat is read */
    @Volatile var followMs = 2000L

    /** what the phone does for the followed tasks, for the notification that keeps it awake */
    val relayNote = MutableStateFlow("")

    /** per chat: whether its sandbox task says it needs this phone now (missing = an older sandbox that does not say) */
    private val needsPhone = ConcurrentHashMap<String, Boolean>()
    /** per chat: when its sandbox was last read */
    private val lastRead = ConcurrentHashMap<String, Long>()
    /** tests replace this: how long a sandbox that cannot be read is followed before the background check takes over */
    @Volatile var letGoMs = 120_000L

    private fun relay(chatId: String, task: String, asks: List<RelayAsk>) {
        for (a in asks) {
            val key = "$chatId|$task|${a.id}"
            if (!relaying.add(key)) continue
            relayNote.value = if (a.kind == "tool") "Your phone is doing a step your sandbox cannot reach"
                else if ("aura-one" in a.url) "Zauric is working on your sandbox" else "Your sandbox cannot reach the AI provider, so your phone makes the model calls for it"
            app.background { try { relayOne(chatId, task, a) } finally { relaying.remove(key) } }
        }
        follow(chatId)
    }

    private suspend fun relayOne(chatId: String, task: String, a: RelayAsk) {
        val c = client(chatId)
        if (a.kind == "tool") return toolFor(chatId, c, task, a)
        val p = Llm.providerAt(app.store.providers.value + com.aura.agent.net.AuraOne.provider, a.url)
        if (p == null) {
            val host = runCatching { java.net.URI(a.url).host }.getOrNull() ?: a.url.take(60)
            runCatching { c.llmAnswer(task, a.id, 0, null, "this phone has no provider at $host any more") }
            return
        }
        // the request is read now (an answered or ended one is gone); a network drop is tried again at the next look
        val req = try { c.llmRequest(task, a.id) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null } ?: return
        val body = req["body"]?.toString() ?: return
        var code = 0; var text: String? = null; var err: String? = null
        try { val (cd, t) = Llm.relayPost(p, a.url, body); code = cd; text = t }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: IOException) {
            // this phone's own signal dropped: the ask stays open on the sandbox, which waits, and it is made again at the next look
            // (only a provider the phone keeps failing to reach, with signal, is reported as an error)
            val n = (relayMisses[a.id] ?: 0) + 1
            if (!online() || n < 4) { relayMisses[a.id] = n; return }
            relayMisses.remove(a.id); err = e.message ?: e.javaClass.simpleName
        }
        catch (e: Exception) { err = e.message ?: e.javaClass.simpleName }
        relayMisses.remove(a.id)
        repeat(4) { i ->
            try { c.llmAnswer(task, a.id, code, text, err); return }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { kotlinx.coroutines.delay(3000L * (i + 1)) }
        }
    }

    /** phone tools a sandbox task may always ask for */
    private val PHONE_PACKS = setOf("make_game_apk")

    /** a tool the sandbox task asked this phone to run (a 3D studio or MCP server it cannot reach); a file goes on that step's card */
    private suspend fun toolFor(chatId: String, c: CloudClient, task: String, a: RelayAsk) {
        val files = ArrayList<com.aura.agent.data.Attachment>()
        val (text, err) = when {
            a.name in PHONE_PACKS -> {
                // the game file is read from this task's sandbox by the phone, then packed here
                var args = a.args ?: JsonObject(emptyMap())
                val path = (args["cloud_path"] as? JsonPrimitive)?.contentOrNull
                val read = if (path != null && args["content"] == null) runCatching { String(c.download(path), Charsets.UTF_8) } else null
                if (read?.isFailure == true) ("ERROR: the phone could not read $path from the sandbox: ${read.exceptionOrNull()?.message}" to true)
                else {
                    read?.getOrNull()?.let { html -> args = JsonObject(args - "cloud_path" + ("content" to JsonPrimitive(html))) }
                    val ctx = ToolCtx(app, chatId, "window", app.newCloudSession(), java.io.File(app.filesDir, "generated"))
                    val out = LocalTools.run(ctx, a.name, args)
                    files += ctx.produced
                    out to out.startsWith("ERROR")
                }
            }
            // the keys for 3D services stay on the phone; the finished model goes to the task's sandbox
            a.name in Tools3d.NAMES -> Tools3d.run(app, a.name, a.args ?: JsonObject(emptyMap()), java.io.File(app.filesDir, "generated"), c, { app.runner.askPaid(chatId, it) }).let { files += it.files; it.text to it.error }
            a.name in StudioHub.NAMES -> app.studio.run(a.name, a.args ?: JsonObject(emptyMap())) { files += it }
            app.mcp.owns(a.name) -> app.mcp.runFor(a.name, a.args ?: JsonObject(emptyMap()))
            else -> "ERROR: this app cannot run ${a.name}" to true
        }
        if (files.isNotEmpty()) {
            val step = dao.messagesOnce(chatId).lastOrNull { it.role == "tool" && a.call.isNotBlank() && it.toolCallId == a.call }
            if (step != null) dao.upsertMessage(step.copy(attachments = com.aura.agent.data.Attachments.toJson(com.aura.agent.data.Attachments.parse(step.attachments) + files)))
            else dao.upsertMessage(MessageEntity(Ids.id(), chatId, "assistant", "", Ids.now(), attachments = com.aura.agent.data.Attachments.toJson(files)))
        }
        repeat(4) { i ->
            try { c.llmAnswer(task, a.id, 200, text, null, err); return }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { kotlinx.coroutines.delay(3000L * (i + 1)) }
        }
    }

    /** per sandbox: the phone carrying its browser's traffic to sites the sandbox cannot reach */
    private val tunnels = ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    private fun tunnel(chatId: String) {
        val key = sandboxOf(chatId)?.id ?: chatId
        if (tunnels[key]?.isActive == true) return
        val c = client(chatId)
        relayNote.value = "Your sandbox cannot reach some websites, so its browser goes through your phone"
        tunnels[key] = app.launch { try { com.aura.agent.net.PhoneTunnel(c).run() } finally { tunnels.remove(key) } }
        follow(chatId)
    }

    /** keeps reading this chat's task while it needs the phone, also when another chat (or no chat) is open */
    private fun follow(chatId: String) {
        if (followers[chatId]?.isActive == true) return
        relayChats.update { it + chatId }
        AgentService.start(app)   // the phone stays awake for it in the background
        followers[chatId] = app.launch {
            val since = Ids.now()
            try {
                while (pending(chatId) != null) {
                    kotlinx.coroutines.delay(followMs)
                    try { poll(chatId) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {}
                    // the phone stays awake (with its notification) only while the sandbox needs it: once it works on its own again,
                    // the phone lets go, and the next thing it asks brings the phone back
                    val busy = relaying.any { it.startsWith("$chatId|") }
                    if (needsPhone[chatId] == false && !busy) break
                    // a sandbox that cannot be read: nothing the phone can do for it now; the background check reads it later
                    if (!busy && Ids.now() - maxOf(lastRead[chatId] ?: 0L, since) > letGoMs) break
                }
            } finally {
                followers.remove(chatId)
                relayChats.update { it - chatId }
                if (relayChats.value.isEmpty()) relayNote.value = ""
                // still running: the background check keeps reading it; ended: nothing is kept for it
                runCatching { if (pending(chatId) != null) schedule() else { needsPhone.remove(chatId); lastRead.remove(chatId) } }
            }
        }
    }

    /**
     * A file the sandbox agent sent. Kept outside the phone (the sandbox uploaded it): only the link is kept, plus a small picture to
     * show in the chat. Otherwise it is downloaded into the app's own folder; when the sandbox could not reach the free file host the
     * user chose, the phone uploads it there itself and keeps only the link. Null when it cannot be fetched (after a few tries).
     */
    private suspend fun fetchFile(chatId: String, f: JsonObject): com.aura.agent.data.Attachment? {
        fun str(k: String) = f[k]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val path = str("path")
        val name = com.aura.agent.data.ImageFiles.safeName(str("name") ?: path?.substringAfterLast('/') ?: "file")
        val url = str("url")
        val size = f["size"]?.jsonPrimitive?.longOrNull ?: 0L
        val local = path?.let { download(chatId, it, name) }
        if (url != null) {
            val mime = if (name.endsWith(".apk", true)) "application/vnd.android.package-archive" else AndroidActions.mimeOf(java.io.File(name))
            return (local ?: com.aura.agent.data.Attachment(name, mime, size, "", "file"))
                .copy(url = url, where = str("where"), ref = str("ref"), label = str("label"))
        }
        if (local == null) return null
        if (str("store_failed") == "host" && app.extras.fileStore.value.kind == "host") {
            val up = runCatching { FreeHost.upload(java.io.File(local.path), local.mime) }.getOrNull()
            if (up != null) {
                val small = local.kind == "image" && local.size <= 3L * 1024 * 1024
                if (!small) java.io.File(local.path).delete()   // only the link stays on the phone
                return local.copy(path = if (small) local.path else "", kind = if (small) local.kind else "file", url = up.url, where = "host", ref = up.ref, label = up.label)
            }
        }
        return local
    }

    private suspend fun download(chatId: String, path: String, name: String): com.aura.agent.data.Attachment? {
        val dir = java.io.File(app.filesDir, "generated").also { it.mkdirs() }
        var dest = java.io.File(dir, name); var n = 2
        val stem = name.substringBeforeLast('.', name); val ext = if ('.' in name) "." + name.substringAfterLast('.') else ""
        while (dest.exists()) { dest = java.io.File(dir, "$stem ($n)$ext"); n++ }
        repeat(3) { attempt ->
            try {
                client(chatId).downloadTo(path, dest)
                val mime = if (dest.name.endsWith(".apk", true)) "application/vnd.android.package-archive" else AndroidActions.mimeOf(dest)
                val head = dest.inputStream().use { s -> ByteArray(8192).let { b -> b.copyOf(maxOf(0, s.read(b))) } }
                val kind = com.aura.agent.data.Previewable.kind(dest.name, mime, head)
                return com.aura.agent.data.Attachment(dest.name, mime, dest.length(), dest.absolutePath, if (kind == "image") "image" else "file")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                dest.delete()
                if (attempt < 2) kotlinx.coroutines.delay(2000L * (attempt + 1))
            }
        }
        return null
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
        browsers.update { it - chatId }; lastScreens.keys.removeIf { it.startsWith("$chatId|") }
        app.sandboxes.dismiss(chatId)   // a question about which sandbox to use ends with the task
        dao.deleteMessage(row.id)
        for (m in dao.messagesOnce(chatId)) if (m.role == "user" && (m.toolName == QUEUED || m.toolName == GIVEN)) dao.upsertMessage(m.copy(toolName = null))
        if (!quiet) dao.upsertMessage(MessageEntity(Ids.id(), chatId, "assistant", "Stopped.", Ids.now(), isError = true))
        if (!quiet) Tandem.ended(app, chatId, stopped = true)
        row.toolCallId?.let { id ->
            runCatching { kotlinx.coroutines.withTimeout(20_000) { client(chatId).agentCancel(id) } }
            runCatching { kotlinx.coroutines.withTimeout(20_000) { client(chatId).agentDelete(id) } }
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
        Tandem.ended(app, row.chatId, text)
    }

    /** Everything was read: show the end of the task, remove the task (and its key) from the sandbox, and tell the user if the app is closed. */
    private suspend fun deliver(row: MessageEntity, taskId: String, error: String?) {
        // the picture of where it ended is read once more before the task is removed from the sandbox
        if (browsers.value[row.chatId]?.kind != "search") runCatching { kotlinx.coroutines.withTimeout(4_000) { screen(row.chatId) } }
        browsers.update { m -> m[row.chatId]?.takeIf { it.steps.isNotEmpty() }?.let { m + (row.chatId to it.copy(done = true, ask = "")) } ?: (m - row.chatId) }
        if (error != null) dao.upsertMessage(MessageEntity("w-$taskId-end", row.chatId, "assistant", error, row.createdAt + 1, isError = true))
        dao.deleteMessage(row.id)
        resumes.remove(row.id)
        dao.touch(row.chatId, Ids.now())
        runCatching { client(row.chatId).agentDelete(taskId) }
        nameChat(row.chatId)
        // messages that came too late for this task are the next task (unless the user stopped it)
        val waiting = dao.messagesOnce(row.chatId).filter { it.role == "user" && (it.toolName == QUEUED || it.toolName == GIVEN) }
        if (waiting.isNotEmpty() && error != STOPPED) { submit(row.chatId); return }
        for (m in waiting) dao.upsertMessage(m.copy(toolName = null))
        Tandem.ended(app, row.chatId, error?.takeIf { it != STOPPED }, stopped = error == STOPPED)
        val chat = dao.chat(row.chatId)
        val asked = dao.messagesOnce(row.chatId).lastOrNull()?.takeIf { it.toolName == Ask.TOOL && !it.isError }?.let { Ask.parse(it.toolArgs) }
        if (!app.foreground && error == null) { if (asked != null) app.notifyApproval(row.chatId, asked.text.take(300), heading = "Zauric has a question") else app.cloud.notifyDone(chat?.title ?: "Zauric") }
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
        const val RECONNECTING = "Reconnecting to your sandbox..."
        const val WORKING = "Working in your sandbox..."
        const val RESTARTED = "The sandbox restarted. Picking up where it stopped..."
        const val RESUMED = "Picking up where it stopped..."
        const val STOPPED = "Stopped."
        /** a user message waiting to be handed to the sandbox, and one handed over but not read yet */
        const val QUEUED = "queued"
        const val GIVEN = "given"
        /** what a team member running on the sandbox is told about where it is */
        const val TEAM_NOTE = "\n\nYou run on the user's own sandbox machine (Linux) with the tools you are given; work in ~/aura-work unless the task says otherwise. Never print or save a key."
        const val MAX_RESUMES = 3
        private const val STEP_CHARS = 9000

        /**
         * The conversation for the sandbox: the user's messages and the answers, plus the steps already taken (commands, files and
         * their results, shortened), so "continue" or a restarted task goes on from where it was instead of starting over.
         */
        /** how many of the newest user messages carry their photos to the model (older ones keep a line and the saved path) */
        const val IMAGE_TURNS = 3

        /**
         * What a user message says to the sandbox model: its text, each attached file with where it was saved on the sandbox ([saved]:
         * phone path -> sandbox path), text files inline, and photos as images when [withImages].
         */
        fun userContent(m: MessageEntity, saved: Map<String, String>, withImages: Boolean): JsonElement {
            val atts = com.aura.agent.data.Attachments.parse(m.attachments)
            if (atts.isEmpty()) return JsonPrimitive(m.content)
            val sb = StringBuilder(m.content)
            val images = ArrayList<String>()
            for (a in atts) {
                val where = saved[a.path]?.let { " It is saved on this machine at $it." } ?: " It could not be copied to this machine."
                when (a.kind) {
                    "image" -> {
                        val img = if (withImages) com.aura.agent.data.Attachments.image(a) else null
                        if (img != null) images += img.dataUrl
                        sb.append("\n\n[The user attached the image ${a.name}" + (if (img != null) " (shown below)." else ".") + where + "]")
                    }
                    "text" -> sb.append(com.aura.agent.data.Attachments.inlineText(a)).append(if (saved[a.path] != null) "\n[${where.trim()}]" else "")
                    else -> sb.append("\n\n[The user attached the file ${a.name} (${a.mime}, ${com.aura.agent.data.Attachments.human(a.size)}).$where]")
                }
            }
            if (images.isEmpty()) return JsonPrimitive(sb.toString())
            return buildJsonArray {
                add(buildJsonObject { put("type", "text"); put("text", sb.toString()) })
                images.forEach { u -> add(buildJsonObject { put("type", "image_url"); putJsonObject("image_url") { put("url", u) } }) }
            }
        }

        /** [content] (text or text + images) with [extra] text added to it; null stays null when there is nothing to add */
        fun withExtra(content: JsonElement?, extra: String): JsonElement? {
            if (extra.isBlank()) return content
            return when (content) {
                null -> null
                is JsonArray -> buildJsonArray {
                    var added = false
                    content.forEach { part ->
                        val o = part as? JsonObject
                        if (!added && o != null && (o["type"] as? JsonPrimitive)?.contentOrNull == "text") {
                            add(buildJsonObject { put("type", "text"); put("text", (o["text"] as? JsonPrimitive)?.contentOrNull.orEmpty() + "\n\n" + extra) }); added = true
                        } else add(part)
                    }
                    if (!added) add(buildJsonObject { put("type", "text"); put("text", extra) })
                }
                else -> JsonPrimitive(((content as? JsonPrimitive)?.contentOrNull).orEmpty() + "\n\n" + extra)
            }
        }

        fun history(all: List<MessageEntity>, resume: Boolean, saved: Map<String, String> = emptyMap()): JsonArray {
            val msgs = all.filter { !it.compacted && it.role in setOf("user", "assistant", "tool") }.takeLast(160)
            // the photos of the newest few user messages go to the model as images
            val withImages = msgs.filter { it.role == "user" && com.aura.agent.data.Attachments.parse(it.attachments).any { a -> a.kind == "image" } }
                .takeLast(IMAGE_TURNS).map { it.id }.toSet()
            val out = ArrayList<Pair<String, JsonElement>>()
            val steps = StringBuilder()
            // The steps never go as the assistant's own words: a weak model copies them into its answer instead of calling a tool. They
            // go with the next user message, marked as Zauric's log.
            fun withSteps(c: JsonElement): JsonElement {
                if (steps.isBlank()) return c
                val log = steps.toString().let { if (it.length > STEP_CHARS) "...\n" + it.takeLast(STEP_CHARS) else it }.trim()
                steps.clear()
                return withExtra(c, com.aura.agent.net.StepEcho.HEAD + "\n" + log + "\n]") ?: c
            }
            for (m in msgs) when {
                // a YouTube link the phone read before sending: the model gets it with the user's message, in full
                LinkReader.isAuto(m) -> out += "user" to withSteps(JsonPrimitive(LinkReader.forModel(m)))
                m.role == "tool" -> {
                    val res = m.content.trim().replace(Regex("\\s+"), " ").let { if (it.length > 300) it.take(300) + "..." else it }
                    steps.append("- ").append(m.toolName).append(' ').append(m.toolArgs.orEmpty().take(240)).append(if (m.isError) " -> FAILED: " else " -> ").append(res.ifBlank { "(no result)" }).append('\n')
                }
                m.role == "assistant" && m.toolCalls != null -> if (m.content.isNotBlank()) steps.append("(note) ").append(m.content.take(300)).append('\n')
                m.role == "assistant" && (m.isError || m.content.isBlank()) -> {}
                m.role == "user" -> out += "user" to withSteps(userContent(m, saved, m.id in withImages))
                // an older answer that was such a copied log is not shown to the model again
                else -> com.aura.agent.net.StepEcho.strip(com.aura.agent.net.AdStrip.strip(com.aura.agent.net.CallMarkup.strip(m.content))).let { if (it.isNotBlank()) out += "assistant" to JsonPrimitive(it) }
            }
            if (resume) out += "user" to withSteps(JsonPrimitive("The sandbox restarted and your previous run was cut off in the middle. The files you wrote are still on disk. " +
                "Continue the same task from where it stopped (check the current state first if you are unsure); do not start over."))
            // the model must answer a user message last: an assistant message at the end means the run was cut; ask it to go on
            if (steps.isNotBlank() || out.lastOrNull()?.first == "assistant") out += "user" to withSteps(JsonPrimitive("Continue."))
            return buildJsonArray { out.takeLast(60).forEach { (r, c) -> add(buildJsonObject { put("role", r); put("content", c) }) } }
        }
    }
}
