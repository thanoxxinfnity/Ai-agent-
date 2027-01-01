package com.aura.agent.agent

import com.aura.agent.App
import com.aura.agent.data.Attachment
import com.aura.agent.data.Attachments
import com.aura.agent.data.ImageFiles
import com.aura.agent.net.CloudClient
import com.aura.agent.net.Model3dError
import com.aura.agent.net.ModelEndpoint
import com.aura.agent.net.Models3d
import com.aura.agent.net.ToolDef
import kotlinx.serialization.json.*
import java.io.File

/**
 * Finding, getting and making 3D models (Settings > 3D Models). These tools always run on the phone: the user's keys stay here, and
 * only the finished .glb goes to the chat, the 3D studio and the sandbox.
 */
object Tools3d {
    const val SEARCH = "model_search"
    const val GET = "model_get"
    const val MAKE = "model_make"
    val NAMES = setOf(SEARCH, GET, MAKE)
    /** a server added in Settings > 3D Models keeps this at the start of its id */
    const val MCP_ID = "3d-"

    private fun def(name: String, text: String, required: List<String>, vararg props: Pair<String, String>) = ToolDef(name, text, buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { props.forEach { (k, d) -> putJsonObject(k) { put("type", if (k == "animated") "boolean" else "string"); put("description", d) } } }
        putJsonArray("required") { required.forEach { add(it) } }
    })

    val defs = listOf(
        def(SEARCH, "Find real, ready 3D models for a game or scene: Poly Haven (realistic props, free for everything, no key) and Sketchfab (characters, vehicles, everything else). " +
            "Look here before building a model yourself. Gives ids for $GET, with creator and licence. A licence with NonCommercial or NoDerivatives does not fit an app the user publishes or sells.",
            listOf("query"), "query" to "One to three short English words, e.g. wooden chair", "animated" to "Only models with animation (Sketchfab), for characters"),
        def(GET, "Get one model found with $SEARCH as a .glb: the user gets it in the chat and it is saved on the 3D studio and the sandbox when they are connected (the answer says where). " +
            "Name the creator where the answer tells you to. Sketchfab needs the user's own token (Settings > 3D Models).",
            listOf("source", "id"), "source" to "polyhaven or sketchfab", "id" to "The id from $SEARCH", "name" to "Short file name without ending, e.g. chair"),
        def(MAKE, "Make a new 3D model from a description with a service the user connected in Settings > 3D Models, when $SEARCH has nothing that fits. The result does not move (no bones). " +
            "Services that cost credits show the user a card first: call this directly, do not ask in text before. One object per call.",
            listOf("prompt"), "prompt" to "One object in English: shape, material, style (at most ${Models3d.NVIDIA_MAX} letters for NVIDIA)", "service" to "nvidia, meshy, tripo or the name of the user's own service; leave out to take the one that is set up", "name" to "Short file name without ending"),
    )

    class Out(val text: String, val error: Boolean, val files: List<Attachment> = emptyList())

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    suspend fun run(ctx: ToolCtx, name: String, a: JsonObject): String {
        if (ctx.readOnly && name != SEARCH) return "ERROR: workers can only search for models."
        val r = run(ctx.app, name, a, ctx.outDir, null, ctx.approvePaid, ctx.onStatus)
        ctx.produced += r.files
        return r.text
    }

    /** [sandbox]: the machine a task runs on, which gets the file too. [paid] asks the user before credits are used. */
    suspend fun run(app: App, name: String, a: JsonObject, outDir: File, sandbox: CloudClient?, paid: suspend (PaidAsk) -> Boolean, onStatus: (String) -> Unit = {}): Out {
        val work = File(app.cacheDir, "model3d-${System.nanoTime()}")
        return try {
            when (name) {
                SEARCH -> search(a.s("query"), (a["animated"] as? JsonPrimitive)?.booleanOrNull == true, app)
                GET -> {
                    val id = a.s("id"); val dest = fresh(outDir, a.s("name").ifBlank { id })
                    val got = when (a.s("source").lowercase()) {
                        "polyhaven", "poly haven" -> Models3d.getPolyhaven(id, dest, work, onStatus)
                        "sketchfab" -> {
                            val token = app.extras.modelKey("sketchfab").ifBlank { return Out("ERROR: downloading from Sketchfab needs the user's own free token. Tell them: Settings > 3D Models > Sketchfab. Until then use Poly Haven, or build the model in Blender.", true) }
                            Models3d.getSketchfab(id, token, dest, work, onStatus)
                        }
                        else -> return Out("ERROR: source is polyhaven or sketchfab.", true)
                    }
                    give(app, got.file, sandbox, "Credit: ${got.credit}. Put this line in the game's or page's credits.", onStatus)
                }
                MAKE -> make(app, a, outDir, sandbox, paid, onStatus)
                else -> Out("ERROR: unknown tool $name", true)
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Model3dError) { Out("ERROR: ${e.message}", true)
        } catch (e: Exception) { Out("ERROR: ${e.message ?: e.javaClass.simpleName}", true)
        } finally { work.deleteRecursively() }
    }

    private suspend fun search(query: String, animated: Boolean, app: App): Out {
        if (query.isBlank()) return Out("ERROR: query required", true)
        val said = ArrayList<String>()
        suspend fun look(who: String, f: suspend () -> List<Models3d.Found>): List<Models3d.Found> =
            try { f().also { if (it.isEmpty()) said += "$who: nothing for \"$query\"" } } catch (e: Model3dError) { said += "$who: ${e.message}"; emptyList() }
        val found = (if (animated) emptyList() else look("Poly Haven") { Models3d.polyhaven(query, 8) }) + look("Sketchfab") { Models3d.sketchfab(query, 10, animated) }
        val lines = found.map { "- [${it.source}] id ${it.id}: ${it.name}${if (it.by.isBlank()) "" else " by ${it.by}"} | ${it.license} | ${it.detail} | ${it.page}" }
        val note = if (found.any { it.source == "sketchfab" } && app.extras.modelKey("sketchfab").isBlank()) "\n\nSketchfab models can be downloaded after the user adds their own free token in Settings > 3D Models; without it only Poly Haven can be used." else ""
        return Out((lines + said).joinToString("\n").ifBlank { "Nothing found." } + note, found.isEmpty() && said.size > 1 && said.none { "nothing for" in it })
    }

    /** what the AI may make models with: the user's own services first, then the free one, then those that cost credits */
    fun makers(app: App): List<Pair<String, ModelEndpoint?>> = app.extras.modelEndpoints.value.map { it.name to it } + listOf("nvidia", "meshy", "tripo").filter { app.extras.modelKey(it).isNotBlank() }.map { it to null }

    private suspend fun make(app: App, a: JsonObject, outDir: File, sandbox: CloudClient?, paid: suspend (PaidAsk) -> Boolean, onStatus: (String) -> Unit): Out {
        val prompt = a.s("prompt").ifBlank { return Out("ERROR: prompt required", true) }
        val can = makers(app)
        if (can.isEmpty()) return Out("ERROR: no service that makes models is connected. Use $SEARCH, build it in Blender, or tell the user they can add one in Settings > 3D Models.", true)
        val want = a.s("service")
        val (service, own) = if (want.isBlank()) can.first() else can.firstOrNull { it.first.equals(want, true) } ?: return Out("ERROR: $want is not set up. Connected: ${can.joinToString { it.first }}.", true)
        val s = Models3d.service(service).takeIf { own == null }
        if (service == "nvidia" && own == null && prompt.length > Models3d.NVIDIA_MAX) return Out("ERROR: NVIDIA takes at most ${Models3d.NVIDIA_MAX} letters; shorten the description (now ${prompt.length}).", true)
        if (own != null || s?.paid == true) {
            val ask = PaidAsk(own?.let { "own:" + it.id } ?: service, own?.name ?: s!!.name, prompt, s?.cost ?: "what this service charges, if anything")
            if (!paid(ask)) return Out("DENIED: the user did not allow using ${ask.name}. Do not try it again in this task; use $SEARCH or Blender instead.", true)
        }
        val dest = fresh(outDir, a.s("name").ifBlank { prompt.take(30) })
        if (own != null) Models3d.makeCustom(own, prompt, dest, onStatus) else Models3d.make(service, app.extras.modelKey(service), prompt, dest, onStatus)
        return give(app, dest, sandbox, "Made with ${own?.name ?: s!!.name}. It has no bones or animation. Look at it before you use it (size, direction, feet on the ground).", onStatus)
    }

    private fun fresh(dir: File, name: String): File {
        dir.mkdirs()
        val stem = ImageFiles.safeName(name.removeSuffix(".glb").lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifBlank { "model" })
        var f = File(dir, "$stem.glb"); var i = 2
        while (f.exists()) f = File(dir, "$stem-${i++}.glb")
        return f
    }

    private suspend fun give(app: App, f: File, sandbox: CloudClient?, note: String, onStatus: (String) -> Unit): Out {
        val places = ArrayList<String>()
        suspend fun put(c: CloudClient, path: String, where: String) {
            onStatus("Saving the model on your $where")
            places += try { c.uploadFile(path, f); "$where: $path" } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { "$where: could not be saved there (${e.message?.take(120)})" }
        }
        app.studio.client()?.let { put(it, "~/aura-studio/models/${f.name}", "3D studio") }
        sandbox?.let { put(it, "~/aura-work/models/${f.name}", "sandbox") }
        val card = Attachment(f.name, "model/gltf-binary", f.length(), f.absolutePath, "file")
        return Out("Gave the user ${f.name} (${Attachments.human(f.length())}) in the chat.\n" + (if (places.isEmpty()) "No 3D studio or sandbox is connected, so the file is only on the phone.\n" else places.joinToString("\n", postfix = "\n")) + note, false, listOf(card))
    }
}

/** Something that uses up the user's credits at [name]; [service] is what "Always allow" remembers. */
class PaidAsk(val service: String, val name: String, val what: String, val cost: String)
