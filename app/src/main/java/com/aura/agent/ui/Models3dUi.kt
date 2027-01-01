package com.aura.agent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aura.agent.MainVM
import com.aura.agent.R
import com.aura.agent.agent.McpStatus
import com.aura.agent.agent.PaidAsk
import com.aura.agent.agent.Tools3d
import com.aura.agent.data.Ids
import com.aura.agent.net.McpServer
import com.aura.agent.net.ModelEndpoint
import com.aura.agent.net.Models3d
import kotlinx.coroutines.launch

@Composable
private fun Head(title: String, text: String) {
    Text(title, color = A.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp))
    Text(text, color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
}

@Composable
private fun Ready(title: String, text: String) = CardRow {
    AIcon(R.drawable.ic_check, tint = A.ok, size = 18.dp)
    Spacer(Modifier.width(10.dp))
    Column(Modifier.weight(1f)) {
        Text(title, color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Text(text, color = A.dim, fontSize = 12.sp, lineHeight = 16.sp)
    }
}

/** Settings > 3D Models: what works at once, the user's own keys, their own service, and their own 3D MCP server. */
@Composable
fun Models3dSection(vm: MainVM) {
    val studio by vm.extras.studioUrl.collectAsState()
    Text("Where Zauric gets real 3D models for your games and scenes. Finished models come as .glb files in the chat and go to your 3D studio and sandbox by themselves.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)

    Head("Ready to use", "No key and no account.")
    Ready("Poly Haven", "Realistic models, free for every use, also in games you sell.")
    Ready("Blender", if (studio.isBlank()) "Zauric builds models itself once you add a 3D studio (Settings > Cloud computer)." else "Zauric builds models itself on your 3D studio.")

    Head("Your keys", "Everyone uses their own key. It is checked when you save it, kept encrypted on this phone, and never shown to the AI or put in a project.")
    Models3d.SERVICES.forEach { KeyCard(vm, it) }

    Head("Your own 3D service", "Any address that makes a 3D model from a description.")
    OwnServices(vm)

    Head("Your own 3D MCP server", "Connect a server that offers 3D tools.")
    OwnMcp(vm)
}

@Composable
private fun KeyCard(vm: MainVM, s: Models3d.Service) {
    val keys by vm.extras.modelKeys.collectAsState()
    val allowed by vm.extras.paidAllowed.collectAsState()
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val has = !keys[s.id].isNullOrBlank()
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(16.dp)).background(A.surface).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.name, color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Text(s.what, color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
            }
            if (has) AIcon(R.drawable.ic_check, tint = A.ok, size = 18.dp)
        }
        if (has) {
            if (s.paid && s.id in allowed) AlwaysRow(s.name, s.id) { vm.extras.setPaidAllowed(s.id, false) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Key saved, hidden", color = A.dim, fontSize = 13.sp, modifier = Modifier.weight(1f))
                PillButton("Remove", { vm.extras.setModelKey(s.id, ""); note = "Key removed."; bad = false }, primary = false, danger = true, modifier = Modifier.testTag("m3d-remove-${s.id}"))
            }
        } else {
            Field("${s.name} key", input, { input = it; note = "" }, placeholder = s.hint, secret = true, mono = true, tag = "m3d-key-${s.id}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Save and check", {
                    busy = true; note = ""
                    scope.launch { vm.saveModelKey(s.id, input).onSuccess { input = ""; bad = false; note = it }.onFailure { bad = true; note = it.message ?: "The key was not accepted." }; busy = false }
                }, enabled = input.isNotBlank(), loading = busy, modifier = Modifier.testTag("m3d-save-${s.id}"))
                PillButton("Get key", { runCatching { uri.openUri(s.keyUrl) } }, primary = false, modifier = Modifier.testTag("m3d-get-${s.id}"))
            }
        }
        if (note.isNotBlank()) Text(note, color = if (bad) A.danger else A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.testTag("m3d-note-${s.id}"))
    }
}

/** shown while a service may use credits without asking; one tap takes it back */
@Composable
private fun AlwaysRow(name: String, tag: String, off: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text("Always allowed: $name is used without asking you.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f))
    PillButton("Ask me again", off, primary = false, modifier = Modifier.testTag("m3d-ask-again-$tag"))
}

@Composable
private fun OwnServices(vm: MainVM) {
    val eps by vm.extras.modelEndpoints.collectAsState()
    val allowed by vm.extras.paidAllowed.collectAsState()
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ModelEndpoint?>(null) }
    eps.forEach { e ->
        CardRow(Modifier.testTag("m3d-own-row")) {
            Column(Modifier.weight(1f)) {
                Text(e.name, color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(e.url.removePrefix("https://") + if (e.model.isBlank()) "" else "  -  ${e.model}", color = A.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (e.key.isBlank()) "No key" else "Key hidden", color = A.dim, fontSize = 12.sp)
            }
            IconButton({ editing = e }, Modifier.testTag("m3d-own-edit")) { AIcon(R.drawable.ic_edit, tint = A.dim, size = 20.dp) }
            IconButton({ vm.extras.removeModelEndpoint(e.id) }, Modifier.testTag("m3d-own-delete")) { AIcon(R.drawable.ic_trash, tint = A.dim, size = 20.dp) }
        }
        if ("own:" + e.id in allowed) AlwaysRow(e.name, "own") { vm.extras.setPaidAllowed("own:" + e.id, false) }
    }
    PillButton("Add your 3D service", { adding = true }, primary = false, modifier = Modifier.testTag("m3d-own-add"))
    if (adding) OwnDialog(null, { adding = false }) { vm.extras.upsertModelEndpoint(it); adding = false }
    editing?.let { e -> OwnDialog(e, { editing = null }) { vm.extras.upsertModelEndpoint(it); editing = null } }
}

@Composable
private fun OwnDialog(old: ModelEndpoint?, onDismiss: () -> Unit, onSave: (ModelEndpoint) -> Unit) {
    var name by remember { mutableStateOf(old?.name ?: "") }
    var url by remember { mutableStateOf(old?.url ?: "https://") }
    var key by remember { mutableStateOf("") }
    var model by remember { mutableStateOf(old?.model ?: "") }
    var err by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = A.surface,
        title = { Text(if (old == null) "Add your 3D service" else "Edit ${old.name}", fontFamily = HeadFont) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Field("Name", name, { name = it; err = "" }, placeholder = "My 3D maker", tag = "m3d-own-name")
                Field("Full address", url, { url = it; err = "" }, placeholder = "https://example.com/v1/text-to-3d", mono = true, tag = "m3d-own-url")
                Field(if (old == null) "Key (if it needs one)" else "Key (leave empty to keep the saved one)", key, { key = it }, secret = true, mono = true, tag = "m3d-own-key")
                Field("Model (optional)", model, { model = it }, mono = true, tag = "m3d-own-model")
                Text(
                    "What the service must do:\n" +
                        "1. Take a POST request with JSON: prompt, output_format \"glb\" and, when you fill it in, model. The key is sent as Authorization: Bearer.\n" +
                        "2. Answer with a .glb file, a link to one, the file as base64, or a job number (id or task_id).\n" +
                        "3. For a job number, Zauric asks the same address with /number at the end until the model is ready.",
                    color = A.dim, fontSize = 12.sp, lineHeight = 17.sp,
                )
                if (err.isNotBlank()) Text(err, color = A.danger, fontSize = 13.sp)
            }
        },
        confirmButton = {
            TextButton({
                val wrong = Models3d.endpointProblem(url)
                when {
                    name.isBlank() -> err = "Give it a name."
                    Models3d.SERVICES.any { it.id.equals(name.trim(), true) } -> err = "${name.trim()} has its own place above. Choose another name."
                    wrong != null -> err = wrong
                    else -> onSave(ModelEndpoint(old?.id ?: Ids.id(), name.trim(), url.trim(), key.trim().ifBlank { old?.key.orEmpty() }, model.trim()))
                }
            }, Modifier.testTag("m3d-own-save")) { Text("Save", color = A.accent) }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel", color = A.dim) } },
    )
}

const val MCP_RULES = "The server must work without sign-in:\n" +
    "• a public address that starts with https:// (type: Streamable HTTP)\n" +
    "• no login page, no OAuth and no account\n" +
    "• it must offer 3D tools, for example finding or making models\n" +
    "A server that needs a key or a sign-in does not go here. If it takes a fixed key, add it in Settings > MCP, where you can save headers."

@Composable
private fun OwnMcp(vm: MainVM) {
    val all by vm.extras.mcpServers.collectAsState()
    val status by vm.mcp.status.collectAsState()
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(MCP_RULES, color = A.dim, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.testTag("m3d-mcp-rules"))
        all.filter { it.id.startsWith(Tools3d.MCP_ID) }.forEach { s ->
            CardRow(Modifier.testTag("m3d-mcp-row")) {
                Column(Modifier.weight(1f)) {
                    Text(s.name, color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(when (val st = status[s.id]) { is McpStatus.Connected -> "Connected, ${st.tools} tools"; is McpStatus.Failed -> st.reason; McpStatus.Connecting -> "Connecting..."; else -> if (s.enabled) "Connects when you chat" else "Off" }, color = A.dim, fontSize = 12.sp, lineHeight = 16.sp)
                }
                IconButton({ vm.removeMcp(s.id) }, Modifier.testTag("m3d-mcp-delete")) { AIcon(R.drawable.ic_trash, tint = A.dim, size = 20.dp) }
            }
        }
        Field("Name", name, { name = it }, placeholder = "My 3D server", tag = "m3d-mcp-name")
        Field("Address", url, { url = it; note = "" }, placeholder = "https://example.com/mcp", mono = true, tag = "m3d-mcp-url")
        PillButton("Connect", {
            val u = url.trim(); val wrong = Models3d.endpointProblem(u)
            if (wrong != null) { bad = true; note = wrong } else {
                busy = true; note = ""
                scope.launch {
                    val s = McpServer(Tools3d.MCP_ID + Ids.id(), name.trim().ifBlank { u.substringAfter("://").substringBefore('/') }, u)
                    vm.connectMcp(s).onSuccess { n -> bad = false; note = "Connected: $n tools. Zauric can use them now."; name = ""; url = "" }
                        .onFailure { e -> vm.removeMcp(s.id); bad = true; note = mcpFailure(e.message.orEmpty()) }
                    busy = false
                }
            }
        }, primary = false, enabled = url.isNotBlank(), loading = busy, modifier = Modifier.testTag("m3d-mcp-connect"))
        if (note.isNotBlank()) Text(note, color = if (bad) A.danger else A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.testTag("m3d-mcp-note"))
    }
}

/** a server that wants a sign-in says so with 401 or 403: that is told plainly */
fun mcpFailure(said: String): String =
    if (Regex("\\b40[13]\\b|sign.?in|log.?in|oauth|token|unauthori[sz]ed", RegexOption.IGNORE_CASE).containsMatchIn(said)) "This server needs a sign-in or a key, so it cannot be used here. If it takes a fixed key, add it in Settings > MCP. ($said)"
    else "Not connected: " + said.ifBlank { "the server did not answer." }

/** The card before credits are used: what is made, where, and what it costs. */
@Composable
fun PaidDialog(p: PaidAsk, onDeny: () -> Unit, onAllow: () -> Unit, onAlways: () -> Unit) = AlertDialog(
    onDismissRequest = {}, containerColor = A.surface,
    title = { Text("Make this with ${p.name}?", fontFamily = HeadFont) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("3D model", color = A.dim, fontSize = 12.sp)
            Text(p.what.take(600), color = A.text, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(A.code).padding(12.dp))
            Text("Cost: ${p.cost}", color = A.text, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.testTag("paid-cost"))
            Text("Always allow stops asking for ${p.name}. You can turn it off in Settings > 3D Models. No answer in 10 minutes counts as Deny.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
        }
    },
    confirmButton = {
        Row {
            TextButton(onAlways, Modifier.testTag("paid-always")) { Text("Always allow", color = A.dim) }
            TextButton(onAllow, Modifier.testTag("paid-allow")) { Text("Allow", color = A.accent) }
        }
    },
    dismissButton = { TextButton(onDeny, Modifier.testTag("paid-deny")) { Text("Deny", color = A.danger) } },
)
