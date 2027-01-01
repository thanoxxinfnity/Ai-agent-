package com.aura.agent

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.*
import com.aura.agent.data.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private fun node(text: String = "", desc: String = "", id: String = "", cls: String = "android.widget.TextView", click: Boolean = false, edit: Boolean = false, pw: Boolean = false, scroll: Boolean = false, kids: List<UiNode> = emptyList()) =
    UiNode(text, desc, id, cls, click, edit, pw, scroll, kids)

/** a pretend screen: the AI's taps and typing are recorded instead of being sent to a real app */
class FakeScreen(var pkg: String = "com.chat.app", var root: UiNode? = null, val shot: Result<ByteArray> = Result.success(ByteArray(0))) : ScreenBackend {
    val log = ArrayList<String>()
    override fun snapshot() = ScreenSnapshot(pkg, root)
    override fun click(text: String?, id: String?, index: Int): String { log += "click text=$text id=$id n=$index"; return "Clicked." }
    override fun type(text: String, index: Int?): String { log += "type '$text' n=$index"; return "Typed." }
    override fun scroll(forward: Boolean): String { log += "scroll $forward"; return "Scrolled." }
    override fun global(action: String): String { log += "global $action"; return "Done." }
    override suspend fun screenshot(): Result<ByteArray> = shot
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AndroidControlToolTest {
    private lateinit var app: com.aura.agent.App
    private val asked = ArrayList<Pair<String, String>>()
    private fun ctx(approve: Boolean = true, state: RunState = RunState()) = ToolCtx(app, "c", "t", app.newCloudSession(), java.io.File(app.filesDir, "o"), state, approve = { t, d -> asked += t to d; approve })
    private fun call(name: String, args: String, c: ToolCtx = ctx()) = runBlocking { Tools.execute(c, name, args) }
    private val screen = FakeScreen(root = node(kids = listOf(
        node("Chats", cls = "android.widget.TextView"),
        node("Send", cls = "android.widget.Button", click = true, id = "com.chat.app:id/send"),
        node(cls = "android.widget.EditText", edit = true, text = "hello"),
        node(cls = "android.widget.EditText", edit = true, pw = true, text = "secret-should-not-show"),
        node("my key ${"sk-" + "a".repeat(30)}", cls = "android.widget.TextView"),
        node(cls = "android.widget.ScrollView", scroll = true, kids = listOf(node("Alice: lunch?", click = true))),
    )))

    @Before fun setUp() { app = Env.setup(Mock().start()); asked.clear(); app.store.setGuardrails(true); AndroidControl.backend = screen; screen.log.clear() }
    @After fun tearDown() { AndroidControl.backend = null }

    @Test fun without_the_accessibility_service_every_screen_tool_explains_how_to_switch_it_on() {
        AndroidControl.backend = null
        for (t in listOf("android_screen" to "{}", "android_click" to """{"number":1}""", "android_type" to """{"text":"x"}""", "android_scroll" to "{}", "android_press" to """{"button":"back"}""")) {
            val r = call(t.first, t.second); assertTrue("${t.first}: $r", r.startsWith("ERROR: Zauric's accessibility service is off"))
        }
        assertTrue(asked.isEmpty())
    }

    @Test fun reading_the_screen_is_asked_once_per_run_hides_passwords_and_masks_secrets() {
        val st = RunState()
        val r = call("android_screen", "{}", ctx(state = st))
        assertTrue(r, r.startsWith("App: com.chat.app") && r.contains("[1]") && r.contains("button \"Send\" id=send (click)") && r.contains("edittext \"hello\" (type)"))
        assertTrue("the password field is there but empty", r.contains("password field (hidden)") && !r.contains("secret-should-not-show"))
        assertTrue("a key in the text is masked", r.contains("[hidden: looks like a secret]") && !r.contains("sk-aaaa"))
        assertTrue(r.contains("scroll"))
        assertEquals(1, asked.size); assertEquals("Let the AI read your screen", asked[0].first)
        call("android_screen", "{}", ctx(state = st)); assertEquals("not asked again in the same run", 1, asked.size)
        assertTrue(call("android_screen", "{}", ctx(approve = false)).startsWith("DENIED"))
    }

    @Test fun taps_and_typing_are_approved_one_by_one_and_never_reach_password_fields_or_carry_secrets() {
        assertEquals("Clicked.", call("android_click", """{"number":2}"""))
        assertEquals("click text=null id=null n=2", screen.log.last()); assertEquals("Tap in com.chat.app", asked.last().first)
        assertEquals("Typed.", call("android_type", """{"text":"On my way","number":3}""")); assertEquals("type 'On my way' n=3", screen.log.last())
        assertTrue(call("android_click", "{}").startsWith("ERROR"))
        val secret = call("android_type", """{"text":"token ${"gh" + "p_" + "b".repeat(36)}"}""")
        assertTrue(secret, secret.startsWith("BLOCKED") && secret.contains("Secrets are never typed"))
        assertTrue(call("android_type", """{"text":"x"}""", ctx(approve = false)).startsWith("DENIED"))
        assertTrue(call("android_click", """{"number":1}""", ctx(approve = false)).startsWith("DENIED"))
        val n = screen.log.size
        assertTrue(call("android_press", """{"button":"back"}""").contains("Done.")); assertEquals("global back", screen.log.last()); assertEquals(n + 1, screen.log.size)
        assertTrue(call("android_press", """{"button":"power"}""").startsWith("ERROR")); assertTrue(call("android_scroll", """{"direction":"up"}""").contains("Scrolled.")); assertEquals("scroll false", screen.log.last())
        app.store.setGuardrails(false); asked.clear(); call("android_click", """{"number":2}"""); assertTrue("with guardrails off there is no question", asked.isEmpty())
    }

    @Test fun the_phones_security_screens_the_installer_and_aura_itself_are_off_limits() {
        for (pkg in listOf("com.android.settings", "com.google.android.packageinstaller", "com.aura.agent")) {
            screen.pkg = pkg
            val r = call("android_screen", "{}"); assertTrue("$pkg: $r", r.startsWith("BLOCKED"))
            assertTrue(call("android_click", """{"number":1}""").startsWith("BLOCKED")); assertTrue(call("android_type", """{"text":"x"}""").startsWith("BLOCKED"))
        }
        assertTrue("going back from a blocked screen is still allowed", call("android_press", """{"button":"back"}""").contains("Done."))
        assertTrue(AndroidControl.blocked("com.android.vending") && !AndroidControl.blocked("com.whatsapp"))
    }

    @Test fun the_screen_text_is_cut_and_limited_for_a_small_context() {
        val big = FakeScreen(root = node(kids = (1..400).map { node("Item number $it with some words to fill the line", click = true) }))
        val out = AndroidControl.render(big.snapshot())
        assertTrue(out.length <= AndroidControl.MAX_CHARS + 80 && out.contains("[cut") || out.contains("more elements not shown"))
        assertFalse(out.contains("[141]"))
        assertEquals("The screen of x has nothing readable.", AndroidControl.render(ScreenSnapshot("x", null)))
    }

    @Test fun a_picture_of_the_screen_is_saved_as_an_attachment_and_failures_are_explained() {
        val bmp = android.graphics.Bitmap.createBitmap(40, 40, android.graphics.Bitmap.Config.ARGB_8888)
        val bytes = java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        AndroidControl.backend = FakeScreen(root = node("hi"), shot = Result.success(bytes))
        val c = ctx(); val r = call("android_screen", """{"mode":"picture"}""", c)
        assertTrue(r, r.contains("A screenshot of com.chat.app was taken")); assertEquals("image", c.produced.single().kind); assertTrue(java.io.File(c.produced.single().path).length() > 0)
        AndroidControl.backend = FakeScreen(root = node("hi"), shot = Result.failure(IllegalStateException("This screen is protected (a secure window), so it cannot be captured.")))
        assertTrue(call("android_screen", """{"mode":"picture"}""").contains("protected"))
    }

    @Test fun workers_and_plan_mode_cannot_operate_the_phone() {
        val worker = ToolCtx(app, "c", "t", app.newCloudSession(), java.io.File(app.filesDir, "o"), readOnly = true)
        assertTrue(runBlocking { Tools.execute(worker, "android_click", """{"number":1}""") }.startsWith("ERROR"))
        val plan = ToolCtx(app, "c", "t", app.newCloudSession(), java.io.File(app.filesDir, "o"), plan = true)
        assertTrue(runBlocking { Tools.execute(plan, "android_screen", "{}") }.startsWith("ERROR: PLAN MODE"))
        assertTrue(screen.log.isEmpty())
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AndroidIntentToolTest {
    private lateinit var app: com.aura.agent.App
    private val asked = ArrayList<Pair<String, String>>()
    private fun ctx(approve: Boolean = true) = ToolCtx(app, "c", "t", app.newCloudSession(), java.io.File(app.filesDir, "o"), approve = { t, d -> asked += t to d; approve })
    private fun call(name: String, args: String, c: ToolCtx = ctx()) = runBlocking { Tools.execute(c, name, args) }

    @Before fun setUp() { app = Env.setup(Mock().start()); asked.clear(); app.store.setGuardrails(true); app.foreground = true }

    private fun lastIntent() = shadowOf(app).nextStartedActivity

    @Test fun intents_prepare_things_for_the_user_and_nothing_calls_or_sends_by_itself() {
        assertTrue(call("android_intent", """{"kind":"dial","value":"+91 98765 43210"}""").contains("opened now"))
        lastIntent().let { assertEquals(Intent.ACTION_DIAL, it.action); assertEquals("tel:+919876543210", it.dataString) }
        call("android_intent", """{"kind":"sms","value":"98765 43210","text":"on my way"}""").let { assertTrue(it, it.contains("Message draft")) }
        lastIntent().let { assertEquals(Intent.ACTION_SENDTO, it.action); assertEquals("on my way", it.getStringExtra("sms_body")) }
        call("android_intent", """{"kind":"email","value":"a@b.com","text":"Hello\n\nBody text"}""")
        lastIntent().let { assertEquals("mailto:a@b.com", it.dataString); assertEquals("Hello", it.getStringExtra(Intent.EXTRA_SUBJECT)); assertEquals("Body text", it.getStringExtra(Intent.EXTRA_TEXT)) }
        call("android_intent", """{"kind":"alarm","hour":7,"minute":30,"text":"gym"}"""); lastIntent().let { assertEquals(android.provider.AlarmClock.ACTION_SET_ALARM, it.action); assertEquals(7, it.getIntExtra(android.provider.AlarmClock.EXTRA_HOUR, -1)) }
        call("android_intent", """{"kind":"timer","seconds":90}"""); assertEquals(90, lastIntent().getIntExtra(android.provider.AlarmClock.EXTRA_LENGTH, -1))
        call("android_intent", """{"kind":"map","value":"Shaniwar Wada Pune"}"""); assertTrue(lastIntent().dataString!!.startsWith("geo:0,0?q="))
        assertTrue(asked.all { it.first.isNotBlank() } && asked.size == 6)
    }

    @Test fun bad_input_wrong_schemes_and_a_no_from_the_user_start_nothing() {
        for (a in listOf("""{"kind":"dial","value":"abc"}""", """{"kind":"view","value":"intent://x#Intent;end"}""", """{"kind":"view","value":"file:///sdcard/x"}""", """{"kind":"email","value":"nobody"}""", """{"kind":"alarm","hour":25,"minute":0}""", """{"kind":"timer","seconds":0}""", """{"kind":"call","value":"112"}""", """{"kind":"sms","value":"x"}"""))
            assertTrue(a + " -> " + call("android_intent", a), call("android_intent", a).startsWith("ERROR"))
        assertTrue(call("android_intent", """{"kind":"dial","value":"112"}""", ctx(approve = false)).startsWith("DENIED"))
        assertNull("nothing was started", shadowOf(app).nextStartedActivity)
    }

    @Test fun apps_are_found_by_name_asked_about_and_the_blocked_ones_refused() {
        val pm = shadowOf(app.packageManager)
        pm.addActivityIfNotPresent(android.content.ComponentName("com.whatsapp", "com.whatsapp.Main"))
        pm.addIntentFilterForActivity(android.content.ComponentName("com.whatsapp", "com.whatsapp.Main"), android.content.IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        val ri = ResolveInfo().apply { activityInfo = ActivityInfo().apply { packageName = "com.whatsapp"; name = "com.whatsapp.Main"; nonLocalizedLabel = "WhatsApp" }; nonLocalizedLabel = "WhatsApp" }
        pm.addResolveInfoForIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), ri)
        pm.addResolveInfoForIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), ResolveInfo().apply { activityInfo = ActivityInfo().apply { packageName = "com.android.settings"; name = "S"; nonLocalizedLabel = "Settings" }; nonLocalizedLabel = "Settings" })
        assertTrue(call("android_open_app", """{"app":"Settings"}""").startsWith("BLOCKED"))
        assertTrue(call("android_open_app", """{"app":"nothing like it"}""").startsWith("ERROR: no app named"))
        assertTrue(call("android_open_app", """{"app":"whatsapp"}""", ctx(approve = false)).startsWith("DENIED"))
        assertEquals("Open the app WhatsApp", asked.last().first)
    }
}
