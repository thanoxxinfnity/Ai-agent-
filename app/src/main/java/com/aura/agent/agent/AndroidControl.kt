package com.aura.agent.agent

/** One element of what is on the screen, reduced to what the AI needs: words, what it is, and what can be done with it. */
class UiNode(
    val text: String, val desc: String, val id: String, val cls: String,
    val clickable: Boolean, val editable: Boolean, val password: Boolean, val scrollable: Boolean,
    val children: List<UiNode> = emptyList(),
)

/** The screen at one moment: the app it belongs to and its elements. */
class ScreenSnapshot(val pkg: String, val root: UiNode?)

/** What can be done to another app's screen. The accessibility service implements it; tests use a fake. */
interface ScreenBackend {
    fun snapshot(): ScreenSnapshot?
    /** clicks the first element matching [text] (its words or description) or [id]; returns what happened */
    fun click(text: String?, id: String?, index: Int): String
    /** types into the focused field, or into the [index]th editable field */
    fun type(text: String, index: Int?): String
    fun scroll(forward: Boolean): String
    fun global(action: String): String
    /** a screenshot as JPEG bytes (Android 11 and newer), or an explanation when it cannot be taken */
    suspend fun screenshot(): Result<ByteArray>
}

/**
 * The link between the AI's tools and the accessibility service. The service registers itself here while the user has it switched on in the phone's
 * settings; when it is off, the tools say how to turn it on. Nothing runs in the background: the service does no work between tool calls.
 */
object AndroidControl {
    @Volatile var backend: ScreenBackend? = null
    @Volatile var lastUsed: Long = 0L

    fun touch() { lastUsed = System.currentTimeMillis() }

    const val MAX_NODES = 140
    const val MAX_CHARS = 6000

    /** screen elements as short numbered lines: "[3] button "Send" (click)"; password fields are hidden, secrets in text are masked */
    fun render(s: ScreenSnapshot): String {
        val root = s.root ?: return "The screen of ${s.pkg} has nothing readable."
        val lines = ArrayList<String>()
        var n = 0
        fun walk(node: UiNode, depth: Int) {
            if (n >= MAX_NODES) return
            val words = listOf(node.text, node.desc).map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(" / ")
            val useful = node.password || words.isNotEmpty() || node.clickable || node.editable || node.scrollable
            if (useful) {
                n++
                val kind = node.cls.substringAfterLast('.').lowercase().replace("view", "").ifBlank { "item" }
                val what = when {
                    node.password -> "password field (hidden)"
                    else -> (if (words.isNotEmpty()) "\"" + mask(words.take(160)) + "\"" else "(no text)") + (if (node.id.isNotBlank()) " id=${node.id.substringAfter(":id/")}" else "")
                }
                val acts = listOfNotNull(if (node.clickable) "click" else null, if (node.editable && !node.password) "type" else null, if (node.scrollable) "scroll" else null).joinToString("+")
                lines += "[$n] ${"  ".repeat(depth.coerceAtMost(4))}$kind $what" + if (acts.isNotEmpty()) " ($acts)" else ""
            }
            node.children.forEach { walk(it, depth + if (useful) 1 else 0) }
        }
        walk(root, 0)
        val out = "App: ${s.pkg}\n" + lines.joinToString("\n")
        return if (out.length > MAX_CHARS) out.take(MAX_CHARS) + "\n... [cut: scroll or look at a smaller part]" else out + if (n >= MAX_NODES) "\n... [more elements not shown]" else ""
    }

    /** text that looks like a key or a token is replaced, so the screen never carries a secret to the model */
    fun mask(text: String): String = if (SecretScan.find(text) != null) "[hidden: looks like a secret]" else text

    /** apps the AI may never control: the phone's security and install screens and Zauric itself */
    private val BLOCKED = listOf("com.android.settings", "com.google.android.packageinstaller", "com.android.packageinstaller", "com.android.permissioncontroller", "com.google.android.permissioncontroller", "com.aura.agent", "com.android.vending")
    fun blocked(pkg: String) = BLOCKED.any { pkg == it }
}
