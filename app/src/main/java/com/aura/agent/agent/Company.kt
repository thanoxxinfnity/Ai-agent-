package com.aura.agent.agent

import com.aura.agent.App
import com.aura.agent.data.AppJson
import com.aura.agent.data.CompanySeat
import com.aura.agent.data.CompanySetup
import com.aura.agent.data.Provider
import com.aura.agent.data.Store
import com.aura.agent.net.IntentRouter
import com.aura.agent.net.Llm
import com.aura.agent.net.ModelGuard
import com.aura.agent.net.ToolDef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.util.concurrent.ConcurrentHashMap

/**
 * The Company: the AI works like a small software company. The chat's model is the CEO (or the model the user picked for it); it
 * splits a goal into tickets for four departments (App & Web, Game & 3D, AI & Backend, QA & Testing). Each department has a head on
 * a strong model and 3 to 6 workers on lighter ones. A ticket names the only files it may change and the real command that proves it
 * works; it is done only when that check passes. Two tickets that share a file never run at once, workers report to their head in
 * one line of JSON, a worker that fails twice hands the ticket to its head, and a ticket that still fails is rolled back and kept
 * apart. The board is saved, so a run resumes where it stopped (an app restart, a lost connection, a pause, the call limit).
 *
 * On the sandbox (window mode) exec_server.py runs it ([forWindow] sends the setup); on the phone [CompanyWork] runs it with the
 * cloud tools. Only seats with a ticket are active, so it fits a 4 GB phone.
 */
object Company {
    const val ID = "company"
    /** the name the user sees (the code keeps "company" for its saved settings and ids) */
    const val NAME = "Aurion"
    const val RUN = "aurion_run"
    const val STATUS = "aurion_status"
    /** the tool names of the first builds, still understood in a chat's history */
    val RUN_NAMES = setOf(RUN, "company_run")
    val STATUS_NAMES = setOf(STATUS, "company_status")
    const val MIN_WORKERS = 3
    const val MAX_WORKERS = 6
    const val MAX_TICKETS = 40
    const val WORKER_TRIES = 2
    const val STEPS = 16
    const val CHECK_TIMEOUT = 300
    const val CTX_MAX = 60_000
    const val DIR = ".aurion"
    /** the project folder of the first builds: moved to [DIR] when found */
    const val OLD_DIR = ".aura-company"
    const val NAME_MAX = 40
    const val ROLE_MAX = 120
    val ATTEMPTS = 3..5
    val BUDGET = 10..5000
    val PARALLEL = 1..4

    /** the four departments, in the order they are shown */
    val DEPTS: Map<String, String> = linkedMapOf("app" to "App & Web", "game" to "Game & 3D", "ai" to "AI & Backend", "qa" to "QA & Testing")

    fun deptName(d: String) = DEPTS[d] ?: d

    /** a department from what the CEO wrote ("frontend" is app, "testing" is qa), or null */
    fun dept(x: String?): String? {
        val s = x.orEmpty().lowercase().filter { it.isLetterOrDigit() }
        if (s in DEPTS) return s
        val words = listOf(
            "app" to listOf("app", "web", "frontend", "android", "mobile", "ui"), "game" to listOf("game", "3d", "godot", "blender", "unity"),
            "ai" to listOf("ai", "backend", "server", "api", "data", "ml"), "qa" to listOf("qa", "test", "testing", "quality"),
        )
        return words.firstOrNull { (_, w) -> w.any { it in s } }?.first
    }

    /** true while the user picked the Company in the team sheet */
    fun on(app: App): Boolean = app.extras.activeTeam.value == ID

    // ------------------------------------------------------------ the setup

    private fun headOf(d: String) = CompanySeat("$d-head", d, head = true, name = "${deptName(d)} Head")
    private fun workerOf(d: String, n: Int) = CompanySeat("$d-w$n", d, name = "${deptName(d)} Worker $n")

    /** a head and 3 workers in each department, every seat on Auto */
    fun defaultSetup(): CompanySetup = CompanySetup(DEPTS.keys.flatMap { d -> listOf(headOf(d)) + (1..MIN_WORKERS).map { workerOf(d, it) } })

    /**
     * The setup made safe to use: one head per department, 3 to 6 workers in each, names of their own (1 to 40 characters), and the
     * limits within their ranges. A seat whose department is unknown is dropped.
     */
    fun tidy(c: CompanySetup): CompanySetup {
        val taken = HashSet<String>()
        val ids = HashSet<String>()
        val out = ArrayList<CompanySeat>()
        fun name(s: CompanySeat): String {
            val base = s.name.replace(Regex("\\s+"), " ").trim().take(NAME_MAX).ifBlank { if (s.head) "${deptName(s.dept)} Head" else "${deptName(s.dept)} Worker" }
            var n = base; var i = 2
            while (n.lowercase() in taken) n = base.take(NAME_MAX - 4).trim() + " (${i++})"
            taken += n.lowercase(); return n
        }
        fun id(s: CompanySeat): String {
            var i = s.id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(40).ifBlank { s.dept + "-" + (out.size + 1) }
            var n = 2
            while (i in ids) i = s.id.take(36) + "-" + n++
            ids += i; return i
        }
        fun clean(s: CompanySeat) = s.copy(id = id(s), name = name(s), role = s.role.replace(Regex("\\s+"), " ").trim().take(ROLE_MAX),
            providerId = if (s.model.isBlank()) "" else s.providerId, model = if (s.providerId.isBlank()) "" else s.model.trim(),
            locked = s.locked && s.model.isNotBlank() && s.providerId.isNotBlank())
        for (d in DEPTS.keys) {
            val mine = c.seats.filter { dept(it.dept) == d }.map { it.copy(dept = d) }
            out += clean(mine.firstOrNull { it.head } ?: headOf(d)).copy(head = true)
            val workers = mine.filter { !it.head }.take(MAX_WORKERS).map { clean(it.copy(head = false)) }.toMutableList()
            var n = 1
            while (workers.size < MIN_WORKERS) {
                while (workers.any { it.id == "$d-w$n" } || "$d-w$n" in ids) n++
                workers += clean(workerOf(d, n))
            }
            out += workers
        }
        return c.copy(
            seats = out, attempts = c.attempts.coerceIn(ATTEMPTS), budget = c.budget.coerceIn(BUDGET), parallel = c.parallel.coerceIn(PARALLEL),
            ceoProviderId = if (c.ceoModel.isBlank()) "" else c.ceoProviderId, ceoModel = if (c.ceoProviderId.isBlank()) "" else c.ceoModel,
        )
    }

    fun head(c: CompanySetup, d: String): CompanySeat? = c.seats.firstOrNull { it.dept == d && it.head }
    fun workers(c: CompanySetup, d: String): List<CompanySeat> = c.seats.filter { it.dept == d && !it.head }

    /** one more worker for department [d], or null when it has [MAX_WORKERS] */
    fun addWorker(c: CompanySetup, d: String): CompanySetup {
        if (workers(c, d).size >= MAX_WORKERS) return c
        var n = 1
        while (c.seats.any { it.id == "$d-w$n" || it.name.equals("${deptName(d)} Worker $n", true) }) n++
        val i = c.seats.indexOfLast { it.dept == d } + 1
        return c.copy(seats = c.seats.toMutableList().apply { add(i, workerOf(d, n)) })
    }

    /** a worker leaves its department, while it keeps at least [MIN_WORKERS] */
    fun removeWorker(c: CompanySetup, id: String): CompanySetup {
        val s = c.seats.firstOrNull { it.id == id } ?: return c
        if (s.head || workers(c, s.dept).size <= MIN_WORKERS) return c
        return c.copy(seats = c.seats.filterNot { it.id == id })
    }

    // ------------------------------------------------------------ models

    private fun usable(store: Store, pid: String, model: String): Pair<Provider, String>? {
        if (pid.isBlank() || model.isBlank()) return null
        val p = store.providers.value.firstOrNull { it.id == pid } ?: return null
        return if (ModelGuard.reason(p, model) == null) p to model else null
    }

    /** the CEO's model: the one the user picked for it while usable, else null (the chat's model) */
    fun ceoOf(c: CompanySetup, store: Store): Pair<Provider, String>? = usable(store, c.ceoProviderId, c.ceoModel)

    /** the model the chat runs on while the Company is selected and its CEO has a model of its own */
    fun ceoModel(app: App): Pair<Provider, String>? = if (on(app)) ceoOf(app.extras.company.value, app.store) else null

    fun ceoLabel(c: CompanySetup, store: Store): String = ceoOf(c, store)?.second?.let { Teams.shortName(it) } ?: "the chat's model"

    /** the model the user gave a seat, while it is still usable */
    fun own(s: CompanySeat, store: Store): Pair<Provider, String>? = usable(store, s.providerId, s.model)

    /**
     * The models the AI picks for seats on Auto: the heads get the strongest model (spread over the strongest few, so one busy
     * provider does not stop every head), the workers the lighter, quicker half of the user's models, in turn.
     */
    fun autoPicks(store: Store, c: CompanySetup): Map<String, Pair<Provider, String>> {
        val ranked = Teams.ranked(store)
        if (ranked.isEmpty()) return emptyMap()
        val best = IntentRouter.strength(ranked.first().second)
        val top = ranked.filter { IntentRouter.strength(it.second) >= best - 2 }
        // different providers first, so one busy provider does not stop every head
        val spread = top.distinctBy { it.first.id }
        val strong = (spread + (top - spread.toSet())).take(4)
        val light = (if (ranked.size >= 2) ranked.drop(ranked.size / 2) else ranked).sortedByDescending { IntentRouter.speed(it.second) }
        val out = HashMap<String, Pair<Provider, String>>()
        var h = 0; var w = 0
        for (s in c.seats) out[s.id] = if (s.head) strong[h++ % strong.size] else light[w++ % light.size]
        return out
    }

    /** the model a seat runs on: the user's pick while usable, else the AI's pick, else null (its head's, then the CEO's) */
    fun modelOf(s: CompanySeat, store: Store, auto: Map<String, Pair<Provider, String>>): Pair<Provider, String>? = own(s, store) ?: auto[s.id]

    /** a seat's model as the user reads it: "glm-4p6", "Auto: glm-4p6", or "Auto" when there is no model at all */
    fun seatLabel(s: CompanySeat, store: Store, auto: Map<String, Pair<Provider, String>>): String =
        own(s, store)?.let { Teams.shortName(it.second) } ?: auto[s.id]?.let { "Auto: " + Teams.shortName(it.second) } ?: "Auto"

    // ------------------------------------------------------------ the CEO's tools and instructions

    private fun prop(type: String, desc: String) = buildJsonObject { put("type", type); put("description", desc) }

    val RUN_DEF = ToolDef(
        RUN,
        "Run Aurion, your AI team: the departments' heads and workers do the tickets you write, each on its own model, with a real check for every ticket " +
            "that changes files. The board is saved, so a stopped run resumes where it stopped. Without \"start\" (while the user wants to see " +
            "plans first) it saves the plan and returns it as a dry run; nothing runs.",
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                put("project", prop("string", "The project folder (made if missing); its CONTEXT.md is read by every agent. Default: the work folder"))
                put("goal", prop("string", "The goal of this run, in one or two sentences"))
                putJsonObject("tickets") {
                    put("type", "array")
                    put("description", "Up to $MAX_TICKETS tickets; a ticket with an id already on the board replaces it unless it is done")
                    putJsonObject("items") {
                        put("type", "object")
                        putJsonObject("properties") {
                            put("id", prop("string", "Short id: T1, T2..."))
                            put("title", prop("string", "A few words"))
                            put("dept", prop("string", "app (App & Web), game (Game & 3D), ai (AI & Backend) or qa (QA & Testing)"))
                            put("task", prop("string", "Everything the worker needs: what to build or fix, the details, what done means"))
                            putJsonObject("files") { put("type", "array"); putJsonObject("items") { put("type", "string") }; put("description", "The only files it may change, relative to the project (a folder ends with /). None: it only reads") }
                            put("check", prop("string", "The real command that proves it works (build, compile, tests, lint), run in the project folder. Required with files"))
                            putJsonObject("depends_on") { put("type", "array"); putJsonObject("items") { put("type", "string") }; put("description", "Ticket ids that must be done first") }
                            put("worker", prop("string", "Optional: a worker of that department by name"))
                            put("model", prop("string", "Optional: one of the user's models for this ticket's seats (unlocked seats only)"))
                        }
                        putJsonArray("required") { add("id"); add("title"); add("dept"); add("task") }
                    }
                }
                put("start", prop("boolean", "true: run the saved plan (after the user approved it)"))
                put("resume", prop("boolean", "true: go on with the board where it stopped"))
                put("dry_run", prop("boolean", "true: only check and save the plan"))
            }
            putJsonArray("required") {}
        },
    )
    val STATUS_DEF = ToolDef(
        STATUS, "The Aurion board of a project: every ticket, who has it, its state, attempts and the model calls used.",
        buildJsonObject { put("type", "object"); putJsonObject("properties") { put("project", prop("string", "The project folder")) }; putJsonArray("required") {} },
    )

    /** the Company's tools, offered to the CEO while the Company is selected */
    fun defs(app: App): List<ToolDef> = if (on(app)) listOf(RUN_DEF, STATUS_DEF) else emptyList()

    /** every seat with its model, by department, as the CEO reads it */
    fun roster(c: CompanySetup, store: Store): String {
        val auto = autoPicks(store, c)
        return DEPTS.entries.joinToString("\n") { (d, dn) ->
            val h = head(c, d)
            "- $dn: head " + (h?.let { seatLine(it, store, auto) } ?: "none") + "; workers " + workers(c, d).joinToString(", ") { seatLine(it, store, auto) }
        }
    }

    private fun seatLine(s: CompanySeat, store: Store, auto: Map<String, Pair<Provider, String>>) =
        s.name + (if (s.role.isNotBlank()) " (${s.role})" else "") + " [" + seatLabel(s, store, auto) + (if (s.locked) ", locked" else "") + "]"

    /** What the CEO is told, at the end of its instructions. */
    fun leadPrompt(c: CompanySetup, store: Store): String = buildString {
        append("YOUR AI TEAM, AURION: you are the CEO of Aurion, an AI software team, and the user picked you to lead it. You plan and check; the departments build. ")
        append("Each department has a head on a strong model and workers on lighter ones:\n").append(roster(c, store))
        append("\n\nHow to run it, for a big job (an app, a website, a game, a backend):\n")
        append("1. Read the project first. Every agent follows the project's CONTEXT.md (stack, folder layout, build and test commands, rules, decisions); nothing is hardcoded in tickets. If it has none, write one yourself before the tickets, and keep it up to date when decisions change.\n")
        append("2. Split the goal into tickets with $RUN: one department per ticket, a task that stands alone, the only files it may change, the real check command that proves it (build, compile, tests or lint, run in the project folder) and depends_on for the order. Two tickets that share a file never run at the same time. A ticket without files only reads (a review, research, a QA report).\n")
        if (c.planFirst) append("3. $RUN first returns your plan as a dry run; nothing runs. Show it to the user as a short list and wait for their OK, then call $RUN with {\"start\": true}.\n")
        else append("3. $RUN runs the tickets at once (the user switched off seeing plans first); {\"dry_run\": true} only saves a plan.\n")
        append("4. Workers report to their head in one line of JSON. A ticket is done only when its check really passes. After $WORKER_TRIES failed attempts the head takes over; after ${c.attempts} the ticket fails, its files are rolled back and the failed versions are kept apart. Risky commands (deleting, pushing, system changes) are blocked for them: ask the user and run those yourself only with their OK.\n")
        append("5. Report honestly from the board: what is done and the check that passed, what failed with its real error, what is left. Re-plan a failed ticket at most once, narrower or another way; never call it done.\n")
        append("6. Models: seats on Auto run on models the app picked (the strongest for heads, quicker ones for workers). For a ticket you may name one of the user's models in \"model\"; a locked seat always keeps the user's model. When the user names a model for a seat or a department, use it.\n")
        append("7. A run stops when the user pauses it or the limit of ${c.budget} model calls is used; tell the user in one line, and when they say so call $RUN with {\"resume\": true}. $STATUS shows the board.\n")
        append("Answer questions and do small fixes yourself, without Aurion. Tell the user in one short line who works on what.")
    }

    /** Window mode: the Company as the sandbox runs it, each seat with the model the sandbox calls (when it can call that provider). */
    fun forWindow(c: CompanySetup, store: Store): JsonObject {
        val auto = autoPicks(store, c)
        return buildJsonObject {
            putJsonArray("seats") {
                for (s in c.seats) add(buildJsonObject {
                    put("id", s.id); put("dept", s.dept); put("head", s.head); put("name", s.name); put("role", s.role); put("locked", s.locked)
                    val m = modelOf(s, store, auto)
                    m?.let { (p, model) -> Llm.windowSpec(p, model) }?.let { put("spec", it) }
                    put("model", m?.second.orEmpty())
                })
            }
            putJsonArray("models") {
                for ((p, m) in Teams.ranked(store).take(Teams.MODEL_CHOICES)) Llm.windowSpec(p, m)?.let { spec ->
                    add(buildJsonObject { put("name", Teams.shortName(m)); put("id", m); put("spec", spec) })
                }
            }
            put("attempts", c.attempts); put("budget", c.budget); put("parallel", c.parallel); put("plan_first", c.planFirst)
        }
    }

    // ------------------------------------------------------------ tickets, the same rules as on the sandbox

    /** A ticket's file as a path inside the project ("src/a.py", a folder "src/"), or null when it points outside or into [DIR]. */
    fun rel(project: String, f: String?): String? {
        val s = f.orEmpty().trim().replace('\\', '/')
        if (s.isEmpty()) return null
        val folder = s.endsWith("/")
        val root = norm(project)
        val full = norm(if (s.startsWith("/")) s else "$root/$s")
        if (full != root && !full.startsWith("$root/")) return null
        val r = full.removePrefix(root).trimStart('/')
        if (r.isEmpty() || r == DIR || r.startsWith("$DIR/")) return null
        return r + if (folder) "/" else ""
    }

    /** a path with "." and ".." worked out ("/a/b/../c" is "/a/c") */
    fun norm(p: String): String {
        val parts = ArrayList<String>()
        for (x in p.replace('\\', '/').split('/')) when (x) { "", "." -> {}; ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1); else -> parts += x }
        return "/" + parts.joinToString("/")
    }

    /** true when two tickets' files meet: the same file, or one inside the other's folder */
    fun overlap(a: List<String>, b: List<String>): Boolean = a.any { x -> b.any { y -> x == y || (x.endsWith("/") && y.startsWith(x)) || (y.endsWith("/") && x.startsWith(y)) } }

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun id(x: String?) = x.orEmpty().filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(12)
    private fun flat(s: String?, n: Int) = s.orEmpty().replace(Regex("\\s+"), " ").trim().take(n)

    /** The CEO's tickets, checked. Returns the tickets and the problems; with problems nothing is saved. */
    fun tickets(raw: JsonElement?, project: String, known: Collection<String> = emptyList()): Pair<List<CompanyTicket>, List<String>> {
        val list = raw as? JsonArray ?: return emptyList<CompanyTicket>() to listOf("tickets must be a list")
        val out = ArrayList<CompanyTicket>(); val problems = ArrayList<String>()
        if (list.size > MAX_TICKETS) problems += "at most $MAX_TICKETS tickets in one plan (${list.size} given)"
        list.take(MAX_TICKETS).forEachIndexed { i, e ->
            val x = e as? JsonObject ?: run { problems += "ticket ${i + 1} is not an object"; return@forEachIndexed }
            val tid = id(x.s("id")).ifBlank { "T${i + 1}" }
            val d = dept(x.s("dept"))
            val title = flat(x.s("title"), 120)
            val text = x.s("task").orEmpty().trim().take(6000)
            if (d == null) problems += "$tid: dept must be app, game, ai or qa (not '${x.s("dept").orEmpty().take(30)}')"
            if (title.isBlank() || text.isBlank()) problems += "$tid: title and task are required"
            val files = ArrayList<String>(); val bad = ArrayList<String>()
            (x["files"] as? JsonArray).orEmpty().take(40).forEach { f -> val s = (f as? JsonPrimitive)?.contentOrNull.orEmpty(); rel(project, s)?.let { files += it } ?: run { bad += s.take(80) } }
            if (bad.isNotEmpty()) problems += "$tid: these files are outside the project: ${bad.joinToString(", ")}"
            val check = flat(x.s("check"), 500)
            if (files.isNotEmpty() && check.isBlank()) problems += "$tid changes files, so it needs a check: the real build, compile, test or lint command that proves it works"
            val deps = (x["depends_on"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(::id) }.filter { it.isNotBlank() && it != tid }.distinct()
            out += CompanyTicket(tid, title, d ?: "app", text, files.distinct(), check, deps, flat(x.s("worker"), 40), x.s("model").orEmpty().trim().take(80))
        }
        val ids = out.map { it.id }
        ids.groupingBy { it }.eachCount().filter { it.value > 1 }.keys.sorted().forEach { problems += "ticket id $it is used twice" }
        val have = ids.toSet() + known
        for (t in out) for (d in t.deps) if (d !in have) problems += "${t.id} waits for $d, which is not a ticket"
        // a ticket that waits for itself through others would never start
        val graph = out.associate { it.id to it.deps }
        val state = HashMap<String, Int>()
        fun cyc(n: String, path: List<String>): List<String>? {
            if (state[n] == 1) return path.subList(path.indexOf(n), path.size) + n
            if (state[n] == 2 || n !in graph) return null
            state[n] = 1
            for (d in graph[n].orEmpty()) cyc(d, path + n)?.let { return it }
            state[n] = 2; return null
        }
        for (n in graph.keys) { val c = cyc(n, emptyList()); if (c != null) { problems += "these tickets wait for each other in a circle: " + c.joinToString(" -> "); break } }
        return out to problems
    }

    /** Commands an agent may not run without the user: deleting, pushing, system changes. */
    val DANGER = Regex(
        "(^|[\\s;&|(])(sudo|su|rm|rmdir|unlink|shred|mkfs\\S*|dd|shutdown|reboot|halt|poweroff|chown|kill|killall|pkill|crontab)(\\s|$)" +
            "|\\bgit\\s+(push|clean|reset\\s+--hard|checkout\\s+--|branch\\s+-[dD]|rebase|filter-branch|stash\\s+(drop|clear))\\b" +
            "|\\bfind\\b[^|;&]*\\s-delete\\b|\\bchmod\\s+-R\\b|\\b(curl|wget)\\b[^|;&]*\\|\\s*(sudo\\s+)?(ba|z)?sh\\b|>\\s*/dev/sd|:\\(\\)\\s*\\{" +
            "|\\b(npm|yarn|pnpm)\\s+publish\\b|\\bdocker\\s+(rm|rmi|system\\s+prune)\\b|\\bos\\.remove\\(|\\bshutil\\.rmtree\\(|\\bunlinkSync\\(|\\brmSync\\(",
        RegexOption.IGNORE_CASE,
    )
    private val BACKGROUND = Regex("(^|[^&])&\\s*$|\\bnohup\\b|\\bsetsid\\b|\\bdisown\\b")

    const val BLOCKED = "BLOCKED: this command needs the user's approval (it deletes, pushes or changes the system). Do not run it another way; " +
        "say in your report what should be run and why, and the CEO will ask the user."

    /** One agent's short report to its head. */
    class Report(val status: String, val result: String, val error: String)

    /** the agent's JSON report; plain text counts as its result */
    fun report(text: String): Report {
        val s = com.aura.agent.net.ThinkSplit.whole(text).first.trim()
        for (m in Regex("\\{[^{}]*\\}").findAll(s).toList().asReversed()) {
            val o = runCatching { com.aura.agent.net.AppJsonLenient.parseToJsonElement(m.value) as? JsonObject }.getOrNull() ?: continue
            val st = o.s("status").orEmpty().lowercase()
            if (st in setOf("done", "failed", "blocked")) return Report(st, o.s("result").orEmpty().take(800), o.s("error").orEmpty().take(1500))
        }
        return Report(if (s.isNotEmpty()) "done" else "failed", s.take(800), if (s.isNotEmpty()) "" else "it returned nothing")
    }

    /** The board as lines: one per ticket, with its files, check, order and state. */
    fun plan(b: CompanyBoard, c: CompanySetup, note: String, foot: String = ""): String {
        val rows = b.tickets.map { t ->
            val w = if (t.worker.isNotBlank()) seat(c, t.worker) else null
            "${t.id} [${deptName(t.dept)}] ${t.title}" + (if (t.files.isNotEmpty()) " | files: " + t.files.joinToString(", ") else " | reads only") +
                (if (t.check.isNotBlank()) " | check: ${t.check}" else "") + (if (t.deps.isNotEmpty()) " | after: " + t.deps.joinToString(", ") else "") +
                (w?.let { " | worker: ${it.name}" } ?: "") + (if (t.status != "todo") " | ${t.status}" else "")
        }
        return note + "\n" + rows.joinToString("\n") + if (foot.isNotBlank()) "\n" + foot else ""
    }

    /** a seat by its name or id, else the first whose name holds it */
    fun seat(c: CompanySetup, name: String): CompanySeat? {
        val low = name.trim().lowercase()
        if (low.isEmpty()) return null
        return c.seats.firstOrNull { it.name.lowercase() == low || it.id.lowercase() == low } ?: c.seats.firstOrNull { low in it.name.lowercase() }
    }

    // ------------------------------------------------------------ live state for the chat

    /** One ticket on the live card. */
    data class Row(val id: String, val title: String, val dept: String, val status: String, val by: String, val attempts: Int)
    /** Who works on what right now. */
    data class Active(val ticket: String, val who: String, val dept: String, val attempt: Int, val head: Boolean)
    /** The live state of a run, the same from the sandbox and from the phone. */
    data class Live(
        val state: String, val project: String, val goal: String, val done: Int, val failed: Int, val total: Int, val calls: Int, val budget: Int,
        val active: List<Active>, val tickets: List<Row>, val at: Long = System.currentTimeMillis(), val pauseAsked: Boolean = false,
    ) {
        val running get() = state == "running"
    }

    /** chat id -> the last state of its company run */
    val live = MutableStateFlow<Map<String, Live>>(emptyMap())

    /** chats whose run (on this phone) the user paused: no new ticket starts and the running ones stop at their next step */
    val paused: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun parseLive(o: JsonObject): Live? {
        fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        fun i(k: String) = (o[k] as? JsonPrimitive)?.intOrNull ?: 0
        val state = s("state").ifBlank { return null }
        val active = (o["active"] as? JsonArray).orEmpty().mapNotNull { e ->
            val a = e as? JsonObject ?: return@mapNotNull null
            Active(a.s("ticket").orEmpty(), a.s("who").orEmpty(), a.s("dept").orEmpty(), (a["attempt"] as? JsonPrimitive)?.intOrNull ?: 1, (a["head"] as? JsonPrimitive)?.booleanOrNull == true)
        }
        val rows = (o["tickets"] as? JsonArray).orEmpty().mapNotNull { e ->
            val t = e as? JsonObject ?: return@mapNotNull null
            Row(t.s("id").orEmpty(), t.s("title").orEmpty(), t.s("dept").orEmpty(), t.s("status").orEmpty(), t.s("by").orEmpty(), (t["attempts"] as? JsonPrimitive)?.intOrNull ?: 0)
        }
        return Live(state, s("project"), s("goal"), i("done"), i("failed"), i("total"), i("calls"), i("budget"), active, rows)
    }

    /** a company event for a chat (from the sandbox or this phone's engine) */
    fun update(chatId: String, o: JsonObject) {
        val l = parseLive(o) ?: return
        live.update { m -> m + (chatId to l.copy(pauseAsked = l.running && (m[chatId]?.pauseAsked == true))) }
    }

    /** the user tapped Pause: shown at once, the run stops at the next step */
    fun markPause(chatId: String) { live.update { m -> m[chatId]?.let { m + (chatId to it.copy(pauseAsked = true)) } ?: m } }

    /** the card goes when the user closes it */
    fun dismiss(chatId: String) { live.update { it - chatId } }

    // ------------------------------------------------------------ the tools

    suspend fun run(ctx: ToolCtx, a: JsonObject): String = CompanyWork(ctx.app).run(ctx, a)
    suspend fun status(ctx: ToolCtx, a: JsonObject): String = CompanyWork(ctx.app).status(ctx, a)

    fun boardJson(b: CompanyBoard): String = AppJson.encodeToString(CompanyBoard.serializer(), b)
}

/** One ticket on the board. */
@Serializable
data class CompanyTicket(
    val id: String,
    val title: String,
    val dept: String,
    val task: String,
    val files: List<String> = emptyList(),
    val check: String = "",
    val deps: List<String> = emptyList(),
    val worker: String = "",
    val model: String = "",
    var status: String = "todo",
    var attempts: Int = 0,
    var by: String = "",
    var result: String = "",
    var error: String = "",
    var log: String = "",
    var updated: Long = 0,
)

/** The board of one project: its tickets and their state, the goal, the model calls of the last run and its limit. */
@Serializable
data class CompanyBoard(
    val v: Int = 1,
    var project: String,
    var goal: String = "",
    var calls: Int = 0,
    var tickets: MutableList<CompanyTicket> = ArrayList(),
    var created: Long = 0,
    var state: String = "planned",
    var attempts: Int = 4,
    var budget: Int = 300,
    var updated: Long = 0,
)
