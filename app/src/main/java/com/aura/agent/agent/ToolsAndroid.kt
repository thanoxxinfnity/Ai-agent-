package com.aura.agent.agent

import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*

/**
 * The AI operating the phone: opening apps and screens with intents (no special access needed), and, when the user has switched on Zauric's accessibility
 * service, reading the screen and tapping, typing and scrolling in other apps. Everything asks for approval, password fields are never read or typed
 * into, the phone's security and install screens are off limits, and nothing runs in the background between calls.
 */
object ToolsAndroid {
    val NAMES = setOf("android_open_app", "android_intent", "android_screen", "android_click", "android_type", "android_scroll", "android_press")
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.n(k: String) = (this[k] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt()

    private fun obj(vararg props: Pair<String, Pair<String, String>>, required: List<String> = emptyList()) = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { props.forEach { (k, v) -> putJsonObject(k) { put("type", v.first); put("description", v.second) } } }
        putJsonArray("required") { required.forEach { add(it) } }
    }

    val defs: List<com.aura.agent.net.ToolDef> = listOf(
        com.aura.agent.net.ToolDef("android_open_app", "Open an app on the user's phone by its name (for example \"WhatsApp\" or \"Maps\") or package. The user approves it.", obj("app" to ("string" to "App name or package"), required = listOf("app"))),
        com.aura.agent.net.ToolDef(
            "android_intent",
            "Open a screen in another app with an Android intent: a link, a phone dialer with a number (the user presses call), a message or email draft, a map, an alarm or timer, a web search. It prepares things for the user; it never calls, sends or buys by itself. The user approves it.",
            obj(
                "kind" to ("string" to "one of: view (a link), dial, sms, email, map, alarm, timer, search, share"),
                "value" to ("string" to "the link, phone number, address, text or search words"),
                "text" to ("string" to "message body, email subject and body separated by a blank line, or alarm label"),
                "hour" to ("number" to "alarm hour 0-23"), "minute" to ("number" to "alarm minute 0-59"), "seconds" to ("number" to "timer length in seconds"),
                required = listOf("kind"),
            ),
        ),
        com.aura.agent.net.ToolDef("android_screen", "Read what is on the phone's screen right now (the app and its visible buttons, texts and fields, numbered), or take a screenshot description when mode=picture. Needs Zauric's accessibility service switched on. The user approves the first read of a run. Password fields are hidden.", obj("mode" to ("string" to "elements (default) or picture"))),
        com.aura.agent.net.ToolDef("android_click", "Tap an element on the screen: give its number from android_screen, or its words (text) or id. Needs the accessibility service. The user approves.", obj("number" to ("number" to "element number from android_screen"), "text" to ("string" to "words of the element"), "id" to ("string" to "view id"))),
        com.aura.agent.net.ToolDef("android_type", "Type text into a field of another app: the focused one, or the field with the given number from android_screen. Never into password fields. The user approves and sees the text.", obj("text" to ("string" to "what to type"), "number" to ("number" to "field number from android_screen"), required = listOf("text"))),
        com.aura.agent.net.ToolDef("android_scroll", "Scroll the list on the screen forward (down) or backward (up).", obj("direction" to ("string" to "down (default) or up"))),
        com.aura.agent.net.ToolDef("android_press", "Press a system button: back, home, recents or notifications.", obj("button" to ("string" to "back, home, recents or notifications"), required = listOf("button"))),
    )

    /** the apps the phone can launch: label to package */
    private fun launchable(ctx: ToolCtx): List<Pair<String, String>> {
        val pm = ctx.app.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0).map { it.loadLabel(pm).toString() to it.activityInfo.packageName }.distinct()
    }

    private val ACCESS_OFF = "ERROR: Zauric's accessibility service is off. Ask the user to switch it on: phone Settings > Accessibility > Zauric (or Zauric Settings > Control other apps). It works only while it is on, and only when a tool asks."

    suspend fun run(ctx: ToolCtx, name: String, a: JsonObject): String = when (name) {
        "android_open_app" -> openApp(ctx, a.s("app").orEmpty().trim())
        "android_intent" -> intent(ctx, a)
        else -> screenTool(ctx, name, a)
    }

    private suspend fun openApp(ctx: ToolCtx, q: String): String {
        if (q.isBlank()) return "ERROR: app required."
        val apps = launchable(ctx)
        val hit = apps.firstOrNull { it.second.equals(q, true) } ?: apps.firstOrNull { it.first.equals(q, true) } ?: apps.filter { it.first.contains(q, true) }.minByOrNull { it.first.length }
            ?: return "ERROR: no app named \"$q\" on this phone." + if (apps.isNotEmpty()) " Some apps: " + apps.take(15).joinToString { it.first } else ""
        if (AndroidControl.blocked(hit.second)) return "BLOCKED: ${hit.first} is an app the AI may not open or control."
        if (ctx.store.guardrails.value && !ctx.approve("Open the app ${hit.first}", hit.second)) return "DENIED: the user did not allow opening ${hit.first}."
        val i = ctx.app.packageManager.getLaunchIntentForPackage(hit.second) ?: return "ERROR: ${hit.first} cannot be launched."
        return "${hit.first}: " + AndroidActions.launch(ctx.app, i, "Open ${hit.first}", hit.second)
    }

    private suspend fun intent(ctx: ToolCtx, a: JsonObject): String {
        val kind = a.s("kind")?.trim()?.lowercase().orEmpty(); val v = a.s("value").orEmpty().trim(); val text = a.s("text").orEmpty()
        val (title, i) = when (kind) {
            "view" -> { val u = Uri.parse(v); if (u.scheme != "http" && u.scheme != "https") return "ERROR: view only opens http and https links (use the other kinds for a phone number, map or message)."; "Open link" to Intent(Intent.ACTION_VIEW, u) }
            "dial" -> { if (!v.matches(Regex("""[+0-9 ()\-*#]{3,25}"""))) return "ERROR: that is not a phone number."; "Dial $v (you press call)" to Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + v.replace(" ", ""))) }
            "sms" -> { if (!v.matches(Regex("""[+0-9 ()\-]{3,25}"""))) return "ERROR: that is not a phone number."; "Message draft to $v" to Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + v.replace(" ", ""))).putExtra("sms_body", text) }
            "email" -> { if (!v.contains('@')) return "ERROR: that is not an email address."; "Email draft to $v" to Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$v")).putExtra(Intent.EXTRA_SUBJECT, text.substringBefore("\n\n")).putExtra(Intent.EXTRA_TEXT, text.substringAfter("\n\n", "")) }
            "map" -> { if (v.isBlank()) return "ERROR: an address or place is required."; "Show on the map: $v" to Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(v))) }
            "alarm" -> { val h = a.n("hour"); val m = a.n("minute"); if (h == null || m == null || h !in 0..23 || m !in 0..59) return "ERROR: hour (0-23) and minute (0-59) are required."; "Set an alarm for %02d:%02d".format(h, m) to Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, m).putExtra(AlarmClock.EXTRA_MESSAGE, text.take(60)) }
            "timer" -> { val s = a.n("seconds"); if (s == null || s !in 1..86_400) return "ERROR: seconds (1 to 86400) is required."; "Start a timer for $s seconds" to Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, s).putExtra(AlarmClock.EXTRA_MESSAGE, text.take(60)) }
            "search" -> { if (v.isBlank()) return "ERROR: search words required."; "Search the web for: $v" to Intent(Intent.ACTION_WEB_SEARCH).putExtra("query", v) }
            "share" -> { if (v.isBlank()) return "ERROR: the text to share is required."; "Share text" to Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, v), "Share") }
            else -> return "ERROR: kind must be one of view, dial, sms, email, map, alarm, timer, search, share."
        }
        if (ctx.store.guardrails.value && !ctx.approve(title, (v + (if (text.isNotBlank()) "\n" + text else "")).take(500))) return "DENIED: the user did not allow this."
        return "$title: " + AndroidActions.launch(ctx.app, i, title.take(60), v.take(100))
    }

    private suspend fun screenTool(ctx: ToolCtx, name: String, a: JsonObject): String {
        val be = AndroidControl.backend ?: return ACCESS_OFF
        val snap = be.snapshot()
        if (snap != null && AndroidControl.blocked(snap.pkg) && name != "android_press") return "BLOCKED: the open app (${snap.pkg}) is one the AI may not read or control: the phone's settings, installer and permission screens and Zauric itself."
        suspend fun ask(title: String, detail: String): Boolean = !ctx.store.guardrails.value || ctx.approve(title, detail)
        return when (name) {
            "android_screen" -> {
                if (!ctx.state.screenOk) {
                    if (!ask("Let the AI read your screen", "It will see what is on the screen of ${snap?.pkg ?: "the open app"} (texts and buttons; password fields are hidden) and the AI service that answers you receives it. This is asked once for this answer.")) return "DENIED: the user did not allow reading the screen."
                    ctx.state.screenOk = true
                }
                if (a.s("mode")?.lowercase() == "picture") {
                    val png = be.screenshot().getOrElse { return "ERROR: ${it.message}" }
                    val att = ScreenPicture.save(ctx.app, png) ?: return "ERROR: the picture could not be saved."
                    ctx.produced += att
                    "A screenshot of ${snap?.pkg ?: "the screen"} was taken and shown in the chat (${att.size / 1024} KB). Describe what matters from the elements list instead if you need exact words: call android_screen without mode."
                } else AndroidControl.render(snap ?: return "ERROR: nothing is readable right now (the screen is locked or the app hides its content).")
            }
            "android_click" -> {
                val idx = a.n("number") ?: 0; val text = a.s("text"); val id = a.s("id")
                if (idx <= 0 && text.isNullOrBlank() && id.isNullOrBlank()) return "ERROR: give the number from android_screen, or the words or id of the element."
                if (!ask("Tap in ${snap?.pkg ?: "an app"}", if (idx > 0) "Element number $idx" else (text ?: id).orEmpty())) return "DENIED: the user did not allow this tap."
                be.click(text, id, idx).also { delay(400) }
            }
            "android_type" -> {
                val t = a.s("text").orEmpty(); if (t.isEmpty()) return "ERROR: text required."
                if (t.length > 2000) return "ERROR: that is too long to type (2000 characters at most)."
                SecretScan.find(t)?.let { return "BLOCKED: the text contains $it. Secrets are never typed into apps by the AI." }
                if (!ask("Type in ${snap?.pkg ?: "an app"}", t.take(500))) return "DENIED: the user did not allow typing this."
                be.type(t, a.n("number"))
            }
            "android_scroll" -> be.scroll(a.s("direction")?.lowercase() != "up").also { delay(300) }
            else -> {
                val b = a.s("button")?.lowercase().orEmpty()
                if (b !in setOf("back", "home", "recents", "notifications")) return "ERROR: button must be back, home, recents or notifications."
                be.global(b).also { delay(300) }
            }
        }
    }
}

/** Saves a screenshot as an attachment (downscaled JPEG) so it shows in the chat and can be sent to a vision model. */
object ScreenPicture {
    fun save(app: com.aura.agent.App, jpeg: ByteArray): com.aura.agent.data.Attachment? = runCatching {
        val bytes = com.aura.agent.data.Attachments.prepareImage(jpeg)
        val f = java.io.File(app.filesDir, "attachments/screen-${System.currentTimeMillis()}.jpg").also { it.parentFile?.mkdirs(); it.writeBytes(bytes) }
        com.aura.agent.data.Attachment(f.name, "image/jpeg", f.length(), f.absolutePath, "image")
    }.getOrNull()
}
