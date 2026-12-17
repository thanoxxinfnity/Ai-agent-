package com.aura.agent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
    com.aura.agent.agent.Company.ID -> com.aura.agent.agent.Company.NAME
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
    var companyEdit by remember { mutableStateOf(false) }
    val company by vm.extras.company.collectAsState()
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = A.bg, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.88f).padding(horizontal = 16.dp).testTag("team-sheet")) {
            if (companyEdit) {
                CompanyEditor(vm, onBack = { companyEdit = false }, onSaved = { companyEdit = false })
                return@Column
            }
            val e = editing
            if (e != null) {
                TeamEditor(vm, e, isNew, teams, onBack = { editing = null }, onSaved = { t ->
                    vm.extras.saveTeam(t)
                    if (isNew) vm.extras.setActiveTeam(t.id)
                    editing = null
                }, onDelete = { vm.extras.removeTeam(e.id); editing = null })
                return@Column
            }
            Text("Team", color = A.text, fontFamily = FontFamily.Serif, fontSize = 24.sp, modifier = Modifier.padding(top = 6.dp))
            Text("For big tasks the AI leads a team of AIs: it plans, picks only the members the task needs, gives each one its part, checks the work and answers you.",
                color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item(key = "off") {
                    TeamChoice(R.drawable.ic_chip, "Work alone", "One AI does everything. Best for questions and small tasks.", active == "", "team-off") { vm.extras.setActiveTeam(""); onDismiss() }
                }
                item(key = "auto") {
                    val auto = remember(providers) { Teams.autoTeam(vm.store) }
                    TeamChoice(R.drawable.ic_sparkle, "Auto team", "The AI forms its own team from your strongest models, picks the best model for each part of the work and leads it. Name a model in the chat and it uses that one.", active == Teams.AUTO, "team-auto",
                        members = listOf("Lead" to "the chat's model") + auto.members.map { it.name to Teams.modelLabel(it, vm.store) }) { vm.extras.setActiveTeam(Teams.AUTO); onDismiss() }
                }
                item(key = "company") {
                    // a CEO and four departments: for big projects, with tickets, real checks, rollback and a saved board
                    TeamChoice(R.drawable.ic_layers, com.aura.agent.agent.Company.NAME, "A CEO and four departments, each with a head and workers on their own models. For big projects: the CEO writes tickets, every ticket must pass its real build or test, and the board is saved.",
                        active == com.aura.agent.agent.Company.ID, "team-company",
                        members = listOf("CEO" to com.aura.agent.agent.Company.ceoLabel(company, vm.store)) + com.aura.agent.agent.Company.DEPTS.map { (d, n) -> n to "head and ${com.aura.agent.agent.Company.workers(company, d).size} workers" },
                        onEdit = { companyEdit = true }) { vm.extras.setActiveTeam(com.aura.agent.agent.Company.ID); onDismiss() }
                }
                item(key = "mine-h") {
                    Text("YOUR TEAMS", color = A.dim, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 10.dp, start = 4.dp))
                }
                if (teams.isEmpty()) item(key = "none") {
                    Text("No teams yet. Make one: give it a name and add the models you want. In every chat the lead decides who does what.",
                        color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 4.dp))
                }
                items(teams, key = { it.id }) { t ->
                    TeamChoice(R.drawable.ic_team, t.name, "${t.members.size} member${if (t.members.size == 1) "" else "s"} · the lead decides who does what", active == t.id, "team-" + t.name,
                        members = listOf("Lead" to Teams.leadLabel(t, vm.store)) + t.members.map { it.name to memberModel(it, vm) },
                        onEdit = { isNew = false; editing = t }) { vm.extras.setActiveTeam(t.id); onDismiss() }
                }
                item(key = "new") {
                    // a new team is only a name and the models the user adds: the lead decides who does what in each chat
                    PillButton("Create a team", { isNew = true; editing = AiTeam(Ids.id(), "", leadAssigns = true) },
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

/** A member's model beside its name, left out when the name already is the model's own name. */
private fun memberModel(m: TeamMember, vm: MainVM): String {
    val label = Teams.modelLabel(m, vm.store)
    return if (Teams.shortName(label).equals(m.name.substringBefore(" (").trim(), true)) "" else Teams.shortName(label)
}

/**
 * Make or change a team: only its name (1 to 35 characters) and its members. "Add members" opens the list of models, where any
 * number can be ticked at once; each becomes a member named after its model. Nothing about who does what is kept: in each chat
 * the lead decides which members the work needs and what each one does.
 */
@Composable
private fun ColumnScope.TeamEditor(vm: MainVM, start: AiTeam, isNew: Boolean, teams: List<AiTeam>, onBack: () -> Unit, onSaved: (AiTeam) -> Unit, onDelete: () -> Unit) {
    var draft by remember(start.id) { mutableStateOf(start) }
    var picking by remember { mutableStateOf(false) }
    var pickingLead by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    // the member being renamed and the name typed so far
    var renaming by remember { mutableStateOf<String?>(null) }
    var newName by remember { mutableStateOf("") }
    val nameLen = draft.name.trim().length
    // every team has a name of its own; an empty name is only pointed out once something was typed
    val nameIssue = Teams.nameProblem(draft.name, draft.id, teams)
    val ok = nameIssue == null && draft.members.isNotEmpty() && renaming == null
    if (picking) {
        MemberPicker(vm, draft.members, onBack = { picking = false }) { picks ->
            draft = draft.copy(members = draft.members + Teams.membersFrom(picks, draft.members)); picking = false
        }
        return
    }
    if (pickingLead) {
        LeadPicker(vm, draft.leadProviderId, draft.leadModel, onBack = { pickingLead = false }) { pid, model ->
            draft = draft.copy(leadProviderId = pid, leadModel = model); pickingLead = false
        }
        return
    }
    Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(R.drawable.ic_back, onBack, tint = A.text, size = 40.dp, modifier = Modifier.testTag("team-back"))
        Text(if (isNew) "New team" else "Edit team", color = A.text, fontFamily = FontFamily.Serif, fontSize = 22.sp, modifier = Modifier.weight(1f))
        PillButton("Save", { onSaved(draft.copy(name = draft.name.trim())) }, Modifier.testTag("team-save"), enabled = ok)
    }
    LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("team-editor"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "name") {
            Column(Modifier.padding(top = 8.dp)) {
                Field("Team name", draft.name, { draft = draft.copy(name = it.take(Teams.NAME_MAX)) }, placeholder = "My team", tag = "team-name")
                Text("${draft.name.length}/${Teams.NAME_MAX}" + if (nameLen == 0) " · 1 to ${Teams.NAME_MAX} characters" else "",
                    color = A.dim, fontSize = 11.sp, modifier = Modifier.align(Alignment.End).padding(top = 4.dp, end = 4.dp).testTag("team-name-count"))
                if (nameIssue != null && nameLen > 0) Text(nameIssue, color = A.danger, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp, start = 4.dp).testTag("team-name-taken"))
            }
        }
        // who leads: the chat's model unless the user picks one; it plans and hands out the work in every chat
        item(key = "lead") {
            Column {
                Text("Team lead", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp, start = 2.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(A.surface).border(1.dp, A.border, RoundedCornerShape(14.dp))
                        .clickable { pickingLead = true }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("team-lead"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AIcon(R.drawable.ic_sparkle, tint = A.accent, size = 18.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(Teams.leadOf(draft, vm.store)?.second?.let { Teams.shortName(it) } ?: "The chat's model", color = A.text, fontSize = 15.sp,
                            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("team-lead-name"))
                        Text("Plans the work and gives each member its part", color = A.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 14.dp)
                }
            }
        }
        item(key = "how") {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(A.bubble).padding(12.dp).testTag("team-how"), verticalAlignment = Alignment.Top) {
                AIcon(R.drawable.ic_sparkle, tint = A.accent, size = 16.dp)
                Spacer(Modifier.width(10.dp))
                Text("In every chat the lead decides which members the work needs and what each one does, and leaves out the rest. Nothing about that is saved to the team: a new chat starts fresh. Tap a member to rename it.",
                    color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
            }
        }
        item(key = "mh") { SectionHead("MEMBERS  ${draft.members.size}/${Teams.MAX_MEMBERS}") }
        if (draft.members.isEmpty()) item(key = "none") {
            Text("No members yet. Tap Add members and tick the models you want on the team.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp,
                modifier = Modifier.padding(horizontal = 4.dp).testTag("team-no-members"))
        }
        itemsIndexed(draft.members, key = { _, m -> m.id }) { i, m ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, A.border, RoundedCornerShape(14.dp))
                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp).testTag("team-member"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(28.dp).clip(CircleShape).background(A.surface), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", color = A.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.width(10.dp))
                if (renaming == m.id) {
                    // a new name for this member: its own among the members, 1 to 35 characters
                    val issue = Teams.memberNameProblem(newName, m.id, draft.members)
                    Column(Modifier.weight(1f)) {
                        BasicTextField(newName, { newName = it.take(Teams.NAME_MAX) }, singleLine = true, textStyle = TextStyle(color = A.text, fontSize = 14.sp),
                            cursorBrush = SolidColor(A.accent), modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(A.surface)
                                .padding(horizontal = 8.dp, vertical = 6.dp).testTag("member-rename-field"))
                        Text(issue ?: Teams.modelLabel(m, vm.store).let { Teams.shortName(it) }, color = if (issue != null) A.danger else A.dim, fontSize = 11.sp,
                            maxLines = 2, modifier = Modifier.padding(top = 2.dp).testTag("member-rename-note"))
                    }
                    IconBtn(R.drawable.ic_check, {
                        if (issue == null) { draft = draft.copy(members = draft.members.map { if (it.id == m.id) it.copy(name = newName.trim()) else it }); renaming = null }
                    }, tint = if (issue == null) A.accent else A.border, size = 36.dp, modifier = Modifier.testTag("member-rename-save"))
                    IconBtn(R.drawable.ic_close, { renaming = null }, tint = A.dim, size = 36.dp, modifier = Modifier.testTag("member-rename-cancel"))
                } else {
                    Column(Modifier.weight(1f).clickable { renaming = m.id; newName = m.name }) {
                        Text(m.name, color = A.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("member-name-$i"))
                        val model = memberModel(m, vm)
                        if (model.isNotBlank()) Text(model, color = A.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconBtn(R.drawable.ic_edit, { renaming = m.id; newName = m.name }, tint = A.dim, size = 36.dp, modifier = Modifier.testTag("member-rename-$i"))
                    IconBtn(R.drawable.ic_close, { draft = draft.copy(members = draft.members.filterNot { it.id == m.id }) }, tint = A.dim, size = 36.dp, modifier = Modifier.testTag("member-remove-$i"))
                }
            }
        }
        item(key = "add") {
            PillButton(if (draft.members.size >= Teams.MAX_MEMBERS) "The team is full" else "Add members", { picking = true },
                Modifier.fillMaxWidth().testTag("member-add"), primary = draft.members.isEmpty(), enabled = draft.members.size < Teams.MAX_MEMBERS, icon = R.drawable.ic_plus)
        }
        if (!isNew) item(key = "del") {
            // asked once more in place: the second tap deletes
            PillButton(if (confirmDelete) "Tap again to delete ${draft.name.ifBlank { "the team" }}" else "Delete team", { if (confirmDelete) onDelete() else confirmDelete = true },
                Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 20.dp).testTag("team-delete"), danger = true, icon = R.drawable.ic_trash)
        }
        item(key = "end") { Spacer(Modifier.height(24.dp)) }
    }
}

/**
 * The models to add as members: every usable model, strongest first, with a search. Any number can be ticked (up to the team's
 * room); a model already on the team shows as added. "Add" puts the ticked ones on the team in the order they were ticked.
 */
@Composable
private fun ColumnScope.MemberPicker(vm: MainVM, have: List<TeamMember>, onBack: () -> Unit, onAdd: (List<Pair<com.aura.agent.data.Provider, String>>) -> Unit) {
    val ranked = remember { Teams.ranked(vm.store) }
    val onTeam = remember(have) { have.map { it.providerId + "/" + it.model }.toSet() }
    val room = Teams.MAX_MEMBERS - have.size
    var q by remember { mutableStateOf("") }
    val picked = remember { mutableStateListOf<String>() }
    fun key(p: com.aura.agent.data.Provider, m: String) = p.id + "/" + m
    Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(R.drawable.ic_back, onBack, tint = A.text, size = 40.dp, modifier = Modifier.testTag("picker-back"))
        Text("Add members", color = A.text, fontFamily = FontFamily.Serif, fontSize = 22.sp, modifier = Modifier.weight(1f))
        PillButton(if (picked.isEmpty()) "Add" else "Add ${picked.size}", { onAdd(picked.mapNotNull { k -> ranked.firstOrNull { key(it.first, it.second) == k } }) },
            Modifier.testTag("picker-add"), enabled = picked.isNotEmpty())
    }
    Text(if (room > 0) "Tick every model you want on the team (up to $room more). The lead decides what each one does." else "The team is full: ${Teams.MAX_MEMBERS} members.",
        color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp).testTag("picker-note"))
    if (ranked.size > 6) Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(12.dp)).background(A.surface).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        AIcon(R.drawable.ic_search, tint = A.dim, size = 15.dp)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (q.isEmpty()) Text("Search models", color = A.dim, fontSize = 14.sp)
            BasicTextField(q, { q = it }, singleLine = true, textStyle = TextStyle(color = A.text, fontSize = 14.sp), cursorBrush = SolidColor(A.accent), modifier = Modifier.fillMaxWidth().testTag("picker-search"))
        }
    }
    val shown = ranked.filter { q.isBlank() || it.second.contains(q.trim(), true) || it.first.name.contains(q.trim(), true) }
    LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("member-picker"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (ranked.isEmpty()) item(key = "empty") {
            Text("No models yet. Add an AI provider with its key in Settings first.", color = A.dim, fontSize = 13.sp, modifier = Modifier.padding(8.dp).testTag("picker-empty"))
        } else if (shown.isEmpty()) item(key = "nothing") {
            Text("No model matches \"${q.trim()}\".", color = A.dim, fontSize = 13.sp, modifier = Modifier.padding(8.dp))
        }
        items(shown, key = { key(it.first, it.second) }) { (p, m) ->
            val k = key(p, m)
            val added = k in onTeam
            val on = k in picked
            val can = !added && (on || picked.size < room)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (on) A.bubble else Color.Transparent)
                    .clickable(enabled = can) { if (on) picked.remove(k) else picked.add(k) }.padding(horizontal = 10.dp, vertical = 10.dp).testTag("pick-$m"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val ticked = on || added
                Box(
                    Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(if (ticked) (if (added) A.dim else A.accent) else Color.Transparent)
                        .border(1.5.dp, if (ticked) Color.Transparent else if (can) A.dim else A.border, RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center,
                ) { if (ticked) AIcon(R.drawable.ic_check, tint = A.bg, size = 15.dp) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(Teams.shortName(m), color = if (can || on) A.text else A.dim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(p.name + (if (m in p.free) " · free" else "") + (if (added) " · on the team" else ""), color = A.dim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        item(key = "end") { Spacer(Modifier.height(24.dp)) }
    }
}

/** Who leads the team: the chat's model (the default), or one model picked from the list, strongest first, with a search. */
@Composable
private fun ColumnScope.LeadPicker(vm: MainVM, providerId: String, model: String, onBack: () -> Unit, onPick: (String, String) -> Unit) {
    val ranked = remember { Teams.ranked(vm.store) }
    var q by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(R.drawable.ic_back, onBack, tint = A.text, size = 40.dp, modifier = Modifier.testTag("lead-back"))
        Text("Team lead", color = A.text, fontFamily = FontFamily.Serif, fontSize = 22.sp, modifier = Modifier.weight(1f))
    }
    Text("The lead plans the work, picks the members it needs and checks what they report. While this team is in use, the chat runs on it.",
        color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
    if (ranked.size > 6) Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(12.dp)).background(A.surface).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        AIcon(R.drawable.ic_search, tint = A.dim, size = 15.dp)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (q.isEmpty()) Text("Search models", color = A.dim, fontSize = 14.sp)
            BasicTextField(q, { q = it }, singleLine = true, textStyle = TextStyle(color = A.text, fontSize = 14.sp), cursorBrush = SolidColor(A.accent), modifier = Modifier.fillMaxWidth().testTag("lead-search"))
        }
    }
    val shown = ranked.filter { q.isBlank() || it.second.contains(q.trim(), true) || it.first.name.contains(q.trim(), true) }
    @Composable fun option(title: String, sub: String, selected: Boolean, tag: String, onClick: () -> Unit) = Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (selected) A.bubble else Color.Transparent).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = A.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, color = A.dim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (selected) AIcon(R.drawable.ic_check, tint = A.accent, size = 18.dp)
    }
    LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("lead-picker"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "chat") { option("The chat's model", "Whatever model the chat uses", model.isBlank(), "lead-chat") { onPick("", "") } }
        items(shown, key = { it.first.id + "/" + it.second }) { (p, m) ->
            option(Teams.shortName(m), p.name + (if (m in p.free) " · free" else ""), providerId == p.id && model == m, "lead-$m") { onPick(p.id, m) }
        }
        item(key = "end") { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun SectionHead(text: String, modifier: Modifier = Modifier) =
    Text(text, color = A.dim, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = modifier.padding(top = 8.dp, start = 4.dp))
