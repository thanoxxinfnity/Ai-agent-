package com.aura.agent.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.*
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.aura.agent.data.fitsPrice
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aura.agent.R
import com.aura.agent.MainVM
import com.aura.agent.Route
import com.aura.agent.agent.Tools
import com.aura.agent.data.Attachment
import com.aura.agent.data.Attachments
import com.aura.agent.data.ChatEntity
import com.aura.agent.data.MessageEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

@Composable
fun MainScreen(vm: MainVM) {
    val route by vm.route.collectAsState()
    val ghToken by vm.store.githubToken.collectAsState()
    var skipped by rememberSaveable { mutableStateOf(false) }
    val appCtx0 = androidx.compose.ui.platform.LocalContext.current.applicationContext as com.aura.agent.App
    var crash by remember { mutableStateOf(appCtx0.takeCrash()) }
    val crashClip = LocalClipboardManager.current
    crash?.let { report ->
        AlertDialog(
            onDismissRequest = { crash = null }, containerColor = A.surface,
            title = { Text("Zauric crashed last time", fontFamily = HeadFont) },
            text = {
                Text(report.take(2500), color = A.dim, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.verticalScroll(rememberScrollState()))
            },
            confirmButton = { TextButton({ crashClip.setText(AnnotatedString(report)); crash = null }) { Text("Copy report", color = A.accent) } },
            dismissButton = { TextButton({ crash = null }) { Text("Close", color = A.dim) } },
        )
    }
    val secretAsk by vm.runner.secretAsk.collectAsState()
    secretAsk?.let { (id, ask) -> SecretKeyDialog(ask, onSave = { vm.runner.resolveSecret(id, it) }, onCancel = { vm.runner.resolveSecret(id, null) }) }
    val approval by vm.runner.approval.collectAsState()
    approval?.takeIf { it.paid != null }?.let { ap ->
        PaidDialog(ap.paid!!, { vm.runner.resolveApproval(ap.id, false) }, { vm.runner.resolveApproval(ap.id, true) }, { vm.runner.resolveApproval(ap.id, true, always = true) })
    }
    approval?.takeIf { it.paid == null }?.let { ap ->
        AlertDialog(
            onDismissRequest = {}, containerColor = A.surface,
            title = { Text("Approve this action?", fontFamily = HeadFont) },
            text = {
                Column {
                    Text(ap.title, color = A.danger, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(10.dp)).background(A.code)) {
                        Text(ap.detail.take(1500), color = A.text, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.verticalScroll(rememberScrollState()).padding(10.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Zauric will wait for your answer. No answer in 10 minutes counts as Deny.", color = A.dim, fontSize = 12.sp)
                    if (vm.runner.ruleSafe(ap.title)) Text("Approve and always allow this exact action", color = A.accent, fontSize = 13.sp,
                        modifier = Modifier.padding(top = 8.dp).clip(RoundedCornerShape(8.dp)).clickable { vm.runner.resolveApproval(ap.id, true, rule = true) }.padding(vertical = 6.dp).testTag("approve-rule"))
                }
            },
            confirmButton = {
                Row {
                    TextButton({ vm.runner.resolveApproval(ap.id, true, always = true) }) { Text("Always approve this session", color = A.dim) }
                    TextButton({ vm.runner.resolveApproval(ap.id, true) }) { Text("Approve", color = A.accent) }
                }
            },
            dismissButton = { TextButton({ vm.runner.resolveApproval(ap.id, false) }) { Text("Deny", color = A.danger) } },
        )
    }
    var shown by remember { mutableStateOf<Route>(Route.Settings) }
    if (route != Route.Chat) shown = route
    val scene = LocalScene.current
    // over a wallpaper the screens are see-through, so the chat under an open screen is not drawn
    val covered = route != Route.Chat && (scene.mode != "default" || A.sketch)
    Box(Modifier.fillMaxSize().background(A.bg)) {
        if (A.sketch) SketchPaper() else Wallpaper(scene)
        Box(Modifier.fillMaxSize().alpha(if (covered) 0f else 1f)) { CompositionLocalProvider(LocalOpenChat provides { vm.openChat(it) }) { ChatHost(vm) } }
        AnimatedVisibility(
            visible = route != Route.Chat,
            enter = slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { it / 3 } + fadeIn(tween(220)),
            exit = slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 3 } + fadeOut(tween(180)),
        ) {
            Box(Modifier.fillMaxSize().background(A.page)) {
                when (val r = shown) {
                    is Route.Provider -> ProviderEditor(vm, r)
                    Route.Memory -> MemoryScreen(vm)
                    Route.Mcp -> McpScreen(vm)
                    Route.McpBrowse -> McpBrowseScreen(vm)
                    Route.Browse -> FolderBrowserScreen(vm)
                    Route.Panels -> PanelsScreen(vm)
                    Route.Tandem -> TandemScreen(vm)
                    Route.Canvas -> CanvasScreen(vm)
                    is Route.CanvasView -> CanvasViewScreen(vm, r.chatId)
                    is Route.PanelView -> PanelViewScreen(vm, r.id)
                    else -> SettingsScreen(vm)
                }
            }
        }
        if (ghToken.isBlank() && !skipped) LoginGate(vm) { skipped = true }
    }
    BackHandler0(route != Route.Chat) { vm.go(when { route == Route.McpBrowse -> Route.Mcp; route == Route.Browse -> if (vm.browseUp()) Route.Browse else Route.Settings; route is Route.PanelView -> Route.Panels; route is Route.CanvasView -> Route.Canvas; route == Route.Panels || route == Route.Tandem || route == Route.Canvas -> Route.Chat; route is Route.Provider || route == Route.Memory || route == Route.Mcp -> Route.Settings; else -> Route.Chat }) }
}

@Composable
private fun BackHandler0(enabled: Boolean, onBack: () -> Unit) = androidx.activity.compose.BackHandler(enabled, onBack)

@Composable
fun ChatHost(vm: MainVM) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val chats by vm.chats.collectAsState()
    val currentId by vm.currentId.collectAsState()
    val messages by vm.messages.collectAsState()
    // opening a chat asks the cloud at once for any answer it finished while the app was closed or offline
    LaunchedEffect(currentId) { if (currentId != null) runCatching { vm.cloudPoll() } }
    val running by vm.running.collectAsState()
    // the sandbox (window mode) or the cloud gateway is working on this chat: the send button stops it, and typing queues a message
    val remoteBusy = remember(messages) { messages.any { it.role == "switch" && (it.toolName == "gateway" || it.toolName == "window") } }
    val providers by vm.store.providers.collectAsState()
    val activeProvider by vm.store.activeProvider.collectAsState()
    val activeModel by vm.store.activeModel.collectAsState()
    var input by remember { mutableStateOf("") }
    val prefill by vm.prefill.collectAsState()
    val dState by vm.dictation.state.collectAsState()
    val dPartial by vm.dictation.partial.collectAsState()
    val dLevel by vm.dictation.level.collectAsState()
    val appCtxMic = androidx.compose.ui.platform.LocalContext.current
    // the words land at once; the tidy version replaces them when it comes, unless they were edited meanwhile
    fun startDictation() = vm.dictation.start(onPolished = { old, new -> if (input.contains(old)) input = input.replace(old, new) }) { t -> input = if (input.isBlank()) t else input.trimEnd() + " " + t }
    val micPermission = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startDictation() else vm.dictation.error.value = "Zauric needs the microphone permission to type what you say. Allow it in the phone's app settings."
    }
    LaunchedEffect(prefill) { prefill?.let { input = it; vm.prefill.value = null } }
    // the "Dictate" app shortcut: a new chat that starts listening at once
    val dictateNow by vm.dictateRequest.collectAsState()
    LaunchedEffect(dictateNow) {
        if (dictateNow) {
            vm.dictateRequest.value = false
            val has = androidx.core.content.ContextCompat.checkSelfPermission(appCtxMic, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (has) startDictation() else micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }
    var picker by remember { mutableStateOf(false) }
    var teamSheet by remember { mutableStateOf(false) }
    var repoPicker by remember { mutableStateOf(false) }
    var addRepoMode by remember { mutableStateOf(false) }
    var newRepoFirst by remember { mutableStateOf(false) }
    var foldersSheet by remember { mutableStateOf(false) }
    var chatMenu by remember { mutableStateOf(false) }
    var voiceDialog by remember { mutableStateOf(false) }
    var notesDialog by remember { mutableStateOf(false) }
    var workDialog by remember { mutableStateOf(false) }
    var taskSheet by remember { mutableStateOf(false) }
    var browserSheet by remember { mutableStateOf(false) }
    var usageDialog by remember { mutableStateOf(false) }
    var moveDialog by remember { mutableStateOf(false) }
    var contextDialog by remember { mutableStateOf(false) }
    var branchNote by remember { mutableStateOf("") }
    val projects by vm.extras.projects.collectAsState()
    val tandemHome = remember(currentId, projects) { com.aura.agent.agent.Tandem.homeOf(vm.appRef, currentId) }
    val chatProject by vm.extras.chatProject.collectAsState()
    var projectFilter by remember { mutableStateOf<String?>(null) }
    var projectsOpen by rememberSaveable { mutableStateOf(false) }
    var lastChat by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(currentId) { if (currentId != null) { projectsOpen = false; if (tandemHome == null) lastChat = currentId } }
    var projectDialog by remember { mutableStateOf<com.aura.agent.data.ProjectInfo?>(null) }
    val pending by vm.pending.collectAsState()
    val attachMsg by vm.attachMsg.collectAsState()
    val previewing by vm.previewFile.collectAsState()
    val previewEdit by vm.previewEdit.collectAsState()
    previewing?.let { p -> FilePreviewDialog(p, startEdit = previewEdit, onDownload = { vm.saveFileToPhone(p) }, onShare = { vm.shareFile(p) }, onAsk = { vm.askAboutFile(p) }, onDismiss = { vm.closePreview() }, onEdited = { vm.onPreviewEdited(it) }, onOpenWith = { vm.openWith(it) }) }
    val pendingRepo by vm.pendingRepo.collectAsState()
    val pendingExtra by vm.pendingExtra.collectAsState()
    val pinnedRepo by vm.store.pinnedRepo.collectAsState()
    val pickImages = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetMultipleContents()) { vm.attach(it) }
    val pickFiles = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetMultipleContents()) { vm.attach(it) }
    val chat = chats.firstOrNull { it.id == currentId }
    val auto by vm.store.autoMode.collectAsState()
    val thinkMode by vm.store.thinkMode.collectAsState()
    val gameOn by vm.store.gameDev.collectAsState()
    val gameEffort by vm.store.gameEffort.collectAsState()
    val gameLessons by vm.store.gameLessons.collectAsState()
    var lessonsDialog by remember { mutableStateOf(false) }
    // on for everything, or only here because a game was asked for in this chat
    val gameActive = gameOn || remember(messages) { com.aura.agent.agent.GameDev.asked(messages) }
    val planOn by vm.planOn.collectAsState()
    val activeTeam by vm.extras.activeTeam.collectAsState()
    val myTeams by vm.extras.teams.collectAsState()
    val teamLabel = teamName(activeTeam, myTeams)
    // keyed on the store values so the chip updates as soon as a provider or model changes
    val current = remember(providers, activeProvider, activeModel) { vm.store.current() }
    val hasModel = remember(providers, activeProvider, activeModel, auto) { current != null || (auto && vm.store.candidates().isNotEmpty()) }
    // a team with its own lead model answers on that model, so the chip names it
    val company by vm.extras.company.collectAsState()
    val iris by vm.extras.iris.collectAsState()
    var irisSheet by remember { mutableStateOf(false) }
    val teamLead = remember(providers, activeTeam, myTeams, company, iris, auto) {
        com.aura.agent.agent.Teams.leadOf(com.aura.agent.agent.Teams.resolve(activeTeam, myTeams, vm.store), vm.store)
            ?: if (activeTeam == com.aura.agent.agent.Company.ID) com.aura.agent.agent.Company.ceoOf(company, vm.store)
            else if (activeTeam == com.aura.agent.agent.Iris.ID) com.aura.agent.agent.Iris.lead(vm.store, iris) else null
    }
    // only the model's own name: no provider, no "org/" path before it
    val modelLabel = teamLead?.second?.let { shortModelName(it) } ?: if (auto) "Auto" else current?.second?.let { shortModelName(it) } ?: "Choose model"
    // CoreCode: switched on, and the model in use is one of the strongest; then the chip shows it in place of the effort
    val coreOn by vm.store.coreCode.collectAsState()
    val coreReady = remember(providers, activeProvider, activeModel, auto, activeTeam, myTeams) {
        com.aura.agent.agent.CoreCode.available(vm.store, com.aura.agent.agent.Teams.resolve(activeTeam, myTeams, vm.store))
    }
    // Core Killer, when picked, wins over CoreCode (it is the stricter one and works with any model)
    val runMode = if ((if (gameActive) gameEffort else thinkMode) == com.aura.agent.agent.ThinkMode.KILLER) com.aura.agent.agent.ThinkMode.KILLER else if (coreOn && coreReady) com.aura.agent.agent.ThinkMode.CORE else if (gameActive) gameEffort else thinkMode

    BackHandler0(drawer.isOpen) { scope.launch { drawer.close() } }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            DrawerContent(
                // the Tandem chats are opened from Tandem, not from the list
                chats = chats.filter { !com.aura.agent.agent.Tandem.isHome(vm.appRef, it.id) }, selected = currentId,
                onNew = { vm.openChat(null); scope.launch { drawer.close() } },
                onOpen = { vm.openChat(it); scope.launch { drawer.close() } },
                onRename = vm::rename, onDelete = vm::delete,
                pinned = vm.extras.pinnedChats.collectAsState().value, onPin = { id, on -> vm.extras.setPinned(id, on) },
                onSettings = { scope.launch { drawer.close() }; vm.go(Route.Settings) },
                onPanels = { scope.launch { drawer.close() }; vm.go(Route.Panels) },
                onCanvas = { scope.launch { drawer.close() }; vm.go(Route.Canvas) },
                onTandem = { scope.launch { drawer.close() }; vm.go(Route.Tandem) },
                tandemNeeds = vm.extras.tandem.collectAsState().value.count { it.status == com.aura.agent.agent.Tandem.NEEDS || it.status == com.aura.agent.agent.Tandem.READY },
                projects = projects, chatProject = chatProject, filter = projectFilter,
                onFilter = { projectFilter = it; vm.pendingProject.value = it },
                onNewProject = { projectDialog = com.aura.agent.data.ProjectInfo("", "") },
                onEditProject = { projectDialog = it },
                // the wallpaper is drawn here only while the drawer is on screen
                showWallpaper = drawer.currentValue != DrawerValue.Closed || drawer.targetValue != DrawerValue.Closed,
            )
        },
    ) {
        Column(Modifier.fillMaxSize().background(A.page).statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(R.drawable.ic_menu, { scope.launch { drawer.open() } }, Modifier.testTag("open-menu"), bg = if (A.airy) A.surface else androidx.compose.ui.graphics.Color.Transparent)
                if (tandemHome == null) Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    val back = lastChat?.takeIf { id -> chats.any { it.id == id } } ?: chats.firstOrNull { !com.aura.agent.agent.Tandem.isHome(vm.appRef, it.id) }?.id
                    HomeTabs(if (projectsOpen) 2 else if (currentId != null) 1 else 0, chatReady = back != null) { tab ->
                        projectsOpen = tab == 2
                        if (tab == 0) vm.openChat(null) else if (tab == 1 && currentId == null) vm.openChat(back)
                    }
                } else Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    Text(
                        chat?.title ?: "Zauric", color = A.text, fontFamily = HeadFont, fontWeight = FontWeight.Medium,
                        fontSize = 19.sp, lineHeight = 23.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Box {
                    IconBtn(R.drawable.ic_more, { chatMenu = true }, modifier = Modifier.testTag("chat-menu"), bg = if (A.airy) A.surface else androidx.compose.ui.graphics.Color.Transparent)
                    AuraMenu(chatMenu, { chatMenu = false }) {
                        // where the work happens: repositories and phone folders
                        AuraMenuItem(stringResource(R.string.add_repository), R.drawable.ic_repo, { chatMenu = false; addRepoMode = true; newRepoFirst = false; repoPicker = true }, Modifier.testTag("menu-add-repo"))
                        AuraMenuItem(stringResource(R.string.new_repository), R.drawable.ic_repo_new, { chatMenu = false; addRepoMode = true; newRepoFirst = true; repoPicker = true }, Modifier.testTag("menu-new-repo"))
                        AuraMenuItem(stringResource(R.string.phone_folders), R.drawable.ic_phone, { chatMenu = false; foldersSheet = true }, Modifier.testTag("menu-folders"))
                        vm.repoList(chat).forEach { r ->
                            AuraMenuItem(stringResource(R.string.remove_repo, r), R.drawable.ic_close, { chatMenu = false; vm.detachRepo(r) }, Modifier.testTag("menu-remove-repo"))
                        }
                        AuraMenuDivider()
                        // the chat itself
                        AuraMenuItem("Move to a project", R.drawable.ic_folder_move, { chatMenu = false; moveDialog = true }, Modifier.testTag("menu-project"))
                        AuraMenuItem("Branch this chat", R.drawable.ic_branch, { chatMenu = false; vm.branchChat() }, Modifier.testTag("menu-branch"))
                        if (messages.isNotEmpty()) AuraMenuItem("Find in chat", R.drawable.ic_search, { chatMenu = false; vm.findOpen.value = true }, Modifier.testTag("menu-find"))
                        if (messages.isNotEmpty()) AuraMenuItem("Export as Markdown", R.drawable.ic_download, { chatMenu = false; vm.exportChat() }, Modifier.testTag("menu-export"))
                        currentId?.let { id ->
                            val pinned = vm.extras.pinnedChats.collectAsState().value
                            AuraMenuItem(if (id in pinned) "Unpin chat" else "Pin chat", R.drawable.ic_pin, { chatMenu = false; vm.extras.setPinned(id, id !in pinned) }, Modifier.testTag("menu-pin"))
                        }
                        AuraMenuItem("Voice for this chat", R.drawable.ic_speaker, { chatMenu = false; voiceDialog = true }, Modifier.testTag("menu-voice"))
                        if (currentId != null) AuraMenuItem("Tasks", R.drawable.ic_tasks, { chatMenu = false; taskSheet = true }, Modifier.testTag("menu-tasks"))
                        AuraMenuDivider()
                        // what happened in it
                        AuraMenuItem("Work summary", R.drawable.ic_summary, { chatMenu = false; workDialog = true }, Modifier.testTag("menu-worklog"))
                        AuraMenuItem("Project notes", R.drawable.ic_handoff, { chatMenu = false; notesDialog = true }, Modifier.testTag("menu-notes"))
                        AuraMenuItem("What fills the context", R.drawable.ic_layers, { chatMenu = false; contextDialog = true }, Modifier.testTag("menu-context"))
                        AuraMenuItem("Usage and cost", R.drawable.ic_chart, { chatMenu = false; usageDialog = true }, Modifier.testTag("menu-usage"))
                    }
                }
            }
            if (tandemHome != null) TandemHeader(vm, tandemHome)
            if (projectsOpen) {
                ProjectsPage(projects, chats, chatProject, Modifier.weight(1f), onOpen = { projectsOpen = false; vm.openChat(it) }, onEdit = { projectDialog = it },
                    onNew = { p -> projectFilter = p.id; vm.pendingProject.value = p.id; projectsOpen = false; vm.openChat(null) }, onNewProject = { projectDialog = com.aura.agent.data.ProjectInfo("", "") })
                return@Column
            }
            // the chat's name, its repository and how full its memory is, small under the tabs
            if (chat != null || vm.repoList(chat).isNotEmpty()) Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (tandemHome == null) chat?.let { Text(it.title, color = A.text, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("chat-title")) }
                    val attached = vm.repoList(chat)
                    val extraSeen = pendingExtra.size   // read so the label follows changes made before the first message
                    val repoLabel = attached.firstOrNull().orEmpty() + if (attached.size > 1) "  +${attached.size - 1}" else ""
                    if (repoLabel.isNotBlank()) Text(repoLabel, color = A.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("repo-label"))
                    if (messages.isNotEmpty()) {
                        val ctxSetting by vm.store.contextTokens.collectAsState()
                        val ctxExplicit by vm.store.contextExplicit.collectAsState()
                        val realMap by vm.runner.realUsage.collectAsState()
                        val ctxLimit = remember(providers, activeProvider, activeModel, ctxSetting, ctxExplicit) { vm.store.contextLimit() }
                        val fixedMap by vm.runner.fixedSize.collectAsState()
                        val busy = currentId in vm.runner.active.collectAsState().value
                        LaunchedEffect(currentId, activeProvider, activeModel, busy) { currentId?.let { id -> withContext(Dispatchers.Default) { runCatching { vm.runner.measure(id) } } } }
                        fixedMap[currentId]?.let { fixed ->
                            val (used, estimated) = remember(messages, realMap, fixed, currentId) { com.aura.agent.agent.ContextMeter.used(messages, realMap[currentId], fixed) }
                            ContextGauge(used, ctxLimit, estimated, Modifier.padding(top = 2.dp))
                        }
                    }
            }
            val findOpen by vm.findOpen.collectAsState()
            if (findOpen) {
                val q by vm.findQuery.collectAsState(); val at by vm.findAt.collectAsState(); val total by vm.findTotal.collectAsState()
                FindBar(q, { vm.findQuery.value = it; vm.findAt.value = 0 }, at, total,
                    onPrev = { if (total > 0) vm.findAt.value = (at - 1 + total) % total }, onNext = { if (total > 0) vm.findAt.value = (at + 1) % total },
                    onClose = { vm.closeFind() })
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (messages.isEmpty() && tandemHome != null) TandemWelcome(vm, tandemHome, hasModel) { input = it }
                else if (messages.isEmpty()) {
                    EmptyState(hasModel = hasModel, weather = { WeatherCard(vm) }, recent = chats.filter { !com.aura.agent.agent.Tandem.isHome(vm.appRef, it.id) }.take(3), onOpen = { vm.openChat(it) }, onSuggest = { input = it }, onSetup = { vm.go(Route.Settings) }, panels = vm.extras.panels.collectAsState().value, onPanel = { vm.go(Route.PanelView(it)) }, waiting = vm.extras.scheduled.collectAsState().value.size)
                } else {
                    // the chat's text size (Settings > Answers): every message grows or shrinks with it
                    val scale by vm.extras.chatTextScale.collectAsState()
                    val d = androidx.compose.ui.platform.LocalDensity.current
                    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, d.fontScale * scale)) {
                        MessageList(messages, vm)
                    }
                }
            }
            if (messages.isEmpty() && chat == null) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.clip(PillShape).border(1.dp, A.border, PillShape).clickable { repoPicker = true }.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AIcon(if (pendingRepo.isNotBlank() && pendingRepo == pinnedRepo) R.drawable.ic_pin else R.drawable.ic_branch, tint = if (pendingRepo.isBlank()) A.dim else A.accent, size = 16.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(if (pendingRepo.isBlank()) stringResource(R.string.choose_repository) else pendingRepo, color = if (pendingRepo.isBlank()) A.dim else A.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 240.dp))
                        Spacer(Modifier.width(4.dp))
                        AIcon(R.drawable.ic_chevron_down, tint = A.dim, size = 14.dp)
                    }
                }
            }
            val mention = remember(input) { Regex("(?:^|\\s)@([A-Za-z0-9-]*)$").find(input) }
            if (mention != null) {
                val q = mention.groupValues[1]; val lib = vm.appRef.extras.skillLibrary.collectAsState().value
                val list by produceState(emptyList<com.aura.agent.data.SkillLibrary.Pick>(), q, lib) {
                    value = withContext(Dispatchers.Default) { com.aura.agent.data.SkillLibrary.picks(vm.store.allSkills(), if (lib) com.aura.agent.data.SkillLibrary.entries(vm.appRef) else emptyList(), q) }
                }
                if (list.isNotEmpty()) SkillPopup(list, q, vm.store.skillsOff.collectAsState().value) { sk ->
                    input = input.substring(0, mention.range.last + 1 - mention.groupValues[1].length) + sk.name + " "
                }
            }
            val slash = remember(input) { com.aura.agent.agent.SlashCommands.suggest(input) }
            if (slash.isNotEmpty()) SlashPopup(slash) { p -> input = "/" + p.name + " " }
            val voiceErr by vm.voice.error.collectAsState()
            if (voiceErr.isNotBlank()) Text(voiceErr, color = A.danger, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp).clickable { vm.voice.error.value = "" })
            val dErr by vm.dictation.error.collectAsState()
            if (dErr.isNotBlank()) Text(dErr, color = A.danger, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp).clickable { vm.dictation.error.value = "" }.testTag("dictation-error"))
            val dLast by vm.dictation.last.collectAsState()
            dLast?.takeIf { it.enhanced && it.shown != it.raw && input.contains(it.shown) }?.let { r ->
                Text(stringResource(R.string.show_original), color = A.accent, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp).clickable { input = input.replace(r.shown, r.raw); vm.dictation.last.value = null }.testTag("voice-original"))
            }
            val notice by vm.notice.collectAsState()
            if (notice.isNotBlank()) Text(notice, color = A.accent, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp).clickable { vm.notice.value = "" }.testTag("notice"))
            if (attachMsg.isNotBlank()) Text(attachMsg, color = A.danger, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp).clickable { vm.attachMsg.value = "" })
            // messages typed while the AI works wait in the message box (like a queue): send now, edit or remove them
            val queuedNow by vm.runner.queued.collectAsState()
            val queueItems = remember(messages, queuedNow, currentId) {
                queuedNow[currentId].orEmpty().mapIndexed { i, t -> MainVM.QueueItem("q:$i", t, true) } +
                    messages.filter { it.role == "user" && (it.toolName == com.aura.agent.agent.SandboxWindow.QUEUED || it.toolName == com.aura.agent.agent.SandboxWindow.GIVEN) }
                        .map { MainVM.QueueItem(it.id, it.content, it.toolName == com.aura.agent.agent.SandboxWindow.QUEUED) }
            }
            // commands the sandbox agent left running in this chat, and the wake-ups it asked for: "2 running tasks"
            val bgJobs by vm.bgJobs.collectAsState()
            val scheduled by vm.scheduled.collectAsState()
            val mySchedules = remember(scheduled, currentId) { scheduled.filter { it.chatId == currentId } }
            LaunchedEffect(currentId, remoteBusy) {
                vm.bgJobs.value = emptyList()
                while (currentId != null) {
                    val any = vm.refreshBgJobs()
                    kotlinx.coroutines.delay(if (any || remoteBusy) 4_000 else 30_000)
                }
            }
            // the chat's task list (the AI's plan for long work and the user's own tasks): one line, tap for the Tasks sheet
            val chatTasks by remember(currentId) { currentId?.let { vm.appRef.tasks.flow(it) } ?: kotlinx.coroutines.flow.flowOf(emptyList()) }
                .collectAsState(initial = currentId?.let { vm.appRef.tasks.of(it) }.orEmpty())
            TaskStrip(chatTasks, running || remoteBusy) { taskSheet = true }
            // the Company at work: tickets done, who works on what, Pause and Resume
            CompanyStrip(vm, currentId)
            IrisStrip(currentId)
            // work handed over from this chat, or, in a chat that carries such work, where it came from
            TandemStrip(vm, currentId)
            CanvasStrip(vm, currentId)
            // the browser a sandbox task is using: live, and the user can take it over
            BrowserStrip(vm, currentId) { browserSheet = true }
            val offlineWaiting by vm.extras.offlineChats.collectAsState()
            if (currentId != null && currentId in offlineWaiting) Text(
                "No network: your message is saved and goes out by itself when the phone is online again.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp,
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 3.dp).testTag("offline-wait"),
            )
            val runningCount = bgJobs.count { it.running } + mySchedules.size
            var tasksSheet by remember { mutableStateOf(false) }
            if (runningCount > 0 || (tasksSheet && bgJobs.isNotEmpty())) {
                Text(
                    if (runningCount == 1) "1 running task" else "$runningCount running tasks",
                    color = A.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(start = 22.dp, top = 2.dp, bottom = 2.dp).clip(RoundedCornerShape(8.dp)).clickable { tasksSheet = true }.padding(horizontal = 4.dp, vertical = 4.dp).testTag("running-tasks"),
                )
            }
            val editingMsg by vm.editing.collectAsState()
            val improved by vm.improved.collectAsState()
            val improving by vm.improving.collectAsState()
            if (editingMsg != null) Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp).testTag("editing-banner"), verticalAlignment = Alignment.CenterVertically,
            ) {
                AIcon(R.drawable.ic_edit, tint = A.accent, size = 15.dp)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("Editing your message", color = A.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text("Sending replaces it and the replies after it", color = A.dim, fontSize = 11.sp)
                }
                Text("Cancel", color = A.accent, fontSize = 13.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.cancelEdit(); input = "" }.padding(8.dp).testTag("edit-cancel"))
            }
            improved?.takeIf { input == it.second }?.let { (orig, _) ->
                Text("Improved by AI · Show original", color = A.accent, fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp).clickable { input = orig; vm.improved.value = null }.testTag("improve-original"))
            }
            // more than one sandbox and a task needs one: which (free / busy shown), or type the answer
            SandboxQuestion(vm, currentId)
            if (tasksSheet) RunningTasksSheet(bgJobs, mySchedules, onStop = { vm.stopBgJob(it) }, onCancelCheck = { vm.cancelScheduled(it) }) { tasksSheet = false }
            val spent = auraSpent(remember(providers, activeProvider, auto) { vm.store.onAura() && vm.store.candidates().singleOrNull()?.first?.id == com.aura.agent.net.AuraOne.ID || !auto && vm.store.onAura() })
            if (spent) Text(com.aura.agent.net.AuraRouter.shared?.exhaustedText().orEmpty(), color = A.danger, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp).testTag("quota-spent"))
            Composer(
                blocked = spent,
                value = input, onValue = { input = it }, running = running || remoteBusy, modelLabel = modelLabel,
                queued = queueItems, onQueueSendNow = { vm.sendQueuedNow() }, onQueueRemove = { vm.unqueue(it, edit = false) }, onQueueEdit = { vm.unqueue(it, edit = true) },
                onImprove = { vm.improvePrompt(input) }, improving = improving,
                attachments = pending, onRemoveAttachment = vm::removePending,
                onPickImages = { pickImages.launch("image/*") }, onPickFiles = { pickFiles.launch("*/*") },
                mode = runMode, plan = planOn, onPlan = { vm.setPlan(it) },
                team = teamLabel, onTeam = { if (activeTeam == com.aura.agent.agent.Iris.ID) irisSheet = true else teamSheet = true },
                onModel = { picker = true }, gameDev = gameActive,
                // sending while the mic listens ends listening and takes the words still being heard along; nothing is ever sent without this tap
                onSend = { val rest = vm.dictation.endForSend(); vm.send(if (rest.isBlank()) input else (input.trimEnd() + " " + rest).trim()); input = "" }, onStop = { if (remoteBusy && !running) vm.cloudStopWaiting() else vm.stop() },
                micState = dState, partial = dPartial, level = dLevel,
                onMicCancel = { input = dropDictated(input, vm.dictation.cancel()) }, onMicStop = { vm.dictation.stop() },
                onMic = {
                    val has = androidx.core.content.ContextCompat.checkSelfPermission(appCtxMic, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    if (dState == com.aura.agent.agent.DictationState.Listening) vm.dictation.stop()
                    else if (has) startDictation() else micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
                },
            )
        }
    }

    val intro by vm.gameIntro.collectAsState()
    if (intro && !picker) GameDevIntro { vm.gameIntro.value = false }
    if (lessonsDialog) GameLessonsDialog(gameLessons, { vm.store.removeGameLesson(it) }) { lessonsDialog = false }

    if (repoPicker) RepoPicker(vm, attach = addRepoMode, createFirst = newRepoFirst, attached = vm.repoList(chat)) { repoPicker = false; addRepoMode = false; newRepoFirst = false }
    if (foldersSheet) FoldersSheet(vm) { foldersSheet = false }
    if (voiceDialog) ChatVoiceDialog(vm) { voiceDialog = false }
    if (notesDialog) NotesDialog(vm) { notesDialog = false }
    if (workDialog) WorkSummaryDialog(vm) { workDialog = false }
    currentId?.takeIf { browserSheet }?.let { id -> LiveBrowserSheet(vm, id) { browserSheet = false } }
    currentId?.takeIf { taskSheet }?.let { id ->
        TasksSheet(vm, id, running || remoteBusy, onContinue = { taskSheet = false; vm.send("Continue with the open tasks in this chat's task list.") }) { taskSheet = false }
    }
    if (usageDialog) UsageDialog(vm) { usageDialog = false }
    if (contextDialog) ContextDialog(vm) { contextDialog = false }
    if (moveDialog) MoveToProjectDialog(vm, { projectDialog = com.aura.agent.data.ProjectInfo("", "") }) { moveDialog = false }
    projectDialog?.let { ProjectDialog(vm, it) { projectDialog = null } }
    val priceFilter by vm.extras.priceFilter.collectAsState()
    if (picker) ModelPicker(
        providers = providers, activeProvider = activeProvider, activeModel = activeModel, auto = auto,
        onAuto = { vm.store.setAuto(true); picker = false },
        priceFilter = priceFilter, onPriceFilter = { vm.extras.setPriceFilter(it) },
        mode = if (gameActive) gameEffort else thinkMode, onMode = { if (gameActive) vm.store.setGameEffort(it) else vm.store.setThinkMode(it) }, gameChat = gameActive, plan = planOn, onPlan = { vm.setPlan(it) },
        core = coreOn, coreReady = coreReady, onCore = { vm.store.setCoreCode(it) }, game = gameOn, onGame = { vm.store.setGameDev(it); if (it) vm.gameIntro.value = true }, lessons = gameLessons.size, onLessons = { lessonsDialog = true },
        irisOn = activeTeam == com.aura.agent.agent.Iris.ID, irisStrong = remember(providers, activeProvider, activeModel, auto, iris) { com.aura.agent.agent.Iris.strongLabel(vm.store, iris) },
        irisQuick = remember(providers, activeProvider, activeModel, auto, iris) { com.aura.agent.agent.Iris.quickLabel(vm.store, iris) },
        onIris = { vm.extras.setActiveTeam(if (it) com.aura.agent.agent.Iris.ID else "") }, onIrisModels = { irisSheet = true },
        team = teamLabel?.takeIf { activeTeam != com.aura.agent.agent.Iris.ID }, teamSize = remember(activeTeam, myTeams, providers, company) {
            if (activeTeam == com.aura.agent.agent.Company.ID) company.seats.size else com.aura.agent.agent.Teams.resolve(activeTeam, myTeams, vm.store)?.members?.size ?: 0
        },
        teamLead = remember(activeTeam, myTeams, providers, company) {
            if (activeTeam == com.aura.agent.agent.Company.ID) "the CEO (" + com.aura.agent.agent.Company.ceoLabel(company, vm.store) + ")"
            else com.aura.agent.agent.Teams.resolve(activeTeam, myTeams, vm.store)?.let { com.aura.agent.agent.Teams.leadOf(it, vm.store)?.second }
        },
        onTeam = { picker = false; teamSheet = true },
        onPick = { p, m -> vm.store.select(p, m); picker = false },
        onDismiss = { picker = false }, onSetup = { picker = false; vm.go(Route.Settings) },
    )
    if (teamSheet) TeamSheet(vm) { teamSheet = false }
    if (irisSheet) IrisSheet(vm) { irisSheet = false }
}

// ---------------------------------------------------------------- messages

@Composable
private fun MessageList(messages: List<MessageEntity>, vm: MainVM) {
    // the typing effect is for answers that arrive while the chat is open; what was there when it opened shows whole
    val typingOn by vm.store.typingEffect.collectAsState()
    val atOpen = remember(messages.firstOrNull()?.chatId) { messages.mapTo(HashSet()) { it.id } }
    val liveState = vm.runner.live.collectAsState()
    val thinkLiveState = vm.runner.liveThink.collectAsState()
    val voiceState = vm.voice.state.collectAsState()
    val running by vm.running.collectAsState()
    val planOn by vm.planOn.collectAsState()
    val status by vm.runner.status.collectAsState()
    val statusDetail by vm.runner.statusDetail.collectAsState()
    val reversed = remember(messages) { messages.asReversed() }
    // long-press on a message you sent
    val clip = LocalClipboardManager.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var selectText by remember { mutableStateOf<String?>(null) }
    val onUser: (UserAction, MessageEntity) -> Unit = { act, msg ->
        when (act) {
            UserAction.COPY -> { clip.setText(AnnotatedString(msg.content)); vm.notice.value = "Message copied" }
            UserAction.SELECT -> selectText = msg.content
            UserAction.EDIT -> vm.startEdit(msg)
            UserAction.IMPROVE -> vm.improvePrompt(msg.content, edit = msg)
            // from an error: the message it answered
            UserAction.RETRY -> (if (msg.role == "user") msg else messages.lastOrNull { it.role == "user" && it.createdAt <= msg.createdAt })?.let { vm.retryFrom(it) }
            UserAction.BRANCH -> vm.branchFrom(msg)
            UserAction.SHARE -> runCatching {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, msg.content)
                ctx.startActivity(android.content.Intent.createChooser(send, null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
    selectText?.let { SelectTextDialog(it) { selectText = null } }
    // the sheet of one folded run of steps: only that run, titled the way the chat line reads
    var summaryStep by rememberSaveable { mutableStateOf<String?>(null) }
    summaryStep?.let { sid ->
        val items = remember(messages, sid) { summaryItems(messages, sid) }
        if (items.isEmpty()) summaryStep = null else SummarySheet(items, liveState.value) { summaryStep = null }
    }
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val atBottom by remember { derivedStateOf { state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset < 120 } }
    // sending a message brings the list back to the newest message, then the user can scroll freely again
    val lastUserId = messages.lastOrNull { it.role == "user" }?.id
    LaunchedEffect(lastUserId) { if (lastUserId != null) { state.animateScrollToItem(0); state.scrollToItem(0) } }   // the second one: an answer may have come in below while the list was sliding
    // Cloud Agent Gateway: while this chat is open and a cloud answer is pending, ask for it every 2 seconds; nothing runs once the screen is left
    val cloudWaiting = messages.any { it.role == "switch" && (it.toolName == "gateway" || it.toolName == "window") }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(cloudWaiting) {
        if (cloudWaiting) owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) { runCatching { vm.cloudPoll() }; kotlinx.coroutines.delay(2000) }
        }
    }
    // a reader who is at the bottom stays at the bottom when a newer message (an answer, a tool step) arrives instead of being left one item up;
    // the line "Thinking" counts too, else the answer after it finds the reader no longer at the bottom
    val stuckToBottom = rememberUpdatedState(atBottom)
    val newestId = messages.lastOrNull()?.id
    LaunchedEffect(newestId, running) { if (newestId != null && stuckToBottom.value) state.scrollToItem(0) }
    val cps by vm.checkpointTurns.collectAsState()
    var confirmTurn by remember { mutableStateOf<String?>(null) }
    // the final answer of each turn that changed something gets a "Restore checkpoint" button
    val restoreFor = remember(messages, cps) {
        val map = HashMap<String, String>()
        var turn = ""
        messages.forEachIndexed { i, m ->
            if (m.role == "user") turn = m.id
            val next = messages.getOrNull(i + 1)
            if (m.role == "assistant" && !m.isError && m.toolCalls == null && m.content.isNotBlank() && (next == null || next.role == "user") && cps[turn] != null) map[m.id] = turn
        }
        map
    }
    // copy and read-aloud buttons only under the final answer of a finished turn, not under every progress remark
    // the newest set of suggested next steps stays on screen until the user says something else, and never while the AI is working
    val suggestId = remember(messages, running) {
        val i = messages.indexOfLast { it.role == "tool" && (it.toolName == "suggest_actions" || it.toolName == com.aura.agent.agent.Ask.TOOL) && !it.isError }
        if (running || i < 0 || messages.drop(i + 1).any { it.role == "user" }) null else messages[i].id
    }
    // an answer that ends with "A) ... B) ... which one?" gets the same card to tap
    val menuId = remember(messages, running) { messages.lastOrNull()?.takeIf { !running && it.role == "assistant" && !it.isError && it.toolCalls == null }?.id }
    val finalIds = remember(messages) {
        val set = HashSet<String>()
        messages.forEachIndexed { i, m ->
            val next = messages.getOrNull(i + 1)
            if (m.role == "assistant" && !m.isError && m.toolCalls == null && m.content.isNotBlank() && (next == null || next.role == "user")) set += m.id
        }
        set
    }
    // a long run of finished tool steps folds into one card, so the chat reads as a conversation instead of a wall of cards
    val liveIds = liveState.value.keys + thinkLiveState.value.keys
    val rowsReversed = remember(messages, liveIds) {
        ChatRow.build(messages.filterNot { it.role == "user" && (it.toolName == com.aura.agent.agent.SandboxWindow.QUEUED || it.toolName == com.aura.agent.agent.SandboxWindow.GIVEN) }, liveIds).asReversed()
    }
    val fetchingState = vm.fetching.collectAsState()
    val fileLinks = remember(vm) { FileLinks(vm::openLink, vm::copyLink, fetchingState) }
    // find in chat: the messages that hold the words, newest first; the current one is scrolled to and lit
    val findQ by vm.findQuery.collectAsState()
    val findAt by vm.findAt.collectAsState()
    val hits = remember(rowsReversed, findQ) { findHits(rowsReversed.map { (it as? ChatRow.One)?.m }, findQ) }
    LaunchedEffect(hits.size) { vm.findTotal.value = hits.size }
    val planItem = planOn && !running && messages.lastOrNull()?.let { it.role == "assistant" && !it.isError && it.content.isNotBlank() } == true
    val litRow = hits.getOrNull(findAt)
    LaunchedEffect(litRow, findQ) { if (litRow != null) runCatching { state.animateScrollToItem(litRow + (if (running) 1 else 0) + (if (planItem) 1 else 0)) } }
    Box(Modifier.fillMaxSize()) {
    androidx.compose.runtime.CompositionLocalProvider(LocalFileLinks provides fileLinks) {
    LazyColumn(
        state = state, reverseLayout = true, modifier = Modifier.fillMaxSize().testTag("messages"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (running) item(key = "thinking") {
            val headline = remember(thinkLiveState.value) { thinkLiveState.value.values.lastOrNull()?.text?.let { com.aura.agent.agent.LiveStatus.headline(it) }.orEmpty() }
            Thinking(if (status == "Thinking" && headline.isNotBlank()) headline else status, statusDetail)
        }
        // messages typed while the agent works wait in the message box (QueueStrip), not in the chat, until the AI reads them
        // plan mode: the plan is on screen and nothing has been changed: offer to start the work
        if (planItem) item(key = "plan-approve") {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                PillButton("Approve and start", { vm.approvePlan() }, modifier = Modifier.testTag("plan-approve"))
                Text("Or reply to change the plan", color = A.dim, fontSize = 12.sp)
            }
        }
        itemsIndexed(rowsReversed, key = { _, r -> r.key }) { i, row -> Box(if (i == litRow) Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(A.accent.copy(alpha = 0.13f)).testTag("find-hit") else Modifier) { if (row is ChatRow.Steps) ToolGroup(row.steps) { summaryStep = row.steps.first().id } else { val m = (row as ChatRow.One).m; MessageItem(m, liveState, thinkLiveState, restoreFor[m.id]?.let { t -> cps[t] ?: 0 }, { restoreFor[m.id]?.let { t -> confirmTurn = t } }, voiceState, vm::shareFile, vm::saveFileToPhone, vm::openPreview, vm::openEditor, showActions = !running && m.id in finalIds, suggestOk = m.id == suggestId || m.id == menuId, onSuggest = { vm.send(it) }, onStop = { vm.cloudStopWaiting() }, onUser = onUser, fresh = typingOn && m.id !in atOpen) { vm.speak(m.id, m.content) } } } }
    }
    }
    AnimatedVisibility(
        visible = !atBottom, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
        enter = fadeIn(tween(150)) + scaleIn(tween(150)), exit = fadeOut(tween(120)) + scaleOut(tween(120)),
    ) {
        Box(
            Modifier.size(42.dp).testTag("scroll-down").glass(CircleShape).border(1.dp, A.border, CircleShape)
                .clickable { scope.launch { state.animateScrollToItem(0) } },
            contentAlignment = Alignment.Center,
        ) { AIcon(R.drawable.ic_chevron_down, tint = A.text, size = 20.dp) }
    }
    }
    confirmTurn?.let { t ->
        AlertDialog(
            onDismissRequest = { confirmTurn = null }, containerColor = A.surface,
            title = { Text("Restore checkpoint?", fontFamily = HeadFont) },
            text = { Text("Zauric puts everything this turn changed back to how it was before: GitHub branches move back (the current state is kept in an aura-backup branch) and files in your codespace are restored.", color = A.dim, fontSize = 14.sp, lineHeight = 20.sp) },
            confirmButton = { TextButton({ vm.restoreTurn(t); confirmTurn = null }) { Text("Restore", color = A.accent) } },
            dismissButton = { TextButton({ confirmTurn = null }) { Text("Cancel", color = A.dim) } },
        )
    }
}

@Composable
private fun MessageItem(m: MessageEntity, live: State<Map<String, String>>, thinkLive: State<Map<String, com.aura.agent.agent.AgentRunner.ThinkLive>>, restoreCount: Int?, onRestore: () -> Unit, voice: State<com.aura.agent.agent.VoiceState>, onShare: (Attachment) -> Unit, onSave: (Attachment) -> Unit, onPreview: (Attachment) -> Unit, onEdit: (Attachment) -> Unit, showActions: Boolean = true, suggestOk: Boolean = false, onSuggest: (String) -> Unit = {}, onStop: () -> Unit = {}, onUser: (UserAction, MessageEntity) -> Unit = { _, _ -> }, fresh: Boolean = false, onSpeak: () -> Unit) {
    when (m.role) {
        "user" -> if (m.toolName == com.aura.agent.agent.SandboxWindow.QUEUED || m.toolName == com.aura.agent.agent.SandboxWindow.GIVEN) {
            Column(Modifier.fillMaxWidth().alpha(0.65f).testTag("queued"), horizontalAlignment = Alignment.End) {
                UserBubble(m.content, remember(m.attachments) { Attachments.parse(m.attachments) })
                Text(if (m.toolName == com.aura.agent.agent.SandboxWindow.GIVEN) "Queued: the AI reads it after the current step" else "Queued: sent when the current task ends",
                    color = A.dim, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp, end = 6.dp))
            }
        } else UserBubble(m.content, remember(m.attachments) { Attachments.parse(m.attachments) }, sentAt = m.createdAt) { onUser(it, m) }
        "assistant" -> {
            val streaming = live.value[m.id]
            val tl = thinkLive.value[m.id]
            // a reply whose reasoning tags were split across steps (an old message, or one streaming now): the reasoning goes to the
            // card and no stray <think> or </think> ever shows in the answer
            val raw = streaming ?: m.content
            val (text, tagThought) = remember(raw) { if (m.isError) raw to null else com.aura.agent.net.ThinkSplit.whole(raw) }
            // a new answer is typed out letter by letter, with a caret at the end until it is complete
            val (typed, typing) = typedText(m.id, text, animate = fresh && !m.isError, streaming = streaming != null)
            val thought = listOfNotNull((tl?.text ?: m.thinking)?.ifBlank { null }, tagThought).joinToString("\n\n")
            if (text.isBlank() && thought.isBlank() && tl == null) return
            // one Column so the card always sits above the answer (a lazy item with several children is laid out in reverse in this reversed list)
            Column(Modifier.fillMaxWidth()) {
            if (thought.isNotBlank() || tl != null) ThinkingCard(thought, tl?.startedAt, if (tl != null && streaming == null) 0L else m.thinkMs, answering = streaming != null)
            if (text.isBlank()) return@Column
            val menu = remember(text, suggestOk) { if (suggestOk && !typing) com.aura.agent.agent.Ask.menu(text) else null }
            if (m.isError) ErrorRow(text) { onUser(UserAction.RETRY, m) } else if (menu == null || menu.before.isNotBlank()) AssistantText(if (typing) typed + Typewriter.CARET else menu?.before ?: text, showActions = streaming == null && showActions && !typing, restoreCount = restoreCount, onRestore = onRestore, msgId = m.id, voice = voice, onSpeak = onSpeak)
            menu?.let { Spacer(Modifier.height(10.dp)); AskCard(null, it.options, onSuggest) }
            }
        }
        "note" -> {}
        "switch" -> if (m.toolName == "gateway" || m.toolName == "window") LiveWorkRow(m.content, m.createdAt, onStop) else Text(m.content, color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp))
        "summary" -> SummaryRow(m)
        else -> if (m.toolName == com.aura.agent.agent.Ask.TOOL && !m.isError && !m.content.startsWith("ERROR")) {
            val q = remember(m.toolArgs) { com.aura.agent.agent.Ask.parse(m.toolArgs) }
            if (q != null) { if (suggestOk) AskCard(q.text, q.options, onSuggest) else Text(q.text, color = A.dim, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.testTag("ask-done")) }
        } else if (m.toolName == "suggest_actions") { if (suggestOk) SuggestedActions(m, onSuggest) } else if (m.toolName == com.aura.agent.agent.Tandem.HAND && !m.isError && !m.content.startsWith("ERROR")) TandemInChat(m) else ToolStep(m, live, onShare, onSave, onPreview, onEdit)
    }
}

/**
 * The model's reasoning as one slim inline row: a 2dp muted cyan bar, a pulsing dot while it streams (a small spark when done),
 * "Thinking" or "Thought for Ns" in small gray text and an arrow. Tap to open the muted reasoning text; it opens by itself while
 * the model thinks (when the user has not closed it) and folds away as soon as the answer starts, so the chat stays clean.
 */
@Composable
private fun ThinkingCard(text: String, startedAt: Long?, doneMs: Long, answering: Boolean) {
    val thinkingNow = startedAt != null && !answering && doneMs == 0L
    var userChoice by rememberSaveable(startedAt, doneMs) { mutableStateOf<Boolean?>(null) }
    val open = userChoice ?: false
    LaunchedEffect(answering) { if (answering) userChoice = null }   // the answer started: fold the reasoning away
    var secs by remember { mutableStateOf(0L) }
    if (thinkingNow) LaunchedEffect(startedAt) { while (true) { secs = (System.currentTimeMillis() - startedAt!!) / 1000; kotlinx.coroutines.delay(500) } }
    val label = if (thinkingNow) "Thinking" else if (doneMs > 0 || secs > 0) "Thought for ${maxOf(1L, if (doneMs > 0) doneMs / 1000 else secs)}s" else "Thought process"
    val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "think-pulse")
    val alpha by pulse.animateFloat(0.25f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(700), androidx.compose.animation.core.RepeatMode.Reverse), label = "think-alpha")
    val turn by androidx.compose.animation.core.animateFloatAsState(if (open) 180f else 0f, label = "think-arrow")
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(vertical = 2.dp).testTag("thinking-card")) {
        Box(Modifier.width(2.dp).fillMaxHeight().clip(RoundedCornerShape(1.dp)).background(A.think.copy(alpha = 0.7f)))
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth().clickable { userChoice = !open }.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (thinkingNow) Box(Modifier.size(6.dp).clip(CircleShape).background(A.think.copy(alpha = alpha)))
                else AIcon(R.drawable.ic_sparkle, tint = A.think, size = 11.dp)
                Spacer(Modifier.width(8.dp))
                Text(label, color = A.dim, fontSize = 12.sp, modifier = Modifier.testTag("thinking-label"))
                Spacer(Modifier.width(4.dp))
                AIcon(R.drawable.ic_chevron_down, tint = A.dim.copy(alpha = 0.7f), size = 12.dp, modifier = Modifier.rotate(turn))
            }
            androidx.compose.animation.AnimatedVisibility(open) {
                Text(text.ifBlank { "..." }, color = A.dim.copy(alpha = 0.85f), fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 8.dp, bottom = 6.dp).heightIn(max = 320.dp).verticalScroll(rememberScrollState()).testTag("thinking-text"))
            }
        }
    }
    Spacer(Modifier.height(4.dp))
}

/**
 * A task running in the sandbox or the cloud: three moving bubbles and one line that says
 * what the AI is doing right now ("Planning the file layout", "Running npm test"), which glides to the next line as the work moves
 * on, the time it has been going, and Stop. Waiting for signal is a quiet cloud instead of the bubbles.
 */
@Composable
private fun LiveWorkRow(text: String, since: Long, onStop: () -> Unit) {
    val waiting = text.startsWith("Waiting for signal") || text.startsWith("Sending")
    var secs by remember { mutableStateOf(0L) }
    LaunchedEffect(since) { while (true) { secs = ((System.currentTimeMillis() - since) / 1000).coerceAtLeast(0); kotlinx.coroutines.delay(1000) } }
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("live-work"), verticalAlignment = Alignment.Top) {
        if (waiting) AIcon(R.drawable.ic_cloud, tint = A.dim, size = 20.dp, modifier = Modifier.padding(top = 1.dp))
        else ThinkingBubbles(Modifier.padding(top = 1.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            StatusLine(text, color = if (waiting) A.dim else A.text)
            if (secs >= 3) Text(if (secs < 60) "${secs}s" else "${secs / 60}m ${secs % 60}s", color = A.dim, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
        }
        Spacer(Modifier.width(6.dp))
        Text("Stop", color = A.text, fontSize = 12.sp, modifier = Modifier.clip(PillShape).border(1.dp, A.border, PillShape).clickable(onClick = onStop).padding(horizontal = 12.dp, vertical = 5.dp).testTag("cloud-stop"))
    }
}

/** The cloud is working on the answer (or waiting for the phone's network): one thin line with a small floating cloud, not an error. */
@Composable
private fun CloudWaitRow(text: String, onStop: () -> Unit) {
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "cloud")
    val lift by t.animateFloat(0f, -3f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1100, easing = androidx.compose.animation.core.FastOutSlowInEasing), androidx.compose.animation.core.RepeatMode.Reverse), label = "lift")
    val glow by t.animateFloat(0.45f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1100), androidx.compose.animation.core.RepeatMode.Reverse), label = "glow")
    val wave by t.animateFloat(0f, 3f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1200, easing = androidx.compose.animation.core.LinearEasing)), label = "wave")
    Row(Modifier.clip(CircleShape).border(1.dp, A.border, CircleShape).padding(start = 10.dp, end = 4.dp).height(30.dp).testTag("cloud-wait"), verticalAlignment = Alignment.CenterVertically) {
        AIcon(R.drawable.ic_cloud, tint = A.accent, size = 16.dp, modifier = Modifier.graphicsLayer { translationY = lift.dp.toPx(); alpha = glow })
        Spacer(Modifier.width(7.dp))
        Text(text.removeSuffix("..."), color = A.dim, fontSize = 12.sp, maxLines = 1)
        Spacer(Modifier.width(3.dp))
        repeat(3) { i ->
            val on = (wave.toInt() == i)
            Box(Modifier.padding(horizontal = 1.5.dp).size(3.dp).clip(CircleShape).background(if (on) A.accent else A.border))
        }
        Spacer(Modifier.width(2.dp))
        Text("Stop", color = A.dim, fontSize = 12.sp, modifier = Modifier.clip(PillShape).clickable(onClick = onStop).padding(horizontal = 8.dp, vertical = 5.dp).testTag("cloud-stop"))
    }
}

/** A question only the user can answer: tap an answer, or type an own one below. */
@Composable
private fun AskCard(question: String?, options: List<com.aura.agent.agent.Ask.Option>, onTap: (String) -> Unit) {
    val shape = RoundedCornerShape(24.dp); val line = if (A.airy) A.glassLine else A.border
    Column(Modifier.fillMaxWidth().clip(shape).background(if (A.airy) A.answerFill else A.surface).border(1.dp, line, shape).padding(14.dp).testTag("ask-card"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        question?.let { Text(it, color = A.text, fontFamily = HeadFont, fontSize = 19.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 4.dp)) }
        options.forEach { o ->
            val r = RoundedCornerShape(16.dp)
            Row(Modifier.fillMaxWidth().clip(r).background(if (o.best) A.accent else A.bubble).clickable { onTap(o.label) }.padding(horizontal = 16.dp, vertical = 13.dp).testTag("ask-option"), verticalAlignment = Alignment.CenterVertically) {
                Text(o.label, color = if (o.best) A.onAccent else A.text, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.weight(1f))
                AIcon(R.drawable.ic_chevron_right, tint = if (o.best) A.onAccent else A.dim, size = 16.dp)
            }
        }
        Text("Or type your own answer below.", color = A.dim, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp))
    }
}

/** One-tap next steps the AI offered: tapping one sends its text as the next message. Only the newest set is shown, and only until something else is said. */
@Composable
private fun SuggestedActions(m: MessageEntity, onTap: (String) -> Unit) {
    val actions = remember(m.toolArgs) { com.aura.agent.agent.ToolsNotes.parseActions(m.toolArgs) }
    if (actions.isEmpty()) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("suggested-actions"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        actions.forEach { (label, text) ->
            Text(label, color = A.accent, fontSize = 14.sp, maxLines = 1,
                modifier = Modifier.clip(PillShape).border(1.dp, A.accent.copy(alpha = 0.6f), PillShape).clickable { onTap(text) }.padding(horizontal = 16.dp, vertical = 9.dp).testTag("suggested-action"))
        }
    }
}

/**
 * Context compaction, shown like a professional tool would: a quiet card that says the earlier part of the chat was condensed, how
 * many messages went into it and how much room it freed (with a small before/after bar), and opens to the summary the AI now works from.
 */
@Composable
private fun SummaryRow(m: MessageEntity) {
    var open by remember { mutableStateOf(false) }
    val meta = remember(m.toolArgs) { runCatching { com.aura.agent.net.AppJsonLenient.parseToJsonElement(m.toolArgs.orEmpty()) as? kotlinx.serialization.json.JsonObject }.getOrNull() }
    fun n(k: String) = (meta?.get(k) as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() ?: 0
    val count = n("count"); val before = n("before"); val after = n("after")
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().clip(shape).border(1.dp, A.border, shape).clickable { open = !open }.padding(horizontal = 14.dp, vertical = 11.dp).testTag("compact-card")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(A.accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                AIcon(R.drawable.ic_chip, tint = A.accent, size = 16.dp)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Context compacted", color = A.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                val detail = buildList {
                    if (count > 0) add("$count earlier messages summarized")
                    if (before > 0 && after in 1 until before) add("~${com.aura.agent.agent.ContextMeter.format(before)} → ~${com.aura.agent.agent.ContextMeter.format(after)} tokens")
                }.joinToString(" · ").ifBlank { "Earlier messages were summarized to free up context" }
                Text(detail, color = A.dim, fontSize = 11.sp, lineHeight = 15.sp)
            }
            val turn by animateFloatAsState(if (open) 90f else 0f, label = "chev")
            AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 16.dp, modifier = Modifier.graphicsLayer { rotationZ = turn })
        }
        if (before > 0 && after in 1 until before) {
            Box(Modifier.padding(top = 9.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(A.border)) {
                Box(Modifier.fillMaxWidth((after.toFloat() / before).coerceIn(0.03f, 1f)).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(A.accent))
            }
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(top = 10.dp)) {
                Text("What the AI keeps from earlier", color = A.dim, fontSize = 11.sp, modifier = Modifier.padding(bottom = 4.dp))
                Markdown(m.content)
            }
        }
    }
}

enum class UserAction { COPY, SELECT, EDIT, IMPROVE, RETRY, BRANCH, SHARE }

/** A message you sent. Long-press: when it was sent, copy, select text, edit, improve the prompt, retry from it, share. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UserBubble(text: String, attachments: List<Attachment>, sentAt: Long = 0L, onAction: ((UserAction) -> Unit)? = null) {
    val accent = A.accent
    val styled = remember(text, accent) {
        androidx.compose.ui.text.buildAnnotatedString {
            var last = 0
            Regex("(?<![\\w@])@[a-z0-9][a-z0-9-]*").findAll(text).forEach { m ->
                append(text.substring(last, m.range.first))
                withStyle(androidx.compose.ui.text.SpanStyle(color = accent, fontWeight = FontWeight.Medium)) { append(m.value) }
                last = m.range.last + 1
            }
            append(text.substring(last))
        }
    }
    var menu by remember { mutableStateOf(false) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (attachments.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            attachments.forEach { a ->
                if (a.kind == "image") Thumb(a, 120.dp)
                else Row(
                    Modifier.clip(RoundedCornerShape(12.dp)).background(A.bubble).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AIcon(R.drawable.ic_file, tint = A.accent, size = 18.dp); Spacer(Modifier.width(8.dp))
                    Column { Text(a.name, color = A.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp)); Text(Attachments.human(a.size), color = A.dim, fontSize = 11.sp) }
                }
            }
        }
        if (text.isNotBlank()) Box {
            val shape = if (A.airy) RoundedCornerShape(22.dp) else RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp)
            Box(
                Modifier.widthIn(max = 330.dp).clip(shape).background(if (menu) A.border else A.userFill).border(1.dp, A.glassLine, shape)
                    .then(if (onAction == null) Modifier else Modifier.combinedClickable(onClick = {}, onLongClick = { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); menu = true }))
                    .padding(horizontal = 16.dp, vertical = 11.dp).testTag("user-bubble")
            ) {
                if (onAction == null) SelectionContainer { Text(styled, color = A.text, fontSize = 16.sp, lineHeight = 24.sp) }
                else Text(styled, color = A.text, fontSize = 16.sp, lineHeight = 24.sp)
            }
            if (onAction != null) AuraMenu(menu, { menu = false }, modifier = Modifier.testTag("user-menu")) {
                if (sentAt > 0) Text(sentLabel(sentAt), color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                if (sentAt > 0) HorizontalDivider(color = A.border)
                @Composable fun item(label: String, icon: Int, act: UserAction, tag: String, sub: String? = null) =
                    AuraMenuItem(label, icon, { menu = false; onAction(act) }, Modifier.testTag(tag), sub = sub)
                item("Copy message", R.drawable.ic_copy, UserAction.COPY, "menu-copy")
                item("Select text", R.drawable.ic_select, UserAction.SELECT, "menu-select")
                item("Edit", R.drawable.ic_edit, UserAction.EDIT, "menu-edit")
                item("Improve prompt", R.drawable.ic_sparkle, UserAction.IMPROVE, "menu-improve", "Same request, written clearer")
                item("Retry from here", R.drawable.ic_refresh, UserAction.RETRY, "menu-retry", "Sends it again; later replies are replaced")
                item("Branch from here", R.drawable.ic_branch, UserAction.BRANCH, "menu-branch-here", "A new chat up to this point, this message ready to change")
                item("Share", R.drawable.ic_share, UserAction.SHARE, "menu-share")
            }
        }
    }
}

/** "Sent today, 8:19 pm", "Sent yesterday, 7:02 am" or "Sent 12 Dec, 8:19 pm" */
private fun sentLabel(at: Long): String {
    val today = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    val time = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(java.util.Date(at)).lowercase()
    return when {
        at >= today -> "Sent today, $time"
        at >= today - 86_400_000L -> "Sent yesterday, $time"
        else -> "Sent " + java.text.SimpleDateFormat("d MMM, ", java.util.Locale.getDefault()).format(java.util.Date(at)) + time
    }
}

/** The whole message, free to select any part of it */
@Composable
private fun SelectTextDialog(text: String, onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismiss, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxWidth(0.94f).heightIn(max = 620.dp).tapEndsSelection().glass(RoundedCornerShape(24.dp)).padding(20.dp).testTag("select-dialog")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Select text", color = A.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                IconBtn(R.drawable.ic_close, onDismiss, tint = A.dim, size = 36.dp, modifier = Modifier.testTag("select-close"))
            }
            Text("Long-press and drag to select any part", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 10.dp))
            SelectionContainer(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(text, color = A.text, fontSize = 16.sp, lineHeight = 24.sp)
            }
        }
    }
}

@Composable
private fun AssistantText(text: String, showActions: Boolean, restoreCount: Int? = null, onRestore: () -> Unit = {}, msgId: String = "", voice: State<com.aura.agent.agent.VoiceState>? = null, onSpeak: () -> Unit = {}) {
    val clip = LocalClipboardManager.current
    Column(Modifier.fillMaxWidth()) {
        // over a wallpaper an answer sits on glass, so it reads well whatever is behind it
        val glass = if (A.airy) RoundedCornerShape(22.dp) else RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp)
        Column(if (A.answerFill == androidx.compose.ui.graphics.Color.Transparent) Modifier else Modifier.clip(glass).background(A.answerFill).border(1.dp, A.glassLine, glass).padding(horizontal = 14.dp, vertical = 10.dp)) {
            if (com.aura.agent.agent.ArtifactParse.has(text)) AnswerWithArtifacts(text) else SelectionContainer { Markdown(text) }
        }
        if (showActions) Row(Modifier.padding(top = 4.dp).offset(x = (-8).dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(R.drawable.ic_copy, { clip.setText(AnnotatedString(text)) }, tint = A.dim, size = 36.dp)
            val vs = voice?.value
            val mine = vs != null && vs.id == msgId
            if (mine && vs!!.loading) Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) { PixelTiger(height = 16.dp) }
            else IconBtn(if (mine) R.drawable.ic_stop else R.drawable.ic_speaker, onSpeak, tint = if (mine) A.accent else A.dim, size = 36.dp, modifier = Modifier.testTag("speak"))
            if (restoreCount != null) {
                Spacer(Modifier.width(4.dp))
                Row(
                    Modifier.clip(PillShape).border(1.dp, A.border, PillShape).clickable(onClick = onRestore).padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AIcon(R.drawable.ic_refresh, tint = A.dim, size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("Restore checkpoint", color = A.dim, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun ErrorRow(text: String, onRetry: () -> Unit = {}) {
    val offline = text == com.aura.agent.net.AuraOne.OFFLINE
    val red = if (offline) androidx.compose.ui.graphics.Color(0xFFD98A1F) else A.danger
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, red.copy(alpha = 0.5f), RoundedCornerShape(14.dp)).padding(14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        AIcon(R.drawable.ic_close, tint = red, size = 18.dp, modifier = Modifier.padding(top = 2.dp))
        Spacer(Modifier.width(10.dp))
        Column {
            SelectionContainer { Text(text, color = red, fontSize = 14.sp, lineHeight = 20.sp) }
            if (offline || text == com.aura.agent.net.AuraOne.BUSY) { Spacer(Modifier.height(10.dp)); PillButton("Retry", onRetry, primary = false, icon = R.drawable.ic_refresh, modifier = Modifier.testTag("error-retry")) }
        }
    }
}

@Composable
private fun ToolStep(m: MessageEntity, live: State<Map<String, String>>, onShare: (Attachment) -> Unit, onSave: (Attachment) -> Unit, onPreview: (Attachment) -> Unit, onEdit: (Attachment) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val liveText = live.value[m.id]
    val running = liveText != null
    val label = Tools.label(m.toolName.orEmpty())
    val expanded = open || running
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { open = !open }.padding(horizontal = 2.dp, vertical = 6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (running) PixelTiger(height = 14.dp)
            else AIcon(if (m.isError) R.drawable.ic_close else R.drawable.ic_terminal, tint = if (m.isError) A.danger else A.dim, size = 15.dp)
            Spacer(Modifier.width(10.dp))
            val detail = remember(m.toolArgs) { Tools.detail(m.toolName.orEmpty(), m.toolArgs) }
            Column(Modifier.weight(1f)) {
                Text(if (running) label else com.aura.agent.agent.StepSummary.past(label), color = if (running) A.text else A.dim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (detail.isNotBlank()) Text(detail, color = A.dim.copy(alpha = 0.8f), fontFamily = FontFamily.Monospace, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("step-detail"))
            }
            if (running) Text("Running", color = A.accent, fontSize = 12.sp) else if (m.isError) Text("Failed", color = A.danger, fontSize = 12.sp)
            Spacer(Modifier.width(6.dp))
            AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 14.dp, modifier = Modifier.rotate(if (expanded) 90f else 0f))
        }
        val files = remember(m.attachments) { Attachments.parse(m.attachments) }
        files.forEach { f -> FileCard(f, onShare, onSave, onPreview, onEdit) }
        if (expanded) {
            Spacer(Modifier.height(10.dp))
            val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp, color = A.dim)
            if (!m.toolArgs.isNullOrBlank() && !running) Text(m.toolArgs.take(600), style = mono, modifier = Modifier.padding(bottom = 8.dp))
            Terminal(if (running) liveText.orEmpty().ifBlank { "Starting..." } else m.content, running)
        }
    }
}

/** Chat rows: a single message, or a folded run of finished tool steps. */
internal sealed class ChatRow(val key: String) {
    class One(val m: MessageEntity) : ChatRow(m.id)
    /** [steps] holds the tool steps and the reasoning written between them; the key is the first tool's, so the row stays the same row */
    class Steps(val steps: List<MessageEntity>) : ChatRow("steps-" + steps.first { it.role == "tool" }.id)
    companion object {
        const val MIN_GROUP = 1
        fun build(all: List<MessageEntity>, live: Set<String>): List<ChatRow> {
            // rows that show nothing (the empty turn that only carries the tool calls, a hidden note) are left out: they would break a
            // run of steps into single lines and leave empty gaps between them
            val messages = all.filterNot { hidden(it, live) }
            val out = ArrayList<ChatRow>()
            var i = 0
            while (i < messages.size) {
                val m = messages[i]
                if (!isStep(m) && !isThought(m, live)) { out += One(m); i++; continue }
                var j = i
                while (j < messages.size && (isStep(messages[j]) || isThought(messages[j], live))) j++
                var run = messages.subList(i, j)
                // the step that is running right now stays on its own so its output is visible
                val tail = if (run.last().id in live) run.last() else null
                if (tail != null) run = run.dropLast(1)
                if (run.count { it.role == "tool" } >= MIN_GROUP) out += Steps(run) else run.forEach { out += One(it) }
                if (tail != null) out += One(tail)
                i = j
            }
            return out
        }
        private fun isStep(m: MessageEntity) = m.role == "tool" && m.toolName != "suggest_actions" && (m.toolName != com.aura.agent.agent.Ask.TOOL || m.isError || m.content.startsWith("ERROR")) && Attachments.parse(m.attachments).isEmpty() &&
            (m.toolName != com.aura.agent.agent.Tandem.HAND || m.isError || m.content.startsWith("ERROR"))
        /** a finished turn that only reasoned before its next step: it is read in the run's sheet, not as a line of its own after every step */
        private fun isThought(m: MessageEntity, live: Set<String>) = m.id !in live && m.role == "assistant" && !m.isError && m.content.isBlank() &&
            !m.thinking.isNullOrBlank() && Attachments.parse(m.attachments).isEmpty()
        private fun hidden(m: MessageEntity, live: Set<String>) = m.id !in live && (m.role == "note" ||
            (m.role == "assistant" && !m.isError && m.content.isBlank() && m.thinking.isNullOrBlank() && Attachments.parse(m.attachments).isEmpty()))
    }
}

/**
 * A run of finished steps as one quiet line, the way a coding assistant shows its work: a terminal mark, "Ran 3 commands, read 2 files"
 * (or what a single step did) and an arrow. Tap it for that run's steps, each with its output and the files it changed.
 */
@Composable
private fun ToolGroup(all: List<MessageEntity>, onOpen: () -> Unit) {
    val steps = all.filter { it.role == "tool" }
    val failed = steps.count { it.isError }
    val title = remember(steps.map { it.id }) { com.aura.agent.agent.StepSummary.title(steps.map { it.toolName.orEmpty() to it.toolArgs }) }
    val (added, removed) = remember(steps.map { it.id }) {
        val d = steps.flatMap { st -> com.aura.agent.agent.StepView.diffs(st.toolName.orEmpty(), st.toolArgs) }
        d.sumOf { it.added } to d.sumOf { it.removed }
    }
    // the mark of what the run did most: commands win, else the commonest kind (a web search shows the search mark)
    val mark = remember(steps.map { it.id }) {
        val marks = steps.map { com.aura.agent.agent.StepView.mark(it.toolName.orEmpty()) }
        if (com.aura.agent.agent.StepView.Mark.TERMINAL in marks) com.aura.agent.agent.StepView.Mark.TERMINAL
        else marks.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: com.aura.agent.agent.StepView.Mark.OTHER
    }
    Row(
        Modifier.fillMaxWidth().testTag("step-group").clip(RoundedCornerShape(10.dp)).clickable(onClick = onOpen).padding(vertical = 6.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, A.border, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
            AIcon(markIcon(mark), tint = A.dim, size = 15.dp)
        }
        Spacer(Modifier.width(10.dp))
        Text(title, color = A.dim, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).testTag("step-group-title"))
        if (added > 0) Text("  +$added", color = if (A.dark) androidx.compose.ui.graphics.Color(0xFF8FD69A) else androidx.compose.ui.graphics.Color(0xFF2F7A35), fontSize = 14.sp, maxLines = 1)
        if (removed > 0) Text(" -$removed", color = A.danger, fontSize = 14.sp, maxLines = 1)
        if (failed > 0) Text("  ·  $failed failed", color = A.danger, fontSize = 13.sp, maxLines = 1)
        Spacer(Modifier.width(6.dp))
        AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 16.dp)
    }
}

/** Collapsed-by-default terminal block; follows the output while a command is running. */
@Composable
private fun Terminal(text: String, running: Boolean) {
    val scroll = rememberScrollState()
    LaunchedEffect(text.length, running) { if (running) scroll.scrollTo(scroll.maxValue) }
    Box(Modifier.fillMaxWidth().heightIn(max = 240.dp).clip(RoundedCornerShape(10.dp)).background(A.code)) {
        SelectionContainer {
            Text(
                text.takeLast(8000), color = A.text, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp,
                modifier = Modifier.verticalScroll(scroll).padding(10.dp),
            )
        }
    }
}

@Composable
private fun Thinking(status: String, detail: String = "") {
    // seconds since this step began, so a long step visibly keeps going
    var secs by remember { mutableStateOf(0) }
    LaunchedEffect(status) { secs = 0; while (true) { kotlinx.coroutines.delay(1000); secs++ } }
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("working"), verticalAlignment = Alignment.Top) {
        ThinkingBubbles(Modifier.padding(top = 1.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            StatusLine(status.ifBlank { "Working" })
            // what the step works on (the link, the file, the command), or how a slow network is being retried
            if (detail.isNotBlank()) Text(
                detail, color = if (detail.startsWith("Slow network")) A.think else A.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontFamily = if (detail.startsWith("Slow network")) FontFamily.Default else FontFamily.Monospace,
                modifier = Modifier.padding(top = 3.dp).testTag("working-detail"),
            )
            if (secs >= 8) Text(if (secs < 60) "${secs}s" else "${secs / 60}m ${secs % 60}s", color = A.dim, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp).testTag("working-secs"))
        }
    }
}

/** What the AI is doing right now, in the chat's own text style; a new line glides up in place of the old one. */
@Composable
private fun StatusLine(text: String, modifier: Modifier = Modifier, color: androidx.compose.ui.graphics.Color = A.text) {
    AnimatedContent(
        targetState = text.removeSuffix("..."), modifier = modifier,
        transitionSpec = { (fadeIn(tween(300)) + slideInVertically(tween(300)) { it / 3 }) togetherWith (fadeOut(tween(160)) + slideOutVertically(tween(160)) { -it / 3 }) },
        label = "status",
    ) { line ->
        Text(line, color = color, fontSize = 16.sp, lineHeight = 22.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("live-status"))
    }
}

/** What shows while the AI thinks or works: the pixel tiger ([PixelTiger]), walking on the spot. */
@Composable
fun ThinkingBubbles(modifier: Modifier = Modifier, color: androidx.compose.ui.graphics.Color = A.text, size: androidx.compose.ui.unit.Dp = 22.dp) {
    PixelTiger(modifier, height = size, label = "Working", tag = "thinking-bubbles")
}

// ---------------------------------------------------------------- empty state

@Composable
private fun EmptyState(hasModel: Boolean, onSuggest: (String) -> Unit, onSetup: () -> Unit, panels: List<com.aura.agent.data.PanelMeta> = emptyList(), onPanel: (String) -> Unit = {}, waiting: Int = 0,
    weather: @Composable () -> Unit = {}, recent: List<ChatEntity> = emptyList(), onOpen: (String) -> Unit = {}) {
    val hour = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    val greeting = when { hour < 5 -> "Late night"; hour < 12 -> "Good morning"; hour < 17 -> "Good afternoon"; else -> "Good evening" }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = if (A.sketch) 24.dp else 16.dp),
        verticalArrangement = if (A.sketch) Arrangement.Center else Arrangement.Top, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (A.sketch) {
            if (A.sketch && androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp >= 700) DayHero(hour)
            else AIcon(R.drawable.ic_sparkle, tint = A.accent, size = 44.dp)
            Spacer(Modifier.height(18.dp))
            Text(greeting, color = A.text, fontFamily = HeadFont, fontSize = 32.sp, fontWeight = FontWeight.Normal)
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.chat_empty), color = A.dim, fontSize = 16.sp)
            Spacer(Modifier.height(28.dp))
        } else {
            Spacer(Modifier.height(22.dp))
            Text(greeting, color = A.text, fontFamily = HeadFont, fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Medium, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp))
            Text(stringResource(R.string.chat_empty), color = A.text.copy(alpha = 0.72f), fontSize = 18.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp))
            Spacer(Modifier.height(22.dp))
        }
        if (!hasModel) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).border(1.dp, A.border, RoundedCornerShape(18.dp)).padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.connect_model), color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.connect_model_hint), color = A.dim, fontSize = 14.sp)
                Spacer(Modifier.height(14.dp))
                PillButton(stringResource(R.string.open_settings), onSetup)
            }
        } else {
            listOf(
                "Build a notes app for Android and publish the APK" to R.drawable.art_phone,
                "Create a GitHub repo and set up the build workflow" to R.drawable.art_branch,
                "Fix the failing build in my latest repository" to R.drawable.art_tools,
            ).forEach { (s, art) ->
                // the verb is the button, the rest says what: "Build | a notes app ..."
                if (!A.sketch) Row(
                    Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(RoundedCornerShape(24.dp)).background(A.surface).border(1.dp, if (A.airy) A.glassLine else A.border, RoundedCornerShape(24.dp)).clickable { onSuggest(s) }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(s.substringBefore(' '), color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(if (A.airy) A.answerFill else A.bubble).padding(horizontal = 12.dp, vertical = 8.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(s.substringAfter(' '), color = A.text, fontSize = 15.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f))
                } else Row(
                    Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(RoundedCornerShape(16.dp))
                        .border(1.dp, A.border, RoundedCornerShape(16.dp)).clickable { onSuggest(s) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (A.sketch) { ArtTile(art, 38.dp); Spacer(Modifier.width(12.dp)) }
                    Text(s, color = A.text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 18.dp)
                }
            }
        }
        if (!A.sketch) {
            Spacer(Modifier.height(8.dp)); weather()
            if (recent.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(24.dp)).background(A.surface).border(1.dp, if (A.airy) A.glassLine else A.border, RoundedCornerShape(24.dp)).padding(vertical = 10.dp).testTag("home-recent")) {
                Text("Pick up where you left off", color = A.dim, fontSize = 13.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp))
                recent.forEach { c ->
                    Row(Modifier.fillMaxWidth().clickable { onOpen(c.id) }.padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(c.title, color = A.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 16.dp)
                    }
                }
            }
        }
        // home: the panels you built, and what the AI is waiting to check again
        if (panels.isNotEmpty()) {
            Spacer(Modifier.height(18.dp))
            Text("Your panels", color = A.dim, fontSize = 12.sp, modifier = Modifier.align(Alignment.Start).padding(bottom = 6.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("home-panels"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                panels.sortedByDescending { it.updatedAt }.take(8).forEach { p ->
                    Row(Modifier.clip(PillShape).background(A.bubble).clickable { onPanel(p.id) }.padding(horizontal = 14.dp, vertical = 9.dp).testTag("home-panel"), verticalAlignment = Alignment.CenterVertically) {
                        AIcon(R.drawable.ic_sparkle, tint = A.accent, size = 16.dp); Spacer(Modifier.width(8.dp))
                        Text(p.title, color = A.text, fontSize = 14.sp, maxLines = 1)
                    }
                }
            }
        }
        if (waiting > 0) Text("$waiting check(s) waiting: the AI will look again by itself.", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(top = 14.dp).testTag("home-waiting"))
        Spacer(Modifier.height(12.dp))
    }
}

/** Home, Chat and Projects: one pill at the top, the page you are on dark inside it (lighter glass at night) */
@Composable
private fun HomeTabs(at: Int, chatReady: Boolean, onPick: (Int) -> Unit) = Row(Modifier.clip(PillShape).background(if (A.airy) A.surface else A.bubble).padding(3.dp)) {
    listOf("Home", "Chat", "Projects").forEachIndexed { i, name ->
        val on = i == at
        Text(name, color = if (on) (if (A.airy && A.dark) A.text else A.onAccent) else if (i == 1 && !chatReady) A.dim.copy(alpha = 0.5f) else A.dim, fontSize = 14.sp, fontWeight = FontWeight.Medium, fontFamily = LabelFont, maxLines = 1,
            modifier = Modifier.testTag("tab-" + name.lowercase()).semantics { selected = on }.clip(PillShape).background(if (!on) androidx.compose.ui.graphics.Color.Transparent else if (A.airy && A.dark) androidx.compose.ui.graphics.Color.White.copy(alpha = 0.24f) else A.accent)
                .clickable(enabled = i != 1 || chatReady) { onPick(i) }.padding(horizontal = 13.dp, vertical = 9.dp))
    }
}

/** The projects as a calm list of names; a tap shows a project's chats under it */
@Composable
private fun ProjectsPage(projects: List<com.aura.agent.data.ProjectInfo>, chats: List<ChatEntity>, chatProject: Map<String, String>, modifier: Modifier, onOpen: (String) -> Unit,
    onEdit: (com.aura.agent.data.ProjectInfo) -> Unit, onNew: (com.aura.agent.data.ProjectInfo) -> Unit, onNewProject: () -> Unit) {
    var open by rememberSaveable { mutableStateOf("") }
    LazyColumn(modifier.fillMaxWidth().testTag("projects-page"), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 22.dp)) {
        if (projects.isEmpty()) item { Text("A project keeps the chats of one topic together, with instructions of its own.", color = A.text, fontSize = 18.sp, lineHeight = 26.sp, modifier = Modifier.padding(bottom = 18.dp)) }
        items(projects, key = { it.id }) { p ->
            val mine = chats.filter { chatProject[it.id] == p.id }
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().clickable { open = if (open == p.id) "" else p.id }.padding(vertical = 13.dp).testTag("project-row"), verticalAlignment = Alignment.CenterVertically) {
                    Text(p.name, color = if (open.isEmpty() || open == p.id) A.text else A.dim, fontFamily = HeadFont, fontSize = 23.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text("${mine.size}", color = A.dim, fontSize = 14.sp)
                }
                if (open == p.id) Column(Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(24.dp)).background(A.surface).border(1.dp, if (A.airy) A.glassLine else A.border, RoundedCornerShape(24.dp)).padding(vertical = 8.dp)) {
                    mine.take(20).forEach { c -> Text(c.title, color = A.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().clickable { onOpen(c.id) }.padding(horizontal = 16.dp, vertical = 11.dp)) }
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton("New chat", { onNew(p) }, modifier = Modifier.testTag("project-new-chat")); PillButton("Edit", { onEdit(p) }, primary = false)
                    }
                }
            }
        }
        item { PillButton("New project", onNewProject, primary = projects.isEmpty(), modifier = Modifier.padding(top = 14.dp).testTag("projects-new")) }
    }
}

// ---------------------------------------------------------------- composer

/**
 * The words being heard, typed out letter by letter with a blinking caret, as if someone sat there typing while the user speaks. When
 * the recognizer changes its guess, the part that still matches stays and only the rest is typed again.
 */
@Composable
private fun LiveTyping(target: String, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf("") }
    // the newest letters fade in; once the typing has caught up they become as solid as the rest
    val fresh = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(target) {
        shown = target.take(shown.commonPrefixWith(target).length)
        if (shown.length < target.length) fresh.snapTo(1f)
        while (shown.length < target.length) {
            val backlog = target.length - shown.length
            kotlinx.coroutines.delay((1000.0 / Typewriter.speed(backlog)).toLong().coerceAtLeast(8))
            shown = target.take(Typewriter.safeCut(target, shown.length + 1))
        }
        fresh.animateTo(0f, androidx.compose.animation.core.tween(380))
    }
    val blink by androidx.compose.animation.core.rememberInfiniteTransition(label = "caret").animateFloat(
        1f, 0.15f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(560), androidx.compose.animation.core.RepeatMode.Reverse), label = "caret",
    )
    val accent = A.accent; val ink = A.text
    Text(
        androidx.compose.ui.text.buildAnnotatedString {
            val n = 9
            val solid = Typewriter.safeCut(shown, (shown.length - n).coerceAtLeast(0))
            append(shown.substring(0, solid))
            // the tail as one run per letter would split Hindi letters from their vowel signs: it goes in whole pieces
            val cut = java.text.BreakIterator.getCharacterInstance().apply { setText(shown) }
            var at = solid
            while (at < shown.length) {
                val next = cut.following(at).let { if (it == java.text.BreakIterator.DONE) shown.length else it }
                val k = (shown.length - at).toFloat() / n          // 1 = oldest of the tail, 0 = newest
                val c = androidx.compose.ui.graphics.lerp(accent, ink, (k + (1f - fresh.value)).coerceIn(0f, 1f))
                withStyle(androidx.compose.ui.text.SpanStyle(color = c.copy(alpha = 1f - 0.55f * fresh.value * (1f - k).coerceIn(0f, 1f)))) { append(shown.substring(at, next)) }
                at = next
            }
            withStyle(androidx.compose.ui.text.SpanStyle(color = accent.copy(alpha = blink))) { append(Typewriter.CARET) }
        },
        color = ink, fontSize = 16.sp, lineHeight = 23.sp, maxLines = 4, overflow = TextOverflow.Ellipsis,
        // a screen reader reads all that was heard, never the half-typed text or the caret
        modifier = modifier.clearAndSetSemantics { text = androidx.compose.ui.text.AnnotatedString(target) },
    )
}

/** what the wave shows when it appears, for a test that looks at it (test clocks do not run endless animations) */
internal var waveStart: FloatArray? = null

/** how loud the user is, smoothed: up at once, down gently. Only the drawing reads it, so the message box is not composed again for it. */
@Composable
private fun rememberVoice(level: Float): androidx.compose.runtime.FloatState {
    val now by rememberUpdatedState(level)
    val out = remember { androidx.compose.runtime.mutableFloatStateOf(level) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) androidx.compose.animation.core.withInfiniteAnimationFrameNanos { n ->
            val dt = if (last == 0L) 0f else ((n - last) / 1e9f).coerceAtMost(0.05f)
            last = n
            val gap = now - out.floatValue
            out.floatValue += gap * (1f - kotlin.math.exp(-dt * if (gap > 0) 16f else 5f))
        }
    }
    return out
}

/**
 * The voice, moving: fine rounded bars glide from right to left without a jump, tall when the user is loud, a slow gentle ripple when it
 * is quiet. The newest are in the accent color, both ends fade out, and loud ones glow a little.
 */
@Composable
private fun VoiceWave(voice: androidx.compose.runtime.FloatState, modifier: Modifier = Modifier) {
    val bars = remember { waveStart?.copyOf(96) ?: FloatArray(96) }        // a ring: bars[head] is the newest
    val time = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val head = remember { intArrayOf(0) }
    val slide = remember { floatArrayOf(0f) }
    LaunchedEffect(Unit) {
        val rnd = java.util.Random()
        var last = 0L
        while (true) androidx.compose.animation.core.withInfiniteAnimationFrameNanos { n ->
            val dt = if (last == 0L) 0f else ((n - last) / 1e9f).coerceAtMost(0.05f)
            last = n
            slide[0] += dt * 15f                     // bars a second
            while (slide[0] >= 1f) {
                slide[0] -= 1f
                head[0] = (head[0] + 1) % bars.size
                bars[head[0]] = (voice.floatValue * (0.55f + rnd.nextFloat() * 0.75f)).coerceIn(0f, 1f)
            }
            time.floatValue += dt
        }
    }
    val accent = A.accent; val ink = A.text
    androidx.compose.foundation.Canvas(modifier) {
        val t = time.floatValue
        val w = 3.dp.toPx(); val step = 6.dp.toPx()
        val n = (size.width / step).toInt() + 2
        for (k in 0 until minOf(n, bars.size)) {
            val x = size.width - (k + slide[0] - 0.5f) * step
            if (x < 0f || x > size.width) continue
            val p = x / size.width
            val v = bars[(head[0] - k + bars.size) % bars.size]
            // a new bar grows in while it enters, so nothing pops up
            val grow = ((size.width - x) / (step * 3f)).coerceIn(0f, 1f)
            val rest = 0.20f + 0.11f * kotlin.math.sin(t * 3.2f + x / step * 0.5f)
            val h = maxOf(w, (rest + (1f - rest) * kotlin.math.sqrt(v)) * size.height * (0.35f + 0.65f * grow))
            val fade = minOf(1f, p / 0.18f) * minOf(1f, (1f - p) / 0.05f)
            val c = androidx.compose.ui.graphics.lerp(ink, accent, (0.15f + p * p + 0.3f * v).coerceIn(0f, 1f))
            val a = androidx.compose.ui.geometry.Offset(x, center.y - h / 2 + w / 2); val z = androidx.compose.ui.geometry.Offset(x, center.y + h / 2 - w / 2)
            if (v > 0.25f) drawLine(accent.copy(alpha = 0.20f * v * fade), a, z, strokeWidth = w * 2.6f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(c.copy(alpha = fade * (0.45f + 0.55f * v)), a, z, strokeWidth = w, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }
    }
}

/** the bar shown in the message box while Zauric listens: throw it away, the moving voice with its time, stop (the words stay) and send */
@Composable
private fun VoiceBar(level: Float, onCancel: () -> Unit, onStop: () -> Unit, onSend: () -> Unit) {
    val voice = rememberVoice(level)
    val come = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { come.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.78f, stiffness = 380f)) }
    var seconds by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1000); seconds++ } }
    val accent = A.accent
    Row(
        Modifier.padding(top = 10.dp).graphicsLayer { alpha = come.value.coerceIn(0f, 1f); translationY = (1f - come.value) * 10.dp.toPx() }.testTag("voice-bar"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.requiredSize(40.dp).clip(CircleShape).background(A.bubble).clickable(onClick = onCancel).testTag("mic-cancel"),
            contentAlignment = Alignment.Center,
        ) { AIcon(R.drawable.ic_close, tint = A.text, size = 18.dp) }
        Spacer(Modifier.width(8.dp))
        Row(Modifier.weight(1f).height(40.dp).clip(CircleShape).background(A.bubble.copy(alpha = 0.55f)).padding(start = 12.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            VoiceWave(voice, Modifier.weight(1f).height(26.dp).testTag("mic-wave"))
            Spacer(Modifier.width(9.dp))
            Text("%d:%02d".format(java.util.Locale.US, seconds / 60, seconds % 60), color = A.dim, fontSize = 12.5.sp, style = TextStyle(fontFeatureSettings = "tnum"), modifier = Modifier.testTag("voice-time"))
        }
        Spacer(Modifier.width(8.dp))
        // the ring around stop swells with the voice: it is seen at once that Zauric hears something
        Box(
            Modifier.requiredSize(40.dp).drawBehind {
                val v = voice.floatValue
                drawCircle(accent, size.minDimension / 2 * (1f + 0.28f * v), alpha = 0.10f + 0.22f * v)
            }.clip(CircleShape).background(A.bubble).clickable(onClick = onStop).testTag("mic-stop"),
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.size(13.dp).clip(RoundedCornerShape(3.5.dp)).background(accent)) }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier.requiredSize(40.dp).testTag("send").clip(CircleShape).background(accent).clickable(onClick = onSend),
            contentAlignment = Alignment.Center,
        ) { AIcon(R.drawable.ic_send, tint = A.onAccent, size = 20.dp) }
    }
}

/** [text] without the words one dictation put at its end (or, failing that, their last appearance), for the X on the voice bar. */
internal fun dropDictated(text: String, gone: String): String {
    val g = gone.trim()
    if (g.isEmpty()) return text
    val t = text.trimEnd()
    if (t.endsWith(g)) return t.removeSuffix(g).trimEnd()
    val i = text.lastIndexOf(g)
    return if (i < 0) text else (text.substring(0, i).trimEnd() + " " + text.substring(i + g.length).trimStart()).trim()
}

@Composable
private fun Composer(
    value: String, onValue: (String) -> Unit, running: Boolean, modelLabel: String,
    attachments: List<Attachment>, onRemoveAttachment: (Attachment) -> Unit, onPickImages: () -> Unit, onPickFiles: () -> Unit,
    mode: com.aura.agent.agent.ThinkMode, gameDev: Boolean = false, plan: Boolean = false, onPlan: (Boolean) -> Unit = {},
    team: String? = null, onTeam: () -> Unit = {},
    onModel: () -> Unit, onSend: () -> Unit, onStop: () -> Unit,
    micState: com.aura.agent.agent.DictationState = com.aura.agent.agent.DictationState.Idle, partial: String = "", onMic: () -> Unit = {},
    level: Float = 0f, onMicCancel: () -> Unit = {}, onMicStop: () -> Unit = {},
    queued: List<MainVM.QueueItem> = emptyList(), onQueueSendNow: () -> Unit = {}, onQueueRemove: (String) -> Unit = {}, onQueueEdit: (String) -> Unit = {},
    onImprove: () -> Unit = {}, improving: Boolean = false, blocked: Boolean = false,
) {
    val shape = RoundedCornerShape(26.dp)
    var plusMenu by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        Column(
            Modifier.fillMaxWidth().clip(shape).background(A.boxFill).border(1.dp, A.boxLine, shape)
                .padding(start = 18.dp, end = 10.dp, top = 14.dp, bottom = 8.dp)
        ) {
            if (queued.isNotEmpty()) QueueStrip(queued, onQueueSendNow, onQueueRemove, onQueueEdit)
            if (attachments.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    attachments.forEach { AttachmentChip(it) { onRemoveAttachment(it) } }
                }
            }
            val listening = micState == com.aura.agent.agent.DictationState.Listening
            Box(Modifier.fillMaxWidth()) {
                if (value.isEmpty() && !(listening && partial.isNotBlank())) Text(
                    when (micState) { com.aura.agent.agent.DictationState.Listening -> stringResource(R.string.listening); com.aura.agent.agent.DictationState.Polishing -> stringResource(R.string.polishing); else -> stringResource(R.string.message_hint) },
                    color = if (micState == com.aura.agent.agent.DictationState.Idle) A.dim else A.accent, fontSize = 16.sp, modifier = Modifier.testTag("input-hint"),
                )
                BasicTextField(
                    value, onValue, modifier = Modifier.fillMaxWidth().testTag("input"),
                    textStyle = TextStyle(color = A.text, fontSize = 16.sp, lineHeight = 23.sp, fontFamily = BodyFont),
                    cursorBrush = SolidColor(A.accent), maxLines = 7,
                )
            }
            // what is being heard right now is typed out after the text, letter by letter, as if someone were typing it as you speak
            if (listening && partial.isNotBlank()) LiveTyping(partial, Modifier.padding(top = if (value.isEmpty()) 0.dp else 4.dp).testTag("dictation-live"))
            // while listening the row is the voice bar: throw it away, the moving voice, stop (the words stay) and send
            if (listening) VoiceBar(level, onMicCancel, onMicStop, { if (!blocked) onSend() })
            if (!listening) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                // this part takes all the room that is left, so the microphone and the send button always sit at the right edge
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Box {
                    IconBtn(R.drawable.ic_attach, { plusMenu = true }, tint = A.dim, size = 38.dp, modifier = Modifier.testTag("attach"))
                    AuraMenu(plusMenu, { plusMenu = false }) {
                        AuraMenuItem(stringResource(R.string.photos_images), R.drawable.ic_image, { plusMenu = false; onPickImages() })
                        AuraMenuItem(stringResource(R.string.files), R.drawable.ic_file, { plusMenu = false; onPickFiles() })
                    }
                }
                Spacer(Modifier.width(4.dp))
                // the model and how hard it thinks (its effort), both chosen in the model sheet
                Row(
                    Modifier.weight(1f, fill = false).clip(CircleShape).border(1.dp, A.border, CircleShape).clickable(onClick = onModel)
                        .padding(start = 10.dp, end = 8.dp, top = 6.dp, bottom = 6.dp).testTag("model-chip"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AIcon(R.drawable.ic_chip, tint = A.dim, size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                    // one line: the model's name first, the effort after it, so a tight row cuts the effort, never the name
                    val accent = A.accent
                    val label = remember(modelLabel, mode, accent) {
                        androidx.compose.ui.text.buildAnnotatedString {
                            append(modelLabel)
                            if (mode != com.aura.agent.agent.ThinkMode.OFF) withStyle(androidx.compose.ui.text.SpanStyle(color = accent)) { append(" · " + mode.label) }
                        }
                    }
                    Text(label, color = A.dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).testTag("model-label"))
                    Spacer(Modifier.width(2.dp))
                    AIcon(R.drawable.ic_chevron_down, tint = A.dim, size = 14.dp)
                }
                // Game Dev too: a small gamepad; tapping it opens the model sheet
                if (gameDev) {
                    Spacer(Modifier.width(6.dp))
                    GameDevChip(running, onModel)
                }
                // plan mode stays in sight while it is on; tapping it turns it off
                if (plan) {
                    Spacer(Modifier.width(6.dp))
                    Row(
                        Modifier.clip(CircleShape).border(1.dp, A.accent, CircleShape).clickable { onPlan(false) }
                            .padding(start = 10.dp, end = 8.dp, top = 6.dp, bottom = 6.dp).testTag("plan-chip"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Plan", color = A.accent, fontSize = 13.sp, maxLines = 1)
                        Spacer(Modifier.width(4.dp))
                        AIcon(R.drawable.ic_close, tint = A.accent, size = 12.dp)
                    }
                }
                // the team the AI leads stays in sight too, as a small round button so the model's name keeps its room; tapping it opens
                // the team sheet
                if (team != null) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier.requiredSize(32.dp).clip(CircleShape).border(1.dp, A.accent, CircleShape).clickable(onClick = onTeam)
                            .semantics { contentDescription = team }.testTag("team-chip"),
                        contentAlignment = Alignment.Center,
                    ) { AIcon(R.drawable.ic_team, tint = A.accent, size = 16.dp) }
                }
                }
                Spacer(Modifier.width(6.dp))
                // "Improve prompt": the same request, written clearer by the AI, back in the box to check before sending
                if (improving) Box(Modifier.requiredSize(40.dp).testTag("improve-busy"), contentAlignment = Alignment.Center) {
                    PixelTiger(height = 18.dp)
                } else if (value.trim().length >= 6) IconBtn(R.drawable.ic_sparkle, onImprove, tint = A.accent, size = 40.dp, modifier = Modifier.requiredSize(40.dp).testTag("improve-prompt"))
                IconBtn(R.drawable.ic_mic, onMic, tint = if (micState == com.aura.agent.agent.DictationState.Listening) A.onAccent else if (micState == com.aura.agent.agent.DictationState.Polishing) A.accent else A.dim, size = 40.dp,
                    bg = if (micState == com.aura.agent.agent.DictationState.Listening) A.accent else androidx.compose.ui.graphics.Color.Transparent, modifier = Modifier.requiredSize(40.dp).testTag("mic"))
                Spacer(Modifier.width(4.dp))
                // while the agent works the button stops it; once something is typed it sends the message, which the agent reads at its next safe point
                val hasText = value.isNotBlank() || attachments.isNotEmpty() || (micState == com.aura.agent.agent.DictationState.Listening && partial.isNotBlank())
                val asStop = running && !hasText
                val ready = asStop || hasText && !blocked
                Box(
                    Modifier.requiredSize(40.dp).testTag("send").clip(CircleShape)
                        .background(if (asStop) A.text else if (ready) A.accent else A.border)
                        .clickable(enabled = ready) { if (asStop) onStop() else onSend() },
                    contentAlignment = Alignment.Center,
                ) {
                    AIcon(if (asStop) R.drawable.ic_stop else R.drawable.ic_send, tint = if (asStop) A.bg else A.onAccent, size = 20.dp)
                }
            }
        }
    }
}

/** What a file card needs for a file kept outside the phone: open its link, copy it, and which one is downloading now. */
internal class FileLinks(val open: (Attachment) -> Unit, val copy: (Attachment) -> Unit, val fetching: State<String?>)
internal val LocalFileLinks = androidx.compose.runtime.staticCompositionLocalOf<FileLinks?> { null }

/**
 * A file the AI gave the user: the whole picture (never cropped) or the file's name, where it is kept, and its actions. A file kept
 * outside the phone (GitHub, Drive, storage, a free host) has Open link; Preview and Download fetch it when tapped.
 */
@Composable
internal fun FileCard(f: Attachment, onShare: (Attachment) -> Unit, onSave: (Attachment) -> Unit, onPreview: (Attachment) -> Unit, onEdit: (Attachment) -> Unit) {
    val links = LocalFileLinks.current
    val remote = f.remoteOnly
    Spacer(Modifier.height(10.dp))
    if (f.kind == "image" && !remote) ChatImage(f) { onPreview(f) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
        AIcon(if (f.kind == "image") R.drawable.ic_image else R.drawable.ic_file, tint = A.accent, size = 16.dp)
        Spacer(Modifier.width(6.dp))
        Text("${f.name}  -  ${Attachments.human(f.size)}", color = A.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
    if (f.url != null) Text(com.aura.agent.agent.FileStores.keptIn(f), color = A.dim.copy(alpha = 0.8f), fontSize = 11.sp, lineHeight = 15.sp, maxLines = 2,
        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp, start = 22.dp).testTag("file-where"))
    // every file opens in the preview; one the app can't show says so there, with what to do instead. A published page has its link.
    val canPreview = !(remote && f.ref == "page")
    val canEdit = remember(f.path) { !remote && com.aura.agent.data.Previewable.editable(com.aura.agent.data.Previewable.kind(f.name, f.mime)) && f.size <= com.aura.agent.data.Previewable.MAX_TEXT }
    val busy = links?.fetching?.value != null && links.fetching.value == f.url
    var fileMenu by remember(f.path, f.url) { mutableStateOf(false) }
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (canPreview) PillButton(stringResource(R.string.file_preview), { onPreview(f) }, loading = busy, modifier = Modifier.testTag("file-preview"))
        if (f.url != null && links != null) PillButton("Open link", { links.open(f) }, primary = !canPreview, modifier = Modifier.testTag("file-open-link"))
        Box {
            IconBtn(R.drawable.ic_more, { fileMenu = true }, tint = A.dim, modifier = Modifier.testTag("file-menu"))
            AuraMenu(fileMenu, { fileMenu = false }) {
                if (f.ref != "page" || !remote) AuraMenuItem(stringResource(R.string.file_download), R.drawable.ic_download, { fileMenu = false; onSave(f) }, Modifier.testTag("file-save"))
                AuraMenuItem(if (remote) "Share link" else stringResource(R.string.file_share), R.drawable.ic_share, { fileMenu = false; onShare(f) }, Modifier.testTag("file-share"))
                if (f.url != null && links != null) AuraMenuItem("Copy link", R.drawable.ic_copy, { fileMenu = false; links.copy(f) }, Modifier.testTag("file-copy-link"))
                if (canEdit) AuraMenuItem(stringResource(R.string.file_edit), R.drawable.ic_edit, { fileMenu = false; onEdit(f) }, Modifier.testTag("file-edit"))
            }
        }
    }
}

/** A picture in the chat, whole: its own shape (a wide toolbar stays wide, a tall screenshot tall), up to a sensible size; a tap opens it. */
@Composable
internal fun ChatImage(a: Attachment, onOpen: () -> Unit) {
    val img by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, a.path) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching<androidx.compose.ui.graphics.ImageBitmap?> {
                val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(a.path, o)
                var s = 1
                while (o.outWidth / (s * 2) >= 1080 || o.outHeight / (s * 2) >= 2400) s *= 2   // sharp on the screen, light in memory
                android.graphics.BitmapFactory.decodeFile(a.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = s })?.asImageBitmap()
            }.getOrNull()
        }
    }
    val shape = RoundedCornerShape(12.dp)
    val bmp = img
    if (bmp == null) {
        Box(Modifier.size(180.dp, 120.dp).clip(shape).background(A.bubble).testTag("chat-image"), contentAlignment = Alignment.Center) { AIcon(R.drawable.ic_image, tint = A.dim) }
        return
    }
    val ratio = (bmp.width.toFloat() / bmp.height.coerceAtLeast(1)).coerceIn(0.2f, 6f)
    Box(
        Modifier.widthIn(max = 340.dp).heightIn(max = 420.dp).aspectRatio(ratio, matchHeightConstraintsFirst = ratio < 0.81f)
            .clip(shape).border(1.dp, A.border, shape).background(A.bubble).clickable(onClick = onOpen).testTag("chat-image"),
    ) {
        Image(bmp, a.name, contentScale = androidx.compose.ui.layout.ContentScale.Fit, modifier = Modifier.fillMaxSize())
    }
}

@Composable
private fun Thumb(a: Attachment, size: androidx.compose.ui.unit.Dp) {
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, a.path) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching<androidx.compose.ui.graphics.ImageBitmap?> {
                val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(a.path, o)
                var s = 1
                while (o.outWidth / s > 400) s *= 2
                android.graphics.BitmapFactory.decodeFile(a.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = s })?.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(Modifier.size(size).clip(RoundedCornerShape(12.dp)).background(A.bubble), contentAlignment = Alignment.Center) {
        bmp?.let { Image(it, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            ?: AIcon(R.drawable.ic_image, tint = A.dim)
    }
}

@Composable
private fun AttachmentChip(a: Attachment, onRemove: () -> Unit) {
    Box {
        if (a.kind == "image") Thumb(a, 64.dp)
        else Row(
            Modifier.height(64.dp).clip(RoundedCornerShape(12.dp)).background(A.bubble).padding(start = 12.dp, end = 26.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AIcon(R.drawable.ic_file, tint = A.accent, size = 20.dp)
            Spacer(Modifier.width(8.dp))
            Column {
                Text(a.name, color = A.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 130.dp))
                Text(Attachments.human(a.size), color = A.dim, fontSize = 11.sp)
            }
        }
        Box(
            Modifier.align(Alignment.TopEnd).padding(3.dp).size(20.dp).clip(CircleShape).background(A.text.copy(alpha = 0.75f)).clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) { AIcon(R.drawable.ic_close, tint = A.bg, size = 12.dp) }
    }
}

/** Every skill, opened by typing @: scroll, or type on to search; a tap puts its name in the message. */
@Composable
private fun SkillPopup(skills: List<com.aura.agent.data.SkillLibrary.Pick>, typed: String, off: Set<String>, onPick: (com.aura.agent.data.SkillLibrary.Pick) -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(typed) { state.scrollToItem(0) }
    Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().heightIn(max = 300.dp).glass(RoundedCornerShape(18.dp)).border(1.dp, A.border, RoundedCornerShape(18.dp)).testTag("skills")) {
        Text("${skills.size} skill${if (skills.size == 1) "" else "s"}" + if (typed.isEmpty()) " · type to search" else "", color = A.dim, fontSize = 11.sp,
            modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 2.dp).testTag("skills-count"))
        LazyColumn(Modifier.fillMaxWidth().testTag("skills-list"), state) {
            items(skills) { sk ->
                Column(Modifier.fillMaxWidth().clickable { onPick(sk) }.padding(horizontal = 16.dp, vertical = 9.dp)) {
                    Text("@" + sk.name, color = A.accent, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (sk.id != null && sk.id in off) Text("Off in settings, still works here", color = A.dim, fontSize = 11.sp)
                    Text(sk.description, color = A.dim, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RepoPicker(vm: MainVM, attach: Boolean = false, createFirst: Boolean = false, attached: List<String> = emptyList(), onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val repos by vm.repos.collectAsState()
    val state by vm.reposState.collectAsState()
    val selected by vm.pendingRepo.collectAsState()
    val pinned by vm.store.pinnedRepo.collectAsState()
    var q by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(createFirst) }
    var name by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var priv by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { vm.loadRepos() }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = A.bg, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.88f).padding(horizontal = 16.dp)) {
            Text(stringResource(R.string.choose_a_repository), color = A.text, fontFamily = HeadFont, fontSize = 24.sp, modifier = Modifier.padding(vertical = 6.dp))
            Text("Pick it now: it is fixed for this chat. The agent can still clone other repositories later.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 10.dp))
            LazyColumn(Modifier.weight(1f).testTag("repo-list")) {
                item {
                    if (pinned.isNotBlank()) Row(
                        Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(14.dp)).background(A.bubble).padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AIcon(R.drawable.ic_pin, tint = A.accent, size = 18.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Pinned: $pinned", color = A.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text("Unpin", color = A.accent, fontSize = 13.sp, modifier = Modifier.clip(PillShape).clickable { vm.pinRepo("") }.padding(horizontal = 12.dp, vertical = 8.dp))
                    }
                    RepoRow("No repository", "Chat without a project", selected.isBlank(), lock = false) { vm.pendingRepo.value = ""; onDismiss() }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { creating = !creating }.padding(horizontal = 12.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AIcon(R.drawable.ic_plus, tint = A.accent, size = 20.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Create a new repository", color = A.accent, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                    if (creating) Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Field("Name", name, { name = it.replace(' ', '-') }, placeholder = "my-new-app", tag = "repo-name")
                        Field("Description (optional)", desc, { desc = it })
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Private", color = A.text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            Switch(
                                checked = priv, onCheckedChange = { priv = it },
                                colors = SwitchDefaults.colors(checkedTrackColor = A.accent, checkedThumbColor = A.onAccent, uncheckedTrackColor = A.border, uncheckedThumbColor = A.dim, uncheckedBorderColor = androidx.compose.ui.graphics.Color.Transparent),
                            )
                        }
                        PillButton("Create and use", {
                            busy = true; err = ""
                            scope.launch { vm.createRepo(name, desc, priv, select = !attach).onSuccess { if (attach) vm.attachRepo(it); onDismiss() }.onFailure { err = it.message ?: "Could not create the repository" }; busy = false }
                        }, enabled = name.isNotBlank(), loading = busy)
                        if (err.isNotBlank()) Text(err, color = A.danger, fontSize = 13.sp)
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(14.dp)).background(A.bubble).padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AIcon(R.drawable.ic_search, tint = A.dim, size = 18.dp)
                        Spacer(Modifier.width(10.dp))
                        Box(Modifier.weight(1f)) {
                            if (q.isEmpty()) Text("Search your repositories", color = A.dim, fontSize = 15.sp)
                            BasicTextField(q, { q = it }, singleLine = true, textStyle = TextStyle(color = A.text, fontSize = 15.sp, fontFamily = BodyFont), cursorBrush = SolidColor(A.accent), modifier = Modifier.fillMaxWidth())
                        }
                    }
                    if (state == "loading") Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        PixelTiger(height = 16.dp); Spacer(Modifier.width(10.dp)); Text("Loading repositories", color = A.dim, fontSize = 14.sp)
                    } else if (state == MainVM.GITHUB_EXPIRED) Column(Modifier.padding(12.dp).testTag("github-expired")) {
                        Text("GitHub no longer accepts your login (it was revoked, or replaced by a newer sign-in). Sign in again and your repositories will load.", color = A.danger, fontSize = 13.sp, lineHeight = 18.sp)
                        Spacer(Modifier.height(10.dp))
                        PillButton("Sign in with GitHub again", { onDismiss(); vm.go(Route.Settings) }, modifier = Modifier.testTag("github-resignin"))
                    } else if (state.isNotBlank()) Text(state, color = A.danger, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
                }
                items(repos.filter { q.isBlank() || it.full.contains(q, true) }, key = { it.full }) { r ->
                    RepoRow(r.full, r.description.ifBlank { if (r.private) "Private" else "Public" }, (if (attach) r.full in attached else r.full == selected), lock = r.private, pinned = r.full == pinned, onPin = { vm.pinRepo(if (r.full == pinned) "" else r.full) }) { if (attach) vm.attachRepo(r.full) else vm.pendingRepo.value = r.full; onDismiss() }
                }
                item { PickerFolders(vm) }
            }
        }
    }
}

@Composable
private fun RepoRow(title: String, sub: String, selected: Boolean, lock: Boolean, pinned: Boolean = false, onPin: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (selected) A.bubble else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AIcon(R.drawable.ic_branch, tint = A.dim, size = 18.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = A.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, color = A.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (lock) Text("private", color = A.dim, fontSize = 11.sp, modifier = Modifier.padding(end = 6.dp))
        if (selected) AIcon(R.drawable.ic_check, tint = A.accent, size = 20.dp)
        if (onPin != null) IconBtn(R.drawable.ic_pin, onPin, tint = if (pinned) A.accent else A.dim, size = 36.dp, modifier = Modifier.testTag("pin-$title"))
    }
}

// ---------------------------------------------------------------- drawer

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun DrawerContent(
    chats: List<ChatEntity>, selected: String?, onNew: () -> Unit, onOpen: (String) -> Unit,
    onRename: (String, String) -> Unit, onDelete: (String) -> Unit, onSettings: () -> Unit, onPanels: () -> Unit = {}, onTandem: () -> Unit = {}, onCanvas: () -> Unit = {}, tandemNeeds: Int = 0,
    projects: List<com.aura.agent.data.ProjectInfo> = emptyList(), chatProject: Map<String, String> = emptyMap(), filter: String? = null,
    onFilter: (String?) -> Unit = {}, onNewProject: () -> Unit = {}, onEditProject: (com.aura.agent.data.ProjectInfo) -> Unit = {},
    pinned: Set<String> = emptySet(), onPin: (String, Boolean) -> Unit = { _, _ -> }, showWallpaper: Boolean = false,
) {
    var query by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<ChatEntity?>(null) }
    val list = remember(chats, query, filter, chatProject) { chats.filter { (query.isBlank() || it.title.contains(query, true)) && (filter == null || chatProject[it.id] == filter) } }
    // pinned chats stay at the top, in their own group
    val pinnedList = remember(list, pinned) { list.filter { it.id in pinned } }
    val recentList = remember(list, pinned) { list.filter { it.id !in pinned } }
    ModalDrawerSheet(drawerContainerColor = A.bg, drawerContentColor = A.text, drawerTonalElevation = 0.dp, modifier = Modifier.widthIn(max = 330.dp)) {
        val scene = LocalScene.current
        Box(Modifier.fillMaxSize()) {
        if (A.sketch) SketchPaper()
        else if (scene.mode != "default" && showWallpaper) Box(Modifier.matchParentSize().glass(androidx.compose.ui.graphics.RectangleShape))
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
            Row(Modifier.padding(top = 10.dp, bottom = 14.dp, start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                AIcon(R.drawable.ic_sparkle, tint = A.accent, size = 26.dp)
                Spacer(Modifier.width(10.dp))
                Text("Zauric", color = A.text, fontFamily = HeadFont, fontSize = 26.sp)
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(A.accent).clickable(onClick = onNew)
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AIcon(R.drawable.ic_plus, tint = A.onAccent, size = 20.dp)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.new_chat), color = A.onAccent, fontFamily = LabelFont, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(A.userFill).padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AIcon(R.drawable.ic_search, tint = A.dim, size = 18.dp)
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(stringResource(R.string.search_chats), color = A.dim, fontSize = 15.sp)
                    BasicTextField(query, { query = it }, singleLine = true, textStyle = TextStyle(color = A.text, fontSize = 15.sp, fontFamily = BodyFont), cursorBrush = SolidColor(A.accent), modifier = Modifier.fillMaxWidth())
                }
            }
            Spacer(Modifier.height(10.dp))
            // projects: chats grouped by topic; tapping a name shows only its chats, and a new chat started then joins it
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                @Composable fun chip(label: String, sel: Boolean, tag: String, onLong: (() -> Unit)? = null, onClick: () -> Unit) =
                    Text(label, color = if (sel) A.onAccent else A.dim, fontSize = 13.sp, maxLines = 1,
                        modifier = Modifier.testTag(tag).clip(PillShape).background(if (sel) A.accent else A.userFill)
                            .combinedClickable(onClick = onClick, onLongClick = onLong).padding(horizontal = 12.dp, vertical = 6.dp))
                chip("All chats", filter == null, "project-all") { onFilter(null) }
                projects.forEach { p -> chip(p.name, filter == p.id, "project-chip", onLong = { onEditProject(p) }) { onFilter(if (filter == p.id) null else p.id) } }
                chip("+ Project", false, "project-new") { onNewProject() }
            }
            LazyColumn(Modifier.weight(1f)) {
                if (pinnedList.isNotEmpty()) item(key = "pinned-head") { Text("Pinned", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp, bottom = 4.dp).testTag("drawer-pinned")) }
                items(pinnedList + listOf(null) + recentList, key = { it?.id ?: "recent-head" }) { c ->
                    if (c == null) { Text(stringResource(R.string.recent), color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp, top = if (pinnedList.isEmpty()) 0.dp else 10.dp, bottom = 4.dp)); return@items }
                    var menu by remember { mutableStateOf(false) }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(if (c.id == selected) A.userFill else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable { onOpen(c.id) }.padding(start = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (c.id in pinned) { AIcon(R.drawable.ic_pin, tint = A.accent, size = 14.dp); Spacer(Modifier.width(8.dp)) }
                        Text(c.title, color = A.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
                        Box {
                            IconBtn(R.drawable.ic_more, { menu = true }, tint = A.dim, size = 40.dp)
                            AuraMenu(menu, { menu = false }) {
                                AuraMenuItem(if (c.id in pinned) "Unpin" else "Pin to top", R.drawable.ic_pin, { menu = false; onPin(c.id, c.id !in pinned) }, Modifier.testTag("drawer-pin"))
                                AuraMenuItem(stringResource(R.string.rename), R.drawable.ic_edit, { menu = false; renaming = c })
                                AuraMenuItem(stringResource(R.string.delete), R.drawable.ic_trash, { menu = false; onDelete(c.id) }, danger = true)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            DrawerRow(R.drawable.ic_tandem, R.drawable.art_bicycle, "Tandem", "drawer-tandem", onTandem) {
                if (tandemNeeds > 0) { Text("$tandemNeeds", color = A.onAccent, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clip(PillShape).background(A.accent).padding(horizontal = 8.dp, vertical = 2.dp).testTag("drawer-tandem-count")) }
            }
            DrawerRow(R.drawable.ic_palette, R.drawable.art_palette, "Canvas", "drawer-canvas", onCanvas)
            DrawerRow(R.drawable.ic_sparkle, R.drawable.art_panels, "Panels", "drawer-panels", onPanels)
            DrawerRow(R.drawable.ic_settings, R.drawable.art_gear, stringResource(R.string.settings_title), "drawer-settings", onSettings)
            Spacer(Modifier.height(8.dp))
        }
        }
    }
    renaming?.let { c ->
        var t by remember(c.id) { mutableStateOf(c.title) }
        AlertDialog(
            onDismissRequest = { renaming = null }, containerColor = A.surface,
            title = { Text("Rename chat", fontFamily = HeadFont) },
            text = { Field("Title (max 50 characters)", t, { t = it.take(50) }) },
            confirmButton = { TextButton({ onRename(c.id, t); renaming = null }) { Text("Save", color = A.accent) } },
            dismissButton = { TextButton({ renaming = null }) { Text("Cancel", color = A.dim) } },
        )
    }
}

/** a place in the menu: with its icon, or in the drawn look with its drawing */
@Composable
private fun DrawerRow(icon: Int, art: Int, label: String, tag: String, onClick: () -> Unit, end: @Composable RowScope.() -> Unit = {}) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically,
) {
    if (A.sketch) ArtTile(art, 34.dp) else AIcon(icon, size = 22.dp)
    Spacer(Modifier.width(12.dp))
    Text(label, color = A.text, fontSize = if (A.sketch) 17.sp else 15.sp, fontFamily = LabelFont, modifier = Modifier.weight(1f))
    end()
}

// ---------------------------------------------------------------- model picker

internal const val AURA_ONE_SUB = "Built in and free • No account needed"

/** one choice of the model sheet in one slim line: its name, a few words, and a switch, a tick or an arrow at the end */
@Composable
internal fun SlimRow(
    icon: Int, name: String, sub: String, on: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, subTag: String = "", under: (@Composable () -> Unit)? = null,
    tint: androidx.compose.ui.graphics.Color = A.accent, onClick: () -> Unit, end: @Composable () -> Unit,
) = Column(
    modifier.fillMaxWidth().padding(top = 5.dp).clip(RoundedCornerShape(12.dp)).background(if (on) (if (tint == A.accent) A.bubble else tint.copy(alpha = 0.09f)) else androidx.compose.ui.graphics.Color.Transparent)
        .border(1.dp, if (on) tint.copy(alpha = 0.75f) else A.border, RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClick = onClick),
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        AIcon(icon, tint = if (enabled) A.accent else A.dim, size = 17.dp)
        Spacer(Modifier.width(10.dp))
        Text(name, color = if (enabled) A.text else A.dim, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        Spacer(Modifier.width(8.dp))
        Text(sub, color = A.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).then(if (subTag.isEmpty()) Modifier else Modifier.testTag(subTag)))
        Spacer(Modifier.width(6.dp))
        end()
    }
    under?.invoke()
}

/** the heading of a part of the model sheet, with a few words beside it */
@Composable
internal fun SheetLabel(text: String, note: String = "", noteTag: String = "", lines: Int = 1) = Row(Modifier.padding(start = 2.dp, end = 2.dp, top = 12.dp, bottom = 6.dp)) {
    Text(text, color = A.dim, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
    if (note.isNotEmpty()) Text(" • $note", color = A.dim, fontSize = 12.sp, lineHeight = 16.sp, maxLines = lines, textAlign = androidx.compose.ui.text.style.TextAlign.Start, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).then(if (noteTag.isEmpty()) Modifier else Modifier.testTag(noteTag)))
}

/** one of the four abilities, half the sheet wide: icon, name and switch in one line, what it does below */
@Composable
private fun CapCard(
    icon: Int, name: String, sub: String, on: Boolean, modifier: Modifier, subTag: String = "", under: (@Composable () -> Unit)? = null, onClick: () -> Unit, end: @Composable () -> Unit,
) = Column(
    modifier.fillMaxHeight().clip(RoundedCornerShape(12.dp)).background(if (on) A.bubble else androidx.compose.ui.graphics.Color.Transparent)
        .border(1.dp, if (on) A.accent.copy(alpha = 0.6f) else A.border, RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(start = 11.dp, end = 7.dp, top = 7.dp, bottom = 9.dp),
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        AIcon(icon, tint = A.accent, size = 17.dp)
        Spacer(Modifier.width(7.dp))
        Text(name, color = A.text, fontSize = if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 390) 12.5.sp else 13.5.sp, lineHeight = 15.5.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        end()
    }
    Text(sub, color = A.dim, fontSize = 12.sp, lineHeight = 15.5.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp, end = 4.dp).then(if (subTag.isEmpty()) Modifier else Modifier.testTag(subTag)))
    under?.invoke()
}

/** a row of a list that looks like one card: round corners only at its ends, a thin line between the rows */
@Composable
private fun Modifier.cell(first: Boolean, last: Boolean, line: androidx.compose.ui.graphics.Color, fill: androidx.compose.ui.graphics.Color) = this
    .clip(RoundedCornerShape(topStart = if (first) 12.dp else 0.dp, topEnd = if (first) 12.dp else 0.dp, bottomStart = if (last) 12.dp else 0.dp, bottomEnd = if (last) 12.dp else 0.dp))
    .background(fill).drawBehind {
        val w = 1.dp.toPx(); val r = 12.dp.toPx(); val top = if (first) w / 2 else -2 * r; val bottom = if (last) size.height - w / 2 else size.height + 2 * r
        drawRoundRect(line, androidx.compose.ui.geometry.Offset(w / 2, top), androidx.compose.ui.geometry.Size(size.width - w, bottom - top), androidx.compose.ui.geometry.CornerRadius(r), style = androidx.compose.ui.graphics.drawscope.Stroke(w))
        if (!last) drawLine(line, androidx.compose.ui.geometry.Offset(0f, size.height), androidx.compose.ui.geometry.Offset(size.width, size.height), w)
    }

/** the switch of a slim line; the whole line can be tapped, so it needs no room of its own around it */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SlimSwitch(on: Boolean, tag: String, tint: androidx.compose.ui.graphics.Color = A.accent, onChange: (Boolean) -> Unit) =
    CompositionLocalProvider(androidx.compose.material3.LocalMinimumInteractiveComponentEnforcement provides false) {
        Box(Modifier.size(42.dp, 28.dp), contentAlignment = Alignment.Center) { Box(Modifier.requiredSize(52.dp, 32.dp).scale(0.78f)) { AuraSwitch(on, tag, tint, onChange) } }
    }

/** the built-in model, as the first entry of the models */
@Composable
private fun AuraOneRow(on: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(top = 4.dp).cell(true, true, A.border, if (on) A.bubble else androidx.compose.ui.graphics.Color.Transparent).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp).testTag("aura-one"),
    verticalAlignment = Alignment.CenterVertically,
) {
    AIcon(R.drawable.ic_sparkle, tint = A.accent, size = 19.dp)
    Spacer(Modifier.width(11.dp))
    Column(Modifier.weight(1f)) {
        Text(com.aura.agent.net.AuraOne.MODEL, color = A.text, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
        Text(AURA_ONE_SUB, color = A.dim, fontSize = 12.sp, lineHeight = 16.sp)
    }
    FreeBadge()
    if (on) { Spacer(Modifier.width(8.dp)); AIcon(R.drawable.ic_check, tint = A.accent, size = 18.dp) }
}

/** true while the built-in model is in use and its requests for today are used up; it turns false by itself at midnight */
@Composable
internal fun auraSpent(onAura: Boolean): Boolean {
    val router = com.aura.agent.net.AuraRouter.shared ?: return false
    val used by router.used.collectAsState()
    val spent = used >= router.config.limit
    LaunchedEffect(spent) { if (spent) while (true) { kotlinx.coroutines.delay(router.msToMidnight().coerceIn(1000, 60_000)); router.refresh() } }
    return onAura && spent
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelPicker(
    providers: List<com.aura.agent.data.Provider>, activeProvider: String, activeModel: String, auto: Boolean, onAuto: () -> Unit, priceFilter: String, onPriceFilter: (String) -> Unit,
    mode: com.aura.agent.agent.ThinkMode, onMode: (com.aura.agent.agent.ThinkMode) -> Unit, plan: Boolean, onPlan: (Boolean) -> Unit,
    core: Boolean = false, coreReady: Boolean = false, onCore: (Boolean) -> Unit = {}, game: Boolean = false, onGame: (Boolean) -> Unit = {}, gameChat: Boolean = false, lessons: Int = 0, onLessons: () -> Unit = {},
    irisOn: Boolean = false, irisStrong: String = "", irisQuick: String = "", onIris: (Boolean) -> Unit = {}, onIrisModels: () -> Unit = {},
    team: String? = null, teamSize: Int = 0, teamLead: String? = null, onTeam: () -> Unit = {},
    onPick: (String, String) -> Unit, onDismiss: () -> Unit, onSetup: () -> Unit,
) {
    var q by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = A.bg, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.85f).padding(horizontal = 16.dp)) {
            val appCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext as com.aura.agent.App
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.choose_model), color = A.text, fontFamily = HeadFont, fontSize = 24.sp, modifier = Modifier.padding(vertical = 6.dp).weight(1f))
                IconBtn(R.drawable.ic_refresh, { appCtx.refreshModels(true) }, tint = A.dim)
            }
            val one = { onPick(com.aura.agent.net.AuraOne.ID, com.aura.agent.net.AuraOne.MODEL) }
            val top: @Composable () -> Unit = {
                Column {
                    SheetLabel("AI MODELS")
                    SlimRow(R.drawable.ic_bolt, "Auto", "Fits the work, switches if busy", auto, Modifier.testTag("auto-row"), onClick = { if (!auto) onAuto() }) {
                        SlimSwitch(auto, "auto-toggle") { if (it) onAuto() else if (providers.any { p -> p.id == activeProvider } && activeModel.isNotBlank()) onPick(activeProvider, activeModel) else one() }
                    }
                    IrisRow(irisOn, irisStrong, irisQuick, onIris, onIrisModels)
                }
            }
            if (providers.isEmpty()) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    top()
                    EffortSection(mode, onMode, plan, onPlan, core, coreReady, onCore, game, onGame, gameChat, lessons, onLessons, team, teamSize, teamLead, onTeam)
                    SheetLabel("MODELS")
                    AuraOneRow(!auto, one)
                    Spacer(Modifier.height(16.dp))
                    PillButton("Use my own API key", onSetup, primary = false)
                }
                return@Column
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 3.dp).clip(RoundedCornerShape(12.dp)).background(A.bubble).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AIcon(R.drawable.ic_search, tint = A.dim, size = 18.dp)
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (q.isEmpty()) Text(stringResource(R.string.search_models), color = A.dim, fontSize = 15.sp)
                    BasicTextField(q, { q = it }, singleLine = true, textStyle = TextStyle(color = A.text, fontSize = 15.sp, fontFamily = BodyFont), cursorBrush = SolidColor(A.accent), modifier = Modifier.fillMaxWidth())
                }
            }
            LazyColumn(Modifier.weight(1f).testTag("model-list")) {
                if (q.isBlank()) {      // who searches wants to see models only
                    item(key = "top") { top() }
                    item(key = "effort") { EffortSection(mode, onMode, plan, onPlan, core, coreReady, onCore, game, onGame, gameChat, lessons, onLessons, team, teamSize, teamLead, onTeam) }
                }
                item(key = "price-filter") { Column { SheetLabel("MODELS"); PriceFilterRow(priceFilter, onPriceFilter) } }
                if (priceFilter != "paid" && com.aura.agent.net.AuraOne.MODEL.contains(q.trim(), true)) item(key = "aura-one") { AuraOneRow(!auto && providers.none { it.id == activeProvider }, one) }
                providers.forEach { p ->
                    val models = (p.models + p.defaultModel).filter { it.isNotBlank() }.distinct().filter { q.isBlank() || it.contains(q, true) }.filter { m -> p.fitsPrice(m, priceFilter) }.filter { m -> com.aura.agent.net.ModelGuard.reason(p, m) == null || (!auto && p.id == activeProvider && m == activeModel) }
                    if (models.isNotEmpty()) {
                        item(key = "h-${p.id}") {
                            Text(p.name.uppercase(), color = A.dim, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp, start = 4.dp))
                        }
                        itemsIndexed(models, key = { _, it -> "${p.id}/$it" }) { at, m ->
                            val sel = !auto && p.id == activeProvider && m == activeModel
                            val why = com.aura.agent.net.ModelGuard.reason(p, m)
                            Row(
                                Modifier.fillMaxWidth().cell(at == 0, at == models.lastIndex, A.border, if (sel) A.bubble else androidx.compose.ui.graphics.Color.Transparent)
                                    .clickable(enabled = why == null) { onPick(p.id, m) }.padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(m, color = if (why == null) A.text else A.dim.copy(alpha = 0.6f), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                        if (m in p.free) FreeBadge()
                                    }
                                    if (why != null) Text(why, color = A.dim, fontSize = 11.sp, lineHeight = 15.sp)
                                }
                                if (sel) AIcon(R.drawable.ic_check, tint = A.accent, size = 20.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * How hard the AI thinks (its effort), picked in the model sheet like the model itself: the levels in one row, the last one is CoreCode
 * (the most precise way to write code, with the strongest models). Below, the abilities: Core Killer (the strictest way to find and repair
 * faults, in place of the level), Ultra Game Dev, Plan first (change nothing until the user approves) and the team.
 */
@Composable
private fun EffortSection(
    mode: com.aura.agent.agent.ThinkMode, onMode: (com.aura.agent.agent.ThinkMode) -> Unit, plan: Boolean, onPlan: (Boolean) -> Unit,
    core: Boolean, coreReady: Boolean, onCore: (Boolean) -> Unit, game: Boolean, onGame: (Boolean) -> Unit, gameChat: Boolean, lessons: Int, onLessons: () -> Unit,
    team: String?, teamSize: Int, teamLead: String?, onTeam: () -> Unit,
) {
    val killer = mode == com.aura.agent.agent.ThinkMode.KILLER
    val live = core && coreReady && !killer
    var need by remember { mutableStateOf(false) }      // CoreCode was tapped with a model that cannot do it
    Column(Modifier.fillMaxWidth().testTag("effort")) {
        SheetLabel(if (gameChat) "EFFORT FOR GAMES" else "EFFORT", when {
            need && !coreReady -> "CoreCode needs one of the strongest models: pick one first"
            killer -> "Core Killer is on"
            live -> "Most precise way to write code"
            else -> mode.blurb
        }, "effort-blurb", 2)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, A.border, RoundedCornerShape(12.dp)).padding(3.dp)) {
            (com.aura.agent.agent.ThinkMode.PICKER - com.aura.agent.agent.ThinkMode.KILLER + com.aura.agent.agent.ThinkMode.CORE).forEach { m ->
                val isCore = m == com.aura.agent.agent.ThinkMode.CORE
                val sel = if (isCore) live else !live && m == mode
                Box(
                    Modifier.weight(if (isCore || m == com.aura.agent.agent.ThinkMode.MEDIUM) 1.25f else 1f).clip(RoundedCornerShape(9.dp)).background(if (sel) A.accent else androidx.compose.ui.graphics.Color.Transparent)
                        .clickable {
                            need = isCore && !coreReady
                            if (!isCore) { if (core) onCore(false); onMode(m) }
                            else if (coreReady) { if (killer) onMode(com.aura.agent.agent.ThinkMode.HIGH); onCore(true) }
                        }.padding(vertical = 7.dp).testTag("effort-" + m.id),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(m.label, color = if (sel) A.onAccent else if (isCore && !coreReady) A.dim.copy(alpha = 0.6f) else A.text, fontSize = 13.5.sp, fontWeight = if (sel) FontWeight.Medium else FontWeight.Normal, maxLines = 1)
                }
            }
        }
        SheetLabel("CAPABILITIES")
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val flip = { onMode(if (killer) com.aura.agent.agent.ThinkMode.HIGH else com.aura.agent.agent.ThinkMode.KILLER) }
            CapCard(R.drawable.ic_terminal, com.aura.agent.agent.ThinkMode.KILLER.label, "Finds the root cause of bugs and checks every line", killer, Modifier.weight(1f).testTag("killer"), onClick = flip) { SlimSwitch(killer, "killer-toggle") { flip() } }
            CapCard(R.drawable.ic_gamepad, com.aura.agent.agent.GameDev.NAME, if (gameChat && !game) "On: you asked for a game" else "Builds games and tests them itself before you get them", gameChat, Modifier.weight(1f).testTag("gamedev"),
                subTag = if (gameChat && !game) "gamedev-auto" else "",
                under = if (lessons == 0) null else ({
                    Text(if (lessons == 1) "Learned 1 thing · View" else "Learned $lessons things · View", color = A.accent, fontSize = 12.sp,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onLessons).padding(vertical = 4.dp).testTag("gamedev-lessons"))
                }), onClick = { onGame(!game) }) { SlimSwitch(game, "gamedev-toggle") { onGame(it) } }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp).height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CapCard(R.drawable.ic_tasks, "Plan first", "Shows a plan and waits for your OK", plan, Modifier.weight(1f), onClick = { onPlan(!plan) }) { SlimSwitch(plan, "plan-toggle") { onPlan(it) } }
            CapCard(R.drawable.ic_team, "Team", if (team == null) "Off: one AI does everything" else "$team · $teamSize member${if (teamSize == 1) "" else "s"}, led by ${teamLead ?: "the AI"}",
                team != null, Modifier.weight(1f).testTag("team-row"), subTag = "team-row-sub", onClick = onTeam) { AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 16.dp) }
        }
    }
}

/** Slash command suggestions shown while the message starts with "/": tap one to put it in the box. */
@Composable
private fun SlashPopup(list: List<com.aura.agent.agent.SlashCommands.Profile>, onPick: (com.aura.agent.agent.SlashCommands.Profile) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(A.surface).border(1.dp, A.border, RoundedCornerShape(14.dp))
        .heightIn(max = 280.dp).verticalScroll(rememberScrollState()).testTag("slash-popup")) {
        list.forEach { p ->
            Row(Modifier.fillMaxWidth().clickable { onPick(p) }.padding(horizontal = 14.dp, vertical = 10.dp).testTag("slash-" + p.name), verticalAlignment = Alignment.CenterVertically) {
                Text("/" + p.name, color = A.accent, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(110.dp))
                Text(p.hint, color = A.dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}


/** Messages typed while the AI works, in the message box: the AI reads them at its next step; "send now" stops the current step for them. */
@Composable
private fun QueueStrip(items: List<MainVM.QueueItem>, onSendNow: () -> Unit, onRemove: (String) -> Unit, onEdit: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp).testTag("queue-strip"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEachIndexed { i, q ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(A.inner).border(1.dp, A.border, RoundedCornerShape(14.dp))
                    .clickable(enabled = q.removable) { onEdit(q.key) }.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp).testTag("queued"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(q.text, color = A.text.copy(alpha = 0.78f), fontSize = 14.sp, lineHeight = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(if (q.removable) "Queued: read after the current step. Tap to edit" else "Given to the AI: it reads it after the current step",
                        color = A.dim, fontSize = 11.sp, lineHeight = 14.sp)
                }
                if (q.removable) Box(Modifier.size(30.dp).clip(CircleShape).clickable { onRemove(q.key) }.testTag("queue-remove"), contentAlignment = Alignment.Center) {
                    AIcon(R.drawable.ic_close, tint = A.dim, size = 14.dp)
                }
                if (i == items.lastIndex) Box(
                    Modifier.padding(start = 4.dp).size(32.dp).clip(CircleShape).border(1.dp, A.border, CircleShape).clickable(onClick = onSendNow).testTag("queue-send-now"),
                    contentAlignment = Alignment.Center,
                ) { AIcon(R.drawable.ic_chevron_right, tint = A.text, size = 16.dp) }
            }
        }
    }
}

/** What keeps running in this chat: commands the sandbox agent left running (with their last lines and Stop) and the checks it scheduled. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RunningTasksSheet(jobs: List<com.aura.agent.net.BgJob>, checks: List<com.aura.agent.data.ScheduledCheck>, onStop: (String) -> Unit, onCancelCheck: (String) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = A.bg) {
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1000); now = System.currentTimeMillis() } }
        fun ago(ms: Long): String { val s = ((now - ms) / 1000).coerceAtLeast(0); return if (s < 60) "${s}s" else if (s < 3600) "${s / 60}m" else "${s / 3600}h ${s % 3600 / 60}m" }
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 24.dp).testTag("running-sheet"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                val live = jobs.count { it.running }
                SheetHeading("Running tasks", listOfNotNull(
                    if (jobs.isNotEmpty()) "$live of ${jobs.size} command${if (jobs.size == 1) "" else "s"} running" else null,
                    if (checks.isNotEmpty()) "${checks.size} scheduled check${if (checks.size == 1) "" else "s"}" else null,
                ).joinToString(" · "), onClose = onDismiss)
            }
            if (jobs.isEmpty() && checks.isEmpty()) item { QuietPage(R.drawable.art_plant, "Nothing is running in this chat.", "jobs-empty") }
            items(jobs.sortedByDescending { it.running }, key = { "j" + it.id }) { j ->
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, A.border, RoundedCornerShape(16.dp)).padding(12.dp).testTag("bg-job")) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(if (j.running) A.accent else if (j.exit == 0) A.dim else A.danger))
                        Spacer(Modifier.width(8.dp))
                        Text(j.cmd, color = A.text, fontSize = 13.sp, fontFamily = FontFamily.Monospace, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (j.running) PillButton("Stop", { onStop(j.id) }, modifier = Modifier.testTag("bg-stop"))
                    }
                    Text(
                        if (j.running) "Running for ${ago(j.started)}" else "Ended with exit ${j.exit ?: "?"}" + (if (j.ended > 0) ", ${ago(j.ended)} ago" else ""),
                        color = A.dim, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp, start = 16.dp),
                    )
                    val lines = remember(j.tail) { j.tail.trimEnd().lines().takeLast(8).joinToString("\n") }
                    if (lines.isNotBlank()) Text(
                        lines, color = A.text.copy(alpha = 0.8f), fontSize = 11.sp, lineHeight = 15.sp, fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(A.inner).padding(10.dp),
                    )
                }
            }
            items(checks, key = { "c" + it.id }) { c ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, A.border, RoundedCornerShape(16.dp)).padding(12.dp).testTag("sched-check"), verticalAlignment = Alignment.CenterVertically) {
                    AIcon(R.drawable.ic_clock, tint = A.accent, size = 16.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        val mins = ((c.atMillis - now) / 60_000).coerceAtLeast(0)
                        Text("Check in ${if (mins < 1) "under a minute" else "$mins min"}" + (if (c.repeatMin > 0) ", then every ${c.repeatMin} min" else ""), color = A.text, fontSize = 13.sp)
                        Text(c.note, color = A.dim, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    PillButton("Cancel", { onCancelCheck(c.id) })
                }
            }
        }
    }
}

/** A model's own name, for the message box: "deepseek/deepseek-r1:free" is "deepseek-r1:free", "models/gemini-2.5-pro" is "gemini-2.5-pro". */
internal fun shortModelName(id: String): String = com.aura.agent.agent.Teams.shortName(id)

/** the rows (newest first) whose message holds [q], as row positions; only what the user wrote and the AI's answers are searched */
internal fun findHits(rows: List<MessageEntity?>, q: String): List<Int> {
    val w = q.trim()
    if (w.isEmpty()) return emptyList()
    return rows.indices.filter { i -> rows[i]?.let { (it.role == "user" || it.role == "assistant") && it.content.contains(w, ignoreCase = true) } == true }
}
