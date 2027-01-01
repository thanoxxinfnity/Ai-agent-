package com.aura.agent.agent

import com.aura.agent.App
import com.aura.agent.data.AiTeam
import com.aura.agent.data.Store
import com.aura.agent.net.AppJsonLenient
import com.aura.agent.net.GhError
import com.aura.agent.net.IntentRouter
import com.aura.agent.net.ModelGuard
import com.aura.agent.net.ToolDef
import kotlinx.serialization.json.*
import java.io.File
import java.util.Base64

/**
 * CoreCode (called Code Forge before; old saved settings still count): the most precise way Zauric writes code. Switched on in the model
 * sheet, it works with the strongest models (whatever looks strongest from its id) and then the AI plans for edge cases first, writes
 * clean modular code, proves it with the real build and tests, fixes without ever looping (hard brakes: [CoreGuard]), rolls back
 * changes that break working code, and reports honestly. With a weaker model the chat keeps its usual effort.
 */
object CoreCode {
    const val NAME = "CoreCode"
    /** how strong a model must look (IntentRouter.strength) to run CoreCode */
    const val MIN_STRENGTH = 14
    /** reviews of its own changes per task: a second one only when the first review led to more changes */
    const val MAX_REVIEWS = 2

    fun supports(model: String): Boolean = model.isNotBlank() && IntentRouter.strength(model) >= MIN_STRENGTH

    /** the model the work runs on: the team lead's own, else the chat's; in Auto mode the strongest one (heavy work goes there) */
    fun model(store: Store, team: AiTeam?): String? {
        Teams.leadOf(team, store)?.let { return it.second }
        if (store.autoMode.value) {
            return store.providers.value.flatMap { p -> p.models.filter { ModelGuard.reason(p, it) == null } }.maxByOrNull { IntentRouter.strength(it) }
        }
        return store.current()?.second
    }

    fun available(store: Store, team: AiTeam?): Boolean = model(store, team)?.let(::supports) == true

    /** switched on and the model in use can do it */
    fun on(store: Store, team: AiTeam?): Boolean = store.coreCode.value && available(store, team)

    fun on(app: App): Boolean {
        // with the Company the CEO's own model (when it has one) is the one that must be strong enough
        val ceo = Company.ceoModel(app)
        return if (ceo != null) app.store.coreCode.value && supports(ceo.second) else on(app.store, Teams.active(app))
    }

    /** Core Killer picked in the effort row: it works with any model and is stricter than CoreCode, so it wins when both are on */
    fun killer(store: Store, game: Boolean = store.gameDev.value): Boolean = picked(store, game) == ThinkMode.KILLER

    /** the level the user picked for what is being done: games have a level of their own */
    private fun picked(store: Store, game: Boolean): ThinkMode = if (game) GameDev.level(store) else store.thinkMode.value

    /** the effort a run uses: Core Killer when it is picked, else CoreCode while it is on, else the level the user picked */
    fun mode(app: App, game: Boolean = app.store.gameDev.value): ThinkMode = if (killer(app.store, game)) ThinkMode.KILLER else if (on(app)) ThinkMode.CORE else picked(app.store, game)

    /** the same for a run on the sandbox, where the team lead's model decides CoreCode */
    fun mode(store: Store, team: AiTeam?, game: Boolean = store.gameDev.value): ThinkMode = if (killer(store, game)) ThinkMode.KILLER else if (on(store, team)) ThinkMode.CORE else picked(store, game)

    /** whether a run in this mode is guarded (backups, rollback, hard brakes, lessons, a review) */
    fun guarded(mode: ThinkMode): Boolean = mode == ThinkMode.CORE || mode == ThinkMode.KILLER

    /** the guard for a run in this mode, or null when it has none; Core Killer adds the 2-strike rollback */
    fun guard(mode: ThinkMode, lessons: File?): CoreGuard? = when (mode) {
        ThinkMode.KILLER -> CoreGuard(lessons, strike = KILLER_STRIKE, name = KILLER_NAME)
        ThinkMode.CORE -> CoreGuard(lessons)
        else -> null
    }

    const val KILLER_NAME = "Core Killer"
    /** failed checks of one error before Core Killer rolls back to the last good version */
    const val KILLER_STRIKE = 2

    val KILLER_PROMPT get() = """
CORE KILLER is on: deep logic and bug destroyer. Use it on every task, small or large. There is no step limit, but the hard limits below are enforced.
1. Root cause in three layers before you write or change any code. Layer 1: the symptom, exactly as the user, the log or the test shows it. Layer 2: the mechanism, the code path that produces it, found by reading the real code. Layer 3: the root cause, the first wrong assumption, state or input in that path. Break the problem into its smallest parts and fix the cause, never only the symptom.
2. Dry run and edge cases. Before you run anything, trace it in your head with real inputs: the normal case, empty and null values, wrong types, the largest sizes, loops that may never end, recursion depth, and errors from the network, files and APIs. Keep memory low: the code must also run on a device with 4 GB of RAM, so stream or page large data instead of loading it all.
3. Line-by-line self-audit. Before any output, re-read every line you wrote or changed: logic, off-by-one, null safety, types, error handling, resources that must be closed, and every caller of what you changed.
4. The 2-strike rule. When the same error or bug comes back twice, stop at once: do not guess a third patch. Zauric then rolls every file you changed back to its last good version by itself (restore_file does it by hand). Go back to layer 1 and build new logic from the root.
5. Zero assumptions. Never assume an API, a file, a version, a value or a result: read it, run it or check it. The work is not done until every condition passes with a real build, test or run after your last change. When something is missing or uncertain, say so plainly.
6. Honest report. When a limit is reached or you are stuck, stop and report: the real error log, the root cause as far as you found it, the files involved, what you tried and what should be done next.

The CoreCode rules below apply as well; where they differ, the stricter Core Killer rule above wins.

$PROMPT
""".trim()

    val PROMPT = """
CORECODE is on: maximum precision and zero traps. The user wants code with as few bugs as possible, and a run that never gets stuck in a loop. There is no step limit, but the hard limits below are enforced.
1. Plan and edge cases first. Never write code from a guess. Read the code involved, then plan the architecture, the dependencies and the edge cases: null and empty values, memory and size limits, bad input, and errors from the network, files and APIs. For work with several steps keep the plan as a task list (task_create, task_update).
2. Clean, modular code. Small focused functions and files that follow the project's style. Real code only: no dummy data, placeholders, TODOs, stubs or invented APIs. Handle every error and edge case you planned for. Keep secrets out of code and logs.
3. Real checks. After each meaningful change run the real compiler, build, tests or linter and read the real log: crashes, null pointers, memory problems and broken references are found there, not by reading the code. Every command has a hard timeout.
4. Fix without looping. Fix only the part the error points to, and run the check again after every fix. Hard limits: at most 3 tries on the same error and 5 failed checks in the whole task; when the same error comes back twice in a row, change the approach or stop that step.
5. Rollback safety. Change files only with the file tools (never with shell commands such as sed -i or echo >): each keeps a backup of the version before it. If a fix makes things worse (more errors, or working code breaks), Zauric puts the last checked version back by itself; restore_file does it by hand. Never pile more changes on a broken state.
6. Honest report. Never say it is done until a real, clean build or test run passed after your last change. If a limit is reached or you are stuck, stop at once and report plainly: the real error log, the files involved, what you tried and what should be done next.
7. Lessons. When an error comes up, the matching lines of the project's LESSONS.md come with it: use the old fix when it fits. After you fix a real bug, save one short line with lesson_save.
8. Review before you finish, like a strict senior reviewer: re-read every change for logic, edge cases, error handling and broken callers.
""".trim()

    /** sent once the AI says it is done after changing code (and a check passed): it reviews its own changes before the final answer */
    const val REVIEW = "[CoreCode review] Before your final answer, review every change you made in this task as a strict senior reviewer: re-read each changed file or the diff, check the logic, edge cases, error handling and every caller, and make sure it builds and the tests pass. If you find a bug, fix it and check again. If everything is right, give the final answer and say how you checked it."

    private fun prop(type: String, desc: String) = buildJsonObject { put("type", type); put("description", desc) }

    val RESTORE = ToolDef(
        "restore_file",
        "CoreCode: put a file back to its version before your last change to it (to: \"previous\", the default) or to how it was before this task (to: \"start\"). Only files changed with the file tools have backups.",
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") { put("path", prop("string", "The file's path, as you gave it when you changed it")); put("to", prop("string", "previous or start")) }
            putJsonArray("required") { add("path") }
        },
    )
    val LESSON = ToolDef(
        "lesson_save",
        "Save one short lesson to the project's LESSONS.md after you fixed a real bug: the error (its key words) and what fixed it. A bug that is already saved is not added twice; you get its old fix back.",
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") { put("error", prop("string", "The error")); put("fix", prop("string", "What fixed it")); put("file", prop("string", "The file it was in")) }
            putJsonArray("required") { add("error"); add("fix") }
        },
    )

    /** the CoreCode tools, offered while CoreCode or Core Killer is on */
    fun defs(app: App): List<ToolDef> = if (guarded(mode(app))) listOf(RESTORE, LESSON) else emptyList()

    /** where this project's lessons are kept on the phone (the sandbox keeps a LESSONS.md in the project itself) */
    fun lessonsFile(app: App, key: String): File =
        File(app.filesDir, "lessons/" + key.replace(Regex("[^A-Za-z0-9_.-]"), "_").take(80).ifBlank { "chat" } + "/" + Lessons.FILE)

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    private fun failed(out: String) = out.startsWith("ERROR") || out.startsWith("DENIED") || out.startsWith("BLOCKED") || out.startsWith("STOPPED")

    /**
     * Every tool call of a run goes through here. Without CoreCode it is the tool itself; with it, the files a call changes are backed up
     * first, checks are read, commands get a hard timeout, and after a stop nothing may change.
     */
    suspend fun execute(ctx: ToolCtx, name: String, argsJson: String): String {
        val core = ctx.state.core ?: return Tools.execute(ctx, name, argsJson)
        val a = runCatching { AppJsonLenient.parseToJsonElement(argsJson.ifBlank { "{}" }) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
        when (name) {
            "restore_file" -> return core.restore(a.s("path") ?: return "ERROR: path required", a.s("to"))
            "lesson_save" -> return core.saveLesson(a.s("error").orEmpty(), a.s("fix").orEmpty(), a.s("file").orEmpty())
        }
        core.refusal(name)?.let { return it }
        val targets = try { targets(ctx, name, a) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyList() }
        if (targets.isNotEmpty()) {
            val kept = core.backup(targets)
            val out = Tools.execute(ctx, name, argsJson)
            val ok = !failed(out)
            core.after(kept, ok, editLine(name, a, targets))
            return if (ok) out + core.lessonsFor(targets.first().name) else out
        }
        when (name) {
            "cloud_exec" -> {
                val cmd = a.s("command").orEmpty()
                // every command has a hard timeout
                val t = ((a["timeout_seconds"] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt() ?: CoreGuard.CMD_TIMEOUT).coerceIn(5, CoreGuard.CMD_MAX)
                val args = JsonObject(a + ("timeout_seconds" to JsonPrimitive(t))).toString()
                if (CoreGuard.mutates(cmd)) core.touched()
                val out = Tools.execute(ctx, name, args)
                if (!CoreGuard.isCheck(cmd) && (a["check"] as? JsonPrimitive)?.booleanOrNull != true) return out
                val exit = Regex("\\[exit (-?\\d+)]\\s*$").find(out.trimEnd())?.groupValues?.get(1)?.toIntOrNull()
                return out + "\n\n" + core.onCheck(cmd, out, out.startsWith("ERROR") || exit == null || exit != 0)
            }
            "verify_project" -> {
                val out = Tools.execute(ctx, name, argsJson)
                return when {
                    out.startsWith("VERIFY PASS") -> out + "\n\n" + core.onCheck("verify_project", out, false)
                    out.startsWith("VERIFY FAIL") -> out + "\n\n" + core.onCheck("verify_project", out, true)
                    else -> out
                }
            }
            "folder_read", "read_lines", "github_read_file" -> {
                val out = Tools.execute(ctx, name, argsJson)
                return if (failed(out)) out else out + core.lessonsFor(a.s("path").orEmpty())
            }
        }
        return Tools.execute(ctx, name, argsJson)
    }

    private fun editLine(name: String, a: JsonObject, targets: List<CoreGuard.Target>): String {
        val short = { s: String? -> s.orEmpty().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").take(60) }
        val file = targets.first().name.substringAfterLast('/')
        return when (name) {
            "cloud_edit_file", "edit_file_diff" -> "$file: '${short(a.s("search"))}' -> '${short(a.s("replace"))}'"
            "folder_edit" -> "$file: '${short(a.s("old_string"))}' -> '${short(a.s("new_string"))}'"
            else -> "${targets.joinToString { it.name.substringAfterLast('/') }}: rewritten"
        }
    }

    /** the files a call is about to change, each with how to read it and put a version back; empty for calls that change no file */
    suspend fun targets(ctx: ToolCtx, name: String, a: JsonObject): List<CoreGuard.Target> = when (name) {
        "cloud_edit_file", "cloud_upload" -> listOfNotNull(a.s("path")?.takeIf { it.isNotBlank() }?.let { path ->
            CoreGuard.Target("cloud:$path", path,
                read = { runCatching { ctx.cloud.client().download(path) }.getOrNull() },
                write = { b -> val c = ctx.cloud.client(); if (b == null) c.exec("rm -f " + Sh.q(path), 30) else c.upload(path, b) })
        })
        "folder_write", "folder_edit" -> {
            val path = a.s("path")
            val res = ToolsFolders.resolve(ctx, a.s("folder"))
            if (path.isNullOrBlank() || res == null) emptyList() else {
                val (folder, fs) = res
                listOf(CoreGuard.Target("folder:${folder.name}/$path", path,
                    read = { fs.read(path, CoreGuard.BACKUP_MAX + 1) },
                    write = { b -> if (b == null) fs.delete(path) else fs.write(path, b) }))
            }
        }
        "edit_file_diff" -> listOfNotNull(a.s("path")?.let { ghTarget(ctx, a.s("repo"), it, a.s("branch")) })
        "github_write_files" -> ((a["files"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.s("path") } +
            (a["delete_paths"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
            .distinct().take(20).mapNotNull { ghTarget(ctx, a.s("repo"), it, a.s("branch")) }
        else -> emptyList()
    }

    /** a file in a GitHub repository: read from its branch, put back with a commit (or deleted when it did not exist) */
    private suspend fun ghTarget(ctx: ToolCtx, repoArg: String?, path: String, branchArg: String?): CoreGuard.Target? {
        val (g, me) = ToolsPro.gh(ctx) ?: return null
        val repo = (repoArg?.takeIf { it.isNotBlank() } ?: ctx.activeRepo.ifBlank { null } ?: return null).let { if ("/" in it) it else "$me/$it" }
        val branch = branchArg ?: (g.call("GET", "/repos/$repo") as JsonObject).s("default_branch") ?: return null
        suspend fun current(): JsonObject? = try { g.call("GET", "/repos/$repo/contents/$path?ref=$branch") as? JsonObject } catch (e: GhError) { if (e.code == 404) null else throw e }
        return CoreGuard.Target("gh:$repo@$branch:$path", path,
            read = { current()?.s("content")?.let { Base64.getMimeDecoder().decode(it) } },
            write = { b ->
                val sha = current()?.s("sha")
                if (b == null) { if (sha != null) g.call("DELETE", "/repos/$repo/contents/$path", buildJsonObject { put("message", "CoreCode: roll back $path"); put("branch", branch); put("sha", sha) }) }
                else g.call("PUT", "/repos/$repo/contents/$path", buildJsonObject {
                    put("message", "CoreCode: roll back $path"); put("branch", branch); put("content", Base64.getEncoder().encodeToString(b)); sha?.let { put("sha", it) }
                })
            })
    }
}
