package com.aura.agent.agent

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.aura.agent.App
import com.aura.agent.R
import com.aura.agent.data.Attachments
import com.aura.agent.data.ChatEntity
import com.aura.agent.data.Ids
import com.aura.agent.data.MessageEntity
import kotlinx.coroutines.*

/** What happens when the bubble is tapped: take a screenshot, put it in a chat with the question and let the model answer. Kept apart from the views so it can be tested. */
object ScreenAsk {
    const val DEFAULT_QUESTION = "Look at my screen. Tell me briefly what is on it and what I can do next. If something is asked or needs a reply, help me with it."
    private const val CHAT_REUSE_MS = 30 * 60_000L

    /** Takes the screenshot, starts the answer and returns the chat id, or a message for the user when it cannot be done. */
    suspend fun start(app: App, question: String = DEFAULT_QUESTION, backend: ScreenBackend? = AndroidControl.backend): Pair<String?, String?> {
        val be = backend ?: return null to "Zauric's accessibility service is off. Switch it on in Settings > Control other apps."
        val jpeg = be.screenshot().getOrElse { return null to (it.message ?: "The screenshot failed.") }
        val att = ScreenPicture.save(app, jpeg) ?: return null to "The screenshot could not be saved."
        val dao = app.db.dao()
        val reuse = app.extras.bubbleChat().takeIf { it.isNotBlank() }?.let { dao.chat(it) }?.takeIf { System.currentTimeMillis() - it.updatedAt < CHAT_REUSE_MS }
        val chatId = reuse?.id ?: Ids.id().also { dao.upsertChat(ChatEntity(it, "Screen help", Ids.now(), Ids.now(), titled = true)); app.extras.setBubbleChat(it) }
        if (app.runner.isActive(chatId)) return chatId to "Zauric is still answering the last screenshot."
        dao.upsertMessage(MessageEntity(Ids.id(), chatId, "user", question, Ids.now(), attachments = Attachments.toJson(listOf(att))))
        dao.touch(chatId, Ids.now())
        app.runner.start(chatId)
        AgentService.start(app)
        return chatId to null
    }

    /** Waits for the run to finish and returns the last answer (or null after [timeoutMs]). */
    suspend fun answer(app: App, chatId: String, timeoutMs: Long = 120_000): String? {
        val end = System.currentTimeMillis() + timeoutMs
        delay(400)
        while (System.currentTimeMillis() < end && app.runner.isActive(chatId)) delay(300)
        return app.db.dao().messagesOnce(chatId).lastOrNull { it.role == "assistant" && it.content.isNotBlank() }?.content
    }
}

/**
 * The floating bubble: one small round button that stays above other apps. A tap asks about the current screen; dragging moves it; a long press closes it.
 * It exists only while the user has switched it on in Settings and allowed "display over other apps", and it does nothing until tapped.
 */
class OverlayService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val main = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var bubble: ImageView? = null
    private var card: View? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as App
        if (!canDraw(this) || !app.extras.bubbleOn.value) { stopSelf(); return START_NOT_STICKY }
        try { ServiceCompat.startForeground(this, NOTIF_ID, notification(), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0) } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
        if (bubble == null) addBubble()
        return START_STICKY
    }

    private fun notification(): Notification {
        val stop = android.app.PendingIntent.getService(this, 3, Intent(this, OverlayService::class.java).setAction(ACTION_STOP), android.app.PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, App.CH_RUN).setSmallIcon(R.drawable.ic_sparkle).setContentTitle("Zauric bubble is on")
            .setContentText("Tap the bubble to ask about your screen").setOngoing(true).setSilent(true).addAction(0, "Turn off", stop).build()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun params(w: Int, h: Int, gravity: Int = Gravity.TOP or Gravity.START) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT,
    ).also { it.gravity = gravity }

    private fun addBubble() {
        val w = getSystemService(WINDOW_SERVICE) as WindowManager; wm = w
        val size = dp(52)
        val v = ImageView(this).apply {
            setImageResource(R.drawable.ic_sparkle); setColorFilter(Color.WHITE); setPadding(dp(13), dp(13), dp(13), dp(13))
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFC96442.toInt()) }
            elevation = dp(6).toFloat(); alpha = 0.92f; contentDescription = "Zauric: ask about this screen"
        }
        val lp = params(size, size).also { it.x = dp(8); it.y = dp(220) }
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false; var downAt = 0L
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false; downAt = System.currentTimeMillis(); true }
                MotionEvent.ACTION_MOVE -> {
                    if (Math.abs(e.rawX - downX) > dp(6) || Math.abs(e.rawY - downY) > dp(6)) moved = true
                    if (moved) { lp.x = startX + (e.rawX - downX).toInt(); lp.y = startY + (e.rawY - downY).toInt(); runCatching { w.updateViewLayout(v, lp) } }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) { if (System.currentTimeMillis() - downAt > 700) closeBubble() else onTap() }
                    true
                }
                else -> false
            }
        }
        runCatching { w.addView(v, lp); bubble = v }
    }

    private fun closeBubble() { (application as App).extras.setBubbleOn(false); stopSelf() }

    private fun onTap() {
        val app = application as App
        hideCard()
        val b = bubble ?: return
        b.visibility = View.INVISIBLE   // not in the picture
        scope.launch {
            delay(180)
            val (chat, problem) = withContext(Dispatchers.IO) { ScreenAsk.start(app) }
            b.visibility = View.VISIBLE
            if (chat == null || problem != null) { showCard(problem ?: "Something went wrong."); return@launch }
            showCard("Looking at your screen...")
            val text = withContext(Dispatchers.IO) { ScreenAsk.answer(app, chat) }
            showCard(text ?: "No answer yet. It will be in the chat \"Screen help\".")
        }
    }

    private fun showCard(text: String) {
        hideCard()
        val w = wm ?: return
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(12))
            background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(0xF2262624.toInt()); setStroke(dp(1), 0xFF3A3A37.toInt()) }
        }
        val tv = TextView(this).apply { this.text = text; setTextColor(0xFFEDEBE6.toInt()); textSize = 15f; setLineSpacing(0f, 1.15f) }
        box.addView(ScrollView(this).apply { addView(tv) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        box.addView(TextView(this).apply { this.text = "Close"; setTextColor(0xFFC96442.toInt()); textSize = 14f; setPadding(0, dp(10), 0, 0); setOnClickListener { hideCard() } })
        val lp = params(dp(300).coerceAtMost(resources.displayMetrics.widthPixels - dp(24)), dp(260), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).also { it.y = dp(90) }
        runCatching { w.addView(box, lp); card = box }
    }

    private fun hideCard() { card?.let { runCatching { wm?.removeView(it) } }; card = null }

    override fun onDestroy() {
        hideCard(); bubble?.let { runCatching { wm?.removeView(it) } }; bubble = null; scope.cancel(); super.onDestroy()
    }

    companion object {
        const val NOTIF_ID = 43
        const val ACTION_STOP = "com.aura.agent.BUBBLE_STOP"
        fun canDraw(ctx: Context) = Settings.canDrawOverlays(ctx)

        /** Starts or stops the bubble to match the setting and the permission. Safe to call any time. */
        fun sync(app: App) {
            val want = app.extras.bubbleOn.value && canDraw(app)
            runCatching {
                if (want) ContextCompat.startForegroundService(app, Intent(app, OverlayService::class.java))
                else app.stopService(Intent(app, OverlayService::class.java))
            }
        }
    }
}
