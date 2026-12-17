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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.aura.agent.agent.Company
import com.aura.agent.agent.Teams
import com.aura.agent.data.CompanySeat
import com.aura.agent.data.CompanySetup

/** the budget steps the user moves through: model calls one run may make */
private val BUDGETS = listOf(50, 100, 200, 300, 500, 1000, 2000, 5000)

/**
 * The Company: who is the CEO, the four departments with their head and workers (each on a model the user picks, or Auto), and
 * the rules of a run. Nothing is saved until Save.
 */
@Composable
internal fun ColumnScope.CompanyEditor(vm: MainVM, onBack: () -> Unit, onSaved: () -> Unit) {
    val saved by vm.extras.company.collectAsState()
    val providers by vm.store.providers.collectAsState()
    var draft by remember { mutableStateOf(saved) }
    // the seat being changed ("ceo" for the CEO's model)
    var editing by remember { mutableStateOf<String?>(null) }
    val auto = remember(draft, providers) { Company.autoPicks(vm.store, draft) }
    val e = editing
    if (e == "ceo") {
        ModelPicker(vm, "CEO", "The CEO plans the work, writes the tickets and checks what the departments report. While the Company is in use, the chat runs on it.",
            autoLabel = "The chat's model", autoSub = "Whatever model the chat uses", providerId = draft.ceoProviderId, model = draft.ceoModel, tagPrefix = "ceo",
            onBack = { editing = null }) { pid, m -> draft = draft.copy(ceoProviderId = pid, ceoModel = m); editing = null }
        return
    }
    if (e != null) {
        val seat = draft.seats.firstOrNull { it.id == e }
        if (seat != null) {
            SeatEditor(vm, seat, draft, auto, onBack = { editing = null }) { s -> draft = draft.copy(seats = draft.seats.map { if (it.id == s.id) s else it }); editing = null }
            return
        }
        editing = null
    }
    Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(R.drawable.ic_back, onBack, tint = A.text, size = 40.dp, modifier = Modifier.testTag("company-back"))
        Text("Company", color = A.text, fontFamily = FontFamily.Serif, fontSize = 22.sp, modifier = Modifier.weight(1f))
        PillButton("Save", { vm.extras.setCompany(draft); onSaved() }, Modifier.testTag("company-save"), enabled = draft != saved)
    }
    LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("company-editor"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "how") {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(14.dp)).background(A.bubble).padding(12.dp).testTag("company-how"), verticalAlignment = Alignment.Top) {
                AIcon(R.drawable.ic_sparkle, tint = A.accent, size = 16.dp)
                Spacer(Modifier.width(10.dp))
                Text("The CEO splits a big job into tickets. Each department's workers do them on their own models and report to their head; " +
                    "a ticket is done only when its real build or test passes. A worker that fails twice hands it to the head. Seats on Auto get " +
                    "the strongest model for heads and quicker ones for workers. Only seats with a ticket are active.",
                    color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
            }
        }
        item(key = "ceo") {
            SeatRow("CEO", Company.ceoLabel(draft, vm.store), "Plans the work and checks the reports", locked = false, tag = "company-ceo", icon = R.drawable.ic_sparkle) { editing = "ceo" }
        }
        for ((d, dn) in Company.DEPTS) {
            val workers = Company.workers(draft, d)
            item(key = "h-$d") { CompanyHead("${dn.uppercase()}  ·  head and ${workers.size} workers") }
            Company.head(draft, d)?.let { h ->
                item(key = h.id) { SeatRow(h.name, Company.seatLabel(h, vm.store, auto), h.role.ifBlank { "Head: takes over a ticket after ${Company.WORKER_TRIES} failed tries" }, h.locked, "seat-${h.id}", icon = R.drawable.ic_team) { editing = h.id } }
            }
            items(workers, key = { it.id }) { w ->
                SeatRow(w.name, Company.seatLabel(w, vm.store, auto), w.role.ifBlank { "Worker" }, w.locked, "seat-${w.id}",
                    onRemove = if (workers.size > Company.MIN_WORKERS) ({ draft = Company.removeWorker(draft, w.id) }) else null) { editing = w.id }
            }
            item(key = "add-$d") {
                PillButton(if (workers.size >= Company.MAX_WORKERS) "$dn has ${Company.MAX_WORKERS} workers" else "Add a worker", { draft = Company.addWorker(draft, d) },
                    Modifier.fillMaxWidth().testTag("company-add-$d"), primary = false, enabled = workers.size < Company.MAX_WORKERS, icon = R.drawable.ic_plus)
            }
        }
        item(key = "rules-h") { CompanyHead("RULES OF A RUN") }
        item(key = "attempts") {
            Stepper("Attempts per ticket", "Then it fails, its files are rolled back and the failed versions kept apart", draft.attempts.toString(), "company-attempts",
                canDown = draft.attempts > Company.ATTEMPTS.first, canUp = draft.attempts < Company.ATTEMPTS.last,
                onDown = { draft = draft.copy(attempts = draft.attempts - 1) }, onUp = { draft = draft.copy(attempts = draft.attempts + 1) })
        }
        item(key = "budget") {
            val lower = BUDGETS.lastOrNull { it < draft.budget }
            val higher = BUDGETS.firstOrNull { it > draft.budget }
            Stepper("Model calls per run", "The hard limit: the run stops there and can be resumed", draft.budget.toString(), "company-budget",
                canDown = lower != null, canUp = higher != null,
                onDown = { lower?.let { draft = draft.copy(budget = it) } }, onUp = { higher?.let { draft = draft.copy(budget = it) } })
        }
        item(key = "parallel") {
            Stepper("Tickets at once", "More is faster but uses more memory and more of your providers' limits", draft.parallel.toString(), "company-parallel",
                canDown = draft.parallel > Company.PARALLEL.first, canUp = draft.parallel < Company.PARALLEL.last,
                onDown = { draft = draft.copy(parallel = draft.parallel - 1) }, onUp = { draft = draft.copy(parallel = draft.parallel + 1) })
        }
        item(key = "plan") {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, A.border, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Show me the plan first", color = A.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("The CEO's tickets come as a dry run; nothing runs until you say yes", color = A.dim, fontSize = 12.sp, lineHeight = 16.sp)
                }
                AuraSwitch(draft.planFirst, "company-plan-first") { draft = draft.copy(planFirst = it) }
            }
        }
        item(key = "reset") {
            PillButton("Reset to the default company", { draft = Company.defaultSetup() }, Modifier.fillMaxWidth().padding(top = 6.dp).testTag("company-reset"), primary = false)
        }
        item(key = "end") { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun CompanyHead(text: String) =
    Text(text, color = A.dim, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 10.dp, start = 4.dp))

@Composable
private fun SeatRow(name: String, model: String, sub: String, locked: Boolean, tag: String, icon: Int? = null, onRemove: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, A.border, RoundedCornerShape(14.dp)).clickable(onClick = onClick)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) AIcon(icon, tint = A.accent, size = 18.dp) else Box(Modifier.padding(horizontal = 6.dp).size(6.dp).clip(CircleShape).background(A.dim))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(name, color = A.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(model + (if (locked) " · locked" else "") + " · " + sub, color = A.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("$tag-model"))
        }
        if (onRemove != null) IconBtn(R.drawable.ic_close, onRemove, tint = A.dim, size = 36.dp, modifier = Modifier.testTag("$tag-remove"))
        else AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 14.dp, modifier = Modifier.padding(end = 10.dp))
    }
}

@Composable
private fun Stepper(title: String, sub: String, value: String, tag: String, canDown: Boolean, canUp: Boolean, onDown: () -> Unit, onUp: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, A.border, RoundedCornerShape(14.dp)).padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = A.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(sub, color = A.dim, fontSize = 12.sp, lineHeight = 16.sp)
        }
        IconBtn(R.drawable.ic_chevron_down, { if (canDown) onDown() }, tint = if (canDown) A.text else A.border, size = 36.dp, modifier = Modifier.testTag("$tag-down"))
        Text(value, color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.widthIn(min = 40.dp).testTag("$tag-value"), maxLines = 1)
        IconBtn(R.drawable.ic_plus, { if (canUp) onUp() }, tint = if (canUp) A.text else A.border, size = 36.dp, modifier = Modifier.testTag("$tag-up"))
    }
}

/** One seat: its name, its role, its model (Auto or one of the user's) and whether the AI may move it to another model. */
@Composable
private fun ColumnScope.SeatEditor(vm: MainVM, start: CompanySeat, setup: CompanySetup, auto: Map<String, Pair<com.aura.agent.data.Provider, String>>, onBack: () -> Unit, onDone: (CompanySeat) -> Unit) {
    var draft by remember(start.id) { mutableStateOf(start) }
    var picking by remember { mutableStateOf(false) }
    val taken = setup.seats.any { it.id != draft.id && it.name.trim().equals(draft.name.trim(), true) }
    val ok = draft.name.isNotBlank() && !taken
    if (picking) {
        val autoName = auto[draft.id]?.second?.let { "Auto: " + Teams.shortName(it) } ?: "Auto"
        ModelPicker(vm, draft.name, if (draft.head) "The head takes over a ticket its workers could not finish. Heads work best on the strongest coding model." else "Workers do most tickets. Quick, light models keep the company fast; the head steps in when one fails.",
            autoLabel = autoName, autoSub = "The AI picks a model for this seat", providerId = draft.providerId, model = draft.model, tagPrefix = "seat",
            onBack = { picking = false }) { pid, m -> draft = draft.copy(providerId = pid, model = m, locked = draft.locked && m.isNotBlank()); picking = false }
        return
    }
    Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(R.drawable.ic_back, onBack, tint = A.text, size = 40.dp, modifier = Modifier.testTag("seat-back"))
        Text(if (draft.head) "Department head" else "Worker", color = A.text, fontFamily = FontFamily.Serif, fontSize = 22.sp, modifier = Modifier.weight(1f))
        PillButton("Done", { onDone(draft.copy(name = draft.name.trim())) }, Modifier.testTag("seat-done"), enabled = ok)
    }
    LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("seat-editor"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "dept") { Text(Company.deptName(draft.dept), color = A.dim, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp, start = 4.dp)) }
        item(key = "name") {
            Column {
                Field("Name", draft.name, { draft = draft.copy(name = it.take(Company.NAME_MAX)) }, placeholder = "Name", tag = "seat-name")
                if (taken) Text("Another seat is already called \"${draft.name.trim()}\".", color = A.danger, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp, start = 4.dp).testTag("seat-name-taken"))
            }
        }
        item(key = "role") { Field("Role (optional)", draft.role, { draft = draft.copy(role = it.take(Company.ROLE_MAX)) }, placeholder = "For example: Kotlin and Compose UI", tag = "seat-role") }
        item(key = "model") {
            Column {
                Text("Model", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp, start = 2.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(A.surface).border(1.dp, A.border, RoundedCornerShape(14.dp))
                        .clickable { picking = true }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("seat-model"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(Company.seatLabel(draft, vm.store, auto), color = A.text, fontSize = 15.sp, modifier = Modifier.weight(1f).testTag("seat-model-name"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 14.dp)
                }
            }
        }
        item(key = "lock") {
            val can = draft.model.isNotBlank()
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, A.border, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Lock this model", color = if (can) A.text else A.dim, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(if (can) "The CEO never moves this seat to another model" else "Pick a model first; a seat on Auto can't be locked", color = A.dim, fontSize = 12.sp, lineHeight = 16.sp)
                }
                AuraSwitch(draft.locked && can, "seat-lock") { if (can) draft = draft.copy(locked = it) }
            }
        }
        item(key = "end") { Spacer(Modifier.height(24.dp)) }
    }
}

/** A model for the CEO or a seat: the first option is Auto (or the chat's model), then every usable model, strongest first, with a search. */
@Composable
private fun ColumnScope.ModelPicker(vm: MainVM, title: String, note: String, autoLabel: String, autoSub: String, providerId: String, model: String, tagPrefix: String,
                                    onBack: () -> Unit, onPick: (String, String) -> Unit) {
    val ranked = remember { Teams.ranked(vm.store) }
    var q by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(R.drawable.ic_back, onBack, tint = A.text, size = 40.dp, modifier = Modifier.testTag("$tagPrefix-picker-back"))
        Text(title, color = A.text, fontFamily = FontFamily.Serif, fontSize = 22.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Text(note, color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
    if (ranked.size > 6) Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(12.dp)).background(A.surface).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        AIcon(R.drawable.ic_search, tint = A.dim, size = 15.dp)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (q.isEmpty()) Text("Search models", color = A.dim, fontSize = 14.sp)
            BasicTextField(q, { q = it }, singleLine = true, textStyle = TextStyle(color = A.text, fontSize = 14.sp), cursorBrush = SolidColor(A.accent), modifier = Modifier.fillMaxWidth().testTag("$tagPrefix-search"))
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
    LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("$tagPrefix-picker"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "auto") { option(autoLabel, autoSub, model.isBlank(), "$tagPrefix-auto") { onPick("", "") } }
        if (ranked.isEmpty()) item(key = "empty") {
            Text("No models yet. Add an AI provider with its key in Settings first.", color = A.dim, fontSize = 13.sp, modifier = Modifier.padding(8.dp))
        }
        items(shown, key = { it.first.id + "/" + it.second }) { (p, m) ->
            option(Teams.shortName(m), p.name + (if (m in p.free) " · free" else ""), providerId == p.id && model == m, "$tagPrefix-pick-$m") { onPick(p.id, m) }
        }
        item(key = "end") { Spacer(Modifier.height(24.dp)) }
    }
}

/** the line on the live card for a ticket's state */
private fun stateWord(s: String) = when (s) {
    "done" -> "done"; "running" -> "working"; "failed" -> "failed"; "blocked" -> "blocked"; else -> "waiting"
}

/**
 * The Company at work in this chat: tickets done of all, who works on what, and Pause / Resume. Tap it to see every ticket.
 * Resume asks the CEO to go on with the saved board.
 */
@Composable
internal fun CompanyStrip(vm: MainVM, chatId: String?) {
    val all by Company.live.collectAsState()
    val l = chatId?.let { all[it] } ?: return
    var open by rememberSaveable(chatId) { mutableStateOf(false) }
    val left = l.tickets.count { it.status == "todo" || it.status == "running" }
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 3.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, A.border, RoundedCornerShape(16.dp))
            .background(A.surface).animateContentSize().testTag("company-strip"),
    ) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            AIcon(R.drawable.ic_layers, tint = if (l.running) A.accent else A.dim, size = 16.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Company · ${l.done} of ${l.total} done" + (if (l.failed > 0) " · ${l.failed} failed" else ""), color = A.text, fontSize = 13.5.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("company-strip-text"))
                val now = when {
                    l.running && l.pauseAsked -> "Pausing: the running tickets stop at their next step"
                    l.running -> l.active.firstOrNull()?.let { a -> "${a.who} on ${a.ticket}" + (if (a.attempt > 1) " (attempt ${a.attempt})" else "") + (if (l.active.size > 1) " + ${l.active.size - 1} more" else "") } ?: "Planning the next tickets"
                    l.state == "paused" -> "Paused. $left ticket${if (left == 1) "" else "s"} left"
                    l.state == "stopped" -> "Stopped at the limit of ${l.budget} model calls. $left left"
                    l.state == "planned" -> "Plan ready: waiting for your OK"
                    l.state == "done" -> "Every ticket passed its check"
                    else -> "Finished: ${l.failed} ticket${if (l.failed == 1) "" else "s"} did not pass"
                }
                Text(now + " · ${l.calls}/${l.budget} calls", color = A.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("company-strip-now"))
            }
            when {
                l.running && !l.pauseAsked -> PillButton("Pause", { vm.companyPause() }, Modifier.testTag("company-pause"), primary = false)
                // a pause that has not stopped the run yet can be taken back
                l.running || ((l.state == "paused" || l.state == "stopped") && left > 0) -> PillButton("Resume", { vm.companyResume() }, Modifier.testTag("company-resume"))
                !l.running -> IconBtn(R.drawable.ic_close, { Company.dismiss(chatId) }, tint = A.dim, size = 34.dp, modifier = Modifier.testTag("company-close"))
            }
        }
        if (open) Column(Modifier.padding(start = 14.dp, end = 12.dp, bottom = 10.dp).testTag("company-tickets"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (t in l.tickets) Row(verticalAlignment = Alignment.CenterVertically) {
                val color = when (t.status) { "done" -> A.accent; "failed", "blocked" -> A.danger; "running" -> A.text; else -> A.dim }
                Box(Modifier.size(7.dp).clip(CircleShape).background(color))
                Spacer(Modifier.width(8.dp))
                Text("${t.id} ${t.title}", color = A.text, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(stateWord(t.status) + (if (t.by.isNotBlank() && t.status != "todo") " · ${t.by}" else ""), color = A.dim, fontSize = 11.5.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 170.dp).testTag("company-ticket-${t.id}"))
            }
        }
    }
}
