package com.aura.agent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aura.agent.R
import com.aura.agent.agent.StepView
import com.aura.agent.data.Attachments
import com.aura.agent.data.MessageEntity

/** green and red rows of a diff, readable on both themes */
private val AddBg @Composable get() = if (A.dark) Color(0xFF1E3A26) else Color(0xFFE6F4E3)
private val AddText @Composable get() = if (A.dark) Color(0xFF8FD69A) else Color(0xFF2F7A35)
private val DelBg @Composable get() = if (A.dark) Color(0xFF45201F) else Color(0xFFFBE7E5)
private val DelText @Composable get() = if (A.dark) Color(0xFFF2A39C) else Color(0xFFB3261E)

internal fun markIcon(m: StepView.Mark) = when (m) {
    StepView.Mark.TERMINAL -> R.drawable.ic_terminal
    StepView.Mark.FILE -> R.drawable.ic_file
    StepView.Mark.SEARCH -> R.drawable.ic_search
    StepView.Mark.WEB -> R.drawable.ic_globe
    StepView.Mark.GITHUB -> R.drawable.ic_github
    StepView.Mark.KEY -> R.drawable.ic_key
    StepView.Mark.TASK -> R.drawable.ic_tasks
    StepView.Mark.WATCH -> R.drawable.ic_eye
    StepView.Mark.OTHER -> R.drawable.ic_bolt
}

/**
 * The steps of the folded line that [stepId] opens, the same run the chat shows as "Ran 3 commands": the sheet lists only that run,
 * not the whole turn or the whole chat. A step still running is part of its run here, so it shows with its spinner.
 */
internal fun summaryItems(messages: List<MessageEntity>, stepId: String): List<MessageEntity> =
    ChatRow.build(messages, emptySet()).firstNotNullOfOrNull { r -> (r as? ChatRow.Steps)?.steps?.takeIf { s -> s.any { it.id == stepId } } }
        ?: messages.filter { it.id == stepId && it.role == "tool" }

/**
 * One run of steps, a line down the left, a small box with a mark for each step
 * (a terminal for a command, a page for a file, a magnifier for a search), what the step did, and an arrow to open it. A file it
 * wrote shows its first lines in green with the number of lines added. Tap a step for its full output or the whole change.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SummarySheet(items: List<MessageEntity>, live: Map<String, String>, onDismiss: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var open by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = sheet, containerColor = A.bg,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(width = 40.dp, height = 4.dp).clip(CircleShape).background(A.border)) },
        modifier = Modifier.testTag("summary-sheet"),
    ) {
        val cur = items.firstOrNull { it.id == open }
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.94f)) {
            if (cur == null) {
                val title = remember(items.map { it.id }) { com.aura.agent.agent.StepSummary.title(items.filter { it.role == "tool" }.map { it.toolName.orEmpty() to it.toolArgs }) }
                SheetHeader(title, null, R.drawable.ic_close, onDismiss, "summary-close")
                LazyColumn(Modifier.fillMaxSize().testTag("summary-list"), contentPadding = PaddingValues(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 28.dp)) {
                    itemsIndexed(items, key = { _, m -> m.id }) { i, m ->
                        TimelineRow(m, live[m.id], first = i == 0, last = i == items.lastIndex) { open = m.id }
                    }
                }
            } else {
                androidx.activity.compose.BackHandler { open = null }
                StepDetail(cur, live[cur.id]) { open = null }
            }
        }
    }
}

@Composable
private fun SheetHeader(title: String, sub: String?, icon: Int, onIcon: () -> Unit, tag: String) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).heightIn(min = 56.dp)) {
        IconBtn(icon, onIcon, modifier = Modifier.align(Alignment.CenterStart).testTag(tag), size = 44.dp)
        Column(Modifier.align(Alignment.Center).padding(horizontal = 56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = A.text, fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.testTag("$tag-title"))
            if (sub != null) Text(sub, color = A.dim, fontSize = 14.sp, maxLines = 1)
        }
    }
}

@Composable
private fun TimelineRow(m: MessageEntity, liveText: String?, first: Boolean, last: Boolean, onOpen: () -> Unit) {
    val rail = A.border
    val tool = m.role == "tool"
    val running = liveText != null
    val diffs = remember(m.toolName, m.toolArgs) { if (tool) StepView.diffs(m.toolName.orEmpty(), m.toolArgs) else emptyList() }
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(12.dp)).clickable(onClick = onOpen).testTag(if (tool) "summary-step" else "summary-text"),
    ) {
        // the line down the left joins every step; the first starts at its mark and the last ends there
        Box(Modifier.width(40.dp).fillMaxHeight().drawBehind {
            val x = size.width / 2
            val mid = 30.dp.toPx()
            drawLine(rail, Offset(x, if (first) mid else 0f), Offset(x, if (last) mid else size.height), strokeWidth = 1.5.dp.toPx())
        }) {
            if (tool) Box(
                Modifier.padding(top = 12.dp).align(Alignment.TopCenter).size(36.dp).clip(RoundedCornerShape(10.dp)).background(A.surface)
                    .border(1.dp, if (m.isError) A.danger.copy(alpha = 0.6f) else A.border, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    running -> PixelTiger(height = 16.dp)
                    m.isError -> AIcon(R.drawable.ic_close, tint = A.danger, size = 18.dp)
                    else -> AIcon(markIcon(StepView.mark(m.toolName.orEmpty())), tint = A.text, size = 18.dp)
                }
            } else Box(Modifier.padding(top = 24.dp).align(Alignment.TopCenter).size(11.dp).clip(CircleShape).background(A.border))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).padding(vertical = 14.dp)) {
            if (tool) {
                val title = remember(m.toolName, m.toolArgs, running) { StepView.title(m.toolName.orEmpty(), m.toolArgs, running) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = A.text, fontSize = 17.sp, fontWeight = FontWeight.Medium, lineHeight = 23.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).testTag("summary-step-title"))
                    if (diffs.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Text("+" + diffs.sumOf { it.added }, color = AddText, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        val del = diffs.sumOf { it.removed }
                        if (del > 0) Text("  −$del", color = DelText, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    }
                }
                when {
                    running -> Text("Running", color = A.accent, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
                    m.isError -> Text("Failed", color = A.danger, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
                }
                diffs.firstOrNull()?.let { d -> DiffPreview(d, Modifier.padding(top = 10.dp)) }
            } else {
                val thought = m.content.isBlank()
                if (thought) Text("Thought process", color = A.dim, fontSize = 13.sp, modifier = Modifier.padding(bottom = 2.dp).testTag("summary-thought"))
                Text(
                    (if (thought) m.thinking.orEmpty() else m.content).replace(Regex("[*_`#>]+"), "").trim(), color = if (thought) A.dim else A.text, fontFamily = HeadFont, fontSize = 17.sp, lineHeight = 25.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 18.dp, modifier = Modifier.padding(top = if (tool) 21.dp else 17.dp, start = 8.dp))
    }
}

/** The first lines of a change, fading out at the bottom. */
@Composable
private fun DiffPreview(d: StepView.Diff, modifier: Modifier = Modifier) {
    val bg = A.bg
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, A.border, RoundedCornerShape(12.dp)).background(A.surface)
            .heightIn(max = 260.dp)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                if (d.lines.size > 9) drawRect(Brush.verticalGradient(0.7f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
            }
            .testTag("summary-diff"),
    ) {
        d.lines.take(12).forEach { DiffLine(it, wrap = false) }
    }
}

@Composable
private fun DiffLine(l: StepView.Line, wrap: Boolean) {
    val bg = when (l.kind) { '+' -> AddBg; '-' -> DelBg; else -> Color.Transparent }
    val fg = when (l.kind) { '+' -> AddText; '-' -> DelText; else -> A.dim }
    Row(Modifier.fillMaxWidth().background(bg).padding(vertical = 2.dp)) {
        Text((if (l.kind == ' ') " " else l.kind.toString()) + l.no, color = fg, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 20.sp,
            textAlign = TextAlign.End, modifier = Modifier.width(52.dp).padding(end = 10.dp))
        Text(l.text.ifEmpty { " " }, color = if (l.kind == ' ') A.dim else A.text, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 20.sp,
            maxLines = if (wrap) Int.MAX_VALUE else 1, softWrap = wrap, overflow = if (wrap) TextOverflow.Clip else TextOverflow.Ellipsis)
    }
}

/** One step opened: what it did, whether it worked, and all of it (the whole change, or the command and everything it printed). */
@Composable
private fun StepDetail(m: MessageEntity, liveText: String?, onBack: () -> Unit) {
    val tool = m.role == "tool"
    val running = liveText != null
    val title = remember(m.id, running) { if (tool) StepView.title(m.toolName.orEmpty(), m.toolArgs, running) else if (m.content.isBlank()) "Thought process" else "Message" }
    val status = when { !tool -> null; running -> "Running"; m.isError -> "Failed"; else -> "Completed" }
    SheetHeader(title, status, R.drawable.ic_back, onBack, "summary-back")
    Box(Modifier.fillMaxWidth().height(1.dp).background(A.border))
    val diffs = remember(m.id) { if (tool) StepView.diffs(m.toolName.orEmpty(), m.toolArgs) else emptyList() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("summary-detail")) {
        when {
            !tool -> SelectionContainer { Markdown(m.content.ifBlank { m.thinking.orEmpty() }, Modifier.padding(20.dp)) }
            diffs.isNotEmpty() -> diffs.forEach { d ->
                Row(Modifier.fillMaxWidth().background(A.surface).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(d.path, color = A.dim, fontFamily = FontFamily.Monospace, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Text("  +${d.added}", color = AddText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    if (d.removed > 0) Text("  −${d.removed}", color = DelText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
                // long lines scroll sideways; every row's color still runs the full width
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val screen = maxWidth
                    Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        SelectionContainer { Column(Modifier.width(IntrinsicSize.Max).widthIn(min = screen)) { d.lines.forEach { DiffLine(it, wrap = false) } } }
                    }
                }
                if (m.content.isNotBlank() && m.content.trim() != "ok") Text(m.content.take(600), color = A.dim, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(16.dp))
            }
            else -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val cmd = remember(m.id) { com.aura.agent.agent.Tools.detail(m.toolName.orEmpty(), m.toolArgs).let { d ->
                    runCatching { (kotlinx.serialization.json.Json.parseToJsonElement(m.toolArgs.orEmpty()) as? kotlinx.serialization.json.JsonObject)
                        ?.let { o -> listOf("command", "cmd", "query", "url", "question").firstNotNullOfOrNull { k -> (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.content } } }.getOrNull() ?: d } }
                if (cmd.isNotBlank()) Block(if (StepView.mark(m.toolName.orEmpty()) == StepView.Mark.TERMINAL) "Command" else "Input", cmd)
                else if (!m.toolArgs.isNullOrBlank() && m.toolArgs != "{}") Block("Input", m.toolArgs.take(4000))
                Block(if (running) "Output so far" else "Output", (if (running) liveText.orEmpty() else m.content).ifBlank { "(nothing)" }.takeLast(20_000))
                Attachments.parse(m.attachments).forEach { f -> Text("${f.name}  ·  ${Attachments.human(f.size)}", color = A.dim, fontSize = 13.sp) }
            }
        }
    }
}

@Composable
private fun Block(label: String, text: String) {
    Text(label, color = A.dim, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(A.code).border(1.dp, A.border, RoundedCornerShape(12.dp))) {
        SelectionContainer {
            Text(text, color = A.text, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp,
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(12.dp))
        }
    }
}
