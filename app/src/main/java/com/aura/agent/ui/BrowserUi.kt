package com.aura.agent.ui

import kotlinx.coroutines.sync.withLock
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aura.agent.MainVM
import com.aura.agent.R
import com.aura.agent.net.LiveScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** the page picture the sandbox sent (base64 JPEG), or null when it is empty or cannot be read */
internal fun screenBitmap(b64: String): ImageBitmap? = if (b64.isBlank()) null else runCatching {
    val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}.getOrNull()

/** "github.com" from "https://github.com/login?x=1", or the address as it is */
internal fun shortHost(url: String): String = runCatching { java.net.URI(url).host?.removePrefix("www.") }.getOrNull()?.takeIf { it.isNotBlank() } ?: url

/** a dot that breathes while something is live */
@Composable
internal fun LiveDot(color: androidx.compose.ui.graphics.Color, live: Boolean = true) {
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "live")
    val p by t.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1500), androidx.compose.animation.core.RepeatMode.Restart), label = "live")
    Box(Modifier.size(14.dp).drawBehind {
        val r = 3.5.dp.toPx()
        if (live) drawCircle(color, r + (size.minDimension / 2 - r) * p, alpha = 0.45f * (1f - p))
        drawCircle(color, r)
    })
}

/**
 * What Aura does on the web, live in the chat: a picture of the page it is on, the step it takes there and why. It shows for the
 * browser and for pages it only reads; a web search is one line. It can be folded to one line, folds itself while the keyboard is
 * open, and stays with the last picture when the work is done, until the next message or the X. Tapping opens the live view.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BrowserStrip(vm: MainVM, chatId: String?, onOpen: () -> Unit) {
    val all by vm.appRef.window.browsers.collectAsState()
    val b = chatId?.let { all[it] } ?: return
    var shot by remember(chatId, b.task) { mutableStateOf(vm.appRef.window.lastScreen(chatId)) }
    var folded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    // looked at more often while the page changes; a page that did not change costs a few bytes
    LaunchedEffect(chatId, b.task, b.done, b.kind == "search") {
        if (b.kind == "search" && !b.done) return@LaunchedEffect
        while (!b.done) {
            vm.appRef.window.screen(chatId, page = true)?.let { s -> if (s.img.isNotBlank() || shot == null) shot = s else shot = shot!!.copy(url = s.url.ifBlank { shot!!.url }, title = s.title.ifBlank { shot!!.title }) }
            delay(if (b.ask.isNotBlank()) 2_500 else 2_000)
        }
        vm.appRef.window.lastScreen(chatId)?.let { shot = it }
    }
    val pic = remember(shot?.img) { shot?.img?.let { screenBitmap(it) } }
    val needs = b.ask.isNotBlank()
    val typing = WindowInsets.isImeVisible
    val big = !folded && !typing && (b.kind != "search" || needs) && !(b.done && pic == null)
    val color = if (needs) A.accent else if (b.done) A.dim else A.ok
    val head = when { needs -> "Aura needs you in the browser"; b.done -> "Browsing finished"; b.kind == "search" -> "Searching the web"; b.kind == "read" -> "Reading a page"; else -> "Live browser" }
    val site = shortHost(b.url.ifBlank { shot?.url.orEmpty() })
    val step = if (needs) b.ask else b.act.ifBlank { shot?.let { s -> s.title.ifBlank { shortHost(s.url) } }.orEmpty() }.ifBlank { "Aura is using a browser on your sandbox" }
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.padding(horizontal = 14.dp, vertical = 4.dp).fillMaxWidth().clip(shape).background(A.surface)
            .border(1.dp, if (needs) A.accent else A.border, shape).clickable(onClick = onOpen).animateContentSize().testTag("browser-strip"),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!big && pic != null) {
                Image(pic, null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.size(52.dp, 34.dp).clip(RoundedCornerShape(7.dp)))
                Spacer(Modifier.width(9.dp))
            }
            LiveDot(color, live = !b.done)
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(head, color = if (needs) A.accent else A.text, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    if (big && site.isNotBlank()) {
                        Spacer(Modifier.width(8.dp))
                        Row(Modifier.weight(1f, fill = false).clip(CircleShape).background(A.bubble).padding(horizontal = 9.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            AIcon(R.drawable.ic_globe, tint = A.dim, size = 11.dp)
                            Spacer(Modifier.width(5.dp))
                            Text(site, color = A.dim, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("browser-site"))
                        }
                    }
                }
                if (!big) Text(step, color = A.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("browser-strip-text"))
            }
            if (b.kind != "search" && !typing && (pic != null || !b.done)) IconBtn(R.drawable.ic_chevron_down, { folded = !folded }, tint = A.dim, size = 36.dp, modifier = Modifier.testTag("browser-fold").rotate(if (folded) 180f else 0f))
            if (b.done) IconBtn(R.drawable.ic_close, { vm.appRef.window.closeBrowser(chatId) }, tint = A.dim, size = 36.dp, modifier = Modifier.testTag("browser-close"))
        }
        if (big) {
            Box(Modifier.fillMaxWidth().height(178.dp).background(A.code), contentAlignment = Alignment.Center) {
                if (pic != null) androidx.compose.animation.Crossfade(pic, label = "page") { Image(it, "The page Aura is on", contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize().testTag("browser-pic")) }
                else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    PixelTiger(height = 20.dp)
                    Text("The picture of the page comes in a moment", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                }
                // the picture fills the box from its top, so a place further down may be cut off
                val at = b.at
                if (pic != null && at != null && !b.done && b.kind == "browser") BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
                    val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat()
                    val k = maxOf(w / pic.width, h / pic.height)
                    PagePointer(at.kind, at.x * pic.width * k - (pic.width * k - w) / 2, at.y * pic.height * k, at.n, 30.dp)
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 9.dp, bottom = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(step, color = A.text, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("browser-strip-text"))
                    if (!needs && b.why.isNotBlank()) Text(b.why, color = A.dim, fontSize = 12.5.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp).testTag("browser-why"))
                }
                Spacer(Modifier.width(10.dp))
                Text(if (needs) "Open" else if (b.done) "Steps" else "Watch", color = A.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

/**
 * The browser on the sandbox, live: the page refreshes about once a second while this is open. "Take over" gives the user the
 * browser (Aura's browser steps wait): a tap on the picture taps the page, text goes into the field they tapped, and keys, scrolling
 * and back work. "Hand back to Aura" returns it, and Aura looks at the page again before going on.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveBrowserSheet(vm: MainVM, chatId: String, onDismiss: () -> Unit) {
    val all by vm.appRef.window.browsers.collectAsState()
    val b = all[chatId]
    val scope = rememberCoroutineScope()
    var shot by remember { mutableStateOf(vm.appRef.window.lastScreen(chatId)) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var typed by remember { mutableStateOf("") }
    var tapAt by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var taps by remember { mutableIntStateOf(0) }
    LaunchedEffect(chatId, b?.task, b?.done) {
        var n = 0
        while (b != null && !b.done) {
            vm.appRef.window.screen(chatId, page = n % 3 == 0)?.let { s ->
                val old = shot
                shot = if (old == null) s else s.copy(img = s.img.ifBlank { old.img }, url = s.url.ifBlank { old.url }, title = s.title.ifBlank { old.title })
            }
            n++; tick++
            delay(1_200)
        }
    }
    val pic = remember(shot?.img) { shot?.img?.let { screenBitmap(it) } }
    val over = b == null || b.done || shot?.done == true
    val mine = shot?.user == true && !over
    val ask = b?.ask.orEmpty().ifBlank { shot?.ask.orEmpty() }
    // one after the other: Enter must not reach the page before the text typed just before it
    val inOrder = remember { kotlinx.coroutines.sync.Mutex() }
    fun act(input: kotlinx.serialization.json.JsonObject, after: () -> Unit = {}) {
        scope.launch {
            val ok = inOrder.withLock { vm.appRef.window.screenInput(chatId, input) }
            note = if (ok) "" else "That did not reach the page. Try again."
            after()
        }
    }
    fun hand(on: Boolean) {
        busy = true
        scope.launch {
            val ok = vm.appRef.window.handoff(chatId, on)
            busy = false
            if (ok) shot = shot?.copy(user = on, ask = if (on) shot?.ask.orEmpty() else "")
            note = if (ok) "" else "Your sandbox did not answer. Try again."
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = A.bg, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).testTag("browser-sheet")) {
            SheetHeading("Browser", shot?.let { s -> s.title.ifBlank { shortHost(s.url) } }?.ifBlank { null } ?: "On your sandbox", onClose = onDismiss)
            // the address and whether it is live
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(A.surface).border(1.dp, A.border, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AIcon(R.drawable.ic_globe, tint = A.dim, size = 14.dp)
                Spacer(Modifier.width(8.dp))
                Text(shot?.url?.ifBlank { null } ?: "Loading...", color = A.text, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).testTag("browser-url"))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(7.dp).clip(CircleShape).background(if (over) A.dim else A.ok))
                Spacer(Modifier.width(5.dp))
                Text(if (over) "Ended" else "Live", color = A.dim, fontSize = 11.5.sp)
            }
            if (ask.isNotBlank()) Column(
                Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(A.accent.copy(alpha = 0.12f))
                    .border(1.dp, A.accent.copy(alpha = 0.5f), RoundedCornerShape(14.dp)).padding(12.dp).testTag("browser-ask"),
            ) {
                Text("Aura needs you", color = A.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(ask, color = A.text, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 2.dp))
                Text("Tap the page to use it. When you are done, hand it back.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 4.dp))
            }
            // the page itself: while the user has the browser, a tap here is a tap on the page
            Box(
                Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(if (mine) 2.dp else 1.dp, if (mine) A.accent else A.border, RoundedCornerShape(14.dp))
                    .background(A.surface).testTag("browser-shot"),
                contentAlignment = Alignment.Center,
            ) {
                if (pic != null) {
                    val ratio = pic.width.toFloat() / pic.height.coerceAtLeast(1)
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(ratio).pointerInput(mine) {
                            if (!mine) return@pointerInput
                            detectTapGestures { o ->
                                val fx = o.x / size.width; val fy = o.y / size.height
                                tapAt = fx to fy; taps++
                                act(buildJsonObject { put("kind", "click"); put("x", fx); put("y", fy) })
                            }
                        },
                    ) {
                        Image(pic, "The page in the browser", contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                        val at = b?.at
                        BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
                            val w = constraints.maxWidth; val h = constraints.maxHeight
                            // the user's finger while they have the browser, else where Aura works
                            if (mine) tapAt?.let { (x, y) -> PagePointer("tap", x * w, y * h, taps, 38.dp, tag = "page-tap") }
                            else if (at != null && !over) PagePointer(at.kind, at.x * w, at.y * h, at.n, 38.dp)
                        }
                    }
                } else Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
                    if (!over) PixelTiger(height = 22.dp)
                    else Text("The browser closed with the task.", color = A.dim, fontSize = 13.sp)
                }
            }
            if (b != null && b.act.isNotBlank() && !over) Column(Modifier.padding(top = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { LiveDot(A.ok); Spacer(Modifier.width(6.dp)); Text(b.act, color = A.text, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.testTag("browser-act")) }
                if (b.why.isNotBlank()) Text(b.why, color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 20.dp, top = 2.dp))
            }
            // pages that are only read have no browser to take over
            if (b != null && !over && b.kind == "browser") {
                if (!mine) {
                    Text(
                        "Aura is using this browser. Take over to tap and type in it yourself, for example to log in. Aura waits until you hand it back.",
                        color = A.dim, fontSize = 12.5.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 10.dp),
                    )
                    Row(Modifier.padding(top = 10.dp)) {
                        PillButton("Take over", { hand(true) }, loading = busy, icon = R.drawable.ic_handoff, modifier = Modifier.testTag("browser-take"))
                    }
                } else {
                    // typing, keys and moving around, for the user's own turn
                    Row(
                        Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, A.border, RoundedCornerShape(14.dp)).background(A.surface)
                            .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f).padding(vertical = 9.dp)) {
                            if (typed.isEmpty()) Text("Type into the field you tapped", color = A.dim, fontSize = 14.sp)
                            BasicTextField(
                                typed, { typed = it.take(2000) }, singleLine = true, textStyle = TextStyle(color = A.text, fontSize = 14.sp), cursorBrush = SolidColor(A.accent),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = { if (typed.isNotEmpty()) { val t = typed; act(buildJsonObject { put("kind", "type"); put("text", t) }) { typed = "" } } }),
                                modifier = Modifier.fillMaxWidth().testTag("browser-text"),
                            )
                        }
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).background(if (typed.isNotEmpty()) A.accent else A.border)
                                .clickable(enabled = typed.isNotEmpty()) { val t = typed; act(buildJsonObject { put("kind", "type"); put("text", t) }) { typed = "" } }.testTag("browser-type"),
                            contentAlignment = Alignment.Center,
                        ) { AIcon(R.drawable.ic_send, tint = if (typed.isNotEmpty()) A.onAccent else A.dim, size = 15.dp) }
                    }
                    Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        @Composable fun chip(label: String, tag: String, input: kotlinx.serialization.json.JsonObject) = Text(
                            label, color = A.text, fontSize = 13.sp,
                            modifier = Modifier.clip(CircleShape).border(1.dp, A.border, CircleShape).clickable { act(input) }.padding(horizontal = 12.dp, vertical = 7.dp).testTag(tag),
                        )
                        chip("Enter", "browser-key-Enter", buildJsonObject { put("kind", "key"); put("key", "Enter") })
                        chip("Delete", "browser-key-Backspace", buildJsonObject { put("kind", "key"); put("key", "Backspace") })
                        chip("Tab", "browser-key-Tab", buildJsonObject { put("kind", "key"); put("key", "Tab") })
                        chip("Scroll up", "browser-scroll-up", buildJsonObject { put("kind", "scroll"); put("dy", -0.8) })
                        chip("Scroll down", "browser-scroll-down", buildJsonObject { put("kind", "scroll"); put("dy", 0.8) })
                        chip("Back", "browser-back", buildJsonObject { put("kind", "back") })
                    }
                    Text("What you type goes to the page, not into the chat.", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                    Row(Modifier.padding(top = 10.dp)) {
                        PillButton("Hand back to Aura", { hand(false) }, loading = busy, icon = R.drawable.ic_sparkle, modifier = Modifier.testTag("browser-give"))
                    }
                }
            }
            // what was done so far, the newest first
            val steps = b?.steps.orEmpty().let { if (over) it else it.dropLast(1) }.asReversed()
            if (steps.isNotEmpty()) {
                Text("Steps", color = A.dim, fontSize = 13.sp, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
                steps.forEach { st ->
                    Row(Modifier.padding(vertical = 5.dp).testTag("browser-step")) {
                        AIcon(if (st.kind == "search") R.drawable.ic_search else R.drawable.ic_check, tint = A.dim, size = 14.dp, modifier = Modifier.padding(top = 2.dp))
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(st.act, color = A.text, fontSize = 13.5.sp, lineHeight = 18.sp)
                            if (st.why.isNotBlank()) Text(st.why, color = A.dim, fontSize = 12.sp, lineHeight = 16.sp)
                        }
                    }
                }
            }
            if (note.isNotBlank()) Text(note, color = A.danger, fontSize = 12.5.sp, modifier = Modifier.padding(top = 8.dp).testTag("browser-note"))
        }
    }
}
