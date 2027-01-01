package com.aura.agent.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.TimeUnit

/** A 3D service the user added: an address that takes a description and gives back a .glb model. */
@Serializable
data class ModelEndpoint(val id: String, val name: String, val url: String, val key: String = "", val model: String = "")

class Model3dError(msg: String) : Exception(msg)

/** the addresses of the services; tests put a local server here */
class Models3dConfig(
    val polyhaven: String = "https://api.polyhaven.com",
    val sketchfab: String = "https://api.sketchfab.com",
    val nvidia: String = "https://ai.api.nvidia.com/v1/genai/microsoft/trellis",
    val nvidiaStatus: String = "https://api.nvcf.nvidia.com/v2/nvcf/pexec/status/",
    val meshy: String = "https://api.meshy.ai",
    val tripo: String = "https://openapi.tripo3d.ai/v3",
    val pollMs: Long = 5_000,
    val maxWaitMs: Long = 15 * 60_000L,
)

/**
 * Real 3D models for the AI: found in free libraries (Poly Haven without a key, Sketchfab with the user's own token) or made from a
 * description (the user's own NVIDIA, Meshy or Tripo key, or any service they added). Everything ends as one .glb file.
 */
object Models3d {
    @Volatile var config = Models3dConfig()

    /** a service that takes the user's own key. [paid]: every model made there uses up the user's credits. */
    class Service(val id: String, val name: String, val what: String, val keyUrl: String, val hint: String, val paid: Boolean = false, val cost: String = "")

    val SERVICES = listOf(
        Service("sketchfab", "Sketchfab", "Search works without a token. Downloading a model needs your own free Sketchfab account and its API token.", "https://sketchfab.com/settings/password", "API token"),
        Service("nvidia", "NVIDIA", "Makes a model from a short description with a free trial key from NVIDIA's API catalog.", "https://build.nvidia.com/microsoft/trellis", "nvapi-..."),
        Service("meshy", "Meshy", "Makes a model from a description. Uses your Meshy credits, so Zauric asks you first.", "https://www.meshy.ai/developers/keys", "API key", paid = true, cost = "about 30 Meshy credits"),
        Service("tripo", "Tripo", "Makes a game-ready model from a description. Uses your Tripo credits, so Zauric asks you first.", "https://developers.tripo3d.ai/en/keys", "tsk_...", paid = true, cost = "some of your Tripo credits (the amount is on Tripo's price page)"),
    )
    fun service(id: String) = SERVICES.firstOrNull { it.id == id }

    data class Found(val source: String, val id: String, val name: String, val by: String, val license: String, val detail: String, val page: String)

    private const val UA = "AuraAndroid/1.0"
    private const val MAX_JSON = 8L shl 20
    private const val MAX_FILE = 120L shl 20

    private class Answer(val code: Int, val type: String, val bytes: ByteArray, val header: (String) -> String?) {
        val text get() = String(bytes)
        val json get() = runCatching { Json.parseToJsonElement(text) }.getOrNull()
    }

    private suspend fun call(url: String, auth: String? = null, body: JsonObject? = null, limit: Long = MAX_JSON, seconds: Long = 60): Answer = withContext(Dispatchers.IO) {
        val b = Request.Builder().url(url.toHttpUrlOrNull() ?: throw Model3dError("The address is not valid: $url")).header("User-Agent", UA).header("Accept", "application/json, model/gltf-binary, */*")
        auth?.let { runCatching { b.header("Authorization", it) }.getOrElse { throw Model3dError("The key has characters a key cannot have. Copy it again.") } }
        if (body != null) b.post(body.toString().toRequestBody(Http.JSON))
        // a request with a key never follows a redirect to another address
        val c = Http.client.newBuilder().followRedirects(auth == null).followSslRedirects(false).readTimeout(seconds, TimeUnit.SECONDS).callTimeout(seconds + 30, TimeUnit.SECONDS).build()
        try {
            c.newCall(b.build()).execute().use { r ->
                val src = r.body?.source(); val buf = okio.Buffer()
                while (src != null && src.read(buf, 64 * 1024) != -1L) if (buf.size > limit) throw Model3dError("The answer is too large.")
                Answer(r.code, r.header("Content-Type").orEmpty(), buf.readByteArray()) { r.header(it) }
            }
        } catch (e: java.io.IOException) { throw Model3dError("No connection to ${url.toHttpUrlOrNull()?.host}: ${e.message}") }
    }

    private fun JsonElement?.at(k: String): JsonElement? = (this as? JsonObject)?.get(k)
    private fun JsonElement?.str(k: String): String = (at(k) as? JsonPrimitive)?.contentOrNull.orEmpty()

    /** what went wrong, in the service's own words */
    private fun fail(who: String, a: Answer): Nothing {
        val j = a.json
        val said = listOf("message", "detail", "error", "title").firstNotNullOfOrNull { k -> (j.at(k) as? JsonPrimitive)?.contentOrNull?.ifBlank { null } ?: j.at(k).str("message").ifBlank { null } }.orEmpty().take(200)
        throw Model3dError(when (a.code) {
            401, 403 -> "$who refused the key${if (said.isBlank()) "" else " ($said)"}. The user can check it in Settings > 3D Models."
            402 -> "the $who account has no credits left${if (said.isBlank()) "" else " ($said)"}."
            429 -> "$who is busy or the limit of this key is reached (HTTP 429). Try again later."
            else -> "$who answered HTTP ${a.code}${if (said.isBlank()) "" else ": $said"}"
        })
    }

    private fun bearer(key: String) = "Bearer " + key.trim()

    /** Asks the service whether it takes the key; costs nothing. Returns a line for Settings, or throws with the reason. */
    suspend fun check(service: String, key: String): String {
        val k = key.trim(); val s = service(service) ?: throw Model3dError("Unknown service.")
        if (k.isBlank()) throw Model3dError("Paste your key first.")
        val a = when (service) {
            "sketchfab" -> call(config.sketchfab + "/v3/me", "Token $k")
            // an empty order makes nothing: a good key is told that the description is missing, a bad one is refused
            "nvidia" -> call(config.nvidia, bearer(k), buildJsonObject { })
            "meshy" -> call(config.meshy + "/openapi/v2/balance", bearer(k))
            else -> call(config.tripo + "/account/balance", bearer(k))
        }
        val refused = a.code == 401 || a.code == 403
        if (refused) throw Model3dError("${s.name} does not accept this key. Copy it again from ${s.name}, or make a new one.")
        if (service == "nvidia") {
            if (a.code in setOf(400, 422)) return "Saved. NVIDIA accepted the key."
            throw Model3dError("NVIDIA could not check the key now (HTTP ${a.code}). Try again in a moment.")
        }
        if (a.code != 200) throw Model3dError("${s.name} could not check the key now (HTTP ${a.code}). Try again in a moment.")
        val left = (a.json.at("balance") ?: a.json.at("data").at("balance")).let { (it as? JsonPrimitive)?.contentOrNull }
        return "Saved. ${s.name} accepted the key" + (left?.let { " ($it credits left)" } ?: "") + "."
    }

    // ------------------------------------------------------------ finding models

    private var haven: JsonObject? = null
    private var havenAt = 0L

    private suspend fun havenList(): JsonObject {
        haven?.takeIf { System.currentTimeMillis() - havenAt < 6 * 3600_000L }?.let { return it }
        val a = call(config.polyhaven + "/assets?type=models")
        if (a.code != 200) fail("Poly Haven", a)
        return (a.json as? JsonObject ?: throw Model3dError("Poly Haven did not answer with a list.")).also { haven = it; havenAt = System.currentTimeMillis() }
    }

    internal fun forgetList() { haven = null }

    suspend fun polyhaven(query: String, max: Int): List<Found> {
        val words = query.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length > 1 }
        return havenList().entries.mapNotNull { (id, v) ->
            val name = v.str("name").ifBlank { id }
            val tags = ((v.at("tags") as? JsonArray).orEmpty() + (v.at("categories") as? JsonArray).orEmpty()).mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.lowercase() }
            // whole words: "car" is not "carpet"
            val inName = name.lowercase().split(Regex("[^a-z0-9]+")).toSet(); val inTags = tags.flatMap { it.split(Regex("[^a-z0-9]+")) }.toSet()
            val score = words.sumOf { w -> (if (w in inName || w + "s" in inName || w.removeSuffix("s") in inName) 3 else 0) + (if (w in inTags || w + "s" in inTags || w.removeSuffix("s") in inTags) 1 else 0) as Int }
            if (score == 0) null else score to Found("polyhaven", id, name, (v.at("authors") as? JsonObject)?.keys?.joinToString().orEmpty(), "CC0 (free for everything)", tags.take(6).joinToString(", "), "https://polyhaven.com/a/$id")
        }.sortedByDescending { it.first }.take(max).map { it.second }
    }

    suspend fun sketchfab(query: String, max: Int, animated: Boolean): List<Found> {
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        val a = call(config.sketchfab + "/v3/search?type=models&downloadable=true&count=${max.coerceIn(1, 24)}&q=$q" + if (animated) "&animated=true" else "")
        if (a.code != 200) fail("Sketchfab", a)
        return (a.json.at("results") as? JsonArray).orEmpty().mapNotNull { r ->
            val id = r.str("uid").ifBlank { return@mapNotNull null }
            val mb = (r.at("archives").at("glb").at("size") as? JsonPrimitive)?.longOrNull?.let { ", %.1f MB".format(java.util.Locale.US, it / 1048576.0) }.orEmpty()
            val anim = (r.at("animationCount") as? JsonPrimitive)?.intOrNull ?: 0
            Found("sketchfab", id, r.str("name").take(80), r.at("user").str("displayName").ifBlank { r.at("user").str("username") }, r.at("license").str("label").ifBlank { "licence not named" },
                "${r.str("faceCount").ifBlank { "?" }} faces" + (if (anim > 0) ", $anim animations" else ", no animation") + mb, "https://sketchfab.com/3d-models/$id")
        }
    }

    // ------------------------------------------------------------ getting one

    class Got(val file: File, val credit: String)

    private suspend fun fetch(url: String, dest: File, onStatus: (String) -> Unit = {}) = try { Web.download(url, dest, MAX_FILE, onStatus) } catch (e: WebException) { throw Model3dError(e.message ?: "The file could not be downloaded.") }

    private fun checked(f: File): File {
        val head = f.inputStream().use { s -> ByteArray(4).also { s.read(it) } }
        if (String(head, Charsets.ISO_8859_1) != "glTF") { f.delete(); throw Model3dError("the service did not give a .glb model.") }
        return f
    }

    /** a model from Poly Haven as one .glb: its .gltf, .bin and pictures are packed together on the phone */
    suspend fun getPolyhaven(id: String, dest: File, work: File, onStatus: (String) -> Unit = {}): Got {
        if (!Regex("[A-Za-z0-9_-]{1,100}").matches(id)) throw Model3dError("not a Poly Haven id: $id")
        val a = call(config.polyhaven + "/files/$id")
        if (a.code != 200) fail("Poly Haven", a)
        val sizes = a.json.at("gltf") as? JsonObject ?: throw Model3dError("Poly Haven has no model with the id $id.")
        val g = (sizes["1k"] ?: sizes.values.first()).at("gltf") ?: throw Model3dError("Poly Haven has no .gltf for $id.")
        work.mkdirs()
        val main = File(work, "model.gltf"); fetch(g.str("url"), main)
        val parts = (g.at("include") as? JsonObject).orEmpty().entries.withIndex().associate { (i, e) ->
            onStatus("Downloading $id (${i + 1} of ${(g.at("include") as JsonObject).size})")
            e.key to File(work, "part$i").also { fetch(e.value.str("url"), it) }
        }
        GlbPack.pack(main, dest) { parts[it] }
        return Got(checked(dest), "$id from Poly Haven (polyhaven.com), CC0")
    }

    suspend fun getSketchfab(id: String, token: String, dest: File, work: File, onStatus: (String) -> Unit = {}): Got {
        if (!Regex("[A-Za-z0-9]{8,64}").matches(id)) throw Model3dError("not a Sketchfab id: $id")
        val about = call(config.sketchfab + "/v3/models/$id").json
        val a = call(config.sketchfab + "/v3/models/$id/download", "Token ${token.trim()}")
        if (a.code == 404) throw Model3dError("this Sketchfab model cannot be downloaded.")
        if (a.code != 200) fail("Sketchfab", a)
        val glb = a.json.at("glb").str("url")
        onStatus("Downloading from Sketchfab")
        if (glb.isNotBlank()) fetch(glb, dest, onStatus)
        else {
            val zipUrl = a.json.at("gltf").str("url").ifBlank { throw Model3dError("Sketchfab gave no file for this model.") }
            work.mkdirs()
            val zip = File(work, "model.zip"); fetch(zipUrl, zip, onStatus)
            val dir = File(work, "files"); val main = unzip(zip, dir)
            GlbPack.pack(main, dest) { name -> File(main.parentFile, name).canonicalFile.takeIf { it.path.startsWith(dir.canonicalPath + File.separator) && it.isFile } }
        }
        val by = about.at("user").str("displayName").ifBlank { about.at("user").str("username") }.ifBlank { "its creator" }
        return Got(checked(dest), "\"${about.str("name").ifBlank { id }}\" by $by, ${about.at("license").str("label").ifBlank { "see the model's page for the licence" }}, provided by Sketchfab (https://sketchfab.com/3d-models/$id)")
    }

    /** unpacks [zip] into [dir] (nothing outside it, no endless files) and gives the .gltf inside */
    internal fun unzip(zip: File, dir: File): File {
        dir.mkdirs(); var total = 0L; var count = 0
        java.util.zip.ZipInputStream(zip.inputStream().buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val f = File(dir, e.name)
                if (!f.canonicalPath.startsWith(dir.canonicalPath + File.separator)) { if (e.isDirectory) continue; throw Model3dError("the archive has a bad file name.") }
                if (e.isDirectory) { f.mkdirs(); continue }
                if (++count > 500) throw Model3dError("the archive has too many files.")
                f.parentFile?.mkdirs()
                f.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) { val n = z.read(buf); if (n < 0) break; total += n; if (total > 2 * MAX_FILE) throw Model3dError("the archive is too large."); out.write(buf, 0, n) }
                }
            }
        }
        return dir.walkTopDown().firstOrNull { it.name.endsWith(".gltf", true) } ?: throw Model3dError("there is no .gltf in the archive.")
    }

    // ------------------------------------------------------------ making one

    private val DONE = setOf("SUCCEEDED", "SUCCESS", "COMPLETED", "COMPLETE", "DONE", "FINISHED", "READY")
    private val BAD = setOf("FAILED", "FAILURE", "ERROR", "CANCELED", "CANCELLED", "EXPIRED", "BANNED")

    private suspend fun poll(who: String, url: String, auth: String?, onStatus: (String) -> Unit, limit: Long = MAX_JSON, read: suspend (Answer) -> Boolean) {
        val end = System.currentTimeMillis() + config.maxWaitMs
        var misses = 0
        while (true) {
            delay(config.pollMs)
            if (System.currentTimeMillis() > end) throw Model3dError("$who has not finished after ${config.maxWaitMs / 60_000} minutes. The model may still appear in the user's $who account.")
            val a = try { call(url, auth, limit = limit) } catch (e: Model3dError) { if (++misses > 5) throw e; continue }
            if (a.code == 429 || a.code >= 500) { if (++misses > 5) fail(who, a); continue }
            if (a.code !in 200..299) fail(who, a)
            misses = 0
            val o = a.json.at("data").takeIf { it is JsonObject } ?: a.json
            (o.at("progress") as? JsonPrimitive)?.intOrNull?.let { onStatus("$who is making the model ($it%)") }
            if (read(a)) return
            val st = o.str("status").uppercase()
            if (st in BAD) throw Model3dError("$who could not make this model: " + listOf(o.at("task_error").str("message"), o.at("error").str("message"), o.str("error_message"), o.str("error")).firstOrNull { it.isNotBlank() }.orEmpty().ifBlank { st.lowercase() })
        }
    }

    suspend fun make(service: String, key: String, prompt: String, dest: File, onStatus: (String) -> Unit = {}): File {
        onStatus("${service(service)?.name ?: service} is making the model")
        when (service) {
            "nvidia" -> nvidia(key, prompt, dest, onStatus)
            "meshy" -> {
                val a = call(config.meshy + "/openapi/v2/text-to-3d", bearer(key), buildJsonObject {
                    put("prompt", prompt.take(800)); put("ai_model", "meshy-7.5"); put("should_texture", true); put("texture_model", "meshy-7"); putJsonArray("target_formats") { add("glb") }
                })
                if (a.code !in 200..299) fail("Meshy", a)
                val id = a.json.str("id").ifBlank { a.json.str("result") }.ifBlank { throw Model3dError("Meshy did not start the job.") }
                poll("Meshy", config.meshy + "/openapi/v2/tasks/$id", bearer(key), onStatus) { r ->
                    val link = r.json.at("output").at("model_urls").str("glb").ifBlank { r.json.at("model_urls").str("glb") }
                    (r.json.str("status").uppercase() in DONE && link.isNotBlank()).also { if (it) fetch(link, dest, onStatus) }
                }
            }
            "tripo" -> {
                val a = call(config.tripo + "/generation/text-to-model", bearer(key), buildJsonObject { put("prompt", prompt.take(1024)); put("model", "P1-20260311") })
                if (a.code !in 200..299) fail("Tripo", a)
                val id = a.json.at("data").str("task_id").ifBlank { throw Model3dError("Tripo did not start the job.") }
                poll("Tripo", config.tripo + "/tasks/$id", bearer(key), onStatus) { r ->
                    val d = r.json.at("data"); val link = d.at("output").str("model_url")
                    (d.str("status").uppercase() in DONE && link.isNotBlank()).also { if (it) fetch(link, dest, onStatus) }
                }
            }
            else -> throw Model3dError("$service cannot make models.")
        }
        return checked(dest)
    }

    const val NVIDIA_MAX = 77

    private suspend fun nvidia(key: String, prompt: String, dest: File, onStatus: (String) -> Unit) {
        if (prompt.length > NVIDIA_MAX) throw Model3dError("NVIDIA takes at most $NVIDIA_MAX letters; shorten the description (now ${prompt.length}).")
        suspend fun take(a: Answer): Boolean {
            val b64 = ((a.json.at("artifacts") as? JsonArray)?.firstOrNull()).str("base64").ifBlank { return false }
            withContext(Dispatchers.IO) { dest.writeBytes(java.util.Base64.getMimeDecoder().decode(b64)) }
            return true
        }
        val a = call(config.nvidia, bearer(key), buildJsonObject { put("mode", "text"); put("prompt", prompt); put("output_format", "glb") }, limit = MAX_FILE, seconds = 300)
        if (a.code == 202) {
            val id = a.header("NVCF-REQID") ?: throw Model3dError("NVIDIA did not start the job.")
            poll("NVIDIA", config.nvidiaStatus + id, bearer(key), onStatus, MAX_FILE) { it.code == 200 && take(it) }
        } else if (a.code != 200) fail("NVIDIA", a)
        else if (!take(a)) throw Model3dError("NVIDIA gave no model for this description (its safety filter may have stopped it).")
    }

    // ------------------------------------------------------------ the user's own service

    /** null when the address can be used, else what is wrong with it */
    fun endpointProblem(url: String): String? {
        val u = url.trim().toHttpUrlOrNull() ?: return "The address must be complete and start with https://"
        if (u.scheme != "https" && !Web.config.allowPrivate) return "The address must start with https://"
        if (u.username.isNotEmpty() || u.password.isNotEmpty()) return "Put the key in its own field, not in the address."
        return null
    }

    /** what a service said: the model itself, a link to it, or a job to ask about again */
    internal class Reading(val glb: ByteArray?, val link: String?, val job: String?, val status: String)

    internal fun read(body: ByteArray): Reading {
        if (body.size > 4 && String(body, 0, 4, Charsets.ISO_8859_1) == "glTF") return Reading(body, null, null, "")
        val root = runCatching { Json.parseToJsonElement(String(body)) }.getOrNull() ?: throw Model3dError("the service answered with neither a .glb file nor JSON.")
        val all = ArrayList<Pair<String, String>>()
        fun walk(k: String, e: JsonElement, depth: Int) {
            if (depth > 6) return
            when (e) {
                is JsonObject -> e.forEach { (n, v) -> walk(n.lowercase(), v, depth + 1) }
                is JsonArray -> e.forEach { walk(k, it, depth + 1) }
                is JsonPrimitive -> if (e.isString) all += k to e.content
            }
        }
        walk("", root, 0)
        // base64 of a .glb always starts the same way
        all.firstOrNull { it.second.removePrefix("data:model/gltf-binary;base64,").startsWith("Z2xURg") }?.let { return Reading(java.util.Base64.getMimeDecoder().decode(it.second.substringAfter(";base64,")), null, null, "") }
        val links = all.filter { it.second.startsWith("https://") || it.second.startsWith("http://") }
        val link = links.firstOrNull { it.second.substringBefore('?').endsWith(".glb", true) } ?: links.firstOrNull { it.first in setOf("glb", "glb_url", "model_url", "model", "model_mesh", "download_url") }
        val job = links.firstOrNull { it.first == "status_url" || it.first == "poll_url" }?.second
            ?: listOf("task_id", "job_id", "request_id", "id").firstNotNullOfOrNull { k -> all.firstOrNull { it.first == k }?.second?.takeIf { v -> Regex("[A-Za-z0-9._-]{1,120}").matches(v) } }
        return Reading(null, link?.second, job, all.firstOrNull { it.first == "status" || it.first == "state" }?.second.orEmpty().uppercase())
    }

    suspend fun makeCustom(e: ModelEndpoint, prompt: String, dest: File, onStatus: (String) -> Unit = {}): File {
        endpointProblem(e.url)?.let { throw Model3dError(it) }
        val home = e.url.trim().toHttpUrlOrNull()!!; val auth = e.key.ifBlank { null }?.let { bearer(it) }
        // the key only ever goes to the address the user typed
        fun authFor(u: String) = auth.takeIf { u.toHttpUrlOrNull()?.let { it.host == home.host && it.port == home.port && it.scheme == home.scheme } == true }
        suspend fun take(a: Answer): Reading? {
            val r = read(a.bytes)
            if (r.glb != null) { withContext(Dispatchers.IO) { dest.writeBytes(r.glb) }; return null }
            if (r.link != null && (r.status.isBlank() || r.status in DONE)) {
                if (authFor(r.link) == null) fetch(r.link, dest, onStatus)
                else call(r.link, auth, limit = MAX_FILE, seconds = 300).let { f -> if (f.code != 200) fail(e.name, f); withContext(Dispatchers.IO) { dest.writeBytes(f.bytes) } }
                return null
            }
            return r
        }
        onStatus("${e.name} is making the model")
        val a = call(home.toString(), auth, buildJsonObject { put("prompt", prompt); if (e.model.isNotBlank()) put("model", e.model); put("output_format", "glb") }, limit = MAX_FILE, seconds = 600)
        if (a.code !in 200..299) fail(e.name, a)
        val r = take(a) ?: return checked(dest)
        if (r.status in BAD) throw Model3dError("${e.name} could not make this model.")
        val job = r.job ?: throw Model3dError("${e.name} gave no model, no link to one and no job number.")
        val ask = if (job.startsWith("http")) job else home.newBuilder().addPathSegment(job).build().toString()
        poll(e.name, ask, authFor(ask), onStatus, MAX_FILE) { take(it) == null }
        return checked(dest)
    }
}

/** Packs a .gltf with its .bin and picture files into one .glb. Parts are copied from file to file, so a big model does not fill the memory. */
object GlbPack {
    fun pack(gltf: File, dest: File, part: (String) -> File?) {
        val root = Json.parseToJsonElement(gltf.readText()) as? JsonObject ?: throw Model3dError("the .gltf file is broken.")
        class Piece(val file: File?, val bytes: ByteArray?) { val size: Long get() = file?.length() ?: bytes!!.size.toLong() }
        val pieces = ArrayList<Piece>(); var at = 0L
        fun add(p: Piece): Long { val here = at; pieces += p; at += (p.size + 3) / 4 * 4; return here }
        fun open(uri: String): Piece {
            if (uri.startsWith("data:")) return Piece(null, java.util.Base64.getMimeDecoder().decode(uri.substringAfter("base64,")))
            val name = runCatching { java.net.URLDecoder.decode(uri.replace("+", "%2B"), "UTF-8") }.getOrDefault(uri)
            return Piece(part(name) ?: part(uri) ?: throw Model3dError("a part of the model is missing: $name"), null)
        }
        val starts = (root["buffers"] as? JsonArray).orEmpty().map { b -> add(open((b.jsonObject["uri"] as? JsonPrimitive)?.contentOrNull ?: throw Model3dError("a part of the model is missing."))) }
        val views = (root["bufferViews"] as? JsonArray).orEmpty().map { v ->
            val o = v.jsonObject; val from = starts.getOrElse(o["buffer"]!!.jsonPrimitive.int) { 0L }
            JsonObject(o + mapOf("buffer" to JsonPrimitive(0), "byteOffset" to JsonPrimitive(from + (o["byteOffset"]?.jsonPrimitive?.longOrNull ?: 0L))))
        }.toMutableList()
        val images = (root["images"] as? JsonArray)?.map { i ->
            val o = i.jsonObject; val uri = (o["uri"] as? JsonPrimitive)?.contentOrNull ?: return@map o
            val p = open(uri); val from = add(p)
            views += buildJsonObject { put("buffer", 0); put("byteOffset", from); put("byteLength", p.size) }
            val mime = (o["mimeType"] as? JsonPrimitive)?.contentOrNull ?: if (uri.startsWith("data:")) uri.substring(5).substringBefore(';') else if (uri.endsWith(".png", true)) "image/png" else "image/jpeg"
            JsonObject(o - "uri" + mapOf("bufferView" to JsonPrimitive(views.size - 1), "mimeType" to JsonPrimitive(mime)))
        }
        val out = JsonObject(root + mapOf<String, JsonElement>("buffers" to buildJsonArray { add(buildJsonObject { put("byteLength", at) }) }, "bufferViews" to JsonArray(views)) + (images?.let { mapOf("images" to JsonArray(it)) } ?: emptyMap()))
        var json = out.toString().toByteArray(); json += ByteArray((4 - json.size % 4) % 4) { 32 }
        fun le(n: Long) = ByteArray(4) { (n shr (8 * it)).toByte() }
        dest.parentFile?.mkdirs()
        dest.outputStream().buffered().use { s ->
            s.write("glTF".toByteArray()); s.write(le(2)); s.write(le(12L + 8 + json.size + 8 + at))
            s.write(le(json.size.toLong())); s.write("JSON".toByteArray()); s.write(json)
            s.write(le(at)); s.write(byteArrayOf(0x42, 0x49, 0x4E, 0))
            pieces.forEach { p -> if (p.file != null) p.file.inputStream().use { it.copyTo(s) } else s.write(p.bytes!!); repeat(((4 - p.size % 4) % 4).toInt()) { s.write(0) } }
        }
    }
}
