package com.aura.agent.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aura.agent.MainVM
import com.aura.agent.R
import com.aura.agent.Route
import com.aura.agent.agent.McpStatus
import com.aura.agent.data.Ids
import com.aura.agent.data.LocalFolder
import com.aura.agent.data.UsageStat
import com.aura.agent.net.FreeCatalog
import com.aura.agent.net.McpException
import com.aura.agent.net.McpFeatured
import com.aura.agent.net.McpRegistry
import com.aura.agent.net.McpServer
import com.aura.agent.net.RegistryEntry
import kotlinx.coroutines.launch

@Composable
internal fun CardRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(16.dp)).background(A.surface).border(1.dp, A.border, RoundedCornerShape(16.dp)).padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically, content = content,
    )
}

@Composable
internal fun AuraSwitch(checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    if (A.sketch) return Switch(
        checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(tag),
        colors = SwitchDefaults.colors(checkedTrackColor = A.ok, checkedThumbColor = A.surface, checkedBorderColor = A.text, uncheckedTrackColor = A.surface, uncheckedThumbColor = A.dim, uncheckedBorderColor = A.text),
    )
    Switch(
        checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(tag),
        colors = SwitchDefaults.colors(checkedTrackColor = A.accent, checkedThumbColor = A.onAccent, uncheckedTrackColor = A.border, uncheckedThumbColor = A.dim, uncheckedBorderColor = Color.Transparent),
    )
}

// ------------------------------------------------------------------ answers

@Composable
fun LongAnswersSection(vm: MainVM) {
    val on by vm.extras.longAnswers.collectAsState()
    CardRow {
        Column(Modifier.weight(1f)) {
            Text("Long, detailed answers", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text("Off: short, to-the-point replies. On: thorough answers with reasoning and examples.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
        }
        AuraSwitch(on, "long-answers") { vm.extras.setLongAnswers(it) }
    }
    ReplyStyleRow(vm)
    TextSizeRow(vm)
}

@Composable
fun ToolRulesSection(vm: MainVM) {
    val saved by vm.extras.toolRules.collectAsState()
    var text by remember(saved) { mutableStateOf(saved) }
    var note by remember { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }
    Text("Your own rules, checked before every tool call without asking the AI. Action \"deny\" blocks the call and tells the AI why; \"ask\" asks you even when guardrails are off. \"tool\" is a regex for the tool name, \"match\" (optional) a regex for the arguments. The first matching rule wins. Example: [{\"tool\":\"cloud_exec\",\"match\":\"rm -rf|--force\",\"action\":\"deny\",\"reason\":\"destructive\"}]", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 8.dp, start = 2.dp))
    Field("Tool rules (JSON)", text, { text = it; note = "" }, placeholder = "[]", singleLine = false, minLines = 4, mono = true, tag = "tool-rules")
    if (note.isNotBlank()) Text(note, color = if (bad) A.danger else A.dim, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp).testTag("tool-rules-note"))
    Spacer(Modifier.height(8.dp))
    PillButton("Save rules", {
        val r = com.aura.agent.agent.ToolRules.parse(text)
        if (r.error != null) { bad = true; note = r.error }
        else { vm.extras.setToolRules(text); bad = false; note = if (r.rules.isEmpty()) "No rules: every tool works as before." else "Saved ${r.rules.size} rule(s). They apply to the next tool call." }
    }, modifier = Modifier.testTag("tool-rules-save"))
}

// ------------------------------------------------------------------ free providers

@Composable
fun FreeProvidersSection(vm: MainVM) {
    val providers by vm.store.providers.collectAsState()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    Text("These work without an account or API key. Switch one on to add its free models to your list, off to remove it.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 10.dp, start = 2.dp))
    FreeCatalog.all.forEach { e ->
        val on = FreeCatalog.connected(e, providers) != null
        CardRow {
            Column(Modifier.weight(1f)) {
                Text(e.name, color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Text(if (busy == e.id) "Connecting..." else if (on) "Connected - ${FreeCatalog.connected(e, providers)?.models?.size ?: 0} models" else e.blurb, color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
            }
            if (busy == e.id) PixelTiger(Modifier.padding(end = 6.dp), height = 22.dp)
            else AuraSwitch(on, "free-${e.id}") { want ->
                msg = ""
                if (!want) vm.disconnectFree(e.id) else {
                    busy = e.id
                    scope.launch { vm.connectFree(e.id).onFailure { msg = it.message ?: "Could not connect" }; busy = "" }
                }
            }
        }
    }
    if (msg.isNotBlank()) Text(msg, color = A.danger, fontSize = 13.sp, modifier = Modifier.padding(start = 2.dp), lineHeight = 18.sp)
}

// ------------------------------------------------------------------ MCP

@Composable
fun McpEntry(vm: MainVM) {
    val saved by vm.extras.mcpServers.collectAsState()
    val cloudUrl by vm.extras.cloudMcpUrl.collectAsState()
    val cloudOn by vm.extras.cloudMcpOn.collectAsState()
    val servers = remember(saved, cloudUrl, cloudOn) { vm.mcp.servers() }
    val status by vm.mcp.status.collectAsState()
    val connected = servers.count { status[it.id] is McpStatus.Connected }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(A.surface).border(1.dp, A.border, RoundedCornerShape(16.dp)).clickable { vm.go(Route.Mcp) }.padding(16.dp).testTag("mcp-entry"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AIcon(R.drawable.ic_bolt, tint = A.accent)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("Connected tools (MCP)", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text((if (servers.isEmpty()) "Connect MCP servers so Aura can use their tools. Browse or add your own." else "${servers.size} added, $connected connected. Tap to manage.") +
                " ${com.aura.agent.agent.LocalTools.all.size} tools run on this phone with no server.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
        }
        AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 20.dp)
    }
}

/** "Name: value" lines to a map, and back. Values here are secrets (tokens), shown only in a masked field. */
internal fun parseHeaders(text: String): Map<String, String> = com.aura.agent.net.Llm.parseHeaders(text)

@Composable
fun McpScreen(vm: MainVM) {
    val saved by vm.extras.mcpServers.collectAsState()
    val cloudUrl by vm.extras.cloudMcpUrl.collectAsState()
    val cloudOn by vm.extras.cloudMcpOn.collectAsState()
    // the cloud browser from Settings > Cloud services comes first, then the servers added here
    val servers = remember(saved, cloudUrl, cloudOn) { vm.mcp.servers() }
    val status by vm.mcp.status.collectAsState()
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<McpServer?>(null) }
    Column(Modifier.fillMaxSize().background(A.page).statusBarsPadding().navigationBarsPadding().imePadding()) {
        TopBar("MCP servers", { vm.go(Route.Settings) }) {
            PillButton("Browse", { vm.go(Route.McpBrowse) }, primary = false, modifier = Modifier.padding(end = 10.dp).testTag("mcp-browse"))
        }
        LazyColumn(Modifier.weight(1f).testTag("mcp-list"), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 40.dp)) {
            item {
                Text("MCP servers give Aura extra tools (search, docs, databases, your own services). Tokens you enter are kept encrypted on this phone and never put in a repository. With \"Run tasks on the sandbox\" on, a task gives them to your sandbox for its run only, so it uses these servers itself while your phone is offline.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp, start = 2.dp))
            }
            items(servers, key = { it.id }) { s ->
                val st = status[s.id]
                var open by remember(s.id) { mutableStateOf(false) }
                val connected = st is McpStatus.Connected && s.enabled
                CardRow(Modifier.testTag("mcp-row").clickable(enabled = connected) { open = !open }) {
                    ServerLogo(RegistryEntry(s.name, "", "", s.url, emptyList(), ""))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.name, color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(s.url, color = A.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (s.id == com.aura.agent.agent.McpHub.CLOUD_BROWSER) Text("Your browser server from Cloud services (change the address there)", color = A.dim, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.testTag("mcp-cloud-browser"))
                        Text(
                            when {
                                !s.enabled -> "Disconnected"
                                st is McpStatus.Connected -> "Connected - ${st.tools} tools" + if (open) "" else "  (tap to see them)"
                                st is McpStatus.Failed -> st.reason
                                st is McpStatus.Connecting -> "Connecting..."
                                else -> "Will connect when you chat"
                            },
                            color = if (st is McpStatus.Failed && s.enabled) A.danger else A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 2.dp),
                        )
                        if (open && connected) Column(Modifier.padding(top = 8.dp).testTag("mcp-tools"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            vm.mcp.toolInfo(s.id).forEach { (n, d) ->
                                Column {
                                    Text(n, color = A.text, fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace)
                                    if (d.isNotBlank()) Text(d.replace(Regex("\\s+"), " "), color = A.dim, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    if (st is McpStatus.Connecting) PixelTiger(Modifier.padding(end = 6.dp), height = 22.dp)
                    else AuraSwitch(s.enabled && st !is McpStatus.Failed, "mcp-switch") { want ->
                        if (want) scope.launch { vm.connectMcp(s) } else vm.disconnectMcp(s.id)
                    }
                    if (s.id != com.aura.agent.agent.McpHub.CLOUD_BROWSER) IconButton({ deleting = s }, Modifier.testTag("mcp-delete")) { AIcon(R.drawable.ic_trash, tint = A.dim, size = 20.dp) }
                }
            }
            item {
                if (servers.isEmpty()) QuietPage(R.drawable.art_tools, "Nothing added yet. Tap Browse to find servers, or add one by its address.", "mcp-empty")
                PillButton("Add a server", { adding = true }, modifier = Modifier.testTag("mcp-add"))
            }
            // tools that need no server at all: they run inside the app
            item {
                Text("On this phone", color = A.text, fontSize = 17.sp, fontFamily = HeadFont, modifier = Modifier.padding(top = 26.dp, bottom = 4.dp, start = 2.dp))
                Text("Built in and always available: they run inside Aura, with no server and no internet except where they need it.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 10.dp, start = 2.dp))
            }
            items(com.aura.agent.agent.LocalTools.all, key = { "local-" + it.name }) { t ->
                CardRow(Modifier.testTag("local-tool")) {
                    AIcon(if (t.name == "youtube_info") R.drawable.ic_globe else R.drawable.ic_bolt, tint = A.accent, size = 20.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.name, color = A.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace)
                        Text(t.def.description.substringBefore(". ").trimEnd('.') + ".", color = A.dim, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
    if (adding) McpAddDialog(initial = null, onDismiss = { adding = false }) { s ->
        adding = false; scope.launch { vm.connectMcp(s) }
    }
    deleting?.let { d ->
        AlertDialog(
            onDismissRequest = { deleting = null }, containerColor = A.surface,
            title = { Text("Remove ${d.name}?", fontFamily = HeadFont) },
            text = { Text("The server and any token saved with it are deleted from this phone.", color = A.dim, fontSize = 14.sp) },
            confirmButton = { TextButton({ vm.removeMcp(d.id); deleting = null }, Modifier.testTag("mcp-delete-confirm")) { Text("Remove", color = A.danger) } },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel", color = A.dim) } },
        )
    }
}

/** Add a server by hand, or finish adding a registry server that needs headers. [fixedUrl] hides the address field. */
@Composable
fun McpAddDialog(initial: RegistryEntry?, onDismiss: () -> Unit, onSave: (McpServer) -> Unit) {
    var name by remember { mutableStateOf(initial?.shownName ?: "") }
    var url by remember { mutableStateOf(initial?.url ?: "") }
    val needed = initial?.headers?.filter { it.required } ?: emptyList()
    val values = remember { mutableStateMapOf<String, String>() }
    var extra by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = A.surface,
        title = { Text(if (initial == null) "Add MCP server" else "Connect ${name.ifBlank { "server" }}", fontFamily = HeadFont) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (initial == null) {
                    Field("Name", name, { name = it }, placeholder = "My server", tag = "mcp-name")
                    Field("Address (Streamable HTTP)", url, { url = it; err = "" }, placeholder = "https://example.com/mcp", mono = true, tag = "mcp-url")
                } else if (initial.description.isNotBlank()) Text(initial.description, color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
                needed.forEach { h ->
                    Field(h.name + if (h.description.startsWith("Bearer ")) " (paste only your token, Aura adds Bearer)" else if (h.description.isNotBlank()) " (${h.description.take(60)})" else "", values[h.name].orEmpty(), { values[h.name] = it; err = "" }, secret = true, mono = true, tag = "mcp-secret-${h.name}")
                }
                Field("Other headers (optional: Name: value per line, or JSON)", extra, { extra = it; err = "" }, singleLine = false, minLines = 2, secret = true, mono = true, tag = "mcp-headers")
                if (err.isNotBlank()) Text(err, color = A.danger, fontSize = 13.sp)
            }
        },
        confirmButton = {
            TextButton({
                val u = url.trim()
                when {
                    !(u.startsWith("https://") || u.startsWith("http://")) -> err = "The address must start with https://"
                    com.aura.agent.net.Llm.headerProblem(extra) != null -> err = com.aura.agent.net.Llm.headerProblem(extra).orEmpty()
                    needed.any { values[it.name].isNullOrBlank() } -> err = "Fill in ${needed.first { values[it.name].isNullOrBlank() }.name}."
                    else -> onSave(McpServer(Ids.id(), name.trim().ifBlank { u.substringAfter("://").substringBefore('/') }, u, parseHeaders(extra) + needed.associate { h -> h.name to values[h.name].orEmpty().trim().let { v -> if (h.description.startsWith("Bearer ") && !v.contains(' ')) "Bearer $v" else v } }))
                }
            }, Modifier.testTag("mcp-save")) { Text("Connect", color = A.accent) }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel", color = A.dim) } },
    )
}

@Composable
fun McpBrowseScreen(vm: MainVM) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("All") }
    var results by remember { mutableStateOf<List<RegistryEntry>>(emptyList()) }
    var next by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var searched by remember { mutableStateOf(false) }
    var pick by remember { mutableStateOf<RegistryEntry?>(null) }
    var note by remember { mutableStateOf("") }
    val servers by vm.extras.mcpServers.collectAsState()

    fun search(more: Boolean = false) {
        busy = true; error = ""
        scope.launch {
            try {
                val page = McpRegistry.searchPage(query, if (more) next else null)
                results = if (more) (results + page.entries).distinctBy { it.name } else page.entries
                next = page.next; searched = true
            } catch (e: McpException) { error = e.message.orEmpty() }
            busy = false
        }
    }
    LaunchedEffect(Unit) { search() }
    fun connect(r: RegistryEntry) {
        if (r.headers.any { it.required }) pick = r else scope.launch {
            val s = McpServer(Ids.id(), r.shownName, r.url)
            note = "Connecting ${s.name}..."
            note = vm.connectMcp(s).fold({ "${s.name} connected with $it tools." }, { "Could not connect ${s.name}: ${it.message}" })
        }
    }
    val featured = McpFeatured.matching(query, category)

    @Composable fun card(r: RegistryEntry, tag: String) {
        val added = servers.any { it.url == r.url }
        CardRow(Modifier.testTag(tag)) {
            ServerLogo(r)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(r.shownName, color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(r.description, color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                val need = r.headers.filter { it.required }
                Text(if (need.isNotEmpty()) "Needs your token: " + need.joinToString { it.name } else "Open, no account needed", color = if (need.isNotEmpty()) A.accent else A.dim, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
            }
            if (added) Text("Added", color = A.dim, fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
            else PillButton("Connect", { connect(r) }, primary = false, modifier = Modifier.testTag("mcp-connect"))
        }
    }

    Column(Modifier.fillMaxSize().background(A.page).statusBarsPadding().navigationBarsPadding().imePadding()) {
        TopBar("Browse MCP servers", { vm.go(Route.Mcp) })
        Column(Modifier.padding(horizontal = 18.dp)) {
            Field("Search", query, { query = it }, placeholder = "github, search, docs, database...", tag = "mcp-search")
            Spacer(Modifier.height(8.dp))
            PillButton("Search", { search() }, primary = false, loading = busy, modifier = Modifier.testTag("mcp-search-go"))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                McpFeatured.CATEGORIES.forEach { c ->
                    val sel = c == category
                    Text(c, color = if (sel) A.onAccent else A.dim, fontSize = 13.sp,
                        modifier = Modifier.testTag("mcp-cat-$c").clip(PillShape).background(if (sel) A.accent else A.bubble).clickable { category = c }.padding(horizontal = 14.dp, vertical = 7.dp))
                }
            }
            if (error.isNotBlank()) Text(error, color = A.danger, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 8.dp))
            if (note.isNotBlank()) Text(note, color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(vertical = 6.dp))
        }
        LazyColumn(Modifier.weight(1f).testTag("mcp-results"), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 40.dp)) {
            if (featured.isNotEmpty()) {
                item { Text("Featured", color = A.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 6.dp)) }
                items(featured, key = { it.name }) { card(it, "mcp-featured") }
                item { Text("Servers that only offer a browser sign-in (Notion, Sentry, Vercel, Supabase, Figma, Canva ...) are not listed: Aura cannot sign in for you yet.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)) }
            }
            if (category == "All") {
                item { Text("From the public MCP registry", color = A.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)) }
                item { Text("Only servers you can reach over the internet are shown.", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp)) }
                items(results.filter { r -> featured.none { it.url == r.url } }, key = { "r:" + it.name }) { card(it, "mcp-result") }
                item {
                    if (searched && results.isEmpty() && !busy && error.isBlank()) Text("No remote server matched. Try other words.", color = A.dim, fontSize = 14.sp)
                    if (next != null) PillButton("Load more", { search(more = true) }, primary = false, loading = busy, modifier = Modifier.padding(top = 8.dp).testTag("mcp-more"))
                }
            }
        }
    }
    pick?.let { r -> McpAddDialog(initial = r, onDismiss = { pick = null }) { s -> pick = null; scope.launch { note = vm.connectMcp(s).fold({ "${s.name} connected with $it tools." }, { "Could not connect ${s.name}: ${it.message}" }) } } }
}

// ------------------------------------------------------------------ phone folders

@Composable
fun FoldersSection(vm: MainVM) {
    val folders by vm.extras.folders.collectAsState()
    var removing by remember { mutableStateOf<LocalFolder?>(null) }
    var msg by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) msg = vm.addFolder(uri) }
    Text("Give Aura a folder on your phone to work in or keep backups in. Pick it with your file manager. Nothing is sent to GitHub unless you ask for it.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 10.dp, start = 2.dp))
    CardRow(Modifier.testTag("workspace-row").clickable { vm.openFolder(com.aura.agent.agent.Workspace.folder) }) {
        AIcon(R.drawable.ic_file, tint = A.accent)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(androidx.compose.ui.res.stringResource(R.string.workspace_title), color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(androidx.compose.ui.res.stringResource(R.string.workspace_hint), color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
        }
        PillButton(androidx.compose.ui.res.stringResource(R.string.workspace_zip), { vm.shareWorkspaceZip() }, primary = false, modifier = Modifier.testTag("workspace-zip"))
    }
    folders.forEach { f ->
        CardRow(Modifier.testTag("folder-row").clickable { vm.openFolder(f) }) {
            AIcon(R.drawable.ic_file, tint = A.accent)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(f.name, color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text((if (f.enabled) "Connected" else "Disconnected") + "  -  tap to look inside", color = A.dim, fontSize = 13.sp)
            }
            AuraSwitch(f.enabled, "folder-switch") { vm.extras.setFolderEnabled(f.id, it) }
            IconButton({ removing = f }, Modifier.testTag("folder-remove")) { AIcon(R.drawable.ic_trash, tint = A.dim, size = 20.dp) }
        }
    }
    if (msg.isNotBlank()) Text(msg, color = A.dim, fontSize = 13.sp, modifier = Modifier.padding(start = 2.dp, bottom = 8.dp))
    PillButton("Add a folder", { picker.launch(null) }, primary = false, modifier = Modifier.testTag("folder-add"))
    removing?.let { f ->
        AlertDialog(
            onDismissRequest = { removing = null }, containerColor = A.surface,
            title = { Text("Remove ${f.name}?", fontFamily = HeadFont) },
            text = { Text("Aura stops using this folder. The files in it are not deleted.", color = A.dim, fontSize = 14.sp) },
            confirmButton = { TextButton({ vm.extras.removeFolder(f.id); removing = null }, Modifier.testTag("folder-remove-confirm")) { Text("Remove", color = A.danger) } },
            dismissButton = { TextButton({ removing = null }) { Text("Cancel", color = A.dim) } },
        )
    }
}

/** Phone folders beside the repository choice: one compact row that opens to connect one, several or none. */
@Composable
fun PickerFolders(vm: MainVM) {
    val folders by vm.extras.folders.collectAsState()
    var open by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) vm.addFolder(uri) }
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("picker-folders")) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { open = !open }.padding(horizontal = 4.dp, vertical = 11.dp).testTag("picker-folders-toggle"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AIcon(R.drawable.ic_file, tint = A.accent, size = 20.dp)
            Spacer(Modifier.width(12.dp))
            Text("Phone folders", color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            val on = folders.count { it.enabled }
            if (folders.isNotEmpty()) Text("$on connected", color = A.dim, fontSize = 13.sp)
            Spacer(Modifier.width(6.dp))
            AIcon(if (open) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right, tint = A.dim, size = 16.dp)
        }
        if (open) {
            Text("Work in folders on your phone with or without a repository. Files stay on the phone unless you ask to upload them.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
            folders.forEach { f ->
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    AIcon(R.drawable.ic_file, tint = A.dim, size = 18.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(f.name, color = A.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    AuraSwitch(f.enabled, "picker-folder-switch") { vm.extras.setFolderEnabled(f.id, it) }
                }
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { picker.launch(null) }.padding(horizontal = 4.dp, vertical = 11.dp).testTag("picker-folder-add"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AIcon(R.drawable.ic_plus, tint = A.accent, size = 20.dp)
                Spacer(Modifier.width(12.dp))
                Text("Add a phone folder", color = A.accent, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

// ------------------------------------------------------------------ hidden API keys

private fun styleText(k: com.aura.agent.data.VaultKey) = when (k.style) {
    "header" -> "header ${k.param.ifBlank { "X-API-Key" }}"
    "basic" -> "basic auth"
    "query" -> "query ?${k.param.ifBlank { "key" }}="
    else -> "bearer token"
}

/** A secure box for API keys. The AI can use a key by name but can never read it. */
@Composable
fun VaultSection(vm: MainVM) {
    val keys by vm.extras.vault.collectAsState()
    var editing by remember { mutableStateOf<com.aura.agent.data.VaultKey?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<com.aura.agent.data.VaultKey?>(null) }
    Text("Keys saved here stay on this phone, encrypted. Aura's AI never sees them: it can only ask the app to send a request that uses a key, and only to the address you lock that key to.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 10.dp, start = 2.dp))
    keys.forEach { k ->
        CardRow(Modifier.testTag("vault-row")) {
            AIcon(R.drawable.ic_key, tint = A.accent)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(k.name, color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (k.baseUrl.isBlank()) "No address yet - the AI or you can set it" else k.baseUrl.removePrefix("https://") + "  -  " + styleText(k), color = if (k.baseUrl.isBlank()) A.accent else A.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Key hidden", color = A.dim, fontSize = 12.sp)
            }
            IconButton({ editing = k }, Modifier.testTag("vault-edit")) { AIcon(R.drawable.ic_edit, tint = A.dim, size = 20.dp) }
            IconButton({ deleting = k }, Modifier.testTag("vault-delete")) { AIcon(R.drawable.ic_trash, tint = A.dim, size = 20.dp) }
        }
    }
    PillButton("Add an API key", { adding = true }, primary = false, modifier = Modifier.testTag("vault-add"))
    if (adding) VaultDialog(null, keys.map { it.name }, { adding = false }) { vm.extras.upsertVault(it); adding = false }
    editing?.let { e -> VaultDialog(e, keys.filter { it.id != e.id }.map { it.name }, { editing = null }) { vm.extras.upsertVault(it); editing = null } }
    deleting?.let { d ->
        AlertDialog(
            onDismissRequest = { deleting = null }, containerColor = A.surface,
            title = { Text("Delete ${d.name}?", fontFamily = HeadFont) },
            text = { Text("The key is erased from this phone. Aura can no longer use it.", color = A.dim, fontSize = 14.sp) },
            confirmButton = { TextButton({ vm.extras.removeVault(d.id); deleting = null }, Modifier.testTag("vault-delete-confirm")) { Text("Delete", color = A.danger) } },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel", color = A.dim) } },
        )
    }
}

@Composable
private fun VaultDialog(existing: com.aura.agent.data.VaultKey?, taken: List<String>, onDismiss: () -> Unit, onSave: (com.aura.agent.data.VaultKey) -> Unit) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var url by remember { mutableStateOf(existing?.baseUrl ?: "https://") }
    var key by remember { mutableStateOf("") }
    var style by remember { mutableStateOf(existing?.style ?: "bearer") }
    var param by remember { mutableStateOf(existing?.param ?: "") }
    var err by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = A.surface,
        title = { Text(if (existing == null) "Add an API key" else "Edit ${existing.name}", fontFamily = HeadFont) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Field("Name (what Aura calls it)", name, { name = it; err = "" }, placeholder = "vercel", tag = "vault-name")
                Field("Address it may be sent to", url, { url = it; err = "" }, placeholder = "https://api.example.com", mono = true, tag = "vault-url")
                Field(if (existing == null) "Key" else "Key (leave empty to keep the saved one)", key, { key = it; err = "" }, secret = true, mono = true, tag = "vault-key")
                Column {
                    Text("How the key is sent", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp, start = 2.dp))
                    Segmented(listOf("bearer" to "Bearer", "header" to "Header", "basic" to "Basic", "query" to "Query"), style) { style = it }
                }
                if (style == "header" || style == "query") Field(if (style == "header") "Header name" else "Parameter name", param, { param = it }, placeholder = if (style == "header") "X-API-Key" else "key", mono = true, tag = "vault-param")
                if (style == "basic") Text("For basic auth enter the key as username:password.", color = A.dim, fontSize = 12.sp)
                if (err.isNotBlank()) Text(err, color = A.danger, fontSize = 13.sp)
            }
        },
        confirmButton = {
            TextButton({
                val n = vmName(name)
                val u = url.trim().trimEnd('/')
                when {
                    n.isBlank() -> err = "Give the key a short name."
                    n in taken -> err = "A key named $n already exists."
                    !(u.startsWith("https://") || u.startsWith("http://")) || u.substringAfter("://").isBlank() -> err = "The address must start with https://"
                    existing == null && key.isBlank() -> err = "Paste the key."
                    else -> onSave(com.aura.agent.data.VaultKey(existing?.id ?: Ids.id(), n, u, key.trim(), style, param.trim()))
                }
            }, Modifier.testTag("vault-save")) { Text("Save", color = A.accent) }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel", color = A.dim) } },
    )
}

private fun vmName(raw: String) = raw.trim().lowercase().replace(Regex("[^a-z0-9_-]+"), "-").trim('-').take(32)

// ------------------------------------------------------------------ GitHub push consent

@Composable
fun PushConsentSection(vm: MainVM) {
    val on by vm.extras.askBeforePush.collectAsState()
    CardRow {
        Column(Modifier.weight(1f)) {
            Text("Ask before pushing to GitHub", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text("Aura asks first: push to GitHub, or keep the files on your phone. Nothing is pushed without your yes.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
        }
        AuraSwitch(on, "ask-push") { vm.extras.setAskBeforePush(it) }
    }
}

/** A slim "Context 12k / 128k" gauge for the chat header. */
@Composable
fun ContextGauge(used: Int, limit: Int, estimated: Boolean = false, modifier: Modifier = Modifier) {
    val level = com.aura.agent.agent.ContextMeter.level(used, limit)
    val color = when (level) { 2 -> A.danger; 1 -> androidx.compose.ui.graphics.Color(0xFFC98A2B); else -> A.accent }
    val fraction = if (limit <= 0) 0f else (used.toFloat() / limit).coerceIn(0f, 1f)
    Row(modifier.testTag("context-meter"), verticalAlignment = Alignment.CenterVertically) {
        Text(
            androidx.compose.ui.res.stringResource(R.string.context_label, (if (estimated) "≈" else "") + com.aura.agent.agent.ContextMeter.format(used), com.aura.agent.agent.ContextMeter.format(limit)),
            color = if (level == 0) A.dim else color, fontSize = 11.sp, maxLines = 1,
        )
        Spacer(Modifier.width(8.dp))
        Box(Modifier.width(56.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(A.border)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(color))
        }
    }
}

/** The phone folders of this chat in a sheet, opened from the chat's three-dots menu. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun FoldersSheet(vm: MainVM, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = A.bg, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()).testTag("folders-sheet")) {
            Text(androidx.compose.ui.res.stringResource(R.string.phone_folders), color = A.text, fontFamily = HeadFont, fontSize = 24.sp, modifier = Modifier.padding(vertical = 6.dp))
            FoldersSection(vm)
        }
    }
}

/** The secure key box the AI can open. The user types the key; the AI never receives it. */
@Composable
fun SecretKeyDialog(ask: com.aura.agent.agent.SecretAsk, onSave: (com.aura.agent.agent.SecretReply) -> Unit, onCancel: () -> Unit) {
    var url by remember(ask) { mutableStateOf(ask.baseUrl) }
    var key by remember(ask) { mutableStateOf("") }
    var err by remember(ask) { mutableStateOf("") }
    val host = remember(url) { url.trim().removePrefix("https://").removePrefix("http://").substringBefore('/').ifBlank { "this address" } }
    AlertDialog(
        onDismissRequest = {}, containerColor = A.surface,
        title = { Text("Secure key box", fontFamily = HeadFont) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("secret-dialog"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Aura needs the key \"${ask.name}\"." + if (ask.reason.isNotBlank()) " ${ask.reason}" else "", color = A.text, fontSize = 14.sp, lineHeight = 20.sp)
                Field("Address this key is for", url, { url = it; err = "" }, mono = true, tag = "secret-url")
                Field("Key", key, { key = it; err = "" }, secret = true, mono = true, tag = "secret-key")
                Text("The AI cannot see this key. It is stored encrypted on this phone and is only ever sent to $host. It is never pushed to GitHub.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
                if (err.isNotBlank()) Text(err, color = A.danger, fontSize = 13.sp)
            }
        },
        confirmButton = {
            TextButton({
                val u = url.trim().trimEnd('/')
                when {
                    key.isBlank() -> err = "Paste the key."
                    !(u.startsWith("https://") || u.startsWith("http://")) || u.substringAfter("://").isBlank() -> err = "The address must start with https://"
                    else -> onSave(com.aura.agent.agent.SecretReply(ask.name, u, key.trim(), ask.style, ask.param))
                }
            }, Modifier.testTag("secret-save")) { Text("Save key", color = A.accent) }
        },
        dismissButton = { TextButton(onCancel, Modifier.testTag("secret-cancel")) { Text("Not now", color = A.dim) } },
    )
}

/** All / Free / Paid chips for choosing which models to show. */
@Composable
fun PriceFilterRow(selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("all" to R.string.price_all, "free" to R.string.price_free, "paid" to R.string.price_paid).forEach { (k, label) ->
            val on = selected == k
            Text(
                androidx.compose.ui.res.stringResource(label), color = if (on) A.onAccent else A.text, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(androidx.compose.foundation.shape.CircleShape).background(if (on) A.accent else A.surface).border(1.dp, if (on) A.accent else A.border, androidx.compose.foundation.shape.CircleShape)
                    .clickable { onSelect(k) }.padding(horizontal = 16.dp, vertical = 8.dp).testTag("price-$k"),
            )
        }
    }
}

/** A small "Free" tag next to a model name. */
@Composable
fun FreeBadge() {
    Text(androidx.compose.ui.res.stringResource(R.string.price_free), color = A.accent, fontSize = 11.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(A.accent.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 2.dp).testTag("free-badge"))
}

/** Settings for the microphone: who listens, which language, listening through pauses, and tidying the words with a model. */
@Composable
fun DictationSection(vm: MainVM) {
    val enhance by vm.extras.dictationEnhance.collectAsState()
    val which by vm.extras.dictationModel.collectAsState()
    val engine by vm.extras.dictationEngine.collectAsState()
    val lang by vm.extras.dictationLang.collectAsState()
    val continuous by vm.extras.dictationContinuous.collectAsState()
    val symbols by vm.extras.dictationSymbols.collectAsState()
    val appLang by vm.extras.language.collectAsState()
    @Composable fun Chip(label: String, on: Boolean, tag: String, onClick: () -> Unit) {
        Text(label, color = if (on) A.onAccent else A.text, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.clip(androidx.compose.foundation.shape.CircleShape).background(if (on) A.accent else A.surface).border(1.dp, if (on) A.accent else A.border, androidx.compose.foundation.shape.CircleShape)
                .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp).testTag(tag))
    }
    Text("Tap the mic in the message box and speak. The words appear in the box while you speak, and pauses do not stop it. Nothing is sent until you tap Send; tap the mic again to stop listening. No beep: Aura keeps the system sounds quiet while you speak. Only the words are ever sent to a model, never your voice.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 10.dp, start = 2.dp))
    Text("Who listens", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(start = 2.dp, bottom = 4.dp))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Aura Speech-to-Text (online)", engine == "online", "dictation-engine-online") { vm.extras.setDictationEngine("online") }
        Chip("On this phone (offline)", engine == "device", "dictation-engine-device") { vm.extras.setDictationEngine("device") }
    }
    Text(
        if (engine == "online") "Aura Speech-to-Text, online: the most accurate, free, no key. Your voice is turned into words by the phone's online speech service; without internet the phone's offline model is used."
        else "Aura Speech-to-Text with the phone's offline model first: your voice stays on the phone, and it works without internet once the language pack is downloaded (in phone Settings, search for \"offline speech recognition\"). Less accurate.",
        color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(start = 2.dp, bottom = 10.dp).testTag("dictation-engine-note"),
    )
    Text("Language you speak", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(start = 2.dp, bottom = 4.dp))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val autoHindi = remember(appLang) { vm.dictation.autoLanguage() == "hi-IN" }
        Chip("Auto: " + (if (autoHindi) "Hindi + English" else "English (India)"), lang == "auto", "dictation-lang-auto") { vm.extras.setDictationLang("auto") }
        com.aura.agent.agent.SpeechLanguages.ALL.forEach { (code, label) -> Chip(label, lang == code, "dictation-lang-$code") { vm.extras.setDictationLang(code) } }
    }
    if (vm.dictation.hindiOrEnglish()) Text("Hindi is written in pure Hindi (Devanagari) letters, English words in it too. What you say in English is written in English letters, even when the speech service heard it in Hindi letters.",
        color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(start = 2.dp, top = 0.dp, bottom = 10.dp).testTag("dictation-script-note"))
    CardRow {
        Column(Modifier.weight(1f)) {
            Text("Keep listening through pauses", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text("Speak as long as you like, with pauses: it keeps listening until you tap the mic or Send (or a minute of silence). Off: it stops at your first pause. It never sends on its own.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
        }
        AuraSwitch(continuous, "dictation-continuous") { vm.extras.setDictationContinuous(it) }
    }
    CardRow {
        Column(Modifier.weight(1f)) {
            Text("Type symbols by name", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text("Say a symbol's name and the symbol is typed, in English or Hindi: plus +, minus -, equals =, comma , full stop . question mark ? at the rate @, dot . slash / underscore _ hash #, dollar \$, double quote \", colon :, open and close bracket ( ), new line, and more. Off: the names stay words.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
        }
        AuraSwitch(symbols, "dictation-symbols") { vm.extras.setDictationSymbols(it) }
    }
    CardRow {
        Column(Modifier.weight(1f)) {
            Text("Tidy what I say (enhance)", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text("Adds punctuation, removes umm and repeated words, fixes misheard words, keeps your language. It happens after the words are in the box, so you never wait; you can always show the original.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
        }
        AuraSwitch(enhance, "dictation-enhance") { vm.extras.setDictationEnhance(it) }
    }
    if (enhance) {
        Text("Which model tidies it", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(start = 2.dp, bottom = 4.dp))
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("free" to "A free model (if connected)", "active" to "My chosen model").forEach { (k, label) -> Chip(label, which == k, "dictation-model-$k") { vm.extras.setDictationModel(k) } }
        }
        Text("Connect a free provider (Settings > Free providers) so cleaning up your speech costs nothing.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(start = 2.dp))
    }
}

/** Look inside a phone folder (or the built-in workspace): folders, files, and a tap opens the viewer. */
@Composable
fun FolderBrowserScreen(vm: MainVM) {
    val folder by vm.browseFolder.collectAsState()
    val path by vm.browsePath.collectAsState()
    val entries by vm.browseEntries.collectAsState()
    val error by vm.browseError.collectAsState()
    Column(Modifier.fillMaxSize().background(A.page).statusBarsPadding().navigationBarsPadding()) {
        TopBar((folder?.name ?: "Folder") + if (path.isNotBlank()) " / " + path.substringAfterLast('/') else "", { if (!vm.browseUp()) vm.go(Route.Settings) }) {
            IconBtn(R.drawable.ic_refresh, { vm.loadBrowse() }, tint = A.dim, modifier = Modifier.testTag("browse-refresh"))
        }
        if (path.isNotBlank()) Text("/$path", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(start = 20.dp, bottom = 6.dp).testTag("browse-path"))
        if (error.isNotBlank()) Text(error, color = A.danger, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).testTag("browse-error"))
        val list = entries
        when {
            list == null -> Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { PixelTiger(height = 36.dp) }
            list.isEmpty() && error.isBlank() -> Text("This folder is empty.", color = A.dim, fontSize = 15.sp, modifier = Modifier.padding(24.dp).testTag("browse-empty"))
            else -> LazyColumn(Modifier.weight(1f).testTag("browse-list"), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 40.dp)) {
                items(list, key = { (if (it.isDir) "d/" else "f/") + it.name }) { e ->
                    CardRow(Modifier.testTag("browse-entry").clickable { if (e.isDir) vm.browseInto(e.name) else vm.openBrowseFile(e.name) }) {
                        AIcon(if (e.isDir) R.drawable.ic_branch else R.drawable.ic_file, tint = if (e.isDir) A.accent else A.dim)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(e.name, color = A.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (e.isDir) "Folder" else com.aura.agent.data.Attachments.human(e.size), color = A.dim, fontSize = 12.sp)
                        }
                        AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 18.dp)
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ cloud services (each user's own addresses)

/**
 * Three optional addresses, all empty by default and filled only by the user: a Cloud Agent Gateway (answers are made in the cloud, even when the
 * phone goes offline), a web search service and a browser MCP server. With a gateway address, chat messages go to the gateway together with the
 * other two; without it, Aura asks the provider directly and uses the search address for web search.
 */
@Composable
fun CloudServicesSection(vm: MainVM) {
    val savedGw by vm.extras.gatewayUrl.collectAsState()
    val savedSearch by vm.extras.searchUrl.collectAsState()
    val savedHeaders by vm.extras.searchHeaders.collectAsState()
    val savedMcp by vm.extras.cloudMcpUrl.collectAsState()
    val savedSandbox by vm.extras.sandboxUrl.collectAsState()
    val savedSandboxUser by vm.extras.sandboxUser.collectAsState()
    val savedSandboxPass by vm.extras.sandboxPass.collectAsState()
    var gw by remember(savedGw) { mutableStateOf(savedGw) }
    var search by remember(savedSearch) { mutableStateOf(savedSearch) }
    var headers by remember(savedHeaders) { mutableStateOf(savedHeaders) }
    var mcp by remember(savedMcp) { mutableStateOf(savedMcp) }
    var sandbox by remember(savedSandbox) { mutableStateOf(savedSandbox) }
    var sandboxUser by remember(savedSandboxUser) { mutableStateOf(savedSandboxUser) }
    var sandboxPass by remember(savedSandboxPass) { mutableStateOf(savedSandboxPass) }
    val savedSandboxName by vm.extras.sandboxName.collectAsState()
    var sandboxName by remember(savedSandboxName) { mutableStateOf(savedSandboxName) }
    val moreSandboxes by vm.extras.extraSandboxes.collectAsState()
    val viaTerminal by vm.extras.viaTerminal.collectAsState()
    val windowMode by vm.extras.windowMode.collectAsState()
    var note by remember { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Text("Optional, and empty until you fill them: every address is your own. With a Cloud Agent Gateway address your messages are answered in the cloud: it keeps working if your hotspot drops or the app is closed, and the answer is saved in the chat when you are online again. Leave it empty and Aura asks the provider directly from the phone.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 8.dp, start = 2.dp))
    Text("Only use servers you trust: the gateway receives your messages and your provider key for the task (it forgets the key when the task ends). The gateway runs the whole task itself, with web search and page reading, and continues long answers on its own. Your own Aura sandbox works as a gateway too: enter its address (the sandbox login below is used), and Aura installs the gateway there by itself. Another login can be put in the address: https://user:pass@host. Aura's phone tools (GitHub, files, codespace) are not used in this mode.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(bottom = 10.dp, start = 2.dp))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Field("Cloud Agent Gateway URL", gw, { gw = it; note = "" }, placeholder = "https://your-gateway-name.workers.dev", mono = true, tag = "gateway-url")
        Field("Cloud Web Search URL", search, { search = it; note = "" }, placeholder = "https://your-search-api.workers.dev", mono = true, tag = "search-url")
        Field("Header for the search address, if it needs one (optional)", headers, { headers = it; note = "" }, placeholder = "Authorization: Bearer ...", secret = true, mono = true, tag = "search-headers")
        Field("Cloud Browser MCP URL", mcp, { mcp = it; note = "" }, placeholder = "https://your-browser-mcp.workers.dev/sse", mono = true, tag = "mcp-url")
        Text("The browser server is used by the gateway and by Aura on this phone too: its tools appear in Settings > MCP as \"Cloud browser\", where you can switch it off.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
        Text("The search service must answer JSON with a list of results (title, url, snippet). Use {q} where the words go, or leave it out and q= is added.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
        // with more than one sandbox, the first gets a name too, so the question "which sandbox?" can tell them apart
        if (moreSandboxes.isNotEmpty()) Field("Name of this sandbox (optional)", sandboxName, { sandboxName = it; note = "" }, placeholder = "Sandbox 1", tag = "sandbox-name")
        Field("Your sandbox (tunnel URL)", sandbox, { sandbox = it; note = "" }, placeholder = "https://your-tunnel.example.com", mono = true, tag = "sandbox-url")
        Field("Sandbox username (optional)", sandboxUser, { sandboxUser = it; note = "" }, placeholder = "username", mono = true, tag = "sandbox-user")
        Field("Sandbox password (optional)", sandboxPass, { sandboxPass = it; note = "" }, placeholder = "password", secret = true, mono = true, tag = "sandbox-pass")
        Text("Any sandbox address works, in any form (with or without https://, with user:pass@ in it, or a link copied from the browser): Aura's own server behind a tunnel (ngrok, cloudflared, localtunnel, pinggy and others), or a web terminal the host gives you (ttyd as on Daytona, GoTTY, or a Jupyter link with its token). For a web terminal Aura types in its own server by itself and works through it; it needs python3 there and a terminal that can be typed into.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
        Text("If you have your own server or VPS: run app/src/main/assets/cloud/exec_server.py on it, open a tunnel with ngrok or cloudflared, and enter the https address here. No GitHub Codespace is needed then; the cloud_* tools use this sandbox directly. If the tunnel has a login (for example ngrok --basic-auth user:pass), enter the same username and password here (the username is case-sensitive); nobody who guesses the tunnel address can then use it. Both are stored encrypted on this phone. Left empty, Aura uses a GitHub Codespace as before.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
        // more machines: each chat works on one of them, and with more than one Aura asks which (or takes a free one)
        MoreSandboxes(vm)
        CardRow {
            Column(Modifier.weight(1f)) {
                Text("AI calls through the terminal (Pull APIs on terminal)", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Text("On: the AI provider is called by your sandbox or codespace terminal (curl), not by the phone. If the phone network or hotspot drops, the work keeps going, and the temporary files and job are deleted as soon as the answer is read. It stays on until you turn it off. If no sandbox or codespace can be reached, the phone calls the provider directly.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
            }
            AuraSwitch(viaTerminal, "via-terminal") { vm.extras.setViaTerminal(it) }
        }
        CardRow {
            Column(Modifier.weight(1f)) {
                Text("Run tasks on the sandbox", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Text("On (recommended): with a sandbox connected, the whole task (AI and commands) runs on your sandbox and the phone only shows it. If the phone loses signal, the sandbox keeps working and everything shows once the signal returns. If the sandbox does not answer, the task waits and Aura keeps reconnecting: the work starts or goes on there as soon as it answers, and it never moves to the phone. Works with providers that speak the standard chat, Google or Messages format. Off: the AI runs on the phone and only commands run on the sandbox.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
            }
            AuraSwitch(windowMode, "window-mode") { vm.extras.setWindowMode(it) }
        }
        val useKeys by vm.extras.sandboxKeys.collectAsState()
        val vaultKeys by vm.extras.vault.collectAsState()
        val ghToken by vm.store.githubToken.collectAsState()
        val vercel by vm.store.vercelToken.collectAsState()
        val provs by vm.store.providers.collectAsState()
        val keyNames = remember(useKeys, vaultKeys, ghToken, vercel, provs) { vm.sandboxKeyNames() }
        CardRow {
            Column(Modifier.weight(1f)) {
                Text("Use my keys on the sandbox", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Text("On: your GitHub token, Vercel token, API keys and AI provider keys are set as environment variables for every command on your sandbox, so git push, gh, vercel and API calls work there. The AI only sees the names (like \$GITHUB_TOKEN), never the values, and they are hidden from every output. Keys set on the sandbox itself (in ~/.bashrc, ~/.profile, ~/.env or the host's settings) are used too.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
                if (useKeys) Text(
                    if (keyNames.isEmpty()) "No keys in the app yet." else "Set on the sandbox: " + keyNames.joinToString(", ") { "\$$it" },
                    color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 4.dp).testTag("sandbox-key-names"),
                )
            }
            AuraSwitch(useKeys, "sandbox-keys") { vm.extras.setSandboxKeys(it) }
        }
        var updating by remember { mutableStateOf(false) }
        if (savedSandbox.isNotBlank() || moreSandboxes.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton(if (updating) "Updating..." else "Update the sandbox server", {
                if (!updating) { updating = true; note = ""
                    vm.updateSandboxServer { msg -> updating = false; bad = msg.startsWith("Not") || msg.startsWith("Could not") || msg.startsWith("Your sandbox did not") || msg.contains(": Not updated") || msg.contains(": Your sandbox did not"); note = msg }
                }
            }, primary = false, modifier = Modifier.testTag("sandbox-update"))
            Text("Puts the newest Aura server on your sandbox now (it waits while a task runs there).", color = A.dim, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f))
        }
        if (note.isNotBlank()) Text(note, color = if (bad) A.danger else A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.testTag("cloud-note"))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton(if (busy) "Testing..." else "Test search", {
                val u = search.trim()
                val problem = com.aura.agent.net.Llm.headerProblem(headers)
                when {
                    u.isBlank() -> { bad = true; note = "Type the search address first." }
                    !(u.startsWith("https://") || u.startsWith("http://")) -> { bad = true; note = "The search address must start with https://" }
                    problem != null -> { bad = true; note = problem }
                    else -> { busy = true; note = ""
                        scope.launch {
                            val r = runCatching { com.aura.agent.net.Web.customSearch(com.aura.agent.net.CustomSearch(u, com.aura.agent.net.Llm.parseHeaders(headers)), "test", 3) }
                            busy = false
                            r.onSuccess { bad = false; note = "Search works: ${it.size} result(s), for example \"${it.first().title.take(60)}\"." }
                                .onFailure { bad = true; note = (it.message ?: "It did not answer").replaceFirstChar { c -> c.uppercase() } }
                        }
                    }
                }
            }, primary = false, modifier = Modifier.testTag("search-test"))
            PillButton("Save", {
                val headerProblem = com.aura.agent.net.Llm.headerProblem(headers)
                val problem = com.aura.agent.net.Gateway.problem(gw)
                    ?: com.aura.agent.net.Gateway.problem(mcp)?.replace("gateway address", "browser MCP address")
                    ?: search.trim().takeIf { it.isNotBlank() && !(it.startsWith("https://") || it.startsWith("http://")) }?.let { "The search address must start with https://" }
                    ?: com.aura.agent.net.SandboxAddress.problem(sandbox)
                    ?: headerProblem
                if (problem != null) { bad = true; note = problem }
                else {
                    vm.extras.setGatewayUrl(gw); vm.extras.setSearch(search, headers); vm.extras.setCloudMcpUrl(mcp); vm.extras.setSandboxUrl(com.aura.agent.net.SandboxAddress.tidy(sandbox)); vm.extras.setSandboxAuth(sandboxUser, sandboxPass); vm.extras.setSandboxName(sandboxName)
                    bad = false
                    note = if (gw.isBlank()) "Saved. Messages go to the provider directly." else "Saved. New messages now go through your gateway."
                }
            }, modifier = Modifier.testTag("cloud-save"))
        }
    }
}

// ------------------------------------------------------------------ YouTube

@Composable
fun BrowserSection(vm: MainVM) {
    val on by vm.extras.lightBrowser.collectAsState()
    CardRow {
        Column(Modifier.weight(1f)) {
            Text("Light browser (Obscura)", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text("Your sandbox reads web pages with a small browser that needs much less memory than Chromium, also pages built by JavaScript. It is downloaded there once (about 70 MB). " +
                "Chromium is still used for uploads, video, games and exact looks, and whenever the light one cannot open a site.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
        }
        AuraSwitch(on, "light-browser") { vm.extras.setLightBrowser(it) }
    }
}

@Composable
fun SkillLibrarySection(vm: MainVM) {
    val on by vm.extras.skillLibrary.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val count = remember { com.aura.agent.data.SkillLibrary.entries(ctx).size }
    CardRow {
        Column(Modifier.weight(1f)) {
            Text("Find skills by itself", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text("$count public skills for design, web, apps, games, 3D, video, slides, documents, code and more. The AI looks for the one that fits your task and works by it, you do not need to ask. " +
                "A skill is fetched from its own GitHub repository when it is picked, and only the exact listed version is accepted.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
        }
        AuraSwitch(on, "skill-library") { vm.extras.setSkillLibrary(it) }
    }
    val web by vm.extras.skillOnline.collectAsState()
    if (on) CardRow {
        Column(Modifier.weight(1f)) {
            Text("Search the online catalogue too", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text("Many more public skills, found live. Only a few search words go to ${com.aura.agent.data.SkillLibrary.catalog.removePrefix("https://")}. These skills are written by other people and nobody has checked them, so the AI prefers the library above.",
                color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
        }
        AuraSwitch(web, "skill-online") { vm.extras.setSkillOnline(it) }
    }
}

/** Reading YouTube links: on or off, an optional Data API key, and a test with any link. */
@Composable
fun YouTubeSection(vm: MainVM) {
    val auto by vm.extras.youtubeAuto.collectAsState()
    val key by vm.extras.youtubeKey.collectAsState()
    val gw by vm.extras.gatewayUrl.collectAsState()
    val sandbox by vm.extras.sandboxUrl.collectAsState()
    var input by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    Text("When a message has a YouTube link, Aura reads the video before the AI answers: its title, channel and everything said in it (from the captions). The AI then answers knowing the video, and you can open the step to see what was read.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 10.dp, start = 2.dp))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CardRow {
            Column(Modifier.weight(1f)) {
                Text("Read YouTube links automatically", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Text("Off: the AI can still read a video when it decides to (the youtube_info tool).", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
            }
            AuraSwitch(auto, "youtube-auto") { vm.extras.setYoutubeAuto(it) }
        }
        CardRow {
            val watch by vm.extras.youtubeWatch.collectAsState()
            vm.store.providers.collectAsState().value; vm.store.voiceKeyOwn.collectAsState().value
            Column(Modifier.weight(1f)) {
                Text("Watch the picture too", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Text((if (vm.store.voiceKey().isBlank()) "Needs a Google AI key (free at aistudio.google.com): add Google AI as a provider. " else "Your Google AI key is ready. ") +
                    "Google AI opens the public video and notes scenes, actions and text on the screen, so any model can answer about them. Google gets the link and your question. It can take up to a minute; of long videos the first ${com.aura.agent.net.VideoWatch.MAX_SECONDS / 60} minutes are watched.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
            }
            AuraSwitch(watch, "youtube-watch") { vm.extras.setYoutubeWatch(it) }
        }
        if (key.isNotBlank()) CardRow {
            AIcon(R.drawable.ic_check, tint = A.ok, size = 18.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("YouTube API key saved", color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text("Title, channel, length and date come from the YouTube API.", color = A.dim, fontSize = 12.sp, lineHeight = 16.sp)
            }
            PillButton("Remove", { vm.extras.setYoutubeKey(""); note = "Key removed. Aura reads videos without it." ; bad = false }, primary = false, danger = true, modifier = Modifier.testTag("youtube-key-remove"))
        } else {
            Field("YouTube Data API key (optional)", input, { input = it; note = "" }, placeholder = "AIza...", secret = true, mono = true, tag = "youtube-key")
            PillButton("Save and check", {
                busy = "key"; note = ""
                scope.launch { vm.saveYoutubeKey(input).onSuccess { input = ""; bad = false; note = it }.onFailure { bad = true; note = it.message ?: "YouTube refused the key." }; busy = "" }
            }, enabled = input.isNotBlank(), loading = busy == "key", modifier = Modifier.testTag("youtube-key-save"))
        }
        Text(
            "No key needed: without one Aura asks YouTube's public pages from the phone. " +
                (if (gw.isNotBlank() || sandbox.isNotBlank()) "When the phone cannot reach YouTube, your ${if (gw.isNotBlank()) "Cloud Agent Gateway" else "sandbox"} reads the video instead (backup). " else "Add a Cloud Agent Gateway or sandbox in Cloud services and it becomes the backup when the phone cannot reach YouTube. ") +
                "The transcript always comes from the video's captions (YouTube's API does not hand out other people's captions with a key), so a video without captions has no transcript. The key is stored only on this phone, encrypted. Get one at console.cloud.google.com (YouTube Data API v3).",
            color = A.dim, fontSize = 12.sp, lineHeight = 17.sp,
        )
        Field("Test with a link", link, { link = it; note = "" }, placeholder = "https://youtu.be/...", mono = true, tag = "youtube-test-link")
        PillButton("Test", {
            busy = "test"; note = ""
            scope.launch {
                val r = vm.testYoutube(link)
                bad = r.startsWith("ERROR")
                note = if (bad) r.removePrefix("ERROR:").trim() else r.lineSequence().take(3).joinToString("\n") + "\n" +
                    (r.lineSequence().firstOrNull { it.startsWith("Transcript (") }?.let { "Transcript: " + it.removePrefix("Transcript (").substringBeforeLast("):") } ?: "No transcript for this video.") +
                    (if (com.aura.agent.net.YouTube.SEEN in r) "\nWatched: yes, picture and sound." else "\n" + r.lineSequence().last())
                busy = ""
            }
        }, primary = false, enabled = link.isNotBlank(), loading = busy == "test", modifier = Modifier.testTag("youtube-test"))
        if (note.isNotBlank()) Text(note, color = if (bad) A.danger else A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.testTag("youtube-note"))
    }
}

// ------------------------------------------------------------------ image generators

/** Where logos and pictures come from: Pollinations (free, no key) or an endpoint the user added. */
@Composable
fun ImageGeneratorsSection(vm: MainVM) {
    val eps by vm.extras.imageEndpoints.collectAsState()
    val active by vm.extras.imageActive.collectAsState()
    val providers by vm.store.providers.collectAsState()
    var editing by remember { mutableStateOf<com.aura.agent.data.ImageEndpoint?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<com.aura.agent.data.ImageEndpoint?>(null) }
    Text("When Aura makes a logo, icon or picture it uses the generator marked here. Pollinations is free and needs no key. You can add your own (an image model of your provider or any address that speaks /images/generations).", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 10.dp, start = 2.dp))
    CardRow(Modifier.testTag("image-row-pollinations").clickable { vm.extras.setImageActive(com.aura.agent.data.Extras.POLLINATIONS) }) {
        RadioButton(active == com.aura.agent.data.Extras.POLLINATIONS, { vm.extras.setImageActive(com.aura.agent.data.Extras.POLLINATIONS) }, colors = RadioButtonDefaults.colors(selectedColor = A.accent, unselectedColor = A.dim))
        Column(Modifier.weight(1f)) {
            Text("Pollinations", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text("Free, no key. The default.", color = A.dim, fontSize = 12.sp)
        }
    }
    eps.forEach { e ->
        CardRow(Modifier.testTag("image-row").clickable { vm.extras.setImageActive(e.id) }) {
            RadioButton(active == e.id, { vm.extras.setImageActive(e.id) }, colors = RadioButtonDefaults.colors(selectedColor = A.accent, unselectedColor = A.dim))
            Column(Modifier.weight(1f)) {
                Text(e.name, color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(e.baseUrl.removePrefix("https://") + if (e.model.isNotBlank()) "  -  ${e.model}" else "", color = A.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (e.key.isBlank()) "No key" else "Key hidden", color = A.dim, fontSize = 12.sp)
            }
            IconButton({ editing = e }, Modifier.testTag("image-edit")) { AIcon(R.drawable.ic_edit, tint = A.dim, size = 20.dp) }
            IconButton({ deleting = e }, Modifier.testTag("image-delete")) { AIcon(R.drawable.ic_trash, tint = A.dim, size = 20.dp) }
        }
    }
    // image models that a connected provider lists next to its text models: one tap makes them an image generator
    val offers = providers.flatMap { p -> p.models.filter { m -> (p.blocked[m] ?: com.aura.agent.net.ModelGuard.heuristic(m))?.contains("Image", true) == true && p.blocked[m]?.contains("WebSocket") != true }.map { p to it } }
        .filter { (p, m) -> eps.none { it.baseUrl == p.baseUrl && it.model == m } }.take(6)
    offers.forEach { (p, m) ->
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(12.dp)).clickable {
            val id = com.aura.agent.data.Ids.id()
            vm.extras.upsertImage(com.aura.agent.data.ImageEndpoint(id, "${p.name}: $m", p.baseUrl, p.apiKey, m)); vm.extras.setImageActive(id)
        }.padding(horizontal = 6.dp, vertical = 8.dp).testTag("image-offer"), verticalAlignment = Alignment.CenterVertically) {
            AIcon(R.drawable.ic_image, tint = A.accent, size = 20.dp); Spacer(Modifier.width(10.dp))
            Text("Use $m from ${p.name} as the image generator", color = A.accent, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
    PillButton("Add an image generator", { adding = true }, primary = false, modifier = Modifier.testTag("image-add"))
    if (adding) ImageDialog(null, { adding = false }) { vm.extras.upsertImage(it); vm.extras.setImageActive(it.id); adding = false }
    editing?.let { e -> ImageDialog(e, { editing = null }) { vm.extras.upsertImage(it); editing = null } }
    deleting?.let { d ->
        AlertDialog(
            onDismissRequest = { deleting = null }, containerColor = A.surface,
            title = { Text("Remove ${d.name}?", fontFamily = HeadFont) },
            text = { Text("Pictures go back to Pollinations. The key is erased from this phone.", color = A.dim, fontSize = 14.sp) },
            confirmButton = { TextButton({ vm.extras.removeImage(d.id); deleting = null }, Modifier.testTag("image-delete-confirm")) { Text("Remove", color = A.danger) } },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel", color = A.dim) } },
        )
    }
}

@Composable
private fun ImageDialog(existing: com.aura.agent.data.ImageEndpoint?, onDismiss: () -> Unit, onSave: (com.aura.agent.data.ImageEndpoint) -> Unit) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var url by remember { mutableStateOf(existing?.baseUrl ?: "https://") }
    var key by remember { mutableStateOf("") }
    var model by remember { mutableStateOf(existing?.model ?: "") }
    var err by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = A.surface,
        title = { Text(if (existing == null) "Add an image generator" else "Edit ${existing.name}", fontFamily = HeadFont) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Field("Name", name, { name = it; err = "" }, placeholder = "My image maker", tag = "image-name")
                Field("Address (up to /v1, without /images/generations)", url, { url = it; err = "" }, placeholder = "https://api.openai.com/v1", mono = true, tag = "image-url")
                Field(if (existing == null) "Key (if it needs one)" else "Key (leave empty to keep the saved one)", key, { key = it }, secret = true, mono = true, tag = "image-key")
                Field("Model", model, { model = it }, placeholder = "gpt-image-1, dall-e-3 or imagen-3.0-generate-002", mono = true, tag = "image-model")
                Text("Google AI: use https://generativelanguage.googleapis.com/v1beta/openai with an imagen model. The key is kept on this phone and sent only to this address (and, with \"Run tasks on the sandbox\" on, to your sandbox for a task's run, so it makes pictures itself).", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
                if (err.isNotBlank()) Text(err, color = A.danger, fontSize = 13.sp)
            }
        },
        confirmButton = {
            TextButton({
                val u = url.trim().trimEnd('/')
                when {
                    name.isBlank() -> err = "Give it a name."
                    !(u.startsWith("https://") || u.startsWith("http://")) || u.substringAfter("://").isBlank() -> err = "The address must start with https://"
                    else -> onSave(com.aura.agent.data.ImageEndpoint(existing?.id ?: Ids.id(), name.trim(), u, key.trim(), model.trim()))
                }
            }, Modifier.testTag("image-save")) { Text("Save", color = A.accent) }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel", color = A.dim) } },
    )
}

// ------------------------------------------------------------------ scheduled checks

/** The wake-ups the agent set for itself, so the user can see what will happen and cancel any of them. */
@Composable
fun ScheduledChecksSection(vm: MainVM) {
    val list by vm.extras.scheduled.collectAsState()
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as com.aura.agent.App
    Text("When a job takes a while, the AI can ask Aura to wake it up later and look again, so you do not have to type continue. Waiting checks are listed here. Each chat is limited to ${com.aura.agent.agent.ToolsSchedule.MAX_PER_CHAT} waiting checks, and the AI stops waking itself after ${com.aura.agent.agent.ToolsSchedule.MAX_CHAIN} times in a row until you write again.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 10.dp, start = 2.dp))
    if (list.isEmpty()) Text("Nothing is waiting.", color = A.dim, fontSize = 14.sp, modifier = Modifier.padding(start = 2.dp).testTag("sched-empty"))
    val fmt = remember { java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()) }
    list.forEach { c ->
        CardRow(Modifier.testTag("sched-row")) {
            AIcon(R.drawable.ic_refresh, tint = A.accent, size = 20.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("At " + fmt.format(java.util.Date(c.atMillis)), color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(c.note, color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (c.repeatMin > 0) Text("Repeats every ${if (c.repeatMin % 60 == 0) "${c.repeatMin / 60} h" else "${c.repeatMin} min"}, ${c.repeatsLeft} more time(s)", color = A.accent, fontSize = 12.sp)
            }
            IconButton({ vm.extras.removeScheduled(c.id); com.aura.agent.agent.Scheduler.arm(app) }, Modifier.testTag("sched-cancel")) { AIcon(R.drawable.ic_trash, tint = A.dim, size = 20.dp) }
        }
    }
}

// ------------------------------------------------------------------ a voice for each chat

/** Picks the voice that reads this chat's answers aloud. "App voice" follows Settings > Voice. */
@Composable
fun ChatVoiceDialog(vm: MainVM, onDismiss: () -> Unit) {
    val chatId = vm.currentId.collectAsState().value
    val all by vm.extras.chatVoices.collectAsState()
    val current = chatId?.let { all[it] }.orEmpty()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val hasKey = vm.store.voiceKey().isNotBlank()
    var note by remember { mutableStateOf("") }
    DisposableEffect(Unit) { onDispose { com.aura.agent.agent.VoiceSamples.stop() } }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = A.surface,
        title = { Text("Voice for this chat", fontFamily = HeadFont) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (chatId == null) Text("Start the chat first (send a message), then pick its voice.", color = A.dim, fontSize = 13.sp)
                else {
                    Text(if (hasKey) "Answers in this chat are read with the voice you pick. Other chats keep their own." else "Natural voices need your Google AI key (Settings > Voice). Without it Aura reads with the phone's voice and this choice is kept for later.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(bottom = 6.dp))
                    @Composable fun row(name: String, title: String, sub: String) {
                        val sel = current == name
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (sel) A.bubble else Color.Transparent)
                                .clickable { vm.extras.setChatVoice(chatId, name); note = "" }.padding(start = 12.dp, top = 2.dp, bottom = 2.dp, end = 2.dp).testTag("chatvoice-${name.ifBlank { "app" }}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) { Text(title, color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium); Text(sub, color = A.dim, fontSize = 12.sp) }
                            if (sel) AIcon(R.drawable.ic_check, tint = A.accent, size = 18.dp)
                            if (name.isNotBlank()) IconBtn(R.drawable.ic_speaker, { vm.extras.setChatVoice(chatId, name); note = if (com.aura.agent.agent.VoiceSamples.play(ctx, name)) "" else "No sample recording for $name in this version. The voice is selected." }, tint = A.accent, size = 38.dp)
                        }
                    }
                    row("", "App voice", "Whatever Settings > Voice says")
                    com.aura.agent.net.GeminiTts.VOICES.forEach { v -> row(v.name, v.name, (if (v.female) "Female" else "Male") + ", " + v.style) }
                    if (note.isNotBlank()) Text(note, color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
        },
        confirmButton = { TextButton(onDismiss, Modifier.testTag("chatvoice-done")) { Text("Done", color = A.accent) } },
    )
}

// ------------------------------------------------------------------ project notes

/** What Aura wrote down about this project: the note from the last session, the decisions to keep and the approaches not to retry. */
@Composable
fun NotesDialog(vm: MainVM, onDismiss: () -> Unit) {
    val chatId = vm.currentId.collectAsState().value
    val repo by vm.pendingRepo.collectAsState()
    val handoffs by vm.extras.handoffs.collectAsState()
    val decisions by vm.extras.decisions.collectAsState()
    val projects by vm.extras.projects.collectAsState()   // the notes of a project follow its chats
    val inProject by vm.extras.chatProject.collectAsState()
    val key = chatId?.let { id -> com.aura.agent.agent.Handoff.keyFor(vm.appRef, repo, id) }
    val handoff = key?.let { k -> handoffs.firstOrNull { it.key == k } }
    val mine = key?.let { k -> decisions.filter { it.key == k } }.orEmpty()
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = A.surface,
        title = { Text("Project notes", fontFamily = HeadFont) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("When a session stops, Aura writes a short note about it, and the AI keeps a list of decisions and of approaches that failed. The next session of this project starts from them. They stay on this phone.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
                if (key == null) Text("Send a message first: notes belong to a chat or its repository.", color = A.dim, fontSize = 13.sp)
                else {
                    Text("Last session", color = A.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(handoff?.text ?: "Nothing yet. It is written when the AI finishes a task.", color = if (handoff == null) A.dim else A.text, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.testTag("handoff-text"))
                    Text("Decisions and rejected approaches", color = A.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    if (mine.isEmpty()) Text("None yet.", color = A.dim, fontSize = 13.sp, modifier = Modifier.testTag("decisions-empty"))
                    mine.forEach { d ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("decision-row")) {
                            Column(Modifier.weight(1f)) {
                                Text((if (d.rejected) "Rejected: " else "Decided: ") + d.text, color = A.text, fontSize = 13.sp, lineHeight = 18.sp)
                                if (d.why.isNotBlank()) Text("Why: " + d.why, color = A.dim, fontSize = 12.sp, lineHeight = 16.sp)
                            }
                            IconButton({ vm.extras.removeDecision(d.id) }, Modifier.testTag("decision-delete")) { AIcon(R.drawable.ic_trash, tint = A.dim, size = 18.dp) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss, Modifier.testTag("notes-done")) { Text("Done", color = A.accent) } },
        dismissButton = { if (key != null && (handoff != null || mine.isNotEmpty())) TextButton({ vm.extras.clearNotes(key) }, Modifier.testTag("notes-clear")) { Text("Clear all", color = A.danger) } },
    )
}

// ------------------------------------------------------------------ work summary

/**
 * What the AI did in this chat, written by it when a task ends: the user's own record. The AI never reads it back, and keys, tokens
 * and passwords are taken out before anything is kept.
 */
@Composable
fun WorkSummaryDialog(vm: MainVM, onDismiss: () -> Unit) {
    val chatId = vm.currentId.collectAsState().value
    val all by vm.extras.workLog.collectAsState()
    val entries = remember(all, chatId) { chatId?.let { vm.extras.workLogFor(it) }.orEmpty() }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    val fmt = remember { java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.ENGLISH) }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = A.surface,
        title = { Text("Work summary", fontFamily = HeadFont) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(A.inner).padding(horizontal = 10.dp, vertical = 8.dp)) {
                    AIcon(R.drawable.ic_key, tint = A.ok, size = 14.dp); Spacer(Modifier.width(8.dp))
                    Text("For you only: the AI does not read this back, and keys, tokens and passwords are removed.", color = A.dim, fontSize = 12.sp, lineHeight = 16.sp)
                }
                if (entries.isEmpty()) Text(if (chatId == null) "Send a message first." else "Nothing yet. When the AI finishes a task that changes or builds something, it writes what it did here.",
                    color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.testTag("worklog-empty"))
                entries.forEach { e ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, A.border, RoundedCornerShape(14.dp)).padding(12.dp).testTag("worklog-entry")) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(fmt.format(java.util.Date(e.atMillis)) + if (e.source == "sandbox") "  ·  sandbox" else "", color = A.dim, fontSize = 11.sp, modifier = Modifier.weight(1f))
                            Text("Copy", color = A.accent, fontSize = 12.sp, modifier = Modifier.clip(PillShape).clickable { clip.setText(androidx.compose.ui.text.AnnotatedString(e.text)); note = "Copied." }.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                        Spacer(Modifier.height(6.dp))
                        Markdown(e.text)
                    }
                }
                if (note.isNotBlank()) Text(note, color = A.dim, fontSize = 12.sp, modifier = Modifier.testTag("worklog-note"))
            }
        },
        confirmButton = { TextButton(onDismiss, Modifier.testTag("worklog-done")) { Text("Done", color = A.accent) } },
        dismissButton = {
            Row {
                if (entries.isNotEmpty()) TextButton({ chatId?.let { vm.extras.clearWorkLog(it) } }, Modifier.testTag("worklog-clear")) { Text("Clear", color = A.danger) }
                if (chatId != null) TextButton({ busy = true; note = "Writing..."; vm.summarizeNow { ok -> busy = false; note = if (ok) "" else "Could not write a summary now (no model, or nothing to summarize)." } }, enabled = !busy, modifier = Modifier.testTag("worklog-now")) {
                    Text(if (busy) "Writing..." else "Summarize now", color = A.dim)
                }
            }
        },
    )
}

// ------------------------------------------------------------------ token and cost ledger

internal fun tokensText(n: Long): String = when { n >= 1_000_000 -> "%.2fM".format(n / 1_000_000.0); n >= 10_000 -> "${n / 1000}k"; n >= 1000 -> "%.1fk".format(n / 1000.0); else -> n.toString() }
internal fun usdText(c: Double): String = when { c <= 0.0 -> "$0"; c < 0.01 -> "<$0.01"; else -> "$" + "%.2f".format(c) }

/** What this chat and the whole app have used so far. Tokens come from the provider's own counts where it gives them. */
@Composable
fun UsageDialog(vm: MainVM, onDismiss: () -> Unit) {
    val chatId = vm.currentId.collectAsState().value
    val all by vm.extras.usage.collectAsState()
    val mine = chatId?.let { all[it] } ?: UsageStat()
    val total = all.values.fold(UsageStat()) { a, b -> UsageStat(a.requests + b.requests, a.tokensIn + b.tokensIn, a.tokensOut + b.tokensOut, a.costUsd + b.costUsd, a.estimated || b.estimated, a.unpriced + b.unpriced) }
    @Composable fun block(title: String, u: UsageStat, tag: String) {
        Column(Modifier.testTag(tag), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = A.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text("${u.requests} requests  -  ${if (u.estimated) "about " else ""}${tokensText(u.tokensIn)} tokens in, ${tokensText(u.tokensOut)} out", color = A.text, fontSize = 13.sp)
            Text(
                if (u.requests == 0) "Nothing yet."
                else if (u.unpriced == u.requests) "Cost unknown: this provider does not list prices (free models cost nothing)."
                else (if (u.unpriced > 0) "At least " else "About ") + usdText(u.costUsd) + if (u.unpriced > 0) " (${u.unpriced} request(s) had no price)" else "",
                color = A.dim, fontSize = 13.sp, lineHeight = 18.sp,
            )
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = A.surface,
        title = { Text("Usage and cost", fontFamily = HeadFont) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                block("This chat", mine, "usage-chat")
                block("All chats", total, "usage-all")
                Text("Counted on this phone from what each provider reports. Prices come from the provider's model list when it has one, so treat the cost as an estimate and check the provider's own page for the real bill.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
            }
        },
        confirmButton = { TextButton(onDismiss, Modifier.testTag("usage-done")) { Text("Done", color = A.accent) } },
        dismissButton = { TextButton({ vm.extras.resetUsage(null) }, Modifier.testTag("usage-reset")) { Text("Reset all", color = A.danger) } },
    )
}

// ------------------------------------------------------------------ approval rules

/** Standing answers to the AI's "may I do this?" questions. Deny always wins; no rule means Aura asks you as usual. */
@Composable
fun ApprovalRulesSection(vm: MainVM) {
    val rules by vm.extras.approvalRules.collectAsState()
    var adding by remember { mutableStateOf(false) }
    Text("Write a pattern for what the AI asks to do (for example  API request: GET api.vercel.com*  or  Use Linear (MCP)*) and choose to always allow or always deny it. * matches anything. A deny rule beats an allow rule. Dangerous commands, production deploys and deletes can only be allowed by a rule you write yourself.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 10.dp, start = 2.dp))
    if (rules.isEmpty()) Text("No rules yet. Tap \"Approve and always allow this exact action\" in an approval box, or add one here.", color = A.dim, fontSize = 13.sp, modifier = Modifier.padding(start = 2.dp, bottom = 8.dp).testTag("rules-empty"))
    rules.forEach { r ->
        CardRow(Modifier.testTag("rule-row")) {
            Column(Modifier.weight(1f)) {
                Text(r.pattern, color = A.text, fontSize = 14.sp, fontFamily = FontFamily.Monospace, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(if (r.allow) "Always allow" else "Always deny", color = if (r.allow) A.ok else A.danger, fontSize = 12.sp, modifier = Modifier.clickable { vm.extras.flipRule(r.id) }.padding(vertical = 4.dp).testTag("rule-flip"))
            }
            IconButton({ vm.extras.removeRule(r.id) }, Modifier.testTag("rule-delete")) { AIcon(R.drawable.ic_trash, tint = A.dim, size = 20.dp) }
        }
    }
    PillButton("Add a rule", { adding = true }, primary = false, modifier = Modifier.testTag("rule-add"))
    if (adding) {
        var pattern by remember { mutableStateOf("") }
        var allow by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { adding = false }, containerColor = A.surface,
            title = { Text("Add a rule", fontFamily = HeadFont) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Field("Pattern (* = anything)", pattern, { pattern = it }, placeholder = "Open a link on your phone", mono = true, tag = "rule-pattern")
                    Segmented(listOf("deny" to "Always deny", "allow" to "Always allow"), if (allow) "allow" else "deny") { allow = it == "allow" }
                }
            },
            confirmButton = { TextButton({ if (vm.extras.addRule(pattern, allow) != null) adding = false }, Modifier.testTag("rule-save")) { Text("Save", color = A.accent) } },
            dismissButton = { TextButton({ adding = false }) { Text("Cancel", color = A.dim) } },
        )
    }
}

// ------------------------------------------------------------------ projects

/** Create or edit a project: a name and the instructions the AI follows in every chat of it. */
@Composable
fun ProjectDialog(vm: MainVM, project: com.aura.agent.data.ProjectInfo, onMade: ((com.aura.agent.data.ProjectInfo) -> Unit)? = null, onDismiss: () -> Unit) {
    val isNew = project.id.isBlank()
    var name by remember(project.id) { mutableStateOf(project.name) }
    var brief by remember(project.id) { mutableStateOf(project.instructions) }
    var art by remember(project.id) { mutableStateOf(if (isNew) "" else artNameOf(project)) }
    var err by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = A.surface,
        title = { Text(if (isNew) "New project" else "Edit project", fontFamily = HeadFont) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Field("Name", name, { name = it.take(40); err = "" }, placeholder = "Job search, Trip planning, App launch", tag = "project-name")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((k, id) in PROJECT_ART) ArtTile(id, 52.dp, Modifier.border(if (art == k) 2.dp else 0.dp, if (art == k) A.accent else Color.Transparent, RoundedCornerShape(12.5.dp)).clickable { art = k }.testTag("project-art-$k"))
                }
                Field("Instructions for the AI (optional)", brief, { brief = it.take(4000) }, singleLine = false, minLines = 3, placeholder = "What this project is about and how the AI should work in it", tag = "project-brief")
                Text("Chats in a project share these instructions and the notes the AI keeps (last session, decisions). Press and hold a project in the menu to edit it.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
                if (err.isNotBlank()) Text(err, color = A.danger, fontSize = 13.sp)
            }
        },
        confirmButton = {
            TextButton({
                if (isNew) { val p = vm.extras.addProject(name, brief); if (p == null) err = "Give it a name (2 letters or more)." else if (onMade != null) { if (art.isNotBlank()) vm.extras.setProjectArt(p.id, art); onMade(p); onDismiss() } else { if (art.isNotBlank()) vm.extras.setProjectArt(p.id, art); vm.currentId.value?.let { vm.extras.setChatProject(it, p.id) } ?: run { vm.pendingProject.value = p.id }; onDismiss() } }
                else { vm.extras.updateProject(project.id, name, brief); if (art.isNotBlank()) vm.extras.setProjectArt(project.id, art); onDismiss() }
            }, Modifier.testTag("project-save")) { Text("Save", color = A.accent) }
        },
        dismissButton = {
            Row {
                if (!isNew) TextButton({ vm.extras.removeProject(project.id); if (vm.pendingProject.value == project.id) vm.pendingProject.value = null; onDismiss() }, Modifier.testTag("project-delete")) { Text("Delete", color = A.danger) }
                TextButton(onDismiss) { Text("Cancel", color = A.dim) }
            }
        },
    )
}

/** Puts the chat on screen into a project, or takes it out. */
@Composable
fun MoveToProjectDialog(vm: MainVM, onNew: () -> Unit, onDismiss: () -> Unit) {
    val chatId = vm.currentId.collectAsState().value
    val projects by vm.extras.projects.collectAsState()
    val map by vm.extras.chatProject.collectAsState()
    val current = chatId?.let { map[it] }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = A.surface,
        title = { Text("Move to a project", fontFamily = HeadFont) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (chatId == null) Text("Send a message first, then move the chat.", color = A.dim, fontSize = 13.sp)
                else {
                    @Composable fun row(id: String?, title: String) {
                        val sel = current == id
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (sel) A.bubble else Color.Transparent)
                            .clickable { vm.extras.setChatProject(chatId, id); onDismiss() }.padding(horizontal = 12.dp, vertical = 12.dp).testTag("move-${id ?: "none"}"), verticalAlignment = Alignment.CenterVertically) {
                            Text(title, color = A.text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            if (sel) AIcon(R.drawable.ic_check, tint = A.accent, size = 18.dp)
                        }
                    }
                    row(null, "No project")
                    projects.forEach { row(it.id, it.name) }
                    Text("+ New project", color = A.accent, fontSize = 15.sp, modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { onDismiss(); onNew() }.padding(12.dp).testTag("move-new"))
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Done", color = A.accent) } },
    )
}

// ------------------------------------------------------------------ context inspector

/** Where this chat's context window goes, as an estimate, with a button to shrink it. */
@Composable
fun ContextDialog(vm: MainVM, onDismiss: () -> Unit) {
    val chatId = vm.currentId.collectAsState().value
    var parts by remember { mutableStateOf<List<Pair<String, Int>>?>(null) }
    LaunchedEffect(chatId) { parts = chatId?.let { vm.runner.inspectContext(it) } ?: emptyList() }
    val limit = vm.store.contextLimit()
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = A.surface,
        title = { Text("What fills the context", fontFamily = HeadFont) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val p = parts
                if (p == null) Text("Counting...", color = A.dim, fontSize = 13.sp)
                else if (p.isEmpty()) Text("Nothing yet: send a message first.", color = A.dim, fontSize = 13.sp, modifier = Modifier.testTag("context-empty"))
                else {
                    val total = p.sumOf { it.second }
                    Text("About ${com.aura.agent.agent.ContextMeter.format(total)} of ${com.aura.agent.agent.ContextMeter.format(limit)} tokens used by the next request.", color = A.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("context-total"))
                    p.forEach { (label, n) ->
                        Column(Modifier.testTag("context-part")) {
                            Row { Text(label, color = A.text, fontSize = 13.sp, modifier = Modifier.weight(1f)); Text(com.aura.agent.agent.ContextMeter.format(n), color = A.dim, fontSize = 13.sp) }
                            Box(Modifier.fillMaxWidth().padding(top = 3.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(A.border)) {
                                Box(Modifier.fillMaxWidth((n.toFloat() / total.coerceAtLeast(1)).coerceIn(0.02f, 1f)).fillMaxHeight().background(A.accent))
                            }
                        }
                    }
                    Text("These are estimates (about 3.5 characters per token). The provider's own count, when it gives one, is what the header meter shows. Compacting folds older steps into a short summary.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
                }
            }
        },
        confirmButton = { TextButton(onDismiss, Modifier.testTag("context-done")) { Text("Done", color = A.accent) } },
        dismissButton = { TextButton({ vm.compactNow(); onDismiss() }, Modifier.testTag("context-compact")) { Text("Compact now", color = A.dim) } },
    )
}

// ------------------------------------------------------------------ Termux

/** Lets the AI run bash and python on the phone through Termux. Shows what is still missing and runs a small test. */
@Composable
fun TermuxSection(vm: MainVM) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    val installed = remember(tick) { com.aura.agent.agent.TermuxBridge.installed(ctx) }
    val permitted = remember(tick) { com.aura.agent.agent.TermuxBridge.permitted(ctx) }
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    Text("The AI can run bash and python scripts in Termux on this phone (calculations, data work, installed tools). Each run asks for your approval. Set up once: 1) install Termux from F-Droid, 2) in Termux run  echo \"allow-external-apps = true\" >> ~/.termux/termux.properties  and restart Termux, 3) allow the permission below.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 10.dp, start = 2.dp))
    CardRow(Modifier.testTag("termux-status")) {
        Column(Modifier.weight(1f)) {
            Text("Termux installed: " + if (installed) "yes" else "no", color = if (installed) A.ok else A.danger, fontSize = 14.sp, modifier = Modifier.testTag("termux-installed"))
            Text("Permission: " + if (permitted) "granted" else "not granted", color = if (permitted) A.ok else A.dim, fontSize = 14.sp, modifier = Modifier.testTag("termux-permitted"))
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
        if (!permitted) PillButton("Allow", { ask.launch(com.aura.agent.agent.TermuxBridge.PERMISSION) }, primary = false, modifier = Modifier.testTag("termux-allow"))
        PillButton("Run a test", {
            testing = true; result = ""
            scope.launch { result = com.aura.agent.agent.TermuxBridge.setupProblem(ctx) ?: com.aura.agent.agent.TermuxBridge.render(com.aura.agent.agent.TermuxBridge.run(ctx, "bash", "echo Aura is connected; uname -m", com.aura.agent.agent.TermuxBridge.HOME, 20)); testing = false }
        }, primary = false, loading = testing, modifier = Modifier.testTag("termux-test"))
    }
    if (result.isNotBlank()) Text(result, color = A.dim, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 8.dp).testTag("termux-result"))
}

// ------------------------------------------------------------------ control other apps and the floating bubble

/** Switches for the AI operating other apps (accessibility service) and the floating bubble that asks about the screen. */
@Composable
fun AndroidControlSection(vm: MainVM) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val app = ctx.applicationContext as com.aura.agent.App
    var tick by remember { mutableStateOf(0) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { tick++ }
    val on = remember(tick) { com.aura.agent.agent.AndroidControl.backend != null }
    val canDraw = remember(tick) { android.provider.Settings.canDrawOverlays(ctx) }
    val bubble by vm.extras.bubbleOn.collectAsState()
    val prefs = remember { ctx.getSharedPreferences("aura_control", android.content.Context.MODE_PRIVATE) }
    var idle by remember { mutableStateOf(prefs.getInt("idleOffMinutes", 0)) }
    Text("With the accessibility service on, the AI can read the screen of other apps and tap, type and scroll in them, but only when you ask it to and approve each step. It never touches password fields, never records anything, and cannot control the phone's settings, installer or Aura itself. It listens to nothing in the background, so it costs no battery or memory while idle.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 10.dp, start = 2.dp))
    CardRow(Modifier.testTag("control-status")) {
        Column(Modifier.weight(1f)) {
            Text("Accessibility service: " + if (on) "on" else "off", color = if (on) A.ok else A.dim, fontSize = 14.sp, modifier = Modifier.testTag("control-on"))
            Text(if (on) "The AI can look at and operate other apps." else "Turn it on in the phone's accessibility settings (Installed apps > Aura).", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
        }
        PillButton("Open settings", { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }, primary = false, modifier = Modifier.testTag("control-open"))
    }
    Text("Switch it off by itself after", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp, start = 2.dp))
    Segmented(listOf("0" to "Never", "10" to "10 min", "30" to "30 min"), idle.toString()) { idle = it.toInt(); prefs.edit().putInt("idleOffMinutes", idle).apply() }
    Spacer(Modifier.height(14.dp))
    Text("Floating bubble", color = A.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 2.dp, bottom = 4.dp))
    Text("A small round button above other apps. Tap it and Aura takes a screenshot, sends it with a question to the model you chose, and shows the answer. Press and hold it to close it. Protected screens such as banking apps come out blank. Needs the accessibility service and Android 11 or newer.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 8.dp, start = 2.dp))
    CardRow(Modifier.testTag("bubble-row")) {
        Column(Modifier.weight(1f)) {
            Text("Show the bubble", color = A.text, fontSize = 15.sp)
            Text(if (canDraw) "Display over other apps: allowed" else "Display over other apps: not allowed yet", color = if (canDraw) A.ok else A.dim, fontSize = 12.sp, modifier = Modifier.testTag("bubble-permission"))
        }
        AuraSwitch(bubble && canDraw, "bubble-switch") { want ->
            if (want && !canDraw) ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + ctx.packageName)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            else { vm.extras.setBubbleOn(want); com.aura.agent.agent.OverlayService.sync(app) }
        }
    }
}

// ------------------------------------------------------------------ environment variables

/**
 * Settings > Environment variables: every variable the sandbox gets, where each comes from (GitHub, the key box, a provider, or one
 * the user added here), and the names the sandbox already has on its own. Values never show; the AI only learns the names.
 */
@Composable
fun EnvSection(vm: MainVM) {
    val own by vm.extras.envVars.collectAsState()
    val useKeys by vm.extras.sandboxKeys.collectAsState()
    val vaultKeys by vm.extras.vault.collectAsState()
    val ghToken by vm.store.githubToken.collectAsState()
    val vercel by vm.store.vercelToken.collectAsState()
    val provs by vm.store.providers.collectAsState()
    val sandbox by vm.extras.sandboxUrl.collectAsState()
    val keys = remember(own, useKeys, vaultKeys, ghToken, vercel, provs) { vm.sandboxKeys() }
    var editing by remember { mutableStateOf<com.aura.agent.data.EnvVar?>(null) }
    var adding by remember { mutableStateOf(false) }
    var machine by remember { mutableStateOf<List<String>?>(null) }
    var machineNote by remember { mutableStateOf("") }
    LaunchedEffect(sandbox) {
        machine = null; machineNote = ""
        if (sandbox.isNotBlank()) runCatching { vm.sandboxOwnNames() }
            .onSuccess { if (it == null) machineNote = "Update the sandbox server (Cloud services) to see the variables it has on its own." else machine = it }
            .onFailure { machineNote = "Your sandbox did not answer, so its own variables are not listed." }
    }
    Text("Every command on your sandbox gets these as environment variables, in window mode, phone mode and the gateway. The AI only sees the names (like \$GITHUB_TOKEN), never the values, and they are hidden from every output. Values stay encrypted on this phone." +
        if (!useKeys) " The app's own keys are switched off (Cloud services > Use my keys on the sandbox): only the variables you add here go." else "",
        color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 10.dp, start = 2.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, A.border, RoundedCornerShape(16.dp)).background(A.surface).testTag("env-list")) {
        if (keys.isEmpty()) Text("No variables yet. Add one below, or connect GitHub, Vercel or an API key.", color = A.dim, fontSize = 14.sp, modifier = Modifier.padding(16.dp))
        keys.forEachIndexed { i, k ->
            if (i > 0) Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(1.dp).background(A.border))
            val mine = own.firstOrNull { it.name == k.env }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp).testTag("env-row"), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(k.env, color = A.text, fontFamily = FontFamily.Monospace, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(k.source + "  ·  " + "•".repeat(8), color = A.dim, fontSize = 12.sp, maxLines = 1)
                }
                if (mine != null) {
                    IconButton({ editing = mine }, Modifier.testTag("env-edit")) { AIcon(R.drawable.ic_edit, tint = A.dim, size = 19.dp) }
                    IconButton({ vm.extras.removeEnv(mine.id) }, Modifier.testTag("env-delete")) { AIcon(R.drawable.ic_trash, tint = A.dim, size = 19.dp) }
                } else Spacer(Modifier.width(12.dp))
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    PillButton("Add a variable", { adding = true }, primary = false, icon = R.drawable.ic_plus, modifier = Modifier.testTag("env-add"))
    if (sandbox.isNotBlank()) {
        Spacer(Modifier.height(14.dp))
        Text("Already set on your sandbox", color = A.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 2.dp))
        Text(
            when {
                machine == null && machineNote.isBlank() -> "Checking..."
                machine != null && machine!!.isEmpty() -> "Nothing found in its shell files (~/.bashrc, ~/.profile, ~/.env) or its own keys."
                machine != null -> machine!!.joinToString(", ") { "\$$it" } + "\nFound in its shell files and its own environment; they are used too."
                else -> machineNote
            },
            color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(start = 2.dp, top = 2.dp).testTag("env-machine"),
        )
    }
    if (adding) EnvDialog(null, { adding = false }) { vm.extras.upsertEnv(it); adding = false }
    editing?.let { e -> EnvDialog(e, { editing = null }) { vm.extras.upsertEnv(it); editing = null } }
}

@Composable
private fun EnvDialog(existing: com.aura.agent.data.EnvVar?, onDismiss: () -> Unit, onSave: (com.aura.agent.data.EnvVar) -> Unit) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var value by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = A.surface, modifier = Modifier.testTag("env-dialog"),
        title = { Text(if (existing == null) "Add a variable" else "Edit ${existing.name}", fontFamily = HeadFont) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Field("Name", name, { name = it; err = "" }, placeholder = "MY_API_TOKEN", mono = true, tag = "env-name")
                Field(if (existing == null) "Value" else "New value (leave empty to keep it)", value, { value = it; err = "" }, placeholder = "paste it here", secret = true, mono = true, tag = "env-value")
                Text("Only your own sandbox gets it. The AI sees the name, never the value.", color = A.dim, fontSize = 12.sp, lineHeight = 16.sp)
                if (err.isNotBlank()) Text(err, color = A.danger, fontSize = 13.sp)
            }
        },
        confirmButton = {
            TextButton({
                val n = name.trim()
                when {
                    n.isEmpty() -> err = "Type a name, for example MY_API_TOKEN."
                    !Regex("^[A-Za-z_][A-Za-z0-9_]*$").matches(n) -> err = "Use letters, digits and _ only, not starting with a digit."
                    existing == null && value.isEmpty() -> err = "Type the value."
                    else -> onSave(com.aura.agent.data.EnvVar(existing?.id ?: com.aura.agent.data.Ids.id(), n, value))
                }
            }, Modifier.testTag("env-save")) { Text("Save", color = A.accent) }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel", color = A.dim) } },
    )
}
