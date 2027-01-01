package com.aura.agent.agent

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * The CoreCode brakes for one run on this phone (the sandbox has the same in exec_server.py). Every file a tool is about to change is
 * read first and kept as a backup version; every build, compile, lint or test run ("a check") is read from its real log. Hard brakes
 * stop every loop: at most [maxSame] tries on one error and [maxFails] failed checks in a whole run; the same error twice in a row
 * means the approach must change. A change that makes the checks worse (working code breaks, or more errors) is rolled back to the
 * last checked version at once. Once a limit is reached nothing more may change and the AI must give an honest report; if it keeps
 * calling tools the run ends with a report made from the facts.
 */
class CoreGuard(
    private val lessons: File?, val maxSame: Int = SAME, val maxFails: Int = FAILS,
    /**
     * Core Killer's 2-strike rule (0 = off): when one error fails this many times, every file changed since the last good version
     * (the last check that passed, or the start of the run) is put back and the AI must build new logic from the root cause.
     */
    val strike: Int = 0,
    /** the name the notes are signed with */
    val name: String = "CoreCode",
) {
    /** a file a tool is about to change: how to read its current version and how to put a version back (null = remove it) */
    class Target(val key: String, val name: String, val read: suspend () -> ByteArray?, val write: suspend (ByteArray?) -> Unit)

    /** one kept version: [bytes] null with [existed] false means the file did not exist; [existed] with null bytes means it was too big */
    class Version(val target: Target, val existed: Boolean, val bytes: ByteArray?)

    private class Check(val ok: Boolean, val errors: Int, val fp: String, val first: String, val log: String)
    private class Tried(val error: String, val files: List<String>, val rolledBack: Boolean)

    private val mutex = Mutex()
    private val stacks = LinkedHashMap<String, MutableList<Version>>()
    private var since = LinkedHashMap<String, Version>()
    /** each file's version at the last good point (the last passing check, or the start of the run): what a strike rolls back to */
    private var good = LinkedHashMap<String, Version>()
    private val changed = ArrayList<String>()
    private var last: Check? = null
    private val per = HashMap<String, Int>()
    private val tried = ArrayList<Tried>()
    private val edits = ArrayList<String>()
    private val lessonsShown = HashSet<String>()
    private var failLog = ""
    private var reruns = 0
    private var dirty = false
    /** changes so far; a second "not checked yet" note only comes after new changes (an honest "not verified" is an answer) */
    private var changeN = 0
    private var nudgedAt = -1

    @Volatile var fails = 0; private set
    @Volatile var same = 0; private set
    @Volatile var stopped: String? = null; private set
    @Volatile var refused = 0; private set
    @Volatile var nudges = 0; private set
    @Volatile var checks = 0; private set
    @Volatile var passedLast = false; private set
    @Volatile var rollbacks = 0; private set

    fun changedFiles(): List<String> = synchronized(changed) { changed.toList() }

    private suspend fun keep(t: Target): Version {
        val b = try { t.read() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        return when {
            b == null -> Version(t, false, null)
            b.size > BACKUP_MAX -> Version(t, true, null)
            else -> Version(t, true, b)
        }
    }

    /** what [put] could not do, or null */
    private suspend fun put(v: Version): String? {
        if (v.existed && v.bytes == null) return "${v.target.name} is too big for a backup copy (over ${BACKUP_MAX shr 20} MB); it can't be put back"
        return try { v.target.write(v.bytes); null } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { "${v.target.name} could not be put back: ${e.message}" }
    }

    /** Before a change: the current version of each target is kept. Returns what was kept, to [forget] if the change failed. */
    suspend fun backup(targets: List<Target>): List<Pair<Version, Boolean>> {
        val out = ArrayList<Pair<Version, Boolean>>()
        for (t in targets) {
            val v = keep(t)
            mutex.withLock {
                val st = stacks.getOrPut(t.key) { ArrayList() }
                st += v
                if (st.size > VERSIONS) st.removeAt(1)   // the version from before the run always stays
                val first = t.key !in since
                if (first) since[t.key] = v
                if (t.key !in good) good[t.key] = v
                out += v to first
            }
        }
        return out
    }

    /** After a change: a failed one changed nothing, so its backups go; a done one is counted. */
    suspend fun after(kept: List<Pair<Version, Boolean>>, ok: Boolean, edit: String) = mutex.withLock {
        if (!ok) {
            for ((v, first) in kept) {
                stacks[v.target.key]?.let { st -> if (st.lastOrNull() === v) st.removeAt(st.size - 1); if (st.isEmpty()) stacks.remove(v.target.key) }
                if (first && since[v.target.key] === v) since.remove(v.target.key)
                if (good[v.target.key] === v) good.remove(v.target.key)
            }
            return@withLock
        }
        synchronized(changed) { for ((v, _) in kept) if (v.target.name !in changed) changed += v.target.name }
        dirty = true; passedLast = false; changeN++
        edits += edit; while (edits.size > 6) edits.removeAt(0)
    }

    /** a shell command that changes files: what it changed has no backup, but the next check counts as a try */
    suspend fun touched() = mutex.withLock { dirty = true; passedLast = false; changeN++ }

    /** restore_file: back to the version before the last change ("previous") or before this run ("start") */
    suspend fun restore(path: String, to: String?): String = mutex.withLock {
        val key = stacks.keys.filter { stacks[it]?.isNotEmpty() == true }
            .firstOrNull { it == path || it.endsWith(":$path") || it.endsWith("/$path") || stacks[it]?.firstOrNull()?.target?.name == path }
            ?: return@withLock "ERROR: there is no backup of $path in this run (only files changed with the file tools have one)."
        val st = stacks[key]!!
        val start = to?.lowercase() in setOf("start", "first", "original")
        val v = if (start) st.first() else st.last()
        put(v)?.let { return@withLock "ERROR: $it" }
        if (start) while (st.size > 1) st.removeAt(st.size - 1) else if (st.size > 1) st.removeAt(st.size - 1)
        dirty = true; passedLast = false; changeN++
        "Restored $path to " + (if (start) "how it was before this run" else "its version before the last change") + "." +
            (if (!v.existed) " (It did not exist then, so it was removed.)" else "")
    }

    /** every file with a backup in this run, to read how it is now (the Company keeps a failed ticket's versions apart) */
    suspend fun backedUp(): List<Target> = mutex.withLock { stacks.values.mapNotNull { it.firstOrNull()?.target } }

    /**
     * Every file changed with the file tools goes back to how it was before this run (a file that did not exist is removed): the
     * Company does this for a ticket that failed or was stopped. Returns what could not be put back.
     */
    suspend fun restoreAll(): List<String> = mutex.withLock {
        val bad = ArrayList<String>()
        for (st in stacks.values) st.firstOrNull()?.let { v -> put(v)?.let { bad += it } }
        stacks.clear(); since = LinkedHashMap(); good = LinkedHashMap(); dirty = false; passedLast = false
        bad
    }

    private suspend fun rollback(): Pair<List<String>, List<String>> {
        val ok = ArrayList<String>(); val bad = ArrayList<String>()
        for (v in since.values) put(v)?.let { bad += it } ?: run { ok += v.target.name }
        since = LinkedHashMap(); rollbacks++
        return ok to bad
    }

    /** Reads one check's real log and returns the note added to its output. */
    suspend fun onCheck(cmd: String, out: String, failed: Boolean): String = mutex.withLock {
        checks++
        if (!failed) {
            val fixed = last?.takeIf { !it.ok }
            val ed = edits.toList(); edits.clear()
            last = Check(true, 0, "", "", "")
            since = LinkedHashMap(); good = LinkedHashMap(); dirty = false; same = 0; reruns = 0; passedLast = true
            var note = "[$name] Check passed. This is now the last good version: if a later change breaks it, the files go back to it."
            val lf = lessons
            if (fixed != null && ed.isNotEmpty() && lf != null) {
                val added = runCatching { Lessons.add(lf, fixed.first, ed.joinToString("; "), ed.first().substringBefore(':').substringBefore(',').trim(), "auto").first }.getOrDefault(false)
                if (added) note += " Saved what fixed \"${fixed.first.take(80)}\" to LESSONS.md."
            }
            return@withLock note
        }
        val timedOut = "timed out" in out.lowercase() && cmd.isNotBlank()
        var lines = errorLines(out)
        if (lines.isEmpty()) lines = listOf(if (timedOut) "timed out: " + cmd.take(120) else out.lines().lastOrNull { it.isNotBlank() && !it.startsWith("[exit ") }?.trim()?.take(300) ?: "it failed with no message")
        val errors = lines.map(::norm).toSet().size.coerceAtLeast(1)
        val fp = norm(lines.first())
        val first = lines.first().take(220)
        val log = out.takeLast(1500)
        passedLast = false
        val prev = last
        if (!dirty && prev != null && !prev.ok && prev.fp == fp) {
            reruns++
            if (reruns < RERUNS) return@withLock "[$name] Same failure as the last check, and nothing changed since, so this run does not count as a try. First error: $first. Fix the part it points to before you run the check again."
        }
        reruns = 0
        val worse = prev != null && since.isNotEmpty() && (prev.ok || errors > prev.errors)
        fails++
        per[fp] = (per[fp] ?: 0) + 1
        same = if (prev != null && !prev.ok && prev.fp == fp) same + 1 else 1
        val touched = since.values.map { it.target.name }
        edits.clear()
        tried += Tried(first, touched.take(8), worse)
        failLog = log
        val notes = ArrayList<String>()
        if (worse) {
            val why = if (prev!!.ok) "it passed before and now fails" else "errors went from ${prev.errors} to $errors"
            val (ok, bad) = rollback()
            dirty = true
            notes += "[$name] Rolled back: your last changes made it worse ($why). These files are back to the last checked version: ${ok.joinToString().ifBlank { "(none)" }}." +
                (if (bad.isNotEmpty()) " Not restored: " + bad.joinToString("; ") + "." else "") + " Do not make that change again; find a different fix."
        } else {
            last = Check(false, errors, fp, first, log)
            since = LinkedHashMap(); dirty = false
            notes += "[$name] Check failed ($errors error line${if (errors == 1) "" else "s"}). First error: $first\nFix only the part this error points to, then run the check again."
        }
        if ((per[fp] ?: 0) >= maxSame) stopped = "the same error failed ${per[fp]} times (the limit for one error)"
        else if (fails >= maxFails) stopped = "$fails checks failed in this run (the limit)"
        // 2-strike rule: the same error twice means the approach is wrong, so the files go back to the last good version
        if (stopped == null && strike > 0 && per[fp] == strike && good.isNotEmpty()) {
            val ok = ArrayList<String>(); val bad = ArrayList<String>()
            for (v in good.values) put(v)?.let { bad += it } ?: run { ok += v.target.name }
            good = LinkedHashMap(); since = LinkedHashMap(); dirty = true; rollbacks++
            notes += "[$name] 2-strike rule: this error failed $strike times, so every file changed since the last good version is back to it: " +
                "${ok.joinToString().ifBlank { "(none)" }}." + (if (bad.isNotEmpty()) " Not restored: " + bad.joinToString("; ") + "." else "") +
                " Stop patching the failed fix. Go back to the root cause: break the problem into its smallest parts, dry-run the inputs and edge cases, then build new logic."
        }
        val lf = lessons
        val hits = if (stopped == null && lf != null) runCatching { Lessons.find(lf, first, touched) }.getOrDefault(emptyList()) else emptyList()
        if (hits.isNotEmpty()) notes += "Lessons from before that match this error (LESSONS.md; use the old fix if it fits):\n" + hits.joinToString("\n")
        if (stopped != null) notes += stopNote(log)
        else {
            if (same >= STREAK) notes += "The same error came back after your fix ($same times in a row). Do not repeat that approach: change it (another way to do it, a simpler design, a different API) or stop this step and report it."
            notes += "Tries: $fails of $maxFails failed checks in this run; this error ${per[fp]} of $maxSame."
        }
        notes.joinToString("\n")
    }

    private fun stopNote(log: String) = "[$name] STOP: $stopped. Do not change anything more: no more edits, commands or checks. Write your final answer now as an honest " +
        "report: what works and what does not, the real error (below), the files involved, what you tried and what should be done next. Never say the work is done.\n" + facts(log)

    fun facts(log: String = failLog): String {
        val b = ArrayList<String>()
        if (log.isNotBlank()) b += "Real error log (last lines):\n" + log.trim().takeLast(1500)
        val ch = changedFiles()
        if (ch.isNotEmpty()) b += "Files changed: " + ch.take(30).joinToString() + if (ch.size > 30) " and ${ch.size - 30} more" else ""
        if (tried.isNotEmpty()) b += "Tried:\n" + tried.takeLast(8).mapIndexed { i, t ->
            "- check ${i + 1} failed: ${t.error.take(160)}" + (if (t.files.isNotEmpty()) " (after changing ${t.files.joinToString()})" else "") + if (t.rolledBack) " - rolled back" else ""
        }.joinToString("\n")
        return b.joinToString("\n")
    }

    /** the honest report made from the facts, when the AI kept calling tools after the stop */
    fun report(): String = "**Stopped by $name: ${stopped ?: "a limit was reached"}.** The work is not finished and is not verified.\n\n" + facts() +
        "\n\nNext: look at the first error above in the files listed, fix its cause, and run the build or tests again."

    /** a tool call after the stop: refused (reading is still fine) */
    fun refusal(name: String): String? {
        val why = stopped ?: return null
        if (name in READERS) return null
        refused++
        return "STOPPED by ${this.name} ($why): nothing more may change. Write the honest report now as your final answer, without calling tools."
    }

    /** the AI may not finish yet: it changed code and no check passed after that (asked twice at most, again only after new changes) */
    fun endDue(): Boolean = stopped == null && changedFiles().isNotEmpty() && !passedLast && nudges < 2 && nudgedAt != changeN

    /** the self-review comes only after a check passed (or when the project has no checks at all), never over a failed one */
    fun reviewOk(): Boolean = stopped == null && (passedLast || checks == 0)

    fun endNote(): String? {
        if (!endDue()) return null
        nudges++; nudgedAt = changeN
        val l = last
        return if (l != null && !l.ok && !dirty) "[$name] The last check failed and is not fixed: ${l.first}\nDo not say the work is done. Fix it and run the check again, or, if you cannot, give the honest report (the real error, the files, what you tried, what to do next)."
        else "[$name] You changed code but no real build or test passed after your last change. Run the project's real build or tests now (they have a hard timeout), read the real log and fix what fails. If this project truly has no build or tests, say so plainly and call the work not verified; never call it done."
    }

    /** the lessons about a file, the first time this run touches it (1 to 3 lines; empty when there are none) */
    fun lessonsFor(name: String): String {
        val f = lessons ?: return ""
        val base = name.substringAfterLast('/')
        if (base.isBlank() || !synchronized(lessonsShown) { lessonsShown.add(base) }) return ""
        val hits = runCatching { Lessons.find(f, "", listOf(base)) }.getOrDefault(emptyList())
        return if (hits.isEmpty()) "" else "\n\nLessons about $base from before (LESSONS.md):\n" + hits.joinToString("\n")
    }

    fun saveLesson(error: String, fix: String, file: String): String {
        val f = lessons ?: return "ERROR: lessons are not kept here."
        val (added, old) = Lessons.add(f, error, fix, file, "ai")
        return when {
            added -> "Saved to LESSONS.md."
            old != null -> "This bug is already in LESSONS.md, so it was not added again. Its fix: $old"
            else -> "ERROR: give both the error and the fix."
        }
    }

    companion object {
        const val SAME = 3
        const val FAILS = 5
        const val STREAK = 2
        const val CMD_TIMEOUT = 300
        const val CMD_MAX = 900
        const val BACKUP_MAX = 2 shl 20
        const val VERSIONS = 10
        const val RERUNS = 3
        const val AFTER_STOP = 3
        val READERS = setOf("read_lines", "search_code", "find_files", "github_read_file", "github_list_files", "folder_read", "folder_list", "folder_search",
            "web_search", "web_fetch", "use_skill", "find_skills", "task_list", "task_create", "task_update", "restore_file", "lesson_save", "search_memory", "cloud_download")

        private val CHECK = Regex(
            "(gradlew?\\b[^|;&]*\\b(assemble|build|test|check|compile|lint|bundle)\\w*|\\b(npm|yarn|pnpm|bun)\\s+(run\\s+)?(build|test|lint|typecheck|check)\\b" +
                "|\\bnpx\\s+(tsc|jest|vitest|eslint|mocha|playwright\\s+test)\\b|(^|[\\s;&|(])tsc\\b|\\bpytest\\b|\\bpython3?\\s+-m\\s+(pytest|unittest|py_compile|compileall|mypy)\\b" +
                "|\\bmypy\\b|\\bruff\\s+check\\b|\\bflake8\\b|\\bcargo\\s+(build|test|check|clippy)\\b|\\bgo\\s+(build|test|vet)\\b|(^|[\\s;&|(])make\\b|\\bmvn\\b" +
                "|\\bflutter\\s+(build|test|analyze)\\b|\\bdart\\s+(analyze|test)\\b|\\bdotnet\\s+(build|test)\\b|\\bkotlinc\\b|\\bjavac\\b|\\b(gcc|g\\+\\+|clang|clang\\+\\+)\\s" +
                "|\\bcmake\\s+--build\\b|\\bctest\\b|\\bswift\\s+(build|test)\\b|\\bgodot\\b[^|;&]*(--check-only|--export|--quit|--script)|\\bnode\\s+--check\\b" +
                "|\\bphp\\s+-l\\b|\\bdeno\\s+(check|test|lint)\\b|\\bxcodebuild\\b|\\bunity\\b[^|;&]*-batchmode)", RegexOption.IGNORE_CASE)
        private val MUTATES = Regex(
            "\\bsed\\s+(-[a-zA-Z]*\\s+)*-i|\\bperl\\s+-[a-zA-Z]*i|\\btee\\b|(^|[\\s;&|(])(mv|cp|rm|touch|patch|truncate|unzip|install)\\s" +
                "|\\bgit\\s+(apply|checkout|restore|stash|reset|merge|pull|rebase|am|cherry-pick)\\b|\\btar\\s+-?[a-zA-Z]*x|>\\s*[^\\s&|>]")
        private val ERR = Regex(
            "(\\b\\w*error\\b|\\berrors\\b|\\bfailed\\b|\\bfailure\\b|\\w*exception\\b|traceback|\\bfatal\\b|cannot find symbol|unresolved reference|is not defined" +
                "|undefined reference|segmentation fault|core dumped|panicked|out of memory|outofmemory|nullpointer|null pointer|^\\s*e: )", RegexOption.IGNORE_CASE)
        private val NOT_ERR = Regex("\\b(0|no)\\s+(errors?|failures?|failed)\\b|\\b(errors?|failures?|failed):?\\s*0\\b|-error-|error_reporting|on_error|errorlevel", RegexOption.IGNORE_CASE)

        fun isCheck(cmd: String) = CHECK.containsMatchIn(cmd)

        fun mutates(cmd: String) = MUTATES.containsMatchIn(cmd.replace(Regex("\\d*>\\s*/dev/null|\\d*>&\\d|&>\\s*/dev/null"), " "))

        /** the error lines of a check's log, without the noise ("0 errors", the [exit N] line) */
        fun errorLines(out: String): List<String> = out.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("[exit ") && !NOT_ERR.containsMatchIn(it) && ERR.containsMatchIn(it) }.map { it.take(300) }

        /** one error line made comparable: paths cut to the file name, numbers (lines, columns, addresses) and case dropped */
        fun norm(line: String): String = line.replace(Regex("(file://)?(/[^\\s:'\"()]+/)+"), "")
            .replace(Regex("0x[0-9a-fA-F]+|\\d+"), "#").lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").take(160)
    }
}

/**
 * LESSONS.md: what fixed which error, kept small (the sandbox keeps the same file the same way). It is never sent whole: a light word
 * index (cached per file) picks the one to three lines that match the error or the file an agent works on right now. A bug that is
 * already there is not added again: its count goes up and the old fix is given back. Past [MAX] lines, similar old lines are merged and
 * the least used dropped, so the file stays light. One lesson per line:  - err: <error> | file: <file> | fix: <what fixed it> | seen: <n>
 */
object Lessons {
    const val FILE = "LESSONS.md"
    const val MAX = 60
    const val KEEP = 45
    const val HEAD = "# Lessons\nWhat fixed which error in this project, one line each. Zauric keeps it short: it merges similar lines and sends an agent only the lines that match its error or file.\n"

    class Rec(var err: String, var file: String, var fix: String, var n: Int, var by: String) {
        val words: Set<String> get() = words(err)
    }

    private val STOP = ("the and for with from this that not was were are can cannot could did does has have had but its into than then when what which " +
        "while use used using file line error errors failed failure warning").split(" ").toSet()
    private val LINE = Regex("^-\\s*err:\\s*(.*?)\\s*\\|\\s*file:\\s*(.*?)\\s*\\|\\s*fix:\\s*(.*?)\\s*\\|\\s*seen:\\s*(\\d+)\\s*(?:\\|\\s*by:\\s*(\\w+))?\\s*$")
    private val SRC = Regex("([A-Za-z0-9_.-]+\\.(?:kts?|java|py|js|mjs|cjs|ts|tsx|jsx|go|rs|c|cc|cpp|h|hpp|gd|cs|swift|dart|rb|php|gradle|xml|json|toml|ya?ml|html|css|vue|svelte|tscn|tres|shader|glsl))\\b")
    private class Cached(val stamp: Pair<Long, Long>, val head: List<String>, val recs: List<Rec>)
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Cached>()

    /** the words that say what an error is: no file names (the same bug in another file reads the same), no filler words */
    fun words(text: String): Set<String> = Regex("[a-z][a-z0-9_]{2,}").findAll(CoreGuard.norm(SRC.replace(text, " "))).map { it.value }.filter { it !in STOP }.toSet()

    private fun jaccard(a: Set<String>, b: Set<String>): Double = if (a.isEmpty() || b.isEmpty()) 0.0 else (a intersect b).size.toDouble() / (a union b).size

    private val QUOTED = Regex("['\"`]([^'\"`\\s]{1,60})['\"`]")

    /** two errors that name different things in quotes (name 'golf' vs name 'alpha') are not the same bug */
    fun otherNames(a: String, b: String): Boolean {
        val qa = QUOTED.findAll(a).map { it.groupValues[1] }.toSet(); val qb = QUOTED.findAll(b).map { it.groupValues[1] }.toSet()
        return qa.isNotEmpty() && qb.isNotEmpty() && (qa intersect qb).isEmpty()
    }

    private fun copy(r: Rec) = Rec(r.err, r.file, r.fix, r.n, r.by)

    /** (head lines, lessons) of a LESSONS.md, from the cache while the file is unchanged */
    fun read(f: File): Pair<List<String>, List<Rec>> {
        if (!f.isFile) return emptyList<String>() to emptyList()
        val stamp = f.lastModified() to f.length()
        cache[f.path]?.takeIf { it.stamp == stamp }?.let { c -> return c.head to c.recs.map(::copy) }
        val head = ArrayList<String>(); val recs = ArrayList<Rec>()
        for (ln in f.readLines()) {
            val m = LINE.matchEntire(ln.trim())
            if (m != null) recs += Rec(m.groupValues[1].take(200), m.groupValues[2].take(120), m.groupValues[3].take(300), m.groupValues[4].toIntOrNull() ?: 1, m.groupValues[5].ifBlank { "ai" })
            else if (recs.isEmpty()) head += ln   // the user's own lines at the top stay
        }
        cache[f.path] = Cached(stamp, head, recs.map(::copy))
        return head to recs
    }

    private fun clean(s: String, n: Int) = s.replace('|', '/').split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").take(n)

    fun line(r: Rec) = "- err: ${clean(r.err, 200)} | file: ${clean(r.file.ifBlank { "-" }, 120)} | fix: ${clean(r.fix, 300)} | seen: ${r.n}" + if (r.by == "auto") " | by: auto" else ""

    private fun write(f: File, head: List<String>, recs: List<Rec>) {
        f.parentFile?.mkdirs()
        val body = (if (head.any { it.isNotBlank() }) head.joinToString("\n").trimEnd() + "\n\n" else HEAD + "\n") + recs.joinToString("\n") { line(it) } + "\n"
        val tmp = File(f.path + ".tmp")
        tmp.writeText(body)
        if (!tmp.renameTo(f)) { f.writeText(body); tmp.delete() }
        // what was just written is the cache now: two writes within one tick of the file clock (same time, same size) must not read stale lines
        cache[f.path] = Cached(f.lastModified() to f.length(), head.toList(), recs.map(::copy))
    }

    /** similar lines merged (the same kind of error in the same file, or fixed the same way), then only the most used kept */
    fun compact(recs: List<Rec>, keep: Int = KEEP): List<Rec> {
        val out = ArrayList<Rec>()
        for (r in recs.sortedByDescending { it.n }) {
            val o = out.firstOrNull { o ->
                val sameFile = r.file == o.file || r.file in setOf("", "-") || o.file in setOf("", "-")
                jaccard(r.words, o.words) >= 0.6 && !otherNames(r.err, o.err) && (sameFile || jaccard(words(r.fix), words(o.fix)) >= 0.6)
            }
            if (o == null) { out += copy(r); continue }
            o.n += r.n
            if (r.file !in setOf("", "-") && r.file !in o.file.split(", ") && o.file.length < 80) o.file = if (o.file in setOf("", "-")) r.file else o.file + ", " + r.file
        }
        return out.take(keep)
    }

    /** at most [limit] lessons that match this error (or, with no error, these files), best first, as lines ready to show */
    fun find(f: File, error: String = "", files: List<String> = emptyList(), limit: Int = 3): List<String> {
        val recs = read(f).second
        if (recs.isEmpty()) return emptyList()
        val names = files.map { it.substringAfterLast('/') }.filter { it.isNotBlank() }.toSet() + SRC.findAll(error).map { it.groupValues[1] }
        val q = words(error)
        val key = if (error.isNotBlank()) CoreGuard.norm(error) else ""
        var scored = recs.mapNotNull { r ->
            val fileHit = r.file.split(",").map { it.trim() }.any { it in names }
            val score = if (error.isNotBlank()) {
                val exact = key.isNotEmpty() && CoreGuard.norm(r.err) == key
                val overlap = (q intersect r.words).size
                if (!exact && overlap < 2 && !(fileHit && overlap >= 1)) return@mapNotNull null
                (if (exact) 2.0 else 0.0) + jaccard(q, r.words) + if (fileHit) 0.5 else 0.0
            } else if (fileHit) r.n.toDouble() else return@mapNotNull null
            if (error.isNotBlank() && score < 0.3) null else Triple(score, r.n, r)
        }.sortedWith(compareByDescending<Triple<Double, Int, Rec>> { it.first }.thenByDescending { it.second })
        if (error.isNotBlank() && scored.isNotEmpty()) { val best = scored[0].first; scored = scored.filter { it.first >= best * 0.8 } }   // only the close matches
        return scored.take(limit).map { "- ${it.third.err.take(160)} -> fix: ${it.third.fix.take(240)}" }
    }

    /**
     * Saves a lesson unless the same bug is already there: then its count goes up and its old fix is returned (an AI's own words replace
     * an automatic line). Returns (added, the old fix or null).
     */
    @Synchronized
    fun add(f: File, errorIn: String, fixIn: String, fileIn: String = "", by: String = "ai"): Pair<Boolean, String?> {
        // kept short: folders and line:column numbers are dropped from the error, so the same bug reads the same everywhere
        val error = clean(errorIn.replace(Regex("(file://)?(/[^\\s:'\"()]+/)+"), "").replace(Regex("(\\.[A-Za-z]{1,6}):\\d+(:\\d+)?"), "$1"), 200)
        val fix = clean(fixIn, 300)
        if (error.isBlank() || fix.isBlank()) return false to null
        val file = fileIn.trim().substringAfterLast('/').ifBlank { SRC.find(error)?.groupValues?.get(1).orEmpty() }
        val (head, recs0) = read(f)
        val recs = recs0.toMutableList()
        val key = CoreGuard.norm(error); val w = words(error)
        for (r in recs) {
            val rw = r.words
            val near = (jaccard(w, rw) >= 0.7 || (minOf(w.size, rw.size) >= 2 && (rw.containsAll(w) || w.containsAll(rw)))) && !otherNames(error, r.err)
            val sameFix = jaccard(words(fix), words(r.fix)) >= 0.5
            val same = CoreGuard.norm(r.err) == key || (w.size >= 2 && w == rw)   // the same words: the same bug, in whatever file
            if (same || (near && (file.isBlank() || r.file in setOf("", "-") || file in r.file || sameFix))) {
                val old = r.fix
                r.n++
                val have = r.file.split(",").map { it.trim() }.filter { it.isNotEmpty() && it != "-" }
                if (file.isNotBlank() && file !in have && have.size < 3) r.file = (have + file).joinToString(", ")   // the same bug in another file
                if (by == "ai" && r.by == "auto") { r.fix = fix; r.by = "ai" }
                write(f, head, recs)
                return false to old
            }
        }
        recs += Rec(error, file.ifBlank { "-" }, fix, 1, by)
        write(f, head, if (recs.size > MAX) compact(recs) else recs)
        return true to null
    }
}
