package com.aura.agent.agent

import android.content.ClipData
import android.content.Context
import com.aura.agent.App
import com.aura.agent.net.ToolDef
import com.aura.agent.net.YouTube
import com.aura.agent.net.YtException
import kotlinx.serialization.json.*

/**
 * Tools that run inside the phone itself: no server, no codespace, no MCP. Each one is small and only uses what Android already
 * has, so it works on a 4 GB phone and offline-first (only youtube_info needs the internet). Shown in Settings > MCP under
 * "On this phone", and offered to the AI next to the MCP tools.
 */
object LocalTools {
    class Tool(val def: ToolDef, val label: String, val readOnly: Boolean, val exec: suspend (ToolCtx, JsonObject) -> String) {
        val name get() = def.name
    }

    private fun prop(type: String, desc: String) = buildJsonObject { put("type", type); put("description", desc) }
    private fun schema(required: List<String>, vararg props: Pair<String, JsonObject>) = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { props.forEach { (k, v) -> put(k, v) } }
        putJsonArray("required") { required.forEach { add(it) } }
    }
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    val all: List<Tool> = listOf(
        Tool(
            ToolDef(
                "youtube_info",
                "Read a YouTube video: its title, channel, length, description and the full transcript of what is said in it (from its captions). " +
                    "Use it whenever the user mentions a YouTube video you have not read yet, then answer from the transcript (quote the [m:ss] times). " +
                    "Links in the user's message are usually read for you already: look for the result above before calling this.",
                schema(listOf("url"), "url" to prop("string", "The video link (youtube.com/watch?v=..., youtu.be/..., /shorts/...) or its 11-character id"),
                    "language" to prop("string", "Preferred caption language code, for example hi or en (optional)")),
            ),
            "Reading the YouTube video", readOnly = true,
        ) { ctx, a -> youtube(ctx.app, a.s("url").orEmpty(), a.s("language"), ctx.onStatus) },
        Tool(
            ToolDef("phone_status", "This phone right now: battery level and charging, free storage, free memory (RAM), network (Wi-Fi, mobile data, offline), local time and time zone, Android version and model.", schema(emptyList())),
            "Checking the phone", readOnly = true,
        ) { ctx, _ -> phoneStatus(ctx.app) },
        Tool(
            ToolDef("clipboard_copy", "Put text on the phone's clipboard so the user can paste it anywhere (a command, an address, a reply). Tell them it is copied.", schema(listOf("text"), "text" to prop("string", "The text to copy"))),
            "Copying to the clipboard", readOnly = false,
        ) { ctx, a -> copy(ctx.app, a.s("text").orEmpty()) },
    )

    val NAMES: Set<String> = all.map { it.name }.toSet()
    val READ_ONLY: Set<String> = all.filter { it.readOnly }.map { it.name }.toSet()
    val defs: List<ToolDef> get() = all.map { it.def }
    fun label(name: String): String? = all.firstOrNull { it.name == name }?.label

    suspend fun run(ctx: ToolCtx, name: String, a: JsonObject): String {
        val t = all.firstOrNull { it.name == name } ?: return "ERROR: unknown local tool $name"
        if (ctx.readOnly && !t.readOnly) return "ERROR: workers are read-only and cannot use $name."
        return t.exec(ctx, a)
    }

    // ------------------------------------------------------------ YouTube

    /** the user's gateway for the YouTube backup: the Cloud Agent Gateway address, else their own sandbox (it passes /api/youtube on) */
    fun ytGateway(app: App): Pair<String, Pair<String, String>?>? {
        val gw = app.extras.gatewayUrl.value.trim()
        if (gw.isNotBlank()) return gw to app.cloud.login(gw)
        val sb = app.extras.sandboxUrl.value.trim()
        if (sb.isBlank()) return null
        val user = app.extras.sandboxUser.value
        return sb to (com.aura.agent.net.Gateway.login(sb) ?: if (user.isNotBlank()) user to app.extras.sandboxPass.value else null)
    }

    fun ytLangs(app: App, asked: String? = null): List<String> =
        listOfNotNull(asked?.trim()?.lowercase()?.takeIf { it.matches(Regex("[a-z]{2,3}(-[a-z0-9]+)?")) }, app.extras.language.value, "en").distinct()

    suspend fun youtube(app: App, url: String, language: String? = null, onStatus: (String) -> Unit = {}): String {
        val id = YouTube.videoId(url) ?: return "ERROR: that is not a YouTube video link. Give a link like https://www.youtube.com/watch?v=... or https://youtu.be/..."
        return try {
            val v = YouTube.read(id, YouTube.Options(app.extras.youtubeKey.value, ytLangs(app, language), ytGateway(app), onStatus))
            YouTube.describe(v)
        } catch (e: YtException) {
            "ERROR: could not read the YouTube video $id: ${e.message}" + if (e.network) " (the network looks slow or offline; it can be tried again)" else ""
        }
    }

    // ------------------------------------------------------------ the phone

    private fun gb(b: Long) = "%.1f GB".format(b / 1_073_741_824.0)

    fun phoneStatus(ctx: Context): String {
        val out = ArrayList<String>()
        runCatching {
            val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
            val level = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val charging = bm.isCharging
            if (level in 0..100) out += "Battery: $level%" + if (charging) ", charging" else ", not charging"
        }
        runCatching {
            val st = android.os.StatFs(ctx.filesDir.absolutePath)
            out += "Storage: ${gb(st.availableBytes)} free of ${gb(st.totalBytes)}"
        }
        runCatching {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            val mi = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            out += "Memory (RAM): ${gb(mi.availMem)} free of ${gb(mi.totalMem)}" + if (mi.lowMemory) " (low)" else ""
        }
        runCatching {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            out += "Network: " + when {
                caps == null -> "offline"
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                else -> "connected"
            } + if (caps != null && !caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) " (metered)" else ""
        }
        val tz = java.util.TimeZone.getDefault()
        out += "Local time: " + java.text.SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", java.util.Locale.ENGLISH).format(java.util.Date()) + " (${tz.id})"
        out += "Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}), ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
        return out.joinToString("\n")
    }

    private fun copy(ctx: Context, text: String): String {
        if (text.isEmpty()) return "ERROR: text required"
        if (text.length > 100_000) return "ERROR: the text is too long for the clipboard (over 100,000 characters)."
        return try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Aura", text))
            "Copied ${text.length} characters to the clipboard."
        } catch (e: Exception) { "ERROR: could not copy: ${e.message}" }
    }
}
