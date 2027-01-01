package com.aura.agent.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.border
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aura.agent.MainVM
import com.aura.agent.R
import com.aura.agent.Route
import com.aura.agent.data.Ids
import com.aura.agent.data.Provider
import com.aura.agent.data.Toml
import kotlinx.coroutines.launch

// ------------------------------------------------------------ shared widgets

@Composable
fun Field(
    label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier,
    placeholder: String = "", secret: Boolean = false, singleLine: Boolean = true, minLines: Int = 1, mono: Boolean = false, tag: String? = null,
) {
    // a masked multi-line box on a password keyboard cannot take a new line or a paste on many phones, so a long secret box starts visible
    var show by remember { mutableStateOf(!singleLine) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    Column(modifier.fillMaxWidth()) {
        if (label.isNotEmpty()) Text(label, color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp, start = 2.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(A.surface).border(1.dp, A.border, RoundedCornerShape(14.dp))
                .padding(start = 14.dp, end = if (secret) 4.dp else 14.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).padding(vertical = 9.dp)) {
                if (value.isEmpty()) Text(placeholder, color = A.dim.copy(alpha = 0.7f), fontSize = 15.sp)
                BasicTextField(
                    value, onChange, singleLine = singleLine, minLines = minLines, modifier = Modifier.fillMaxWidth().then(if (tag != null) Modifier.testTag(tag) else Modifier),
                    textStyle = TextStyle(color = A.text, fontSize = 15.sp, fontFamily = if (mono) FontFamily.Monospace else BodyFont ?: FontFamily.Default),
                    cursorBrush = SolidColor(A.accent),
                    visualTransformation = if (secret && !show) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(
                        capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None,
                        keyboardType = if (secret && singleLine) KeyboardType.Password else KeyboardType.Text, autoCorrect = false,
                        imeAction = if (singleLine) androidx.compose.ui.text.input.ImeAction.Default else androidx.compose.ui.text.input.ImeAction.None,
                    ),
                )
            }
            if (secret) IconBtn(if (show) R.drawable.ic_eye_off else R.drawable.ic_eye, { show = !show }, tint = A.dim, size = 38.dp)
        }
        // a paste button that does not depend on the keyboard's own clipboard bar
        if (!singleLine) Text(
            "Paste from clipboard", color = A.accent, fontSize = 13.sp,
            modifier = Modifier.padding(top = 4.dp, start = 2.dp).clip(RoundedCornerShape(8.dp)).clickable {
                val t = clipboard.getText()?.text.orEmpty()
                if (t.isNotEmpty()) onChange(if (value.isBlank()) t else value.trimEnd() + "\n" + t)
            }.padding(horizontal = 6.dp, vertical = 6.dp).then(if (tag != null) Modifier.testTag("paste-$tag") else Modifier),
        )
    }
}

@Composable
fun PillButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = true, enabled: Boolean = true, loading: Boolean = false, danger: Boolean = false, icon: Int? = null) {
    val bg = when { !enabled -> if (A.sketch) A.bubble else A.border; danger -> Color.Transparent; primary -> A.accent; else -> Color.Transparent }
    val fg = when { !enabled -> A.dim; danger -> A.danger; primary -> A.onAccent; else -> A.text }
    Row(
        modifier.clip(PillShape).background(bg)
            .then(if (primary && !danger) Modifier else Modifier.border(1.dp, if (danger) A.danger.copy(alpha = 0.5f) else A.border, PillShape))
            .clickable(enabled = enabled && !loading, onClick = onClick).padding(horizontal = 20.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) PixelTiger(height = 16.dp).also { Spacer(Modifier.width(8.dp)) }
        if (icon != null) { AIcon(icon, tint = fg, size = 18.dp); Spacer(Modifier.width(8.dp)) }
        Text(text, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFamily = LabelFont)
    }
}

@Composable
internal fun Section(title: String, @androidx.annotation.DrawableRes art: Int? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 26.dp)) {
        Row(Modifier.padding(bottom = 12.dp, start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            if (art != null) { ArtTile(art, 38.dp); Spacer(Modifier.width(12.dp)) }
            Text(title, color = A.text, fontFamily = HeadFont, fontSize = 20.sp, modifier = Modifier.weight(1f))
        }
        content()
    }
}

/** opens every group of Settings, for tests that look for one setting */
internal var settingsAllOpen = false

/** one group of Settings: tap to open or close it */
@Composable
private fun GroupRow(title: String, sub: String, @androidx.annotation.DrawableRes art: Int, open: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier.fillMaxWidth().padding(top = 10.dp).clip(shape).background(A.surface).border(1.dp, A.border, shape).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtTile(art, 42.dp); Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = A.text, fontFamily = HeadFont, fontSize = 18.sp, fontWeight = FontWeight.Medium)
            Text(sub, color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
        }
        AIcon(if (open) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right, tint = A.dim, size = 20.dp)
    }
}

@Composable
internal fun Segmented(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(A.bubble).padding(4.dp)) {
        options.forEach { (key, label) ->
            val sel = key == selected
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(11.dp)).background(if (sel) A.surface else Color.Transparent)
                    .clickable { onSelect(key) }.padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, color = if (sel) A.text else A.dim, fontSize = 14.sp, fontWeight = if (sel) FontWeight.Medium else FontWeight.Normal) }
        }
    }
}

@Composable
internal fun TopBar(title: String, onBack: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(R.drawable.ic_back, onBack)
        Text(title, color = A.text, fontFamily = HeadFont, fontSize = 21.sp, modifier = Modifier.weight(1f).padding(start = 6.dp))
        trailing()
    }
}


@Composable
fun GithubSignIn(vm: MainVM) {
    val token by vm.store.githubToken.collectAsState()
    val user by vm.store.githubUser.collectAsState()
    if (token.isNotBlank()) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(A.surface).border(1.dp, A.border, RoundedCornerShape(16.dp)).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AIcon(R.drawable.ic_github, tint = A.text)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.signed_in), color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Text(user.ifBlank { stringResource(R.string.github_account) }, color = A.dim, fontSize = 13.sp)
            }
            PillButton(stringResource(R.string.sign_out), { vm.disconnectGithub() }, primary = false, danger = true)
        }
        return
    }
    // Sign in with a token made on GitHub: it talks to GitHub directly, so no other server has to be up for it to work
    var tokenText by remember { mutableStateOf("") }
    var tokenErr by remember { mutableStateOf("") }
    var tokenBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    Column(Modifier.fillMaxWidth().testTag("token-signin")) {
        Text("1. Create a token on GitHub", color = A.accent, fontSize = 14.sp,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { runCatching { uri.openUri(TOKEN_URL) } }.padding(vertical = 8.dp).testTag("token-create"))
        Text("It opens GitHub with the repo and workflow scopes already ticked: set an expiry, tap Generate token and copy it.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(bottom = 8.dp))
        Field("2. Paste the token", tokenText, { tokenText = it; tokenErr = "" }, placeholder = "ghp_...", secret = true, mono = true, tag = "token-signin-field")
        Spacer(Modifier.height(10.dp))
        GithubButton(Modifier.testTag("login-button")) {
            if (tokenText.isBlank()) tokenErr = "Paste a token first."
            else if (!tokenBusy) { tokenBusy = true; scope.launch { vm.signInWithToken(tokenText).onFailure { tokenErr = it.message.orEmpty() }; tokenBusy = false } }
        }
        if (tokenBusy) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) { PixelTiger(height = 14.dp); Spacer(Modifier.width(8.dp)); Text("Checking with GitHub...", color = A.dim, fontSize = 13.sp) }
        if (tokenErr.isNotBlank()) Text(tokenErr, color = A.danger, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp).testTag("token-signin-error"))
        Text("The token stays encrypted on this phone and is sent only to GitHub.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

private const val TOKEN_URL = "https://github.com/settings/tokens/new?scopes=repo,workflow&description=Zauric"

@Composable
fun StorageSection(vm: MainVM) {
    val scope = rememberCoroutineScope()
    var round by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    val used by produceState<com.aura.agent.agent.PhoneStorage.Usage?>(null, round) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.aura.agent.agent.PhoneStorage.usage(vm.appRef) }
    }
    used?.let { u ->
        val h = com.aura.agent.data.Attachments::human
        Text("The app itself: ${h(u.app)}\nFiles in your chats: ${h(u.chatFiles)}\nTemporary files: ${h(u.temporary)}\nChats and memory: ${h(u.chats)}",
            color = A.text, fontSize = 14.sp, lineHeight = 22.sp, modifier = Modifier.testTag("storage-usage"))
    }
    Spacer(Modifier.height(10.dp))
    PillButton("Free up space", {
        scope.launch {
            val freed = com.aura.agent.agent.PhoneStorage.clean(vm.appRef, tempAge = 0L)
            message = "Freed " + com.aura.agent.data.Attachments.human(freed) + "."
            round++
        }
    }, modifier = Modifier.testTag("storage-clean"))
    if (message.isNotBlank()) Text(message, color = A.ok, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
    Text("Removes temporary files and files of deleted chats. Your chats and their files stay. To free more, delete old chats, or keep big files outside the phone (Files Zauric sends).",
        color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 8.dp))
}

@Composable
fun CodespaceToken(vm: MainVM) {
    val scope = rememberCoroutineScope()
    val pat by vm.store.codespacePat.collectAsState()
    val user by vm.store.codespaceUser.collectAsState()
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    if (pat.isNotBlank()) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(A.surface).border(1.dp, A.border, RoundedCornerShape(16.dp)).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AIcon(R.drawable.ic_cloud, tint = A.accent)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.clip(PillShape).background(A.ok.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AIcon(R.drawable.ic_check, tint = A.ok, size = 14.dp)
                        Spacer(Modifier.width(4.dp))
                        Text("Connected", color = A.ok, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Text(user.ifBlank { "GitHub account" }, color = A.dim, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            }
            PillButton("Remove", { vm.removeCodespace() }, primary = false, danger = true)
        }
    } else {
        val githubToken by vm.store.githubToken.collectAsState()
        if (githubToken.isNotBlank()) {
            Text(
                "You are already connected to GitHub. If that token also has the `codespace` permission you can use it here too, without creating a new one.",
                color = A.dim, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(bottom = 10.dp),
            )
            PillButton("Use my GitHub sign-in token", {
                busy = true; error = ""
                scope.launch {
                    vm.connectCodespace(githubToken).onFailure { error = it.message ?: "This token does not have the codespace permission. Make a classic token with the codespace and repo scopes instead." }
                    busy = false
                }
            }, enabled = !busy, loading = busy, modifier = Modifier.testTag("codespace-use-github-token"))
            Spacer(Modifier.height(14.dp))
            Text("Or a separate Codespace token:", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
        }
        Field("Codespace token", input, { input = it; error = "" }, placeholder = "ghp_...", secret = true, mono = true)
        Spacer(Modifier.height(10.dp))
        Text(
            "Go to GitHub Settings -> Developer Settings -> Personal Access Tokens (Classic), create a token with only the `codespace` and `repo` permissions, and paste it here.",
            color = A.dim, fontSize = 13.sp, lineHeight = 19.sp,
        )
        Spacer(Modifier.height(12.dp))
        PillButton("Save and verify", {
            busy = true; error = ""
            scope.launch {
                vm.connectCodespace(input).onSuccess { input = "" }.onFailure { error = it.message ?: "Could not verify this token" }
                busy = false
            }
        }, enabled = input.isNotBlank(), loading = busy)
        if (error.isNotBlank()) Text(error, color = A.danger, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 8.dp))
    }
    Text(
        "Your token is stored only on this device (encrypted) and is never uploaded. It is used to run heavy tasks and a headless browser in your own Codespace, which is stopped automatically after every task.",
        color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 12.dp),
    )
}

@Composable
fun MemoryEntry(vm: MainVM) {
    val items by vm.memories.collectAsState()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(A.surface).border(1.dp, A.border, RoundedCornerShape(16.dp))
            .clickable { vm.go(Route.Memory) }.padding(16.dp).testTag("memory-entry"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AIcon(R.drawable.ic_brain, tint = A.accent)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("Saved memories", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(if (items.isEmpty()) "Nothing saved yet. Zauric remembers what you ask it to." else "${items.size} saved. Tap to view, edit or delete.", color = A.dim, fontSize = 13.sp)
        }
        AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 20.dp)
    }
}

@Composable
fun VoiceSection(vm: MainVM) {
    val own by vm.store.voiceKeyOwn.collectAsState()
    val selected by vm.store.voiceNameFlow.collectAsState()
    val providers by vm.store.providers.collectAsState()
    val state by vm.voice.state.collectAsState()
    val err by vm.voice.error.collectAsState()
    val female = com.aura.agent.net.GeminiTts.VOICES.firstOrNull { it.name == selected }?.female ?: true
    val usesProviderKey = own.isBlank() && vm.store.voiceKey().isNotBlank()
    Text(
        "Add your own Google AI key to hear answers in a natural voice. The key stays on this device. Without a key, Zauric reads with your phone's voice.",
        color = A.dim, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(bottom = 12.dp),
    )
    Field("Google AI key for voice", own, { vm.store.setVoiceKey(it) }, placeholder = "paste your key", secret = true, mono = true, tag = "voice-key")
    if (usesProviderKey) Text("Using the key of your Google AI provider.", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp, start = 2.dp))
    Spacer(Modifier.height(14.dp))
    Segmented(listOf("f" to "Female", "m" to "Male"), if (female) "f" else "m") { g ->
        val wantFemale = g == "f"
        if (wantFemale != female) vm.store.setVoiceName(if (wantFemale) com.aura.agent.net.GeminiTts.DEFAULT_FEMALE else com.aura.agent.net.GeminiTts.DEFAULT_MALE)
    }
    Spacer(Modifier.height(10.dp))
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var sampleNote by remember { mutableStateOf("") }
    DisposableEffect(Unit) { onDispose { com.aura.agent.agent.VoiceSamples.stop() } }
    com.aura.agent.net.GeminiTts.VOICES.filter { it.female == female }.forEach { v ->
        val sel = v.name == selected
        Row(
            Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(12.dp)).background(if (sel) A.bubble else Color.Transparent)
                .clickable { vm.store.setVoiceName(v.name); sampleNote = "" }.padding(start = 14.dp, top = 4.dp, bottom = 4.dp, end = 4.dp).testTag("voice-${v.name}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(v.name, color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(v.style, color = A.dim, fontSize = 12.sp)
            }
            if (sel) AIcon(R.drawable.ic_check, tint = A.accent, size = 18.dp)
            // a recording that ships with the app: free to listen to, no request, no credits
            IconBtn(R.drawable.ic_speaker, { vm.store.setVoiceName(v.name); sampleNote = if (com.aura.agent.agent.VoiceSamples.play(ctx, v.name)) "" else "No sample recording for ${v.name} in this version. The voice is selected and is used when Zauric reads an answer." }, tint = A.accent, size = 40.dp, modifier = Modifier.testTag("sample-${v.name}"))
        }
    }
    if (sampleNote.isNotBlank()) Text(sampleNote, color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 4.dp, start = 2.dp).testTag("sample-note"))
    Spacer(Modifier.height(12.dp))
    val style by vm.extras.voiceStyle.collectAsState()
    Field("Speaking style (optional)", style, { vm.extras.setVoiceStyle(it) }, placeholder = "e.g. slowly, in a calm and friendly voice", tag = "voice-style")
    Text("Describe how you want answers read in your own words. It is added in front of the text for the Google AI voice.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 4.dp, start = 2.dp))
    if (err.isNotBlank()) Text(err, color = A.danger, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 6.dp))
    Text("Tap a voice to select it. The speaker button plays a short recording that comes with the app, so listening never uses your credits.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 8.dp, start = 2.dp))
}

@Composable
fun VercelSection(vm: MainVM) {
    val scope = rememberCoroutineScope()
    val token by vm.store.vercelToken.collectAsState()
    val user by vm.store.vercelUser.collectAsState()
    val team by vm.store.vercelTeam.collectAsState()
    var input by remember { mutableStateOf("") }
    var teamInput by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    if (token.isNotBlank()) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(A.surface).border(1.dp, A.border, RoundedCornerShape(16.dp)).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AIcon(R.drawable.ic_bolt, tint = A.accent)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(
                    Modifier.clip(PillShape).background(A.ok.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AIcon(R.drawable.ic_check, tint = A.ok, size = 14.dp); Spacer(Modifier.width(4.dp))
                    Text("Connected", color = A.ok, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                Text(user + if (team.isNotBlank()) "  (team)" else "", color = A.dim, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            }
            PillButton("Remove", { vm.removeVercel() }, primary = false, danger = true)
        }
    } else {
        Field("Vercel token", input, { input = it; error = "" }, placeholder = "paste your token", secret = true, mono = true, tag = "vercel-token")
        Spacer(Modifier.height(10.dp))
        Field("Team ID (optional)", teamInput, { teamInput = it; error = "" }, placeholder = "team_xxx, only for team projects", mono = true)
        Spacer(Modifier.height(10.dp))
        Text("Create a token at vercel.com/account/tokens. Then the agent can publish websites for you and send the live link.", color = A.dim, fontSize = 13.sp, lineHeight = 19.sp)
        Spacer(Modifier.height(12.dp))
        PillButton("Save and verify", {
            busy = true; error = ""
            scope.launch { vm.connectVercel(input, teamInput).onSuccess { input = ""; teamInput = "" }.onFailure { error = it.message ?: "Could not verify this token" }; busy = false }
        }, enabled = input.isNotBlank(), loading = busy, modifier = Modifier.testTag("vercel-save"))
        if (error.isNotBlank()) Text(error, color = A.danger, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 8.dp))
    }
    Text("The token is stored only on this device (encrypted). Production deployments ask for your approval first.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 12.dp))
}

@Composable
fun GithubButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.fillMaxWidth().clip(PillShape).background(A.text).clickable(onClick = onClick).padding(horizontal = 22.dp, vertical = 15.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        AIcon(R.drawable.ic_github, tint = A.bg, size = 22.dp)
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.sign_in_github), color = A.bg, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun LoginGate(vm: MainVM, onSkip: () -> Unit) {
    Column(Modifier.fillMaxSize().background(A.bg).statusBarsPadding().navigationBarsPadding().testTag("login-screen")) {
        // the top part scrolls, so a small phone can read the whole privacy text
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Spacer(Modifier.height(20.dp))
            AIcon(R.drawable.ic_sparkle, tint = A.accent, size = 52.dp)
            Spacer(Modifier.height(14.dp))
            Text("Zauric", color = A.text, fontFamily = HeadFont, fontSize = 44.sp)
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.login_tagline),
                color = A.dim, fontSize = 16.sp, lineHeight = 23.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Spacer(Modifier.height(22.dp))
            PrivacyBox(compact = false)
            Spacer(Modifier.height(20.dp))
        }
        // the sign-in button and "Skip for now" stay pinned at the bottom: they are never cut off, whatever the screen size
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            GithubSignIn(vm)
            Text(
                stringResource(R.string.skip_for_now), color = A.dim, fontSize = 14.sp,
                modifier = Modifier.padding(top = 6.dp, bottom = 10.dp).clip(PillShape).clickable(onClick = onSkip).padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}

// ------------------------------------------------------------ settings

/** the built-in model: what it is, and today's requests counted live on this phone */
@Composable
private fun AuraOneCard() {
    val router = com.aura.agent.net.AuraRouter.shared ?: return
    val used by router.used.collectAsState()
    LaunchedEffect(Unit) { while (true) { router.refresh(); kotlinx.coroutines.delay(router.msToMidnight().coerceIn(1000, 60_000)) } }
    val shape = RoundedCornerShape(20.dp); val limit = router.config.limit
    fun n(v: Int) = "%,d".format(java.util.Locale.US, v)
    Column(Modifier.fillMaxWidth().padding(top = 14.dp).clip(shape).background(A.surface).border(1.dp, A.accent.copy(alpha = 0.6f), shape).padding(18.dp).testTag("aura-one-card")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AIcon(R.drawable.ic_sparkle, tint = A.accent, size = 22.dp); Spacer(Modifier.width(10.dp))
            Text(com.aura.agent.net.AuraOne.MODEL, color = A.text, fontFamily = HeadFont, fontSize = 20.sp, fontWeight = FontWeight.Medium)
        }
        Text(AURA_ONE_SUB, color = A.dim, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
        Text("Up to ${n(limit)} requests per day per IP", color = A.text, fontSize = 14.sp, modifier = Modifier.padding(top = 12.dp))
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(A.bubble)) { Box(Modifier.fillMaxHeight().fillMaxWidth((used.toFloat() / limit).coerceIn(0f, 1f)).background(if (used >= limit) A.danger else A.accent)) }
            Spacer(Modifier.width(12.dp))
            Text("${n(used)} / ${n(limit)}", color = if (used >= limit) A.danger else A.dim, fontSize = 13.sp, modifier = Modifier.testTag("aura-used"))
        }
        Text("Do not share your private information, like API keys or passwords.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 12.dp))
    }
}

@Composable
private fun AdvancedRow(open: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 12.dp).testTag("models-advanced"), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text("Advanced", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Text("Use your own API key (optional)", color = A.dim, fontSize = 13.sp)
    }
    AIcon(if (open || settingsAllOpen) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right, tint = A.dim, size = 20.dp)
}

@Composable
fun SettingsScreen(vm: MainVM) {
    val scope = rememberCoroutineScope()
    val providers by vm.store.providers.collectAsState()
    val theme by vm.store.theme.collectAsState()

    val userSkills by vm.store.userSkills.collectAsState()
    val skillsOff by vm.store.skillsOff.collectAsState()
    var skillDialog by remember { mutableStateOf<com.aura.agent.data.Skill?>(null) }
    var skillNew by remember { mutableStateOf(false) }
    var importOpen by remember { mutableStateOf(false) }
    var keylessBusy by remember { mutableStateOf("") }
    var keylessMsg by remember { mutableStateOf("") }


    // without a model nothing works yet, so its group is open then
    var advanced by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(providers.isNotEmpty()) }
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(if (providers.isEmpty()) "models" else "") }

    Column(Modifier.fillMaxSize().background(A.page).statusBarsPadding().navigationBarsPadding().imePadding()) {
        SkillDialogs(vm, skillDialog, { skillDialog = null }, skillNew, { skillNew = false }, importOpen, { importOpen = false })
        TopBar(stringResource(R.string.settings_title), { vm.go(Route.Chat) })
        LazyColumn(Modifier.weight(1f).testTag("settings-list"), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 40.dp)) {
            // seven rows instead of one endless page: a tap opens a group, the one before it closes
            fun group(id: String, title: String, sub: String, @androidx.annotation.DrawableRes art: Int, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
                val isOpen = settingsAllOpen || open == id
                item(key = "group-$id") { GroupRow(title, sub, art, isOpen, Modifier.testTag("group-$id")) { open = if (open == id) "" else id } }
                if (isOpen) content()
            }
            group("models", "AI models", "Zauric 1.0, your own keys, pictures", R.drawable.art_plug) {
                item { AuraOneCard(); AdvancedRow(advanced) { advanced = !advanced } }
                if (advanced || settingsAllOpen) item {
                    Section(stringResource(R.string.sec_providers), R.drawable.art_plug) {
                        providers.forEach { p ->
                            Row(
                                Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(16.dp)).background(A.surface)
                                    .border(1.dp, A.border, RoundedCornerShape(16.dp)).clickable { vm.go(Route.Provider(p.id)) }.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AIcon(R.drawable.ic_chip, tint = A.accent)
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(p.name, color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                                    Text(
                                        "${p.models.size} models${when (com.aura.agent.data.ModelPick.group(p.pick)) { "free" -> " (free only)"; "paid" -> " (paid only)"; else -> "" }}  -  ${when (p.wire) { "responses" -> "Responses API"; "anthropic" -> "Anthropic Messages"; "gemini" -> "Google AI API"; "auto" -> "Auto format"; else -> "Chat API" }}",
                                        color = A.dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 20.dp)
                            }
                        }
                        Text(stringResource(R.string.add_provider), color = A.dim, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp, start = 2.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("paste" to "Paste full config", "gemini" to "Google AI", "nvidia" to "NVIDIA", "openai" to "OpenAI", "custom" to "Custom endpoint").forEach { (k, l) ->
                                PillButton(l, { vm.go(Route.Provider(null, k)) }, primary = false, modifier = if (k == "paste") Modifier.testTag("paste-config-add") else Modifier)
                            }
                        }
                    }
                }
                if (advanced || settingsAllOpen) item { Section(stringResource(R.string.sec_free), R.drawable.art_ready) { FreeProvidersSection(vm) } }
                if (advanced || settingsAllOpen) item { Section(stringResource(R.string.sec_images), R.drawable.art_picture) { ImageGeneratorsSection(vm) } }
                item { Text("Total capacity: up to ${"%,d".format(java.util.Locale.US, com.aura.agent.net.AuraRouter.shared?.config?.limit ?: 28_800)} requests per day per IP with automatic smart failover.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 18.dp, start = 2.dp).testTag("capacity")) }
            }
            group("look", "Look and language", "Background, light or dark, language", R.drawable.art_palette) {
                item {
                    Section(stringResource(R.string.sec_appearance), R.drawable.art_palette) {
                        BackgroundThemeSettings(vm)
                        Spacer(Modifier.height(16.dp))
                        Segmented(listOf("system" to "System", "light" to "Light", "dark" to "Dark"), theme) { vm.store.setTheme(it) }
                    }
                }
                item { Section(stringResource(R.string.sec_language), R.drawable.art_speech) { LanguageSection(vm) } }
            }
            group("talk", "Answers and voice", "Length, memory, voice typing, reading aloud", R.drawable.art_speech) {
                item { Section(stringResource(R.string.sec_answers), R.drawable.art_speech) { LongAnswersSection(vm) } }
                item { Section(stringResource(R.string.sec_memory), R.drawable.art_book) { MemoryEntry(vm) } }
                item { Section(stringResource(R.string.sec_dictation), R.drawable.art_mic) { DictationSection(vm) } }
                item { Section(stringResource(R.string.sec_voice), R.drawable.art_speaker) { VoiceSection(vm) } }
                item { Section("My commands", R.drawable.art_wireframe) { MyCommandsSection(vm) } }
            }
            group("sites", "GitHub and websites", "Sign-in, pushing, publishing", R.drawable.art_branch) {
                item { Section(stringResource(R.string.sec_github), R.drawable.art_branch) { PrivacyBox(compact = true); Spacer(Modifier.height(12.dp)); GithubSignIn(vm) } }
                item { Section(stringResource(R.string.sec_push), R.drawable.art_rocket) { PushConsentSection(vm) } }
                item { Section(stringResource(R.string.sec_codespace), R.drawable.art_key) { CodespaceToken(vm) } }
                item { Section(stringResource(R.string.sec_vercel), R.drawable.art_web) { VercelSection(vm) } }
            }
            group("cloud", "Cloud computer", "Sandbox, 3D studio, 3D models, files", R.drawable.art_cloud) {
                item { Section("Cloud services", R.drawable.art_cloud) { CloudServicesSection(vm) } }
                item { Section("Headless Blender & Godot Studio (3D Tools)", R.drawable.art_cube) { StudioSection(vm) } }
                item { Section("3D Models", R.drawable.art_cube) { Models3dSection(vm) } }
                item { Section("Files Zauric sends", R.drawable.art_folder) { FilesSection(vm) } }
                item { Section("Environment variables", R.drawable.art_sliders) { EnvSection(vm) } }
            }
            group("tools", "Tools and connections", "Hidden keys, MCP, folders, YouTube, this phone", R.drawable.art_tools) {
                item { Section(stringResource(R.string.sec_vault), R.drawable.art_key) { VaultSection(vm) } }
                item { Section(stringResource(R.string.sec_mcp), R.drawable.art_tools) { McpEntry(vm) } }
                item { Section(stringResource(R.string.sec_folders), R.drawable.art_folder) { FoldersSection(vm) } }
                item { Section("YouTube", R.drawable.art_play) { YouTubeSection(vm) } }
                item { Section(stringResource(R.string.sec_scheduled), R.drawable.art_clock) { ScheduledChecksSection(vm) } }
                item { Section(stringResource(R.string.sec_termux), R.drawable.art_phone) { TermuxSection(vm) } }
                item { Section(stringResource(R.string.sec_android_control), R.drawable.art_options) { AndroidControlSection(vm) } }
            }
            group("safety", "Safety and storage", "What needs your yes, and space on the phone", R.drawable.art_shield) {
                item {
                    val guard by vm.store.guardrails.collectAsState()
                    val ctxTokens by vm.store.contextTokens.collectAsState()
                    Section(stringResource(R.string.sec_safety), R.drawable.art_shield) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(A.surface).border(1.dp, A.border, RoundedCornerShape(16.dp)).padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Ask before dangerous commands", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                                Text("rm -rf, database drops, force pushes, production deploys and file deletes", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
                            }
                            Switch(
                                checked = guard, onCheckedChange = { vm.store.setGuardrails(it); vm.runner.alwaysApprove.clear() },
                                colors = SwitchDefaults.colors(checkedTrackColor = A.accent, checkedThumbColor = A.onAccent, uncheckedTrackColor = A.border, uncheckedThumbColor = A.dim, uncheckedBorderColor = Color.Transparent),
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        Text("Context window of your model", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp, start = 2.dp))
                        val ctxExplicit by vm.store.contextExplicit.collectAsState()
                        Segmented(
                            listOf("0" to "Auto", "32000" to "32k", "128000" to "128k", "256000" to "256k", "1000000" to "1M"),
                            if (ctxExplicit) ctxTokens.toString() else "0",
                        ) { vm.store.setContextTokens(it.toInt()) }
                        Text(
                            if (ctxExplicit) "Using your choice: ${com.aura.agent.agent.ContextMeter.format(ctxTokens)} tokens, for the header meter and for the automatic summarising." else "Auto: using the model's own window when its provider lists one (now ${com.aura.agent.agent.ContextMeter.format(vm.store.contextLimit())}), otherwise 128k. Pick a size to override it.",
                            color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 6.dp, start = 2.dp).testTag("context-hint"),
                        )
                        Text(
                            "At about 75% Zauric summarises older steps automatically so long sessions never hit the token limit. Every turn that changes files also gets a checkpoint you can restore.",
                            color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 10.dp),
                        )
                    }
                }
                item { Section(stringResource(R.string.sec_rules), R.drawable.art_shield) { ApprovalRulesSection(vm) } }
                item { Section("Tool rules", R.drawable.art_shield) { ToolRulesSection(vm) } }
                item { Section("Storage", R.drawable.art_box) { StorageSection(vm) } }
            }
            item {
                Text("Zauric 1.0  -  runs keep going in the background and notify you when finished. Zauric finds fitting skills by itself, in its own library and in the public catalogue of ${com.aura.agent.data.SkillLibrary.catalog.removePrefix("https://")}, which gets only a few search words. Skills from there are written by other people and not checked.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 30.dp))
            }
        }
    }
}

@Composable
private fun SkillDialogs(
    vm: MainVM, view: com.aura.agent.data.Skill?, onCloseView: () -> Unit, creating: Boolean, onCloseCreate: () -> Unit,
    importing: Boolean, onCloseImport: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    if (view != null || creating) {
        val editable = creating || view?.builtin == false
        var name by remember(view?.id, creating) { mutableStateOf(view?.name ?: "") }
        var desc by remember(view?.id, creating) { mutableStateOf(view?.description ?: "") }
        var body by remember(view?.id, creating) { mutableStateOf(view?.instructions ?: "") }
        val close = { onCloseView(); onCloseCreate() }
        AlertDialog(
            onDismissRequest = close, containerColor = A.surface,
            title = { Text(if (creating) "New skill" else view!!.name, fontFamily = HeadFont) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (editable) {
                        Field("Name", name, { name = it }, placeholder = "release-notes")
                        Field("When to use it", desc, { desc = it }, placeholder = "One sentence")
                        Field("Instructions", body, { body = it }, singleLine = false, minLines = 6, placeholder = "Step by step instructions")
                    } else {
                        Text(view!!.description, color = A.dim, fontSize = 13.sp)
                        Text(view.instructions, color = A.text, fontSize = 14.sp, lineHeight = 20.sp)
                    }
                }
            },
            confirmButton = {
                if (editable) TextButton({
                    if (name.isNotBlank() && body.isNotBlank()) {
                        val slug = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
                        vm.store.upsertSkill(com.aura.agent.data.Skill(view?.id ?: Ids.id(), slug, desc.trim(), body.trim()))
                        close()
                    }
                }) { Text("Save", color = A.accent) } else TextButton(close) { Text("Close", color = A.accent) }
            },
            dismissButton = {
                if (editable && view != null) TextButton({ vm.store.deleteSkill(view.id); close() }) { Text("Delete", color = A.danger) }
                else if (editable) TextButton(close) { Text("Cancel", color = A.dim) }
            },
        )
    }
    if (importing) {
        var text by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var err by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = onCloseImport, containerColor = A.surface,
            title = { Text("Import skill", fontFamily = HeadFont) },
            text = {
                Column {
                    Text("Paste a SKILL.md, or a link to one (GitHub links work).", color = A.dim, fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    Field("SKILL.md or URL", text, { text = it }, singleLine = false, minLines = 5, mono = true)
                    if (err.isNotBlank()) Text(err, color = A.danger, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                }
            },
            confirmButton = {
                TextButton({
                    busy = true; err = ""
                    scope.launch {
                        val t = text.trim()
                        if (t.startsWith("http://") || t.startsWith("https://")) {
                            vm.importSkill(t).onSuccess { onCloseImport() }.onFailure { err = it.message ?: "Import failed" }
                        } else {
                            val sk = com.aura.agent.data.Skills.parse(t)
                            if (sk == null) err = "Could not find a name and instructions" else { vm.store.upsertSkill(sk); onCloseImport() }
                        }
                        busy = false
                    }
                }, enabled = text.isNotBlank() && !busy) { Text("Import", color = A.accent) }
            },
            dismissButton = { TextButton(onCloseImport) { Text("Cancel", color = A.dim) } },
        )
    }
}

// ------------------------------------------------------------ provider editor

private data class Preset(val name: String, val url: String, val wire: String = "chat")

/** What a key for this address looks like, as the API key box's example. Any other address shows the common "sk-..." form. */
internal fun keyHint(baseUrl: String): String {
    val u = baseUrl.lowercase()
    return when {
        "generativelanguage.googleapis.com" in u -> "AQ.Ab8..."
        "nvidia.com" in u -> "nvapi-..."
        "api.openai.com" in u -> "sk-proj-..."
        "anthropic.com" in u -> "sk-ant-..."
        "openrouter.ai" in u -> "sk-or-v1-..."
        "groq.com" in u -> "gsk_..."
        "api.x.ai" in u -> "xai-..."
        "huggingface.co" in u -> "hf_..."
        "localhost" in u || "127.0.0.1" in u || Regex("""//(192\.168|10\.|172\.(1[6-9]|2\d|3[01]))""").containsMatchIn(u) -> "usually not needed for a local server"
        else -> "sk-..."
    }
}

private val presets = mapOf(
    "gemini" to Preset("Google AI", "https://generativelanguage.googleapis.com/v1beta/openai"),
    "nvidia" to Preset("NVIDIA NIM", "https://integrate.api.nvidia.com/v1"),
    "openai" to Preset("OpenAI", "https://api.openai.com/v1"),
    "local" to Preset("Local server", "http://192.168.1.10:11434/v1"),
    "custom" to Preset("", ""),
    "paste" to Preset("", ""),
)

@Composable
fun ProviderEditor(vm: MainVM, route: Route.Provider) {
    val scope = rememberCoroutineScope()
    val existing = remember(route) { vm.store.providers.value.firstOrNull { it.id == route.id } }
    val preset = remember(route) { presets[route.preset] ?: Preset("", "") }
    var name by remember(route) { mutableStateOf(existing?.name ?: preset.name) }
    var baseUrl by remember(route) { mutableStateOf(existing?.baseUrl ?: preset.url) }
    var apiKey by remember(route) { mutableStateOf(existing?.apiKey ?: "") }
    var wire by remember(route) { mutableStateOf(existing?.wire ?: preset.wire) }
    var modelsUrl by remember(route) { mutableStateOf(existing?.modelsUrl ?: "") }
    var headers by remember(route) { mutableStateOf(existing?.headers?.entries?.joinToString("\n") { "${it.key}: ${it.value}" } ?: "") }
    var models by remember(route) { mutableStateOf(existing?.let { (it.models + it.skipped).distinct().let { l -> if (it.skipped.isEmpty()) l else l.sorted() } } ?: emptyList()) }
    var off by remember(route) { mutableStateOf(existing?.skipped?.toSet() ?: emptySet()) }
    var pick by remember(route) { mutableStateOf(existing?.pick ?: "all") }
    var pickNote by remember(route) { mutableStateOf("") }
    var defaultModel by remember(route) { mutableStateOf(existing?.defaultModel ?: "") }
    var query by remember(route) { mutableStateOf("") }
    var busy by remember(route) { mutableStateOf(false) }
    var error by remember(route) { mutableStateOf("") }
    var importOpen by remember(route) { mutableStateOf(existing == null && route.preset == "paste") }
    var manual by remember(route) { mutableStateOf("") }
    var rpm by remember(route) { mutableStateOf(existing?.rpm?.takeIf { it > 0 }?.toString() ?: "") }
    var reasoning by remember(route) { mutableStateOf(existing?.reasoning ?: "auto") }
    var blockedMap by remember(route) { mutableStateOf(existing?.blocked ?: emptyMap()) }
    var freeList by remember(route) { mutableStateOf(existing?.free ?: emptyList()) }
    var priced by remember(route) { mutableStateOf(existing?.priced ?: false) }
    var contextMap by remember(route) { mutableStateOf(existing?.contexts ?: emptyMap()) }
    var priceMap by remember(route) { mutableStateOf(existing?.prices ?: emptyMap()) }
    var fallbackId by remember(route) { mutableStateOf(existing?.fallbackId ?: "") }
    var limitedNote by remember(route) { mutableStateOf(false) }
    // a provider set to free or paid lists just those; the rest is one tap away. This belongs to this provider alone
    var showOff by remember(route) { mutableStateOf(false) }

    fun build() = Provider(
        id = existing?.id ?: Ids.id(), name = name.trim(), baseUrl = baseUrl.trim().trimEnd('/'), apiKey = apiKey.trim(), wire = wire,
        modelsUrl = modelsUrl.trim(),
        headers = com.aura.agent.net.Llm.parseHeaders(headers),
        models = models.filter { it !in off }, skipped = models.filter { it in off }, pick = pick, defaultModel = defaultModel.ifBlank { models.firstOrNull { it !in off }.orEmpty() },
        rpm = rpm.toIntOrNull()?.coerceIn(0, 100000) ?: 0, reasoning = reasoning, blocked = blockedMap, free = freeList.filter { it in models }, priced = priced, contexts = contextMap.filterKeys { it in models }, prices = priceMap.filterKeys { it in models }, fallbackId = fallbackId,
    )
    val built = remember { mutableStateOf<Provider?>(null) }
    fun usable(m: String) = (blockedMap[m] ?: com.aura.agent.net.ModelGuard.heuristic(m)) == null
    /** takes over which models are off; the default is always one that is on */
    fun choose(now: Set<String>, how: String) {
        off = now; pick = how; pickNote = ""
        if (defaultModel.isBlank() || defaultModel in now) defaultModel = models.firstOrNull { it !in now && usable(it) }.orEmpty()
    }
    val group = com.aura.agent.data.ModelPick.group(pick)
    fun inGroup(m: String) = com.aura.agent.data.ModelPick.inGroup(m, freeList, group)
    /** one or more circles tapped: the list stays on the free (or paid) models the user is choosing from */
    fun tick(now: Set<String>) = choose(now, com.aura.agent.data.ModelPick.kind(models.filter { usable(it) }, freeList, group, now))
    val badHeader = remember(headers) { com.aura.agent.net.Llm.headerProblem(headers) }

    val filtered = remember(models, query, group, freeList, showOff, blockedMap) { models.filter { (query.isBlank() || it.contains(query, true)) && (blockedMap[it] ?: com.aura.agent.net.ModelGuard.heuristic(it)) == null && (showOff || inGroup(it)) } }

    Column(Modifier.fillMaxSize().background(A.page).statusBarsPadding().navigationBarsPadding().imePadding()) {
        TopBar(if (existing == null) "New provider" else "Edit provider", { vm.go(Route.Settings) }) {
            PillButton("Import", { importOpen = true }, primary = false, modifier = Modifier.padding(end = 10.dp))
        }
        LazyColumn(Modifier.weight(1f).testTag("editor-list"), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { Spacer(Modifier.height(4.dp)); Field("Name", name, { name = it }, placeholder = "My provider") }
            item { Field("Base URL", baseUrl, { baseUrl = it }, placeholder = "https://api.example.com/v1") }
            item { Field("API key", apiKey, { apiKey = it }, secret = true, placeholder = keyHint(baseUrl), tag = "provider-key") }
            item {
                Column {
                    Text("Request format", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp, start = 2.dp))
                    Segmented(listOf("auto" to "Auto", "chat" to "Chat", "responses" to "Resp.", "anthropic" to "Messages", "gemini" to "Google"), wire) { wire = it }
                    Text(when (wire) {
                        "chat" -> "Chat Completions (/chat/completions): Groq, NVIDIA, OpenRouter, most gateways."
                        "responses" -> "Responses (/responses): newer servers."
                        "anthropic" -> "Anthropic Messages (/v1/messages), sent with an x-api-key header."
                        "gemini" -> "Google native (generateContent), sent with an x-goog-api-key header."
                        else -> "Auto picks the format from the address (Anthropic and Google AI hosts get their own format, everything else Chat) and switches between Chat and Responses by itself if the server asks for the other."
                    }, color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 6.dp, start = 2.dp).testTag("wire-note"))
                }
            }
            item { Field("Models URL (optional)", modelsUrl, { modelsUrl = it }, placeholder = "defaults to base URL + /models") }
            item {
                Column {
                    Text("Send the thinking level (reasoning effort)", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp, start = 2.dp))
                    Segmented(listOf("auto" to "Auto", "on" to "Always", "off" to "Never"), reasoning) { reasoning = it }
                    Text("Auto sends it only to hosts known to accept it. If a model rejects it, Zauric retries without it.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 6.dp, start = 2.dp))
                }
            }
            item {
                val others = vm.store.providers.collectAsState().value.filter { it.id != existing?.id }
                Column {
                    Text("Backup provider", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp, start = 2.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("" to "None").plus(others.map { it.id to it.name }).forEach { (id, label) ->
                            val sel = fallbackId == id
                            Text(label, color = if (sel) A.onAccent else A.dim, fontSize = 13.sp, maxLines = 1,
                                modifier = Modifier.testTag("backup-${id.ifBlank { "none" }}").clip(PillShape).background(if (sel) A.accent else A.bubble).clickable { fallbackId = id }.padding(horizontal = 14.dp, vertical = 8.dp))
                        }
                    }
                    Text("If this provider is rate limited (429), refuses the key or is down, Zauric continues on the backup by itself and tells you in the chat. After a failure the backup is used first for a minute.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 6.dp, start = 2.dp))
                }
            }
            item { Field("Requests per minute limit (optional)", rpm, { rpm = it.filter { c -> c.isDigit() }.take(5) }, placeholder = "empty = automatic (Google AI 10, NVIDIA 30)") }
            item {
                Column {
                    Field("Custom headers (one per line)", headers, { headers = it }, singleLine = false, minLines = 2, mono = true, placeholder = "User-Agent: my-app/1.0\nanthropic-version: 2023-06-01\n(or JSON: {\"User-Agent\": \"my-app/1.0\"})", tag = "headers-field")
                    Text("Sent with every request to this provider, on top of the usual ones, so a User-Agent or API version you set here wins. The API key header (Authorization, x-api-key, x-goog-api-key) can't be replaced while a key is set. Saved only on this phone.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 6.dp, start = 2.dp))
                    badHeader?.let { Text(it, color = A.danger, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp, start = 2.dp).testTag("headers-error")) }
                }
            }
            item {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Models", color = A.text, fontFamily = HeadFont, fontSize = 20.sp, modifier = Modifier.weight(1f))
                        val can = models.count { usable(it) && inGroup(it) }
                        if (can > 0) Text("${models.count { usable(it) && it !in off }} of $can ${if (group == "all") "" else "$group "}chosen", color = A.dim, fontSize = 14.sp, modifier = Modifier.testTag("chosen-count"))
                    }
                    Spacer(Modifier.height(10.dp))
                    PillButton(if (models.isEmpty()) "Fetch models" else "Refresh models", {
                        busy = true; error = ""
                        scope.launch {
                            vm.fetchModels(build()).onSuccess { full ->
                                val list = full.models; val had = models.filter { it !in off }
                                models = list; blockedMap = full.blocked; freeList = full.free.toList(); priced = full.priced; contextMap = full.contexts; priceMap = full.prices; limitedNote = full.limitedToFree
                                off = if (had.isEmpty()) emptySet() else com.aura.agent.data.ModelPick.again(list, full.blocked, full.free, full.priced, pick, had); pickNote = ""
                                if (defaultModel.isBlank() || defaultModel !in list || defaultModel in full.blocked || defaultModel in off) defaultModel = list.firstOrNull { it !in full.blocked && it !in off }.orEmpty()
                                if (list.isEmpty()) error = "The endpoint returned no models. Add one manually below."
                                else if (full.blocked.isNotEmpty()) error = "${full.blocked.size} models are greyed out: they cannot do normal chat (live, speech, embedding or image models)."
                            }.onFailure { error = it.message ?: "Could not fetch models" }
                            busy = false
                        }
                    }, enabled = baseUrl.isNotBlank(), loading = busy)
                    if (error.isNotBlank()) Text(error, color = A.danger, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Field("Add a model manually", manual, { manual = it }, modifier = Modifier.weight(1f), placeholder = "model-id")
                        Spacer(Modifier.width(8.dp))
                        IconBtn(R.drawable.ic_plus, {
                            val m = manual.trim()
                            if (m.isNotEmpty()) {
                                val why = com.aura.agent.net.ModelGuard.heuristic(m)
                                if (why != null) error = "$m cannot be used for chat: $why." else { error = ""; if (m !in models) models = listOf(m) + models; off = off - m; if (defaultModel.isBlank()) defaultModel = m; manual = "" }
                            }
                        }, bg = A.bubble, modifier = Modifier.padding(top = 20.dp))
                    }
                    if (models.size > 8) {
                        Spacer(Modifier.height(12.dp))
                        Field("Filter", query, { query = it }, placeholder = "Search models")
                    }
                }
            }
            item {
                val hidden = models.count { (blockedMap[it] ?: com.aura.agent.net.ModelGuard.heuristic(it)) != null }
                if (hidden > 0) Text("$hidden models that are not for chatting (images, music, speech, embeddings) are hidden.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(bottom = 4.dp).testTag("hidden-note"))
                if (limitedNote) Text("No API key is set, so only the free models are listed: paid ones need a key. Add a key and refresh to see them all.", color = A.accent, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(bottom = 4.dp).testTag("limited-note"))
                if (models.any { usable(it) }) Column(Modifier.padding(top = 6.dp, bottom = 10.dp)) {
                    Text("Models to use", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp, start = 2.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("all" to "Choose all", "free" to "Choose free", "paid" to "Choose paid").forEach { (k, label) ->
                            val on = group == k
                            Text(label, color = if (on) A.onAccent else A.text, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                                modifier = Modifier.testTag("choose-$k").clip(PillShape).background(if (on) A.accent else A.bubble).clickable {
                                    val now = com.aura.agent.data.ModelPick.off(models.filter { usable(it) }, freeList, priced, k)
                                    if (now != null) { choose(now, k); showOff = false }
                                    else pickNote = if (!priced) "This provider does not say which models are free or paid. Tap the circles to choose them yourself." else "This provider has no $k models."
                                }.padding(horizontal = 16.dp, vertical = 9.dp))
                        }
                    }
                    Text(pickNote.ifBlank { "Only ticked models appear in Zauric. Tap a circle to tick or untick ${if (group == "all") "a" else "a $group"} model, tap a name to make it the default." }, color = if (pickNote.isBlank()) A.dim else A.accent, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 6.dp, start = 2.dp).testTag("choose-note"))
                }
                val mine = models.filter { usable(it) && inGroup(it) }
                if (mine.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    // the default stays ticked, so there is always a model to talk to
                    val keep = defaultModel.takeIf { it in mine } ?: mine.first()
                    listOf(Triple("tick-all", "Tick all", { tick(off - mine.toSet()) }), Triple("untick-all", "Untick all", { tick(models.filter { usable(it) && it != keep }.toSet()); pickNote = "$keep stays ticked: Zauric needs at least one model. Now tick the ones you want." })).forEach { (tag, label, go) ->
                        Text(label, color = A.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.testTag(tag).clip(PillShape).clickable { go() }.padding(horizontal = 4.dp, vertical = 10.dp))
                    }
                }
                val rest = models.count { usable(it) && !inGroup(it) }
                if (rest > 0) Text(
                    if (showOff) "Hide the ${if (group == "free") "paid" else "free"} models" else "Show the $rest ${if (group == "free") "paid" else "free"} ${if (rest == 1) "model" else "models"} too", color = A.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.testTag("show-off").clip(PillShape).clickable { showOff = !showOff }.padding(horizontal = 4.dp, vertical = 10.dp))
                if (!priced && models.isNotEmpty()) Text(stringResource(R.string.price_unknown), color = A.dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(bottom = 4.dp)) }
            items(filtered.take(300), key = { it }) { m ->
                val sel = m == defaultModel
                val why = blockedMap[m] ?: com.aura.agent.net.ModelGuard.heuristic(m)
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (sel) A.bubble else Color.Transparent)
                        .clickable(enabled = why == null) { defaultModel = m; if (m in off) tick(off - m) }.padding(end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val on = m !in off
                    Box(Modifier.size(48.dp).testTag("use-$m").clip(androidx.compose.foundation.shape.CircleShape).toggleable(on, role = androidx.compose.ui.semantics.Role.Checkbox) {
                        if (!on) tick(off - m)
                        else if (models.count { x -> usable(x) && x !in off } > 1) tick(off + m)
                        else pickNote = "At least one model stays chosen."
                    }.semantics { contentDescription = "Use $m" }, contentAlignment = Alignment.Center) {
                        Box(Modifier.size(22.dp).clip(androidx.compose.foundation.shape.CircleShape).background(if (on) A.accent else Color.Transparent).border(1.5.dp, if (on) A.accent else A.dim, androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) {
                            if (on) AIcon(R.drawable.ic_check, tint = A.onAccent, size = 14.dp)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(m, color = if (why == null && on) A.text else if (why == null) A.dim else A.dim.copy(alpha = 0.6f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (m in freeList) FreeBadge()
                        }
                        if (why != null) Text(why, color = A.dim, fontSize = 11.sp, lineHeight = 15.sp)
                    }
                    if (sel) { Text("default", color = A.accent, fontSize = 12.sp); Spacer(Modifier.width(6.dp)); AIcon(R.drawable.ic_check, tint = A.accent, size = 18.dp) }
                }
            }
            item {
                if (filtered.size > 300) Text("${filtered.size - 300} more. Use the search field to find them.", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(start = 2.dp))
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton("Save provider", {
                        val p = build()
                        vm.store.upsertProvider(p)
                        if (vm.store.activeProvider.value == p.id && p.defaultModel.isNotBlank() && vm.store.activeModel.value !in p.models) vm.store.select(p.id, p.defaultModel)
                        vm.go(Route.Settings)
                    }, enabled = name.isNotBlank() && baseUrl.isNotBlank() && badHeader == null, modifier = Modifier.weight(1f).testTag("save-provider"))
                    if (existing != null) PillButton("Delete", { vm.store.deleteProvider(existing.id); vm.go(Route.Settings) }, primary = false, danger = true)
                }
            }
        }
    }

    if (importOpen) {
        var text by remember { mutableStateOf("") }
        var err by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { importOpen = false }, containerColor = A.surface,
            title = { Text("Import config", fontFamily = HeadFont) },
            text = {
                Column {
                    Text("Paste a provider block (TOML with [model_providers.NAME]).", color = A.dim, fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    Field("Config", text, { text = it }, singleLine = false, minLines = 6, mono = true, tag = "import-config-text")
                    if (err.isNotBlank()) Text(err, color = A.danger, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                }
            },
            confirmButton = {
                TextButton({
                    val p = Toml.parseProvider(text)
                    if (p == null) err = "No [model_providers.*] table with base_url found" else {
                        name = p.name; baseUrl = p.baseUrl; apiKey = p.apiKey; wire = p.wire; modelsUrl = p.modelsUrl
                        headers = p.headers.entries.joinToString("\n") { "${it.key}: ${it.value}" }
                        if (p.models.isNotEmpty()) { models = (p.models + models).distinct(); off = off - p.models.toSet(); defaultModel = p.defaultModel }
                        importOpen = false
                    }
                }, modifier = Modifier.testTag("import-config-go")) { Text("Import", color = A.accent) }
            },
            dismissButton = { TextButton({ importOpen = false }) { Text("Cancel", color = A.dim) } },
        )
    }
}
