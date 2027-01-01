package com.aura.agent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aura.agent.MainVM
import com.aura.agent.agent.SandboxPool
import com.aura.agent.data.Ids
import com.aura.agent.data.SandboxConn
import kotlinx.coroutines.launch

// ------------------------------------------------------------------ "which sandbox?" in the chat

/**
 * The question shown above the message box when more than one sandbox is connected and a task needs one: every sandbox with
 * Free / Busy / Not answering, "Use a free one", and "Always use a free one". The user can also type the answer ("sandbox 2",
 * "the free one"). In another chat a one-line banner leads to the chat that asks.
 */
@Composable
fun SandboxQuestion(vm: MainVM, currentId: String?) {
    val ask by vm.sandboxes.ask.collectAsState()
    val a = ask ?: return
    if (a.chatId != currentId) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(A.surface)
                .border(1.dp, A.border, RoundedCornerShape(12.dp)).clickable { vm.openChat(a.chatId) }.padding(horizontal = 12.dp, vertical = 9.dp).testTag("sandbox-ask-elsewhere"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AIcon(com.aura.agent.R.drawable.ic_terminal, tint = A.accent, size = 15.dp)
            Spacer(Modifier.width(8.dp))
            Text("“${a.chatTitle}” is waiting: which sandbox?", color = A.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("Open", color = A.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
        return
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).clip(RoundedCornerShape(18.dp)).background(A.surface)
            .border(1.dp, A.border, RoundedCornerShape(18.dp)).padding(14.dp).testTag("sandbox-ask"),
    ) {
        Text("Which sandbox should this task use?", color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFamily = HeadFont)
        Text("More than one sandbox is connected. Tap one, or type its name or “free”.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp))
        for (o in a.options) SandboxOptionRow(o) { vm.sandboxes.resolve(a.id, o.sb.id) }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PillButton("Use a free one", { vm.sandboxes.resolve(a.id, SandboxPool.FREE) }, modifier = Modifier.testTag("sandbox-free"))
            Text("Always use a free one", color = A.accent, fontSize = 13.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.sandboxes.alwaysFree(a.id) }.padding(8.dp).testTag("sandbox-always-free"))
        }
        Text("No answer in 10 minutes: a free one is used.", color = A.dim, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun SandboxOptionRow(o: SandboxPool.Option, onPick: () -> Unit) {
    val color = when { o.free -> A.ok; o.problem != null -> A.danger; else -> A.dim }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(12.dp)).background(A.inner).border(1.dp, A.border, RoundedCornerShape(12.dp))
            .clickable(onClick = onPick).padding(horizontal = 12.dp, vertical = 10.dp).testTag("sandbox-option"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(o.sb.name, color = A.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(o.sb.host() + if (o.mine) " · this chat's files are here" else "", color = A.dim, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(o.label(), color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.testTag("sandbox-option-state"))
    }
}

// ------------------------------------------------------------------ Settings: more sandboxes

/**
 * Below the first sandbox in Settings > Cloud services: the other sandboxes the user added, "Add sandbox" (the same form: address,
 * and a username and password only if the tunnel has a login), and with more than one, whether a free one is used without asking.
 */
@Composable
fun MoreSandboxes(vm: MainVM) {
    val extra by vm.extras.extraSandboxes.collectAsState()
    val main by vm.extras.sandboxUrl.collectAsState()
    val pick by vm.extras.sandboxPick.collectAsState()
    var editing by remember { mutableStateOf<SandboxConn?>(null) }
    var removing by remember { mutableStateOf<String?>(null) }
    val total = extra.size + if (main.isNotBlank()) 1 else 0
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (extra.isNotEmpty()) Text("MORE SANDBOXES", color = A.dim, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 2.dp, top = 4.dp))
        for (s in extra) {
            if (editing?.id == s.id) { SandboxForm(vm, s) { editing = null }; continue }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(A.surface).border(1.dp, A.border, RoundedCornerShape(14.dp))
                    .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp).testTag("sandbox-item"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AIcon(com.aura.agent.R.drawable.ic_terminal, tint = A.dim, size = 16.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(s.name, color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(s.host() + if (s.user.isNotBlank()) " · login ${s.user}" else "", color = A.dim, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (removing == s.id) {
                    Text("Tap again to remove", color = A.danger, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.extras.removeSandbox(s.id); removing = null }.padding(8.dp).testTag("sandbox-remove-confirm"))
                } else {
                    Text("Edit", color = A.accent, fontSize = 13.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { editing = s; removing = null }.padding(8.dp).testTag("sandbox-edit"))
                    Text("Remove", color = A.danger, fontSize = 13.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { removing = s.id }.padding(8.dp).testTag("sandbox-remove"))
                }
            }
        }
        val adding = editing?.let { e -> extra.none { it.id == e.id } } == true
        if (adding) SandboxForm(vm, editing!!) { editing = null }
        else PillButton("Add sandbox", { editing = SandboxConn(Ids.id(), "", ""); removing = null }, primary = false, modifier = Modifier.testTag("sandbox-add"))
        if (total > 1) CardRow(Modifier.padding(top = 4.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Use a free sandbox without asking", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Text("Off: when a task needs a sandbox and the chat's own one is busy (or it has none yet), Zauric asks which one to use, in the chat and as a notification. On: it takes a free one by itself. A chat keeps its sandbox while it is free, because its files are there.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
            }
            AuraSwitch(pick == "free", "sandbox-pick-free") { vm.extras.setSandboxPick(if (it) "free" else "ask") }
        }
    }
}

/** The same fields as the first sandbox: a name, the tunnel address, and a username and password only if the tunnel has a login. */
@Composable
private fun SandboxForm(vm: MainVM, start: SandboxConn, onDone: () -> Unit) {
    var name by remember(start.id) { mutableStateOf(start.name) }
    var url by remember(start.id) { mutableStateOf(start.url) }
    var user by remember(start.id) { mutableStateOf(start.user) }
    var pass by remember(start.id) { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val isNew = vm.extras.extraSandboxes.value.none { it.id == start.id }
    fun problem(): String? {
        val u = url.trim()
        val here = com.aura.agent.net.SandboxAddress.parse(u).base
        return when {
            u.isBlank() -> "Type the sandbox address first."
            com.aura.agent.net.SandboxAddress.problem(u) != null -> com.aura.agent.net.SandboxAddress.problem(u)
            vm.extras.allSandboxes().any { it.id != start.id && com.aura.agent.net.SandboxAddress.parse(it.url).base.equals(here, ignoreCase = true) } -> "This sandbox is already connected."
            else -> null
        }
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(A.surface).border(1.dp, A.accent.copy(alpha = 0.5f), RoundedCornerShape(16.dp)).padding(14.dp).testTag("sandbox-form"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(if (isNew) "Add a sandbox" else "Edit ${start.name}", color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFamily = HeadFont)
        Field("Name (optional)", name, { name = it; note = "" }, placeholder = "Sandbox ${vm.extras.allSandboxes().size + if (isNew) 1 else 0}", tag = "sandbox-new-name")
        Field("Sandbox (tunnel URL)", url, { url = it; note = "" }, placeholder = "https://your-tunnel.example.com", mono = true, tag = "sandbox-new-url")
        Field("Username (optional)", user, { user = it; note = "" }, placeholder = "only if the tunnel has a login", mono = true, tag = "sandbox-new-user")
        Field(if (!isNew && start.pass.isNotEmpty()) "Password (optional, leave empty to keep the saved one)" else "Password (optional)", pass, { pass = it; note = "" }, placeholder = "password", secret = true, mono = true, tag = "sandbox-new-pass")
        Text("Any address works: Zauric's server behind any tunnel, or a web terminal from your host (ttyd, GoTTY, a Jupyter link). Most tunnels have no login: leave the username and password empty.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
        if (note.isNotBlank()) Text(note, color = if (bad) A.danger else A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.testTag("sandbox-form-note"))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PillButton(if (testing) "Testing..." else "Test", {
                val p = problem()
                if (p != null) { bad = true; note = p; return@PillButton }
                testing = true; note = ""
                val conn = SandboxConn(start.id, name, com.aura.agent.net.SandboxAddress.tidy(url), user.trim(), pass.ifEmpty { start.pass })
                scope.launch {
                    val c = vm.sandboxes.client(conn, withKeys = false)
                    val why = runCatching { c.healthProblem() }.getOrElse { it.message ?: "it did not answer" }
                    val v = if (why == null) runCatching { c.serverVersion() }.getOrNull() else null
                    val busy = if (why == null) runCatching { c.serverBusy() }.getOrNull() else null
                    val disk = if (why == null) runCatching { c.serverDisk() }.getOrNull() else null
                    testing = false
                    bad = why != null
                    val term = com.aura.agent.net.TermBridges.kindOf(com.aura.agent.net.SandboxAddress.parse(conn.url).base)
                    note = why?.let { "It did not answer: $it." } ?: ("It works" + (term?.let { " (a ${it.label} web terminal: Zauric runs its own server inside it)" } ?: "") + (v?.let { ": Zauric server v$it" } ?: "") + (if (busy != null && busy > 0) ", busy with $busy task(s) now." else ", free now.") + (disk?.let { " Disk: $it." } ?: ""))
                }
            }, primary = false, modifier = Modifier.testTag("sandbox-new-test"))
            PillButton("Save", {
                val p = problem()
                if (p != null) { bad = true; note = p; return@PillButton }
                vm.extras.saveSandbox(SandboxConn(start.id, name, com.aura.agent.net.SandboxAddress.tidy(url), user.trim(), pass))
                onDone()
            }, modifier = Modifier.testTag("sandbox-new-save"))
            Text("Cancel", color = A.dim, fontSize = 13.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onDone() }.padding(8.dp).testTag("sandbox-new-cancel"))
        }
    }
}
