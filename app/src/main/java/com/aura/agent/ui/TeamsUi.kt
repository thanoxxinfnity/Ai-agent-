package com.aura.agent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aura.agent.MainVM
import com.aura.agent.R
import com.aura.agent.agent.Teams
import com.aura.agent.data.AiTeam
import com.aura.agent.data.Ids
import com.aura.agent.data.TeamMember

/** The team the AI leads now, in a few words: for the model sheet row and the chip beside the model. */
fun teamName(active: String, teams: List<AiTeam>): String? = when (active) {
    "" -> null
    Teams.AUTO -> "Auto team"
    else -> teams.firstOrNull { it.id == active }?.name
}

/** The row in the model sheet: which team the AI leads. Tapping it opens the team sheet. */
@Composable
internal fun TeamRow(name: String?, members: Int, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(14.dp)).background(if (name != null) A.bubble else Color.Transparent)
            .border(1.dp, if (name != null) A.accent.copy(alpha = 0.6f) else A.border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp).testTag("team-row"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AIcon(R.drawable.ic_team, tint = A.accent, size = 20.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Team", color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(
                if (name == null) "Off: one AI does everything. Tap to let it lead a team of AIs on big tasks."
                else "$name · $members member${if (members == 1) "" else "s"}, led by the AI",
                color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.testTag("team-row-sub"),
            )
        }
        AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 16.dp)
    }
}

/**
 * Pick who works on the user's tasks: the AI alone, the Auto team (the AI forms a team from the strongest models and leads it),
 * or one of the user's own teams, which are made and changed here too.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TeamSheet(vm: MainVM, onDismiss: () -> Unit) {
    val teams by vm.extras.teams.collectAsState()
    val active by vm.extras.activeTeam.collectAsState()
    val providers by vm.store.providers.collectAsState()
    var editing by remember { mutableStateOf<AiTeam?>(null) }
    var isNew by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = A.bg, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.88f).padding(horizontal = 16.dp).testTag("team-sheet")) {
            val e = editing
            if (e != null) {
                TeamEditor(vm, e, isNew, onBack = { editing = null }, onSaved = { t ->
                    vm.extras.saveTeam(t)
                    if (isNew) vm.extras.setActiveTeam(t.id)
                    editing = null
                }, onDelete = { vm.extras.removeTeam(e.id); editing = null })
                return@Column
            }
            Text("Team", color = A.text, fontFamily = FontFamily.Serif, fontSize = 24.sp, modifier = Modifier.padding(top = 6.dp))
            Text("For big tasks the AI leads a team of AIs: it plans, gives each member the part that fits their role, checks the work and answers you. Every member knows who does what.",
                color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item(key = "off") {
                    TeamChoice(R.drawable.ic_chip, "Work alone", "One AI does everything. Best for questions and small tasks.", active == "", "team-off") { vm.extras.setActiveTeam(""); onDismiss() }
                }
                item(key = "auto") {
                    val auto = remember(providers) { Teams.autoTeam(vm.store) }
                    TeamChoice(R.drawable.ic_sparkle, "Auto team", "The AI forms its own team from your strongest models and leads it. It may add a specialist when a task needs one.", active == Teams.AUTO, "team-auto",
                        members = auto.members.map { it.name to Teams.modelLabel(it, vm.store) }) { vm.extras.setActiveTeam(Teams.AUTO); onDismiss() }
                }
                item(key = "mine-h") {
                    Text("YOUR TEAMS", color = A.dim, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 10.dp, start = 4.dp))
                }
                if (teams.isEmpty()) item(key = "none") {
                    Text("No teams yet. Make one with the roles you need, like a planner, a coder and a tester, each on the model you choose.",
                        color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 4.dp))
                }
                items(teams, key = { it.id }) { t ->
                    TeamChoice(R.drawable.ic_team, t.name, t.goal.ifBlank { "${t.members.size} member${if (t.members.size == 1) "" else "s"}" }, active == t.id, "team-" + t.name,
                        members = t.members.map { it.name to Teams.modelLabel(it, vm.store) },
                        onEdit = { isNew = false; editing = t }) { vm.extras.setActiveTeam(t.id); onDismiss() }
                }
                item(key = "new") {
                    PillButton("Create a team", { isNew = true; editing = AiTeam(Ids.id(), "", "", listOf(TeamMember(Ids.id(), "", ""))) },
                        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 20.dp).testTag("team-new"), primary = false, icon = R.drawable.ic_plus)
                }
            }
        }
    }
}

@Composable
private fun TeamChoice(icon: Int, title: String, sub: String, selected: Boolean, tag: String, members: List<Pair<String, String>> = emptyList(), onEdit: (() -> Unit)? = null, onPick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (selected) A.bubble else Color.Transparent)
            .border(1.dp, if (selected) A.accent.copy(alpha = 0.6f) else A.border, RoundedCornerShape(16.dp))
            .clickable(onClick = onPick).padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 12.dp).testTag(tag),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AIcon(icon, tint = A.accent, size = 20.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sub, color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            if (selected) AIcon(R.drawable.ic_check, tint = A.accent, size = 20.dp)
            if (onEdit != null) IconBtn(R.drawable.ic_edit, onEdit, tint = A.dim, size = 38.dp, modifier = Modifier.testTag("$tag-edit"))
        }
        if (members.isNotEmpty()) Column(Modifier.padding(start = 32.dp, top = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            members.take(Teams.MAX_MEMBERS).forEach { (n, model) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(5.dp).clip(CircleShape).background(A.dim))
                    Spacer(Modifier.width(8.dp))
                    Text(n, color = A.text, fontSize = 13.sp, maxLines = 1)
                    Text("  " + model, color = A.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Make or change a team: its name and purpose, then each member's name, role, instructions, model and whether they may change things. */
@Composable
private fun ColumnScope.TeamEditor(vm: MainVM, start: AiTeam, isNew: Boolean, onBack: () -> Unit, onSaved: (AiTeam) -> Unit, onDelete: () -> Unit) {
    var draft by remember(start.id) { mutableStateOf(start) }
    var modelFor by remember { mutableStateOf<String?>(null) }   // the member whose model list is open
    var confirmDelete by remember { mutableStateOf(false) }
    fun member(id: String, f: (TeamMember) -> TeamMember) { draft = draft.copy(members = draft.members.map { if (it.id == id) f(it) else it }) }
    val ok = draft.name.isNotBlank() && draft.members.any { it.name.isNotBlank() }
    Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(R.drawable.ic_back, onBack, tint = A.text, size = 40.dp, modifier = Modifier.testTag("team-back"))
        Text(if (isNew) "New team" else "Edit team", color = A.text, fontFamily = FontFamily.Serif, fontSize = 22.sp, modifier = Modifier.weight(1f))
        PillButton("Save", { onSaved(draft) }, Modifier.testTag("team-save"), enabled = ok)
    }
    LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("team-editor"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (isNew) item(key = "tpl") {
            Column {
                Text("START FROM", color = A.dim, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp, start = 4.dp, bottom = 6.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Teams.TEMPLATES.forEach { tpl ->
                        Text(tpl.name, color = A.text, fontSize = 13.sp, modifier = Modifier.clip(CircleShape).border(1.dp, A.border, CircleShape)
                            .clickable { draft = tpl.copy(id = draft.id, members = tpl.members.map { it.copy(id = Ids.id()) }) }
                            .padding(horizontal = 14.dp, vertical = 8.dp).testTag("team-tpl-" + tpl.id))
                    }
                }
            }
        }
        item(key = "name") { Field("Team name", draft.name, { draft = draft.copy(name = it.take(40)) }, placeholder = "App builders", tag = "team-name") }
        item(key = "goal") { Field("What the team is for (optional)", draft.goal, { draft = draft.copy(goal = it.take(400)) }, placeholder = "Build and ship Android apps", tag = "team-goal") }
        item(key = "mh") {
            Text("MEMBERS  ${draft.members.size}/${Teams.MAX_MEMBERS}", color = A.dim, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp, start = 4.dp))
        }
        itemsIndexed(draft.members, key = { _, m -> m.id }) { i, m ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, A.border, RoundedCornerShape(16.dp)).padding(12.dp).testTag("team-member"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Member ${i + 1}", color = A.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    if (draft.members.size > 1) IconBtn(R.drawable.ic_trash, { draft = draft.copy(members = draft.members.filterNot { it.id == m.id }) }, tint = A.dim, size = 36.dp, modifier = Modifier.testTag("member-remove"))
                }
                Field("Name", m.name, { v -> member(m.id) { it.copy(name = v.take(40)) } }, placeholder = "Coder", tag = "member-name-$i")
                Field("Role", m.role, { v -> member(m.id) { it.copy(role = v.take(80)) } }, placeholder = "Android developer", tag = "member-role-$i")
                Field("What they do", m.instructions, { v -> member(m.id) { it.copy(instructions = v.take(2000)) } }, placeholder = "Writes the Kotlin code, builds it and fixes errors.", singleLine = false, minLines = 2, tag = "member-what-$i")
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(A.surface).clickable { modelFor = if (modelFor == m.id) null else m.id }.padding(horizontal = 12.dp, vertical = 11.dp).testTag("member-model-$i"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AIcon(R.drawable.ic_chip, tint = A.dim, size = 16.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Model", color = A.dim, fontSize = 13.sp)
                    Spacer(Modifier.width(10.dp))
                    Text(Teams.modelLabel(m, vm.store), color = A.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    AIcon(R.drawable.ic_chevron_down, tint = A.dim, size = 14.dp, modifier = Modifier.rotate(if (modelFor == m.id) 180f else 0f))
                }
                if (modelFor == m.id) MemberModels(vm, m) { pid, model -> member(m.id) { it.copy(providerId = pid, model = model) }; modelFor = null }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Can make changes", color = A.text, fontSize = 14.sp)
                        Text(if (m.canChange) "Edits files and runs commands (members who change things take turns)." else "Reads and researches only.", color = A.dim, fontSize = 12.sp, lineHeight = 16.sp)
                    }
                    AuraSwitch(m.canChange, "member-change-$i") { v -> member(m.id) { it.copy(canChange = v) } }
                }
            }
        }
        item(key = "add") {
            PillButton("Add a member", { draft = draft.copy(members = draft.members + TeamMember(Ids.id(), "", "")) }, Modifier.fillMaxWidth().testTag("member-add"),
                primary = false, enabled = draft.members.size < Teams.MAX_MEMBERS, icon = R.drawable.ic_plus)
        }
        if (!isNew) item(key = "del") {
            // asked once more in place: the second tap deletes
            PillButton(if (confirmDelete) "Tap again to delete ${draft.name.ifBlank { "the team" }}" else "Delete team", { if (confirmDelete) onDelete() else confirmDelete = true },
                Modifier.fillMaxWidth().padding(bottom = 20.dp).testTag("team-delete"), danger = true, icon = R.drawable.ic_trash)
        }
        item(key = "end") { Spacer(Modifier.height(24.dp)) }
    }
}

/** The model one member runs on, chosen in place: the lead's model, or any usable model, strongest first, with a search. */
@Composable
private fun MemberModels(vm: MainVM, m: TeamMember, onPick: (String, String) -> Unit) {
    val ranked = remember { Teams.ranked(vm.store) }
    var q by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, A.border, RoundedCornerShape(12.dp)).padding(8.dp).testTag("member-model-list")) {
        if (ranked.size > 8) Row(Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(10.dp)).background(A.bubble).padding(horizontal = 10.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            AIcon(R.drawable.ic_search, tint = A.dim, size = 15.dp)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (q.isEmpty()) Text("Search models", color = A.dim, fontSize = 14.sp)
                BasicTextField(q, { q = it }, singleLine = true, textStyle = TextStyle(color = A.text, fontSize = 14.sp), cursorBrush = SolidColor(A.accent), modifier = Modifier.fillMaxWidth().testTag("member-model-search"))
            }
        }
        ModelOption("The lead's model", "The model you picked for the chat", m.model.isBlank()) { onPick("", "") }
        val shown = ranked.filter { q.isBlank() || it.second.contains(q, true) || it.first.name.contains(q, true) }
        shown.take(30).forEach { (p, model) ->
            ModelOption(model, p.name + (if (model in p.free) " · free" else ""), m.providerId == p.id && m.model == model) { onPick(p.id, model) }
        }
        if (shown.size > 30) Text("${shown.size - 30} more: search to find them", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(8.dp))
    }
}

@Composable
private fun ModelOption(title: String, sub: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (selected) A.bubble else Color.Transparent).clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp).testTag("model-option"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = A.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, color = A.dim, fontSize = 11.sp, maxLines = 1)
        }
        if (selected) AIcon(R.drawable.ic_check, tint = A.accent, size = 18.dp)
    }
}
