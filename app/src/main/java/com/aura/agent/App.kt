package com.aura.agent

import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.Manifest
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.room.Room
import com.aura.agent.data.withList
import com.aura.agent.agent.AgentRunner
import com.aura.agent.agent.CloudSession
import com.aura.agent.data.AppDb
import com.aura.agent.data.Store
import com.aura.agent.net.Llm
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicBoolean

class App : Application() {
    /** long-press on the app icon: New chat and Dictate */
    private fun shortcuts() = runCatching {
        fun one(id: String, label: String, icon: Int, action: String) = androidx.core.content.pm.ShortcutInfoCompat.Builder(this, id)
            .setShortLabel(label).setLongLabel(label).setIcon(androidx.core.graphics.drawable.IconCompat.createWithResource(this, icon))
            .setIntent(android.content.Intent(this, MainActivity::class.java).setAction(action).addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)).build()
        androidx.core.content.pm.ShortcutManagerCompat.setDynamicShortcuts(this, listOf(
            one("new_chat", "New chat", R.drawable.ic_shortcut_chat, ACTION_NEW_CHAT),
            one("dictate", "Dictate", R.drawable.ic_shortcut_mic, ACTION_DICTATE),
        ))
    }

    lateinit var db: AppDb
    lateinit var store: Store
    lateinit var extras: com.aura.agent.data.Extras
    /** each chat's task list (the AI's plan for long work, and the user's own tasks) */
    lateinit var tasks: com.aura.agent.data.ChatTasks
    lateinit var mcp: com.aura.agent.agent.McpHub
    lateinit var runner: AgentRunner
    /** answers made in the user's Cloud Agent Gateway while the phone is offline or closed */
    val cloud: com.aura.agent.agent.CloudTasks by lazy { com.aura.agent.agent.CloudTasks(this) }
    val window: com.aura.agent.agent.SandboxWindow by lazy { com.aura.agent.agent.SandboxWindow(this) }
    /** the 3D studio: headless Blender and Godot on the user's own machine */
    val studio: com.aura.agent.agent.StudioHub by lazy { com.aura.agent.agent.StudioHub(this) }
    /** the user's sandboxes when there is more than one: which chat works where, and the question "which sandbox?" */
    val sandboxes: com.aura.agent.agent.SandboxPool by lazy { com.aura.agent.agent.SandboxPool(this) }
    lateinit var voice: com.aura.agent.agent.Voice
    /** local full-text memory: finds the facts and past sessions that match what the user says now */
    val memoryStore: com.aura.agent.data.MemoryStore by lazy { com.aura.agent.data.MemoryStore(this) }
    var geminiBase = com.aura.agent.net.GeminiTts.BASE
    var vercelBase = "https://api.vercel.com"
    var vercelPollMs = 3000L
    @Volatile var foreground = false

    override fun onCreate() {
        super.onCreate()
        com.aura.agent.net.CloudClient.bundledScript = { runCatching { assets.open("cloud/exec_server.py").bufferedReader().readText() }.getOrNull() }
        com.aura.agent.agent.StudioHub.SETUP_SCRIPT = { runCatching { assets.open("cloud/studio_setup.sh").bufferedReader().readText() }.getOrNull() }
        com.aura.agent.agent.StudioHub.APK_TOOL = { runCatching { assets.open("cloud/aura_apk.sh").bufferedReader().readText() }.getOrNull() }
        com.aura.agent.agent.StudioHub.GAME_TOOL = { runCatching { assets.open("cloud/aura_game.sh").bufferedReader().readText() }.getOrNull() }
        com.aura.agent.data.StudioSkills.read = { id -> runCatching { assets.open("skills/$id.md").bufferedReader().readText() }.getOrNull() }
        com.aura.agent.net.TermBridges.relayScript = { runCatching { assets.open("cloud/aura_relay.py").bufferedReader().readText() }.getOrNull() }
        com.aura.agent.net.LiveSearch.key = { extras.envVars.value.firstOrNull { it.name == com.aura.agent.net.LiveSearch.KEY }?.value.orEmpty() }
        com.aura.agent.net.Gateway.bundledScript = { runCatching { assets.open("cloud/aura_gateway.js").bufferedReader().readText() }.getOrNull() }
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                java.io.File(filesDir, "last_crash.txt").writeText(
                    "Thread: ${t.name}\nAndroid ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}) ${android.os.Build.MODEL}\n\n" + android.util.Log.getStackTraceString(e)
                )
            }
            prev?.uncaughtException(t, e)
        }
        db = Room.databaseBuilder(this, AppDb::class.java, "aura.db").addMigrations(AppDb.MIGRATION_1_2, AppDb.MIGRATION_2_3, AppDb.MIGRATION_3_4, AppDb.MIGRATION_4_5, AppDb.MIGRATION_5_6).fallbackToDestructiveMigration().build()
        store = Store(this)
        extras = com.aura.agent.data.Extras(this)
        tasks = com.aura.agent.data.ChatTasks(java.io.File(filesDir, "tasks"))
        com.aura.agent.agent.SlashCommands.custom = { extras.myCommands.value }
        // the Blender and Godot skills are offered only while a 3D studio is set in Settings
        store.extraSkills = { (if (extras.studio() != null) com.aura.agent.data.StudioSkills.ALL else emptyList()) + com.aura.agent.data.StudioSkills.GENERAL }
        mcp = com.aura.agent.agent.McpHub(extras)
        com.aura.agent.net.Llm.onWireLearned = { id, wire -> store.setWire(id, wire) }
        val net = getSystemService(android.net.ConnectivityManager::class.java)
        val router = com.aura.agent.net.AuraRouter(assets.open("providers.json").bufferedReader().readText(), getSharedPreferences("aura_router", MODE_PRIVATE), agent = "AuraAndroid/" + BuildConfig.VERSION_NAME,
            online = { runCatching { net.getNetworkCapabilities(net.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true }.getOrDefault(true) })
        com.aura.agent.net.AuraRouter.shared = router
        runner = AgentRunner(this)
        // "Zauric 1.0 connecting..." under the status while it looks for an answer
        appScope.launch { var mine = false; router.note.collect { n -> if (n.isNotBlank() && runner.active.value.isNotEmpty()) { runner.statusDetail.value = n; mine = true } else if (mine) { runner.statusDetail.value = ""; mine = false } } }
        appScope.launch { kotlinx.coroutines.delay(8_000); if (updateRoutes) runCatching { router.update() } }
        voice = com.aura.agent.agent.VoiceEngine(this, store, base = { geminiBase }, style = { extras.voiceStyle.value })
        // passing copies and files of long-gone chats do not pile up
        appScope.launch { kotlinx.coroutines.delay(20_000); runCatching { com.aura.agent.agent.PhoneStorage.clean(this@App) } }
        // the floating bubble comes back after a restart, but only when the user switched it on and allowed it
        if (extras.bubbleOn.value) runCatching { com.aura.agent.agent.OverlayService.sync(this) }
        // messages kept while there was no network go out as soon as there is one
        // Blender and Godot on the 3D studio: a look for new versions once a day (the studio downloads them, not the phone)
        appScope.launch { kotlinx.coroutines.delay(45_000); runCatching { studio.autoUpdate() } }
        // every sandbox and studio the user connects gets this app's newest tools by itself, a moment after it was saved
        if (android.os.Build.FINGERPRINT != "robolectric") appScope.launch {
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            kotlinx.coroutines.flow.combine(extras.sandboxUrl, extras.extraSandboxes, extras.studioUrl) { a, b, c -> Triple(a, b.map { it.url }, c) }
                .debounce(5_000).distinctUntilChanged().collect { runCatching { window.syncTools() } }
        }
        if (extras.offlineChats.value.isNotEmpty()) com.aura.agent.agent.OfflineSend.listen(this)
        shortcuts()
        appScope.launch { CloudSession.recover(store, ::codespacePat) }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_RUN, "Background work", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_DONE, "Finished replies", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_ASK, "Approval requests", NotificationManager.IMPORTANCE_HIGH))
        // shown only while the phone makes calls for a sandbox that cannot: kept quiet (no status bar icon, not on the lock screen)
        nm.createNotificationChannel(NotificationChannel(CH_HELP, "Sandbox helper", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Shown only while your phone does something for your sandbox that it cannot do itself"
            lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET
        })
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { foreground = true; refreshModels(false); appScope.launch { runCatching { com.aura.agent.agent.Tandem.wake(this@App) } } }
            override fun onStop(owner: LifecycleOwner) { foreground = false }
        })
    }

    fun takeCrash(): String? = runCatching {
        val f = java.io.File(filesDir, "last_crash.txt")
        if (f.exists()) f.readText().also { f.delete() } else null
    }.getOrNull()

    /** Each user's own Codespace token lives only on their device (encrypted). Nothing secret is sent to Supabase. */
    suspend fun codespacePat(): String? = store.codespacePat.value.takeIf { it.isNotBlank() }

    private fun workspaceFiles(): Map<String, String> = mapOf(
        ".devcontainer/devcontainer.json" to assets.open("cloud/devcontainer.json").bufferedReader().readText(),
        ".aura/exec_server.py" to assets.open("cloud/exec_server.py").bufferedReader().readText(),
    )

    // overridable so tests can point the cloud client at a mock server
    var cloudApi = "https://api.github.com"
    var cloudPortUrl: (String, Int) -> String = { n, p -> "https://$n-$p.app.github.dev" }
    var cloudPollMs = 5000L
    /** the built-in model's list of endpoints is looked up once a day (never from a unit test) */
    var updateRoutes = android.os.Build.FINGERPRINT != "robolectric"

    /**
     * The cloud tools of one run. With [chatId], the chat's own sandbox is used; when more than one is connected and that one is not
     * free, [ask] lets the user choose at the first cloud step (without it, the chat's own one or the first is used).
     */
    fun newCloudSession(chatId: String? = null, ask: Boolean = true) = CloudSession(
        store, ::codespacePat, ::workspaceFiles, cloudApi, cloudPortUrl, cloudPollMs,
        sandboxUrlProvider = { extras.sandboxUrl.value },
        sandboxAuthProvider = { extras.sandboxUser.value.takeIf { it.isNotBlank() }?.let { it to extras.sandboxPass.value } },
        sandboxKeysProvider = { com.aura.agent.agent.SandboxKeys.env(com.aura.agent.agent.SandboxKeys.of(this)) },
        sandboxPick = {
            when {
                chatId == null -> extras.allSandboxes().firstOrNull()
                ask -> sandboxes.forChat(chatId)
                else -> sandboxes.of(chatId) ?: extras.allSandboxes().firstOrNull()
            }
        },
        onSandbox = { id, on -> if (chatId != null) { if (on) sandboxes.hold(id, chatId) else sandboxes.release(id, chatId) } },
    )

    private val refreshing = AtomicBoolean(false)
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> android.util.Log.e("Zauric", "background error", e) })

    /** Work that should finish even when the screen that asked for it is closed (titles, summaries). */
    fun background(block: suspend () -> Unit) { appScope.launch { block() } }

    /** the same, with the job, for work that is followed or stopped later */
    fun launch(block: suspend () -> Unit): kotlinx.coroutines.Job = appScope.launch { block() }

    /** Re-reads every provider's model list so new or removed models show up without manual work. */
    fun refreshModels(force: Boolean) {
        if (!force && System.currentTimeMillis() - store.modelsRefreshedAt < 6 * 3600_000L) return
        if (!refreshing.compareAndSet(false, true)) return
        appScope.launch {
            try {
                for (p in store.providers.value) {
                    val full = runCatching { withTimeout(20_000) { Llm.listModelsFull(p) } }.getOrNull()
                    if (full == null || full.models.isEmpty()) continue
                    val cur = store.providers.value.firstOrNull { it.id == p.id } ?: continue
                    val next = cur.withList(full)
                    store.saveProviders(store.providers.value.map { if (it.id == p.id) next else it })
                    // chosen "free only" and the model in use now costs money: go on with one that is still chosen
                    if (store.activeProvider.value == p.id && store.activeModel.value in next.skipped && next.defaultModel.isNotBlank()) store.select(p.id, next.defaultModel)
                }
                store.modelsRefreshedAt = System.currentTimeMillis()
            } finally {
                refreshing.set(false)
            }
        }
    }

    fun notifyApproval(chatId: String, title: String, heading: String = "Zauric needs your approval") {
        if (foreground) return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val open = Intent(this, MainActivity::class.java).putExtra("chatId", chatId).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = PendingIntent.getActivity(this, ("ask" + chatId).hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(this, CH_ASK).setSmallIcon(R.drawable.ic_sparkle)
            .setContentTitle(heading).setContentText(title.take(120)).setStyle(NotificationCompat.BigTextStyle().bigText(title.take(400))).setContentIntent(pi).setAutoCancel(true).build()
        getSystemService(NotificationManager::class.java).notify(("ask" + chatId).hashCode(), n)
    }

    fun clearApprovalNotification(chatId: String) {
        getSystemService(NotificationManager::class.java).cancel(("ask" + chatId).hashCode())
    }

    fun notifyDone(chatId: String, title: String, text: String) {
        if (foreground) return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val open = Intent(this, MainActivity::class.java).putExtra("chatId", chatId).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = PendingIntent.getActivity(this, chatId.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(this, CH_DONE)
            .setSmallIcon(R.drawable.ic_sparkle)
            .setContentTitle(title.ifBlank { "Zauric" })
            .setContentText(text.replace('\n', ' ').take(140))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(600)))
            .setContentIntent(pi).setAutoCancel(true).build()
        getSystemService(NotificationManager::class.java).notify(chatId.hashCode(), n)
    }

    companion object {
        /** the app shortcuts (long-press the icon): a new chat, or a new chat that listens at once */
        const val ACTION_NEW_CHAT = "com.aura.agent.NEW_CHAT"
        const val ACTION_DICTATE = "com.aura.agent.DICTATE"
        const val CH_RUN = "run"
        const val CH_DONE = "done"
        const val CH_ASK = "ask"
        const val CH_HELP = "sandbox_help"
    }
}
