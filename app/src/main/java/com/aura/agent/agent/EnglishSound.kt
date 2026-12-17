package com.aura.agent.agent

/**
 * Finds the English word a Hindi-letter word sounds like ("पाथेटिक" -> "pathetic", "इंसटैंटली" -> "instantly"), with a list of common
 * English words that ships inside the app (en_words.txt, most common first; MIT licence in en_words_LICENSE.txt). Both sides are turned
 * into a sound key (the consonants, the way they sound), the words with the same key are the candidates, and the closest spelling wins,
 * the more common word on a tie. Runs on the phone, no network.
 */
object EnglishSound {
    private val consonants = mapOf('क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n", 'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh",
        'ञ' to "n", 'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n", 'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n", 'प' to "p",
        'फ' to "f", 'ब' to "b", 'भ' to "bh", 'म' to "m", 'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v", 'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h", 'ळ' to "l")
    private val withNukta = mapOf('क' to "k", 'ख' to "kh", 'ग' to "g", 'ज' to "z", 'ड' to "r", 'ढ' to "rh", 'फ' to "f")
    private val vowels = mapOf('अ' to "a", 'आ' to "a", 'इ' to "i", 'ई' to "i", 'उ' to "u", 'ऊ' to "u", 'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au",
        'ऑ' to "o", 'ऋ' to "ri", 'ऍ' to "e")
    private val signs = mapOf('ा' to "a", 'ि' to "i", 'ी' to "i", 'ु' to "u", 'ू' to "u", 'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au", 'ॉ' to "o",
        'ृ' to "ri", 'ॅ' to "e")
    private const val VIRAMA = '्'
    private const val NUKTA = '़'

    private class Unit(val c: String, var v: String, val inherent: Boolean)

    /** a Hindi-letter word in English letters, the way it is said ("डेटाबेस" -> "detabes"); the silent inherent "a" is left out */
    fun roman(word: String): String {
        val u = ArrayList<Unit>()
        var i = 0
        while (i < word.length) {
            val ch = word[i]
            val cons = consonants[ch]
            if (cons != null) {
                var r: String = cons
                if (i + 1 < word.length && word[i + 1] == NUKTA) { r = withNukta[ch] ?: r; i++ }
                val next = word.getOrNull(i + 1)
                when {
                    next == VIRAMA -> { u += Unit(r, "", false); i += 2 }
                    next != null && signs.containsKey(next) -> { u += Unit(r, signs.getValue(next), false); i += 2 }
                    else -> { u += Unit(r, "a", true); i++ }
                }
                continue
            }
            when {
                vowels.containsKey(ch) -> u += Unit("", vowels.getValue(ch), false)
                ch == 'ं' || ch == 'ँ' -> u += Unit("n", "", false)
                signs.containsKey(ch) -> u += Unit("", signs.getValue(ch), false)
            }
            i++
        }
        // the inherent a is not said at the end of a word, nor between a vowel and a consonant that has its own vowel
        u.forEachIndexed { j, x ->
            if (!x.inherent) return@forEachIndexed
            if (j == u.lastIndex) x.v = ""
            else if (j > 0 && (u[j - 1].v.isNotEmpty() || u[j - 1].c == "n") && u[j + 1].c.isNotEmpty() && u[j + 1].v.isNotEmpty() && !u[j + 1].inherent) x.v = ""
        }
        return u.joinToString("") { it.c + it.v }
    }

    private val vowelAfter = Regex("""(?<=[aeiou])w(?![aeiou])""")
    private val softC = Regex("""c(?=[eiy])""")
    private val softG = Regex("""g(?=[ei])""")
    private val dropped = Regex("""[aeiouyh]""")
    private val doubled = Regex("""(.)\1+""")

    /** the sound key: consonants only, letters that sound alike made the same */
    fun key(word: String): String {
        var s = word.lowercase()
        s = vowelAfter.replace(s, "").replace("gj", "ks").replace("gz", "ks")
        for ((a, b) in listOf("tion" to "shn", "sion" to "shn", "ture" to "char", "tch" to "ch", "dge" to "j", "ph" to "f", "ck" to "k", "wh" to "v",
            "wr" to "r", "kn" to "n", "qu" to "kv", "q" to "k", "x" to "ks", "gh" to "")) s = s.replace(a, b)
        s = softC.replace(s, "s"); s = softG.replace(s, "j"); s = s.replace('c', 'k')
        if (s.endsWith("mb")) s = s.dropLast(1)
        for ((a, b) in listOf("chh" to "C", "ch" to "C", "sh" to "s", "kh" to "k", "gh" to "g", "jh" to "j", "th" to "t", "dh" to "d", "bh" to "b", "rh" to "r"))
            s = s.replace(a, b)
        s = s.replace('z', 'j').replace('w', 'v').replace('d', 't')
        return doubled.replace(dropped.replace(s, ""), "$1")
    }

    private val endLe = Regex("""(?<=[^aeiou])le$""")
    private val endE = Regex("""(?<=[^aeiou])e$""")

    /** spelling for the closeness check: vowels and letters that sound alike written one way */
    private fun loose(s: String, english: Boolean): String {
        var t = s.lowercase()
        if (english) { t = endLe.replace(t, "al"); t = endE.replace(t, "") }
        if (t.endsWith("ow")) t = t.dropLast(2) + "o"
        t = t.replace("ou", "au").replace("ow", "au").replace("ph", "f").replace("ck", "k").replace('c', 'k').replace('w', 'v')
            .replace("ee", "i").replace("oo", "u").replace('y', 'i')
        return doubled.replace(t, "$1")
    }

    private fun distance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }

    /** sound key -> the English words with it, most common first */
    private val index: Map<String, List<String>> by lazy {
        val words = runCatching { EnglishSound::class.java.getResourceAsStream("/aura/en_words.txt")?.bufferedReader()?.use { r -> r.readLines() } }.getOrNull().orEmpty()
        val m = HashMap<String, ArrayList<String>>(words.size)
        words.forEachIndexed { rank, w -> if (w.isNotBlank()) m.getOrPut(key(w)) { ArrayList() }.add(w.trim()) }
        rank = words.withIndex().associate { it.value.trim() to it.index }
        m
    }
    private var rank: Map<String, Int> = emptyMap()

    /** builds the word index ahead of time (it takes a moment the first time), so the first words heard are not slowed down */
    fun warmUp() { index.size }

    /** The English word [hindiWord] sounds like and how far off it is (0 = the same, about 0.5 = a fair guess), or null with no candidate. */
    fun match(hindiWord: String): Pair<String, Double>? {
        val r = roman(hindiWord)
        val k = key(r)
        if (k.isEmpty()) return null
        var cands = index[k].orEmpty()
        if (cands.isEmpty() && k.endsWith("j")) cands = index[doubled.replace(k.dropLast(1) + "s", "$1")].orEmpty()
        val heard = loose(r, false)
        var best: Pair<String, Double>? = null
        for (w in cands.take(400)) {
            val score = distance(heard, loose(w, true)).toDouble() / maxOf(r.length, w.length) + (rank[w] ?: 40_000) / 60_000.0
            if (best == null || score < best.second) best = w to score
        }
        return best
    }
}
