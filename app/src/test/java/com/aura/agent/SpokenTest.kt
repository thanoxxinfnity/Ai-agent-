package com.aura.agent

import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

class SpokenSymbolsTest {
    private fun s(t: String) = SpokenSymbols.apply(t)

    @Test fun math_and_code_symbols_said_by_name_become_symbols() {
        assertEquals("2 + 2 = 4", s("2 plus 2 equals 4"))
        assertEquals("two + two = four", s("two plus two equals four"))
        assertEquals("C++ is fast", s("C plus plus is fast"))
        assertEquals("i++", s("i plus plus"))
        assertEquals("10 - 3", s("10 minus 3"))
        assertEquals("x = 5", s("x is equal to 5"))
        assertEquals("2 × 3", s("2 into 3")); assertEquals("10 / 2", s("10 divided by 2"))
        assertEquals("x < 10", s("x less than 10")); assertEquals("y > 2", s("y greater than 2"))
        assertEquals("50%", s("50 percent"))
        assertEquals("a * b", s("a asterisk b"))
    }

    @Test fun punctuation_and_typing_symbols_glue_the_way_they_are_written() {
        assertEquals("hello, how are you?", s("hello comma how are you question mark"))
        assertEquals("this is fine. next one", s("this is fine full stop next one"))
        assertEquals("wow!", s("wow exclamation mark"))
        assertEquals("note: buy milk; eggs", s("note colon buy milk semicolon eggs"))
        assertEquals("my email is name@gmail.com", s("my email is name at the rate gmail dot com"))
        assertEquals("src/main/java", s("src slash main slash java"))
        assertEquals("my_file.txt", s("my underscore file dot txt"))
        assertEquals("print (x)", s("print open bracket x close bracket"))
        assertEquals("fun main () {", s("fun main open bracket close bracket open curly bracket"))
        assertEquals("#aura", s("hashtag aura")); assertEquals("$5", s("dollar sign 5"))
        assertEquals("e-mail", s("e dash mail")); assertEquals("--help", s("double dash help"))
        assertEquals("~/projects", s("tilde slash projects"))
        assertEquals("first line\nsecond line", s("first line new line second line"))
        assertEquals("one\n\ntwo", s("one new paragraph two"))
    }

    @Test fun hindi_names_of_symbols_work_too() {
        assertEquals("दो + दो = चार", s("दो प्लस दो इक्वल चार"))
        assertEquals("हेलो, कैसे हो", s("हेलो कॉमा कैसे हो"))
        assertEquals("a Hindi sentence ends with the Hindi full stop", "यह ठीक है।", s("यह ठीक है फुल स्टॉप"))
        assertEquals("name@gmail.com", s("name एट द रेट gmail डॉट कॉम"))
        assertEquals("site.in", s("site डॉट इन"))
        assertEquals("पहली लाइन\nदूसरी लाइन", s("पहली लाइन नई लाइन दूसरी लाइन"))
        assertEquals("a_b", s("a अंडरस्कोर b"))
        assertEquals("50%", s("50 प्रतिशत"))
    }

    @Test fun more_symbols_quotes_and_names_said_alone() {
        assertEquals("$", s("dollar")); assertEquals("$", s("डॉलर")); assertEquals("*", s("star")); assertEquals("%", s("percent")); assertEquals("#", s("हैश"))
        assertEquals("echo \$HOME", s("echo dollar HOME")); assertEquals("costs \$5", s("costs dollar 5"))
        assertEquals("#include <stdio.h>", s("hash include less than sign stdio dot h greater than sign").replace("< stdio.h >", "<stdio.h>"))
        assertEquals("he said \"hello there\" to me", s("he said double quote hello there double quote to me"))
        assertEquals("print('hi')", s("print open bracket single quote hi single quote close bracket").replace("print (", "print("))
        assertEquals("say \"yes\"", s("say inverted comma yes inverted comma"))
        assertEquals("run `ls`", s("run backtick ls backtick"))
        assertEquals("don't", s("don apostrophe t"))
        assertEquals("a == b", s("a double equals b")); assertEquals("a != b", s("a not equal to b")); assertEquals("a === b", s("a triple equals b"))
        assertEquals("std::vector", s("std double colon vector"))
        assertEquals("2 * 3", s("2 star 3")); assertEquals("2^10", s("2 power 10")); assertEquals("30° outside", s("30 degree outside"))
        assertEquals("₹500", s("rupee sign 500")); assertEquals("wait...", s("wait dot dot dot")); assertEquals("wow!", s("wow exclamation"))
    }

    @Test fun everyday_words_stay_words() {
        listOf("make a hash map", "a star is born", "it costs 5 dollar", "100 डॉलर का फोन", "a hash table", "rate the star", "4 star rating", "quotes are nice", "what percent is it", "go into the app", "they are equal to each other",
            "it takes less than five minutes", "the water pipe", "in a time period", "plusone", "pluses and minuses", "सोना 24 कैरेट है").forEach {
            assertEquals(it, it, s(it))
        }
        assertEquals("", s("  ")); assertEquals("hello", s(" hello "))
    }
}

class EnglishInHindiLettersTest {
    private fun e(t: String) = EnglishInHindiLetters.apply(t)

    @Test fun english_said_to_the_hindi_recognizer_comes_back_in_english_letters() {
        assertEquals("How are you", e("हाउ आर यू"))
        assertEquals("Please open the app", e("प्लीज ओपन द ऐप"))
        assertEquals("I am fine.", e("आई एम फाइन।"))
        assertEquals("Can you build a todo app", e("कैन यू बिल्ड अ टूडू ऐप"))
        assertEquals("each sentence on its own", "How are you? मैं ठीक हूँ।", e("हाउ आर यू? मैं ठीक हूँ।"))
        assertEquals("a nukta does not matter", "Please open the file", e("प्लीज़ ओपन द फ़ाइल"))
    }

    @Test fun a_long_english_sentence_with_rare_words_comes_back_in_english_too() {
        val out = e("दिस इस लकेज टू कीप योर पाथेटिक डाटा और लिंक फ्रॉम द डेटाबेस, एडमिन लेवल टेक्स्ट बॉक्स इस ड्रॉप्ड डाउन एंड एवरी सिंगल चेंज यू कमिट्स गोज स्ट्रेट इनटू थे लिंक टेबल इंसटैंटली।")
        assertTrue(out, out.none { it in 'ऀ'..'ॿ' })
        listOf("This is", "keep your pathetic data or link from the database", "admin level text box", "dropped down and every single change you commits",
            "into the link table instantly.").forEach { assertTrue("$it in $out", out.contains(it)) }
        assertEquals("Without running below", e("विदाउट रनिंग बेलो"))
    }

    @Test fun hindi_stays_hindi_even_with_english_words_in_it() {
        listOf("मुझे एक नोट्स ऐप बनाना है", "ऐप और फाइल्स", "इन ऐप्स", "दे दो", "ओके", "हेलो", "स्पीच टू टेक्स्ट चाहिए", "ऐप ओपन करो", "कम से कम", "क्या तुम कोड भेज सकते हो", "मुझे डेटाबेस का एडमिन लेवल चाहिए",
            "आज बहुत अच्छा दिन था", "भाई ये बग फिक्स कर दो", "थे वो लोग").forEach {
            assertEquals(it, it, e(it))
        }
        assertEquals("Latin text is left alone", "hello there", e("hello there"))
    }
}

class VoiceTextSymbolsTest {
    @Test fun the_local_clean_up_types_symbols_and_writes_english_in_english() {
        assertEquals("Two + two = four.", VoiceText.localClean("umm two plus two equals four"))
        assertEquals("C++ is great", VoiceText.localClean("C plus plus is great"))
        assertEquals("Hello, how are you?", VoiceText.localClean("hello comma how are you question mark"))
        assertEquals("a new sentence starts with a capital letter", "It works. Now ship it.", VoiceText.localClean("it works full stop now ship it full stop"))
        assertEquals("List:\nMilk\nEggs", VoiceText.localClean("list colon new line milk new line eggs"))
        assertEquals("with symbols off the names stay words", "Two plus two equals four.", VoiceText.localClean("two plus two equals four", symbols = false))
        assertEquals("Please open the app.", VoiceText.localClean("प्लीज ओपन द ऐप", english = true))
        assertEquals("मुझे एक नोट्स ऐप बनाना है।", VoiceText.localClean("मुझे एक नोट्स ऐप बनाना है", english = true))
        assertEquals("हाउ आर यू", VoiceText.localClean("हाउ आर यू", english = false))
        assertEquals("Mail me at name@gmail.com", VoiceText.lightClean("Mail me at name at the rate gmail dot com"))
        assertEquals("kya tum aa rahe ho?", VoiceText.lightClean("kya tum aa rahe ho question mark"))
    }

    @Test fun the_prompt_asks_for_english_sentences_in_english_and_for_named_symbols() {
        val p = VoiceText.prompt("हाउ आर यू प्लस", hindiOrEnglish = true)
        assertTrue(p, p.contains("हाउ आर यू' is 'How are you'") && p.contains("plain English in English letters") && p.contains("never in Roman letters"))
        assertTrue(p, p.contains("at the rate @") && p.contains("new line = a line break") && p.contains("Keep the symbols already in the text"))
        assertFalse(VoiceText.prompt("two plus two", symbols = false).contains("at the rate @"))
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SpokenFlowTest {
    private val m = Mock().start()
    private val app = Env.setup(m).also { it.extras.setLanguage("en"); it.extras.setDictationEnhance(true); it.extras.setDictationModel("active"); it.extras.setDictationContinuous(false); it.extras.setDictationLang("auto"); it.extras.setDictationSymbols(true) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private fun make(engine: FakeEngine = FakeEngine()) = Dictation(app, engine, FakeStreams(), scope, { true }, 20) to engine
    private fun waitUntil(ms: Long = 6000, c: () -> Boolean): Boolean { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { if (c()) return true; Thread.sleep(20) }; return false }

    @Test fun symbols_said_by_name_are_typed_live_and_the_model_gets_them_as_symbols() {
        m.script += m.text("My email is name@gmail.com.")
        val (d, e) = make(); var got = ""
        d.start({ o, n -> got = got.replace(o, n) }) { got = it }
        e.cb!!.onFinal("my email is name at the rate gmail dot com")
        assertEquals("the symbols are in the box at once", "My email is name@gmail.com.", got)
        assertTrue(waitUntil { d.state.value == DictationState.Idle && d.last.value?.enhanced == true })
        val req = m.mainRequests.last()
        assertTrue(req, req.contains("name@gmail.com") && req.contains("at the rate @"))
    }

    @Test fun english_heard_in_hindi_letters_is_written_in_english_and_symbols_can_be_turned_off() {
        app.extras.setDictationLang("hi-IN"); app.extras.setDictationEnhance(false)
        try {
            val (d, e) = make(); var got = ""
            d.start({ o, n -> got = got.replace(o, n) }) { got = it }
            e.cb!!.onFinal("प्लीज ओपन द ऐप")
            assertTrue(waitUntil { d.state.value == DictationState.Idle }); assertEquals("Please open the app.", got)
            val (d2, e2) = make(); var hindi = ""
            d2.start({ o, n -> hindi = hindi.replace(o, n) }) { hindi = it }
            e2.cb!!.onFinal("मुझे एक नोट्स ऐप बनाना है")
            assertTrue(waitUntil { d2.state.value == DictationState.Idle }); assertEquals("मुझे एक नोट्स ऐप बनाना है।", hindi)
            app.extras.setDictationSymbols(false)
            val (d3, e3) = make(); var words = ""
            d3.start({ o, n -> words = words.replace(o, n) }) { words = it }
            e3.cb!!.onFinal("दो प्लस दो इक्वल चार")
            assertTrue(waitUntil { d3.state.value == DictationState.Idle }); assertEquals("दो प्लस दो इक्वल चार।", words)
        } finally { app.extras.setDictationLang("auto"); app.extras.setDictationEnhance(true); app.extras.setDictationSymbols(true) }
    }

    @Test fun the_hindi_recognizer_is_told_english_may_be_spoken_and_falls_back_to_hindi_alone() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        assertTrue(AndroidSpeechEngine.alsoEnglish(i, 34, "hi-IN"))
        assertEquals(RecognizerIntent.LANGUAGE_SWITCH_BALANCED, i.getStringExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH))
        assertEquals(listOf("hi-IN", "en-IN"), i.getStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES))
        assertArrayEquals(arrayOf("en-IN"), i.getStringArrayExtra(AndroidSpeechEngine.EXTRA_ADDITIONAL_LANGUAGES))
        val old = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        assertTrue(AndroidSpeechEngine.alsoEnglish(old, 33, "hi-IN")); assertNull("Android 13 has no language switch", old.getStringExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH))
        val en = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        assertFalse(AndroidSpeechEngine.alsoEnglish(en, 34, "en-IN")); assertTrue(en.extras == null || en.extras!!.isEmpty)
        assertTrue(AndroidSpeechEngine.failsSecondLanguage(13)); assertTrue(AndroidSpeechEngine.failsSecondLanguage(SpeechRecognizer.ERROR_CLIENT))
        assertFalse("silence is not the second language's fault", AndroidSpeechEngine.failsSecondLanguage(SpeechRecognizer.ERROR_NO_MATCH))
        assertFalse(AndroidSpeechEngine.failsSecondLanguage(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class SpokenSettingsUiTest : UiBase() {
    @Test fun the_symbols_switch_is_on_by_default_and_turns_off() {
        rule.runOnUiThread { vm().go(Route.Settings) }; rule.waitForIdle()
        rule.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("dictation-symbols")); rule.waitForIdle()
        assertTrue(text("Type symbols by name"))
        rule.onNodeWithTag("dictation-symbols").assertIsOn()
        rule.onNodeWithTag("dictation-symbols").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle()
        assertFalse(vm().extras.dictationSymbols.value)
        rule.onNodeWithTag("dictation-symbols").assertIsOff()
        vm().extras.setDictationSymbols(true)
    }
}
