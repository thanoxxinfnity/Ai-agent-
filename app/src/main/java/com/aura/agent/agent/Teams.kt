package com.aura.agent.agent

import com.aura.agent.App
import com.aura.agent.data.AiTeam
import com.aura.agent.data.Ids
import com.aura.agent.data.Provider
import com.aura.agent.data.Store
import com.aura.agent.data.TeamMember
import com.aura.agent.net.IntentRouter
import com.aura.agent.net.Llm
import com.aura.agent.net.LlmMsg
import com.aura.agent.net.LlmRouter
import com.aura.agent.net.ModelGuard
import com.aura.agent.net.ThinkSplit
import com.aura.agent.net.ToolDef
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * AI teams, in the hierarchical style: the main AI (the chat's model) is the lead and each member runs on its own model. A team the
 * user makes is only a name and its members: in each chat the lead decides which members the work needs and what each one does
 * (team_assign), and leaves the others idle. Nothing about those roles is saved, so a new chat starts fresh. Every member sees the
 * whole roster, so everybody knows who is on the team. Members run like the research workers ([SubAgents]): their own short
 * conversation, a concise report back to the lead, at most 2 or 3 at a time on this phone. Members who may change things take
 * turns, so two of them never edit the same files at once.
 *
 * The user builds teams in the model sheet ("Team": a name, then "Add members" picks models), or picks the Auto team: the lead gets
 * a Researcher, a Builder and a Reviewer on the strongest models the user has, and may add a specialist for one task.
 */
object Teams {
    const val AUTO = "auto"
    const val MAX_MEMBERS = 12
    const val NAME_MAX = 35
    const val MAX_ASSIGNMENTS = 6
    const val MEMBER_STEPS = 14
    const val READER_TIMEOUT_MS = 240_000L
    const val WRITER_TIMEOUT_MS = 480_000L
    const val TOOL = "team_assign"

    /**
     * One piece of work for one member: the role the lead gives it for this task, whether it may change things (the user's own teams),
     * and in the Auto team the model it runs on for this task (empty = the member's usual one).
     */
    class Assignment(val member: String, val task: String, val role: String = "", val canChange: Boolean = false, val model: String = "")

    /** how many of the user's models the Auto team's lead is shown to choose from */
    const val MODEL_CHOICES = 15

    /** The team in use, or null while the AI works alone. A team the user emptied counts as no team. */
    fun active(app: App): AiTeam? = resolve(app.extras.activeTeam.value, app.extras.teams.value, app.store)

    fun resolve(id: String, teams: List<AiTeam>, store: Store): AiTeam? = when (id) {
        "" -> null
        AUTO -> autoTeam(store)
        else -> teams.firstOrNull { it.id == id }?.takeIf { it.members.isNotEmpty() }
    }

    /** Every model the user can use, strongest first (read from the model ids, the same way Auto mode routes heavy work). */
    fun ranked(store: Store): List<Pair<Provider, String>> {
        val seen = LinkedHashMap<String, Pair<Provider, String>>()
        for (p in store.providers.value) for (m in (listOf(p.defaultModel) + p.models).filter { it.isNotBlank() }.distinct()) {
            if (ModelGuard.reason(p, m) == null) seen.putIfAbsent(p.id + "/" + m, p to m)
        }
        return seen.values.sortedByDescending { IntentRouter.strength(it.second) }
    }

    /** [n] strong models, spread over different providers first, so one busy provider slows down only one member. */
    fun strongest(store: Store, n: Int): List<Pair<Provider, String>> {
        val r = ranked(store)
        val out = ArrayList<Pair<Provider, String>>()
        for (c in r) if (out.size < n && out.none { it.first.id == c.first.id }) out += c
        for (c in r) if (out.size < n && c !in out) out += c
        return out
    }

    /** The Auto team: a Researcher, a Builder and a Reviewer on the strongest models the user has (the Builder gets the best one). */
    fun autoTeam(store: Store): AiTeam {
        val best = strongest(store, 3)
        fun at(i: Int) = best.getOrNull(i) ?: best.firstOrNull()
        fun member(id: String, name: String, role: String, what: String, i: Int, change: Boolean) =
            at(i).let { TeamMember(id, name, role, what, it?.first?.id.orEmpty(), it?.second.orEmpty(), change) }
        return AiTeam(AUTO, "Auto team", "Formed by the AI from your strongest models", listOf(
            member("auto-builder", "Builder", "Developer", "Writes and changes code and files, runs the build and the tests, and fixes what fails.", 0, true),
            member("auto-reviewer", "Reviewer", "Reviewer", "Checks the others' work: bugs, missed cases and security problems, and says exactly what to fix.", 1, false),
            member("auto-researcher", "Researcher", "Researcher", "Finds facts in the code, the docs and on the web, and reports them with exact paths, lines and links.", 2, false),
        ))
    }

    private fun squash(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /**
     * One of the user's usable models by the name the lead (or the user) gave: the exact id, its short name, or the same letters and
     * digits ("GPT 6.3 Ultra" is gpt-6.3-ultra); else the strongest model whose name holds it. Null when nothing matches.
     */
    fun findModel(store: Store, name: String): Pair<Provider, String>? {
        val want = name.trim().removeSuffix(")").substringBefore(" (").trim()
        if (want.isBlank()) return null
        val r = ranked(store)
        r.firstOrNull { it.second.equals(want, true) }?.let { return it }
        r.firstOrNull { shortName(it.second).equals(want, true) }?.let { return it }
        val w = squash(want)
        if (w.isEmpty()) return null
        r.firstOrNull { squash(shortName(it.second)) == w }?.let { return it }
        return r.firstOrNull { squash(it.second).contains(w) }
    }

    /** The models the Auto team's lead may put members on, strongest first, as the lead sees them. */
    fun modelChoices(store: Store): String = ranked(store).take(MODEL_CHOICES).joinToString("\n") { (p, m) ->
        "- ${shortName(m)} (${p.name}" + (if (m in p.free) ", free" else "") + ")"
    }

    /** The model a member runs on: its own while that is still usable, else null (the lead's model). */
    fun modelOf(m: TeamMember, store: Store): Pair<Provider, String>? {
        if (m.providerId.isBlank() || m.model.isBlank()) return null
        val p = store.providers.value.firstOrNull { it.id == m.providerId } ?: return null
        return if (ModelGuard.reason(p, m.model) == null) p to m.model else null
    }

    fun modelLabel(m: TeamMember, store: Store): String = modelOf(m, store)?.second ?: "the lead's model"

    /** Why [name] can't be a team's name: empty, too long, or already another team's (or the Auto team's); null when it can. */
    fun nameProblem(name: String, id: String, teams: List<AiTeam>): String? {
        val n = name.trim()
        return when {
            n.isEmpty() -> "Give the team a name (1 to $NAME_MAX characters)."
            n.length > NAME_MAX -> "A team name can have up to $NAME_MAX characters."
            n.equals("Auto team", true) || n.equals("Auto", true) -> "\"$n\" is the name of the built-in team. Pick another name."
            teams.any { it.id != id && it.name.trim().equals(n, true) } -> "You already have a team named \"$n\". Pick another name."
            else -> null
        }
    }

    /** Why [name] can't be this member's name: empty, too long, or another member's; null when it can. */
    fun memberNameProblem(name: String, id: String, members: List<TeamMember>): String? {
        val n = name.trim()
        return when {
            n.isEmpty() -> "Give the member a name."
            n.length > NAME_MAX -> "A member name can have up to $NAME_MAX characters."
            members.any { it.id != id && it.name.trim().equals(n, true) } -> "Another member is already called \"$n\"."
            else -> null
        }
    }

    /** A model's own short name, without the provider's path: "accounts/x/models/glm-4p6" is "glm-4p6". */
    fun shortName(model: String): String = model.trim().trimEnd('/').substringAfterLast('/').ifBlank { model.trim() }

    /**
     * New members from the models the user picked, each named after its model ("glm-4p6", a second one "glm-4p6 (2)"). A model already
     * on the team is skipped, and the team stops at [MAX_MEMBERS]. The lead gives them their work in each chat.
     */
    fun membersFrom(picks: List<Pair<Provider, String>>, have: List<TeamMember>): List<TeamMember> {
        val names = have.map { it.name.lowercase() }.toMutableSet()
        val models = have.map { it.providerId + "/" + it.model }.toMutableSet()
        val out = ArrayList<TeamMember>()
        for ((p, m) in picks) {
            if (have.size + out.size >= MAX_MEMBERS) break
            if (m.isBlank() || !models.add(p.id + "/" + m)) continue
            val base = shortName(m).take(34)
            var name = base
            var n = 2
            while (name.lowercase() in names) name = "$base (${n++})"
            names += name.lowercase()
            out += TeamMember(Ids.id(), name, providerId = p.id, model = m, canChange = true)
        }
        return out
    }

    /**
     * A team as the user makes it: a name, the lead's model (empty = the chat's model) and its members on their models, nothing else.
     * No roles or instructions are kept: the lead decides who does what in each chat.
     */
    fun simple(t: AiTeam): AiTeam = t.copy(
        goal = "", leadNote = "", leadAssigns = true,
        members = t.members.map { it.copy(role = "", instructions = "", canChange = true) },
    )

    /** The model the lead runs on: the team's own lead model while it is usable, else null (the chat's model). */
    fun leadOf(team: AiTeam?, store: Store): Pair<Provider, String>? {
        if (team == null || team.leadProviderId.isBlank() || team.leadModel.isBlank()) return null
        val p = store.providers.value.firstOrNull { it.id == team.leadProviderId } ?: return null
        return if (ModelGuard.reason(p, team.leadModel) == null) p to team.leadModel else null
    }

    fun leadLabel(team: AiTeam, store: Store): String = leadOf(team, store)?.second ?: "the chat's model"

    /** The model of the team in use when its lead has one: the chat runs on it while the team is selected. */
    fun leadModel(app: App): Pair<Provider, String>? = leadOf(active(app), app.store)

    /** True in the user's own teams: the lead gives each member its role and says whether it may change things, task by task. */
    fun leadDecides(team: AiTeam): Boolean = team.id != AUTO

    private fun oneLine(s: String, max: Int) = s.replace(Regex("\\s+"), " ").trim().let { if (it.length > max) it.take(max - 3) + "..." else it }

    /** Who is on the team: every member and the lead see the same list. In the Auto team it also says what each one does. */
    fun roster(team: AiTeam, store: Store): String = team.members.joinToString("\n") { m ->
        if (leadDecides(team)) "- ${m.name} [model: ${modelLabel(m, store)}]"
        else {
            val role = m.role.takeIf { it.isNotBlank() && !it.equals(m.name, true) }?.let { " ($it)" }.orEmpty()
            "- ${m.name}$role: " + oneLine(m.instructions.ifBlank { m.role.ifBlank { "general help" } }, 300) +
                " [model: ${modelLabel(m, store)}; " + (if (m.canChange) "can change files and run commands" else "reads and researches only") + "]"
        }
    }

    /** What the lead is told about its team, at the end of its instructions. */
    fun leadPrompt(team: AiTeam, store: Store): String = buildString {
        append("YOUR TEAM: you lead the AI team \"${team.name}\"")
        if (team.goal.isNotBlank()) append(" (its purpose: ${oneLine(team.goal, 300)})")
        if (leadDecides(team)) {
            append(". Its members, each on its own model:\n").append(roster(team, store))
            append("\n\nThe team has no fixed roles: in this chat you decide who works and what each one does. For a big or many-sided task, ")
            append("pick only the members the work really needs (often one to three, never everyone just because they are on the team), choosing each ")
            append("one by what its model is good at, and give each of them a role (\"role\") and a task in $TOOL. Set \"can_change\" true only for ")
            append("a member who must edit files or run commands; the others read and research. Members the work does not need stay idle. ")
            append("These roles last only for this chat: nothing about them is saved, and a new chat starts fresh. Say who does what to the user ")
            append("in one short line before you start, and keep a member's role while the task lasts unless the work changes.")
        } else append(". The members, and what each one does:\n").append(roster(team, store))
        append("\n\nHow to lead it: for a big or many-sided task, first make a short plan, then hand out the parts with $TOOL. ")
        append("Do quick questions and small fixes yourself; do not call the team for them. ")
        append("Assignments in one $TOOL call run at the same time (members who change things take turns); when one part needs another's result, ")
        append("wait for it and pass it on in the next $TOOL call. Members do not see this chat: write each task so it stands alone, with the goal, ")
        append("the repository or folder, the file paths and what to report back. Everyone on the team knows the whole roster. ")
        append("Check what members report before you rely on it, have important changes checked by another member when the work is big, ")
        append("and give the user one final answer that says briefly who did what. If $TOOL fails, do that part yourself.")
        if (team.id == AUTO) {
            append(" This is the Auto team, formed from the strongest models available: you may also add a specialist for one task by giving a new member name and a role in the assignment; a specialist reads and researches only.")
            append("\n\nYou choose the models in the Auto team. For each assignment you may put the member on any of the user's models below by naming it in \"model\": ")
            append("the strongest for building, debugging and hard reasoning, a quick one for simple look-ups. When the user asks for a model for a member or for ")
            append("the work (\"use GPT for the Builder\"), use exactly that model and say so. Without \"model\" a member keeps the model listed beside it. ")
            append("Your own model (the lead's) is the one the user picked for the chat or the team; you cannot change it, but you can give the hard part to a member on a stronger model.\n")
            append("THE USER'S MODELS (strongest first):\n").append(modelChoices(store))
        }
    }

    /**
     * A member's own instructions: who they are, the whole team, and to do only their part. [writes] null means it is decided with each
     * task (window mode, where the sandbox adds it).
     */
    fun memberPrompt(team: AiTeam, m: TeamMember, store: Store, repo: String = "", writes: Boolean? = if (leadDecides(team)) null else m.canChange, given: String = ""): String = buildString {
        append("You are ${m.name}, a member of the AI team \"${team.name}\". The lead (the main assistant, on ${leadLabel(team, store)}) plans the work and gives each member it needs a part. ")
        if (!leadDecides(team)) {
            if (m.role.isNotBlank()) append("Your role: ${oneLine(m.role, 100)}. ")
            if (m.instructions.isNotBlank()) append("\nYour instructions: ${m.instructions.trim().take(2000)}\n")
        } else if (given.isNotBlank()) append("Your role for this task, given by the lead: ${oneLine(given, 100)}. Work the way that role does. ")
        else append("The lead gives you your role with each task; it is in the task. ")
        append("\nThe whole team:\n").append(roster(team, store))
        append("\n\nDo only your part. When something belongs to another member's part, do not do it: say in your report what they should do. ")
        when (writes) {
            true -> append("You may change files and run commands with your tools, but only what your task needs. ")
            false -> append("You can read and research only; you cannot change anything. ")
            null -> {}
        }
        if (repo.isNotBlank()) append("The chat's repository is $repo. ")
        append("Finish with a concise report (under 300 words): what you did, the files and lines involved, the results, and anything left open. No emoji.")
    }

    val DEF = ToolDef(
        TOOL,
        "Hand parts of the work to members of your AI team (listed in YOUR TEAM). Each assignment names a member and a task that stands alone; " +
            "the members work at the same time on their own models and you get one merged report of what each did. Use it for big or many-sided tasks.",
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("assignments") {
                    put("type", "array")
                    put("description", "Up to $MAX_ASSIGNMENTS assignments, one per member the work needs; leave out members it does not need")
                    putJsonObject("items") {
                        put("type", "object")
                        putJsonObject("properties") {
                            putJsonObject("member") { put("type", "string"); put("description", "The member's name from YOUR TEAM") }
                            putJsonObject("task") { put("type", "string"); put("description", "Everything the member needs: goal, repository or folder, files, what to report") }
                            putJsonObject("role") { put("type", "string"); put("description", "The member's role for this task (you decide the roles); in the Auto team, only for a new specialist") }
                            putJsonObject("can_change") { put("type", "boolean"); put("description", "true only when this member must edit files or run commands for its part (they take turns); else it reads and researches. Not used in the Auto team") }
                            putJsonObject("model") { put("type", "string"); put("description", "Auto team only: the model this member runs on for this task, a name from THE USER'S MODELS (the one the user asked for, if they named one). Leave out to keep the member's model") }
                        }
                        putJsonArray("required") { add("member"); add("task") }
                    }
                }
                putJsonObject("background") { put("type", "boolean"); put("description", "true: start the members and return at once with a job id; collect the report later with delegate_collect") }
            }
            putJsonArray("required") { add("assignments") }
        },
    )

    /** The team tool, offered to the lead only while a team is in use. */
    fun defs(app: App): List<ToolDef> = if (active(app) != null) listOf(DEF) else emptyList()

    fun parse(a: JsonObject): List<Assignment> = (a["assignments"] as? JsonArray).orEmpty().mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        if (s("member").isBlank() || s("task").isBlank()) null
        else Assignment(s("member"), s("task"), s("role"), (o["can_change"] as? JsonPrimitive)?.booleanOrNull == true, s("model"))
    }

    /** The member an assignment names; in the Auto team a new name becomes a read-only specialist on the next strongest model. */
    fun memberFor(team: AiTeam, a: Assignment, store: Store, extra: MutableList<TeamMember>): TeamMember? {
        val all = team.members + extra
        all.firstOrNull { it.name.equals(a.member, true) }?.let { return it }
        all.firstOrNull { it.name.contains(a.member, true) || a.member.contains(it.name, true) }?.let { return it }
        if (team.id != AUTO) return null
        if (a.role.isBlank()) return null   // a specialist needs a role: a misspelled name is not one
        val pick = strongest(store, 3 + extra.size + 1).lastOrNull() ?: strongest(store, 1).firstOrNull()
        return TeamMember("auto-" + Ids.id(), a.member.take(40), a.role.ifBlank { a.member }.take(80), "A specialist the lead added for one task.",
            pick?.first?.id.orEmpty(), pick?.second.orEmpty(), false).also { extra += it }
    }

    /** The tool itself, called by the lead. */
    suspend fun run(ctx: ToolCtx, a: JsonObject): String {
        val team = active(ctx.app) ?: return "ERROR: no team is selected. Do the work yourself."
        val list = parse(a)
        if (list.isEmpty()) return "ERROR: assignments required: [{\"member\": \"name\", \"task\": \"...\"}]. Members: " + team.members.joinToString { it.name }
        val work = TeamWork(ctx.app)
        return if ((a["background"] as? JsonPrimitive)?.booleanOrNull == true) {
            val job = BackgroundWork.start { work.run(team, list, ctx) }
            "Started ${list.size} team assignment(s) in the background as job $job. Keep working, then call delegate_collect with job \"$job\" for the team's report."
        } else work.run(team, list, ctx)
    }

    /** The lead's report: one part per assignment with who did it on which model, then what is still open. */
    fun merge(team: AiTeam, results: List<Swarm.Result>, who: List<String>, skipped: Int): String {
        val ok = results.count { it.status == Swarm.Result.Status.OK }
        val b = StringBuilder("Team \"${team.name}\": $ok of ${results.size} assignments done")
        if (skipped > 0) b.append(", $skipped not started (the limit is $MAX_ASSIGNMENTS per call)")
        b.append(".\n")
        results.sortedBy { it.index }.forEach { r ->
            b.append("\n### ").append(who.getOrElse(r.index) { "Member" }).append(": ").append(oneLine(r.task, 80))
            when (r.status) { Swarm.Result.Status.OK -> {}; Swarm.Result.Status.FAILED -> b.append(" (failed)"); Swarm.Result.Status.TIMEOUT -> b.append(" (took too long and was stopped)") }
            b.append('\n').append(r.text.trim()).append('\n')
        }
        val failed = results.filter { it.status != Swarm.Result.Status.OK }
        if (failed.isNotEmpty()) b.append("\nNot done: ").append(failed.joinToString("; ") { who.getOrElse(it.index) { "a member" } }).append(". Assign it again with a narrower task, or do it yourself.")
        return b.toString().trimEnd()
    }

    /** Window mode: the team as the sandbox runs it (each member's prompt and, where it has one, its own model). */
    fun forWindow(team: AiTeam, store: Store, repo: String = "", note: String = ""): JsonObject = buildJsonObject {
        put("name", team.name)
        putJsonArray("members") {
            for (m in team.members) add(buildJsonObject {
                put("name", m.name)
                put("role", if (leadDecides(team)) "" else m.role)
                // in the user's own teams the lead says with each task who may change things; the sandbox adds that and the role
                put("can_change", if (leadDecides(team)) true else m.canChange)
                if (leadDecides(team)) put("flex", true)
                put("system", memberPrompt(team, m, store, repo) + note)
                // a member's own model goes along only when the sandbox can call it (an OpenAI-style provider); else it uses the lead's
                val own = (modelOf(m, store) ?: leadOf(team, store))?.let { (p, model) -> Llm.windowSpec(p, model) }
                if (own != null) put("spec", own)
                put("model", if (own != null) (modelOf(m, store)?.second ?: leadLabel(team, store)) else "the lead's model")
            })
        }
        if (team.id == AUTO) {
            put("auto", true)
            putJsonArray("models") {
                for ((p, m) in ranked(store).take(MODEL_CHOICES)) Llm.windowSpec(p, m)?.let { spec ->
                    add(buildJsonObject { put("name", shortName(m)); put("id", m); put("spec", spec) })
                }
            }
            // the lead may add a specialist for one task: the sandbox fills in the name and the role
            put("specialist", memberPrompt(team, TeamMember("", "{name}", "{role}", "A specialist the lead added for one task."), store, repo, writes = false) + note)
        }
    }
}

/** Runs the lead's assignments: the members at the same time (2 or 3 on this phone), the ones who change things one after another. */
class TeamWork(private val app: App) {
    @Volatile var maxParallel: Int = Swarm.parallelism(app)

    /** tools a member never gets: no teams inside teams, nothing that wakes or asks the user */
    private val notForMembers = setOf(Teams.TOOL, "delegate", "delegate_collect", "schedule_check", "schedule_cancel", "suggest_actions", Ask.TOOL)

    suspend fun run(team: AiTeam, list: List<Teams.Assignment>, parent: ToolCtx): String = coroutineScope {
        val todo = list.take(Teams.MAX_ASSIGNMENTS)
        val extra = ArrayList<TeamMember>()
        // in the Auto team the lead may put a member on another of the user's models for this task
        val missing = HashMap<Int, String>()
        val members = todo.mapIndexed { i, a ->
            val m = Teams.memberFor(team, a, app.store, extra)
            if (m == null || team.id != Teams.AUTO || a.model.isBlank()) m
            else Teams.findModel(app.store, a.model)?.let { (p, model) -> m.copy(providerId = p.id, model = model) } ?: m.also { missing[i] = a.model }
        }
        // in the user's own teams a member works in the role the lead gave for this task, and changes things only when the lead says so
        fun given(i: Int) = members[i]?.takeIf { Teams.leadDecides(team) }?.let { todo[i].role }.orEmpty()
        val who = todo.mapIndexed { i, a ->
            members[i]?.let { m -> m.name + (given(i).takeIf { it.isNotBlank() }?.let { " as ${it.take(60)}" } ?: "") + " (" + Teams.modelLabel(m, app.store) +
                (missing[i]?.let { "; no model named \"${it.take(40)}\", so it kept its own" } ?: "") + ")" } ?: a.member
        }
        val gate = Semaphore(maxParallel)
        val writer = Mutex()
        val results = todo.mapIndexed { i, a ->
            async {
                val m = members[i] ?: return@async Swarm.Result(i, a.task, "There is no member named \"${a.member}\". Members: " + team.members.joinToString { it.name } + "." +
                    (if (team.id == Teams.AUTO) " To add a specialist, give a role too." else ""), Swarm.Result.Status.FAILED)
                val writes = (if (Teams.leadDecides(team)) a.canChange else m.canChange) && !parent.readOnly && !parent.plan
                suspend fun once(): Swarm.Result {
                    val limit = if (writes) Teams.WRITER_TIMEOUT_MS else Teams.READER_TIMEOUT_MS
                    return try {
                        parent.emit("${m.name} started: ${a.task.take(100)}\n")
                        val text = kotlinx.coroutines.withTimeout(limit) { runMember(team, m, a.task, parent, writes, given(i)) }
                        parent.emit("${m.name} finished\n")
                        Swarm.Result(i, a.task, text, Swarm.Result.Status.OK)
                    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                        Swarm.Result(i, a.task, "${m.name} was stopped after ${limit / 1000} seconds.", Swarm.Result.Status.TIMEOUT)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Swarm.Result(i, a.task, "${m.name} could not finish: ${e.message ?: e.javaClass.simpleName}", Swarm.Result.Status.FAILED)
                    }
                }
                if (writes) writer.withLock { gate.withPermit { once() } } else gate.withPermit { once() }
            }
        }.awaitAll()
        Teams.merge(team, results, who, skipped = list.size - todo.size)
    }

    private suspend fun runMember(team: AiTeam, m: TeamMember, task: String, parent: ToolCtx, writes: Boolean, given: String = ""): String {
        val ctx = if (writes) ToolCtx(
            app, parent.chatId, parent.turnId, parent.cloud, parent.outDir, parent.state, parent.emit,
            approve = parent.approve, approvePaid = parent.approvePaid, askSecret = parent.askSecret, activeRepo = parent.activeRepo, extraRepos = parent.extraRepos, mode = parent.mode,
            onStatus = parent.onStatus,
        ) else ToolCtx(app, parent.chatId, parent.turnId, parent.cloud, parent.outDir, RunState(), readOnly = true, approve = { _, _ -> false }, activeRepo = parent.activeRepo, extraRepos = parent.extraRepos)
        val defs = if (writes) (Tools.defs + app.mcp.defs()).filter { it.name !in notForMembers }
            else Tools.defs.filter { it.name in ToolsPro.READ_ONLY || it.name in LocalTools.READ_ONLY }
        val system = Teams.memberPrompt(team, m, app.store, parent.activeRepo, writes, given)
        val pick = Teams.modelOf(m, app.store)
        val lead = Teams.leadOf(team, app.store)
        val msgs = arrayListOf(LlmMsg("user", task))
        var last = ""
        parent.onStatus("${m.name} is working")
        repeat(Teams.MEMBER_STEPS) {
            val sb = StringBuilder()
            val calls = LlmRouter.streamOn(
                app.store, pick, system, msgs, defs,
                onTokens = { p, model, t -> runCatching { app.extras.addUsage(parent.chatId, t.prompt, t.completion, p.prices[model], t.estimated, free = model in p.free) } },
                onSwitch = { why -> parent.emit("${m.name}: $why, using the lead's model\n") },
                lead = lead,
            ) { sb.append(it) }
            last = sb.toString()
            if (calls.isEmpty()) return ThinkSplit.whole(last).first.trim().take(2500).ifBlank { "(${m.name} returned nothing)" }
            msgs += LlmMsg("assistant", last, calls)
            for (c in calls) {
                parent.onStatus("${m.name}: " + Tools.label(c.name))
                msgs += LlmMsg("tool", CoreCode.execute(ctx, c.name, c.args).take(3500), toolCallId = c.id, toolName = c.name)
            }
        }
        return ("${m.name} ran out of steps. Last notes: " + ThinkSplit.whole(last).first.trim()).take(2500)
    }
}
