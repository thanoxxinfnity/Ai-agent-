package com.aura.agent.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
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
import com.aura.agent.R
import com.aura.agent.agent.DriveAuth
import com.aura.agent.agent.S3Sign
import com.aura.agent.data.Attachments
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The steps to get the user's own Google Cloud keys for Drive, each with its page. */
internal val DRIVE_STEPS = listOf(
    "Make a project in Google Cloud (free)" to "https://console.cloud.google.com/projectcreate",
    "Turn on the Google Drive API in it" to "https://console.cloud.google.com/apis/library/drive.googleapis.com",
    "Set up the sign-in screen: External, add your email as a test user, then Publish app (otherwise the sign-in ends after 7 days)" to "https://console.cloud.google.com/auth/overview",
    "Create credentials > OAuth client ID > \"TVs and Limited Input devices\", and copy its Client ID and Client secret" to "https://console.cloud.google.com/apis/credentials",
)
internal const val DRIVE_KEYS_URL = "https://console.cloud.google.com/apis/credentials"

/**
 * Settings > Files Aura sends: where files from the sandbox are kept. Outside the phone Aura keeps only a link and downloads a file
 * when it is opened or saved, so the app stays small.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun FilesSection(vm: MainVM) {
    val cfg by vm.extras.fileStore.collectAsState()
    val ghUser by vm.store.githubUser.collectAsState()
    val ghToken by vm.store.githubToken.collectAsState()
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    @Composable fun Chip(label: String, on: Boolean, tag: String, onClick: () -> Unit) {
        Text(label, color = if (on) A.onAccent else A.text, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.clip(CircleShape).background(if (on) A.accent else A.surface).border(1.dp, if (on) A.accent else A.border, CircleShape)
                .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp).testTag(tag))
    }
    @Composable fun Note(text: String, tag: String? = null, danger: Boolean = false) = Text(text, color = if (danger) A.danger else A.dim, fontSize = 12.sp, lineHeight = 17.sp,
        modifier = Modifier.padding(start = 2.dp, bottom = 10.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier))
    @Composable fun Link(text: String, url: String, tag: String) = Text(text, color = A.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(bottom = 8.dp).clip(RoundedCornerShape(8.dp)).clickable { runCatching { uri.openUri(url) } }.padding(horizontal = 2.dp, vertical = 4.dp).testTag(tag))

    Text("Files the AI gives you from a sandbox (an APK, a zip, pictures). Outside the phone, Aura keeps only a link in the chat and downloads a file when you open or save it, so the app stays small.",
        color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 10.dp, start = 2.dp))
    Text("Where files go", color = A.dim, fontSize = 12.sp, modifier = Modifier.padding(start = 2.dp, bottom = 4.dp))
    // all five places in view at once: the chips wrap onto a second line instead of hiding off the edge
    FlowRow(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("phone" to "This phone", "github" to "My GitHub", "drive" to "Google Drive", "s3" to "S3 storage", "host" to "Free host (no key)").forEach { (k, l) ->
            Chip(l, cfg.kind == k, "files-store-$k") { vm.extras.updateFileStore { it.copy(kind = k) } }
        }
    }
    when (cfg.kind) {
        "phone" -> {
            val used by produceState<Long?>(null) { value = withContext(Dispatchers.IO) { vm.phoneFilesBytes() } }
            Note("Files are saved inside Aura, so big files (APKs, videos) make the app bigger. Pick another place to keep only links." +
                (used?.let { "\nFiles in Aura now: " + Attachments.human(it) + "." } ?: ""), "files-phone-note")
        }
        "github" -> {
            if (ghToken.isBlank()) Note("Connect GitHub first (Settings > GitHub, above). Until then files go to the phone.", "files-github-missing", danger = true)
            var repo by remember(cfg.repo) { mutableStateOf(cfg.repo) }
            Field("Repository", repo, { repo = it; vm.extras.updateFileStore { c -> c.copy(repo = it) } }, placeholder = "aura-files", mono = true, tag = "files-github-repo")
            Spacer(Modifier.height(10.dp))
            CardRow {
                Column(Modifier.weight(1f)) {
                    Text("Anyone with the link can download", color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text("Off: a private repository; the app downloads with your GitHub sign-in.", color = A.dim, fontSize = 12.sp, lineHeight = 16.sp)
                }
                AuraSwitch(cfg.repoPublic, "files-github-public") { on -> vm.extras.updateFileStore { it.copy(repoPublic = on) } }
            }
            val owner = ghUser.ifBlank { "you" }
            Note("Each file becomes a release download in github.com/" + (if ('/' in cfg.repo) cfg.repo else "$owner/${cfg.repo}") +
                " (made on first use; it is never made public afterwards by Aura), up to 2 GB each. APKs you build land there too.", "files-github-note")
        }
        "drive" -> DriveSetup(vm, cfg, { t, g, d -> Note(t, g, d) }, { t, u, g -> Link(t, u, g) }, clipboard, uri)
        "s3" -> {
            var ep by remember { mutableStateOf(cfg.s3Endpoint) }
            var bucket by remember { mutableStateOf(cfg.s3Bucket) }
            var region by remember { mutableStateOf(cfg.s3Region) }
            var access by remember { mutableStateOf(cfg.s3Access) }
            var secret by remember { mutableStateOf(cfg.s3Secret) }
            var busy by remember { mutableStateOf(false) }
            var msg by remember { mutableStateOf("") }
            var bad by remember { mutableStateOf(false) }
            Note("Your own storage that speaks S3: Cloudflare R2 and Backblaze B2 give 10 GB free; Wasabi, MinIO and AWS S3 work too. The keys stay on this phone, encrypted, and reach your sandbox only while it works on a task.")
            Link("Cloudflare R2 (10 GB free)", "https://dash.cloudflare.com/?to=/:account/r2/overview", "files-s3-r2")
            Link("Backblaze B2 (10 GB free)", "https://www.backblaze.com/sign-up/cloud-storage", "files-s3-b2")
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Field("Endpoint", ep, { ep = it; msg = "" }, placeholder = "https://<account>.r2.cloudflarestorage.com", mono = true, tag = "files-s3-endpoint")
                Field("Bucket", bucket, { bucket = it; msg = "" }, placeholder = "my-files", mono = true, tag = "files-s3-bucket")
                Field("Region", region, { region = it; msg = "" }, placeholder = "auto (R2), us-west-004 (B2)...", mono = true, tag = "files-s3-region")
                Field("Access key ID", access, { access = it; msg = "" }, mono = true, tag = "files-s3-access")
                Field("Secret access key", secret, { secret = it; msg = "" }, secret = true, mono = true, tag = "files-s3-secret")
                PillButton("Save and check", {
                    busy = true; msg = ""
                    scope.launch {
                        val next = cfg.copy(s3Endpoint = ep, s3Bucket = bucket, s3Region = region, s3Access = access, s3Secret = secret)
                        vm.extras.setFileStore(next)
                        val err = S3Sign.check(vm.extras.fileStore.value)
                        bad = err != null; msg = err?.let { "Not working yet: $it" } ?: "Works: files will be kept in $bucket."
                        busy = false
                    }
                }, enabled = ep.isNotBlank() && bucket.isNotBlank() && access.isNotBlank() && secret.isNotBlank(), loading = busy, modifier = Modifier.testTag("files-s3-save"))
                if (msg.isNotBlank()) Text(msg, color = if (bad) A.danger else A.ok, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.testTag("files-s3-msg"))
            }
            if (!cfg.s3Ready) Note("Not set up yet: files still go to the phone.", "files-not-ready")
        }
        "host" -> Note("No key needed. Files go to catbox.moe (kept for good, up to 200 MB), else temp.sh (up to 4 GB, kept 3 days), else gofile.io. " +
            "Anyone who has the link can download the file, so do not use this for private files. When the sandbox cannot reach these hosts, the phone uploads the file and keeps only the link.", "files-host-note")
    }
}

@Composable
private fun DriveSetup(
    vm: MainVM, cfg: com.aura.agent.data.FileStoreConfig, note: @Composable (String, String?, Boolean) -> Unit, link: @Composable (String, String, String) -> Unit,
    clipboard: androidx.compose.ui.platform.ClipboardManager, uri: androidx.compose.ui.platform.UriHandler,
) {
    val scope = rememberCoroutineScope()
    var id by remember { mutableStateOf(cfg.driveClientId) }
    var secret by remember { mutableStateOf(cfg.driveSecret) }
    var code by remember { mutableStateOf<DriveAuth.Code?>(null) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    if (cfg.driveReady) {
        CardRow(Modifier.testTag("files-drive-ready")) {
            AIcon(R.drawable.ic_check, tint = A.ok, size = 18.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Google Drive is signed in", color = A.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text((if (cfg.driveEmail.isNotBlank()) cfg.driveEmail + ". " else "") + "Files go into the Aura folder; Aura can see only the files it put there.", color = A.dim, fontSize = 12.sp, lineHeight = 16.sp)
            }
            PillButton("Sign out", { vm.extras.updateFileStore { it.copy(driveRefresh = "", driveFolder = "", driveEmail = "") }; code = null }, primary = false, danger = true, modifier = Modifier.testTag("files-drive-signout"))
        }
        return
    }
    note("A Drive API key alone cannot save files to your Drive: Google asks you to sign in once. For that you need your own free Google Cloud keys (about 5 minutes, one time):", "files-drive-why", false)
    DRIVE_STEPS.forEachIndexed { i, (text, url) ->
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(10.dp)).clickable { runCatching { uri.openUri(url) } }.padding(horizontal = 2.dp, vertical = 2.dp).testTag("files-drive-step-${i + 1}")) {
            Text("${i + 1}.", color = A.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.width(20.dp))
            Text(text, color = A.text, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f))
            AIcon(R.drawable.ic_chevron_right, tint = A.dim, size = 14.dp)
        }
    }
    link("Get your Drive keys (Google Cloud)", DRIVE_KEYS_URL, "files-drive-help")
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Field("Client ID", id, { id = it; msg = "" }, placeholder = "...apps.googleusercontent.com", mono = true, tag = "files-drive-id")
        Field("Client secret", secret, { secret = it; msg = "" }, secret = true, mono = true, tag = "files-drive-secret")
        val c = code
        if (c == null) PillButton("Sign in to Google Drive", {
            busy = true; msg = ""
            job = scope.launch {
                try {
                    vm.extras.updateFileStore { it.copy(driveClientId = id, driveSecret = secret, driveRefresh = "", driveFolder = "") }
                    val got = DriveAuth.begin(id)
                    code = got
                    runCatching { uri.openUri(got.url) }
                    val refresh = DriveAuth.await(id, secret, got)
                    val ready = DriveAuth.setup(vm.extras.fileStore.value.copy(driveClientId = id, driveSecret = secret, driveRefresh = refresh))
                    vm.extras.setFileStore(ready)
                    code = null
                } catch (e: kotlinx.coroutines.CancellationException) { throw e
                } catch (e: Exception) { msg = e.message ?: "Google sign-in did not work."; code = null
                } finally { busy = false }
            }
        }, enabled = id.isNotBlank() && secret.isNotBlank(), loading = busy, modifier = Modifier.testTag("files-drive-signin"))
        else Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(A.surface).border(1.dp, A.accent, RoundedCornerShape(16.dp)).padding(16.dp).testTag("files-drive-code"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("On Google's page, enter this code and allow Aura:", color = A.dim, fontSize = 13.sp)
            Text(c.user, color = A.text, fontSize = 26.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, modifier = Modifier.testTag("files-drive-user-code"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                PillButton("Open the page", { runCatching { uri.openUri(c.url) } }, modifier = Modifier.testTag("files-drive-open"))
                PillButton("Copy code", { clipboard.setText(androidx.compose.ui.text.AnnotatedString(c.user)) }, primary = false)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(14.dp), color = A.accent, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Waiting for Google...", color = A.dim, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text("Cancel", color = A.accent, fontSize = 13.sp, modifier = Modifier.clickable { job?.cancel(); code = null; busy = false }.padding(6.dp))
            }
        }
        if (msg.isNotBlank()) Text(msg, color = A.danger, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.testTag("files-drive-msg"))
    }
    note("Not signed in yet: files still go to the phone.", "files-not-ready", false)
}
