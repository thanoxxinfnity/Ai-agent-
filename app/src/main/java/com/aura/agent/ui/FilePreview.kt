package com.aura.agent.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aura.agent.R
import com.aura.agent.data.ArchiveList
import com.aura.agent.data.Attachment
import com.aura.agent.data.Attachments
import com.aura.agent.data.OfficeText
import com.aura.agent.data.Previewable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.File

/**
 * A file the agent gave the user, shown inside the app: pictures, PDFs, video, audio, text and code, Markdown, web pages, SVG, 3D models,
 * archives and APKs (what is inside), office files (their text) and fonts. Anything else, or a file that turns out to be damaged, says
 * plainly that it can't be previewed and offers to open it with another app. Text, Markdown, HTML and SVG can also be edited here.
 */
@Composable
fun FilePreviewDialog(
    att: Attachment, startEdit: Boolean, onDownload: () -> Unit, onShare: () -> Unit, onAsk: () -> Unit, onDismiss: () -> Unit,
    onEdited: (File) -> Unit = {}, onOpenWith: ((File) -> String)? = null,
) {
    val file = remember(att.path) { File(att.path) }
    val local = remember(att.path) { att.path.isNotBlank() && file.isFile }
    val kind = remember(att.path) { if (!local) null else Previewable.kind(att.name, att.mime, runCatching { file.inputStream().use { it.readNBytesCompat(8192) } }.getOrDefault(ByteArray(0))) }
    val size = if (local) file.length() else att.size
    val label = remember(att.name, att.mime) { Previewable.label(att.name, att.mime) }
    val canEdit = local && Previewable.editable(kind)
    var editing by remember(att.path, startEdit) { mutableStateOf(startEdit && canEdit) }
    var version by remember(att.path) { mutableStateOf(0) }
    var note by remember(att.path) { mutableStateOf("") }
    // set when the file looked showable but could not be shown (damaged, too big, an unsupported variant)
    var failed by remember(att.path) { mutableStateOf<String?>(null) }
    var code by remember(att.path) { mutableStateOf(false) }
    val openWith: (() -> Unit)? = if (local && onOpenWith != null) ({
        val r = onOpenWith(file)
        if (r.startsWith("ERROR") || "could not open" in r) note = r.substringAfter(": ").replaceFirstChar { it.uppercase() }
    }) else null
    val fail: (String) -> Unit = { failed = it }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(A.bg).statusBarsPadding().navigationBarsPadding().testTag("file-preview-dialog")) {
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(att.name, color = A.text, fontFamily = FontFamily.Serif, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Attachments.human(size) + "  -  " + label + if (editing) "  -  editing" else "", color = A.dim, fontSize = 12.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("file-preview-kind"))
                }
                if ((kind == "html" || kind == "svg") && !editing && failed == null)
                    PillButton(if (code) "Page" else "Code", { code = !code }, primary = false, modifier = Modifier.padding(end = 4.dp).testTag("file-preview-mode"))
                if (canEdit && !editing) PillButton(androidx.compose.ui.res.stringResource(R.string.file_edit), { editing = true; note = "" }, primary = false, modifier = Modifier.padding(end = 4.dp).testTag("file-edit-open"))
                androidx.compose.material3.IconButton(onDismiss, Modifier.testTag("file-preview-close")) { AIcon(R.drawable.ic_close, tint = A.dim) }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val why = failed
                when {
                    editing -> EditorBody(file, onSaved = { editing = false; version++; note = "Saved. The changes are in this copy inside Aura; download or share it to take it out."; onEdited(file) }, onCancel = { editing = false })
                    !local -> CannotPreview(att.name, label, size, "", null)
                    why != null -> CannotPreview(att.name, label, size, why, openWith)
                    else -> when (kind) {
                        "model" -> ModelBody(file, att.name, fail)
                        "image" -> ImageBody(file, fail)
                        "svg", "html" -> key(version, code) { if (code) TextBody(file, markdown = false) else PageBody(file, svg = kind == "svg", fail) }
                        "pdf" -> PdfBody(file, fail)
                        "video" -> VideoBody(file, fail)
                        "audio" -> AudioBody(file, fail)
                        "markdown" -> key(version) { TextBody(file, markdown = true) }
                        "text" -> key(version) { TextBody(file, markdown = false) }
                        "apk", "archive" -> ArchiveBody(file, att.name, apk = kind == "apk", fail)
                        "document" -> DocumentBody(file, att.name, fail)
                        "font" -> FontBody(file, fail)
                        else -> CannotPreview(att.name, label, size, "", openWith)
                    }
                }
            }
            if (note.isNotBlank()) Text(note, color = A.accent, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp).testTag("file-preview-note"))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(androidx.compose.ui.res.stringResource(R.string.file_download), onDownload, modifier = Modifier.testTag("file-preview-download"))
                PillButton(androidx.compose.ui.res.stringResource(R.string.file_share), onShare, primary = false)
                // the panel for a file that can't be shown has its own Open with button
                if (openWith != null && kind != null && failed == null && !canEdit) PillButton("Open with", openWith, primary = false, modifier = Modifier.testTag("file-preview-open-with"))
                if (canEdit) PillButton("Ask Aura", onAsk, primary = false, modifier = Modifier.testTag("file-ask"))
            }
        }
    }
}

/** What a file that can't be shown here gets: a plain sentence, what the file is, and what the user can do with it instead. */
@Composable
private fun CannotPreview(name: String, label: String, size: Long, why: String, onOpenWith: (() -> Unit)?) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 24.dp).testTag("file-preview-none"), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(A.bubble), contentAlignment = Alignment.Center) { AIcon(R.drawable.ic_eye_off, tint = A.dim, size = 28.dp) }
            Spacer(Modifier.height(18.dp))
            Text("This file can't be previewed", color = A.text, fontSize = 17.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text("$label  ·  ${Attachments.human(size)}", color = A.dim, fontSize = 13.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(14.dp))
            if (why.isNotBlank()) Text(why, color = A.text, fontSize = 13.sp, lineHeight = 19.sp, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp).padding(bottom = 6.dp).testTag("file-preview-why"))
            Text(Previewable.hint(name), color = A.dim, fontSize = 13.sp, lineHeight = 19.sp, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp))
            if (onOpenWith != null) {
                Spacer(Modifier.height(18.dp))
                PillButton("Open with another app", onOpenWith, primary = false, modifier = Modifier.testTag("file-open-with"))
            }
        }
    }
}

@Composable
private fun Spinner() { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = A.accent, strokeWidth = 2.dp) } }

/**
 * A 3D model in the viewer bundled with the app (assets/viewer3d, three.js): drag to turn, pinch to zoom, two fingers to move, double
 * tap to reset; animations play. The page and the model are served by [Viewer3D] alone, so nothing is loaded from the internet.
 */
@Composable
private fun ModelBody(file: File, name: String, onFail: (String) -> Unit) {
    if (file.length() > Viewer3D.MAX_BYTES) {
        LaunchedEffect(file.path) { onFail("This model is bigger than ${Viewer3D.MAX_BYTES / 1024 / 1024} MB, too big to show on a phone.") }
        return
    }
    val bg = A.bg.toArgb(); val fg = A.text.toArgb()
    AndroidView(
        modifier = Modifier.fillMaxSize().testTag("file-preview-3d"),
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.domStorageEnabled = false
                settings.setSupportMultipleWindows(false)
                setBackgroundColor(bg)
                val assets = ctx.applicationContext.assets
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse {
                        val reply = Viewer3D.respond(assets, file, r.url)
                        return WebResourceResponse(reply.mime, "utf-8", reply.status, reply.reason, mapOf("Cache-Control" to "no-store"), reply.body ?: java.io.ByteArrayInputStream(ByteArray(0)))
                    }
                    override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true
                }
                loadUrl(Viewer3D.url(file, bg, fg, name))
            }
        },
        onRelease = { v -> runCatching { v.stopLoading(); v.loadUrl("about:blank"); v.destroy() } },
    )
}

/** An HTML page or an SVG picture, drawn (scripts run, nothing on the phone is reachable, links open in the browser). */
@Composable
private fun PageBody(file: File, svg: Boolean, onFail: (String) -> Unit) {
    if (file.length() > 8_000_000) { TextBody(file, markdown = false); return }
    val loaded by produceState<Result<String>?>(null, file.path) { value = withContext(Dispatchers.IO) { runCatching { file.readText() } } }
    val r = loaded ?: run { Spinner(); return }
    val text = r.getOrNull()
    if (text == null) { LaunchedEffect(Unit) { onFail("This file could not be read.") }; return }
    ArtifactWebView(text, svg, tag = "file-preview-page")
}

/** Plain-text editor for a text or Markdown file. Saving writes the file in the app; nothing is sent anywhere. */
@Composable
private fun EditorBody(file: File, onSaved: () -> Unit, onCancel: () -> Unit) {
    val loaded by produceState<String?>(null, file.path) {
        value = withContext(Dispatchers.IO) { runCatching { file.inputStream().use { String(it.readNBytesCompat(Previewable.MAX_TEXT + 1), Charsets.UTF_8) } }.getOrNull() }
    }
    val original = loaded
    if (original == null) { Spinner(); return }
    if (original.length > Previewable.MAX_TEXT) {
        Column(Modifier.padding(20.dp)) {
            Text("This file is too big to edit here. Download it, or tap Ask Aura to have it changed.", color = A.dim)
            PillButton("Back", onCancel, primary = false, modifier = Modifier.padding(top = 12.dp))
        }
        return
    }
    var text by remember(original) { mutableStateOf(original) }
    var failed by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        androidx.compose.foundation.text.BasicTextField(
            text, { text = it }, textStyle = androidx.compose.ui.text.TextStyle(color = A.text, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(A.accent),
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp).testTag("file-editor"),
        )
        if (failed.isNotBlank()) Text(failed, color = A.danger, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Save", {
                runCatching { file.writeText(text) }.onSuccess { onSaved() }.onFailure { failed = "Could not save: ${it.message}" }
            }, enabled = text != original, modifier = Modifier.testTag("file-edit-save"))
            PillButton("Cancel", onCancel, primary = false, modifier = Modifier.testTag("file-edit-cancel"))
        }
    }
}

/** Plays a video with the system player controls. */
@Composable
private fun VideoBody(file: File, onFail: (String) -> Unit) {
    AndroidView(
        modifier = Modifier.fillMaxSize().testTag("file-preview-video"),
        factory = { ctx ->
            android.widget.VideoView(ctx).apply {
                val mc = android.widget.MediaController(ctx).also { it.setAnchorView(this) }
                setMediaController(mc)
                setVideoPath(file.absolutePath)
                setOnPreparedListener { it.isLooping = false; seekTo(1) }
                setOnErrorListener { _, _, _ -> onFail("This video could not be played on this phone. Its format may not be supported here."); true }
            }
        },
        onRelease = { v -> runCatching { v.stopPlayback() } },
    )
}

/** A small audio player: play or pause, and where we are. */
@Composable
private fun AudioBody(file: File, onFail: (String) -> Unit) {
    var playing by remember(file.path) { mutableStateOf(false) }
    var pos by remember(file.path) { mutableStateOf(0) }
    var len by remember(file.path) { mutableStateOf(0) }
    val player = remember(file.path) {
        runCatching {
            android.media.MediaPlayer().apply {
                setDataSource(file.absolutePath); prepare()
                setOnCompletionListener { playing = false }
            }
        }.getOrNull()
    }
    val cannot = "This audio could not be played on this phone. Its format may not be supported here."
    if (player == null) { LaunchedEffect(file.path) { onFail(cannot) }; return }
    DisposableEffect(player) { onDispose { runCatching { player.release() } } }
    LaunchedEffect(playing, player) {
        len = runCatching { player.duration }.getOrDefault(0)
        while (playing) { pos = runCatching { player.currentPosition }.getOrDefault(0); kotlinx.coroutines.delay(250) }
    }
    Column(Modifier.fillMaxSize().padding(24.dp).testTag("file-preview-audio"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        PillButton(if (playing) "Pause" else "Play", {
            runCatching { if (playing) player.pause() else player.start() }.onSuccess { playing = !playing }.onFailure { onFail(cannot) }
        }, modifier = Modifier.testTag("audio-toggle"))
        Spacer(Modifier.height(16.dp))
        Text("${pos / 1000}s / ${len / 1000}s", color = A.dim, fontSize = 13.sp)
    }
}

private fun java.io.InputStream.readNBytesCompat(n: Int): ByteArray {
    val buf = ByteArray(n); var off = 0
    while (off < n) { val r = read(buf, off, n - off); if (r < 0) break; off += r }
    return buf.copyOf(off)
}

@Composable
private fun TextBody(file: File, markdown: Boolean) {
    val loaded by produceState<Pair<String, Boolean>?>(null, file.path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val raw = file.inputStream().use { it.readNBytesCompat(Previewable.MAX_TEXT + 1) }
                val cut = raw.size > Previewable.MAX_TEXT
                var text = String(raw.copyOf(minOf(raw.size, Previewable.MAX_TEXT)), Charsets.UTF_8)
                if (file.extension.equals("json", true) && !cut) text = runCatching { Json { prettyPrint = true }.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(text)) }.getOrDefault(text)
                text to cut
            }.getOrElse { "Could not read this file." to false }
        }
    }
    val l = loaded
    if (l == null) { Spinner(); return }
    val note = if (l.second) "Preview cut at ${Previewable.MAX_TEXT / 1000} KB. Download the file to see all of it." else ""
    if (markdown) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            if (note.isNotEmpty()) Text(note, color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 12.dp))
            Markdown(l.first, Modifier.testTag("file-preview-text"))
        }
    } else PlainText(l.first, listOf(note).filter { it.isNotEmpty() }, mono = true)
}

/** Long text, laid out in slices so only what is on screen is measured. */
@Composable
private fun PlainText(text: String, notes: List<String>, mono: Boolean) {
    val slices = remember(text) { text.lines().chunked(40).map { it.joinToString("\n") } }
    LazyColumn(Modifier.fillMaxSize().testTag("file-preview-text"), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
        items(notes) { Text(it, color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 10.dp)) }
        items(slices) { part ->
            SelectionContainer {
                if (mono) Text(part, color = A.text, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp)
                else Text(part, color = A.text, fontSize = 14.sp, lineHeight = 21.sp)
            }
        }
    }
}

/** A still picture (a Bitmap) or a moving one (an animated GIF or WebP, from Android 9); null when it can't be decoded. */
private fun decodeImage(file: File): Any? {
    if (Build.VERSION.SDK_INT >= 28) runCatching {
        val d = android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(file)) { dec, info, _ ->
            var s = 1
            while (info.size.width / s > 2048 || info.size.height / s > 2048) s *= 2
            if (s > 1) dec.setTargetSampleSize(s)
            if (!info.isAnimated) dec.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        }
        if (d is android.graphics.drawable.AnimatedImageDrawable) return d
        (d as? android.graphics.drawable.BitmapDrawable)?.bitmap?.let { return it }
    }
    return runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        var s = 1
        while (o.outWidth / s > 2048 || o.outHeight / s > 2048) s *= 2
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = s })
    }.getOrNull()
}

@Composable
private fun ImageBody(file: File, onFail: (String) -> Unit) {
    val loaded by produceState<Any?>(Unit, file.path) { value = withContext(Dispatchers.IO) { decodeImage(file) } }
    when (val img = loaded) {
        Unit -> Spinner()
        is Bitmap -> {
            // pinch to zoom, drag to move, double tap to zoom in or back out
            var scale by remember(file.path) { mutableStateOf(1f) }
            var off by remember(file.path) { mutableStateOf(Offset.Zero) }
            Box(
                Modifier.fillMaxSize().padding(12.dp)
                    .pointerInput(file.path) { detectTapGestures(onDoubleTap = { if (scale > 1f) { scale = 1f; off = Offset.Zero } else scale = 2.5f }) }
                    .pointerInput(file.path) { detectTransformGestures { _, pan, zoom, _ -> scale = (scale * zoom).coerceIn(1f, 8f); off = if (scale == 1f) Offset.Zero else off + pan } },
                contentAlignment = Alignment.Center,
            ) {
                Image(img.asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()
                    .graphicsLayer { scaleX = scale; scaleY = scale; translationX = off.x; translationY = off.y }.testTag("file-preview-image"))
            }
        }
        is android.graphics.drawable.Drawable -> AndroidView(
            modifier = Modifier.fillMaxSize().padding(12.dp).testTag("file-preview-image"),
            factory = { ctx -> android.widget.ImageView(ctx).apply { scaleType = android.widget.ImageView.ScaleType.FIT_CENTER; setImageDrawable(img); (img as? android.graphics.drawable.Animatable)?.start() } },
            onRelease = { (img as? android.graphics.drawable.Animatable)?.stop() },
        )
        else -> LaunchedEffect(file.path) { onFail("This picture could not be opened. It may be damaged, or in a format this phone does not read.") }
    }
}

@Composable
private fun PdfBody(file: File, onFail: (String) -> Unit) {
    val mutex = remember { Mutex() }
    val opened by produceState<Result<Pair<PdfRenderer, ParcelFileDescriptor>>?>(null, file.path) {
        value = withContext(Dispatchers.IO) {
            runCatching { val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY); runCatching { PdfRenderer(fd).also { r -> if (r.pageCount <= 0) { r.close(); error("no pages") } } to fd }.onFailure { fd.close() }.getOrThrow() }
        }
    }
    DisposableEffect(opened) { onDispose { opened?.getOrNull()?.let { runCatching { it.first.close(); it.second.close() } } } }
    val r = opened ?: run { Spinner(); return }
    val o = r.getOrNull()
    if (o == null) { LaunchedEffect(file.path) { onFail("This PDF could not be opened. It may be damaged or locked with a password.") }; return }
    val count = minOf(o.first.pageCount, 60)
    LazyColumn(Modifier.fillMaxSize().testTag("file-preview-pdf"), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items((0 until count).toList()) { i ->
            val page by produceState<Bitmap?>(null, i) {
                value = withContext(Dispatchers.IO) {
                    mutex.withLock {
                        runCatching {
                            o.first.openPage(i).use { p ->
                                val w = 1000; val h = (w.toFloat() / p.width * p.height).toInt().coerceAtLeast(1)
                                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b -> b.eraseColor(android.graphics.Color.WHITE); p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
                            }
                        }.getOrNull()
                    }
                }
            }
            Box(Modifier.fillMaxWidth().heightIn(min = 120.dp).background(A.bubble), contentAlignment = Alignment.Center) {
                page?.let { Image(it.asImageBitmap(), "Page ${i + 1}", contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth()) } ?: CircularProgressIndicator(color = A.accent, strokeWidth = 2.dp)
            }
        }
        if (o.first.pageCount > count) item { Text("Showing the first $count of ${o.first.pageCount} pages. Download the file to read the rest.", color = A.dim, fontSize = 12.sp) }
    }
}

/** An APK's own details, read from the file the way the installer reads them; nothing is installed. */
private class ApkInfo(val label: String, val pkg: String, val version: String, val minSdk: Int, val targetSdk: Int, val icon: Bitmap?)

@Suppress("DEPRECATION")
private fun apkInfo(ctx: Context, file: File): ApkInfo? {
    val pm = ctx.packageManager
    val pi = runCatching { pm.getPackageArchiveInfo(file.path, 0) }.getOrNull() ?: return null
    val ai = pi.applicationInfo ?: return null
    ai.sourceDir = file.path; ai.publicSourceDir = file.path
    val icon = runCatching {
        val d = ai.loadIcon(pm)
        Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888).also { b -> d.setBounds(0, 0, 144, 144); d.draw(android.graphics.Canvas(b)) }
    }.getOrNull()
    return runCatching { ApkInfo(ai.loadLabel(pm).toString(), pi.packageName.orEmpty(), pi.versionName.orEmpty(), ai.minSdkVersion, ai.targetSdkVersion, icon) }.getOrNull()
}

/** "Android 8.0" for API 26, and so on; the API number alone when it is newer than this list. */
internal fun androidName(api: Int): String = mapOf(
    21 to "5.0", 22 to "5.1", 23 to "6", 24 to "7.0", 25 to "7.1", 26 to "8.0", 27 to "8.1", 28 to "9", 29 to "10", 30 to "11", 31 to "12", 32 to "12L",
    33 to "13", 34 to "14", 35 to "15", 36 to "16",
)[api]?.let { "Android $it (API $api)" } ?: "API $api"

/** What is inside an archive (ZIP, JAR, TAR, EPUB...), and for an APK the app's name, icon, package and version too. */
@Composable
private fun ArchiveBody(file: File, name: String, apk: Boolean, onFail: (String) -> Unit) {
    val ctx = LocalContext.current
    val data by produceState<Result<Pair<ArchiveList.Listing, ApkInfo?>>?>(null, file.path) {
        value = withContext(Dispatchers.IO) { runCatching { ArchiveList.read(file, name) to (if (apk) apkInfo(ctx.applicationContext, file) else null) } }
    }
    val r = data ?: run { Spinner(); return }
    val (l, info) = r.getOrNull() ?: run {
        LaunchedEffect(file.path) { onFail(if (apk) "This APK could not be read. It may be damaged or not fully downloaded." else "This archive could not be read. It may be damaged, or packed in a way the app cannot open.") }
        return
    }
    LazyColumn(Modifier.fillMaxSize().testTag("file-preview-archive"), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
        if (info != null) item {
            Row(Modifier.fillMaxWidth().padding(bottom = 14.dp).testTag("file-preview-apk"), verticalAlignment = Alignment.CenterVertically) {
                info.icon?.let { Image(it.asImageBitmap(), null, modifier = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp))) }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(info.label, color = A.text, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(info.pkg, color = A.dim, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(info.version.takeIf { it.isNotBlank() }?.let { "Version $it" }, "Needs ${androidName(info.minSdk)} or newer").joinToString("  ·  "),
                        color = A.dim, fontSize = 12.sp)
                }
            }
        }
        item {
            Text("${l.total} ${if (l.total == 1) "item" else "items"}  ·  ${Attachments.human(l.bytes)} unpacked", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
        }
        items(l.entries) { e ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(e.name + if (e.dir && !e.name.endsWith("/")) "/" else "", color = if (e.dir) A.dim else A.text, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (!e.dir) Text(Attachments.human(e.size), color = A.dim, fontSize = 11.sp, modifier = Modifier.padding(start = 10.dp))
            }
        }
        if (l.total > l.entries.size) item { Text("Showing the first ${l.entries.size} of ${l.total} items.", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(vertical = 10.dp)) }
    }
}

/** The text of a Word, PowerPoint or OpenDocument file, or the cells of a spreadsheet. Layout and pictures are not drawn. */
@Composable
private fun DocumentBody(file: File, name: String, onFail: (String) -> Unit) {
    val data by produceState<Result<OfficeText.Doc>?>(null, file.path) { value = withContext(Dispatchers.IO) { runCatching { OfficeText.read(file, name) } } }
    val r = data ?: run { Spinner(); return }
    val doc = r.getOrNull()
    if (doc == null || (doc.text.isBlank() && doc.sheets.all { s -> s.rows.all { row -> row.all { it.isBlank() } } })) {
        LaunchedEffect(file.path) { onFail(if (doc == null) "This document could not be read. It may be damaged or locked with a password." else "No text was found in this document.") }
        return
    }
    val notes = listOfNotNull("Text only: layout, pictures and formatting are not shown.", if (doc.cut) "Only the start is shown. Download the file to see all of it." else null)
    if (doc.sheets.isNotEmpty()) SheetView(doc.sheets, notes) else PlainText(doc.text, notes, mono = false)
}

private fun columnName(i: Int): String {
    var n = i + 1; val sb = StringBuilder()
    while (n > 0) { sb.insert(0, 'A' + (n - 1) % 26); n = (n - 1) / 26 }
    return sb.toString()
}

@Composable
private fun SheetView(sheets: List<OfficeText.Sheet>, notes: List<String>) {
    var at by remember(sheets) { mutableStateOf(0) }
    val sheet = sheets[at.coerceIn(0, sheets.lastIndex)]
    Column(Modifier.fillMaxSize().testTag("file-preview-sheet")) {
        notes.forEach { Text(it, color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)) }
        if (sheets.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            sheets.forEachIndexed { i, s -> PillButton(s.name.ifBlank { "Sheet ${i + 1}" }, { at = i }, primary = i == at, modifier = Modifier.testTag("sheet-tab-$i")) }
        }
        val cols = sheet.rows.maxOfOrNull { it.size } ?: 0
        if (cols == 0) { Text("This sheet is empty.", color = A.dim, modifier = Modifier.padding(16.dp)); return@Column }
        val cellW = 112.dp; val numW = 40.dp
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp).horizontalScroll(rememberScrollState())) {
            LazyColumn(Modifier.width(numW + cellW * cols + 16.dp).fillMaxHeight().testTag("sheet-rows"), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 8.dp)) {
                item { Row(Modifier.height(IntrinsicSize.Min)) { Cell("", numW, head = true); repeat(cols) { Cell(columnName(it), cellW, head = true) } } }
                itemsIndexed(sheet.rows) { i, row ->
                    Row(Modifier.height(IntrinsicSize.Min)) { Cell("${i + 1}", numW, head = true); repeat(cols) { c -> Cell(row.getOrNull(c).orEmpty(), cellW) } }
                }
            }
        }
    }
}

@Composable
private fun Cell(text: String, w: Dp, head: Boolean = false) {
    Box(Modifier.width(w).fillMaxHeight().heightIn(min = 28.dp).background(if (head) A.bubble else Color.Transparent).border(0.5.dp, A.border).padding(horizontal = 6.dp, vertical = 4.dp),
        contentAlignment = if (head) Alignment.Center else Alignment.CenterStart) {
        Text(text, color = if (head) A.dim else A.text, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

/** A font file, written out in itself at a few sizes. */
@Composable
private fun FontBody(file: File, onFail: (String) -> Unit) {
    val loaded by produceState<Result<android.graphics.Typeface>?>(null, file.path) {
        value = withContext(Dispatchers.IO) { runCatching { android.graphics.Typeface.createFromFile(file)?.takeIf { it != android.graphics.Typeface.DEFAULT } ?: error("not a font") } }
    }
    val r = loaded ?: run { Spinner(); return }
    val tf = r.getOrNull()
    if (tf == null) { LaunchedEffect(file.path) { onFail("This font could not be loaded. It may be damaged, or a kind of font this phone does not read.") }; return }
    val family = remember(tf) { FontFamily(tf) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp).testTag("file-preview-font"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Aa", color = A.text, fontFamily = family, fontSize = 72.sp, lineHeight = 80.sp)
        Text("ABCDEFGHIJKLMNOPQRSTUVWXYZ\nabcdefghijklmnopqrstuvwxyz\n0123456789  .,;:!?&@#%()[]", color = A.text, fontFamily = family, fontSize = 18.sp, lineHeight = 27.sp)
        listOf(14, 20, 28, 40).forEach { s ->
            Column {
                Text("$s", color = A.dim, fontSize = 11.sp)
                Text("The quick brown fox jumps over the lazy dog.", color = A.text, fontFamily = family, fontSize = s.sp, lineHeight = (s * 1.3f).sp)
            }
        }
    }
}
