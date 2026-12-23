package com.aura.agent.agent

import com.aura.agent.App
import com.aura.agent.data.AppJson
import com.aura.agent.data.CompanySeat
import com.aura.agent.data.CompanySetup
import com.aura.agent.data.Provider
import com.aura.agent.net.AppJsonLenient
import com.aura.agent.net.CloudClient
import com.aura.agent.net.LlmMsg
import com.aura.agent.net.LlmRouter
import com.aura.agent.net.ToolCall
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * The Company on the phone (window mode off): the same rules as on the sandbox. The board is kept on this phone, so a run resumes
 * after the app closes; the project lives on the user's sandbox or codespace, where the agents change files with the cloud tools
 * and every ticket's check runs for real. Each ticket has its own [CoreGuard]: backups before every edit, a rollback when a change
 * makes it worse, the hard limits, the matching LESSONS.md lines. Only tickets that run have an agent, two or three at a time.
 */
class CompanyWork(private val app: App) {
    private val store get() = app.store

    companion object {
        /** projects whose company runs right now on this phone */
        private val busy: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val WRITE_TOOLS = setOf("cloud_exec", "cloud_upload", "cloud_edit_file", "cloud_download", "read_lines", "search_code", "find_files", "web_search", "web_fetch", "use_skill", "find_skills", "restore_file", "lesson_save")
        val READ_TOOLS = setOf("cloud_exec", "cloud_download", "read_lines", "search_code", "find_files", "web_search", "web_fetch", "use_skill", "find_skills")
        val FILE_TOOLS = setOf("cloud_upload", "cloud_edit_file")
        private val BACKGROUND = Regex("(^|[^&])&\\s*$|\\bnohup\\b|\\bsetsid\\b|\\bdisown\\b")

        fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9_.-]"), "_").takeLast(70).trim('_').ifBlank { "project" } + "-" + Integer.toHexString(s.hashCode())
    }

    private class Halt(val why: String) : Exception(why)

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true

    /** where a project's board and audit log are kept on this phone */
    fun dir(key: String, project: String): File = File(app.filesDir, "company/" + safe("$key|$project"))

    fun load(dir: File): CompanyBoard? = runCatching { AppJson.decodeFromString(CompanyBoard.serializer(), File(dir, "board.json").readText()) }.getOrNull()

    /** written whole and swapped in, so a crash never leaves half a board */
    fun save(dir: File, b: CompanyBoard) {
        dir.mkdirs()
        b.updated = System.currentTimeMillis() / 1000
        val tmp = File(dir, "board.json.tmp")
        tmp.writeText(Company.boardJson(b))
        if (!tmp.renameTo(File(dir, "board.json"))) { File(dir, "board.json").writeText(tmp.readText()); tmp.delete() }
    }

    /** one short line per event: when, which ticket, which agent, what happened, which files */
    fun audit(dir: File, vararg kv: Pair<String, Any?>) {
        val o = buildJsonObject {
            for ((k, v) in kv) when (v) {
                null -> {}
                is Number -> put(k, v); is Boolean -> put(k, v)
                is List<*> -> putJsonArray(k) { v.forEach { add(it.toString()) } }
                else -> put(k, v.toString().take(300))
            }
            put("at", System.currentTimeMillis() / 1000)
        }
        runCatching { dir.mkdirs(); File(dir, "audit.jsonl").appendText(o.toString().take(2000) + "\n") }
    }

    private suspend fun cloud(ctx: ToolCtx): CloudClient? = try { ctx.cloud.client() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    /** the project folder on the sandbox or codespace (made if missing); relative paths are inside the work folder */
    private suspend fun project(ctx: ToolCtx, c: CloudClient, a: JsonObject): String {
        val raw = a.s("project").orEmpty().trim()
        val base = ctx.workDir(c)
        val p = when {
            raw.isBlank() -> base
            raw == "~" || raw.startsWith("~/") -> c.exec("printf %s \"\$HOME\"", 20).stdout.trim() + raw.drop(1)
            raw.startsWith("/") -> raw
            else -> "$base/$raw"
        }
        return Company.norm(p)
    }

    private fun noCloud(why: String) = "ERROR: Aurion builds and checks its work on your sandbox or codespace, and $why. Connect a sandbox in Settings " +
        "(or GitHub for a codespace), or do the work yourself."

    suspend fun run(ctx: ToolCtx, a: JsonObject): String {
        if (!Company.on(app)) return "ERROR: Aurion is not selected. Do the work yourself."
        if (ctx.readOnly) return "ERROR: only the CEO runs Aurion."
        val setup = app.extras.company.value
        val go = a.b("start") || a.b("resume")
        if (ctx.plan && go) return "ERROR: plan mode is on: the plan can be saved (dry_run) but nothing runs until the user approves the plan."
        val c = cloud(ctx) ?: return noCloud("it could not be reached")
        val project = project(ctx, c, a)
        // the folder of the first builds moves to the new name, so a saved board goes on
        val old = Sh.q("$project/${Company.OLD_DIR}"); val new = Sh.q("$project/${Company.DIR}")
        val mk = c.exec("if [ -d $old ] && [ ! -e $new ]; then mv $old $new; fi; mkdir -p $new", 30)
        if (mk.exit != 0) return "ERROR: the project folder $project could not be made: ${mk.render().take(300)}"
        val key = Handoff.keyFor(app, ctx.activeRepo, ctx.chatId)
        val dir = dir(key, project)
        if (project in busy) return "ERROR: Aurion is already running in $project."
        var board = load(dir)
        val raw = a["tickets"]
        if (raw is JsonArray && raw.isNotEmpty()) {
            val known = board?.tickets?.map { it.id }.orEmpty()
            val (new, problems) = Company.tickets(raw, project, known)
            if (problems.isNotEmpty()) return "ERROR: the plan was not saved. Fix these and call ${Company.RUN} again:\n- " + problems.take(20).joinToString("\n- ")
            if (board == null || board.state in setOf("done", "failed")) {
                val keep = board?.tickets.orEmpty().filter { it.status == "done" && new.none { n -> n.id == it.id } }
                board = CompanyBoard(project = project, tickets = keep.toMutableList(), created = System.currentTimeMillis() / 1000)
            }
            val byId = LinkedHashMap<String, CompanyTicket>()
            board.tickets.forEach { byId[it.id] = it }
            for (t in new) if (byId[t.id]?.status != "done") byId[t.id] = t
            board.tickets = byId.values.take(Company.MAX_TICKETS).toMutableList()
            board.state = "planned"
            val missing = board.tickets.flatMap { it.deps }.filter { it !in byId }.distinct().sorted()
            if (missing.isNotEmpty()) return "ERROR: tickets wait for ${missing.joinToString()}, which are not on the board."
        }
        if (board == null) return "ERROR: there is no Aurion board in $project yet. Write the tickets first."
        a.s("goal")?.takeIf { it.isNotBlank() }?.let { board.goal = it.replace(Regex("\\s+"), " ").trim().take(500) }
        board.attempts = setup.attempts; board.budget = setup.budget; board.project = project
        if (a.b("dry_run") || (!go && setup.planFirst)) {
            if (raw is JsonArray && raw.isNotEmpty()) save(dir, board)
            audit(dir, "event" to "plan saved", "tickets" to board.tickets.map { it.id })
            return Company.plan(board, setup, "Plan saved as a dry run: nothing ran and no model was called. ${board.tickets.size} tickets:",
                "Show this plan to the user as a short list and ask them to approve it. When they approve, call ${Company.RUN} with {\"start\": true}" +
                    (if (a.s("project").isNullOrBlank()) "" else " and the same project") + ".")
        }
        if (board.tickets.none { it.status == "todo" || it.status == "running" }) {
            save(dir, board)
            return Company.plan(board, setup, "Nothing left to run on this board:")
        }
        board.calls = 0   // the limit is per run
        Company.paused.remove(ctx.chatId)
        if (!busy.add(project)) return "ERROR: Aurion is already running in $project."
        try {
            return Run(ctx, c, setup, board, dir, key).run()
        } finally { busy.remove(project) }
    }

    suspend fun status(ctx: ToolCtx, a: JsonObject): String {
        val c = cloud(ctx) ?: return noCloud("it could not be reached")
        val project = project(ctx, c, a)
        val dir = dir(Handoff.keyFor(app, ctx.activeRepo, ctx.chatId), project)
        val b = load(dir) ?: return "There is no Aurion board in $project yet."
        return Company.plan(b, app.extras.company.value, "Board of $project (${b.state}), model calls in the last run: ${b.calls} of ${b.budget}:")
    }

    /** One run of the board: the scheduler and the tickets it starts. */
    private inner class Run(val ctx: ToolCtx, val c: CloudClient, val setup: CompanySetup, val board: CompanyBoard, val dir: File, val key: String) {
        val project = board.project
        val lock = Any()
        /** ticket id -> (who, attempt, a head) */
        val running = LinkedHashMap<String, Triple<String, Int, Boolean>>()
        @Volatile var halt: String? = null
        val auto = Company.autoPicks(store, setup)
        val ceo = Company.ceoOf(setup, store)
        val parallel = minOf(setup.parallel, Swarm.parallelism(app)).coerceAtLeast(1)

        fun find(id: String) = board.tickets.first { it.id == id }

        fun statusJson(): JsonObject = synchronized(lock) {
            val ts = board.tickets
            buildJsonObject {
                put("state", board.state); put("project", project); put("goal", board.goal.take(200))
                put("done", ts.count { it.status == "done" }); put("failed", ts.count { it.status == "failed" || it.status == "blocked" })
                put("total", ts.size); put("calls", board.calls); put("budget", board.budget)
                putJsonArray("active") {
                    for ((k, v) in running) add(buildJsonObject {
                        put("ticket", k); put("who", v.first); put("dept", Company.deptName(find(k).dept)); put("attempt", v.second); put("head", v.third)
                    })
                }
                putJsonArray("tickets") {
                    for (t in ts) add(buildJsonObject {
                        put("id", t.id); put("title", t.title); put("dept", Company.deptName(t.dept)); put("status", t.status); put("by", t.by); put("attempts", t.attempts)
                    })
                }
            }
        }

        fun changed() {
            synchronized(lock) { runCatching { save(dir, board) } }
            Company.update(ctx.chatId, statusJson())
        }

        suspend fun stopReason(): String? {
            currentCoroutineContext().ensureActive()
            if (ctx.chatId in Company.paused) return "paused"
            if (board.calls >= board.budget) return "budget"
            return null
        }

        /** the models a seat's work runs on: its own (or the one the CEO named for an unlocked seat), then its head's; then the CEO's */
        fun chain(t: CompanyTicket, seat: CompanySeat): List<Pair<Provider, String>> {
            var own = Company.modelOf(seat, store, auto)
            if (!seat.locked && t.model.isNotBlank()) Teams.findModel(store, t.model)?.let { own = it }
            val head = Company.head(setup, seat.dept)?.let { Company.modelOf(it, store, auto) }
            return listOfNotNull(own, head).distinctBy { it.first.id + "/" + it.second }
        }

        suspend fun llm(chain: List<Pair<Provider, String>>, system: String, msgs: List<LlmMsg>, defs: List<com.aura.agent.net.ToolDef>, t: CompanyTicket, seat: CompanySeat): Pair<String, List<ToolCall>> {
            stopReason()?.let { throw Halt(it) }
            synchronized(lock) { board.calls++ }
            val sb = StringBuilder()
            val calls = LlmRouter.streamChain(
                store, chain, system, msgs, defs,
                onTokens = { p, m, tk -> runCatching { app.extras.addUsage(ctx.chatId, tk.prompt, tk.completion, p.prices[m], tk.estimated, free = m in p.free) } },
                onSwitch = { why ->
                    synchronized(lock) { board.calls++ }
                    audit(dir, "ticket" to t.id, "agent" to seat.name, "event" to "model failed, the next one takes over", "error" to why)
                },
                lead = ceo,
            ) { sb.append(it) }
            return sb.toString() to calls
        }

        suspend fun contextMd(): String {
            val r = runCatching { c.exec("if [ -f CONTEXT.md ]; then head -c 6001 CONTEXT.md; fi", 30, project).stdout }.getOrDefault("")
            return if (r.length > 6000) r.take(6000) + "\n[... CONTEXT.md goes on; read it for the rest]" else r
        }

        fun prompt(seat: CompanySeat, t: CompanyTicket, writes: Boolean, context: String): String {
            val dept = Company.deptName(seat.dept)
            val b = ArrayList<String>()
            b += "You are ${seat.name}, ${if (seat.head) "the head of $dept" else "a worker in $dept"} in Aurion, an AI software team. The CEO plans the work as tickets; you do ticket ${t.id}."
            if (seat.role.isNotBlank()) b += "Your role: ${seat.role}."
            b += "The project folder is $project on the user's sandbox. cloud_exec runs commands there (its cwd is the project); read with read_lines, search_code and find_files (scope cloud, paths inside the project). Every agent of Aurion follows its CONTEXT.md."
            b += if (context.isNotBlank()) "CONTEXT.md:\n$context" else "The project has no CONTEXT.md yet."
            if (writes) {
                b += "You may change ONLY these files: ${t.files.joinToString(", ")} (paths inside the project). Other agents own the rest; if a fix needs another file, say so in your report. " +
                    "Change files only with cloud_upload (a whole file) and cloud_edit_file (an exact search and replace): every edit is backed up. Write complete, real code: no placeholders, no dummy data, no TODOs."
                b += "When you are done, Aurion runs this check for real: ${t.check}. It passes only when that command passes, so run it yourself first (with cloud_exec) and fix what fails."
            } else b += "This ticket only reads and researches: you cannot change files."
            b += "Deleting files, pushing, installing system software and other risky commands need the user's approval: do not run them; say in your report what should be run and why."
            b += "Do not chat. When you finish, answer ONLY with one line of JSON for your head: {\"status\": \"done\" or \"failed\", \"result\": \"what you did, in one or two sentences\", \"error\": \"the real error if it failed, else empty\"}."
            return b.joinToString("\n\n")
        }

        /** what an agent may not do in its ticket (a refusal), or the call to run with its paths made whole */
        fun gate(name: String, a: JsonObject, t: CompanyTicket): Pair<String?, JsonObject> {
            fun abs(p: String?) = Company.norm(if (p.orEmpty().startsWith("/")) p!! else "$project/${p.orEmpty()}")
            return when (name) {
                in FILE_TOOLS -> {
                    if (t.files.isEmpty()) return "ERROR: ticket ${t.id} only reads; it cannot change files." to a
                    val r = Company.rel(project, a.s("path"))
                    if (r == null || t.files.none { f -> r == f || (f.endsWith("/") && r.startsWith(f)) })
                        return "ERROR: ticket ${t.id} may change only ${t.files.joinToString(", ")} (another agent may own ${a.s("path")}). Put the change you need in your report." to a
                    null to JsonObject(a + ("path" to JsonPrimitive("$project/$r")))
                }
                "cloud_exec" -> {
                    val cmd = a.s("command").orEmpty()
                    when {
                        BACKGROUND.containsMatchIn(cmd) -> "ERROR: background jobs are not for tickets; run the command and wait for it." to a
                        Company.DANGER.containsMatchIn(cmd) -> Company.BLOCKED to a
                        t.files.isEmpty() && CoreGuard.mutates(cmd) -> "ERROR: ticket ${t.id} only reads; this command changes files." to a
                        else -> null to JsonObject(a + ("cwd" to JsonPrimitive(a.s("cwd")?.takeIf { it.isNotBlank() }?.let(::abs) ?: project)))
                    }
                }
                "cloud_download" -> null to JsonObject(a + ("path" to JsonPrimitive(abs(a.s("path")))))
                "read_lines" -> null to JsonObject(a + ("scope" to JsonPrimitive("cloud")) + ("path" to JsonPrimitive(abs(a.s("path")))))
                "search_code", "find_files" -> null to JsonObject(a + ("scope" to JsonPrimitive("cloud")) + ("path" to JsonPrimitive(abs(a.s("path")?.ifBlank { "." } ?: "."))))
                else -> null to a
            }
        }

        /** keeps one agent's conversation small: older tool output is cut first, the task and the last steps stay whole */
        fun compact(msgs: MutableList<LlmMsg>) {
            var size = msgs.sumOf { it.content.length }
            for (i in 1 until (msgs.size - 6).coerceAtLeast(1)) {
                if (size <= Company.CTX_MAX) break
                val m = msgs[i]
                if (m.role == "tool" && m.content.length > 400) {
                    val cut = m.content.take(300) + "\n[older output trimmed to save memory]"
                    size -= m.content.length - cut.length
                    msgs[i] = m.copy(content = cut)
                }
            }
        }

        private fun failed(out: String) = out.startsWith("ERROR") || out.startsWith("DENIED") || out.startsWith("BLOCKED") || out.startsWith("STOPPED")

        /** one attempt by one seat */
        suspend fun attempt(t: CompanyTicket, seat: CompanySeat, n: Int, error: String, guard: CoreGuard): Company.Report {
            val writes = t.files.isNotEmpty()
            val allowed = if (writes) WRITE_TOOLS else READ_TOOLS
            val defs = (Tools.defs + CoreCode.RESTORE + CoreCode.LESSON).filter { it.name in allowed }.distinctBy { it.name }
            val state = RunState().also { it.core = if (writes) guard else null; it.repoDir = project }
            val wctx = ToolCtx(app, ctx.chatId, ctx.turnId, ctx.cloud, ctx.outDir, state, approve = { _, _ -> false },
                activeRepo = ctx.activeRepo, extraRepos = ctx.extraRepos, onStatus = ctx.onStatus)
            var brief = "Ticket ${t.id}: ${t.title}\n\n${t.task}"
            if (writes) brief += "\n\nFiles you may change: ${t.files.joinToString(", ")}\nCheck: ${t.check}"
            if (n > 1) brief += "\n\nAttempt $n of ${board.attempts}. The last attempt failed. The real error log:\n${error.takeLast(3000)}"
            if (seat.head && n > Company.WORKER_TRIES) brief += "\n\nThe worker could not get it to pass in ${Company.WORKER_TRIES} attempts, so it is yours now, as the head: find the real cause."
            val system = prompt(seat, t, writes, contextMd())
            val msgs = arrayListOf(LlmMsg("user", brief))
            val chain = chain(t, seat)
            var last = ""
            repeat(Company.STEPS) {
                compact(msgs)
                val (text, calls) = llm(chain, system, msgs, defs, t, seat)
                last = text
                if (calls.isEmpty()) return Company.report(text)
                msgs += LlmMsg("assistant", text, calls)
                for (call in calls) {
                    val a = runCatching { AppJsonLenient.parseToJsonElement(call.args.ifBlank { "{}" }) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
                    val out = if (call.name !in allowed) "ERROR: ${call.name} is not a tool for tickets." else {
                        val (refusal, fixed) = gate(call.name, a, t)
                        if (refusal != null) {
                            if (refusal.startsWith("BLOCKED")) audit(dir, "ticket" to t.id, "agent" to seat.name, "event" to "blocked a risky command", "command" to a.s("command"))
                            refusal
                        } else {
                            ctx.onStatus("${seat.name}: " + Tools.label(call.name))
                            val r = CoreCode.execute(wctx, call.name, fixed.toString())
                            if (call.name in FILE_TOOLS && !failed(r)) audit(dir, "ticket" to t.id, "agent" to seat.name, "event" to call.name, "files" to listOfNotNull(Company.rel(project, fixed.s("path"))))
                            r
                        }
                    }
                    msgs += LlmMsg("tool", out.take(3500), toolCallId = call.id, toolName = call.name)
                }
            }
            return Company.Report("failed", "", "ran out of steps. Last notes: " + com.aura.agent.net.ThinkSplit.whole(last).first.trim().take(600))
        }

        /** the ticket's real check in the project folder, with a hard timeout: (passed, log) */
        suspend fun check(t: CompanyTicket): Pair<Boolean, String> {
            val r = c.exec("( ${t.check}\n)", Company.CHECK_TIMEOUT, project)
            return (r.exit == 0) to r.render().takeLast(4000)
        }

        /** the failed version of each changed file is kept apart in the project, then the ticket's files go back to how they were */
        suspend fun keepFailed(t: CompanyTicket, guard: CoreGuard) {
            for (target in guard.backedUp()) {
                val bytes = runCatching { target.read() }.getOrNull() ?: continue
                val rel = Company.rel(project, target.name) ?: target.name.substringAfterLast('/')
                runCatching { c.upload("$project/${Company.DIR}/failed/${t.id}/$rel", bytes) }
            }
            guard.restoreAll()
        }

        /** one ticket, start to end */
        suspend fun ticket(t: CompanyTicket, worker: CompanySeat) {
            val guard = CoreGuard(CoreCode.lessonsFile(app, key))
            val head = Company.head(setup, t.dept) ?: worker
            var error = ""
            var rep = Company.Report("failed", "", "")
            var ok = false
            try {
                for (n in 1..board.attempts) {
                    val seat = if (n <= Company.WORKER_TRIES) worker else head
                    synchronized(lock) { t.attempts = n; t.by = seat.name; t.status = "running"; running[t.id] = Triple(seat.name, n, seat.head) }
                    if (n == Company.WORKER_TRIES + 1 && seat !== worker) audit(dir, "ticket" to t.id, "agent" to head.name, "event" to "escalated to the head")
                    changed()
                    rep = attempt(t, seat, n, error, guard)
                    if (t.files.isNotEmpty()) {
                        val (pass, log0) = check(t)
                        val note = guard.onCheck(t.check, log0, !pass)
                        // what CoreCode adds to a failure goes along: a rollback of a change that made it worse, the matching lessons
                        val keep = note.lines().filter { it.startsWith("[CoreCode] Rolled back") }.toMutableList()
                        if ("Lessons from before" in note) keep += note.substring(note.indexOf("Lessons from before")).substringBefore("\nThe same error").substringBefore("\nTries:")
                        val log = log0 + if (keep.isNotEmpty() && !pass) "\n\n" + keep.joinToString("\n") else ""
                        audit(dir, "ticket" to t.id, "agent" to seat.name, "event" to if (pass) "check passed" else "check failed", "attempt" to n)
                        if (pass) { ok = true; break }
                        error = log
                        if (guard.stopped != null) break
                    } else if (rep.status == "done") { ok = true; break }
                    else error = rep.error.ifBlank { rep.result }.ifBlank { "it reported a failure" }
                }
                synchronized(lock) {
                    if (ok) { t.status = "done"; t.result = rep.result.take(800); t.error = ""; t.log = "" }
                    else {
                        t.status = "failed"; t.log = error.takeLast(1500)
                        t.error = (CoreGuard.errorLines(error).firstOrNull() ?: rep.error.ifBlank { error.trim().lines().lastOrNull { it.isNotBlank() } ?: "failed" }).take(300)
                    }
                }
                if (!ok && t.files.isNotEmpty()) keepFailed(t, guard)
                audit(dir, "ticket" to t.id, "agent" to t.by, "event" to if (ok) "done" else "failed", "files" to t.files)
            } catch (h: Halt) {
                // stopped in the middle: its changes go back, and it waits on the board for the next run
                withContext(NonCancellable) { runCatching { guard.restoreAll() } }
                synchronized(lock) { t.status = "todo"; t.attempts = 0; if (halt == null) halt = h.why }
            } catch (e: CancellationException) {
                withContext(NonCancellable) { runCatching { guard.restoreAll() } }
                synchronized(lock) { t.status = "todo"; t.attempts = 0; halt = "cancelled" }
                throw e
            } catch (e: Exception) {
                withContext(NonCancellable) { runCatching { guard.restoreAll() } }
                synchronized(lock) { t.status = "failed"; t.error = "${t.by.ifBlank { "the worker" }} could not finish: ${e.message ?: e.javaClass.simpleName}".take(300) }
            } finally {
                synchronized(lock) { t.updated = System.currentTimeMillis() / 1000; running.remove(t.id) }
                changed()
            }
        }

        /** a free worker of the ticket's department (the one the CEO named, when it is free); the head when it has no workers */
        fun pick(t: CompanyTicket, taken: Set<String>): CompanySeat? {
            val workers = Company.workers(setup, t.dept)
            if (workers.isEmpty()) return Company.head(setup, t.dept)?.takeIf { it.name !in taken }
            if (t.worker.isNotBlank()) Company.seat(setup, t.worker)?.takeIf { it.dept == t.dept && !it.head }?.let { return if (it.name in taken) null else it }
            return workers.firstOrNull { it.name !in taken }
        }

        suspend fun run(): String {
            synchronized(lock) {
                board.state = "running"
                // cut off by a restart: it starts again
                for (t in board.tickets) if (t.status == "running") { t.status = "todo"; t.attempts = 0 }
            }
            changed()
            try {
                coroutineScope {
                    while (true) {
                        val why = halt ?: stopReason()
                        if (why != null) {
                            synchronized(lock) { if (halt == null) halt = why }
                            if (synchronized(lock) { running.isEmpty() }) break
                            delay(300); continue
                        }
                        var started = false
                        synchronized(lock) {
                            val status = board.tickets.associate { it.id to it.status }.toMutableMap()
                            for (t in board.tickets) if (t.status == "todo") {
                                val bad = t.deps.filter { status[it] == "failed" || status[it] == "blocked" }
                                if (bad.isNotEmpty()) { t.status = "blocked"; t.error = "waits for ${bad.joinToString()}, which failed"; status[t.id] = "blocked" }
                            }
                            for (t in board.tickets) {
                                if (running.size >= parallel) break
                                if (t.status != "todo" || t.deps.any { status[it] != "done" }) continue
                                if (running.keys.any { Company.overlap(t.files, find(it).files) }) continue   // another agent has one of its files: it waits
                                val seat = pick(t, running.values.map { it.first }.toSet()) ?: continue
                                t.status = "running"
                                running[t.id] = Triple(seat.name, 1, seat.head)
                                launch { ticket(t, seat) }
                                started = true
                            }
                        }
                        if (started) changed()
                        if (!started && synchronized(lock) { running.isEmpty() }) break   // everything that can run has run
                        delay(300)
                    }
                }
            } catch (e: CancellationException) {
                withContext(NonCancellable) { synchronized(lock) { board.state = "stopped" }; changed() }
                throw e
            }
            synchronized(lock) {
                val ts = board.tickets
                board.state = when (halt) {
                    "paused" -> "paused"
                    "budget", "cancelled" -> "stopped"
                    else -> if (ts.all { it.status == "done" }) "done" else if (ts.none { it.status == "todo" }) "failed" else "stopped"
                }
            }
            changed()
            if (halt == "paused") Company.paused.remove(ctx.chatId)
            return summary()
        }

        fun summary(): String = synchronized(lock) {
            val ts = board.tickets
            val counts = listOf("failed", "blocked").map { s -> ts.count { it.status == s } to s } + (ts.count { it.status == "todo" } to "waiting")
            val lines = arrayListOf("Aurion board: ${ts.count { it.status == "done" }} of ${ts.size} tickets done" +
                counts.filter { it.first > 0 }.joinToString("") { ", ${it.first} ${it.second}" } + ". Model calls: ${board.calls} of ${board.budget}.")
            when (halt) {
                "paused" -> lines += "PAUSED by the user. Tell them in one line; the work goes on when they tap Resume or ask you to resume (${Company.RUN} with {\"resume\": true}). Do not start other work."
                "budget" -> lines += "STOPPED: the limit of ${board.budget} model calls for a run is used up. Tell the user what is done and what is left; ${Company.RUN} with {\"resume\": true} goes on (with a new limit) when they want."
            }
            for (t in ts) {
                val dept = Company.deptName(t.dept)
                lines += when (t.status) {
                    "done" -> "- ${t.id} [$dept] ${t.title}: done by ${t.by} (attempt ${t.attempts})" + (if (t.files.isNotEmpty()) ". Files: ${t.files.joinToString(", ")}" else "") +
                        (if (t.check.isNotBlank()) ". Check passed: ${t.check}" else "") + ". ${t.result.take(400)}"
                    "failed" -> "- ${t.id} [$dept] ${t.title}: FAILED after ${t.attempts} attempt(s), last by ${t.by.ifBlank { "-" }}. Real error: ${t.error}" +
                        (if (t.log.isNotBlank()) "\n  Log: " + t.log.takeLast(700).replace("\n", "\n  ") else "") +
                        (if (t.files.isNotEmpty()) "\n  Files ${t.files.joinToString(", ")} were rolled back; the failed versions are in ${Company.DIR}/failed/${t.id}/." else "")
                    "blocked" -> "- ${t.id} [$dept] ${t.title}: not started, it ${t.error}."
                    else -> "- ${t.id} [$dept] ${t.title}: waiting."
                }
            }
            lines += "Board: kept on the phone for $project (audit log: ${File(dir, "audit.jsonl").path})."
            if (ts.any { it.status == "failed" || it.status == "blocked" } && halt == null) lines += "Re-plan a failed ticket once at most (narrower, or another approach), with the real error above; never call it done."
            lines.joinToString("\n")
        }
    }
}
