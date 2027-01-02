package com.aura.agent.net

import com.aura.agent.data.Provider

/**
 * Smart routing for Auto mode: heavy work (code, games, debugging, reasoning, long or multi-step requests) goes to the strongest model the user
 * has and, when that one is busy, to the next strongest; chat and small questions go to a good light one. Strength is read from the model id (opus, pro, gpt-5, r1, 70b, ...), so it works with any
 * provider without a lookup table that ages. Only used when the user switched Auto mode on; a chosen model is never replaced.
 */
object IntentRouter {
    enum class Intent { HEAVY, LIGHT, NORMAL }

    private val heavyWords = Regex(
        "\\b(code|coding|bug|debug|fix|error|exception|stack ?trace|crash|build|compile|refactor|implement|algorithm|architecture|optimi[sz]e|" +
            "prove|derive|analy[sz]e|reason|step by step|plan|design|deploy|migrate|kotlin|python|javascript|typescript|java|rust|golang|sql|regex|api|app|website|" +
            "game|godot|unity|unreal|blender|3d|animation|apk|script|program|software|server|database|html|css|react|flutter|android|" +
            "bana ?(?:o|do|na|ke|kar|de)|banado|banwa\\w*|likho code|th?eek kar\\w*|sudhar\\w*|fix kar\\w*)\\b|(?<!\\p{L})(?:कोड|कोडिंग|गेम|ऐप|वेबसाइट|बनाओ|बनाना|बना|ठीक कर|फिक्स|एरर|एनिमेशन)", RegexOption.IGNORE_CASE)
    private val smallTalk = Regex("^\\W*(?:hi+|hello|hey+|namaste|ram ram|jai \\w+( \\w+)?|thanks?( you)?|thank ?u|shukriya|dhanyavaad|ok(ay)?|accha|achha|haha\\w*|good (morning|night|evening)|bye|नमस्ते|धन्यवाद|शुक्रिया|अच्छा)\\b.{0,30}$|" +
        "(?:how are you|ka?ise ho|kya hal|kya kar rahe|कैसे हो|क्या हाल)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val heavyProfiles = Regex("^\\s*(/(code|fix|deep|plan|research)\\b|\\[Profile: (Code|Fix|Deep|Plan|Research)\\])", RegexOption.IGNORE_CASE)

    fun classify(text: String): Intent {
        val t = text.trim()
        if (t.isEmpty()) return Intent.NORMAL
        if (heavyProfiles.containsMatchIn(t) || "```" in t || t.length > 600) return Intent.HEAVY
        val hits = heavyWords.findAll(t).count()
        if (hits >= 2 || (hits == 1 && t.length > 120)) return Intent.HEAVY
        if (t.length < 80 && hits == 0) return Intent.LIGHT
        return Intent.NORMAL
    }

    /**
     * The same with the chat before it, newest message first: "ab isko aur accha karo" in the middle of building a game is work on that
     * game, not small talk. [hard]: the user put the AI in one of its deepest modes. A greeting stays a greeting.
     */
    fun classify(text: String, before: List<String>, hard: Boolean = false): Intent {
        val own = classify(text)
        if (own == Intent.HEAVY || smallTalk.containsMatchIn(text.trim())) return own
        return if (hard || before.take(3).any { classify(it) == Intent.HEAVY }) Intent.HEAVY else own
    }

    // matched against whole parts of the id ("gemini-2.5-pro" has "pro", not "mini" from "gemini")
    private val strong = mapOf(
        "opus" to 10, "fable" to 10, "o3" to 9, "o1" to 8, "r1" to 8, "reasoning" to 8, "reasoner" to 8, "thinking" to 8, "405b" to 8, "480b" to 8, "235b" to 7, "sonnet" to 8,
        "ultra" to 9, "pro" to 7, "k2" to 7, "v3" to 6, "70b" to 6, "72b" to 6, "large" to 6, "coder" to 6, "max" to 5, "qwen3" to 5,
    )
    private val fast = mapOf("nano" to 9, "lite" to 8, "flash" to 7, "haiku" to 7, "mini" to 7, "small" to 7, "instant" to 8, "tiny" to 9, "8b" to 7, "7b" to 7, "3b" to 8, "1b" to 9, "turbo" to 4)

    /** How strong a model looks from its id (higher = stronger); a "fast" marker lowers it. */
    fun strength(model: String): Int {
        val m = model.lowercase()
        val parts = m.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.toSet()
        val gpt = Regex("gpt-?(\\d+)").find(m)?.groupValues?.get(1)?.toIntOrNull()?.let { if (it >= 5) 9 else 6 }
        val up = (parts.mapNotNull { strong[it] } + listOfNotNull(gpt)).maxOrNull() ?: 4
        val down = parts.mapNotNull { fast[it] }.maxOrNull() ?: 0
        return up * 2 - down
    }

    /** A small, quick and usually cheap model that can still use tools (flash, mini, haiku, lite...), not one of the very small ones. */
    fun isQuick(model: String): Boolean {
        val parts = model.lowercase().split(Regex("[^a-z0-9]+")).toSet()
        return parts.any { it in quickMarks } && parts.none { it in tinyMarks }
    }
    private val quickMarks = setOf("nano", "lite", "flash", "haiku", "mini", "small", "instant", "turbo", "fast", "air", "8b", "9b", "14b")
    private val tinyMarks = setOf("tiny", "1b", "2b", "3b", "4b")

    /** How quick a model looks (higher = quicker). */
    fun speed(model: String): Int = -strength(model)

    private val version = Regex("(?<![0-9.])(\\d{1,2})(?:[.-](\\d{1,2}))?(?![0-9b.])")
    private fun tail(model: String) = model.substringAfterLast('/').substringBefore(':').lowercase()
    private fun family(model: String) = tail(model).takeWhile { it.isLetter() }
    private fun version(model: String): Double? = version.find(tail(model))?.let { m -> m.groupValues[1].toDouble() + (m.groupValues[2].toIntOrNull()?.let { if (it < 10) it / 10.0 else 0.0 } ?: 0.0) }
    private val weakMarks = setOf("nano", "lite", "tiny", "instant", "1b", "2b", "3b", "4b", "7b", "8b", "9b")

    /** one of the very small models: the last choice for anything but small talk */
    fun isWeak(model: String): Boolean = tail(model).split(Regex("[^a-z0-9]+")).any { it in weakMarks }

    /**
     * Orders the user's own models better than [strength] alone: a model that is generations behind the newest of its family the user has
     * ([all]) loses points, so 3.8 flash comes before 2.5 flash, and a new name without any mark counts as a full model.
     */
    fun rating(model: String, all: Collection<String>): Double {
        val parts = tail(model).split(Regex("[^a-z0-9]+")).toSet()
        val up = strong.filterKeys { it in parts }.values.maxOrNull() ?: 5
        val gpt = if ((Regex("gpt-?(\\d+)").find(tail(model))?.groupValues?.get(1)?.toIntOrNull() ?: 0) >= 5) 9 else 0
        val down = when { isWeak(model) -> 9; parts.any { it in setOf("mini", "small") } -> 6; parts.any { it in setOf("flash", "haiku") } -> 4; "turbo" in parts -> 2; else -> 0 }
        val mine = version(model); val fam = family(model)
        val newest = all.filter { family(it) == fam }.mapNotNull { version(it) }.maxOrNull()
        val behind = if (mine == null || newest == null) 0.0 else newest - mine + ((newest - mine - 0.5) * 7).coerceIn(0.0, 10.0)
        return maxOf(up, gpt) * 2 + (if ("fable" in parts) 1 else 0) - down - behind
    }

    /**
     * The Auto mode queue for this request, over every model the user has: up to three of each provider, because a limit often counts for
     * one model only. Heavy work: strongest first, the very small ones last. Chat: a good quick model first, the strongest ones last.
     * In between: the current choice first, then the good quick ones.
     */
    fun route(cands: List<Pair<Provider, String>>, pool: Map<Provider, List<String>>, intent: Intent): List<Pair<Provider, String>> {
        val every = cands.flatMap { (p, m) -> (listOf(m) + pool[p].orEmpty()).filter { it.isNotBlank() }.distinct().map { p to it } }.distinctBy { it.first.id to it.second }
        if (every.size <= 1) return every
        val names = every.map { it.second }; val points = names.distinct().associateWith { rating(it, names) }
        fun group(m: String): Int = when (intent) {
            Intent.HEAVY -> if (isWeak(m)) 1 else 0
            Intent.LIGHT -> when { isWeak(m) -> 2; isQuick(m) -> 0; points.getValue(m) < 14 -> 1; else -> 3 }
            Intent.NORMAL -> when { isWeak(m) -> 3; isQuick(m) -> 0; points.getValue(m) < 14 -> 1; else -> 2 }
        }
        val order = compareBy<Pair<Provider, String>>({ group(it.second) }, { -points.getValue(it.second) })
        val sorted = every.sortedWith(order).groupBy { it.first.id }.values.flatMap { it.take(3) }.sortedWith(order)
        return if (intent == Intent.NORMAL) (listOf(cands.first()) + sorted).distinctBy { it.first.id to it.second } else sorted
    }

    /** the same provider's other models, the one most like [model] first: a strong one is followed by a strong one, never by the smallest in the list */
    fun nearest(model: String, others: List<String>): List<String> {
        val all = others + model; val me = rating(model, all)
        return others.sortedBy { o -> kotlin.math.abs(rating(o, all) - me) + if (isWeak(o) && !isWeak(model)) 50 else 0 }
    }
}
