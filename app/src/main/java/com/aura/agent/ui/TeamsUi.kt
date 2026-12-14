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
import kotlinx.coroutines.launch

/** The team the AI leads now, in a few words: for the model sheet row and the chip beside the model. */
fun teamName(active: String, teams: List<AiTeam>): String? = when (active) {
    "" -> null
    Teams.AUTO -> "Auto team"
    else -> teams.firstOrNull { it.id == active }?.name
}

/** The row in the model sheet: which team the AI leads. Tapping it opens the team sheet. */
@Composable
internal fun TeamRow(name: String?, members: Int, lead: String? = null, onClick: () -> Unit) {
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
                else "$name · $members member${if (members == 1) "" else "s"}, led by ${lead ?: "the AI"}",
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
                        members = listOf("Lead" to "the chat's model") + auto.members.map { it.name to Teams.modelLabel(it, vm.store) }) { vm.extras.setActiveTeam(Teams.AUTO); onDismiss() }
                }
                item(key = "mine-h") {
                    Text("YOUR TEAMS", color = A.dim, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 10.dp, start = 4.dp))
                }
                if (teams.isEmpty()) item(key = "none") {
                    Text("No teams yet. Make one: just add members and let the lead give each one a role, or set the roles yourself, each on the model you choose.",
                        color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 4.dp))
                }
                items(teams, key = { it.id }) { t ->
                    TeamChoice(R.drawable.ic_team, t.name, t.goal.ifBlank { "${t.members.size} member${if (t.members.size == 1) "" else "s"}" }, active == t.id, "team-" + t.name,
                        members = listOf("Lead" to Teams.leadLabel(t, vm.store)) + t.members.map { it.name to Teams.modelLabel(it, vm.store) },
                        onEdit = { isNew = false; editing = t }) { vm.extras.setActiveTeam(t.id); onDismiss() }
                }
                item(key = "new") {
                    // a new team starts simple: the lead decides who does what, the user only adds members
                    PillButton("Create a team", { isNew = true; editing = AiTeam(Ids.id(), "", "", listOf(TeamMember(Ids.id(), "", "", canChange = true)), leadAssigns = true) },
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
            members.take(Teams.MAX_MEMBERS + 1).forEach { (n, model) ->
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

/** Examples for the empty fields of each new member, so a second member's card does not look like a copy of the first. */
private val EXAMPLES = listOf(
    Triple("Coder", "Android developer", "Writes the Kotlin code, builds it and fixes errors."),
    Triple("Tester", "Quality checker", "Runs the tests, looks for bugs and says exactly what to fix."),
    Triple("Researcher", "Researcher", "Finds facts in the docs and on the web, with links."),
    Triple("Designer", "UI designer", "Plans the screens, colours and layout."),
    Triple("Reviewer", "Code reviewer", "Checks every change for bugs and security problems."),
    Triple("Writer", "Writer", "Writes the texts, the README and the release notes."),
    Triple("Planner", "Architect", "Splits the work into steps and picks the structure."),
    Triple("Helper", "Assistant", "Does the small jobs the lead gives."),
)

/**
 * Make or change a team: its name and purpose, then who leads it (the lead's model and how it should lead) in a box of its own,
 * then the members who do the work, each with a name, role, instructions, model and whether they may change things. Members show
 * as short rows; tap one to change it. A new member opens on its own. When the lead decides who does what, a member needs nothing
 * typed: the lead gives each one a role with every task.
 */
@Composable
private fun ColumnScope.TeamEditor(vm: MainVM, start: AiTeam, isNew: Boolean, onBack: () -> Unit, onSaved: (AiTeam) -> Unit, onDelete: () -> Unit) {
    var draft by remember(start.id) { mutableStateOf(start) }
    var modelFor by remember { mutableStateOf<String?>(null) }   // whose model list is open: a member's id, or LEAD
    var open by remember(start.id) { mutableStateOf(if (isNew && start.members.size == 1) start.members.first().id else "") }   // the member card that is open
    var confirmDelete by remember { mutableStateOf(false) }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val scope = rememberCoroutineScope()
    fun member(id: String, f: (TeamMember) -> TeamMember) { draft = draft.copy(members = draft.members.map { if (it.id == id) f(it) else it }) }
    val ok = draft.name.isNotBlank() && draft.members.isNotEmpty()   // a member left without a name is saved as "Member 2" and so on
    val byLead = draft.leadAssigns
    // a member without a model of its own works on the lead's: say which one that is
    val leadModel = Teams.leadOf(draft, vm.store)?.second
    fun memberModel(m: TeamMember) = Teams.modelOf(m, vm.store)?.second ?: ("the lead's model" + (leadModel?.let { " ($it)" } ?: ""))
    Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(R.drawable.ic_back, onBack, tint = A.text, size = 40.dp, modifier = Modifier.testTag("team-back"))
        Text(if (isNew) "New team" else "Edit team", color = A.text, fontFamily = FontFamily.Serif, fontSize = 22.sp, modifier = Modifier.weight(1f))
        PillButton("Save", { onSaved(draft) }, Modifier.testTag("team-save"), enabled = ok)
    }
    LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("team-editor"), state = list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (isNew) item(key = "tpl") {
            Column {
                Text("START FROM", color = A.dim, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp, start = 4.dp, bottom = 6.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Teams.TEMPLATES.forEach { tpl ->
                        Text(tpl.name, color = A.text, fontSize = 13.sp, modifier = Modifier.clip(CircleShape).border(1.dp, A.border, CircleShape)
                            .clickable { draft = tpl.copy(id = draft.id, members = tpl.members.map { it.copy(id = Ids.id()) }, leadProviderId = draft.leadProviderId, leadModel = draft.leadModel, leadNote = draft.leadNote); open = "" }
                            .padding(horizontal = 14.dp, vertical = 8.dp).testTag("team-tpl-" + tpl.id))
                    }
                }
            }
        }
        item(key = "name") { Field("Team name", draft.name, { draft = draft.copy(name = it.take(40)) }, placeholder = "App builders", tag = "team-name") }
        item(key = "goal") { Field("What the team is for (optional)", draft.goal, { draft = draft.copy(goal = it.take(400)) }, placeholder = "Build and ship Android apps", singleLine = false, minLines = 2, tag = "team-goal") }

        // who leads: a box of its own, apart from the members
        item(key = "lead-h") { SectionHead("WHO LEADS") }
        item(key = "lead") {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(A.bubble).border(1.dp, A.accent.copy(alpha = 0.6f), RoundedCornerShape(16.dp)).padding(12.dp).testTag("team-lead"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AIcon(R.drawable.ic_sparkle, tint = A.accent, size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Team lead", color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text("Plans the work, gives each member their part, checks it and answers you.", color = A.dim, fontSize = 12.sp, lineHeight = 16.sp)
                    }
                }
                ModelRow(leadModel ?: "the chat's model", modelFor == LEAD, "lead-model") { modelFor = if (modelFor == LEAD) null else LEAD }
                if (modelFor == LEAD) ModelList(vm, draft.leadProviderId, draft.leadModel, "The chat's model", "The model picked for the chat leads") { pid, model ->
                    draft = draft.copy(leadProviderId = pid, leadModel = model); modelFor = null
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("The lead decides who does what", color = A.text, fontSize = 14.sp)
                        Text(if (byLead) "Just add members. The lead gives every member their work on each task; a role you type is kept." else "The lead calls the team when it needs it. Members left without a role get theirs from the lead.",
                            color = A.dim, fontSize = 12.sp, lineHeight = 16.sp)
                    }
                    AuraSwitch(byLead, "lead-assigns") { v -> draft = draft.copy(leadAssigns = v) }
                }
                Field("How the lead works (optional)", draft.leadNote, { draft = draft.copy(leadNote = it.take(2000)) },
                    placeholder = if (byLead) "Plan first, have one member build and another test every change." else "Plan first, give the code to Coder and have Tester check every change.",
                    singleLine = false, minLines = 2, tag = "lead-note")
            }
        }

        item(key = "mh") {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionHead("MEMBERS  ${draft.members.size}/${Teams.MAX_MEMBERS}", Modifier.weight(1f))
                Text(if (byLead) "The lead gives each one a role" else "They do the work the lead gives them", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp, end = 4.dp))
            }
        }
        itemsIndexed(draft.members, key = { _, m -> m.id }) { i, m ->
            val ex = EXAMPLES[i % EXAMPLES.size]
            val isOpen = open == m.id
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, if (isOpen) A.accent.copy(alpha = 0.5f) else A.border, RoundedCornerShape(16.dp)).testTag("team-member")) {
                // the short row: name, role and model; a tap opens or closes the card
                Row(Modifier.fillMaxWidth().clickable { open = if (isOpen) "" else m.id; modelFor = null }.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp).testTag("member-head-$i"), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(28.dp).clip(CircleShape).background(A.surface), contentAlignment = Alignment.Center) {
                        Text("${i + 1}", color = A.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        val role = if (m.role.isBlank() && m.instructions.isBlank()) " · role from the lead" else m.role.takeIf { it.isNotBlank() && !it.equals(m.name, true) }?.let { " · $it" } ?: ""
                        Text(m.name.ifBlank { "Member ${i + 1}" } + role,
                            color = A.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(memberModel(m) + if (m.canChange) " · can make changes" else " · reads only", color = A.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (draft.members.size > 1) IconBtn(R.drawable.ic_trash, { draft = draft.copy(members = draft.members.filterNot { it.id == m.id }); if (isOpen) open = "" }, tint = A.dim, size = 36.dp, modifier = Modifier.testTag("member-remove"))
                    AIcon(R.drawable.ic_chevron_down, tint = A.dim, size = 14.dp, modifier = Modifier.padding(end = 8.dp).rotate(if (isOpen) 180f else 0f))
                }
                if (isOpen) Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // everything is optional: what is left empty, the lead decides
                    Field("Name (optional)", m.name, { v -> member(m.id) { it.copy(name = v.take(40)) } }, placeholder = if (byLead) "Member ${i + 1}" else ex.first, tag = "member-name-$i")
                    Field("Role (optional)", m.role, { v -> member(m.id) { it.copy(role = v.take(80)) } }, placeholder = if (byLead) "Empty: the lead decides" else ex.second, tag = "member-role-$i")
                    Field("What they do (optional)", m.instructions, { v -> member(m.id) { it.copy(instructions = v.take(2000)) } }, placeholder = if (byLead) "Empty: the lead gives the work" else ex.third, singleLine = false, minLines = 2, tag = "member-what-$i")
                    ModelRow(memberModel(m), modelFor == m.id, "member-model-$i") { modelFor = if (modelFor == m.id) null else m.id }
                    if (modelFor == m.id) ModelList(vm, m.providerId, m.model, "The lead's model", "Works on the same model as the lead") { pid, model -> member(m.id) { it.copy(providerId = pid, model = model) }; modelFor = null }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Can make changes", color = A.text, fontSize = 14.sp)
                            Text(if (m.canChange) "Edits files and runs commands (members who change things take turns)." else "Reads and researches only.", color = A.dim, fontSize = 12.sp, lineHeight = 16.sp)
                        }
                        AuraSwitch(m.canChange, "member-change-$i") { v -> member(m.id) { it.copy(canChange = v) } }
                    }
                }
            }
        }
        item(key = "add") {
            PillButton("Add a member", {
                val fresh = TeamMember(Ids.id(), "", "", canChange = byLead)   // when the lead decides, a member may do any part, building included
                draft = draft.copy(members = draft.members + fresh); open = fresh.id; modelFor = null
                // the new member's card comes into view, open, with the others folded
                scope.launch { list.animateScrollToItem(list.layoutInfo.totalItemsCount.coerceAtLeast(1) - 1) }
            }, Modifier.fillMaxWidth().testTag("member-add"), primary = false, enabled = draft.members.size < Teams.MAX_MEMBERS, icon = R.drawable.ic_plus)
        }
        if (!isNew) item(key = "del") {
            // asked once more in place: the second tap deletes
            PillButton(if (confirmDelete) "Tap again to delete ${draft.name.ifBlank { "the team" }}" else "Delete team", { if (confirmDelete) onDelete() else confirmDelete = true },
                Modifier.fillMaxWidth().padding(bottom = 20.dp).testTag("team-delete"), danger = true, icon = R.drawable.ic_trash)
        }
        item(key = "end") { Spacer(Modifier.height(24.dp)) }
    }
}

private const val LEAD = "lead"

@Composable
private fun SectionHead(text: String, modifier: Modifier = Modifier) =
    Text(text, color = A.dim, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = modifier.padding(top = 8.dp, start = 4.dp))

@Composable
private fun ModelRow(label: String, expanded: Boolean, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(A.surface).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 11.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AIcon(R.drawable.ic_chip, tint = A.dim, size = 16.dp)
        Spacer(Modifier.width(8.dp))
        Text("Model", color = A.dim, fontSize = 13.sp)
        Spacer(Modifier.width(10.dp))
        Text(label, color = A.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        AIcon(R.drawable.ic_chevron_down, tint = A.dim, size = 14.dp, modifier = Modifier.rotate(if (expanded) 180f else 0f))
    }
}

/** A model chosen in place: the default ([noneTitle]), or any usable model, strongest first, with a search. */
@Composable
private fun ModelList(vm: MainVM, providerId: String, model: String, noneTitle: String, noneSub: String, onPick: (String, String) -> Unit) {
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
        ModelOption(noneTitle, noneSub, model.isBlank()) { onPick("", "") }
        val shown = ranked.filter { q.isBlank() || it.second.contains(q, true) || it.first.name.contains(q, true) }
        shown.take(30).forEach { (p, m) ->
            ModelOption(m, p.name + (if (m in p.free) " · free" else ""), providerId == p.id && model == m) { onPick(p.id, m) }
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
