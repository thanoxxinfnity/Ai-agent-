package com.aura.agent.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aura.agent.MainVM
import com.aura.agent.R
import com.aura.agent.data.ChatTask
import com.aura.agent.data.TaskList

/** "Running the tests", "Next: Run the tests" or "All 4 tasks done": what the strip above the message box says. */
internal fun taskStripText(tasks: List<ChatTask>): String {
    val now = tasks.firstOrNull { it.working }
    return when {
        now != null -> now.active.ifBlank { now.subject }
        tasks.all { it.done } -> if (tasks.size == 1) "The task is done" else "All ${tasks.size} tasks done"
        else -> "Next: " + tasks.first { !it.done }.subject
    }
}

/** "just now", "4 min ago", "2 h ago", "yesterday" or "12 Mar": when something in a task's activity happened */
internal fun taskWhen(ms: Long, now: Long = System.currentTimeMillis()): String {
    if (ms <= 0) return ""
    val s = (now - ms) / 1000
    return when {
        s < 60 -> "just now"
        s < 3600 -> "${s / 60} min ago"
        s < 86_400 -> "${s / 3600} h ago"
        s < 2 * 86_400 -> "yesterday"
        else -> java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(java.util.Date(ms))
    }
}

/** A sheet's heading: a serif title, an optional line under it and, when given, a close button on the right. */
@Composable
internal fun SheetHeading(title: String, sub: String? = null, subTag: String? = null, onClose: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = A.text, fontFamily = FontFamily.Serif, fontSize = 24.sp, lineHeight = 30.sp)
            if (!sub.isNullOrBlank()) Text(sub, color = A.dim, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp).then(if (subTag != null) Modifier.testTag(subTag) else Modifier))
        }
        if (onClose != null) IconBtn(R.drawable.ic_close, onClose, size = 36.dp)
    }
}

/** the mark in front of a task: an empty ring (to do), a spinning ring (being worked on), a filled tick (done) */
@Composable
private fun TaskMark(t: ChatTask, running: Boolean, size: Dp = 18.dp) {
    when {
        t.done -> Box(Modifier.size(size).clip(CircleShape).background(A.accent), contentAlignment = Alignment.Center) { AIcon(R.drawable.ic_check, tint = A.onAccent, size = size * 0.62f) }
        t.working && running -> CircularProgressIndicator(color = A.accent, strokeWidth = 2.dp, modifier = Modifier.size(size))
        t.working -> Box(Modifier.size(size).clip(CircleShape).border(2.dp, A.accent, CircleShape), contentAlignment = Alignment.Center) {
            Box(Modifier.size(size * 0.4f).clip(CircleShape).background(A.accent))
        }
        else -> Box(Modifier.size(size).clip(CircleShape).border(1.5.dp, A.dim.copy(alpha = 0.7f), CircleShape))
    }
}

/**
 * The chat's task list above the message box, the way a coding agent shows its plan: one line with the task being worked on and how
 * many are done; tapped, it opens into the whole checklist (done ones struck through), with "All tasks" for the full sheet.
 */
@Composable
internal fun TaskStrip(tasks: List<ChatTask>, running: Boolean, onOpen: () -> Unit) {
    if (tasks.isEmpty()) return
    var open by rememberSaveable { mutableStateOf(false) }
    val done = tasks.count { it.done }
    val working = tasks.firstOrNull { it.working }
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "task-chevron")
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 3.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, A.border, RoundedCornerShape(16.dp))
            .background(A.surface).animateContentSize(),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp).testTag("task-strip"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                working != null -> TaskMark(working, running, 15.dp)
                done == tasks.size -> TaskMark(tasks.last(), running, 15.dp)
                else -> AIcon(R.drawable.ic_tasks, tint = A.dim, size = 15.dp)
            }
            Spacer(Modifier.width(10.dp))
            Text(
                taskStripText(tasks), color = A.text, fontSize = 13.5.sp, fontWeight = if (working != null) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).testTag("task-strip-text"),
            )
            Spacer(Modifier.width(8.dp))
            // done out of all, drawn as a small ring that fills up
            Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(progress = { done.toFloat() / tasks.size }, color = A.accent, strokeWidth = 2.dp, trackColor = A.border, modifier = Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(6.dp))
            Text("$done/${tasks.size}", color = A.dim, fontSize = 12.sp, modifier = Modifier.testTag("task-strip-count"))
            Spacer(Modifier.width(4.dp))
            AIcon(R.drawable.ic_chevron_down, tint = A.dim, size = 14.dp, modifier = Modifier.rotate(turn))
        }
        if (open) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(A.border))
            Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp).testTag("task-strip-list")) {
                val shown = tasks.take(6)
                for (t in shown) Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                    Box(Modifier.padding(top = 2.dp)) { TaskMark(t, running, 14.dp) }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (t.working) t.active.ifBlank { t.subject } else t.subject,
                        color = when { t.done -> A.dim; t.working -> A.text; else -> A.text.copy(alpha = 0.85f) },
                        fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (t.working) FontWeight.Medium else FontWeight.Normal,
                        textDecoration = if (t.done) TextDecoration.LineThrough else null,
                    )
                }
                if (tasks.size > shown.size) Text("+${tasks.size - shown.size} more", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(start = 24.dp, top = 2.dp))
                Text(
                    "All tasks", color = A.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 4.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onOpen).padding(vertical = 6.dp, horizontal = 2.dp).testTag("task-strip-open"),
                )
            }
        }
    }
}

/** the tick box in the sheet: a bigger touch target around the mark */
@Composable
private fun TaskBox(t: ChatTask, running: Boolean, onToggle: () -> Unit) {
    Box(Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onToggle).testTag("task-check-${t.id}"), contentAlignment = Alignment.Center) {
        TaskMark(t, running, 20.dp)
    }
}

/**
 * The chat's tasks: what the AI planned and the user added. In progress first, then what is next, then what is done (folded away).
 * A task opens to its status, description and activity. New tasks are typed in the box at the bottom; "Continue the open tasks" asks
 * the AI to work through what is still open.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TasksSheet(vm: MainVM, chatId: String, running: Boolean, onContinue: () -> Unit, onDismiss: () -> Unit) {
    val tasks by remember(chatId) { vm.appRef.tasks.flow(chatId) }.collectAsState(initial = vm.appRef.tasks.of(chatId))
    var open by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = A.bg, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val shown = open?.let { id -> tasks.firstOrNull { it.id == id } }
        if (shown != null) TaskDetail(vm, chatId, shown) { open = null }
        else TaskListView(vm, chatId, tasks, running, onOpen = { open = it }, onContinue = onContinue)
    }
}

@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text.uppercase(), color = A.dim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp, modifier = Modifier.weight(1f))
        trailing()
    }
}

@Composable
private fun TaskRow(vm: MainVM, chatId: String, t: ChatTask, running: Boolean, last: Boolean, onOpen: (String) -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpen(t.id) }.padding(vertical = 4.dp).testTag("task-${t.id}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TaskBox(t, running) { vm.setTaskStatus(chatId, t.id, if (t.done) ChatTask.PENDING else ChatTask.DONE) }
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                Text(
                    t.subject, color = if (t.done) A.dim else A.text, fontSize = 15.sp, lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (t.working) FontWeight.Medium else FontWeight.Normal, textDecoration = if (t.done) TextDecoration.LineThrough else null,
                )
                val sub = listOfNotNull(
                    if (t.working) (t.active.ifBlank { null } ?: "In progress") else null,
                    t.description.lineSequence().firstOrNull()?.trim()?.takeIf { it.isNotBlank() && !t.working && !t.done },
                    if (t.byYou) "added by you" else null,
                ).joinToString(" · ")
                if (sub.isNotBlank()) Text(sub, color = if (t.working) A.accent else A.dim, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
            }
            Text("#" + t.id, color = A.dim.copy(alpha = 0.7f), fontSize = 11.sp, modifier = Modifier.padding(start = 8.dp, end = 4.dp))
        }
        if (!last) Box(Modifier.padding(start = 42.dp).fillMaxWidth().height(1.dp).background(A.border.copy(alpha = 0.6f)))
    }
}

@Composable
private fun TaskListView(vm: MainVM, chatId: String, tasks: List<ChatTask>, running: Boolean, onOpen: (String) -> Unit, onContinue: () -> Unit) {
    var draft by remember { mutableStateOf("") }
    var showDone by rememberSaveable { mutableStateOf(true) }
    val now = tasks.filter { it.working }
    val next = tasks.filter { !it.working && !it.done }
    val done = tasks.filter { it.done }
    val add = { if (draft.isNotBlank()) { vm.addTask(chatId, draft); draft = "" } }
    LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp).testTag("tasks-sheet")) {
        item {
            SheetHeading("Tasks", if (tasks.isEmpty()) "Nothing planned yet" else TaskList.progress(tasks), subTag = if (tasks.isEmpty()) null else "tasks-progress")
            if (tasks.isNotEmpty()) Row(Modifier.padding(top = 6.dp, bottom = 4.dp).fillMaxWidth().height(4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                // one segment per task: the plan's shape at a glance
                for (t in tasks.take(24)) Box(Modifier.weight(1f).fillMaxHeight().clip(CircleShape).background(when { t.done -> A.accent; t.working -> A.accent.copy(alpha = 0.45f); else -> A.border }))
            }
        }
        if (tasks.isEmpty()) item {
            Text(
                "For long work Aura writes its plan here and ticks each step off as it goes. You can add your own tasks too: Aura reads them and works on them with the rest.",
                color = A.dim, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(vertical = 10.dp).testTag("tasks-empty"),
            )
        }
        if (now.isNotEmpty()) {
            item { SectionLabel("In progress") }
            items(now, key = { it.id }) { t -> TaskRow(vm, chatId, t, running, t == now.last(), onOpen) }
        }
        if (next.isNotEmpty()) {
            item { SectionLabel("Up next") }
            items(next, key = { it.id }) { t -> TaskRow(vm, chatId, t, running, t == next.last(), onOpen) }
        }
        if (done.isNotEmpty()) {
            item {
                SectionLabel("Done (${done.size})", Modifier.clip(RoundedCornerShape(8.dp)).clickable { showDone = !showDone }) {
                    Text("Clear", color = A.dim, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.clearDoneTasks(chatId) }.padding(horizontal = 8.dp, vertical = 4.dp).testTag("task-clear-done"))
                    AIcon(R.drawable.ic_chevron_down, tint = A.dim, size = 14.dp, modifier = Modifier.rotate(if (showDone) 180f else 0f))
                }
            }
            if (showDone) items(done, key = { it.id }) { t -> TaskRow(vm, chatId, t, running, t == done.last(), onOpen) }
        }
        item {
            // a new task, typed like a message
            Row(
                Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, A.border, RoundedCornerShape(16.dp)).background(A.surface)
                    .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AIcon(R.drawable.ic_plus, tint = A.dim, size = 16.dp)
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    if (draft.isEmpty()) Text("Add a task", color = A.dim, fontSize = 15.sp)
                    BasicTextField(
                        draft, { draft = it.take(TaskList.SUBJECT_MAX) }, singleLine = true,
                        textStyle = TextStyle(color = A.text, fontSize = 15.sp), cursorBrush = SolidColor(A.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }),
                        modifier = Modifier.fillMaxWidth().testTag("task-add-field"),
                    )
                }
                val can = draft.isNotBlank()
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(if (can) A.accent else A.border).clickable(enabled = can) { add() }.testTag("task-add"),
                    contentAlignment = Alignment.Center,
                ) { AIcon(R.drawable.ic_send, tint = if (can) A.onAccent else A.dim, size = 16.dp) }
            }
        }
        if (tasks.any { !it.done } && !running) item {
            Row(Modifier.padding(top = 14.dp)) {
                PillButton("Continue the open tasks", onContinue, icon = R.drawable.ic_bolt, modifier = Modifier.testTag("task-continue"))
            }
        }
    }
}

private fun statusLabel(s: String) = when (s) { ChatTask.WORKING -> "In progress"; ChatTask.DONE -> "Done"; else -> "To do" }

@Composable
private fun TaskDetail(vm: MainVM, chatId: String, t: ChatTask, onBack: () -> Unit) {
    var subject by remember(t.id) { mutableStateOf(t.subject) }
    var desc by remember(t.id) { mutableStateOf(t.description) }
    LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp).testTag("task-detail"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBtn(R.drawable.ic_back, { vm.editTask(chatId, t.id, subject, desc); onBack() }, size = 36.dp, modifier = Modifier.testTag("task-back"))
                Spacer(Modifier.width(4.dp))
                Text("Task #${t.id}", color = A.dim, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Text(if (t.byYou) "Added by you" else "Added by Aura", color = A.dim, fontSize = 12.sp)
            }
        }
        item {
            // the title, edited in place in the heading's own type
            BasicTextField(
                subject, { subject = it.take(TaskList.SUBJECT_MAX).replace("\n", " ") },
                textStyle = TextStyle(color = if (t.done) A.dim else A.text, fontFamily = FontFamily.Serif, fontSize = 24.sp, lineHeight = 30.sp,
                    textDecoration = if (t.done) TextDecoration.LineThrough else null),
                cursorBrush = SolidColor(A.accent), modifier = Modifier.fillMaxWidth().testTag("task-subject"),
            )
            if (t.working && t.active.isNotBlank()) Text(t.active, color = A.accent, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
        }
        item {
            // status as one segmented control
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(A.border.copy(alpha = 0.45f)).padding(3.dp)) {
                for (s in listOf(ChatTask.PENDING, ChatTask.WORKING, ChatTask.DONE)) {
                    val on = t.status == s
                    Row(
                        Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(if (on) A.surface else Color.Transparent)
                            .then(if (on) Modifier.border(1.dp, A.border, RoundedCornerShape(9.dp)) else Modifier)
                            .clickable { vm.setTaskStatus(chatId, t.id, s) }.padding(vertical = 9.dp).testTag("task-status-$s"),
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (on) { TaskMark(t, false, 12.dp); Spacer(Modifier.width(6.dp)) }
                        Text(statusLabel(s), color = if (on) A.text else A.dim, fontSize = 13.sp, fontWeight = if (on) FontWeight.Medium else FontWeight.Normal)
                    }
                }
            }
        }
        item { Field("Description", desc, { desc = it.take(TaskList.DESCRIPTION_MAX) }, singleLine = false, minLines = 3, placeholder = "What needs to be done, and how to tell it is done", tag = "task-desc") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Save", { vm.editTask(chatId, t.id, subject, desc); onBack() }, enabled = subject.isNotBlank() && (subject != t.subject || desc != t.description), modifier = Modifier.testTag("task-save"))
                PillButton("Delete", { vm.deleteTask(chatId, t.id); onBack() }, danger = true, icon = R.drawable.ic_trash, modifier = Modifier.testTag("task-delete"))
            }
        }
        item { SectionLabel("Activity") }
        val notes = t.notes.asReversed()
        items(notes.size) { i ->
            val n = notes[i]
            // a timeline: a dot per event, joined by a thin line
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).testTag("task-history")) {
                Column(Modifier.width(14.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.padding(top = 5.dp).size(8.dp).clip(CircleShape).background(if (i == 0) A.accent else A.dim.copy(alpha = 0.5f)))
                    if (i < notes.size - 1) Box(Modifier.width(1.5.dp).weight(1f).background(A.border))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).padding(bottom = 12.dp)) {
                    Text(n.text, color = A.text, fontSize = 13.5.sp, lineHeight = 19.sp)
                    Text(taskWhen(n.at), color = A.dim, fontSize = 11.5.sp, modifier = Modifier.padding(top = 1.dp))
                }
            }
        }
    }
}
