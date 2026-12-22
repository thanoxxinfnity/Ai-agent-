package com.aura.agent.ui

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.aura.agent.App
import com.aura.agent.MainVM
import com.aura.agent.R
import com.aura.agent.Route
import com.aura.agent.agent.Panels
import com.aura.agent.data.PanelMeta

/**
 * A panel runs in a locked-down web view: JavaScript and its own page storage work, but there is no network, no file or content access,
 * no other pages and no pop-up windows, so a panel can only do what it shows.
 */
@SuppressLint("SetJavaScriptEnabled")
fun configurePanelWebView(w: WebView) {
    w.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        blockNetworkLoads = true
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(false)
        setGeolocationEnabled(false)
        builtInZoomControls = false
        mediaPlaybackRequiresUserGesture = true
    }
    w.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true   // a panel never leaves itself
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
            if (request.url.host.orEmpty().endsWith(".panel.invalid") && request.isForMainFrame) null else WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0)))
    }
}

@Composable
fun PanelsScreen(vm: MainVM) {
    val panels by vm.extras.panels.collectAsState()
    var deleting by remember { mutableStateOf<PanelMeta?>(null) }
    val app = LocalContext.current.applicationContext as App
    Column(Modifier.fillMaxSize().background(A.page).statusBarsPadding().navigationBarsPadding()) {
        TopBar("Panels", { vm.go(Route.Chat) })
        LazyColumn(Modifier.weight(1f).testTag("panels-list"), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 40.dp)) {
            item {
                Text("Panels are small apps Aura builds from your description: a habit tracker, an expense splitter, a workout log. They work offline and remember what you enter. Ask in a chat, for example \"make me a habit streak tracker panel\".", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp, start = 2.dp))
            }
            items(panels.sortedByDescending { it.updatedAt }, key = { it.id }) { p ->
                CardRow(Modifier.testTag("panel-row").clickable { vm.go(Route.PanelView(p.id)) }) {
                    AIcon(R.drawable.ic_sparkle, tint = A.accent, size = 22.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.title, color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        Text("Tap to open", color = A.dim, fontSize = 12.sp)
                    }
                    IconButton({ deleting = p }, Modifier.testTag("panel-delete")) { AIcon(R.drawable.ic_trash, tint = A.dim, size = 20.dp) }
                }
            }
            item {
                if (panels.isEmpty()) Text("No panels yet.", color = A.dim, fontSize = 14.sp, modifier = Modifier.padding(start = 2.dp, bottom = 12.dp).testTag("panels-empty"))
                PillButton("Ask Aura to build one", { vm.prefill.value = "Build me a panel: "; vm.go(Route.Chat) }, modifier = Modifier.testTag("panel-new"))
            }
        }
    }
    deleting?.let { d ->
        AlertDialog(
            onDismissRequest = { deleting = null }, containerColor = A.surface,
            title = { Text("Delete ${d.title}?", fontFamily = FontFamily.Serif) },
            text = { Text("The panel and what it saved are removed from this phone.", color = A.dim, fontSize = 14.sp) },
            confirmButton = { TextButton({ Panels.delete(app, d.id); deleting = null }, Modifier.testTag("panel-delete-confirm")) { Text("Delete", color = A.danger) } },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel", color = A.dim) } },
        )
    }
}

@Composable
fun PanelViewScreen(vm: MainVM, id: String) {
    val app = LocalContext.current.applicationContext as App
    val panels by vm.extras.panels.collectAsState()
    val meta = panels.firstOrNull { it.id == id }
    val html = remember(id, meta?.updatedAt) { Panels.read(app, id) }
    Column(Modifier.fillMaxSize().background(A.page).statusBarsPadding().navigationBarsPadding()) {
        TopBar(meta?.title ?: "Panel", { vm.go(Route.Panels) }) {
            PillButton("Change it", { vm.prefill.value = "Change my panel \"${meta?.title.orEmpty()}\": "; vm.go(Route.Chat) }, primary = false, modifier = Modifier.padding(end = 10.dp).testTag("panel-change"))
        }
        if (html == null) Text("This panel's page is missing.", color = A.danger, fontSize = 14.sp, modifier = Modifier.padding(18.dp).testTag("panel-missing"))
        else AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth().testTag("panel-web"),
            factory = { c -> WebView(c).also { w -> configurePanelWebView(w); w.setBackgroundColor(0xFF262624.toInt()) } },
            update = { w -> if (w.tag != meta?.updatedAt) { w.tag = meta?.updatedAt; w.loadDataWithBaseURL(Panels.baseUrl(id), html, "text/html", "utf-8", null) } },
            onRelease = { w -> w.stopLoading(); w.destroy() },
        )
    }
}
