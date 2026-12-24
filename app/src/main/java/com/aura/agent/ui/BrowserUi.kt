package com.aura.agent.ui

import kotlinx.coroutines.sync.withLock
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

/**
 * While the sandbox agent uses a browser: one line above the message box with a small live picture of the page, what it is on, and
 * "Aura needs you" when the agent asked the user to do something there (a login, a code). Tapping opens the live view.
 */
@Composable
internal fun BrowserStrip(vm: MainVM, chatId: String?, onOpen: () -> Unit) {
    val all by vm.appRef.window.browsers.collectAsState()
    val b = chatId?.let { all[it] } ?: return
    var shot by remember(chatId) { mutableStateOf<LiveScreen?>(null) }
    LaunchedEffect(chatId, b.task) {
        while (true) {
            vm.appRef.window.screen(chatId, page = true)?.let { shot = it }
            delay(if (b.ask.isNotBlank()) 2_500 else 5_000)
        }
    }
    val pic = remember(shot?.img) { shot?.img?.let { screenBitmap(it) } }
    val needs = b.ask.isNotBlank()
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 3.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .border(1.dp, if (needs) A.accent else A.border, RoundedCornerShape(16.dp)).background(A.surface).clickable(onClick = onOpen)
            .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp).testTag("browser-strip"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(width = 56.dp, height = 36.dp).clip(RoundedCornerShape(8.dp)).background(A.border.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
            if (pic != null) Image(pic, null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
            else AIcon(R.drawable.ic_globe, tint = A.dim, size = 16.dp)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(if (needs) A.accent else A.ok))
                Spacer(Modifier.width(6.dp))
                Text(if (needs) "Aura needs you in the browser" else "Live browser", color = if (needs) A.accent else A.text, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
            val sub = if (needs) b.ask else shot?.let { s -> s.title.ifBlank { shortHost(s.url) } }.orEmpty().ifBlank { "Aura is using a browser on your sandbox" }
            Text(sub, color = A.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("browser-strip-text"))
        }
        Spacer(Modifier.width(8.dp))
        Text(if (needs) "Open" else "Watch", color = A.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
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
    var shot by remember { mutableStateOf<LiveScreen?>(null) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var typed by remember { mutableStateOf("") }
    var tapAt by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(chatId, b?.task) {
        var n = 0
        while (b != null) {
            vm.appRef.window.screen(chatId, page = n % 3 == 0)?.let { s -> shot = if (s.url.isBlank() && shot != null) s.copy(url = shot!!.url, title = shot!!.title) else s }
            n++; tick++
            delay(1_200)
        }
    }
    val pic = remember(shot?.img) { shot?.img?.let { screenBitmap(it) } }
    val mine = shot?.user == true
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
                Box(Modifier.size(7.dp).clip(CircleShape).background(if (b == null || shot?.done == true) A.dim else A.ok))
                Spacer(Modifier.width(5.dp))
                Text(if (b == null || shot?.done == true) "Ended" else "Live", color = A.dim, fontSize = 11.5.sp)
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
                                tapAt = fx to fy
                                act(buildJsonObject { put("kind", "click"); put("x", fx); put("y", fy) })
                            }
                        },
                    ) {
                        Image(pic, "The page in the browser", contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                        tapAt?.let { (x, y) ->
                            BoxWithConstraints(Modifier.fillMaxSize()) {
                                Box(Modifier.offset(maxWidth * x - 9.dp, maxHeight * y - 9.dp).size(18.dp).clip(CircleShape).background(A.accent.copy(alpha = 0.45f)))
                            }
                        }
                    }
                } else Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
                    if (b != null) PixelTiger(height = 22.dp)
                    else Text("The browser closed with the task.", color = A.dim, fontSize = 13.sp)
                }
            }
            if (b != null) {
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
            if (note.isNotBlank()) Text(note, color = A.danger, fontSize = 12.5.sp, modifier = Modifier.padding(top = 8.dp).testTag("browser-note"))
        }
    }
}
