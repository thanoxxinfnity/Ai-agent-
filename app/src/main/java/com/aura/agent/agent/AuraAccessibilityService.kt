package com.aura.agent.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * Lets Zauric look at and operate other apps, only when the AI's tool asks and the user has switched this service on in the phone's
 * accessibility settings. It listens to no events at all (the settings file asks for window changes only, with a long delay), keeps nothing
 * in memory between calls and never records or stores what it reads.
 */
class AuraAccessibilityService : AccessibilityService(), ScreenBackend {
    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo = serviceInfo.apply { eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED; notificationTimeout = 1000 }
        AndroidControl.backend = this
        AndroidControl.touch()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // nothing to do: the service only works when a tool calls it. After a quiet while it can switch itself off (Settings > Android control).
        val idle = getSharedPreferences("aura_control", MODE_PRIVATE).getInt("idleOffMinutes", 0)
        if (idle > 0 && System.currentTimeMillis() - AndroidControl.lastUsed > idle * 60_000L && Build.VERSION.SDK_INT >= 24) { AndroidControl.backend = null; disableSelf() }
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean { if (AndroidControl.backend === this) AndroidControl.backend = null; return super.onUnbind(intent) }
    override fun onDestroy() { if (AndroidControl.backend === this) AndroidControl.backend = null; super.onDestroy() }

    // ---------------------------------------------------------------- reading

    private fun convert(n: AccessibilityNodeInfo?, depth: Int = 0, budget: IntArray = intArrayOf(400)): UiNode? {
        if (n == null || depth > 25 || budget[0] <= 0 || !n.isVisibleToUser) return null
        budget[0]--
        val kids = (0 until n.childCount).mapNotNull { convert(n.getChild(it), depth + 1, budget) }
        val node = UiNode(
            text = if (n.isPassword) "" else n.text?.toString().orEmpty().take(300), desc = n.contentDescription?.toString().orEmpty().take(200),
            id = n.viewIdResourceName.orEmpty(), cls = n.className?.toString().orEmpty(),
            clickable = n.isClickable || n.isLongClickable, editable = n.isEditable, password = n.isPassword, scrollable = n.isScrollable, children = kids,
        )
        @Suppress("DEPRECATION") n.recycle()
        return node
    }

    override fun snapshot(): ScreenSnapshot? {
        AndroidControl.touch()
        val root = rootInActiveWindow ?: return null
        val pkg = root.packageName?.toString().orEmpty()
        return try { ScreenSnapshot(pkg, convert(root)) } finally { @Suppress("DEPRECATION") root.recycle() }
    }

    private fun flat(root: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo>, depth: Int = 0) {
        if (depth > 25 || out.size > 400 || !root.isVisibleToUser) return   // an invisible element hides its children too, as in the snapshot
        out += root
        for (i in 0 until root.childCount) root.getChild(i)?.let { flat(it, out, depth + 1) }
    }

    /** the nodes in the same order the snapshot numbers the useful ones, so "[3]" means the same element in both */
    private fun usefulNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val all = ArrayList<AccessibilityNodeInfo>(); flat(root, all)
        return all.filter { n -> n.isPassword || !n.text.isNullOrBlank() || !n.contentDescription.isNullOrBlank() || n.isClickable || n.isLongClickable || n.isEditable || n.isScrollable }
    }

    // ---------------------------------------------------------------- doing

    override fun click(text: String?, id: String?, index: Int): String {
        AndroidControl.touch()
        val root = rootInActiveWindow ?: return "ERROR: no window is open to click in."
        if (AndroidControl.blocked(root.packageName?.toString().orEmpty())) return "BLOCKED: this app is one the AI may not control."
        val target: AccessibilityNodeInfo? = when {
            index > 0 -> usefulNodes(root).getOrNull(index - 1)
            !id.isNullOrBlank() -> root.findAccessibilityNodeInfosByViewId(id).firstOrNull() ?: root.findAccessibilityNodeInfosByViewId("${root.packageName}:id/$id").firstOrNull()
            !text.isNullOrBlank() -> root.findAccessibilityNodeInfosByText(text).firstOrNull { !it.isPassword }
            else -> null
        }
        if (target == null) return "ERROR: nothing on the screen matches. Read the screen again with android_screen and use a number from it."
        if (target.isPassword) return "BLOCKED: password fields are never touched."
        var n: AccessibilityNodeInfo? = target
        while (n != null && !n.isClickable) n = n.parent   // the words are often on a child of the thing that can be tapped
        val ok = (n ?: target).performAction(AccessibilityNodeInfo.ACTION_CLICK)
        return if (ok) "Clicked." else "ERROR: the element did not react to a click."
    }

    override fun type(text: String, index: Int?): String {
        AndroidControl.touch()
        val root = rootInActiveWindow ?: return "ERROR: no window is open."
        if (AndroidControl.blocked(root.packageName?.toString().orEmpty())) return "BLOCKED: this app is one the AI may not control."
        val field = if (index != null && index > 0) usefulNodes(root).getOrNull(index - 1) else root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: usefulNodes(root).firstOrNull { it.isEditable }
        if (field == null || !field.isEditable) return "ERROR: no text field to type into. Click a field first, or give the number of one from android_screen."
        if (field.isPassword) return "BLOCKED: password fields are never typed into by the AI. Ask the user to type it."
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return if (field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) "Typed." else "ERROR: the field did not accept the text."
    }

    override fun scroll(forward: Boolean): String {
        AndroidControl.touch()
        val root = rootInActiveWindow ?: return "ERROR: no window is open."
        val list = ArrayList<AccessibilityNodeInfo>().also { flat(root, it) }.firstOrNull { it.isScrollable } ?: return "ERROR: nothing on the screen scrolls."
        return if (list.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) "Scrolled." else "ERROR: could not scroll (already at the end?)."
    }

    override fun global(action: String): String {
        AndroidControl.touch()
        val a = when (action) { "back" -> GLOBAL_ACTION_BACK; "home" -> GLOBAL_ACTION_HOME; "recents" -> GLOBAL_ACTION_RECENTS; "notifications" -> GLOBAL_ACTION_NOTIFICATIONS; else -> return "ERROR: unknown action $action." }
        return if (performGlobalAction(a)) "Done." else "ERROR: the phone did not do it."
    }

    override suspend fun screenshot(): Result<ByteArray> {
        AndroidControl.touch()
        if (Build.VERSION.SDK_INT < 30) return Result.failure(IllegalStateException("Screenshots by accessibility need Android 11 or newer."))
        return shoot()
    }

    @androidx.annotation.RequiresApi(30)
    private suspend fun shoot(): Result<ByteArray> {
        return suspendCancellableCoroutine { cont ->
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val bmp = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                    result.hardwareBuffer.close()
                    if (bmp == null) { cont.resume(Result.failure(IllegalStateException("The screenshot could not be read."))); return }
                    val out = ByteArrayOutputStream(); bmp.compress(Bitmap.CompressFormat.JPEG, 85, out); bmp.recycle()
                    cont.resume(Result.success(out.toByteArray()))
                }
                override fun onFailure(errorCode: Int) { cont.resume(Result.failure(IllegalStateException(if (errorCode == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) "This screen is protected (a secure window), so it cannot be captured." else "The phone could not take a screenshot (code $errorCode)."))) }
            })
        }
    }
}
