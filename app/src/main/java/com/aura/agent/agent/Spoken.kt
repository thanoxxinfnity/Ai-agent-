package com.aura.agent.agent

/**
 * Symbols said by name while dictating become the symbol itself, in English or in Hindi letters: "two plus two" -> "two + two",
 * "C plus plus" -> "C++", "name at the rate gmail dot com" -> "name@gmail.com", "hello comma world" -> "hello, world", "new line" -> a
 * line break. Names that are also everyday words (hash, star, dollar, pipe, percent, less than) only count with "sign" or where the
 * words around them make them a symbol (a number before "percent").
 */
object SpokenSymbols {
    private enum class Glue { SPACED, LEFT, RIGHT, BOTH, LINE }

    /** [names]: the spoken names (a space between words means any spacing); [before]/[after]: what must be around it, else it stays a word */
    private class Rule(names: List<String>, val sym: String, val glue: Glue, before: String = "", after: String = "") {
        val re = Regex(before + "[ \\t]*" + NOT_WORD_BEFORE + "(?:" + names.sortedByDescending { it.length }.joinToString("|") { n ->
            n.split(' ').joinToString("[ \\t]+") { Regex.escape(it) } } + ")" + NOT_WORD_AFTER + "[ \\t]*" + after, RegexOption.IGNORE_CASE)
        fun put(): String = when (glue) { Glue.SPACED -> " $sym "; Glue.LEFT -> "$sym "; Glue.RIGHT -> " $sym"; Glue.BOTH -> sym; Glue.LINE -> sym }
    }

    private const val NOT_WORD_BEFORE = "(?<![\\p{L}\\p{M}\\p{N}_])"
    private const val NOT_WORD_AFTER = "(?![\\p{L}\\p{M}\\p{N}_])"
    /** a number, or a single letter such as x, just before */
    private const val OPERAND_BEFORE = "(?<=\\p{N}|\\)|(?<![\\p{L}\\p{M}\\p{N}_])[A-Za-z])"
    private const val OPERAND_AFTER = "(?=[ \\t]*[\\p{N}A-Za-z(])"
    /** stands for a spoken full stop until it is known whether the sentence is Hindi (।) or not (.) */
    private const val STOP = '\uE000'

    // longer names first where one name is part of another (semicolon before colon, plus plus before plus, back slash before slash)
    private val rules = listOf(
        Rule(listOf("new paragraph", "न्यू पैराग्राफ", "नया पैराग्राफ"), "\n\n", Glue.LINE),
        Rule(listOf("new line", "newline", "next line", "न्यू लाइन", "नई लाइन", "नेक्स्ट लाइन", "अगली लाइन", "नई पंक्ति"), "\n", Glue.LINE),
        Rule(listOf("full stop", "fullstop", "फुल स्टॉप", "फुलस्टॉप", "फुल स्टोप", "पूर्ण विराम"), STOP.toString(), Glue.LEFT),
        Rule(listOf("question mark", "क्वेश्चन मार्क", "क्वेश्चन मार्क्स", "प्रश्नवाचक चिह्न", "प्रश्न चिह्न"), "?", Glue.LEFT),
        Rule(listOf("exclamation mark", "exclamation point", "exclamation sign", "एक्सक्लेमेशन मार्क", "विस्मयादिबोधक चिह्न"), "!", Glue.LEFT),
        Rule(listOf("comma", "कॉमा", "कोमा", "कौमा", "अल्पविराम"), ",", Glue.LEFT),
        Rule(listOf("semicolon", "semi colon", "सेमीकोलन", "सेमी कोलन", "सेमिकोलन"), ";", Glue.LEFT),
        Rule(listOf("colon", "कोलन", "कॉलन"), ":", Glue.LEFT),
        Rule(listOf("plus plus", "प्लस प्लस"), "++", Glue.LEFT),
        Rule(listOf("minus minus", "माइनस माइनस"), "--", Glue.LEFT),
        Rule(listOf("plus", "plus sign", "प्लस", "प्लस साइन"), "+", Glue.SPACED),
        Rule(listOf("minus", "minus sign", "माइनस", "माइनस साइन"), "-", Glue.SPACED),
        Rule(listOf("is equal to", "equal to", "equals to"), "=", Glue.SPACED, before = OPERAND_BEFORE),
        Rule(listOf("equals", "equal sign", "equals sign", "equal symbol", "इक्वल्स", "इक्वल", "इक्वल साइन", "इक्वल टू"), "=", Glue.SPACED),
        Rule(listOf("multiplied by", "multiply by", "मल्टीप्लाइड बाय", "मल्टीप्लाई बाय"), "×", Glue.SPACED),
        Rule(listOf("into", "इनटू", "इंटू"), "×", Glue.SPACED, before = "(?<=\\p{N})", after = "(?=\\p{N})"),
        Rule(listOf("divided by", "divide by", "डिवाइडेड बाय", "डिवाइड बाय"), "/", Glue.SPACED),
        Rule(listOf("less than sign", "less than symbol", "लेस दैन साइन"), "<", Glue.SPACED),
        Rule(listOf("greater than sign", "greater than symbol", "ग्रेटर दैन साइन"), ">", Glue.SPACED),
        Rule(listOf("less than", "लेस दैन"), "<", Glue.SPACED, before = OPERAND_BEFORE, after = OPERAND_AFTER),
        Rule(listOf("greater than", "ग्रेटर दैन"), ">", Glue.SPACED, before = OPERAND_BEFORE, after = OPERAND_AFTER),
        Rule(listOf("at the rate of", "at the rate", "at sign", "at symbol", "at the rate sign", "एट द रेट", "ऐट द रेट", "एट दी रेट", "ऐट दी रेट",
            "एट द रेट ऑफ", "ऐट द रेट ऑफ", "एट साइन", "ऐट साइन"), "@", Glue.BOTH),
        Rule(listOf("डॉट कॉम", "डोट कॉम", "डॉट कोम"), ".com", Glue.LEFT),
        Rule(listOf("डॉट इन", "डोट इन"), ".in", Glue.LEFT, after = "(?![ \\t]*\\p{L})"),
        Rule(listOf("डॉट नेट", "डोट नेट"), ".net", Glue.LEFT),
        Rule(listOf("डॉट ऑर्ग", "डॉट ओआरजी"), ".org", Glue.LEFT),
        Rule(listOf("dot", "डॉट", "डोट"), ".", Glue.BOTH),
        Rule(listOf("backslash", "back slash", "बैकस्लैश", "बैक स्लैश"), "\\", Glue.BOTH),
        Rule(listOf("forward slash", "slash", "फॉरवर्ड स्लैश", "स्लैश"), "/", Glue.BOTH),
        Rule(listOf("underscore", "under score", "अंडरस्कोर", "अंडर स्कोर"), "_", Glue.BOTH),
        Rule(listOf("double dash", "डबल डैश"), "--", Glue.RIGHT),
        Rule(listOf("hyphen", "dash", "हाइफन", "हाइफ़न", "डैश"), "-", Glue.BOTH),
        Rule(listOf("hashtag", "hash tag", "hash sign", "hash symbol", "हैशटैग", "हैश टैग", "हैश साइन"), "#", Glue.RIGHT),
        Rule(listOf("dollar sign", "dollar symbol", "डॉलर साइन"), "$", Glue.RIGHT),
        Rule(listOf("percent sign", "percentage sign", "percent symbol", "परसेंट साइन"), "%", Glue.LEFT),
        Rule(listOf("percent", "per cent", "परसेंट", "प्रतिशत"), "%", Glue.LEFT, before = "(?<=\\p{N})"),
        Rule(listOf("ampersand", "and sign", "and symbol", "एम्परसेंड", "ऐंड साइन", "एंड साइन"), "&", Glue.SPACED),
        Rule(listOf("asterisk", "star sign", "star symbol", "एस्टरिस्क", "स्टार साइन"), "*", Glue.SPACED),
        Rule(listOf("pipe sign", "pipe symbol", "pipe character", "vertical bar", "पाइप साइन"), "|", Glue.SPACED),
        Rule(listOf("tilde", "टिल्ड"), "~", Glue.RIGHT),
        Rule(listOf("caret"), "^", Glue.SPACED),
        Rule(listOf("open curly bracket", "open curly brace", "open brace", "ओपन कर्ली ब्रैकेट"), "{", Glue.RIGHT),
        Rule(listOf("close curly bracket", "close curly brace", "close brace", "क्लोज कर्ली ब्रैकेट", "क्लोज़ कर्ली ब्रैकेट"), "}", Glue.LEFT),
        Rule(listOf("open square bracket", "ओपन स्क्वायर ब्रैकेट"), "[", Glue.RIGHT),
        Rule(listOf("close square bracket", "क्लोज स्क्वायर ब्रैकेट", "क्लोज़ स्क्वायर ब्रैकेट"), "]", Glue.LEFT),
        Rule(listOf("open bracket", "open parenthesis", "open round bracket", "bracket open", "ओपन ब्रैकेट", "ब्रैकेट ओपन"), "(", Glue.RIGHT),
        Rule(listOf("close bracket", "close parenthesis", "closing bracket", "close round bracket", "bracket close", "क्लोज ब्रैकेट", "क्लोज़ ब्रैकेट",
            "ब्रैकेट क्लोज", "ब्रैकेट क्लोज़", "ब्रैकेट बंद"), ")", Glue.LEFT),
    )

    /** what [text] looks like with every symbol said by name written as the symbol */
    fun apply(text: String): String {
        if (text.isBlank()) return text.trim()
        var t = text
        for (r in rules) t = r.re.replace(t) { r.put() }
        // a spoken full stop ends a Hindi sentence with the Hindi full stop (।)
        t = Regex("""(\S?)[ \t]*$STOP""").replace(t) { m -> m.groupValues[1] + if (m.groupValues[1].any { it in 'ऀ'..'ॿ' }) "।" else "." }
        return t.split('\n').joinToString("\n") { it.replace(Regex("""[ \t]{2,}"""), " ").trim() }.trim(' ', '\t')
    }
}

/**
 * The Hindi speech recognizer also writes English speech in Hindi letters ("हाउ आर यू"). A sentence made only of English words written
 * in Hindi letters was said in English, so it is written in English letters again ("How are you"). A sentence with any Hindi word in it
 * was said in Hindi and stays in Hindi letters. This is the offline way; the model that tidies dictation does the same with more care.
 */
object EnglishInHindiLetters {
    /** English words as the recognizer writes them in Hindi letters (without the nukta dot, which is dropped before the look-up) */
    private val words: Map<String, String> = buildMap {
        fun add(en: String, vararg hi: String) = hi.forEach { put(it, en) }
        add("I", "आई"); add("me", "मी"); add("my", "माय", "माई"); add("you", "यू", "यु"); add("your", "योर", "यूअर", "युअर"); add("we", "वी"); add("us", "अस")
        add("they", "दे", "देय"); add("them", "देम"); add("he", "ही"); add("she", "शी"); add("him", "हिम"); add("her", "हर"); add("our", "आवर", "अवर")
        add("it", "इट"); add("it's", "इट्स"); add("this", "दिस"); add("that", "दैट", "देट"); add("these", "दीज"); add("those", "दोज")
        add("what", "व्हाट", "वॉट", "वाट"); add("where", "व्हेयर", "वेयर"); add("when", "व्हेन", "वेन"); add("why", "व्हाई", "वाय"); add("how", "हाउ", "हाऊ")
        add("who", "हू"); add("which", "विच", "व्हिच")
        add("is", "इज", "इस"); add("are", "आर"); add("am", "ऐम", "एम"); add("was", "वाज", "वॉज"); add("were", "वर"); add("be", "बी"); add("been", "बीन")
        add("have", "हैव", "हेव"); add("has", "हैज", "हेज"); add("had", "हैड"); add("do", "डू"); add("does", "डज"); add("did", "डिड"); add("don't", "डोंट", "डोन्ट")
        add("can", "कैन", "केन"); add("can't", "कांट", "कान्ट", "कैंट"); add("could", "कुड"); add("will", "विल"); add("would", "वुड"); add("should", "शुड")
        add("must", "मस्ट"); add("may", "मे"); add("might", "माइट")
        add("go", "गो"); add("going", "गोइंग"); add("come", "कम"); add("get", "गेट"); add("give", "गिव"); add("take", "टेक"); add("make", "मेक")
        add("think", "थिंक"); add("want", "वांट", "वॉन्ट", "वॉंट"); add("need", "नीड"); add("like", "लाइक"); add("love", "लव")
        add("use", "यूज"); add("see", "सी"); add("look", "लुक"); add("send", "सेंड"); add("tell", "टेल"); add("say", "से"); add("said", "सेड")
        add("ask", "आस्क"); add("try", "ट्राई", "ट्राय"); add("help", "हेल्प"); add("start", "स्टार्ट"); add("stop", "स्टॉप", "स्टोप"); add("open", "ओपन")
        add("close", "क्लोज"); add("build", "बिल्ड"); add("right", "राइट"); add("read", "रीड"); add("run", "रन"); add("fix", "फिक्स"); add("check", "चेक")
        add("show", "शो"); add("find", "फाइंड"); add("call", "कॉल"); add("play", "प्ले"); add("work", "वर्क"); add("working", "वर्किंग"); add("done", "डन")
        add("create", "क्रिएट"); add("delete", "डिलीट"); add("change", "चेंज"); add("add", "ऐड", "एड"); add("save", "सेव")
        add("the", "द", "दी", "दि"); add("a", "अ", "ए"); add("an", "एन", "ऐन"); add("and", "एंड", "ऐंड", "एन्ड"); add("or", "ऑर")
        add("but", "बट"); add("not", "नॉट"); add("no", "नो"); add("yes", "यस", "येस"); add("OK", "ओके", "ओक"); add("please", "प्लीज")
        add("thank", "थैंक"); add("thanks", "थैंक्स"); add("sorry", "सॉरी", "सोरी"); add("hello", "हेलो", "हैलो"); add("hi", "हाय", "हाई")
        add("good", "गुड"); add("morning", "मॉर्निंग"); add("night", "नाइट"); add("day", "डे"); add("today", "टुडे"); add("tomorrow", "टुमारो", "टुमॉरो")
        add("now", "नाउ"); add("here", "हियर"); add("there", "देयर"); add("with", "विद", "विथ"); add("for", "फॉर", "फोर"); add("from", "फ्रॉम", "फ्रोम")
        add("to", "टू", "टु"); add("of", "ऑफ"); add("on", "ऑन"); add("in", "इन"); add("at", "एट", "ऐट"); add("about", "अबाउट"); add("after", "आफ्टर")
        add("before", "बिफोर"); add("all", "ऑल"); add("some", "सम"); add("any", "एनी"); add("more", "मोर"); add("much", "मच"); add("many", "मेनी")
        add("very", "वेरी"); add("so", "सो"); add("also", "ऑलसो"); add("just", "जस्ट"); add("only", "ओनली"); add("again", "अगेन"); add("then", "देन")
        add("if", "इफ"); add("than", "दैन"); add("because", "बिकॉज", "बिकोज"); add("fine", "फाइन"); add("great", "ग्रेट"); add("nice", "नाइस")
        add("app", "ऐप", "एप"); add("apps", "ऐप्स", "एप्स"); add("phone", "फोन"); add("code", "कोड"); add("file", "फाइल"); add("files", "फाइल्स")
        add("name", "नेम"); add("message", "मैसेज"); add("text", "टेक्स्ट"); add("speech", "स्पीच"); add("voice", "वॉइस", "वोइस"); add("model", "मॉडल")
        add("button", "बटन"); add("screen", "स्क्रीन"); add("page", "पेज"); add("website", "वेबसाइट"); add("game", "गेम"); add("time", "टाइम")
        add("world", "वर्ल्ड"); add("new", "न्यू"); add("old", "ओल्ड"); add("big", "बिग"); add("small", "स्मॉल"); add("fast", "फास्ट"); add("next", "नेक्स्ट")
        add("last", "लास्ट"); add("first", "फर्स्ट"); add("one", "वन"); add("three", "थ्री"); add("project", "प्रोजेक्ट"); add("test", "टेस्ट"); add("bug", "बग")
        add("error", "एरर"); add("server", "सर्वर"); add("data", "डेटा", "डाटा"); add("list", "लिस्ट"); add("note", "नोट"); add("notes", "नोट्स")
        add("todo", "टूडू", "टुडू"); add("GitHub", "गिटहब"); add("API", "एपीआई"); add("APK", "एपीके"); add("Kotlin", "कोटलिन"); add("Python", "पाइथन")
        add("Android", "एंड्रॉइड", "एंड्रॉयड"); add("email", "ईमेल"); add("link", "लिंक"); add("photo", "फोटो"); add("image", "इमेज"); add("video", "वीडियो")
        add("update", "अपडेट"); add("login", "लॉगिन"); add("password", "पासवर्ड"); add("problem", "प्रॉब्लम"); add("question", "क्वेश्चन")
    }
    /** written the same as a Hindi word ("दे" give, "और" and, "ही" only, "से" from, "कम" less...), so alone they never make a sentence English */
    private val alsoHindi = setOf("आई", "दे", "ही", "हर", "वर", "बी", "मे", "से", "कम", "नो", "सी", "द", "दी", "ए", "अ", "और", "सो", "इन", "मोर", "गुड",
        "हाय", "हाई", "इस", "नोट", "सम", "वाट", "देन", "टू", "टु", "यु", "माई", "शो", "ऑन", "मी", "वन", "डे", "अस", "फोन", "एप", "फोटो", "वीडियो",
        "रन", "लव", "बग", "गेम", "कोड", "टाइम", "फाइल", "मैसेज", "ऐप", "पेज", "लिंक", "वर", "एन")

    private const val PUNCT = ".,;:!?।\"'()[]{}"
    private fun core(w: String) = w.trim { it in PUNCT || it.isWhitespace() }
    private fun key(w: String) = core(w).replace("\u093C", "").replace('ँ', 'ं')

    private fun latinOrNumber(w: String) = w.isNotEmpty() && w.none { it in 'ऀ'..'ॿ' }

    /** each sentence of [text] that was said in English goes back to English letters; everything else stays as it is */
    fun apply(text: String): String {
        if (text.none { it in 'ऀ'..'ॿ' }) return text
        return text.split('\n').joinToString("\n") { line ->
            // every character is in one of the pieces, so nothing is lost
            Regex("""[^।.?!]*[।.?!]+|[^।.?!]+""").findAll(line).joinToString("") { m -> sentence(m.value) }
        }
    }

    private fun sentence(s: String): String {
        val parts = s.split(Regex("""(?<=\s)|(?=\s)"""))
        val tokens = parts.filter { it.isNotBlank() }
        var english = 0; var sure = 0
        for (w in tokens) {
            val k = key(w)
            when {
                k.isEmpty() || latinOrNumber(k) -> {}
                words.containsKey(k) -> { english++; if (k !in alsoHindi) sure++ }
                else -> return s   // a Hindi word: the sentence was said in Hindi
            }
        }
        if (english < 2 || sure < 2) return s
        var first = true
        val out = StringBuilder()
        for (p in parts) {
            if (p.isBlank()) { out.append(p); continue }
            val c = core(p)
            val en = words[key(p)]
            var w = if (en != null && c.isNotEmpty()) p.replace(c, en) else p
            if (first) { w = w.replaceFirstChar { it.titlecase() }; first = false }
            out.append(w)
        }
        return out.toString().replace("।", ".")
    }
}
