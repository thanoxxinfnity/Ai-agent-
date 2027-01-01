package com.aura.agent.agent

import kotlinx.serialization.json.*

/**
 * Asking the user. Zauric decides and works by itself; a question is only for what nobody else can answer, and it comes as a card with
 * answers to tap (ask_user). An answer that stops in the middle of work with a menu ("A) ... B) ... which one?") is not a question of
 * that kind: the AI is told to take its own best option and finish. The sandbox does the same (exec_server.py), both checked with ask_menu.json.
 */
object Ask {
    const val TOOL = "ask_user"
    val WHY = listOf("pay", "delete", "publish", "login", "personal", "goal")
    /** how often one run is sent on by itself after offering a menu */
    const val MAX_PICKS = 2

    data class Option(val label: String, val best: Boolean = false)
    data class Question(val text: String, val options: List<Option>)
    /** a menu at the end of an answer: what stands before it, the options, and whether it is a choice the AI could make itself */
    data class Menu(val before: String, val options: List<Option>, val own: Boolean)

    val def = com.aura.agent.net.ToolDef(
        TOOL,
        "Ask the user one question as a card with 2 to 4 answers to tap, and end your turn. Only for what you cannot decide or find out yourself; why says which: pay (it costs money), delete (their data would be lost), publish (it goes public and they did not ask for that), login (a sign-in or key only they have), personal (a fact or taste only they know, with no sensible default), goal (the request can mean very different things). Never for how to do the work, which source or library to take, what to do first, or whether to go on: choose the best yourself, do it and say what you chose.",
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("question") { put("type", "string"); put("description", "The one question, short, in the user's language") }
                putJsonObject("options") { put("type", "array"); put("description", "2 to 4 short answers; put the one you recommend first"); putJsonObject("items") { put("type", "string") } }
                putJsonObject("why") { put("type", "string"); putJsonArray("enum") { WHY.forEach { add(it) } } }
            }
            putJsonArray("required") { add("question"); add("options"); add("why") }
        },
    )

    const val SHOWN = "The user sees the question as a card. End your turn now, without repeating it."

    fun run(a: JsonObject): String = when {
        (a["why"] as? JsonPrimitive)?.contentOrNull !in WHY -> "ERROR: this is yours to decide. Choose the best option yourself, go on, and say in the end what you chose. Ask only with why = ${WHY.joinToString(", ")}."
        parse(a.toString()) == null -> "ERROR: question and 2 to 4 options required."
        else -> SHOWN
    }

    fun parse(argsJson: String?): Question? {
        val o = runCatching { com.aura.agent.net.AppJsonLenient.parseToJsonElement(argsJson.orEmpty()) as? JsonObject }.getOrNull() ?: return null
        val q = (o["question"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty().take(500)
        val opts = (o["options"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.take(240)?.ifBlank { null } }.distinct().take(4)
        return if (q.isBlank() || opts.size < 2) null else Question(q, opts.map { Option(it, best.containsMatchIn(it)) })
    }

    // the twins of these patterns are in exec_server.py
    private val item = Regex("^\\s*(?:[-*•]\\s+)?[*_]{0,2}(?:(?:option|vikalp|विकल्प)\\s+([a-e1-5])\\s*[).:\\-–]|\\(?([a-e])[).:])[*_]{0,2}\\s*(\\S.*)$", RegexOption.IGNORE_CASE)
    private val best = Regex("recommend|suggest|suj+ha+[vw]|सुझाव|मेरी सलाह|meri salah", RegexOption.IGNORE_CASE)
    private val choose = Regex("[?？]|\\b(?:choose|pick|decide|which|prefer|tell me|let me know|reply with|tay kar\\w*|bata\\w*|chun\\w*|kaun\\s?sa|bol\\w*)\\b|तय|बता|चुन|कौन", RegexOption.IGNORE_CASE)
    private val theirs = Regex("\\b(?:delete|erase|wipe|drop|overwrite|force|push|pay|buy|purchase|paid|subscri\\w*|refund|credits?|password|otp|log\\s?in|sign\\s?in|api key|token|paisa|paise|mita\\w*|hata\\w*)\\b|[₹$€]\\s?\\d|पैसे|हटा|मिटा|डिलीट|पासवर्ड", RegexOption.IGNORE_CASE)

    fun menu(text: String): Menu? {
        val lines = text.trimEnd().split("\n")
        if (lines.count { it.trimStart().startsWith("```") } % 2 != 0) return null
        val found = ArrayList<Triple<Int, Int, String>>()   // line, 0 for A or 1, text
        lines.forEachIndexed { i, l -> item.find(l)?.let { m -> val k = m.groupValues[1].ifEmpty { m.groupValues[2] }.lowercase()[0]; found += Triple(i, if (k.isDigit()) k - '1' else k - 'a', m.groupValues[3]) } }
        val start = found.indexOfLast { it.second == 0 }
        if (start < 0 || found.count { it.second == 0 } != 1) return null   // several menus are a quiz or a document, not one question
        val run = found.drop(start)
        if (run.size !in 2..5 || run.withIndex().any { (n, f) -> f.second != n }) return null
        val opts = ArrayList<String>(); var tail = ""
        run.forEachIndexed { n, f ->
            val until = run.getOrNull(n + 1)?.first ?: lines.size
            val own = ArrayList<String>().apply { add(f.third) }; var j = f.first + 1
            while (j < until && lines[j].isNotBlank()) own += lines[j++]
            val rest = lines.subList(j, until).joinToString("\n").trim()
            if (n < run.size - 1 && rest.isNotEmpty()) return null   // paragraphs between the points: sections of a text
            if (n == run.size - 1) tail = rest
            opts += own.joinToString(" ") { it.trim() }.replace(Regex("[*_`]{2,}|`"), "").trim()
        }
        if (tail.length > 300 || opts.any { it.length > 420 }) return null
        val before = lines.take(run[0].first).joinToString("\n").trimEnd()
        val asks = before.split(Regex("\n\\s*\n")).last() + "\n" + tail
        if (!choose.containsMatchIn(asks) && opts.none { best.containsMatchIn(it) }) return null
        val own = !theirs.containsMatchIn(opts.joinToString("\n") + "\n" + asks)
        return Menu((before + if (tail.isEmpty()) "" else "\n\n" + tail).trim(), opts.map { Option(it, best.containsMatchIn(it)) }, own)
    }

    const val GO = "[auto-continue, not written by the user] You stopped to let the user choose, but this choice is yours. Take the option you recommend, or the one that gives the best result, do it now, and then do everything that is left until the whole job is finished and checked. When one way is blocked, find another one yourself. Say in the end what you chose. Only if it needs money, deletes their data, publishes something they did not ask to publish, or needs a login or fact only they have, call ask_user instead. You had offered:\n"

    fun goOn(m: Menu): String = GO + m.options.withIndex().joinToString("\n") { (i, o) -> "${'A' + i}) ${o.label}" }
}
