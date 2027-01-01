package com.aura.agent.agent

import com.aura.agent.App
import com.aura.agent.data.Attachment
import com.aura.agent.data.FileStoreConfig
import com.aura.agent.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Where the files the sandbox gives the user are kept (Settings > Files Zauric sends). Outside the phone the sandbox uploads them
 * itself and the chat keeps only a link; the app downloads a file when the user opens or saves it, into a passing copy or the
 * phone's Downloads, so Zauric itself stays small.
 */
object FileStores {
    /** big downloads and uploads: each step may take a while, the whole has no limit */
    private val slow by lazy { Http.client.newBuilder().readTimeout(5, TimeUnit.MINUTES).writeTimeout(5, TimeUnit.MINUTES).build() }

    /** what the sandbox task needs to put files there; null = the phone, as before (or a place not set up yet) */
    fun forSandbox(app: App): JsonObject? {
        val c = app.extras.fileStore.value
        return when (c.kind) {
            "github" -> buildJsonObject { put("kind", "github"); put("repo", c.repo); put("public", c.repoPublic) }
            "drive" -> if (!c.driveReady) null else buildJsonObject {
                put("kind", "drive"); put("client_id", c.driveClientId); put("client_secret", c.driveSecret); put("refresh_token", c.driveRefresh); put("folder", c.driveFolder)
            }
            "s3" -> if (!c.s3Ready) null else buildJsonObject {
                put("kind", "s3"); put("endpoint", c.s3Endpoint); put("bucket", c.s3Bucket); put("region", c.s3Region); put("access_key", c.s3Access); put("secret_key", c.s3Secret)
            }
            "host" -> buildJsonObject { put("kind", "host") }
            else -> null
        }
    }

    /** "Kept in GitHub (u/aura-files)" and so on, for the file card */
    fun keptIn(a: Attachment): String = "Kept in " + (a.label?.takeIf { it.isNotBlank() } ?: when (a.where) {
        "github" -> "GitHub"; "drive" -> "Google Drive"; "s3" -> "your storage"; "host" -> "a free file host"; else -> "the cloud"
    })

    /** a passing copy for a preview or a save; copies older than a day are cleared away */
    fun cacheFile(app: App, a: Attachment): File {
        val dir = File(app.filesDir, "generated/remote").also { it.mkdirs() }
        val now = System.currentTimeMillis()
        dir.listFiles()?.forEach { if (now - it.lastModified() > 86_400_000L) it.delete() }
        return File(dir, com.aura.agent.data.ImageFiles.safeName(a.name))
    }

    /** Downloads a file kept outside the phone into [dest]. */
    suspend fun download(app: App, a: Attachment, dest: File) = withContext(Dispatchers.IO) {
        val url = a.url ?: error("this file has no link")
        val b = when (a.where) {
            "github" -> {
                // a private repository needs the token; GitHub then hands the file out from a signed address (the token is not sent there)
                val tok = app.store.githubToken.value
                if (tok.isNotBlank() && !a.ref.isNullOrBlank()) Request.Builder().url(a.ref).header("Authorization", "Bearer $tok").header("Accept", "application/octet-stream")
                else Request.Builder().url(url)
            }
            "drive" -> {
                val tok = DriveAuth.accessToken(app.extras.fileStore.value)
                Request.Builder().url("${DriveAuth.api}/drive/v3/files/${a.ref}?alt=media").header("Authorization", "Bearer $tok")
            }
            "s3" -> Request.Builder().url(S3Sign.presign(app.extras.fileStore.value, "GET", a.ref ?: error("no storage key"), 900))
            "host" -> when (a.ref) {
                "post" -> Request.Builder().url(url).post(ByteArray(0).toRequestBody())
                "page" -> error("this file host gives files only on its web page: tap Open link")
                else -> Request.Builder().url(url)
            }
            else -> Request.Builder().url(url)
        }
        slow.newCall(b.header("User-Agent", "Zauric").build()).execute().use { r ->
            if (!r.isSuccessful) error(when (r.code) { 401, 403 -> "access was refused (${r.code}). Check the sign-in in Settings > Files Zauric sends."; 404 -> "the file is not there any more (404)"; else -> "the download failed (${r.code})" })
            dest.parentFile?.mkdirs()
            dest.outputStream().use { out -> r.body!!.byteStream().use { it.copyTo(out) } }
        }
        dest
    }
}

/** A free file host, no key, from the phone: when the sandbox cannot reach one, the phone uploads the file itself. Public links. */
object FreeHost {
    var catbox = "https://catbox.moe/user/api.php"
    var tempsh = "https://temp.sh/upload"
    var gofile = "https://upload.gofile.io/uploadfile"
    private const val CATBOX_MAX = 200L * 1024 * 1024

    class Uploaded(val url: String, val ref: String, val label: String)

    suspend fun upload(f: File, mime: String): Uploaded = withContext(Dispatchers.IO) {
        val client = Http.client.newBuilder().readTimeout(5, TimeUnit.MINUTES).writeTimeout(5, TimeUnit.MINUTES).build()
        val tried = ArrayList<String>()
        fun post(url: String, field: String, extra: List<Pair<String, String>>): Pair<Int, String> = runCatching {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
                extra.forEach { (k, v) -> addFormDataPart(k, v) }
                addFormDataPart(field, f.name, f.asRequestBody(mime.toMediaTypeOrNull()))
            }.build()
            client.newCall(Request.Builder().url(url).header("User-Agent", "Zauric").post(body).build()).execute().use { it.code to it.body!!.string().trim() }
        }.getOrElse { 0 to (it.message ?: "no answer") }
        if (f.length() <= CATBOX_MAX) {
            val (code, text) = post(catbox, "fileToUpload", listOf("reqtype" to "fileupload", "userhash" to ""))
            if (code in 200..299 && text.startsWith("https://")) return@withContext Uploaded(text, "", "a free file host (catbox.moe; anyone with the link can open it)")
            tried += "catbox.moe: ${text.take(60).ifBlank { code.toString() }}"
        }
        val (c2, t2) = post(tempsh, "file", emptyList())
        if (c2 in 200..299 && t2.startsWith("https://")) return@withContext Uploaded(t2, "post", "a free file host for 3 days (temp.sh; anyone with the link can open it)")
        tried += "temp.sh: ${t2.take(60).ifBlank { c2.toString() }}"
        val (c3, t3) = post(gofile, "file", emptyList())
        val page = runCatching { Json.parseToJsonElement(t3).jsonObject["data"]!!.jsonObject["downloadPage"]!!.jsonPrimitive.content }.getOrNull()
        if (c3 in 200..299 && page?.startsWith("https://") == true) return@withContext Uploaded(page, "page", "a free file host (gofile.io; anyone with the link can open it)")
        tried += "gofile.io: ${t3.take(60).ifBlank { c3.toString() }}"
        error("no free file host took it (${tried.joinToString("; ")})")
    }
}

/**
 * Google Drive sign-in for a phone app without a browser redirect: the user's own Google Cloud keys (a client ID and secret of the
 * "TVs and Limited Input devices" kind) and a short code they enter on Google's page. Only the drive.file scope: Zauric sees only
 * the files it made. An API key alone cannot save files to anyone's Drive; Google needs this one sign-in.
 */
object DriveAuth {
    var oauth = "https://oauth2.googleapis.com"
    var api = "https://www.googleapis.com"
    const val SCOPE = "https://www.googleapis.com/auth/drive.file"
    const val DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code"

    class Code(val device: String, val user: String, val url: String, val intervalSec: Int, val expiresInSec: Int)

    private fun form(url: String, vararg fields: Pair<String, String>): Pair<Int, JsonObject> {
        val body = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
        return Http.client.newCall(Request.Builder().url(url).header("User-Agent", "Zauric").post(body).build()).execute().use { r ->
            r.code to (runCatching { Json.parseToJsonElement(r.body!!.string()).jsonObject }.getOrDefault(JsonObject(emptyMap())))
        }
    }

    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull

    /** Step 1: a code for the user to enter on Google's page. */
    suspend fun begin(clientId: String): Code = withContext(Dispatchers.IO) {
        val (code, o) = form("$oauth/device/code", "client_id" to clientId.trim(), "scope" to SCOPE)
        if (code !in 200..299) error(when (o.s("error")) {
            "invalid_client" -> "Google does not know this client ID. Check that it is a \"TVs and Limited Input devices\" client and copied whole."
            "unauthorized_client", "invalid_scope" -> "This client cannot use Google Drive. Make it of the \"TVs and Limited Input devices\" kind and turn on the Google Drive API."
            else -> "Google said ${o.s("error_description") ?: o.s("error") ?: code}"
        })
        Code(o.s("device_code")!!, o.s("user_code")!!, o.s("verification_url") ?: o.s("verification_uri") ?: "https://www.google.com/device",
            o["interval"]?.jsonPrimitive?.intOrNull ?: 5, o["expires_in"]?.jsonPrimitive?.intOrNull ?: 1800)
    }

    /** Step 2: waits until the user has said yes on Google's page; returns the refresh token. */
    suspend fun await(clientId: String, secret: String, c: Code, sleepMs: (Int) -> Long = { it * 1000L }): String {
        var interval = c.intervalSec
        val until = System.currentTimeMillis() + c.expiresInSec * 1000L
        while (System.currentTimeMillis() < until) {
            delay(sleepMs(interval))
            val (code, o) = withContext(Dispatchers.IO) { form("$oauth/token", "client_id" to clientId.trim(), "client_secret" to secret.trim(), "device_code" to c.device, "grant_type" to DEVICE_GRANT) }
            if (code in 200..299) return o.s("refresh_token") ?: error("Google gave no lasting sign-in. Remove Zauric from your Google account's connected apps and sign in again.")
            when (o.s("error")) {
                "authorization_pending" -> {}
                "slow_down" -> interval += 5
                "access_denied" -> error("Access was not allowed on Google's page.")
                "expired_token" -> error("The code expired. Tap Sign in again.")
                "invalid_client" -> error("The client secret does not match the client ID.")
                else -> error("Google said ${o.s("error_description") ?: o.s("error") ?: code}")
            }
        }
        error("The code expired. Tap Sign in again.")
    }

    private var cached: Triple<String, String, Long>? = null   // refresh token, access token, when it stops working

    /** A working access token from the saved sign-in (kept in memory until shortly before it ends). */
    suspend fun accessToken(c: FileStoreConfig): String = withContext(Dispatchers.IO) {
        if (!c.driveReady) error("Google Drive is not signed in (Settings > Files Zauric sends).")
        cached?.let { (r, t, until) -> if (r == c.driveRefresh && System.currentTimeMillis() < until) return@withContext t }
        val (code, o) = form("$oauth/token", "client_id" to c.driveClientId, "client_secret" to c.driveSecret, "refresh_token" to c.driveRefresh, "grant_type" to "refresh_token")
        val tok = o.s("access_token")
        if (code !in 200..299 || tok == null) error(if (o.s("error") == "invalid_grant") "the Google sign-in ended (a test app's sign-in lasts 7 days; publish the app in Google Cloud). Sign in again in Settings." else "Google said ${o.s("error") ?: code}")
        cached = Triple(c.driveRefresh, tok, System.currentTimeMillis() + ((o["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600) - 300) * 1000)
        tok
    }

    /** After the sign-in: the "Zauric" folder files go into, and the account's address to show. */
    suspend fun setup(c: FileStoreConfig): FileStoreConfig = withContext(Dispatchers.IO) {
        val tok = accessToken(c)
        val folder = if (c.driveFolder.isNotBlank()) c.driveFolder else {
            val body = buildJsonObject { put("name", "Zauric"); put("mimeType", "application/vnd.google-apps.folder") }.toString().toRequestBody(Http.JSON)
            Http.client.newCall(Request.Builder().url("$api/drive/v3/files?fields=id").header("Authorization", "Bearer $tok").post(body).build()).execute().use { r ->
                val o = runCatching { Json.parseToJsonElement(r.body!!.string()).jsonObject }.getOrDefault(JsonObject(emptyMap()))
                if (!r.isSuccessful) error("Drive did not make the Zauric folder (${r.code}). Is the Google Drive API turned on in your Google Cloud project?")
                o.s("id").orEmpty()
            }
        }
        val email = runCatching {
            Http.client.newCall(Request.Builder().url("$api/drive/v3/about?fields=user").header("Authorization", "Bearer $tok").build()).execute().use { r ->
                Json.parseToJsonElement(r.body!!.string()).jsonObject["user"]?.jsonObject?.s("emailAddress").orEmpty()
            }
        }.getOrDefault("")
        c.copy(driveFolder = folder, driveEmail = email)
    }
}

/** AWS signature version 4 for S3-style storage (Cloudflare R2, Backblaze B2, MinIO, AWS S3): signed links, no key leaves the phone. */
object S3Sign {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun sha256(s: String) = hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray()))
    private fun hmac(key: ByteArray, s: String): ByteArray = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(s.toByteArray())

    /** AWS's own URI encoding: only A-Z a-z 0-9 - _ . ~ stay as they are */
    fun enc(s: String): String = buildString {
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt().toChar()
            if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '_' || c == '.' || c == '~') append(c) else append("%%%02X".format(b.toInt() and 0xff))
        }
    }

    fun amzDate(d: Date = Date()): String = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(d)

    /** A signed link to [key] in the bucket (path style), good for [expiresSec]. */
    fun presign(c: FileStoreConfig, method: String, key: String, expiresSec: Int, now: Date = Date()): String {
        val ep = c.s3Endpoint.trim().trimEnd('/').let { if ("://" in it) it else "https://$it" }
        val u = java.net.URI(ep)
        val host = u.host + (if (u.port != -1) ":${u.port}" else "")
        val uri = "/" + enc(c.s3Bucket) + "/" + key.split('/').joinToString("/") { enc(it) }
        return presignRaw(u.scheme ?: "https", host, uri, method, c.s3Access, c.s3Secret, c.s3Region.ifBlank { "auto" }, amzDate(now), expiresSec)
    }

    fun presignRaw(scheme: String, host: String, uri: String, method: String, access: String, secret: String, region: String, amz: String, expiresSec: Int): String {
        val scope = "${amz.take(8)}/$region/s3/aws4_request"
        val q = sortedMapOf("X-Amz-Algorithm" to "AWS4-HMAC-SHA256", "X-Amz-Credential" to "$access/$scope", "X-Amz-Date" to amz,
            "X-Amz-Expires" to expiresSec.toString(), "X-Amz-SignedHeaders" to "host")
        val query = q.entries.joinToString("&") { enc(it.key) + "=" + enc(it.value) }
        val canon = "$method\n$uri\n$query\nhost:$host\n\nhost\nUNSIGNED-PAYLOAD"
        val sts = "AWS4-HMAC-SHA256\n$amz\n$scope\n${sha256(canon)}"
        var k = ("AWS4$secret").toByteArray()
        for (part in listOf(amz.take(8), region, "s3", "aws4_request")) k = hmac(k, part)
        return "$scheme://$host$uri?$query&X-Amz-Signature=${hex(hmac(k, sts))}"
    }

    /** Settings' check: a small file put into the bucket with a signed link. Returns null when it worked, else what went wrong. */
    suspend fun check(c: FileStoreConfig): String? = withContext(Dispatchers.IO) {
        runCatching {
            val url = presign(c, "PUT", "aura/aura-check.txt", 300)
            Http.client.newCall(Request.Builder().url(url).header("User-Agent", "Zauric").put("Zauric can keep files here.".toRequestBody("text/plain".toMediaTypeOrNull())).build()).execute().use { r ->
                if (r.isSuccessful) null else {
                    val body = r.body?.string().orEmpty()
                    "the storage said ${r.code}: " + (Regex("<Message>(.*?)</Message>").find(body)?.groupValues?.get(1) ?: Regex("<Code>(.*?)</Code>").find(body)?.groupValues?.get(1) ?: body.take(120))
                }
            }
        }.getOrElse { "could not reach the storage: ${it.message}" }
    }
}
