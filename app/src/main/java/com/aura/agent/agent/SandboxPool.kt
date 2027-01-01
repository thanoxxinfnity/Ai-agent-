package com.aura.agent.agent

import com.aura.agent.App
import com.aura.agent.data.Ids
import com.aura.agent.data.SandboxConn
import com.aura.agent.net.CloudClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * The user's sandboxes when there is more than one. Each chat keeps the sandbox it was given, because its files are there. When a
 * task starts and that sandbox is not free (or the chat has none yet), the user is asked which one to use, in the app and by a
 * notification, with each sandbox shown as free, busy or not answering. They can tap one, tap "Use a free one", or type the answer
 * ("sandbox 2", "the free one", "jo khali hai"). With "Use a free sandbox without asking" on in Settings, a free one is taken at once.
 * With a single sandbox nothing is ever asked.
 */
class SandboxPool(private val app: App) {
    /** one sandbox as the question shows it: how many tasks it runs now, why it does not answer (null = it does), and whether this chat's files are there */
    class Option(val sb: SandboxConn, val busy: Int, val problem: String?, val mine: Boolean) {
        val free get() = problem == null && busy == 0
        fun label(): String = when {
            problem != null -> "Not answering"
            busy == 0 -> "Free"
            busy == 1 -> "Busy with 1 task"
            else -> "Busy with $busy tasks"
        }
    }

    class Ask(val id: String, val chatId: String, val chatTitle: String, val options: List<Option>)

    /** the question on screen, if any */
    val ask = MutableStateFlow<Ask?>(null)
    private var answer: CompletableDeferred<String>? = null
    /** one question at a time: a second chat waits for the first answer */
    private val askLock = Mutex()

    /** sandbox id -> chats whose phone run (the cloud_* tools) uses it now */
    private val inUse = ConcurrentHashMap<String, MutableSet<String>>()

    /** tests replace these */
    @Volatile var probe: suspend (SandboxConn) -> Pair<Int, String?> = { sb ->
        val c = client(sb, withKeys = false)
        val problem = c.healthProblem()
        if (problem != null) 0 to problem else (c.serverBusy() ?: 0) to null
    }
    @Volatile var askTimeoutMs = 10 * 60_000L

    fun client(sb: SandboxConn, withKeys: Boolean = true): CloudClient =
        CloudClient(sb.url, "", sb.auth()) { if (withKeys) SandboxKeys.env(SandboxKeys.of(app)) else emptyMap() }

    /** the sandbox a chat works on: its own while it is connected, the first one for a chat that never had one; null when its own was removed */
    fun of(chatId: String): SandboxConn? {
        val bound = app.extras.chatSandbox.value[chatId]
        return if (bound != null) app.extras.sandbox(bound) else app.extras.allSandboxes().firstOrNull()
    }

    fun hold(sandboxId: String, chatId: String) { inUse.getOrPut(sandboxId) { ConcurrentHashMap.newKeySet() } += chatId }
    fun release(sandboxId: String, chatId: String) { inUse[sandboxId]?.remove(chatId) }

    /** this phone's own work on each sandbox, other than [chatId]'s: window tasks it waits for and phone runs that use it */
    private suspend fun localBusy(chatId: String): Map<String, Int> {
        val since = System.currentTimeMillis() - 6 * 3600_000L
        val m = HashMap<String, Int>()
        for (r in app.db.dao().windowPending()) {
            if (r.chatId == chatId || r.toolCallId == null || r.createdAt <= since) continue
            of(r.chatId)?.let { m.merge(it.id, 1, Int::plus) }
        }
        for ((sb, chats) in inUse) { val n = chats.count { it != chatId }; if (n > 0) m.merge(sb, n, Int::plus) }
        return m
    }

    private suspend fun probeNow(sb: SandboxConn): Pair<Int, String?> =
        try { withTimeout(PROBE_MS) { probe(sb) } } catch (e: kotlinx.coroutines.TimeoutCancellationException) { 0 to "it did not answer in time" }

    /** every sandbox with how busy it is now (all asked at the same time, a few seconds at most) */
    suspend fun options(chatId: String): List<Option> = coroutineScope {
        val all = app.extras.allSandboxes()
        val local = localBusy(chatId)
        val mine = app.extras.chatSandbox.value[chatId]
        all.map { sb ->
            async(Dispatchers.IO) {
                val (server, problem) = probeNow(sb)
                // the sandbox counts every task it runs (from any phone); this phone also knows its own that the sandbox may not count yet
                Option(sb, maxOf(server, local[sb.id] ?: 0), problem, sb.id == mine)
            }
        }.awaitAll()
    }

    /**
     * The sandbox for this chat's next task, or null when none is connected. One sandbox: that one, never a question. More: the
     * chat's own one when it is free; otherwise a free one (Settings: "without asking") or the user's answer.
     */
    suspend fun forChat(chatId: String, onStatus: suspend (String) -> Unit = {}): SandboxConn? {
        val all = app.extras.allSandboxes()
        if (all.isEmpty()) return null
        if (all.size == 1) return all[0].also { app.extras.bindSandbox(chatId, it.id) }
        // the chat's own sandbox is asked first: when it is free nothing else is needed (no waiting on the others)
        app.extras.chatSandbox.value[chatId]?.let { app.extras.sandbox(it) }?.let { mine ->
            if ((localBusy(chatId)[mine.id] ?: 0) == 0) {
                val (busy, problem) = probeNow(mine)
                if (problem == null && busy == 0) return mine
            }
        }
        val opts = options(chatId)
        // work running in the background (Tandem) never stops to ask which one
        val pick = if (app.extras.sandboxPick.value == "free" || chatId == Tandem.BRIEF || Tandem.itemOf(app, chatId) != null) bestFree(opts) else askUser(chatId, opts, onStatus)
        app.extras.bindSandbox(chatId, pick.id)
        return pick
    }

    private suspend fun askUser(chatId: String, opts: List<Option>, onStatus: suspend (String) -> Unit): SandboxConn = askLock.withLock {
        val d = CompletableDeferred<String>()
        answer = d
        val title = app.db.dao().chat(chatId)?.title?.takeIf { it.isNotBlank() } ?: "this chat"
        // free ones first, so the obvious answer is at the top
        val shown = opts.sortedWith(compareBy<Option>({ !it.free }, { it.problem != null }, { it.busy }))
        // the chat says it waits before the question shows, so it never reads "Sending..." next to the question
        onStatus(PICKING)
        ask.value = Ask(Ids.id(), chatId, title, shown)
        app.notifyApproval(chatId, summary(shown), heading = "Which sandbox should Zauric use?")
        try {
            val choice = withTimeoutOrNull(askTimeoutMs) { d.await() } ?: FREE
            // the answer can come minutes later: which one is free is asked again
            if (choice == FREE) bestFree(options(chatId)) else app.extras.sandbox(choice) ?: bestFree(options(chatId))
        } finally {
            ask.value = null; answer = null
            app.clearApprovalNotification(chatId)
        }
    }

    /** the answer from the question: a sandbox id, or [FREE] */
    fun resolve(askId: String, choice: String) {
        val a = ask.value ?: return
        if (a.id != askId) return
        answer?.complete(choice)
    }

    /** "Always use a free one": the setting is turned on and this question is answered with a free one */
    fun alwaysFree(askId: String) {
        app.extras.setSandboxPick("free")
        resolve(askId, FREE)
    }

    /** the chat's task was stopped while the question was open: a free one ends the wait (the task itself is gone) */
    fun dismiss(chatId: String) {
        val a = ask.value ?: return
        if (a.chatId == chatId) answer?.complete(FREE)
    }

    /**
     * The user typed the answer instead of tapping it: a sandbox's name or number picks it; "free", "any", "khali", "koi bhi" (and the
     * same in Hindi script) picks a free one. True when the text was the answer, so it is not sent as a message.
     */
    fun answerByText(chatId: String, text: String): Boolean {
        val a = ask.value ?: return false
        if (a.chatId != chatId) return false
        val choice = choiceFromText(text, a.options) ?: return false
        answer?.complete(choice)
        return true
    }

    companion object {
        const val FREE = "free"
        const val PICKING = "Choose a sandbox for this task"
        /** a web terminal is opened (and Zauric's server started in it) at the first look, which can take a while */
        const val PROBE_MS = 25_000L

        private fun bestFree(opts: List<Option>): SandboxConn =
            (opts.firstOrNull { it.mine && it.free } ?: opts.firstOrNull { it.free }
                ?: opts.filter { it.problem == null }.minByOrNull { it.busy } ?: opts.firstOrNull { it.mine } ?: opts.first()).sb

        /** one line for the notification: "Sandbox 2 is free, Sandbox 1 is busy" */
        fun summary(opts: List<Option>): String =
            opts.joinToString(", ") { it.sb.name + " is " + it.label().replaceFirstChar { c -> c.lowercase() } } + ". Tap to choose."

        private val FREE_WORDS = Regex("\\b(free|any|anyone|whichever|khali|khaali|koi bhi|koi bi|jo bhi|kisi bhi|empty|idle)\\b")
        private val FREE_HINDI = listOf("खाली", "कोई भी", "जो भी", "किसी भी", "फ्री")

        /** a sandbox id, [FREE], or null when the text is not an answer to the question */
        fun choiceFromText(text: String, opts: List<Option>): String? {
            val t = text.trim().lowercase()
            if (t.isEmpty() || t.length > 80) return null
            // a name wins over "free" ("use sandbox 2, it is free"); the longest name that matches, so "sandbox 10" is not "sandbox 1"
            opts.filter { it.sb.name.isNotBlank() && t.contains(it.sb.name.lowercase()) }.maxByOrNull { it.sb.name.length }?.let { return it.sb.id }
            // just a number: the sandbox called "... N", else the N-th one shown
            Regex("^#?(\\d{1,2})$").find(t)?.groupValues?.get(1)?.toIntOrNull()?.let { n ->
                opts.firstOrNull { Regex("(^|\\D)$n$").containsMatchIn(it.sb.name.trim()) }?.let { return it.sb.id }
                if (n in 1..opts.size) return opts[n - 1].sb.id
            }
            if (FREE_WORDS.containsMatchIn(t) || FREE_HINDI.any { t.contains(it) }) return FREE
            return null
        }
    }
}
