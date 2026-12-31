package com.aura.agent.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.aura.agent.App
import com.aura.agent.MainVM
import com.aura.agent.R
import com.aura.agent.Route
import com.aura.agent.agent.Canvas
import com.aura.agent.data.AppJson
import com.aura.agent.data.Attachment
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Start a design, or go on with an earlier one. */
@Composable
fun CanvasScreen(vm: MainVM) {
    val app = LocalContext.current.applicationContext as App
    val designs by vm.extras.designs.collectAsState()
    val chats by remember { app.db.dao().chats() }.collectAsState(initial = emptyList())
    var kind by rememberSaveable { mutableStateOf(Canvas.KINDS[0].id) }
    var look by rememberSaveable { mutableStateOf(Canvas.LOOKS[0]) }
    var text by rememberSaveable { mutableStateOf("") }
    val mine = chats.filter { it.id in designs }
    val templates = remember { Canvas.templates(app) }
    Column(Modifier.fillMaxSize().background(A.page).statusBarsPadding().navigationBarsPadding().imePadding()) {
        TopBar("Canvas", { vm.go(Route.Chat) })
        LazyColumn(Modifier.weight(1f).testTag("canvas-list"), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 40.dp)) {
            item(key = "new") {
                CanvasHero(Modifier.padding(bottom = 14.dp))
                Text("Describe a design and watch it take shape. Tap any part to change it, or adjust colours and sizes yourself.", color = A.dim, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(bottom = 14.dp))
                if (templates.isNotEmpty()) {
                    Label("Templates")
                    androidx.compose.foundation.lazy.LazyRow(Modifier.padding(bottom = 18.dp).testTag("canvas-templates"), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(templates, key = { it.id }) { t ->
                            Column(Modifier.width(204.dp).clip(RoundedCornerShape(18.dp)).background(A.surface).border(1.dp, A.border, RoundedCornerShape(18.dp)).clickable { vm.newFromTemplate(t) }.testTag("template-" + t.id)) {
                                val pic by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, t.id) {
                                    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { app.assets.open("templates/${t.id}.webp").use { android.graphics.BitmapFactory.decodeStream(it) }.asImageBitmap() }.getOrNull() }
                                }
                                Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).background(A.bubble)) { pic?.let { androidx.compose.foundation.Image(it, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) } }
                                Text(t.name, color = A.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 9.dp))
                                Text(t.about, color = A.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 1.dp, bottom = 11.dp))
                            }
                        }
                    }
                }
                Label("What to make")
                for (row in Canvas.KINDS.chunked(3)) Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (k in row) {
                        val sel = k.id == kind
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(if (sel) A.accent.copy(alpha = 0.14f) else A.surface).border(if (sel) 1.6.dp else 1.dp, if (sel) A.accent else A.border, RoundedCornerShape(18.dp))
                                .clickable { kind = k.id }.padding(top = 8.dp, bottom = 9.dp).testTag("canvas-kind-" + k.id),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            ArtTile(artOf(k.id), 66.dp)
                            Text(k.title, color = if (sel) A.accent else A.text, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                }
                Text(Canvas.kind(kind)!!.hint, color = A.dim, fontSize = 12.5.sp, modifier = Modifier.padding(start = 2.dp, bottom = 16.dp))
                Label("Look")
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (l in Canvas.LOOKS) Chip(l, l == look, "canvas-look") { look = l } }
                Field("", text, { text = it }, placeholder = "What is it for, and what must be on it?", singleLine = false, minLines = 3, tag = "canvas-text")
                PillButton("Create", { vm.newDesign(kind, look, text.trim()); text = "" }, enabled = text.isNotBlank(), icon = R.drawable.ic_palette, modifier = Modifier.padding(top = 8.dp, bottom = 18.dp).testTag("canvas-create"))
            }
            if (mine.isNotEmpty()) item(key = "head") { Label("Your designs") }
            items(mine, key = { it.id }) { c ->
                CardRow(Modifier.testTag("canvas-item").clickable { vm.openDesign(c.id) }) {
                    ArtTile(artOf(designs[c.id]), 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.title, color = A.text, fontSize = 15.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(Canvas.kind(designs[c.id])?.title.orEmpty(), color = A.dim, fontSize = 12.sp)
                    }
                    AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 16.dp)
                    Spacer(Modifier.width(10.dp))
                }
            }
        }
    }
}

@Composable
private fun Label(s: String) = Text(s, color = A.dim, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 2.dp, bottom = 8.dp))

@Composable
private fun Chip(label: String, on: Boolean, tag: String, onClick: () -> Unit) = Text(
    label, color = if (on) A.onAccent else A.text, fontSize = 13.5.sp, maxLines = 1,
    modifier = Modifier.clip(PillShape).background(if (on) A.accent else Color.Transparent).border(1.dp, if (on) A.accent else A.border, PillShape).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp).testTag(tag),
)

/** One design: the newest version live, with what can be done to it. */
@Composable
fun CanvasViewScreen(vm: MainVM, chatId: String) {
    val app = LocalContext.current.applicationContext as App
    val ctx = LocalContext.current
    val msgs by remember(chatId) { app.db.dao().messages(chatId) }.collectAsState(initial = emptyList())
    val chat by remember(chatId) { app.db.dao().chats() }.collectAsState(initial = emptyList())
    val active by vm.runner.active.collectAsState()
    val versions = remember(msgs) { Canvas.versions(msgs) }
    val busy = chatId in active || msgs.any { it.role == "switch" && it.toolName == com.aura.agent.agent.SandboxWindow.WINDOW }
    var at by remember(chatId, versions.size) { mutableStateOf(versions.size - 1) }
    val v = versions.getOrNull(at)
    var wide by rememberSaveable { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var part by remember(chatId, at, versions.size, wide) { mutableStateOf("") }
    var mark by remember(chatId, at, versions.size, wide) { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    var marks by remember { mutableIntStateOf(0) }
    var adjust by remember { mutableStateOf(false) }
    val changes = remember(chatId, at, versions.size) { mutableStateMapOf<String, String>() }
    var text by rememberSaveable(chatId) { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    fun run(script: String, then: (String) -> Unit = {}) { web?.evaluateJavascript(script) { r -> then(runCatching { (AppJson.parseToJsonElement(r) as? JsonPrimitive)?.contentOrNull }.getOrNull().orEmpty()) } }
    val knobs = remember(v?.html) { v?.let { Canvas.knobs(it.html) }.orEmpty() }
    val last = msgs.lastOrNull { it.role == "assistant" && it.content.isNotBlank() }

    Column(Modifier.fillMaxSize().background(A.page).statusBarsPadding().navigationBarsPadding().imePadding()) {
        TopBar(chat.firstOrNull { it.id == chatId }?.title ?: "Design", { vm.go(Route.Canvas) }) {
            Row {
                IconBtn(R.drawable.ic_chat, { vm.openChat(chatId) }, tint = A.dim, modifier = Modifier.testTag("canvas-chat"))
                Box {
                    IconBtn(R.drawable.ic_more, { menu = true }, tint = A.dim, modifier = Modifier.testTag("canvas-menu"))
                    AuraMenu(menu, { menu = false }) {
                        AuraMenuItem("Share page", R.drawable.ic_share, { menu = false; v?.let { vm.shareDesign(it.title, Canvas.adjusted(it.html, changes)) } })
                        AuraMenuItem("Print or save as PDF", R.drawable.ic_download, {
                            menu = false
                            web?.let { w -> runCatching { (ctx.getSystemService(Context.PRINT_SERVICE) as PrintManager).print(v?.title ?: "Design", w.createPrintDocumentAdapter(v?.title ?: "Design"), PrintAttributes.Builder().build()) } }
                        })
                        AuraMenuItem("Pack for a developer", R.drawable.ic_handoff, { menu = false; vm.sendTo(chatId, "Pack this design for a developer.") })
                    }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp).clip(RoundedCornerShape(16.dp)).border(1.dp, A.border, RoundedCornerShape(16.dp)).background(if (v == null) A.surface else Color.White)) {
            if (v != null) {
                key(chatId, at, versions.size, wide) { PageView(if (wide) Canvas.wide(v.html) else v.html, onView = { web = it }) }
                if (picking) Box(Modifier.fillMaxSize().testTag("canvas-pick-layer").pointerInput(at, wide) {
                    detectTapGestures { o -> mark = o; marks++; run(Canvas.pickScript(o.x / size.width, o.y / size.height)) { r -> if (r.isNotBlank()) { part = r; picking = false } } }
                })
                // where a part was picked; the crosshair says that a tap picks
                LaunchedEffect(marks) { if (mark != null) { kotlinx.coroutines.delay(2500); mark = null } }   // the page can be scrolled away under it
                mark?.let { m -> if (part.isNotBlank()) PagePointer("stylus", m.x, m.y, marks, 40.dp, tag = "canvas-mark") }
                if (picking) BoxWithConstraints(Modifier.fillMaxSize()) { PagePointer("aim", constraints.maxWidth / 2f, constraints.maxHeight / 2f, 0, 56.dp, tag = "canvas-aim") }
            } else Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                CanvasHero(Modifier.padding(bottom = 18.dp))
                if (busy) Text("Designing the first version...", color = A.dim, fontSize = 14.sp)
                // a question before the first version, or an error, is shown here instead of an empty page
                else Text(last?.let { com.aura.agent.agent.Tandem.plain(it.content) }?.take(900) ?: "No version yet.", color = if (last?.isError == true) A.danger else A.text, fontSize = 14.5.sp, lineHeight = 21.sp, modifier = Modifier.testTag("canvas-note"))
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter), color = A.accent, trackColor = Color.Transparent)
        }
        if (v != null) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip(if (picking) "Tap a part" else "Select", picking, "canvas-pick") { picking = !picking; if (picking) { part = ""; run(Canvas.UNPICK) } }
            if (knobs.isNotEmpty()) Chip("Adjust", adjust, "canvas-adjust") { adjust = !adjust }
            Chip(if (wide) "Desktop" else "Phone", false, "canvas-wide") { wide = !wide }
            if (versions.size > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                IconBtn(R.drawable.ic_back, { if (at > 0) at-- }, tint = if (at > 0) A.text else A.border, size = 34.dp, modifier = Modifier.testTag("canvas-older"))
                Text("${at + 1} of ${versions.size}", color = A.dim, fontSize = 12.5.sp, modifier = Modifier.testTag("canvas-version"))
                IconBtn(R.drawable.ic_chevron_right, { if (at < versions.size - 1) at++ }, tint = if (at < versions.size - 1) A.text else A.border, size = 34.dp, modifier = Modifier.testTag("canvas-newer"))
            }
        }
        if (adjust && v != null && knobs.isNotEmpty()) Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(A.surface).border(1.dp, A.border, RoundedCornerShape(16.dp)).padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 10.dp).testTag("canvas-knobs")) {
            LazyColumn(Modifier.heightIn(max = 210.dp)) {
                items(knobs, key = { it.name }) { k ->
                    val now = changes[k.name] ?: k.value
                    fun set(s: String) { if (s == k.value) changes.remove(k.name) else changes[k.name] = s; run(Canvas.setScript(k.name, s)) }
                    Row(Modifier.fillMaxWidth().heightIn(min = 46.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(k.label, color = A.text, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(104.dp))
                        if (k.color) {
                            var typed by remember(k.name) { mutableStateOf(now) }
                            Box(Modifier.size(28.dp).clip(CircleShape).background(runCatching { Color(android.graphics.Color.parseColor(long(now))) }.getOrDefault(Color.Transparent)).border(1.dp, A.border, CircleShape))
                            Spacer(Modifier.width(10.dp))
                            Field("", typed, { s -> typed = s.take(7); if (Canvas.isHex(typed)) set(typed) }, Modifier.weight(1f), mono = true, tag = "knob" + k.name)
                        } else {
                            Slider((changes[k.name]?.removeSuffix(k.unit)?.toFloatOrNull() ?: k.size!!).coerceIn(0f, k.max), { set(k.of(it)) }, Modifier.weight(1f).testTag("knob" + k.name), valueRange = 0f..k.max,
                                colors = SliderDefaults.colors(thumbColor = A.accent, activeTrackColor = A.accent, inactiveTrackColor = A.border))
                            Text(now, color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp).width(48.dp))
                        }
                    }
                }
            }
            if (changes.isNotEmpty()) PillButton("Keep as new version", { vm.saveAdjusted(chatId, v.title, v.html, changes.toMap()); adjust = false }, enabled = !busy, modifier = Modifier.padding(top = 8.dp).testTag("canvas-keep"))
        }
        if (part.isNotBlank()) Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(A.userFill).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(part.substringAfterLast(" > "), color = A.text, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).testTag("canvas-part"))
            IconBtn(R.drawable.ic_close, { part = ""; run(Canvas.UNPICK) }, tint = A.dim, size = 34.dp)
        }
        Row(Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Field("", text, { text = it }, Modifier.weight(1f), placeholder = if (part.isNotBlank()) "What should change here?" else if (v == null) "Your answer" else "What should change?", tag = "canvas-say")
            IconBtn(R.drawable.ic_send, {
                val t = text.trim()
                if (t.isNotEmpty()) { vm.sendTo(chatId, if (part.isNotBlank()) Canvas.about(part, t) else t); text = ""; part = ""; run(Canvas.UNPICK) }
            }, tint = if (text.isBlank()) A.dim else A.accent, size = 46.dp, modifier = Modifier.testTag("canvas-send"))
        }
    }
}

private fun long(hex: String) = if (hex.length == 4) "#" + hex.drop(1).map { "$it$it" }.joinToString("") else hex

/** the page itself: JavaScript runs, but it has no way to the phone's files or into the app, and links open in the browser */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PageView(html: String, onView: (WebView?) -> Unit) {
    AndroidView(
        modifier = Modifier.fillMaxSize().testTag("canvas-page"),
        factory = { c ->
            WebView(c).apply {
                settings.javaScriptEnabled = true; settings.domStorageEnabled = true
                settings.allowFileAccess = false; settings.allowContentAccess = false
                settings.setSupportMultipleWindows(false)
                settings.useWideViewPort = true; settings.loadWithOverviewMode = true
                settings.setSupportZoom(true); settings.builtInZoomControls = true; settings.displayZoomControls = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                        if (r.url.scheme in setOf("http", "https", "mailto", "tel")) runCatching { v.context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.url.toString())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        return true
                    }
                }
                loadDataWithBaseURL("https://canvas.aura.local/", html, "text/html", "utf-8", null)
                onView(this)
            }
        },
        onRelease = { w -> onView(null); w.stopLoading(); w.destroy() },
    )
}

/** in the chat of a design: the way to its live page */
@Composable
internal fun CanvasStrip(vm: MainVM, chatId: String?) {
    val designs by vm.extras.designs.collectAsState()
    val k = Canvas.kind(designs[chatId]) ?: return
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 3.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, A.border, RoundedCornerShape(16.dp)).background(A.surface)
            .clickable { vm.go(Route.CanvasView(chatId!!)) }.padding(horizontal = 12.dp, vertical = 10.dp).testTag("canvas-strip"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AIcon(R.drawable.ic_palette, tint = A.accent, size = 15.dp)
        Spacer(Modifier.width(10.dp))
        Text("Open in Canvas", color = A.text, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
        Text(k.title, color = A.dim, fontSize = 12.sp)
        Spacer(Modifier.width(8.dp))
        AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 14.dp)
    }
}
