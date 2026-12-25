package com.aura.agent.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aura.agent.App
import com.aura.agent.MainVM
import com.aura.agent.R
import com.aura.agent.Route
import com.aura.agent.agent.Tandem
import com.aura.agent.data.MessageEntity
import com.aura.agent.data.TandemItem
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.Date

/** opens a chat from inside a message */
internal val LocalOpenChat = staticCompositionLocalOf<(String) -> Unit> { {} }

private fun label(s: String) = when (s) {
    Tandem.NEEDS -> "Needs you"; Tandem.READY -> "Ready"; Tandem.DONE -> "Done"; Tandem.WAITING -> "Waiting its turn"; else -> "Working"
}

/** the drawing for each state; a wheel that turns while Aura works */
@Composable
private fun StateTile(status: String, size: androidx.compose.ui.unit.Dp) = when (status) {
    Tandem.NEEDS -> ArtTile(R.drawable.art_needs, size); Tandem.READY -> ArtTile(R.drawable.art_ready, size); Tandem.DONE -> ArtTile(R.drawable.art_done, size)
    Tandem.WAITING -> ArtTile(R.drawable.art_wheel, size); else -> WheelTile(size)
}

@Composable
private fun StateMark(status: String) {
    val strong = status == Tandem.NEEDS || status == Tandem.READY
    Row(verticalAlignment = Alignment.CenterVertically) {
        AIcon(if (status == Tandem.READY || status == Tandem.DONE) R.drawable.ic_check else if (status == Tandem.NEEDS) R.drawable.ic_chat else if (status == Tandem.WORKING) R.drawable.ic_bolt else R.drawable.ic_clock, tint = if (strong) A.accent else A.dim, size = 13.dp)
        Spacer(Modifier.width(6.dp))
        Text(label(status), color = if (strong) A.accent else A.dim, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** Everything that was handed over, sorted by what needs the user first. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TandemScreen(vm: MainVM) {
    val app = LocalContext.current.applicationContext as App
    val all by vm.extras.tandem.collectAsState()
    val on by vm.extras.tandemOn.collectAsState()
    val checks by vm.extras.scheduled.collectAsState()
    val brief = checks.firstOrNull { it.chatId == Tandem.BRIEF }
    var text by rememberSaveable { mutableStateOf("") }
    var removing by remember { mutableStateOf<TandemItem?>(null) }
    var picking by remember { mutableStateOf(false) }
    val groups = listOf("Needs you" to setOf(Tandem.NEEDS), "Ready" to setOf(Tandem.READY), "Working" to setOf(Tandem.WORKING, Tandem.WAITING), "Done" to setOf(Tandem.DONE))
    Column(Modifier.fillMaxSize().background(A.page).statusBarsPadding().navigationBarsPadding().imePadding()) {
        TopBar("Tandem", { vm.go(Route.Chat) })
        LazyColumn(Modifier.weight(1f).testTag("tandem-list"), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 40.dp)) {
            item(key = "new") {
                TandemHero(Modifier.padding(bottom = 14.dp))
                Text("Hand work over and get on with your day. Aura carries it in a chat of its own and comes back when it is ready or needs you.", color = A.dim, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(bottom = 12.dp))
                Field("", text, { text = it }, placeholder = "What should Aura take over?", singleLine = false, minLines = 2, tag = "tandem-text")
                PillButton("Hand over", { val t = text.trim(); text = ""; app.background { Tandem.create(app, Tandem.titleOf(t), t) } }, enabled = text.isNotBlank(), icon = R.drawable.ic_tandem,
                    modifier = Modifier.padding(top = 8.dp, bottom = 18.dp).testTag("tandem-hand"))
            }
            for ((name, states) in groups) {
                val list = all.filter { it.status in states }.sortedByDescending { it.updatedAt }
                if (list.isEmpty()) continue
                item(key = "h-$name") { Text("$name  ${list.size}", color = A.dim, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 2.dp, top = 6.dp, bottom = 8.dp)) }
                items(list, key = { it.id }) { t -> ItemCard(vm, app, t, onRemove = { removing = t }) }
            }
            if (all.isEmpty()) item(key = "none") { Text("Nothing handed over yet.", color = A.dim, fontSize = 14.sp, modifier = Modifier.padding(start = 2.dp, bottom = 14.dp).testTag("tandem-empty")) }
            item(key = "auto") {
                CardRow(Modifier.padding(top = 10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Aura may hand work over", color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text("In any chat, long jobs go to Tandem by themselves so the chat stays free.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    AuraSwitch(on, "tandem-auto") { vm.extras.setTandemOn(it) }
                }
            }
            item(key = "brief") {
                CardRow {
                    ArtTile(R.drawable.art_brief, 46.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f).then(if (brief != null) Modifier.clickable { picking = true }.testTag("tandem-brief-time") else Modifier)) {
                        Text("Daily brief", color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text(if (brief == null) "Each day at your time: what needs you, what is ready, what is moving." else "Every day at " + android.text.format.DateFormat.getTimeFormat(app).format(Date(brief.atMillis)) + ". Tap to change.",
                            color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    AuraSwitch(brief != null, "tandem-brief") { want -> if (want) picking = true else app.background { Tandem.setBrief(app, null) } }
                }
            }
        }
    }
    if (picking) {
        val start = brief?.repeatsLeft ?: (8 * 60)
        val time = rememberTimePickerState(start / 60, start % 60, android.text.format.DateFormat.is24HourFormat(app))
        AlertDialog(
            onDismissRequest = { picking = false }, containerColor = A.surface,
            title = { Text("When should it come?", fontFamily = FontFamily.Serif) },
            text = {
                TimeInput(time, colors = TimePickerDefaults.colors(
                    timeSelectorSelectedContainerColor = A.userFill, timeSelectorUnselectedContainerColor = A.userFill, timeSelectorSelectedContentColor = A.text, timeSelectorUnselectedContentColor = A.text,
                    periodSelectorSelectedContainerColor = A.accent, periodSelectorSelectedContentColor = A.onAccent, periodSelectorUnselectedContentColor = A.dim, periodSelectorBorderColor = A.border))
            },
            confirmButton = { TextButton({ val m = time.hour * 60 + time.minute; picking = false; app.background { Tandem.setBrief(app, m) } }, Modifier.testTag("tandem-brief-save")) { Text("Save", color = A.accent) } },
            dismissButton = { TextButton({ picking = false }) { Text("Cancel", color = A.dim) } },
        )
    }
    removing?.let { t ->
        AlertDialog(
            onDismissRequest = { removing = null }, containerColor = A.surface,
            title = { Text("Remove from Tandem?", fontFamily = FontFamily.Serif) },
            text = { Text("\"${t.title}\" leaves this list" + (if (t.status == Tandem.WORKING) " and its work stops" else "") + ". Its chat stays in your chats.", color = A.dim, fontSize = 14.sp, lineHeight = 20.sp) },
            confirmButton = { TextButton({ removing = null; app.background { Tandem.remove(app, t) } }, Modifier.testTag("tandem-remove-confirm")) { Text("Remove", color = A.danger) } },
            dismissButton = { TextButton({ removing = null }) { Text("Cancel", color = A.dim) } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItemCard(vm: MainVM, app: App, t: TandemItem, onRemove: () -> Unit) {
    var answer by rememberSaveable(t.id, t.status) { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    // one tap is one answer: a second one before the card has changed would do the work twice
    var sent by remember(t.id, t.updatedAt) { mutableStateOf(false) }
    fun send(s: String) { if (sent) return; sent = true; answer = ""; app.background { Tandem.tell(app, t, s) } }
    Column(
        Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(16.dp)).background(A.surface).border(1.dp, if (t.status == Tandem.NEEDS) A.accent.copy(alpha = 0.55f) else A.border, RoundedCornerShape(16.dp))
            .clickable { vm.openChat(t.chatId) }.padding(start = 12.dp, end = 6.dp, top = 12.dp, bottom = 14.dp).animateContentSize().testTag("tandem-item"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StateTile(t.status, 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, color = if (t.status == Tandem.DONE) A.dim else A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, lineHeight = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                StateMark(t.status)
            }
            Box {
                IconBtn(R.drawable.ic_more, { menu = true }, tint = A.dim, size = 36.dp, modifier = Modifier.testTag("tandem-menu"))
                AuraMenu(menu, { menu = false }) {
                    AuraMenuItem("Open chat", R.drawable.ic_chat, { menu = false; vm.openChat(t.chatId) })
                    if (t.status == Tandem.WORKING) AuraMenuItem("Stop", R.drawable.ic_stop, { menu = false; app.background { Tandem.stop(app, t) } }, Modifier.testTag("tandem-stop"))
                    if (t.status == Tandem.DONE) AuraMenuItem("Reopen", R.drawable.ic_refresh, { menu = false; vm.extras.editTandem(t.id) { it.copy(status = Tandem.READY) } }, Modifier.testTag("tandem-reopen"))
                    AuraMenuItem("Remove", R.drawable.ic_trash, { menu = false; onRemove() }, Modifier.testTag("tandem-remove"), danger = true)
                }
            }
        }
        Column(Modifier.padding(end = 10.dp)) {
            if (t.note.isNotBlank() && t.status != Tandem.DONE) Text(t.note, color = A.dim, fontSize = 13.5.sp, lineHeight = 19.sp, maxLines = 7, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp).testTag("tandem-note"))
            if (t.status == Tandem.NEEDS) {
                if (t.question.isNotBlank()) Text(t.question, color = A.text, fontSize = 14.5.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 8.dp).testTag("tandem-question"))
                if (t.options.isNotEmpty()) FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (o in t.options) Text(o, color = A.accent, fontSize = 13.5.sp, modifier = Modifier.clip(CircleShape).border(1.dp, A.accent.copy(alpha = 0.6f), CircleShape).clickable { send(o) }.padding(horizontal = 14.dp, vertical = 9.dp).testTag("tandem-option"))
                }
                if (t.changes.isNotEmpty()) {
                    Column(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, A.border, RoundedCornerShape(12.dp))) {
                        t.changes.forEachIndexed { i, c ->
                            if (i > 0) HorizontalDivider(color = A.border)
                            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp).testTag("tandem-change")) {
                                Text(c.what, color = A.text, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, lineHeight = 18.sp)
                                if (c.before.isNotBlank()) ChangeLine(if (c.after.isBlank()) "Remove" else "Now", c.before, A.dim)
                                if (c.after.isNotBlank()) ChangeLine("New", c.after, A.text)
                            }
                        }
                    }
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillButton("Approve", { send(Tandem.verdict(t.changes, true)) }, icon = R.drawable.ic_check, modifier = Modifier.testTag("tandem-approve"))
                        PillButton("Reject", { send(Tandem.verdict(t.changes, false)) }, primary = false, modifier = Modifier.testTag("tandem-reject"))
                    }
                }
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Field("", answer, { answer = it }, Modifier.weight(1f), placeholder = if (t.changes.isEmpty()) "Your answer" else "Or say what to change", tag = "tandem-answer")
                    IconBtn(R.drawable.ic_send, { if (answer.isNotBlank()) send(answer.trim()) }, tint = if (answer.isBlank()) A.dim else A.accent, modifier = Modifier.testTag("tandem-send"))
                }
            }
            if (t.status == Tandem.READY) Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Open", { vm.openChat(t.chatId) }, modifier = Modifier.testTag("tandem-open"))
                PillButton("Mark done", { vm.extras.editTandem(t.id) { it.copy(status = Tandem.DONE, updatedAt = System.currentTimeMillis()) } }, primary = false, modifier = Modifier.testTag("tandem-done"))
            }
        }
    }
}

@Composable
private fun ChangeLine(name: String, value: String, color: Color) = Row(Modifier.padding(top = 5.dp)) {
    Text(name, color = A.dim, fontSize = 12.sp, lineHeight = 19.sp, modifier = Modifier.width(58.dp))
    Text(value, color = color, fontSize = 13.5.sp, lineHeight = 19.sp, modifier = Modifier.weight(1f))
}

/** In a chat that carries handed-over work: what it is and the way back. In any other chat: work from here that wants the user. */
@Composable
internal fun TandemStrip(vm: MainVM, chatId: String?) {
    val all by vm.extras.tandem.collectAsState()
    val own = all.firstOrNull { it.chatId == chatId }
    val waiting = if (own == null && chatId != null) all.filter { it.fromChat == chatId && it.status == Tandem.NEEDS } else emptyList()
    if (own == null && waiting.isEmpty()) return
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 3.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, A.border, RoundedCornerShape(16.dp)).background(A.surface)
            .clickable { vm.go(Route.Tandem) }.padding(horizontal = 12.dp, vertical = 10.dp).testTag("tandem-strip"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AIcon(R.drawable.ic_tandem, tint = A.accent, size = 15.dp)
        Spacer(Modifier.width(10.dp))
        Text(if (own != null) "Handed over to Tandem" else if (waiting.size == 1) "Needs you: " + waiting[0].title else "${waiting.size} handed-over items need you", color = A.text, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        if (own != null) StateMark(own.status) else AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 14.dp)
    }
}

/** the hand_off step in the chat it came from: the item itself, with its state as it is now */
@Composable
internal fun TandemInChat(m: MessageEntity) {
    val app = LocalContext.current.applicationContext as App
    val all by app.extras.tandem.collectAsState()
    val open = LocalOpenChat.current
    val args = remember(m.toolArgs) { runCatching { com.aura.agent.data.AppJson.parseToJsonElement(m.toolArgs.orEmpty()) as? JsonObject }.getOrNull() }
    fun arg(k: String) = (args?.get(k) as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
    val id = Regex("\\[([a-z0-9]{4,6})]").find(m.content)?.groupValues?.get(1) ?: arg("item").trim('[', ']', '#')
    val t = all.firstOrNull { it.id == id } ?: all.lastOrNull { it.fromChat == m.chatId && arg("title").isNotBlank() && it.title.equals(arg("title").replace(Regex("\\s+"), " ").take(70), true) }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp)).background(A.surface).border(1.dp, A.border, RoundedCornerShape(16.dp))
            .clickable(enabled = t != null) { t?.let { open(it.chatId) } }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("tandem-chat-card"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StateTile(t?.status ?: Tandem.WORKING, 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t?.title ?: arg("title").ifBlank { "Handed over" }, color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            if (t != null) StateMark(t.status) else Text(if (m.content.isBlank()) "Handing it over" else "No longer in Tandem", color = A.dim, fontSize = 12.sp)
            val line = t?.let { if (it.status == Tandem.NEEDS) it.question.ifBlank { it.note } else if (it.status == Tandem.READY) it.note else "" }.orEmpty()
            if (line.isNotBlank()) Text(line, color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
        }
        if (t != null) { Spacer(Modifier.width(8.dp)); AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 16.dp) }
    }
}
