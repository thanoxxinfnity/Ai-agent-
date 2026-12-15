package com.aura.agent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aura.agent.MainVM
import com.aura.agent.R
import com.aura.agent.data.MyCommand
import com.aura.agent.data.ReplyStyles

@Composable
private fun Choice(label: String, on: Boolean, tag: String, onClick: () -> Unit) {
    Text(label, color = if (on) A.onAccent else A.text, fontSize = 13.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.clip(CircleShape).background(if (on) A.accent else A.surface).border(1.dp, if (on) A.accent else A.border, CircleShape)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp).testTag(tag))
}

/** How the AI writes (a style), for every chat: Normal or one of the styles. */
@Composable
fun ReplyStyleRow(vm: MainVM) {
    val style by vm.extras.replyStyle.collectAsState()
    Text("Reply style", color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 2.dp, top = 4.dp))
    Text(ReplyStyles.of(style)?.hint ?: "Normal: Aura picks the length and tone for each question", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp,
        modifier = Modifier.padding(start = 2.dp, bottom = 8.dp).testTag("reply-style-hint"))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Choice("Normal", style.isEmpty(), "style-normal") { vm.extras.setReplyStyle("") }
        ReplyStyles.ALL.forEach { s -> Choice(s.title, style == s.id, "style-${s.id}") { vm.extras.setReplyStyle(s.id) } }
    }
}

/** How big the chat's text is, with a line in that size to see it. */
@Composable
fun TextSizeRow(vm: MainVM) {
    val scale by vm.extras.chatTextScale.collectAsState()
    Text("Chat text size", color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 2.dp, top = 4.dp))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, v) in listOf("Small" to 0.9f, "Default" to 1f, "Large" to 1.12f, "Extra large" to 1.25f)) {
            Choice(label, kotlin.math.abs(scale - v) < 0.01f, "text-size-" + label.lowercase().replace(' ', '-')) { vm.extras.setChatTextScale(v) }
        }
    }
    Text("This is how messages in the chat will look.", color = A.text, fontSize = (16 * scale).sp, lineHeight = (23 * scale).sp,
        modifier = Modifier.padding(start = 2.dp, bottom = 4.dp).testTag("text-size-sample"))
}

/**
 * The user's own slash commands: a name and the prompt it stands for. Typing "/" in the message box lists them with the built-in
 * ones, and "/name" plus a request sends the prompt with it.
 */
@Composable
fun MyCommandsSection(vm: MainVM) {
    val list by vm.extras.myCommands.collectAsState()
    var editing by remember { mutableStateOf<MyCommand?>(null) }
    var oldName by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }
    Text("Save a prompt you use often as a command. Type / in the message box to pick it, then write the rest: \"/review the login screen\".",
        color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 10.dp, start = 2.dp))
    list.forEach { c ->
        Row(
            Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(14.dp)).border(1.dp, A.border, RoundedCornerShape(14.dp))
                .clickable { editing = c; oldName = c.name; note = "" }.padding(horizontal = 14.dp, vertical = 10.dp).testTag("cmd-${c.name}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("/" + c.name, color = A.accent, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(c.hint.ifBlank { c.prompt }, color = A.dim, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            IconBtn(R.drawable.ic_trash, { vm.extras.removeCommand(c.name) }, tint = A.dim, size = 36.dp, modifier = Modifier.testTag("cmd-remove-${c.name}"))
        }
    }
    val e = editing
    if (e == null) PillButton("New command", { editing = MyCommand("", ""); oldName = null; note = "" }, primary = false, icon = R.drawable.ic_plus, modifier = Modifier.testTag("cmd-new"))
    else {
        var name by remember(e) { mutableStateOf(e.name) }
        var prompt by remember(e) { mutableStateOf(e.prompt) }
        var hint by remember(e) { mutableStateOf(e.hint) }
        Field("Name (you type /name)", name, { name = MyCommand.clean(it).ifEmpty { it.take(1).filter { ch -> ch.isLetterOrDigit() } } }, placeholder = "review", tag = "cmd-name")
        Spacer(Modifier.height(8.dp))
        Field("What it asks the AI", prompt, { prompt = it.take(MyCommand.PROMPT_MAX) }, singleLine = false, minLines = 3,
            placeholder = "Review this like a senior engineer: bugs first, then security, then style. Keep it short.", tag = "cmd-prompt")
        Spacer(Modifier.height(8.dp))
        Field("Short description (optional)", hint, { hint = it.take(60) }, placeholder = "Careful code review", tag = "cmd-hint")
        if (note.isNotBlank()) Text(note, color = A.danger, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp).testTag("cmd-note"))
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Save", {
                val err = vm.extras.saveCommand(MyCommand(name, prompt, hint), oldName)
                if (err == null) { editing = null; note = "" } else note = err
            }, enabled = name.isNotBlank() && prompt.isNotBlank(), modifier = Modifier.testTag("cmd-save"))
            PillButton("Cancel", { editing = null; note = "" }, primary = false)
        }
    }
}

/**
 * Find in chat: a bar under the top bar. It shows how many messages hold the words and steps between them; [onGo] gets the index
 * (in the chat's own order) of the message to show.
 */
@Composable
internal fun FindBar(query: String, onQuery: (String) -> Unit, at: Int, total: Int, onPrev: () -> Unit, onNext: () -> Unit, onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(A.bubble)
            .padding(start = 12.dp, end = 4.dp).testTag("find-bar"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AIcon(R.drawable.ic_search, tint = A.dim, size = 17.dp)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
            if (query.isEmpty()) Text("Find in this chat", color = A.dim, fontSize = 15.sp)
            BasicTextField(query, onQuery, singleLine = true, textStyle = TextStyle(color = A.text, fontSize = 15.sp), cursorBrush = SolidColor(A.accent),
                modifier = Modifier.fillMaxWidth().testTag("find-input"))
        }
        if (query.isNotBlank()) Text(if (total == 0) "No match" else "${at + 1} of $total", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp).testTag("find-count"))
        IconBtn(R.drawable.ic_chevron_down, onNext, tint = if (total > 0) A.text else A.border, size = 36.dp, modifier = Modifier.testTag("find-next"))
        IconBtn(R.drawable.ic_chevron_down, onPrev, tint = if (total > 0) A.text else A.border, size = 36.dp,
            modifier = Modifier.rotate(180f).testTag("find-prev"))
        IconBtn(R.drawable.ic_close, onClose, tint = A.dim, size = 36.dp, modifier = Modifier.testTag("find-close"))
    }
}
