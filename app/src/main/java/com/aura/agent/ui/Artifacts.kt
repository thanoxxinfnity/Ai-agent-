package com.aura.agent.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.aura.agent.R
import com.aura.agent.agent.ArtifactParse

/** An answer that may hold artifacts: text parts as Markdown, each artifact as a compact card that opens the viewer. */
@Composable
fun AnswerWithArtifacts(text: String) {
    val parts = remember(text) { ArtifactParse.split(text) }
    var openArt by remember { mutableStateOf<ArtifactParse.Part.Art?>(null) }
    Column(Modifier.fillMaxWidth()) {
        parts.forEach { p ->
            when (p) {
                is ArtifactParse.Part.Text -> SelectionContainer { Markdown(p.text.trim('\n')) }
                is ArtifactParse.Part.Art -> ArtifactCard(p) { openArt = p }
            }
        }
    }
    // the sheet follows the newest text of the artifact it opened, so a still-streaming artifact keeps growing in the viewer
    openArt?.let { o -> ArtifactSheet(parts.filterIsInstance<ArtifactParse.Part.Art>().firstOrNull { it.title == o.title } ?: o) { openArt = null } }
}

@Composable
private fun ArtifactCard(a: ArtifactParse.Part.Art, onOpen: () -> Unit) {
    val clip = LocalClipboardManager.current
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(14.dp)).background(A.surface).border(1.dp, A.border, RoundedCornerShape(14.dp))
            .clickable(onClick = onOpen).padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp).testTag("artifact-card"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(A.code), contentAlignment = Alignment.Center) {
            AIcon(if (a.previewable) R.drawable.ic_eye else R.drawable.ic_file, tint = A.think, size = 18.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(a.title, color = A.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("artifact-title"))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val badge = a.language.ifBlank { a.type }
                if (badge.isNotBlank()) Text(badge, color = A.think, fontSize = 11.sp, modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(A.think.copy(alpha = 0.12f)).padding(horizontal = 6.dp, vertical = 1.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (a.complete) "${a.lines} lines" else "Generating... ${a.lines} lines", color = A.dim, fontSize = 12.sp, modifier = Modifier.testTag("artifact-status"))
            }
        }
        IconBtn(R.drawable.ic_copy, { clip.setText(AnnotatedString(a.body)) }, tint = A.dim, size = 36.dp, modifier = Modifier.testTag("artifact-copy"))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArtifactSheet(a: ArtifactParse.Part.Art, onDismiss: () -> Unit) {
    var tab by remember { mutableStateOf(if (a.previewable && a.complete) 1 else 0) }
    val clip = LocalClipboardManager.current
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = A.bg, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).testTag("artifact-sheet")) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(a.title, color = A.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text((a.language.ifBlank { a.type }) + " · " + (if (a.complete) "${a.lines} lines" else "generating..."), color = A.dim, fontSize = 12.sp)
                }
                IconBtn(R.drawable.ic_copy, { clip.setText(AnnotatedString(a.body)) }, tint = A.dim, size = 40.dp)
                IconBtn(R.drawable.ic_close, onDismiss, tint = A.dim, size = 40.dp)
            }
            if (a.previewable || a.type == "markdown") Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Code", "Preview").forEachIndexed { i, name ->
                    Text(name, color = if (tab == i) A.onAccent else A.dim, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.clip(CircleShape).background(if (tab == i) A.text else Color.Transparent).border(1.dp, A.border, CircleShape)
                            .clickable { tab = i }.padding(horizontal = 14.dp, vertical = 6.dp).testTag("artifact-tab-" + name.lowercase()))
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                when {
                    tab == 1 && a.previewable -> ArtifactWebView(a.body, a.type == "svg" || a.language == "svg")
                    tab == 1 && a.type == "markdown" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { Markdown(a.body) }
                    else -> CodeView(a.body, a.language)
                }
            }
        }
    }
}

@Composable
private fun CodeView(code: String, lang: String) {
    val dark = A.dark
    val hl = remember(code, lang, dark) { Highlight.annotate(code, lang, dark) }
    Box(Modifier.fillMaxSize().padding(horizontal = 12.dp).clip(RoundedCornerShape(12.dp)).background(A.code)) {
        SelectionContainer {
            Text(hl, color = A.text, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp,
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(12.dp).testTag("artifact-code"))
        }
    }
}

/**
 * The live preview: a WebView with JavaScript on (the page runs as written), no access to the phone's files or content providers and no bridge
 * into the app; links that leave the page open in the browser. It is torn down completely when the sheet closes, so it holds no memory afterwards.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun ArtifactWebView(body: String, svg: Boolean, tag: String = "artifact-preview") {
    val html = if (svg) "<!DOCTYPE html><html><head><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><style>svg{max-width:100%;height:auto}</style></head>" +
        "<body style=\"margin:0;display:flex;justify-content:center;background:#fff\">$body</body></html>" else body
    var view by remember { mutableStateOf<WebView?>(null) }
    AndroidView(
        modifier = Modifier.fillMaxSize().testTag(tag),
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.setSupportMultipleWindows(false)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                        runCatching { v.context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.url.toString())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        return true
                    }
                }
                loadDataWithBaseURL("https://artifact.aura.local/", html, "text/html", "utf-8", null)
                view = this
            }
        },
    )
    DisposableEffect(Unit) {
        onDispose {
            view?.apply { stopLoading(); loadUrl("about:blank"); clearHistory(); removeAllViews(); (parent as? android.view.ViewGroup)?.removeView(this); destroy() }
            view = null
        }
    }
}

/** A small, fast syntax highlighter (keywords, strings, comments, numbers, tags) good enough for reading code on a phone. */
object Highlight {
    private val keywords = (
        "fun val var class object interface data sealed enum when if else for while do return break continue import package private public protected internal override suspend " +
            "def lambda pass yield async await try catch except finally raise throw throws new this self super null None nil true false True False let const function var static void int long float double boolean char string " +
            "struct impl trait pub mut match use mod crate extends implements in is as not and or from with typeof instanceof switch case default export"
        ).split(' ').toSet()
    private val token = Regex("(//[^\\n]*|#(?![0-9a-fA-F]{3,6}\\b)[^\\n]*|/\\*[\\s\\S]*?\\*/|<!--[\\s\\S]*?-->)|(\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'|`[^`]*`)|(\\b\\d+(?:\\.\\d+)?\\b)|(</?[A-Za-z][\\w-]*)|(\\b[A-Za-z_][\\w]*\\b)")

    fun annotate(code: String, lang: String, dark: Boolean): AnnotatedString {
        val kw = if (dark) Color(0xFFC792EA) else Color(0xFF7B2FA8)
        val str = if (dark) Color(0xFFC3E88D) else Color(0xFF2E7D32)
        val num = if (dark) Color(0xFFF78C6C) else Color(0xFFB8551C)
        val com = if (dark) Color(0xFF7F848E) else Color(0xFF8A8A80)
        val tag = if (dark) Color(0xFF82AAFF) else Color(0xFF1F5FB8)
        val hashComments = lang in setOf("python", "py", "bash", "sh", "shell", "ruby", "rb", "yaml", "yml", "toml", "r", "perl")
        val src = if (code.length > 120_000) code.take(120_000) else code
        return buildAnnotatedString {
            append(src)
            for (m in token.findAll(src)) {
                val g = m.groups
                val style = when {
                    g[1] != null -> if (m.value.startsWith("#") && !hashComments) null else SpanStyle(color = com, fontStyle = FontStyle.Italic)
                    g[2] != null -> SpanStyle(color = str)
                    g[3] != null -> SpanStyle(color = num)
                    g[4] != null -> SpanStyle(color = tag)
                    g[5] != null && m.value in keywords -> SpanStyle(color = kw, fontWeight = FontWeight.Medium)
                    else -> null
                } ?: continue
                addStyle(style, m.range.first, m.range.last + 1)
            }
        }
    }
}
