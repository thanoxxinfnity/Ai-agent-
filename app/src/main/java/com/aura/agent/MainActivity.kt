package com.aura.agent

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.aura.agent.ui.AuraTheme
import com.aura.agent.ui.MainScreen
import com.aura.agent.ui.tapEndsSelection

class MainActivity : ComponentActivity() {
    private val vm: MainVM by viewModels()

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 29) window.decorView.isForceDarkAllowed = false
        enableEdgeToEdge()
        // a share or a shortcut is handled once, not again when the screen turns
        handle(intent, fresh = savedInstanceState == null)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)

        setContent {
            val theme by vm.store.theme.collectAsState()
            // a wallpaper decides light or dark text itself, so it can always be read
            val wantDark = when (theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
            val scene = com.aura.agent.ui.rememberScene(vm, wantDark)
            val dark = scene.dark ?: wantDark
            val view = LocalView.current
            SideEffect {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            val sketch = com.aura.agent.ui.drawnLook(vm)
            com.aura.agent.ui.WithAppLanguage(vm) {
                AuraTheme(dark, wallpaper = scene.mode != "default", fire = scene.mode == "destroyed", sketch = sketch) {
                    androidx.compose.runtime.CompositionLocalProvider(com.aura.agent.ui.LocalScene provides scene, com.aura.agent.ui.LocalAnswerFont provides com.aura.agent.ui.answerFont(scene.mode)) { Box(Modifier.fillMaxSize().tapEndsSelection()) { MainScreen(vm) } }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    internal fun handle(i: Intent?, fresh: Boolean = true) {
        i ?: return
        i.getStringExtra("chatId")?.let { vm.openChat(it) }
        if (!fresh) return
        when (i.action) {
            // text, a link, pictures or files shared from another app: a new chat with them in the message box
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                val text = listOfNotNull(i.getStringExtra(Intent.EXTRA_SUBJECT), i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString())
                    .map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n")
                val uris = if (i.action == Intent.ACTION_SEND) listOfNotNull(androidx.core.content.IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, android.net.Uri::class.java))
                    else androidx.core.content.IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, android.net.Uri::class.java).orEmpty()
                if (text.isNotEmpty() || uris.isNotEmpty()) vm.shareIn(text, uris.take(10))
            }
            App.ACTION_NEW_CHAT -> vm.openChat(null)
            App.ACTION_DICTATE -> { vm.openChat(null); vm.dictateRequest.value = true }
        }
    }
}
