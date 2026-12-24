package com.aura.agent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aura.agent.MainVM
import com.aura.agent.agent.StudioHub
import kotlinx.coroutines.launch

/**
 * Settings > Headless Blender & Godot Studio (3D Tools), laid out like Cloud services: the studio's address (required), an optional
 * login, Save & Connect with a live Connected / Disconnected badge, safe mode (one tool at a time), and Auto-Setup Tools, which
 * installs or checks Blender, then Godot, then the APK kit on that machine.
 */
@Composable
fun StudioSection(vm: MainVM) {
    val savedUrl by vm.extras.studioUrl.collectAsState()
    val savedUser by vm.extras.studioUser.collectAsState()
    val savedPass by vm.extras.studioPass.collectAsState()
    val safe by vm.extras.studioSafe.collectAsState()
    val apk by vm.extras.studioApk.collectAsState()
    val autoUpdate by vm.extras.studioUpdate.collectAsState()
    val conn by vm.studio.conn.collectAsState()
    val info by vm.studio.info.collectAsState()
    val problem by vm.studio.problem.collectAsState()
    val log by vm.studio.log.collectAsState()
    val settingUp by vm.studio.settingUp.collectAsState()
    val setupNote by vm.studio.note.collectAsState()
    var url by remember(savedUrl) { mutableStateOf(savedUrl) }
    var user by remember(savedUser) { mutableStateOf(savedUser) }
    var pass by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // the badge is live: a saved studio is asked when Settings opens
    LaunchedEffect(savedUrl) { if (savedUrl.isNotBlank() && conn == StudioHub.Conn.NONE) runCatching { vm.studio.check() } }

    Text("Optional: a machine of yours where the AI runs Blender and Godot without a screen. It sculpts and textures 3D models and exports them as .glb (Blender), and makes Godot scenes and scripts and builds APKs (Godot), then gives you the files in the chat.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 8.dp, start = 2.dp))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        StudioBadge(conn, info, problem, savedUrl.isNotBlank())
        Field("Server / Sandbox URL (required to connect)", url, { url = it; note = "" }, placeholder = "https://your-sandbox.example.com", mono = true, tag = "studio-url")
        Field("Username (Optional)", user, { user = it; note = "" }, placeholder = "username", mono = true, tag = "studio-user")
        Field("Password (Optional)", pass, { pass = it; note = "" }, placeholder = if (savedPass.isNotBlank()) "saved (type to change it)" else "password", secret = true, mono = true, tag = "studio-pass")
        Text("Leave the username and password empty and Aura connects without a login; fill them in and every request carries them (HTTP Basic). Every request also has the ngrok-skip-browser-warning header and the other tunnels' ones. Any address works, as for the sandbox: Aura's server behind any tunnel, or a web terminal such as ttyd (Daytona). Your sandbox's own address works too. With \"Run tasks on the sandbox\" on, your sandbox drives the studio itself, so Blender and Godot keep working when your phone is offline. Stored encrypted on this phone.", color = A.dim, fontSize = 12.sp, lineHeight = 17.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PillButton(if (conn == StudioHub.Conn.CHECKING) "Connecting..." else "Save & Connect", {
                val p = StudioHub.problem(url.trim())
                if (p != null) { bad = true; note = p }
                else {
                    vm.extras.setStudio(com.aura.agent.net.SandboxAddress.tidy(url), user, pass)
                    pass = ""; bad = false; note = ""
                    scope.launch {
                        when (vm.studio.check()) {
                            StudioHub.Conn.CONNECTED -> { bad = false; note = "Saved and connected. The AI can now use Blender and Godot there" + (if (vm.studio.info.value?.let { it.blender == null || it.godot == null } != false) "; press Auto-Setup Tools to install them." else ".") }
                            else -> { bad = true; note = "Saved, but the studio did not answer: ${vm.studio.problem.value ?: "no answer"}." }
                        }
                    }
                }
            }, enabled = conn != StudioHub.Conn.CHECKING, modifier = Modifier.testTag("studio-save"))
            if (savedUrl.isNotBlank()) PillButton("Disconnect", {
                vm.extras.setStudio("", "", ""); vm.studio.forget(); url = ""; user = ""; pass = ""; bad = false; note = "Disconnected. The AI no longer has the 3D tools."
            }, primary = false, danger = true, modifier = Modifier.testTag("studio-remove"))
        }
        CardRow {
            Column(Modifier.weight(1f)) {
                Text("Safe mode: one tool at a time", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Text("On: Blender and Godot never run at the same time on the studio (each waits for the other), so a machine with 8 GB of memory stays safe. The setup always installs them one after the other: first Blender, then Godot.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
            }
            AuraSwitch(safe, "studio-safe") { vm.extras.setStudioSafe(it) }
        }
        CardRow {
            Column(Modifier.weight(1f)) {
                Text("Include the APK export kit", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Text("Auto-Setup also adds what Godot needs to build Android APKs: Java 17, the Android SDK and Godot's export templates (about 2 GB on the studio).", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
            }
            AuraSwitch(apk, "studio-apk") { vm.extras.setStudioApk(it) }
        }
        CardRow {
            Column(Modifier.weight(1f)) {
                Text("Update by itself", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Text("Once a day Aura looks for a newer stable Blender and Godot and installs it on the studio, when nothing is running there. The new version must pass its checksum and start; if not, yours stays. The version before is kept as blender-previous and godot-previous.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
            }
            AuraSwitch(autoUpdate, "studio-update") { vm.extras.setStudioUpdate(it) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PillButton(if (settingUp) "Setting up..." else "Auto-Setup Tools", { vm.studio.startSetup() }, enabled = savedUrl.isNotBlank() && !settingUp, loading = settingUp, modifier = Modifier.testTag("studio-setup"))
            Text("Installs or checks, in order: Blender (headless), Godot (newest stable)" + (if (apk) ", the APK kit" else "") + ". It can take 10 minutes or more the first time; it goes on if you leave Settings.", color = A.dim, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f))
        }
        if (log.isNotBlank()) Text(
            log.lines().filter { it.isNotBlank() }.takeLast(14).joinToString("\n"), color = A.text, fontSize = 12.sp, lineHeight = 16.sp, fontFamily = FontFamily.Monospace,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(A.code).padding(12.dp).testTag("studio-log"),
        )
        val shown = note.ifBlank { setupNote }
        if (shown.isNotBlank()) Text(shown, color = if ((note.isNotBlank() && bad) || (note.isBlank() && setupNote.contains("problem") || setupNote.startsWith("Setup could not") || setupNote.startsWith("Setup stopped"))) A.danger else A.dim,
            fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.testTag("studio-note"))
    }
}

/** the live state of the studio: a dot and a word, and what is installed there (or why it does not answer) */
@Composable
private fun StudioBadge(conn: StudioHub.Conn, info: StudioHub.Info?, problem: String?, saved: Boolean) {
    val (word, color) = when (conn) {
        StudioHub.Conn.CONNECTED -> "Connected" to A.ok
        StudioHub.Conn.CHECKING -> "Connecting..." to A.dim
        StudioHub.Conn.DISCONNECTED -> "Disconnected" to A.danger
        StudioHub.Conn.NONE -> (if (saved) "Not checked yet" else "Disconnected") to (if (saved) A.dim else A.danger)
    }
    val detail = when {
        conn == StudioHub.Conn.DISCONNECTED -> problem ?: "It does not answer."
        conn == StudioHub.Conn.CONNECTED && info != null -> StudioHub.summary(info) + (info.ramMb?.let { " · ${it / 1024} GB memory" } ?: "") + (info.disk?.let { " · $it disk free" } ?: "")
        conn == StudioHub.Conn.CONNECTED -> problem ?: "Reading what is installed..."
        !saved -> "No studio yet: enter its address below."
        else -> ""
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(A.surface).border(1.dp, A.border, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 12.dp).testTag("studio-status"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(word, color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.testTag("studio-state"))
            if (detail.isNotBlank()) Text(detail, color = A.dim, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.testTag("studio-tools"))
        }
    }
}
