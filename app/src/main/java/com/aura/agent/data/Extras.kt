package com.aura.agent.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.aura.agent.net.McpServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/** A folder on the phone the user connected (picked with the system file manager). Zauric only ever sees what is inside it. */
@Serializable
data class LocalFolder(
    val id: String,
    val name: String,
    /** content:// tree address from the file manager (or file:// in tests) */
    val uri: String,
    /** connected = the agent may use it; off = kept in the list but disconnected */
    val enabled: Boolean = true,
)

/** An image generator the user added (an address that speaks "/images/generations"). The key is used by the app only. */
@Serializable
data class ImageEndpoint(val id: String, val name: String, val baseUrl: String, val key: String = "", val model: String = "")

/** One piece of work the user handed over (see Tandem): the chat that carries it, and how it stands. */
@Serializable
data class TandemItem(
    val id: String, val title: String, val chatId: String, val fromChat: String = "", val status: String, val note: String = "", val question: String = "",
    val options: List<String> = emptyList(), val createdAt: Long = 0, val updatedAt: Long = 0, val key: String = "",
    /** what the AI wants to do and may only do after the user approved it, line by line */
    val changes: List<TandemChange> = emptyList(),
)

/** One thing that would change: [before] is empty for something new, [after] is empty for something that goes away. */
@Serializable
data class TandemChange(val what: String, val before: String = "", val after: String = "")

/** A moment the agent asked to be woken up at, to look at a chat again without the user typing "continue". */
@Serializable
data class ScheduledCheck(val id: String, val chatId: String, val atMillis: Long, val note: String, val repeatMin: Int = 0, val repeatsLeft: Int = 0)

/** The note drafted when a session stopped: what was asked, what came of it, what changed and what is next. Kept per repository (or per chat without one). */
@Serializable
data class HandoffNote(val key: String, val text: String, val atMillis: Long)

/** What the AI did in a chat, written by it when a task ends: for the user to read later (the AI never reads it back), secrets removed. */
@Serializable
data class WorkLogEntry(val chatId: String, val text: String, val atMillis: Long, val source: String = "sandbox")

/** A lasting choice, or an approach that was tried and rejected, so nobody repeats it. */
@Serializable
data class DecisionNote(val id: String, val key: String, val text: String, val why: String = "", val rejected: Boolean = false, val atMillis: Long = 0)

/** A small app the AI built for the user (a tracker, a calculator ...), kept as one HTML file on the phone. */
@Serializable
data class PanelMeta(val id: String, val title: String, val createdAt: Long, val updatedAt: Long)

/** Your own standing answer to an approval question: a pattern (with * as a wildcard) matched against what the AI asks to do, and what to answer. */
@Serializable
data class ApprovalRule(val id: String, val pattern: String, val allow: Boolean)

/** A topic workspace: chats grouped under a name, with instructions the AI follows in all of them and notes shared between them. */
@Serializable
data class ProjectInfo(val id: String, val name: String, val instructions: String = "", val createdAt: Long = 0,
    /** the drawing on its tile; empty for one picked by itself */
    val art: String = "")

/**
 * One member of an AI team: a name (by default its model's short name) and the model it runs on (empty = the lead's model).
 * [role], [instructions] and [canChange] only matter in the Auto team: in the user's own teams the lead gives each member its
 * role and says whether it may change things, task by task, in each chat.
 */
@Serializable
data class TeamMember(
    val id: String,
    val name: String,
    val role: String = "",
    val instructions: String = "",
    val providerId: String = "",
    val model: String = "",
    val canChange: Boolean = false,
)

/**
 * An AI team the user built: a [name], its lead ([leadModel] of [leadProviderId]; empty = the chat's model) and its [members]. In each
 * chat the lead decides which members the work needs and what each one does, and nothing about that is saved. [goal], [leadNote]
 * and the members' roles are from older teams and are cleared on load.
 */
@Serializable
data class AiTeam(
    val id: String, val name: String, val goal: String = "", val members: List<TeamMember> = emptyList(),
    val leadProviderId: String = "", val leadModel: String = "", val leadNote: String = "", val leadAssigns: Boolean = false,
)

/** The two models of Iris: the strong one plans and does the hard steps, the quick one the simple steps. Empty = the app picks. */
@Serializable
data class IrisSetup(val strongProviderId: String = "", val strongModel: String = "", val quickProviderId: String = "", val quickModel: String = "")

/**
 * One seat of the Company: the head of a department ([dept] app, game, ai or qa) or one of its workers, on the model the user gave it
 * ([providerId]/[model]; empty = Auto: the AI picks one). The AI may move an unlocked seat to another model for a ticket; a [locked]
 * seat always keeps the user's model.
 */
@Serializable
data class CompanySeat(
    val id: String,
    val dept: String,
    val head: Boolean = false,
    val name: String,
    val role: String = "",
    val providerId: String = "",
    val model: String = "",
    val locked: Boolean = false,
)

/**
 * The Company the user set up: the CEO's model ([ceoModel]; empty = the chat's model), the heads and workers of the four departments,
 * how many attempts a ticket gets, the model calls one run may make, how many tickets run at once, and whether the CEO shows its
 * plan before anything runs.
 */
@Serializable
data class CompanySetup(
    val seats: List<CompanySeat> = emptyList(),
    val ceoProviderId: String = "",
    val ceoModel: String = "",
    val attempts: Int = 4,
    val budget: Int = 300,
    val parallel: Int = 3,
    val planFirst: Boolean = true,
)

/** What a chat has used: requests, tokens and the cost where the provider lists prices. */
/**
 * One more sandbox the user connected (Settings > Cloud services > Add sandbox): its own tunnel address and, only if the tunnel has
 * one, its own login. The first sandbox stays in the older single fields; [Extras.allSandboxes] lists them all.
 */
@Serializable
data class SandboxConn(val id: String, val name: String = "", val url: String, val user: String = "", val pass: String = "") {
    /** the login the sandbox checks, or null when it has none (most tunnels have none) */
    fun auth(): Pair<String, String>? = user.trim().takeIf { it.isNotBlank() }?.let { it to pass }
    fun host(): String = runCatching { java.net.URI(url.trim()).host }.getOrNull() ?: url.removePrefix("https://").removePrefix("http://").substringBefore('/')
}

@Serializable
data class UsageStat(val requests: Int = 0, val tokensIn: Long = 0, val tokensOut: Long = 0, val costUsd: Double = 0.0, val estimated: Boolean = false, val unpriced: Int = 0)

/** A variable the user set for their sandbox (NAME=value). The value stays on this phone, encrypted, and goes only to their own sandbox. */
@Serializable
data class EnvVar(val id: String, val name: String, val value: String)

/** One API key in the hidden key box. The model only ever sees [name] and [baseUrl]; [key] is used by the app alone. */
@Serializable
data class VaultKey(
    val id: String,
    /** lower-case name the model uses, e.g. "vercel" */
    val name: String,
    /** the only address this key may be sent to, e.g. https://api.vercel.com */
    val baseUrl: String,
    val key: String,
    /** bearer, header, basic or query */
    val style: String = "bearer",
    /** header name (style header) or query parameter (style query) */
    val param: String = "",
)

/**
 * Settings added with MCP, phone folders and answer length. Kept in encrypted storage on the device; MCP headers can hold
 * tokens, so nothing here is ever sent anywhere except to the MCP server the user chose.
 */
class Extras(ctx: Context) {
    companion object {
        const val POLLINATIONS = "pollinations"
        /** the id of the first sandbox (the one in the older single fields) */
        const val MAIN_SANDBOX = "main"
        /** the 3D studio machine (Settings > Headless Blender & Godot Studio) */
        const val STUDIO = "studio"
        const val MAX_SANDBOXES = 10
    }
    private val prefs: SharedPreferences = try {
        val key = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            ctx, "aura_extras", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    } catch (e: Throwable) {
        ctx.getSharedPreferences("aura_extras_plain", Context.MODE_PRIVATE)
    }

    // ---- AI teams: the user's own teams, and which one the AI leads ("" = it works alone, "auto" = it forms its own) ----
    // teams saved before they became only a name and members lose their old roles here: the lead decides those in each chat
    private val _teams = MutableStateFlow(runCatching { AppJson.decodeFromString<List<AiTeam>>(prefs.getString("teams", "[]") ?: "[]") }.getOrDefault(emptyList()).map { tidy(it) })
    val teams: StateFlow<List<AiTeam>> = _teams.asStateFlow()
    private val _activeTeam = MutableStateFlow(prefs.getString("activeTeam", "") ?: "")
    val activeTeam: StateFlow<String> = _activeTeam.asStateFlow()
    private fun saveTeams() { prefs.edit().putString("teams", AppJson.encodeToString(_teams.value)).apply() }
    /**
     * Adds or replaces a team (kept to 20 teams of up to [com.aura.agent.agent.Teams.MAX_MEMBERS] members). A team is only its name
     * (1 to 35 characters) and its members on their models: no roles are kept. A member left without a name is called "Member 2" and so on.
     */
    @Synchronized fun saveTeam(t: AiTeam) {
        // a team's name is its own: a second "Coders" becomes "Coders (2)" (the editor says so before it gets here)
        val others = _teams.value.filter { it.id != t.id }.map { it.name.trim().lowercase() }.toSet() + setOf("auto team", "auto")
        val first = tidy(t)
        var name = first.name; var n = 2
        while (name.lowercase() in others) name = first.name.take(com.aura.agent.agent.Teams.NAME_MAX - 4).trim() + " (${n++})"
        val clean = first.copy(name = name)
        _teams.value = if (_teams.value.any { it.id == t.id }) _teams.value.map { if (it.id == t.id) clean else it } else (_teams.value + clean).takeLast(20)
        saveTeams()
    }
    private fun tidy(t: AiTeam): AiTeam {
        val s = com.aura.agent.agent.Teams.simple(t)
        val trimmed = s.members.map { it.copy(name = it.name.trim().take(40)) }
        val taken = trimmed.map { it.name.lowercase() }.filter { it.isNotBlank() }.toMutableSet()
        val members = trimmed.mapIndexed { i, m ->
            if (m.name.isNotBlank()) m
            else {
                var n = i + 1
                while ("member $n" in taken) n++
                taken += "member $n"
                m.copy(name = "Member $n")
            }
        }.distinctBy { it.name.lowercase() }.take(com.aura.agent.agent.Teams.MAX_MEMBERS)
        return s.copy(name = t.name.trim().take(com.aura.agent.agent.Teams.NAME_MAX).trim().ifBlank { "My team" }, members = members)
    }
    @Synchronized fun removeTeam(id: String) {
        _teams.value = _teams.value.filterNot { it.id == id }; saveTeams()
        if (_activeTeam.value == id) setActiveTeam("")
    }
    fun setActiveTeam(id: String) { _activeTeam.value = id; prefs.edit().putString("activeTeam", id).apply() }

    // ---- the Company: the CEO, four department heads and their workers (used while activeTeam is "company") ----
    private val _company = MutableStateFlow(runCatching { AppJson.decodeFromString<CompanySetup>(prefs.getString("company", "") ?: "") }.getOrNull()
        .let { com.aura.agent.agent.Company.tidy(it ?: com.aura.agent.agent.Company.defaultSetup()) })
    val company: StateFlow<CompanySetup> = _company.asStateFlow()
    @Synchronized fun setCompany(c: CompanySetup) {
        _company.value = com.aura.agent.agent.Company.tidy(c)
        prefs.edit().putString("company", AppJson.encodeToString(_company.value)).apply()
    }

    // ---- Iris: its strong and its quick model (used while activeTeam is "iris") ----
    private val _iris = MutableStateFlow(runCatching { AppJson.decodeFromString<IrisSetup>(prefs.getString("iris", "") ?: "") }.getOrNull() ?: IrisSetup())
    val iris: StateFlow<IrisSetup> = _iris.asStateFlow()
    @Synchronized fun setIris(s: IrisSetup) { _iris.value = s; prefs.edit().putString("iris", AppJson.encodeToString(s)).apply() }

    // ---- chats pinned to the top of the list ----
    private val _pinned = MutableStateFlow(prefs.getStringSet("pinnedChats", emptySet())?.toSet() ?: emptySet())
    val pinnedChats: StateFlow<Set<String>> = _pinned.asStateFlow()
    fun setPinned(chatId: String, on: Boolean) {
        _pinned.value = if (on) _pinned.value + chatId else _pinned.value - chatId
        prefs.edit().putStringSet("pinnedChats", _pinned.value).apply()
    }

    // ---- the user's own slash commands: "/name" puts the saved prompt in front of what they type ----
    private val _commands = MutableStateFlow(runCatching { AppJson.decodeFromString<List<MyCommand>>(prefs.getString("myCommands", "[]") ?: "[]") }.getOrDefault(emptyList()))
    val myCommands: StateFlow<List<MyCommand>> = _commands.asStateFlow()
    /** saves a command (a name already in use is replaced); returns an error to show, or null */
    fun saveCommand(c: MyCommand, oldName: String? = null): String? {
        val name = MyCommand.clean(c.name)
        if (name.isEmpty()) return "Give the command a name: letters, numbers or -"
        if (name in com.aura.agent.agent.SlashCommands.ALL.map { it.name }) return "/$name is already a built-in command"
        if (c.prompt.isBlank()) return "Write what the command asks the AI to do"
        val rest = _commands.value.filterNot { it.name == name || it.name == oldName }
        if (rest.size >= MyCommand.MAX) return "You can keep up to ${MyCommand.MAX} commands"
        _commands.value = (rest + c.copy(name = name, prompt = c.prompt.trim().take(MyCommand.PROMPT_MAX), hint = c.hint.trim().take(60))).sortedBy { it.name }
        prefs.edit().putString("myCommands", AppJson.encodeToString(_commands.value)).apply()
        return null
    }
    fun removeCommand(name: String) { _commands.value = _commands.value.filterNot { it.name == name }; prefs.edit().putString("myCommands", AppJson.encodeToString(_commands.value)).apply() }

    // ---- how big the chat's text is: 0.85 to 1.3 times the normal size ----
    private val _textScale = MutableStateFlow(prefs.getFloat("chatTextScale", 1f).coerceIn(0.85f, 1.3f))
    val chatTextScale: StateFlow<Float> = _textScale.asStateFlow()
    fun setChatTextScale(v: Float) { _textScale.value = v.coerceIn(0.85f, 1.3f); prefs.edit().putFloat("chatTextScale", _textScale.value).apply() }

    // ---- how the AI writes its answers (a style), "" = normal ----
    private val _style = MutableStateFlow(prefs.getString("replyStyle", "") ?: "")
    val replyStyle: StateFlow<String> = _style.asStateFlow()
    fun setReplyStyle(id: String) { _style.value = if (ReplyStyles.of(id) != null) id else ""; prefs.edit().putString("replyStyle", _style.value).apply() }

    // ---- chats whose message waits for the network (sent the moment the phone is online again) ----
    private val _offline = MutableStateFlow(prefs.getStringSet("offlineChats", emptySet())?.toSet() ?: emptySet())
    val offlineChats: StateFlow<Set<String>> = _offline.asStateFlow()
    @Synchronized fun setOffline(chatId: String, waiting: Boolean) {
        _offline.value = if (waiting) _offline.value + chatId else _offline.value - chatId
        prefs.edit().putStringSet("offlineChats", _offline.value).apply()
    }

    // ---- answer length ----
    private val _longAnswers = MutableStateFlow(prefs.getBoolean("longAnswers", false))
    val longAnswers: StateFlow<Boolean> = _longAnswers.asStateFlow()
    fun setLongAnswers(on: Boolean) { _longAnswers.value = on; prefs.edit().putBoolean("longAnswers", on).apply() }

    // ---- language ----
    private val _lang = MutableStateFlow(prefs.getString("language", "en").let { if (it == "hi") "hi" else "en" })
    /** "en" (default) or "hi"; shown in Settings > Language and applied at once */
    val language: StateFlow<String> = _lang.asStateFlow()
    fun setLanguage(code: String) { val c = if (code == "hi") "hi" else "en"; _lang.value = c; prefs.edit().putString("language", c).apply() }

    // ---- the user's own search address (stored encrypted; headers may hold a token) ----
    private val _searchUrl = MutableStateFlow(prefs.getString("searchUrl", "") ?: "")
    val searchUrl: StateFlow<String> = _searchUrl.asStateFlow()
    private val _searchHeaders = MutableStateFlow(prefs.getString("searchHeaders", "") ?: "")
    val searchHeaders: StateFlow<String> = _searchHeaders.asStateFlow()
    private fun applySearch() {
        val u = _searchUrl.value.trim()
        com.aura.agent.net.Web.custom = if (u.isBlank()) null else com.aura.agent.net.CustomSearch(u, com.aura.agent.net.Llm.parseHeaders(_searchHeaders.value))
    }
    /** Saves (or, with an empty address, removes) the user's own search address; the agent's web_search tries it first. */
    fun setSearch(url: String, headers: String) {
        _searchUrl.value = url.trim(); _searchHeaders.value = headers.trim()
        prefs.edit().putString("searchUrl", _searchUrl.value).putString("searchHeaders", _searchHeaders.value).apply()
        applySearch()
    }
    init { applySearch() }

    // ---- Cloud Agent Gateway: empty = ask the provider directly from the phone ----
    private val _gateway = MutableStateFlow(prefs.getString("gatewayUrl", "") ?: "")
    val gatewayUrl: StateFlow<String> = _gateway.asStateFlow()
    fun setGatewayUrl(u: String) { _gateway.value = u.trim().trimEnd('/'); prefs.edit().putString("gatewayUrl", _gateway.value).apply() }

    // ---- the user's own browser MCP address (sent to the Cloud Agent Gateway); empty by default ----
    private val _cloudMcp = MutableStateFlow(prefs.getString("cloudMcpUrl", "") ?: "")
    val cloudMcpUrl: StateFlow<String> = _cloudMcp.asStateFlow()
    fun setCloudMcpUrl(u: String) { _cloudMcp.value = u.trim(); prefs.edit().putString("cloudMcpUrl", _cloudMcp.value).apply() }
    /** the same browser MCP server, also connected for the phone's own agent (Settings > MCP); on unless the user switched it off */
    private val _cloudMcpOn = MutableStateFlow(prefs.getBoolean("cloudMcpOn", true))
    val cloudMcpOn: StateFlow<Boolean> = _cloudMcpOn.asStateFlow()
    fun setCloudMcpOn(on: Boolean) { _cloudMcpOn.value = on; prefs.edit().putBoolean("cloudMcpOn", on).apply() }

    // ---- 3D models: the user's own keys (by service), their own services, and which of them may use credits without asking ----
    private val _modelKeys = MutableStateFlow(runCatching { AppJson.decodeFromString<Map<String, String>>(prefs.getString("modelKeys", "{}") ?: "{}") }.getOrDefault(emptyMap()))
    val modelKeys: StateFlow<Map<String, String>> = _modelKeys.asStateFlow()
    fun modelKey(service: String): String = _modelKeys.value[service].orEmpty()
    fun setModelKey(service: String, key: String) {
        _modelKeys.value = if (key.isBlank()) _modelKeys.value - service else _modelKeys.value + (service to key.trim())
        prefs.edit().putString("modelKeys", AppJson.encodeToString(_modelKeys.value)).apply()
        if (key.isBlank()) setPaidAllowed(service, false)
    }
    private val _modelEps = MutableStateFlow(runCatching { AppJson.decodeFromString<List<com.aura.agent.net.ModelEndpoint>>(prefs.getString("modelEndpoints", "[]") ?: "[]") }.getOrDefault(emptyList()))
    val modelEndpoints: StateFlow<List<com.aura.agent.net.ModelEndpoint>> = _modelEps.asStateFlow()
    private fun saveModelEps(l: List<com.aura.agent.net.ModelEndpoint>) { _modelEps.value = l; prefs.edit().putString("modelEndpoints", AppJson.encodeToString(l)).apply() }
    fun upsertModelEndpoint(e: com.aura.agent.net.ModelEndpoint) { val cur = _modelEps.value; saveModelEps(if (cur.any { it.id == e.id }) cur.map { if (it.id == e.id) e else it } else cur + e) }
    fun removeModelEndpoint(id: String) { saveModelEps(_modelEps.value.filterNot { it.id == id }); setPaidAllowed("own:$id", false) }
    private val _paid = MutableStateFlow(prefs.getStringSet("paidAllowed", emptySet()).orEmpty().toSet())
    val paidAllowed: StateFlow<Set<String>> = _paid.asStateFlow()
    fun setPaidAllowed(service: String, on: Boolean) { _paid.value = if (on) _paid.value + service else _paid.value - service; prefs.edit().putStringSet("paidAllowed", _paid.value).apply() }

    // ---- YouTube: an optional Data API key (stored encrypted) and whether links in a message are read before the answer ----
    private val _ytKey = MutableStateFlow(prefs.getString("youtubeKey", "") ?: "")
    val youtubeKey: StateFlow<String> = _ytKey.asStateFlow()
    fun setYoutubeKey(k: String) { _ytKey.value = k.trim(); prefs.edit().putString("youtubeKey", _ytKey.value).apply() }
    private val _ytAuto = MutableStateFlow(true)
    val youtubeAuto: StateFlow<Boolean> = _ytAuto.asStateFlow()
    private val _skillLib = MutableStateFlow(true)
    /** the AI may look for a fitting skill in the public library by itself */
    val skillLibrary: StateFlow<Boolean> = _skillLib.asStateFlow()
    fun setSkillLibrary(on: Boolean) { _skillLib.value = on }
    private val _skillWeb = MutableStateFlow(true)
    /** the search for a skill also asks the online catalogue */
    val skillOnline: StateFlow<Boolean> = _skillWeb.asStateFlow()
    fun setSkillOnline(on: Boolean) { _skillWeb.value = on }
    private val _ytWatch = MutableStateFlow(true)
    /** also watch the picture, with the user's Gemini key */
    val youtubeWatch: StateFlow<Boolean> = _ytWatch.asStateFlow()
    fun setYoutubeWatch(on: Boolean) { _ytWatch.value = on }
    fun setYoutubeAuto(on: Boolean) { _ytAuto.value = on }

    // ---- the user's own sandbox: a tunnel (ngrok/cloudflared/...) to a machine running the app's exec_server.py.
    // When set, cloud_* tools talk to it directly over the tunnel and GitHub Codespaces is never provisioned. ----
    private val _sandbox = MutableStateFlow(prefs.getString("sandboxUrl", "") ?: "")
    val sandboxUrl: StateFlow<String> = _sandbox.asStateFlow()
    fun setSandboxUrl(u: String) { _sandbox.value = u.trim().trimEnd('/'); prefs.edit().putString("sandboxUrl", _sandbox.value).apply() }

    // ---- an optional username/password for the sandbox above (HTTP Basic), so a guessed tunnel URL cannot run commands on it; encrypted on this phone like every other secret here ----
    /** the user's own allow/deny rules for tool calls (JSON text, see ToolRules); empty means no rules */
    private val _toolRules = MutableStateFlow(prefs.getString("toolRules", "") ?: "")
    val toolRules: StateFlow<String> = _toolRules.asStateFlow()
    fun setToolRules(t: String) { _toolRules.value = t.trim(); prefs.edit().putString("toolRules", _toolRules.value).apply() }

    /** the user's keys (GitHub, Vercel, API keys, provider keys) are set as environment variables for commands on their own sandbox */
    private val _sandboxKeys = MutableStateFlow(prefs.getBoolean("sandboxKeys", true))
    val sandboxKeys: StateFlow<Boolean> = _sandboxKeys.asStateFlow()
    fun setSandboxKeys(on: Boolean) { _sandboxKeys.value = on; prefs.edit().putBoolean("sandboxKeys", on).apply() }

    /** window mode: the sandbox runs the whole agent for a task and the phone only shows it; needs a sandbox address */
    private val _windowMode = MutableStateFlow(true)
    val windowMode: StateFlow<Boolean> = _windowMode.asStateFlow()
    fun setWindowMode(on: Boolean) { _windowMode.value = on }

    /** when on, AI provider calls are made by curl inside the sandbox/codespace instead of from the phone; stays on until the user turns it off */
    private val _viaTerminal = MutableStateFlow(prefs.getBoolean("viaTerminal", false))
    val viaTerminal: StateFlow<Boolean> = _viaTerminal.asStateFlow()
    fun setViaTerminal(on: Boolean) { _viaTerminal.value = on; prefs.edit().putBoolean("viaTerminal", on).apply() }

    // ---- more sandboxes: the first one is the fields above, every other one the user added is here. With more than one, each chat
    // keeps the sandbox it was given (its files are there), and a new task asks which one to use unless the user chose "a free one". ----
    private val _sandboxes = MutableStateFlow(runCatching { AppJson.decodeFromString<List<SandboxConn>>(prefs.getString("sandboxes", "[]") ?: "[]") }.getOrDefault(emptyList()))
    val extraSandboxes: StateFlow<List<SandboxConn>> = _sandboxes.asStateFlow()
    private val _sandboxName = MutableStateFlow(prefs.getString("sandboxName", "") ?: "")
    /** what the user called the first sandbox; empty means "Sandbox 1" */
    val sandboxName: StateFlow<String> = _sandboxName.asStateFlow()
    fun setSandboxName(n: String) { _sandboxName.value = n.trim().take(40); prefs.edit().putString("sandboxName", _sandboxName.value).apply() }

    /** every connected sandbox, the first one first */
    fun allSandboxes(): List<SandboxConn> {
        val main = _sandbox.value.trim().takeIf { it.isNotBlank() }?.let { SandboxConn(MAIN_SANDBOX, _sandboxName.value.ifBlank { "Sandbox 1" }, it, _sandboxUser.value, _sandboxPass.value) }
        return listOfNotNull(main) + _sandboxes.value.filter { it.url.isNotBlank() }
    }
    fun hasSandbox(): Boolean = allSandboxes().isNotEmpty()
    fun sandbox(id: String): SandboxConn? = allSandboxes().firstOrNull { it.id == id }

    /** adds or changes one added sandbox; a blank name becomes "Sandbox N", a blank password keeps the saved one */
    @Synchronized fun saveSandbox(s: SandboxConn): SandboxConn {
        val cur = _sandboxes.value
        val old = cur.firstOrNull { it.id == s.id }
        val taken = (allSandboxes().filter { it.id != s.id }.map { it.name.lowercase() }).toSet()
        var name = s.name.trim().take(40)
        if (name.isBlank() || name.lowercase() in taken) {
            var n = cur.size + 2
            if (old != null && s.name.isBlank()) name = old.name
            while (name.isBlank() || name.lowercase() in taken) { name = "Sandbox $n"; n++ }
        }
        val user = s.user.trim()
        val pass = if (user.isBlank()) "" else s.pass.ifEmpty { old?.pass.orEmpty() }
        val next = s.copy(name = name, url = s.url.trim().trimEnd('/'), user = user, pass = pass)
        _sandboxes.value = if (old != null) cur.map { if (it.id == s.id) next else it } else (cur + next).takeLast(MAX_SANDBOXES - 1)
        prefs.edit().putString("sandboxes", AppJson.encodeToString(_sandboxes.value)).apply()
        return next
    }

    @Synchronized fun removeSandbox(id: String) {
        _sandboxes.value = _sandboxes.value.filterNot { it.id == id }
        prefs.edit().putString("sandboxes", AppJson.encodeToString(_sandboxes.value)).apply()
        // chats keep the id: a task still waiting there says its sandbox was removed instead of asking another machine for it,
        // and the chat's next task is given another sandbox
    }

    /** with more than one sandbox: "ask" (a question each time a task starts on a new sandbox) or "free" (a free one is used by itself) */
    private val _sandboxPick = MutableStateFlow(prefs.getString("sandboxPick", "ask") ?: "ask")
    val sandboxPick: StateFlow<String> = _sandboxPick.asStateFlow()
    fun setSandboxPick(v: String) { _sandboxPick.value = if (v == "free") "free" else "ask"; prefs.edit().putString("sandboxPick", _sandboxPick.value).apply() }

    /** chat id -> the sandbox it works on (its files are there) */
    private val _chatSandbox = MutableStateFlow(runCatching { AppJson.decodeFromString<Map<String, String>>(prefs.getString("chatSandbox", "{}") ?: "{}") }.getOrDefault(emptyMap()))
    val chatSandbox: StateFlow<Map<String, String>> = _chatSandbox.asStateFlow()
    private fun saveChatSandbox(m: Map<String, String>) { _chatSandbox.value = m; prefs.edit().putString("chatSandbox", AppJson.encodeToString(m)).apply() }
    @Synchronized fun bindSandbox(chatId: String, sandboxId: String) {
        if (_chatSandbox.value[chatId] == sandboxId) return
        // the newest chats are kept: a long history of chats does not grow this without end
        val m = LinkedHashMap(_chatSandbox.value); m.remove(chatId); m[chatId] = sandboxId
        saveChatSandbox(if (m.size > 400) m.entries.toList().takeLast(400).associate { it.key to it.value } else m)
    }
    /** the sandbox this chat works on, while it is still connected */
    fun sandboxOf(chatId: String): SandboxConn? = _chatSandbox.value[chatId]?.let { sandbox(it) }

    private val _sandboxUser = MutableStateFlow(prefs.getString("sandboxUser", "") ?: "")
    val sandboxUser: StateFlow<String> = _sandboxUser.asStateFlow()
    private val _sandboxPass = MutableStateFlow(prefs.getString("sandboxPass", "") ?: "")
    val sandboxPass: StateFlow<String> = _sandboxPass.asStateFlow()
    fun setSandboxAuth(user: String, pass: String) {
        _sandboxUser.value = user.trim(); _sandboxPass.value = pass
        prefs.edit().putString("sandboxUser", _sandboxUser.value).putString("sandboxPass", _sandboxPass.value).apply()
    }

    // ---- the 3D studio: a machine with headless Blender and Godot; the login is optional (HTTP Basic), stored encrypted like the rest ----
    private val _studioUrl = MutableStateFlow(prefs.getString("studioUrl", "") ?: "")
    val studioUrl: StateFlow<String> = _studioUrl.asStateFlow()
    private val _studioUser = MutableStateFlow(prefs.getString("studioUser", "") ?: "")
    val studioUser: StateFlow<String> = _studioUser.asStateFlow()
    private val _studioPass = MutableStateFlow(prefs.getString("studioPass", "") ?: "")
    val studioPass: StateFlow<String> = _studioPass.asStateFlow()
    /** a blank password keeps the saved one (it is never shown again); no username means no login */
    fun setStudio(url: String, user: String, pass: String) {
        _studioUrl.value = url.trim().trimEnd('/'); _studioUser.value = user.trim()
        _studioPass.value = if (_studioUser.value.isBlank()) "" else pass.ifEmpty { _studioPass.value }
        prefs.edit().putString("studioUrl", _studioUrl.value).putString("studioUser", _studioUser.value).putString("studioPass", _studioPass.value).apply()
    }
    /** safe mode: Blender and Godot never run at the same time on the studio (an 8 GB machine stays safe); on by default */
    private val _studioSafe = MutableStateFlow(true)
    val studioSafe: StateFlow<Boolean> = _studioSafe.asStateFlow()
    fun setStudioSafe(on: Boolean) { _studioSafe.value = on }
    /** the auto-setup adds the APK export kit (Java, Android SDK, Godot's templates) after Blender and Godot */
    private val _studioApk = MutableStateFlow(true)
    val studioApk: StateFlow<Boolean> = _studioApk.asStateFlow()
    fun setStudioApk(on: Boolean) { _studioApk.value = on }
    /** Blender and Godot on the studio are brought to the newest stable release by themselves, at most once a day */
    private val _studioUpdate = MutableStateFlow(true)
    val studioUpdate: StateFlow<Boolean> = _studioUpdate.asStateFlow()
    fun setStudioUpdate(on: Boolean) { _studioUpdate.value = on }
    /** when the last look for new versions finished, and on which studio */
    fun studioLooked(url: String): Long = if (prefs.getString("studioLookedAt", "") == url) prefs.getLong("studioLooked", 0L) else 0L
    fun setStudioLooked(url: String, at: Long) { prefs.edit().putString("studioLookedAt", url).putLong("studioLooked", at).apply() }
    /** the sandbox may read pages and open ordinary sites with the light browser (Obscura) instead of Chromium */
    private val _lightBrowser = MutableStateFlow(true)
    val lightBrowser: StateFlow<Boolean> = _lightBrowser.asStateFlow()
    fun setLightBrowser(on: Boolean) { _lightBrowser.value = on }
    fun studio(): SandboxConn? = _studioUrl.value.trim().takeIf { it.isNotBlank() }?.let { SandboxConn(STUDIO, "3D Studio", it, _studioUser.value, _studioPass.value) }

    // ---- image generators ----
    private val _images = MutableStateFlow(runCatching { AppJson.decodeFromString<List<ImageEndpoint>>(prefs.getString("imageEndpoints", "[]") ?: "[]") }.getOrDefault(emptyList()))
    val imageEndpoints: StateFlow<List<ImageEndpoint>> = _images.asStateFlow()
    private val _imageActive = MutableStateFlow(prefs.getString("imageActive", POLLINATIONS) ?: POLLINATIONS)
    /** which generator logos and pictures come from: "pollinations" (free, no key, the default) or the id of one the user added */
    val imageActive: StateFlow<String> = _imageActive.asStateFlow()
    private fun saveImages(l: List<ImageEndpoint>) { _images.value = l; prefs.edit().putString("imageEndpoints", AppJson.encodeToString(l)).apply() }
    fun upsertImage(e: ImageEndpoint) {
        val cur = _images.value; val old = cur.firstOrNull { it.id == e.id }
        val next = e.copy(key = e.key.ifBlank { old?.key.orEmpty() })
        saveImages(if (old != null) cur.map { if (it.id == e.id) next else it } else cur + next)
    }
    fun removeImage(id: String) { saveImages(_images.value.filterNot { it.id == id }); if (_imageActive.value == id) setImageActive(POLLINATIONS) }
    fun setImageActive(id: String) { val v = if (id == POLLINATIONS || _images.value.any { it.id == id }) id else POLLINATIONS; _imageActive.value = v; prefs.edit().putString("imageActive", v).apply() }
    /** the endpoint chosen for pictures, or null when Pollinations is the choice */
    fun activeImage(): ImageEndpoint? = _images.value.firstOrNull { it.id == _imageActive.value }

    // ---- Canvas: the chats that make a design, and what kind of design each one is ----
    private val _designs = MutableStateFlow(runCatching { AppJson.decodeFromString<Map<String, String>>(prefs.getString("designs", "{}") ?: "{}") }.getOrDefault(emptyMap()))
    val designs: StateFlow<Map<String, String>> = _designs.asStateFlow()
    @Synchronized fun setDesign(chatId: String, kind: String?) {
        if (kind == null && chatId !in _designs.value) return
        _designs.value = if (kind == null) _designs.value - chatId else _designs.value + (chatId to kind); prefs.edit().putString("designs", AppJson.encodeToString(_designs.value)).apply()
    }

    // ---- Tandem: the work the user handed over ----
    private val _tandem = MutableStateFlow(runCatching { AppJson.decodeFromString<List<TandemItem>>(prefs.getString("tandem", "[]") ?: "[]") }.getOrDefault(emptyList()))
    val tandem: StateFlow<List<TandemItem>> = _tandem.asStateFlow()
    private fun saveTandem(l: List<TandemItem>) { _tandem.value = l; prefs.edit().putString("tandem", AppJson.encodeToString(l)).apply() }
    @Synchronized fun addTandem(t: TandemItem) {
        // finished items beyond the newest 40 leave the list (their chats stay)
        val old = _tandem.value.filter { it.status == "done" }.sortedByDescending { it.updatedAt }.drop(40).toSet()
        saveTandem(_tandem.value - old + t)
    }
    @Synchronized fun editTandem(id: String, f: (TandemItem) -> TandemItem) = saveTandem(_tandem.value.map { if (it.id == id) f(it) else it })
    @Synchronized fun removeTandem(id: String) = saveTandem(_tandem.value.filterNot { it.id == id })
    /** the AI may hand work over by itself */
    /** whether other chats may hand work over to Tandem too: off for a new user, as it was for whoever had Tandem itself switched off before it became a page */
    private val _tandemOn = MutableStateFlow(prefs.getBoolean("tandem_mode", false).let { had -> if (prefs.contains("tandem_auto")) prefs.getBoolean("tandem_auto", false) else had && prefs.getBoolean("tandem_on", true) })
    val tandemOn: StateFlow<Boolean> = _tandemOn.asStateFlow()
    fun setTandemOn(on: Boolean) { _tandemOn.value = on; prefs.edit().putBoolean("tandem_auto", on).apply() }

    // ---- scheduled checks (the agent wakes itself up later) ----
    private val _sched = MutableStateFlow(runCatching { AppJson.decodeFromString<List<ScheduledCheck>>(prefs.getString("scheduled", "[]") ?: "[]") }.getOrDefault(emptyList()))
    val scheduled: StateFlow<List<ScheduledCheck>> = _sched.asStateFlow()
    private fun saveSched(l: List<ScheduledCheck>) { _sched.value = l; prefs.edit().putString("scheduled", AppJson.encodeToString(l)).apply() }
    @Synchronized fun addScheduled(c: ScheduledCheck) = saveSched((_sched.value + c).sortedBy { it.atMillis })
    @Synchronized fun removeScheduled(id: String) = saveSched(_sched.value.filterNot { it.id == id })
    @Synchronized fun clearScheduledFor(chatId: String): Int { val n = _sched.value.count { it.chatId == chatId }; saveSched(_sched.value.filterNot { it.chatId == chatId }); return n }
    /** takes the checks that are due out of the list and returns them */
    @Synchronized fun takeDue(now: Long): List<ScheduledCheck> { val due = _sched.value.filter { it.atMillis <= now }; if (due.isNotEmpty()) saveSched(_sched.value - due.toSet()); return due }
    /** how many scheduled wake-ups in a row a chat has had without the user writing: a limit stops endless self-waking */
    private fun chains(): MutableMap<String, Int> = runCatching { AppJson.decodeFromString<Map<String, Int>>(prefs.getString("scheduleChain", "{}") ?: "{}") }.getOrDefault(emptyMap()).toMutableMap()
    fun chainOf(chatId: String) = chains()[chatId] ?: 0
    @Synchronized fun bumpChain(chatId: String) { val m = chains(); m[chatId] = (m[chatId] ?: 0) + 1; prefs.edit().putString("scheduleChain", AppJson.encodeToString(m.toMap())).apply() }
    @Synchronized fun resetChain(chatId: String) { val m = chains(); if (m.remove(chatId) != null) prefs.edit().putString("scheduleChain", AppJson.encodeToString(m.toMap())).apply() }

    // ---- floating bubble ----
    private val _bubbleOn = MutableStateFlow(prefs.getBoolean("bubbleOn", false))
    /** the floating bubble that asks about the screen; off until the user switches it on and allows display over other apps */
    val bubbleOn: StateFlow<Boolean> = _bubbleOn.asStateFlow()
    fun setBubbleOn(on: Boolean) { _bubbleOn.value = on; prefs.edit().putBoolean("bubbleOn", on).apply() }
    fun bubbleChat(): String = prefs.getString("bubbleChat", "") ?: ""
    fun setBubbleChat(id: String) { prefs.edit().putString("bubbleChat", id).apply() }

    // ---- projects: chats grouped by topic ----
    private val _projects = MutableStateFlow(runCatching { AppJson.decodeFromString<List<ProjectInfo>>(prefs.getString("projects", "[]") ?: "[]") }.getOrDefault(emptyList()))
    val projects: StateFlow<List<ProjectInfo>> = _projects.asStateFlow()
    private val _chatProject = MutableStateFlow(runCatching { AppJson.decodeFromString<Map<String, String>>(prefs.getString("chatProject", "{}") ?: "{}") }.getOrDefault(emptyMap()))
    val chatProject: StateFlow<Map<String, String>> = _chatProject.asStateFlow()
    private fun saveProjects() { prefs.edit().putString("projects", AppJson.encodeToString(_projects.value)).putString("chatProject", AppJson.encodeToString(_chatProject.value)).apply() }
    @Synchronized fun addProject(name: String, instructions: String): ProjectInfo? {
        val n = name.trim().take(40); if (n.length < 2) return null
        _projects.value.firstOrNull { it.name.equals(n, true) }?.let { return it }
        val p = ProjectInfo(Ids.id(), n, instructions.trim().take(4000), System.currentTimeMillis())
        _projects.value = (_projects.value + p).takeLast(40); saveProjects(); return p
    }
    @Synchronized fun setProjectArt(id: String, art: String) { _projects.value = _projects.value.map { if (it.id == id) it.copy(art = art) else it }; saveProjects() }
    @Synchronized fun updateProject(id: String, name: String, instructions: String) {
        _projects.value = _projects.value.map { if (it.id == id) it.copy(name = name.trim().take(40).ifBlank { it.name }, instructions = instructions.trim().take(4000)) else it }; saveProjects()
    }
    @Synchronized fun removeProject(id: String) { _projects.value = _projects.value.filterNot { it.id == id }; _chatProject.value = _chatProject.value.filterValues { it != id }; saveProjects() }
    fun projectOf(chatId: String): ProjectInfo? = _chatProject.value[chatId]?.let { id -> _projects.value.firstOrNull { it.id == id } }
    @Synchronized fun setChatProject(chatId: String, projectId: String?) {
        _chatProject.value = if (projectId == null) _chatProject.value - chatId else _chatProject.value + (chatId to projectId); saveProjects()
    }

    // ---- panels: small apps built by the AI ----
    private val _panels = MutableStateFlow(runCatching { AppJson.decodeFromString<List<PanelMeta>>(prefs.getString("panels", "[]") ?: "[]") }.getOrDefault(emptyList()))
    val panels: StateFlow<List<PanelMeta>> = _panels.asStateFlow()
    @Synchronized fun savePanelMeta(p: PanelMeta) {
        val l = if (_panels.value.any { it.id == p.id }) _panels.value.map { if (it.id == p.id) p else it } else _panels.value + p
        _panels.value = l; prefs.edit().putString("panels", AppJson.encodeToString(l)).apply()
    }
    @Synchronized fun removePanelMeta(id: String) { _panels.value = _panels.value.filterNot { it.id == id }; prefs.edit().putString("panels", AppJson.encodeToString(_panels.value)).apply() }

    // ---- approval rules: standing answers to "may I do this?" ----
    private val _rules = MutableStateFlow(runCatching { AppJson.decodeFromString<List<ApprovalRule>>(prefs.getString("approvalRules", "[]") ?: "[]") }.getOrDefault(emptyList()))
    val approvalRules: StateFlow<List<ApprovalRule>> = _rules.asStateFlow()
    private fun saveRules(l: List<ApprovalRule>) { _rules.value = l; prefs.edit().putString("approvalRules", AppJson.encodeToString(l)).apply() }
    @Synchronized fun addRule(pattern: String, allow: Boolean): ApprovalRule? {
        val p = pattern.trim().take(200); if (p.length < 3) return null
        _rules.value.firstOrNull { it.pattern.equals(p, true) && it.allow == allow }?.let { return it }
        val r = ApprovalRule(Ids.id(), p, allow); saveRules((_rules.value + r).takeLast(60)); return r
    }
    @Synchronized fun removeRule(id: String) = saveRules(_rules.value.filterNot { it.id == id })
    @Synchronized fun flipRule(id: String) = saveRules(_rules.value.map { if (it.id == id) it.copy(allow = !it.allow) else it })
    /** What the rules say about this request: false = deny, true = allow, null = ask the user. A deny rule always beats an allow rule. */
    fun ruleFor(title: String, detail: String): Boolean? {
        val rules = _rules.value
        fun hit(r: ApprovalRule) = wildcard(r.pattern).containsMatchIn(title) || wildcard(r.pattern).containsMatchIn(title + "\n" + detail.take(300))
        if (rules.any { !it.allow && hit(it) }) return false
        if (rules.any { it.allow && hit(it) }) return true
        return null
    }
    private fun wildcard(p: String): Regex = Regex("^" + p.trim().split("*").joinToString(".*") { Regex.escape(it) }, setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    // ---- token and cost ledger per chat ----
    private val _usage = MutableStateFlow(runCatching { AppJson.decodeFromString<Map<String, UsageStat>>(prefs.getString("usage", "{}") ?: "{}") }.getOrDefault(emptyMap()))
    val usage: StateFlow<Map<String, UsageStat>> = _usage.asStateFlow()
    /** adds one answer to the chat's ledger; [price] is [input, output] dollars per million tokens or null when the provider lists none */
    @Synchronized fun addUsage(chatId: String, tokensIn: Int, tokensOut: Int, price: List<Double>?, estimated: Boolean, free: Boolean = false) {
        val cur = _usage.value[chatId] ?: UsageStat()
        val cost = if (free) 0.0 else price?.let { tokensIn * it[0] / 1_000_000.0 + tokensOut * it[1] / 1_000_000.0 }
        val next = cur.copy(requests = cur.requests + 1, tokensIn = cur.tokensIn + tokensIn, tokensOut = cur.tokensOut + tokensOut,
            costUsd = cur.costUsd + (cost ?: 0.0), estimated = cur.estimated || estimated, unpriced = cur.unpriced + if (cost == null) 1 else 0)
        val m = _usage.value + (chatId to next)
        _usage.value = if (m.size > 400) m.entries.toList().takeLast(400).associate { it.key to it.value } else m
        prefs.edit().putString("usage", AppJson.encodeToString(_usage.value)).apply()
    }
    fun usageFor(chatId: String): UsageStat = _usage.value[chatId] ?: UsageStat()
    fun usageTotal(): UsageStat = _usage.value.values.fold(UsageStat()) { a, b -> UsageStat(a.requests + b.requests, a.tokensIn + b.tokensIn, a.tokensOut + b.tokensOut, a.costUsd + b.costUsd, a.estimated || b.estimated, a.unpriced + b.unpriced) }
    @Synchronized fun resetUsage(chatId: String?) { _usage.value = if (chatId == null) emptyMap() else _usage.value - chatId; prefs.edit().putString("usage", AppJson.encodeToString(_usage.value)).apply() }

    // ---- handoff and decision notes (per repository, or per chat when there is no repository) ----
    private val _handoffs = MutableStateFlow(runCatching { AppJson.decodeFromString<List<HandoffNote>>(prefs.getString("handoffs", "[]") ?: "[]") }.getOrDefault(emptyList()))
    val handoffs: StateFlow<List<HandoffNote>> = _handoffs.asStateFlow()
    private val _decisions = MutableStateFlow(runCatching { AppJson.decodeFromString<List<DecisionNote>>(prefs.getString("decisions", "[]") ?: "[]") }.getOrDefault(emptyList()))
    val decisions: StateFlow<List<DecisionNote>> = _decisions.asStateFlow()
    fun handoffFor(key: String): HandoffNote? = _handoffs.value.firstOrNull { it.key == key }
    fun decisionsFor(key: String): List<DecisionNote> = _decisions.value.filter { it.key == key }
    @Synchronized fun setHandoff(key: String, text: String) {
        val l = (_handoffs.value.filterNot { it.key == key } + if (text.isBlank()) emptyList() else listOf(HandoffNote(key, text.take(2000), System.currentTimeMillis()))).takeLast(40)
        _handoffs.value = l; prefs.edit().putString("handoffs", AppJson.encodeToString(l)).apply()
    }
    @Synchronized fun addDecision(d: DecisionNote): Boolean {
        val mine = _decisions.value.filter { it.key == d.key }
        if (mine.any { it.text.equals(d.text, true) && it.rejected == d.rejected }) return false   // already written down
        val keep = _decisions.value.filter { it.key != d.key } + (mine + d).takeLast(30)
        _decisions.value = keep.takeLast(300); prefs.edit().putString("decisions", AppJson.encodeToString(_decisions.value)).apply(); return true
    }
    @Synchronized fun removeDecision(id: String) { _decisions.value = _decisions.value.filterNot { it.id == id }; prefs.edit().putString("decisions", AppJson.encodeToString(_decisions.value)).apply() }
    @Synchronized fun clearNotes(key: String) { setHandoff(key, ""); _decisions.value = _decisions.value.filterNot { it.key == key }; prefs.edit().putString("decisions", AppJson.encodeToString(_decisions.value)).apply() }

    // ---- work summary: one entry per finished task, per chat; the user's own record, never put into the AI's context ----
    private val _workLog = MutableStateFlow(runCatching { AppJson.decodeFromString<List<WorkLogEntry>>(prefs.getString("workLog", "[]") ?: "[]") }.getOrDefault(emptyList()))
    val workLog: StateFlow<List<WorkLogEntry>> = _workLog.asStateFlow()
    fun workLogFor(chatId: String): List<WorkLogEntry> = _workLog.value.filter { it.chatId == chatId }.sortedByDescending { it.atMillis }
    /** keys, tokens and passwords are removed before anything is kept, even when the AI wrote one by mistake */
    @Synchronized fun addWorkLog(chatId: String, text: String, source: String = "sandbox") {
        val clean = com.aura.agent.agent.SecretScan.redact(text).trim().take(6000)
        if (clean.isBlank()) return
        val mine = _workLog.value.filter { it.chatId == chatId }
        if (mine.any { it.text == clean }) return
        val keep = _workLog.value.filter { it.chatId != chatId } + (mine + WorkLogEntry(chatId, clean, System.currentTimeMillis(), source)).takeLast(25)
        _workLog.value = keep.takeLast(400); prefs.edit().putString("workLog", AppJson.encodeToString(_workLog.value)).apply()
    }
    @Synchronized fun clearWorkLog(chatId: String) { _workLog.value = _workLog.value.filter { it.chatId != chatId }; prefs.edit().putString("workLog", AppJson.encodeToString(_workLog.value)).apply() }

    // ---- plan mode: chats where the agent may only read and plan until the user approves ----
    private val _planChats = MutableStateFlow(runCatching { AppJson.decodeFromString<List<String>>(prefs.getString("planChats", "[]") ?: "[]") }.getOrDefault(emptyList()).toSet())
    val planChats: StateFlow<Set<String>> = _planChats.asStateFlow()
    fun planOn(chatId: String) = chatId in _planChats.value
    @Synchronized fun setPlan(chatId: String, on: Boolean) {
        val s = _planChats.value.toMutableSet(); if (on) s += chatId else s -= chatId
        _planChats.value = s; prefs.edit().putString("planChats", AppJson.encodeToString(s.toList())).apply()
    }

    // ---- a voice of its own for each chat ----
    private val _chatVoices = MutableStateFlow(runCatching { AppJson.decodeFromString<Map<String, String>>(prefs.getString("chatVoices", "{}") ?: "{}") }.getOrDefault(emptyMap()))
    val chatVoices: StateFlow<Map<String, String>> = _chatVoices.asStateFlow()
    /** the Gemini voice chosen for this chat, or "" = the app's voice from Settings */
    fun chatVoice(chatId: String): String = _chatVoices.value[chatId].orEmpty()
    @Synchronized fun setChatVoice(chatId: String, voice: String) {
        val m = _chatVoices.value.toMutableMap(); if (voice.isBlank()) m.remove(chatId) else m[chatId] = voice
        _chatVoices.value = m; prefs.edit().putString("chatVoices", AppJson.encodeToString(m.toMap())).apply()
    }

    // ---- speaking style for read-aloud ----
    private val _vStyle = MutableStateFlow(prefs.getString("voiceStyle", "") ?: "")
    /** an optional description of how answers should be read, e.g. "slowly, in a calm and friendly voice" */
    val voiceStyle: StateFlow<String> = _vStyle.asStateFlow()
    fun setVoiceStyle(v: String) { _vStyle.value = v.take(120); prefs.edit().putString("voiceStyle", v.take(120)).apply() }

    // ---- dictation (mic) ----
    private val _dEnhance = MutableStateFlow(true)
    /** tidy dictated text with a model (default on); off = only a quick local clean-up */
    val dictationEnhance: StateFlow<Boolean> = _dEnhance.asStateFlow()
    fun setDictationEnhance(on: Boolean) { _dEnhance.value = on }
    private val _dModel = MutableStateFlow(prefs.getString("dictationModel", "free").let { if (it == "active") "active" else "free" })
    /** which model tidies dictated text: "free" (a free model if one is connected, default) or "active" (the model chosen for chats) */
    val dictationModel: StateFlow<String> = _dModel.asStateFlow()
    fun setDictationModel(v: String) { val c = if (v == "active") "active" else "free"; _dModel.value = c; prefs.edit().putString("dictationModel", c).apply() }
    private val _dEngine = MutableStateFlow(prefs.getString("dictationEngine", "online").let { if (it == "device") "device" else "online" })
    /** how Zauric Speech-to-Text turns speech into words: "online" (the phone's online speech service, most accurate, default) or "device" (the phone's offline model first) */
    val dictationEngine: StateFlow<String> = _dEngine.asStateFlow()
    fun setDictationEngine(v: String) { val c = if (v == "device") "device" else "online"; _dEngine.value = c; prefs.edit().putString("dictationEngine", c).apply() }
    private val _dLang = MutableStateFlow(prefs.getString("dictationLang", "auto").let { l -> if (l == "auto" || com.aura.agent.agent.SpeechLanguages.ALL.any { it.first == l }) l!! else "auto" })
    /** the language spoken: "auto" (Hindi when the app is in Hindi, else English (India), which also hears Hinglish) or a code such as "hi-IN" */
    val dictationLang: StateFlow<String> = _dLang.asStateFlow()
    fun setDictationLang(v: String) { val c = if (com.aura.agent.agent.SpeechLanguages.ALL.any { it.first == v }) v else "auto"; _dLang.value = c; prefs.edit().putString("dictationLang", c).apply() }
    private val _dContinuous = MutableStateFlow(true)
    /** keep listening through pauses until the mic is tapped again (default on); off = stop at the first pause */
    val dictationContinuous: StateFlow<Boolean> = _dContinuous.asStateFlow()
    fun setDictationContinuous(on: Boolean) { _dContinuous.value = on }
    private val _dSymbols = MutableStateFlow(true)
    /** a symbol said by name ("plus", "comma", "at the rate", "new line") is typed as the symbol (default on); off = the words stay words */
    val dictationSymbols: StateFlow<Boolean> = _dSymbols.asStateFlow()
    fun setDictationSymbols(on: Boolean) { _dSymbols.value = on }

    // ---- where files from the sandbox are kept (Settings > Files Zauric sends); keys stay here, encrypted ----
    private val _fileStore = MutableStateFlow(runCatching { AppJson.decodeFromString<FileStoreConfig>(prefs.getString("fileStore", null) ?: "{}") }.getOrDefault(FileStoreConfig()).let { if (it.kind in FileStoreConfig.KINDS) it else it.copy(kind = "phone") })
    val fileStore: StateFlow<FileStoreConfig> = _fileStore.asStateFlow()
    @Synchronized fun setFileStore(c: FileStoreConfig) {
        val clean = c.copy(kind = if (c.kind in FileStoreConfig.KINDS) c.kind else "phone", repo = c.repo.trim().removePrefix("https://github.com/").trim('/').ifBlank { "aura-files" },
            driveClientId = c.driveClientId.trim(), driveSecret = c.driveSecret.trim(), s3Endpoint = c.s3Endpoint.trim().trimEnd('/'), s3Bucket = c.s3Bucket.trim(),
            s3Region = c.s3Region.trim().ifBlank { "auto" }, s3Access = c.s3Access.trim(), s3Secret = c.s3Secret.trim())
        _fileStore.value = clean; prefs.edit().putString("fileStore", AppJson.encodeToString(clean)).apply()
    }
    fun updateFileStore(f: (FileStoreConfig) -> FileStoreConfig) = setFileStore(f(_fileStore.value))

    // ---- model price filter ----
    private val _priceFilter = MutableStateFlow(prefs.getString("pickerPrice", "all").let { if (it == "free" || it == "paid") it!! else "all" })
    /** which models the chat's model list shows: "all", "free" or "paid". Which ones a provider uses at all is its own choice (Provider.pick) */
    val priceFilter: StateFlow<String> = _priceFilter.asStateFlow()
    fun setPriceFilter(v: String) { val c = if (v == "free" || v == "paid") v else "all"; _priceFilter.value = c; prefs.edit().putString("pickerPrice", c).apply() }

    // ---- GitHub pushes ----
    private val _askPush = MutableStateFlow(prefs.getBoolean("askBeforePush", true))
    /** on (default): the agent must get a yes before anything is pushed to GitHub */
    val askBeforePush: StateFlow<Boolean> = _askPush.asStateFlow()
    fun setAskBeforePush(on: Boolean) { _askPush.value = on; prefs.edit().putBoolean("askBeforePush", on).apply() }

    // ---- MCP servers ----
    private val _mcp = MutableStateFlow(
        runCatching { AppJson.decodeFromString<List<McpServer>>(prefs.getString("mcpServers", "[]") ?: "[]") }.getOrDefault(emptyList())
    )
    val mcpServers: StateFlow<List<McpServer>> = _mcp.asStateFlow()
    private fun saveMcp(list: List<McpServer>) { _mcp.value = list; prefs.edit().putString("mcpServers", AppJson.encodeToString(list)).apply() }
    fun upsertMcp(s: McpServer) { val cur = _mcp.value; saveMcp(if (cur.any { it.id == s.id }) cur.map { if (it.id == s.id) s else it } else cur + s) }
    fun removeMcp(id: String) = saveMcp(_mcp.value.filterNot { it.id == id })
    fun setMcpEnabled(id: String, on: Boolean) = saveMcp(_mcp.value.map { if (it.id == id) it.copy(enabled = on) else it })

    // ---- hidden API keys ----
    private val _vault = MutableStateFlow(
        runCatching { AppJson.decodeFromString<List<VaultKey>>(prefs.getString("vault", "[]") ?: "[]") }.getOrDefault(emptyList())
    )
    val vault: StateFlow<List<VaultKey>> = _vault.asStateFlow()
    private fun saveVault(list: List<VaultKey>) { _vault.value = list; prefs.edit().putString("vault", AppJson.encodeToString(list)).apply() }
    private val _envVars = MutableStateFlow(runCatching { AppJson.decodeFromString<List<EnvVar>>(prefs.getString("envVars", "[]") ?: "[]") }.getOrDefault(emptyList()))
    /** the user's own sandbox variables (Settings > Environment variables) */
    val envVars: StateFlow<List<EnvVar>> = _envVars.asStateFlow()
    private fun saveEnv(l: List<EnvVar>) { _envVars.value = l; prefs.edit().putString("envVars", AppJson.encodeToString(l)).apply() }
    /** a name a shell accepts: letters, digits and _, not starting with a digit; upper case by habit */
    fun envName(raw: String) = raw.trim().uppercase().replace(Regex("[^A-Z0-9_]+"), "_").trim('_').let { if (it.firstOrNull()?.isDigit() == true) "_$it" else it }.take(128)
    /** adds or replaces by id (an empty value keeps the stored one) or by name */
    fun upsertEnv(v: EnvVar) {
        val name = envName(v.name)
        if (name.isEmpty()) return
        val cur = _envVars.value
        val old = cur.firstOrNull { it.id == v.id } ?: cur.firstOrNull { it.name == name }
        val next = EnvVar(old?.id ?: v.id, name, v.value.ifEmpty { old?.value.orEmpty() })
        saveEnv(if (old != null) cur.map { if (it.id == old.id) next else it }.filter { it.id == old.id || it.name != name } else cur + next)
    }
    fun removeEnv(id: String) = saveEnv(_envVars.value.filterNot { it.id == id })

    fun vaultName(raw: String) = raw.trim().lowercase().replace(Regex("[^a-z0-9_-]+"), "-").trim('-').take(32)
    /** Adds or replaces a key by id. An empty key keeps the one already stored (editing a key without retyping it). */
    fun upsertVault(k: VaultKey) {
        val cur = _vault.value
        val old = cur.firstOrNull { it.id == k.id }
        val next = k.copy(name = vaultName(k.name), key = k.key.ifBlank { old?.key.orEmpty() })
        saveVault(if (old != null) cur.map { if (it.id == k.id) next else it } else cur + next)
    }
    fun removeVault(id: String) = saveVault(_vault.value.filterNot { it.id == id })

    // ---- phone folders ----
    private val _folders = MutableStateFlow(
        runCatching { AppJson.decodeFromString<List<LocalFolder>>(prefs.getString("folders", "[]") ?: "[]") }.getOrDefault(emptyList())
    )
    val folders: StateFlow<List<LocalFolder>> = _folders.asStateFlow()
    private fun saveFolders(list: List<LocalFolder>) { _folders.value = list; prefs.edit().putString("folders", AppJson.encodeToString(list)).apply() }

    /** Adds a folder (or returns the one already connected with the same address). Names stay unique so the agent can refer to them. */
    fun addFolder(name: String, uri: String): LocalFolder {
        _folders.value.firstOrNull { it.uri == uri }?.let { return it }
        var n = name.trim().ifBlank { "Folder" }
        var i = 2
        while (_folders.value.any { it.name.equals(n, true) }) n = "${name.trim().ifBlank { "Folder" }} ($i)".also { i++ }
        val f = LocalFolder(Ids.id(), n, uri)
        saveFolders(_folders.value + f)
        return f
    }
    fun removeFolder(id: String) = saveFolders(_folders.value.filterNot { it.id == id })
    fun setFolderEnabled(id: String, on: Boolean) = saveFolders(_folders.value.map { if (it.id == id) it.copy(enabled = on) else it })
    fun enabledFolders() = _folders.value.filter { it.enabled }
}

/**
 * Where the files the sandbox gives the user are kept: "phone" (inside Zauric, the default), "github" (release downloads in the user's
 * repository), "drive" (the Zauric folder of their Google Drive), "s3" (their own S3-style bucket: Cloudflare R2, Backblaze B2...) or
 * "host" (a free file host, no key, public links). Outside the phone, the app keeps only a link and downloads a file when asked.
 */
@kotlinx.serialization.Serializable
data class FileStoreConfig(
    val kind: String = "phone",
    val repo: String = "aura-files",
    val repoPublic: Boolean = false,
    val driveClientId: String = "",
    val driveSecret: String = "",
    val driveRefresh: String = "",
    val driveFolder: String = "",
    val driveEmail: String = "",
    val s3Endpoint: String = "",
    val s3Bucket: String = "",
    val s3Region: String = "auto",
    val s3Access: String = "",
    val s3Secret: String = "",
) {
    val driveReady get() = driveClientId.isNotBlank() && driveSecret.isNotBlank() && driveRefresh.isNotBlank()
    val s3Ready get() = s3Endpoint.isNotBlank() && s3Bucket.isNotBlank() && s3Access.isNotBlank() && s3Secret.isNotBlank()
    companion object { val KINDS = listOf("phone", "github", "drive", "s3", "host") }
}


/** A slash command the user made: typing "/name" puts [prompt] in front of what they write, for that message. */
@Serializable
data class MyCommand(val name: String, val prompt: String, val hint: String = "") {
    companion object {
        const val MAX = 30
        const val PROMPT_MAX = 4000
        fun clean(n: String) = n.trim().removePrefix("/").lowercase().replace(Regex("[^a-z0-9-]+"), "-").trim('-').take(24)
    }
}

/** How the AI writes: a few styles the user picks from (Settings > Reply style, or the model sheet). */
object ReplyStyles {
    class Style(val id: String, val title: String, val hint: String, val prompt: String)

    val ALL = listOf(
        Style("concise", "Concise", "Short and direct", "Reply style: concise. Give the answer first in as few words as it needs; skip background, repetition and pleasantries. Use a short list only when it really helps."),
        Style("explanatory", "Explanatory", "Teaches the why", "Reply style: explanatory. Explain the reasoning and the concepts behind the answer like a patient teacher, with a small example, so the user understands it and could do it again."),
        Style("formal", "Formal", "Clear and professional", "Reply style: formal. Write in clear, polished, professional language with complete sentences and a neat structure, suitable to forward to a colleague or client."),
        Style("learning", "Learning", "Guides you step by step", "Reply style: learning. Help the user learn instead of only handing over the answer: break the problem into steps, give hints and ask short questions that lead them, and give the full answer when they ask for it or are stuck."),
    )

    fun of(id: String?): Style? = ALL.firstOrNull { it.id == id }
}
