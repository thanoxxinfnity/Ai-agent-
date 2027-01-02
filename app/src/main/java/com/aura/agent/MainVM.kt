package com.aura.agent

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aura.agent.agent.AgentRunner
import com.aura.agent.agent.AgentService
import com.aura.agent.data.*
import com.aura.agent.net.GitHub
import com.aura.agent.net.Llm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.net.Uri
import kotlinx.serialization.json.put

sealed interface Route {
    data object Chat : Route
    data object Settings : Route
    data object Memory : Route
    data object Mcp : Route
    data object McpBrowse : Route
    data object Browse : Route
    data object Panels : Route
    data object Tandem : Route
    data object Canvas : Route
    data class CanvasView(val chatId: String) : Route
    data class PanelView(val id: String) : Route
    data class Provider(val id: String?, val preset: String? = null) : Route
}

@OptIn(ExperimentalCoroutinesApi::class)
class MainVM(private val app: Application) : AndroidViewModel(app) {
    private val a = app as App
    val store = a.store
    val runner = a.runner
    /** the application, for helpers that need it */
    val appRef: App get() = a
    /** the project a new chat will join (picked in the menu before the first message) */
    val pendingProject = MutableStateFlow<String?>(null)

    /** copies the chat on screen into a new chat (same messages, repository and project) and opens it, so a different direction can be tried without touching the original */
    fun branchChat() {
        val id = currentId.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val src = dao.chat(id) ?: return@launch
            val copy = Ids.id()
            dao.upsertChat(ChatEntity(copy, ("Branch of " + src.title).take(50), Ids.now(), Ids.now(), repo = src.repo, extraRepos = src.extraRepos, titled = true))
            var t = Ids.now()
            for (m in dao.messagesOnce(id).filter { it.role != "switch" }) dao.upsertMessage(m.copy(id = Ids.id(), chatId = copy, createdAt = t++, toolCallId = m.toolCallId))
            a.extras.projectOf(id)?.let { a.extras.setChatProject(copy, it.id) }
            kotlinx.coroutines.withContext(Dispatchers.Main) { openChat(copy) }
        }
    }

    /** shrinks the chat now: older steps are folded into a summary (the same as the automatic one) */
    /** writes a Work summary entry for this chat now; [done] gets whether it worked */
    // ---- long-press on a message you sent: edit it, improve it, retry from it ----
    /** the sent message being edited: sending replaces it and everything after it */
    val editing = MutableStateFlow<MessageEntity?>(null)
    /** "Improve prompt": (what you wrote, the improved text), so the original is one tap away */
    val improved = MutableStateFlow<Pair<String, String>?>(null)
    val improving = MutableStateFlow(false)

    private suspend fun busy(id: String) = runner.isActive(id) || a.window.pending(id) != null || a.cloud.pending(id) != null

    fun startEdit(m: MessageEntity, text: String = m.content) {
        viewModelScope.launch(Dispatchers.IO) {
            if (busy(m.chatId)) { notice.value = "Stop the current task first, then edit the message."; return@launch }
            editing.value = m
            pending.value = Attachments.parse(m.attachments)
            prefill.value = text
        }
    }

    fun cancelEdit() { editing.value = null; pending.value = emptyList(); prefill.value = "" }

    /** sends the same message again: the replies after it are replaced */
    fun retryFrom(m: MessageEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            if (busy(m.chatId)) { notice.value = "Stop the current task first, then retry."; return@launch }
            editing.value = m
            pending.value = Attachments.parse(m.attachments)
            withContext(Dispatchers.Main) { send(m.content) }
        }
    }

    /** the same request, written clearer by the AI; it goes into the message box so you can check it before sending */
    fun improvePrompt(text: String, edit: MessageEntity? = null) {
        val t = text.trim()
        if (t.isEmpty() || improving.value) return
        viewModelScope.launch(Dispatchers.IO) {
            if (edit != null && busy(edit.chatId)) { notice.value = "Stop the current task first, then edit the message."; return@launch }
            improving.value = true
            try {
                val better = com.aura.agent.agent.PromptPolish.improve(a, t)
                if (better == null) { notice.value = "Could not improve the prompt right now. Check the model in Settings and try again."; return@launch }
                if (edit != null) { editing.value = edit; pending.value = Attachments.parse(edit.attachments) }
                improved.value = t to better
                prefill.value = better
            } finally { improving.value = false }
        }
    }

    // ---- waiting messages (typed while the AI works), shown in the message box like a queue ----
    /** [key] is "q:<index>" for the phone's own queue or the message id in sandbox/cloud mode; [removable] = not read by the AI yet */
    data class QueueItem(val key: String, val text: String, val removable: Boolean)

    /** "Send now": stop the current step and start again with the waiting messages first */
    fun sendQueuedNow() {
        val id = currentId.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            when {
                runner.isActive(id) -> { runner.sendQueuedNow(id); AgentService.start(app) }
                a.window.pending(id) != null -> a.window.sendNow(id)
                a.cloud.pending(id) != null -> { a.cloud.cancel(id); a.cloud.submit(id) }
            }
        }
    }

    /** removes a waiting message; with [edit] its text goes back into the message box */
    fun unqueue(key: String, edit: Boolean) {
        val id = currentId.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val text = if (key.startsWith("q:")) runner.unqueue(id, key.removePrefix("q:").toIntOrNull() ?: -1)?.text
                else a.window.unqueue(key)?.content
            if (edit && text != null) prefill.value = text
        }
    }

    // ---- background jobs the sandbox agent left running in this chat ("2 running tasks") ----
    val bgJobs = MutableStateFlow<List<com.aura.agent.net.BgJob>>(emptyList())
    suspend fun refreshBgJobs(): Boolean {
        val id = currentId.value
        if (id == null || !a.window.enabled()) { bgJobs.value = emptyList(); return false }
        val list = runCatching { a.window.client(id).bgList(id) }.getOrNull() ?: return bgJobs.value.any { it.running }
        if (currentId.value == id) bgJobs.value = list
        return list.any { it.running }
    }
    /** the variable names the user's keys get on the sandbox (Settings shows them; never the values) */
    fun sandboxKeyNames(): List<String> = com.aura.agent.agent.SandboxKeys.of(a).map { it.env }
    /** every variable the sandbox gets from the app, with where it comes from */
    fun sandboxKeys(): List<com.aura.agent.agent.SandboxKeys.Key> = com.aura.agent.agent.SandboxKeys.of(a)
    /** names set on the sandbox itself; null = the server is too old to say; throws when it cannot be reached */
    suspend fun sandboxOwnNames(): List<String>? = withContext(Dispatchers.IO) { a.window.client().envNames() }

    /** Settings > Update the sandbox server */
    fun updateSandboxServer(done: (String) -> Unit) = viewModelScope.launch(Dispatchers.IO) {
        val msg = runCatching { a.window.updateServerNow() }.getOrElse { "Could not reach your sandbox: ${it.message}" }
        withContext(Dispatchers.Main) { done(msg) }
    }

    fun stopBgJob(jobId: String) = viewModelScope.launch(Dispatchers.IO) { runCatching { a.window.client(currentId.value).bgStop(jobId) }; refreshBgJobs() }

    /** the user's sandboxes: the question "which sandbox?" when more than one is connected */
    val sandboxes get() = a.sandboxes
    val studio get() = a.studio
    val scheduled get() = a.extras.scheduled
    fun cancelScheduled(checkId: String) = a.extras.removeScheduled(checkId)

    fun summarizeNow(done: (Boolean) -> Unit) { val id = currentId.value ?: return done(false); viewModelScope.launch(Dispatchers.IO) { val ok = runCatching { runner.writeWorkSummary(id) }.getOrDefault(false); withContext(Dispatchers.Main) { done(ok) } } }

    fun compactNow() { val id = currentId.value ?: return; viewModelScope.launch(Dispatchers.IO) { runCatching { runner.maybeCompact(id, force = true) } } }

    val voice get() = a.voice
    /** reads an answer aloud with the voice this chat has chosen (or the app voice) */
    fun speak(id: String, text: String) {
        (a.voice as? com.aura.agent.agent.VoiceEngine)?.voiceOverride = currentId.value?.let { a.extras.chatVoice(it) }?.takeIf { it.isNotBlank() }
        a.voice.speak(id, text)
    }
    private val dao = a.db.dao()

    val route = MutableStateFlow<Route>(Route.Chat)
    val currentId = MutableStateFlow<String?>(null)

    /** plan mode of the chat on screen; before the first message it is kept here and given to the new chat */
    private val pendingPlan = MutableStateFlow(false)
    val planOn: StateFlow<Boolean> = combine(currentId, a.extras.planChats, pendingPlan) { id, set, pend -> if (id == null) pend else id in set }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun setPlan(on: Boolean) { val id = currentId.value; if (id == null) pendingPlan.value = on else a.extras.setPlan(id, on) }
    /** the user approves the plan: plan mode ends and the agent is told to carry it out */
    fun approvePlan() {
        val id = currentId.value ?: return
        a.extras.setPlan(id, false)
        send("Plan approved. Carry it out now, step by step, and verify each part.")
    }


    val chats = dao.chats().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val messages = currentId.flatMapLatest { id -> if (id == null) flowOf(emptyList()) else dao.messages(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    /** turnId -> number of unrestored checkpoints, for the current chat */
    val checkpointTurns = currentId.flatMapLatest { id -> if (id == null) flowOf(emptyList()) else dao.checkpoints(id) }
        .map { list -> list.filter { !it.restored }.groupBy { it.turnId }.mapValues { it.value.size } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())
    val running = combine(runner.active, currentId) { act, id -> id != null && id in act }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /** One check of this chat's cloud answer; the chat screen calls it every 2 seconds while it is open. */
    suspend fun cloudPoll() { val id = currentId.value ?: return; withContext(Dispatchers.IO) { a.cloud.poll(id); a.window.poll(id) } }
    fun cloudStopWaiting() { val id = currentId.value ?: return; viewModelScope.launch(Dispatchers.IO) { a.cloud.cancel(id); a.window.cancel(id) } }

    init {
        // opening the app brings home every answer the cloud finished while the phone was offline or closed
        viewModelScope.launch(Dispatchers.IO) { if (a.cloud.enabled()) runCatching { a.cloud.resumeAll() }; if (a.window.enabled()) runCatching { a.window.resumeAll() } }
        viewModelScope.launch(Dispatchers.IO) {
            if (dao.runningChats().isNotEmpty() && runner.active.value.isEmpty()) AgentService.start(app, resume = true)
        }
    }

    // ---- attachments (images and files the user adds before sending)
    val pending = MutableStateFlow<List<Attachment>>(emptyList())
    val attachMsg = MutableStateFlow("")

    fun attach(uris: List<Uri>) {
        viewModelScope.launch {
            for (u in uris) {
                if (pending.value.size >= Attachments.MAX_FILES) { attachMsg.value = "You can attach up to ${Attachments.MAX_FILES} files per message."; break }
                Attachments.import(app, u).onSuccess { a -> pending.value = pending.value + a }.onFailure { attachMsg.value = it.message ?: "Could not read that file." }
            }
        }
    }

    fun removePending(a: Attachment) {
        pending.value = pending.value - a
        runCatching { java.io.File(a.path).delete() }
    }

    // ---- repository chosen when a chat starts
    data class RepoInfo(val full: String, val private: Boolean, val description: String)
    val pendingRepo = MutableStateFlow(store.defaultRepo())
    /** more repositories chosen before the first message of a new chat */
    val pendingExtra = MutableStateFlow<List<String>>(emptyList())
    val repos = MutableStateFlow<List<RepoInfo>>(emptyList())
    val reposState = MutableStateFlow("")   // "", "loading", or an error message

    companion object { const val GITHUB_EXPIRED = "GITHUB_EXPIRED" }

    fun loadRepos(force: Boolean = false) {
        val token = store.githubToken.value
        if (token.isBlank()) { reposState.value = "Sign in with GitHub to pick a repository."; return }
        if (!force && repos.value.isNotEmpty()) return
        reposState.value = "loading"
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val gh = GitHub(token, a.cloudApi)
                val all = ArrayList<RepoInfo>()
                for (page in 1..3) {
                    val arr = gh.call("GET", "/user/repos?per_page=100&page=$page&sort=updated&affiliation=owner,collaborator,organization_member") as? kotlinx.serialization.json.JsonArray ?: break
                    arr.forEach { e ->
                        val o = e as kotlinx.serialization.json.JsonObject
                        all += RepoInfo(
                            (o["full_name"] as kotlinx.serialization.json.JsonPrimitive).content,
                            (o["private"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true",
                            (o["description"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content.orEmpty(),
                        )
                    }
                    if (arr.size < 100) break
                }
                repos.value = all; reposState.value = ""
            } catch (e: com.aura.agent.net.GhError) {
                if (e.code == 401) {
                    // GitHub no longer accepts this login (revoked, or replaced by newer sign-ins: an app keeps only its 10 newest tokens). Forget it so the app asks to sign in again.
                    store.setGithub("", store.githubUser.value)
                    reposState.value = GITHUB_EXPIRED
                } else reposState.value = e.message ?: "Could not load repositories"
            } catch (e: Exception) {
                reposState.value = e.message ?: "Could not load repositories"
            }
        }
    }

    suspend fun createRepo(name: String, description: String, private: Boolean, select: Boolean = true): Result<String> = runCatching {
        val token = store.githubToken.value
        require(token.isNotBlank()) { "Sign in with GitHub first." }
        val r = GitHub(token, a.cloudApi).call("POST", "/user/repos", kotlinx.serialization.json.buildJsonObject {
            put("name", name.trim()); put("description", description.trim()); put("private", private); put("auto_init", true)
        }) as kotlinx.serialization.json.JsonObject
        val full = (r["full_name"] as kotlinx.serialization.json.JsonPrimitive).content
        repos.value = listOf(RepoInfo(full, private, description)) + repos.value
        if (select) pendingRepo.value = full
        full
    }

    fun openChat(id: String?) { if (editing.value?.chatId != id) { editing.value = null; improved.value = null }; if (currentId.value != id) closeFind(); currentId.value = id; pendingRepo.value = if (id == null) store.defaultRepo() else ""; pendingExtra.value = emptyList(); route.value = Route.Chat }

    /** Every repository attached to the chat on screen (or being prepared), the main one first. */
    fun repoList(chat: ChatEntity?): List<String> =
        if (chat != null) chat.allRepos() else (listOf(pendingRepo.value) + pendingExtra.value).filter { it.isNotBlank() }.distinct()

    /** Adds a repository to this chat, before or after the first message. The first one becomes the main repository. */
    fun attachRepo(full: String) {
        val id = currentId.value
        if (id == null) {
            if (pendingRepo.value.isBlank()) pendingRepo.value = full
            else if (full != pendingRepo.value && full !in pendingExtra.value) pendingExtra.value = pendingExtra.value + full
            store.lastRepo = full
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val c = dao.chat(id) ?: return@launch
            val all = c.allRepos()
            if (full in all) return@launch
            val next = all + full
            dao.setRepos(id, next.first(), next.drop(1).joinToString(","))
            store.lastRepo = full
        }
    }

    fun detachRepo(full: String) {
        val id = currentId.value
        if (id == null) {
            val all = (listOf(pendingRepo.value) + pendingExtra.value).filter { it.isNotBlank() && it != full }
            pendingRepo.value = all.firstOrNull().orEmpty(); pendingExtra.value = all.drop(1)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val c = dao.chat(id) ?: return@launch
            val rest = c.allRepos().filter { it != full }
            dao.setRepos(id, rest.firstOrNull().orEmpty(), rest.drop(1).joinToString(","))
        }
    }
    fun go(r: Route) { route.value = r }

    /** Mic dictation (Zauric Speech-to-Text): the phone listens (online by default), the text lands in the message box, a model tidies it behind. */
    val dictation = com.aura.agent.agent.Dictation(a, com.aura.agent.agent.AndroidSpeechEngine(a) { a.extras.dictationEngine.value != "device" }, com.aura.agent.agent.AndroidStreams(a), viewModelScope)

    override fun onCleared() { dictation.release(); super.onCleared() }

    /** A short message above the message box, for example "key saved". */
    val notice = MutableStateFlow("")

    /** the Ultra Game Dev opening plays: switched on, or a chat where a game was just asked for the first time */
    val gameIntro = MutableStateFlow(false)

    fun send(text: String) {
        val t0 = text.trim()
        val atts = pending.value
        if (t0.isEmpty() && atts.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            // keys pasted into the message or into an attached text file go into the hidden key box and never reach the model or the history
            val cap = com.aura.agent.agent.SecretCapture.capture(t0, a.extras)
            val savedNames = ArrayList(cap.saved); var removedBlocks = cap.removed
            for (att in atts.filter { it.kind == "text" }) {
                val f = java.io.File(att.path)
                val txt = runCatching { f.readText() }.getOrNull() ?: continue
                val r = com.aura.agent.agent.SecretCapture.capture(txt, a.extras)
                if (r.saved.isNotEmpty() || r.removed > 0) { runCatching { f.writeText(r.text) }; savedNames += r.saved; removedBlocks += r.removed }
            }
            if (savedNames.isNotEmpty() || removedBlocks > 0) notice.value =
                (if (savedNames.isNotEmpty()) "Key saved securely as ${savedNames.distinct().joinToString { "'$it'" }}. The AI cannot see it, and it will not be pushed to GitHub. " else "") +
                    (if (removedBlocks > 0) "A private key was removed from your message. " else "") + "Manage keys in Settings > API keys."
            val t = cap.text
            var id = currentId.value
            // editing a sent message: it and the replies after it make way for the new version
            editing.value?.let { e ->
                editing.value = null; improved.value = null
                if (e.chatId == id) {
                    if (busy(e.chatId)) { notice.value = "Stop the current task first, then edit the message."; return@launch }
                    dao.deleteMessagesFrom(e.chatId, e.createdAt)
                }
            }
            if (id == null) {
                id = Ids.id()
                dao.upsertChat(ChatEntity(id, "New chat", Ids.now(), Ids.now(), repo = pendingRepo.value, extraRepos = pendingExtra.value.joinToString(",")))
                pendingExtra.value = emptyList()
                if (pendingRepo.value.isNotBlank()) store.lastRepo = pendingRepo.value
                currentId.value = id
                if (pendingPlan.value) { a.extras.setPlan(id, true); pendingPlan.value = false }
                pendingProject.value?.let { a.extras.setChatProject(id, it) }
            }
            // "which sandbox?" is open for this chat and the user typed the answer ("sandbox 2", "the free one"): it is taken as the answer
            if (atts.isEmpty() && a.sandboxes.answerByText(id, t)) return@launch
            if (a.window.pending(id) != null) {
                // the sandbox is working: the message is queued and the running task reads it after its current step
                a.window.enqueue(id, t, Attachments.toJson(atts)); pending.value = emptyList(); a.extras.resetChain(id)
                return@launch
            }
            if (a.cloud.enabled() && a.cloud.pending(id) != null) {
                a.cloud.enqueue(id, t, Attachments.toJson(atts)); pending.value = emptyList(); a.extras.resetChain(id)
                return@launch
            }
            if (runner.isActive(id)) {
                // the agent is working: the message waits and is read at the next safe point of the same run
                runner.enqueue(id, t, Attachments.toJson(atts)); pending.value = emptyList(); a.extras.resetChain(id)
                return@launch
            }
            if (com.aura.agent.agent.GameDev.wants(t) && !com.aura.agent.agent.GameDev.active(a, id)) gameIntro.value = true
            pending.value = emptyList()
            dao.upsertMessage(MessageEntity(Ids.id(), id, "user", t, Ids.now(), attachments = Attachments.toJson(atts)))
            dao.touch(id, Ids.now())
            a.extras.resetChain(id)   // a real message from the user restarts the count of scheduled wake-ups
            if (a.window.enabled()) { a.window.submit(id); return@launch }   // window mode: the sandbox runs the whole agent, this phone only shows it
            if (a.cloud.enabled()) { a.cloud.submit(id); return@launch }   // Cloud Agent Gateway: no service, no loop; the chat screen asks while it is open
            // no network at all: the message is kept and goes out by itself when the phone is online again
            if (com.aura.agent.agent.OfflineSend.noNetwork(a)) { com.aura.agent.agent.OfflineSend.hold(a, id); return@launch }
            runner.start(id)
            AgentService.start(app)
        }
    }

    fun restoreTurn(turnId: String) {
        val id = currentId.value ?: return
        runner.restoreTurn(id, turnId)
        AgentService.start(app)
    }

    fun stop() { currentId.value?.let { runner.stop(it) } }

    /** The Company's Pause: no new ticket starts and the running ones stop at their next step, their changes rolled back. */
    fun companyPause() {
        val id = currentId.value ?: return
        com.aura.agent.agent.Company.markPause(id)
        com.aura.agent.agent.Company.paused += id
        viewModelScope.launch(Dispatchers.IO) { if (a.window.pending(id) != null) a.window.companyControl(id, "pause") }
    }

    /** Resume: a pause that has not stopped the run yet is taken back; a stopped run goes on when the CEO resumes the saved board. */
    fun companyResume() {
        val id = currentId.value ?: return
        com.aura.agent.agent.Company.paused.remove(id)
        val l = com.aura.agent.agent.Company.live.value[id]
        if (l != null && l.running && l.pauseAsked) {
            com.aura.agent.agent.Company.live.value = com.aura.agent.agent.Company.live.value + (id to l.copy(pauseAsked = false))
            viewModelScope.launch(Dispatchers.IO) { if (a.window.pending(id) != null) a.window.companyControl(id, "go") }
        } else send("Resume the Aurion work.")
    }

    fun rename(id: String, title: String) = viewModelScope.launch(Dispatchers.IO) { dao.setTitle(id, title.trim().take(50), true) }

    fun delete(id: String) = viewModelScope.launch(Dispatchers.IO) {
        runner.stop(id)
        val files = dao.attachmentJsonOf(id)
        dao.deleteMessages(id); dao.deleteChat(id); a.tasks.forget(id); com.aura.agent.agent.Iris.forget(a, id)
        a.extras.tandem.value.filter { it.chatId == id }.forEach { a.extras.removeTandem(it.id) }
        a.extras.setDesign(id, null)
        runCatching { com.aura.agent.agent.Tandem.pump(a) }
        runCatching { com.aura.agent.agent.PhoneStorage.forget(a, files) }
        if (currentId.value == id) currentId.value = null
    }

    // ---- find in chat: the bar under the top bar, what is searched, which match is shown and how many there are ----
    val findOpen = MutableStateFlow(false)
    val findQuery = MutableStateFlow("")
    val findAt = MutableStateFlow(0)
    val findTotal = MutableStateFlow(0)
    fun closeFind() { findOpen.value = false; findQuery.value = ""; findAt.value = 0; findTotal.value = 0 }

    /** the "Dictate" app shortcut asks the chat screen to start listening */
    val dictateRequest = MutableStateFlow(false)

    /**
     * "Branch from here" on a message you sent: a new chat with the conversation before it, and that message back in the box (with
     * its files) to change and send. The original chat stays as it is.
     */
    fun branchFrom(m: MessageEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val src = dao.chat(m.chatId) ?: return@launch
            val copy = Ids.id()
            dao.upsertChat(ChatEntity(copy, ("Branch of " + src.title).take(50), Ids.now(), Ids.now(), repo = src.repo, extraRepos = src.extraRepos, titled = true))
            var t = Ids.now()
            for (x in dao.messagesOnce(m.chatId).filter { it.role != "switch" && it.createdAt < m.createdAt }) dao.upsertMessage(x.copy(id = Ids.id(), chatId = copy, createdAt = t++))
            a.extras.projectOf(m.chatId)?.let { a.extras.setChatProject(copy, it.id) }
            withContext(Dispatchers.Main) {
                openChat(copy)
                pending.value = Attachments.parse(m.attachments)
                prefill.value = m.content
                notice.value = "New branch: change the message and send it. The original chat is kept."
            }
        }
    }

    /** the chat on screen as a Markdown file, handed to the share sheet (save it to Files, send it, keep it in notes) */
    fun exportChat() {
        val id = currentId.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val chat = dao.chat(id) ?: return@launch
            val md = com.aura.agent.agent.ChatExport.markdown(chat.title, dao.messagesOnce(id).filter { !it.compacted || it.role == "user" })
            val dir = java.io.File(a.filesDir, "generated").apply { mkdirs() }
            val f = java.io.File(dir, com.aura.agent.agent.ChatExport.fileName(chat.title))
            runCatching { f.writeText(md) }.onFailure { notice.value = "Could not write the file: ${it.message}"; return@launch }
            val r = com.aura.agent.agent.AndroidActions.share(a, f)
            if (r.startsWith("ERROR")) notice.value = r.removePrefix("ERROR: ")
        }
    }

    /** text, pictures or files shared to Zauric from another app: a new chat with them in the message box, ready to send */
    fun shareIn(text: String, uris: List<Uri>) {
        openChat(null)
        if (text.isNotBlank()) prefill.value = text.take(20_000)
        if (uris.isNotEmpty()) attach(uris)
    }

    // ---- the chat's task list: the user's own changes (the AI changes it with its task tools) ----
    private fun tasksEdit(chatId: String, change: (List<com.aura.agent.data.ChatTask>) -> Result<List<com.aura.agent.data.ChatTask>>) {
        a.tasks.edit(chatId) { list -> change(list).getOrNull() ?: list }
    }

    fun addTask(chatId: String, subject: String) = tasksEdit(chatId) { com.aura.agent.data.TaskList.create(it, subject, byYou = true).map { r -> r.first } }

    fun setTaskStatus(chatId: String, id: String, status: String) = tasksEdit(chatId) { com.aura.agent.data.TaskList.update(it, id, status = status, byYou = true).map { r -> r.first } }

    fun editTask(chatId: String, id: String, subject: String, description: String) =
        tasksEdit(chatId) { com.aura.agent.data.TaskList.update(it, id, subject = subject, description = description, byYou = true).map { r -> r.first } }

    fun deleteTask(chatId: String, id: String) = tasksEdit(chatId) { com.aura.agent.data.TaskList.update(it, id, status = com.aura.agent.data.ChatTask.DELETED, byYou = true).map { r -> r.first } }

    fun clearDoneTasks(chatId: String) = a.tasks.edit(chatId) { com.aura.agent.data.TaskList.clearDone(it) }

    // ---- settings helpers ----
    /** Signs in with a personal access token the user made on GitHub (the only sign-in: it needs no server of ours). The token is checked with GitHub first. */
    suspend fun signInWithToken(token: String): Result<String> = runCatching {
        val t = token.trim()
        require(t.isNotBlank()) { "Paste a token first." }
        val user = GitHub(t, a.cloudApi).login()
        store.setGithub(t, user)
        if (reposState.value == GITHUB_EXPIRED) { reposState.value = ""; loadRepos(force = true) }
        user
    }.recoverCatching { e -> throw IllegalStateException(if (e is com.aura.agent.net.GhError && e.code == 401) "GitHub does not accept this token (401). Check that it is copied completely and has the repo and workflow scopes." else e.message ?: "Could not sign in with this token.") }

    suspend fun connectCodespace(token: String): Result<String> = runCatching {
        val t = token.trim()
        val user = com.aura.agent.net.Codespaces.verify(t)
        store.setCodespace(t, user)
        user
    }

    suspend fun connectVercel(token: String, team: String): Result<String> = runCatching {
        val t = token.trim(); val tm = team.trim()
        val user = com.aura.agent.net.Vercel(t, tm, a.vercelBase).whoami()
        store.setVercel(t, user, tm)
        user
    }

    fun removeVercel() { store.setVercel("", "", "") }

    // ---- memory (the same rules the agent's tools use)
    val memories = dao.memories().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val memoryRepo by lazy { com.aura.agent.agent.MemoryRepo(a) }
    val memoryMsg = MutableStateFlow("")

    fun saveMemory(key: String, value: String, category: String, oldKey: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            if (oldKey != null && com.aura.agent.agent.MemoryRules.normKey(oldKey) != com.aura.agent.agent.MemoryRules.normKey(key)) memoryRepo.delete(oldKey)
            memoryRepo.save(key, value, category).onFailure { memoryMsg.value = it.message ?: "Could not save" }.onSuccess { memoryMsg.value = "" }
        }
    }

    fun deleteMemory(key: String) { viewModelScope.launch(Dispatchers.IO) { memoryRepo.delete(key) } }

    fun pinRepo(full: String) { viewModelScope.launch(Dispatchers.IO) { memoryRepo.pinRepo(full) } }

    /** the file in another app the user picks; the result is shown in the preview when it fails */
    fun openWith(f: java.io.File): String = com.aura.agent.agent.AndroidActions.openWith(a, f)

    // ---- Canvas ----
    /** the chat where all handed-over work happens; with a project, that project's own */
    fun openTandem(projectId: String? = null) { viewModelScope.launch(Dispatchers.IO) { val id = com.aura.agent.agent.Tandem.home(a, projectId); withContext(Dispatchers.Main) { openChat(id) } } }

    fun openDesign(chatId: String) { openChat(chatId); go(Route.CanvasView(chatId)) }

    /** a message into this chat, from a screen that is not the chat itself */
    fun sendTo(chatId: String, text: String) { if (currentId.value != chatId) { val r = route.value; openChat(chatId); route.value = r }; send(text) }

    fun newDesign(kind: String, look: String, text: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val id = Ids.id()
            dao.upsertChat(ChatEntity(id, com.aura.agent.agent.Tandem.titleOf(text).take(50), Ids.now(), Ids.now(), titled = true))
            a.extras.setDesign(id, kind)
            withContext(Dispatchers.Main) {
                openDesign(id)
                send((com.aura.agent.agent.Canvas.kind(kind)?.title ?: "Design") + ": " + text + (if (look == com.aura.agent.agent.Canvas.LOOKS[0]) "" else "\nLook: " + look.lowercase()))
            }
        }
    }

    /** a new design whose first version is this template, open and live at once; nothing is asked of the AI yet */
    fun newFromTemplate(t: com.aura.agent.agent.Canvas.Template) {
        viewModelScope.launch(Dispatchers.IO) {
            val c = com.aura.agent.agent.Canvas; val id = Ids.id(); val now = Ids.now()
            val page = runCatching { c.templatePage(a, t.id) }.getOrNull() ?: return@launch
            dao.upsertChat(ChatEntity(id, t.name, now, now, titled = true))
            a.extras.setDesign(id, c.TEMPLATE.id)
            dao.upsertMessage(MessageEntity(Ids.id(), id, "user", "Start from the template ${t.name}.", now))
            dao.upsertMessage(MessageEntity(Ids.id(), id, "assistant", c.templateMessage(t, page), now + 1))
            withContext(Dispatchers.Main) { openDesign(id) }
        }
    }

    fun saveAdjusted(chatId: String, title: String, html: String, changes: Map<String, String>) {
        viewModelScope.launch(Dispatchers.IO) {
            val c = com.aura.agent.agent.Canvas
            dao.upsertMessage(MessageEntity(Ids.id(), chatId, "assistant", c.adjustedMessage(title, c.adjusted(html, changes), changes), Ids.now())); dao.touch(chatId, Ids.now())
        }
    }

    fun shareDesign(title: String, html: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val f = java.io.File(java.io.File(a.filesDir, "generated").apply { mkdirs() }, title.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().take(40).ifBlank { "design" } + ".html")
            f.writeText(html)
            withContext(Dispatchers.Main) { shareFile(Attachment(f.name, "text/html", f.length(), f.path, "text")) }
        }
    }

    fun shareFile(att: Attachment) {
        if (att.remoteOnly) { shareLink(att); return }
        val f = java.io.File(att.path)
        a.voice.error.value = com.aura.agent.agent.AndroidActions.share(a, f).takeIf { it.startsWith("ERROR") }.orEmpty()
    }

    // ---- files kept outside the phone (Settings > Files Zauric sends): the chat has a link, the file comes when it is wanted ----
    /** the file being downloaded for a preview or a save, for the card's spinner */
    val fetching = MutableStateFlow<String?>(null)

    /** space taken by files Zauric keeps on the phone (Settings > Files Zauric sends) */
    fun phoneFilesBytes(): Long = java.io.File(a.filesDir, "generated").walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun openLink(att: Attachment) { att.url?.let { com.aura.agent.agent.AndroidActions.openUrl(a, it).takeIf { r -> r.startsWith("ERROR") }?.let { r -> attachMsg.value = r } } }

    fun shareLink(att: Attachment) {
        val url = att.url ?: return
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, url).putExtra(android.content.Intent.EXTRA_SUBJECT, att.name)
        com.aura.agent.agent.AndroidActions.launch(a, android.content.Intent.createChooser(send, "Share the link to ${att.name}"), "Share ${att.name}", url)
    }

    fun copyLink(att: Attachment) {
        val url = att.url ?: return
        runCatching { (a.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText(att.name, url)) }
        attachMsg.value = ""
    }

    /** A passing copy of a file kept outside the phone; null (and a message) when it cannot be downloaded. */
    private suspend fun fetchRemote(att: Attachment): Attachment? {
        fetching.value = att.url
        return try {
            val f = com.aura.agent.agent.FileStores.download(a, att, com.aura.agent.agent.FileStores.cacheFile(a, att))
            attachMsg.value = ""
            att.copy(path = f.absolutePath)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) {
            attachMsg.value = "Could not download ${att.name}: ${e.message}"
            null
        } finally { fetching.value = null }
    }

    /** Packs everything in the built-in phone workspace into one ZIP and opens the share sheet. */
    fun shareWorkspaceZip() {
        viewModelScope.launch(Dispatchers.IO) {
            val dir = com.aura.agent.agent.Workspace.dir(a)
            val files = dir.walkTopDown().filter { it.isFile }.toList()
            if (files.isEmpty()) { attachMsg.value = "The phone workspace is empty for now."; return@launch }
            val out = java.io.File(a.filesDir, "generated/aura-workspace.zip").also { it.parentFile?.mkdirs() }
            java.util.zip.ZipOutputStream(out.outputStream().buffered()).use { z -> files.forEach { f -> z.putNextEntry(java.util.zip.ZipEntry(f.relativeTo(dir).path)); f.inputStream().use { it.copyTo(z) }; z.closeEntry() } }
            val r = com.aura.agent.agent.AndroidActions.share(a, out)
            if (r.startsWith("ERROR")) attachMsg.value = r
        }
    }

    val previewFile = MutableStateFlow<Attachment?>(null)
    /** the preview opens straight in edit mode (from the file card's menu) */
    val previewEdit = MutableStateFlow(false)
    /** text to put in the message box, for example "Edit report.md: " */
    val prefill = MutableStateFlow<String?>(null)
    fun openPreview(att: Attachment) {
        // a kept-elsewhere file the app cannot show is not downloaded just to say so
        if (att.remoteOnly && com.aura.agent.data.Previewable.kind(att.name, att.mime) == null) { previewEdit.value = false; previewFile.value = att; return }
        if (att.remoteOnly) { viewModelScope.launch { fetchRemote(att)?.let { previewEdit.value = false; previewFile.value = it } }; return }
        previewEdit.value = false; previewFile.value = att
    }
    fun openEditor(att: Attachment) { previewEdit.value = true; previewFile.value = att }
    fun closePreview() { previewFile.value = null; previewEdit.value = false }
    fun askAboutFile(att: Attachment) { prefill.value = "Please change the file ${att.name}: "; closePreview() }

    fun saveFileToPhone(att: Attachment) {
        viewModelScope.launch(Dispatchers.IO) {
            if (att.remoteOnly) {
                // straight to the phone's Downloads: the passing copy is removed, so Zauric keeps nothing
                val got = fetchRemote(att) ?: return@launch
                attachMsg.value = com.aura.agent.agent.AndroidActions.saveToPhone(a, java.io.File(got.path))
                java.io.File(got.path).delete()
                return@launch
            }
            attachMsg.value = com.aura.agent.agent.AndroidActions.saveToPhone(a, java.io.File(att.path))
        }
    }

    fun removeCodespace() { store.setCodespace("", "") }

    fun disconnectGithub() = store.setGithub("", "")

    suspend fun fetchModels(p: Provider): Result<com.aura.agent.net.ModelList> = runCatching { Llm.listModelsFull(p) }


    suspend fun addKeyless(kind: String): Result<String> = runCatching {
        val (name, base, models) = when (kind) {
            "pollinations" -> Triple("Pollinations (no key)", "https://text.pollinations.ai/openai", "https://text.pollinations.ai/models")
            else -> error("unknown connector")
        }
        val existing = store.providers.value.firstOrNull { it.baseUrl == base && it.apiKey.isBlank() }
        val draft = existing ?: Provider(id = Ids.id(), name = name, baseUrl = base, modelsUrl = models)
        val full = Llm.listModelsFull(draft)
        val list = full.models
        val p = draft.copy(models = list, skipped = emptyList(), pick = "all", blocked = full.blocked, defaultModel = list.firstOrNull { it !in full.blocked }.orEmpty())
        store.upsertProvider(p)
        store.select(p.id, p.defaultModel)
        "${list.size} models connected"
    }

    // ---- free providers (no key) ----
    suspend fun connectFree(id: String): Result<String> = runCatching {
        val e = com.aura.agent.net.FreeCatalog.entry(id) ?: error("unknown provider")
        val list = com.aura.agent.net.FreeCatalog.models(e)
        val old = com.aura.agent.net.FreeCatalog.connected(e, store.providers.value)
        val p = (old ?: Provider(id = Ids.id(), name = e.name, baseUrl = e.baseUrl, modelsUrl = e.modelsUrl))
            .copy(models = list.models, skipped = emptyList(), pick = "all", blocked = list.blocked, free = list.models, priced = true, contexts = list.contexts, defaultModel = list.models.first())
        store.upsertProvider(p)
        if (store.activeProvider.value != p.id) store.select(p.id, p.defaultModel)
        "${list.models.size} free models connected"
    }

    fun disconnectFree(id: String) {
        val e = com.aura.agent.net.FreeCatalog.entry(id) ?: return
        com.aura.agent.net.FreeCatalog.connected(e, store.providers.value)?.let { store.deleteProvider(it.id) }
    }

    // ---- MCP ----
    val extras get() = a.extras
    val mcp get() = a.mcp

    suspend fun connectMcp(s: com.aura.agent.net.McpServer): Result<Int> {
        // the cloud browser lives in Settings > Cloud services: only its switch is kept here
        if (s.id == com.aura.agent.agent.McpHub.CLOUD_BROWSER) extras.setCloudMcpOn(true) else extras.upsertMcp(s.copy(enabled = true))
        return mcp.connect(s.copy(enabled = true))
    }
    fun disconnectMcp(id: String) {
        if (id == com.aura.agent.agent.McpHub.CLOUD_BROWSER) extras.setCloudMcpOn(false) else extras.setMcpEnabled(id, false)
        mcp.disconnect(id)
    }

    // ---- YouTube ----
    /** Reads one video the way the agent does, for the Test button in Settings > YouTube. */
    suspend fun testYoutube(link: String): String = withContext(Dispatchers.IO) { com.aura.agent.agent.LocalTools.youtube(a, link) }
    /** Checks a YouTube Data API key with one small request and saves it when YouTube accepts it. */
    suspend fun saveYoutubeKey(key: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val v = com.aura.agent.net.YouTube.apiDetails("dQw4w9WgXcQ", key.trim())
            extras.setYoutubeKey(key); com.aura.agent.net.YouTube.clearCache()
            Result.success("Saved. YouTube accepted the key (it read \"${v.title.take(40)}\").")
        } catch (e: com.aura.agent.net.YtException) { Result.failure(e) }
    }
    /** Checks a 3D service's key with the service itself and keeps it only when it was accepted. */
    suspend fun saveModelKey(service: String, key: String): Result<String> = withContext(Dispatchers.IO) {
        try { val said = com.aura.agent.net.Models3d.check(service, key); extras.setModelKey(service, key); Result.success(said) } catch (e: com.aura.agent.net.Model3dError) { Result.failure(e) }
    }
    fun removeMcp(id: String) { extras.removeMcp(id); mcp.forget(id) }

    // ---- phone folders ----
    /** Connects a folder picked in the file manager and checks it can really be opened. Returns a message for the user. */
    fun addFolder(uri: Uri): String {
        runCatching { app.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        val f = extras.addFolder(com.aura.agent.agent.FolderAccess.displayName(uri), uri.toString())
        val readable = runCatching { com.aura.agent.agent.FolderAccess.open(app, f).list("") != null }.getOrDefault(false)
        if (!readable) {
            extras.removeFolder(f.id)
            return "Android does not let Zauric open that folder (the Downloads folder and the top of the storage are blocked). Make a new folder with the file manager and pick that one."
        }
        return "Connected ${f.name}."
    }

    // ---- folder browser ----
    val browseFolder = MutableStateFlow<com.aura.agent.data.LocalFolder?>(null)
    val browsePath = MutableStateFlow("")
    val browseEntries = MutableStateFlow<List<com.aura.agent.agent.FolderEntry>?>(null)
    val browseError = MutableStateFlow("")
    private var browseOrigin: Pair<com.aura.agent.data.LocalFolder, String>? = null

    fun openFolder(f: com.aura.agent.data.LocalFolder) { browseFolder.value = f; browsePath.value = ""; route.value = Route.Browse; loadBrowse() }
    fun browseInto(name: String) { browsePath.value = (browsePath.value + "/" + name).trim('/'); loadBrowse() }
    /** One level up; false when already at the top (the caller then leaves the browser). */
    fun browseUp(): Boolean { if (browsePath.value.isBlank()) return false; browsePath.value = browsePath.value.substringBeforeLast('/', ""); loadBrowse(); return true }
    fun loadBrowse() {
        val f = browseFolder.value ?: return
        val path = browsePath.value
        browseEntries.value = null; browseError.value = ""
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val list = com.aura.agent.agent.FolderAccess.open(a, f).list(path)
                if (list == null) browseError.value = "This folder cannot be opened any more. Remove it and add it again."
                browseEntries.value = list.orEmpty().sortedWith(compareByDescending<com.aura.agent.agent.FolderEntry> { it.isDir }.thenBy { it.name.lowercase() })
            } catch (e: Exception) {
                browseError.value = if (e is SecurityException) "Zauric lost access to this folder. Remove it and add it again." else (e.message ?: "Could not read this folder.")
                browseEntries.value = emptyList()
            }
        }
    }

    /** Opens a file of the browsed folder in the viewer: a copy goes to the app's cache (up to 25 MB), so the original is never touched until you save an edit. */
    fun openBrowseFile(name: String) {
        val f = browseFolder.value ?: return
        val rel = (browsePath.value + "/" + name).trim('/')
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val bytes = com.aura.agent.agent.FolderAccess.open(a, f).read(rel, 25 * 1024 * 1024)
                if (bytes == null) { browseError.value = "$name is not there any more."; return@launch }
                if (bytes.size > 25 * 1024 * 1024) { browseError.value = "$name is bigger than 25 MB; open it with another app."; return@launch }
                val dir = java.io.File(a.filesDir, "generated/browse").also { it.mkdirs() }
                val out = java.io.File(dir, com.aura.agent.data.ImageFiles.safeName(name)).also { it.writeBytes(bytes) }
                browseOrigin = f to rel
                val mime = com.aura.agent.agent.AndroidActions.mimeOf(out)
                openPreview(Attachment(out.name, mime, out.length(), out.absolutePath, if (mime.startsWith("image/")) "image" else "file"))
            } catch (e: Exception) { browseError.value = e.message ?: "Could not open $name." }
        }
    }

    /** After an edit in the viewer: a file opened from a folder is written back to that folder. */
    fun onPreviewEdited(file: java.io.File) {
        val (f, rel) = browseOrigin ?: return
        if (file.name != com.aura.agent.data.ImageFiles.safeName(rel.substringAfterLast('/'))) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { com.aura.agent.agent.FolderAccess.open(a, f).write(rel, file.readBytes()) }
                .onSuccess { notice.value = "Saved the change to ${f.name}/$rel." }
                .onFailure { attachMsg.value = "Could not save to ${f.name}: ${it.message}" }
        }
    }

    suspend fun importSkill(url: String): Result<String> = runCatching {
        val sk = Skills.fetch(url) ?: error("Could not read a skill from that URL")
        store.upsertSkill(sk); sk.name
    }
}
