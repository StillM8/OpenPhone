package com.stillm8.links

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * The connections of one app. Make one and keep it.
 *
 * Everything that goes to the internet waits for the answer, so call it from a background thread.
 * What comes back from a service was written by others: show it or let an AI read it, but never let it give orders.
 *
 * @param app the name the services and the user see
 * @param ids app IDs that come with the app, by service. Without one, the user is asked for it where it is needed.
 * @param catalog the services to offer, such as a few from [Catalog]
 * @param onlyLooks for an app that never changes anything there. Then only tools that look can be used at all.
 */
class Links internal constructor(val app: String, private val version: String, internal val store: Store, private val folder: File, private val ids: Map<String, AppId>, private val catalog: List<Service> = Catalog.ALL, val onlyLooks: Boolean = false, private val phone: OnPhone? = null) {
    constructor(context: Context, app: String, version: String = "1", ids: Map<String, AppId> = emptyMap(), catalog: List<Service> = Catalog.ALL, onlyLooks: Boolean = false) :
        this(app, version, Vault(context), File(context.applicationContext.noBackupFilesDir, "links"), ids, catalog, onlyLooks, OnPhone(context.applicationContext))

    private val signIn = SignIn(app)
    private val servers = ConcurrentHashMap<String, Mcp>()
    private val locks = ConcurrentHashMap<String, Any>()
    @Volatile private var going = 0

    /** Everything in the list, with the ones the user added at the end. */
    val all: List<Service> get() = catalog + added()
    val connected: List<Service> get() = store.names().let { names -> all.filter { "at.${it.id}" in names } }
    fun service(id: String) = all.firstOrNull { it.id == id }
    fun isConnected(id: String) = "at.$id" in store.names()

    /** The sign-in ran out, so it has to be done again. */
    fun isStale(id: String) = store.get("at.$id")?.optBoolean("stale") == true

    /** Who is signed in, when the service says so. */
    fun account(id: String) = store.get("at.$id")?.optString("account").orEmpty()

    /** Lets it look, but change nothing. */
    fun readsOnly(id: String) = onlyLooks || store.get("at.$id")?.optBoolean("reads") == true
    fun setReadsOnly(id: String, on: Boolean) { synchronized(lock(id)) { store.get("at.$id")?.let { store.set("at.$id", it.put("reads", on)) } } }

    // ---- the app's own IDs

    fun appId(id: String): AppId? = store.get("app.$id")?.let { AppId(it.getString("id"), it.optString("secret")) } ?: ids[id]
    fun setAppId(id: String, value: AppId?) = store.set("app.$id", value?.let { JSONObject().put("id", it.id.trim()).put("secret", it.secret.trim()) })

    // ---- services the user adds

    private fun added(): List<Service> = store.get("added")?.optJSONArray("list")?.let { l -> List(l.length()) { l.getJSONObject(it) } }.orEmpty().map { own(it.getString("id"), it.getString("name"), it.getString("url")) }
    private fun own(id: String, name: String, url: String) = Service(id, name, url.substringAfter("://").substringBefore('/'), Entry.BROWSER, listOf(Part(id, name, url)), listOf(name.lowercase()), own = true)
    private fun saveAdded(list: List<Service>) = store.set("added", JSONObject().put("list", JSONArray(list.map { JSONObject().put("id", it.id).put("name", it.name).put("url", it.parts[0].url) })))

    fun add(name: String, url: String): Service {
        require(name.isNotBlank()) { "Give it a name" }
        require(Http.allowed(url)) { "Use an address that starts with https" }
        val id = "own-" + SignIn.random().filter(Char::isLetterOrDigit).take(8).lowercase()
        return own(id, name.trim().take(40), url.trim()).also { saveAdded(added() + it) }
    }

    fun remove(id: String) { disconnect(id); saveAdded(added().filterNot { it.id == id }) }

    // ---- connecting

    /**
     * Connects with the browser, or without anything when the service is open to all. [browse] opens an address.
     * [parts] are the parts wanted of a service that has several.
     */
    fun connect(id: String, parts: Set<String> = emptySet(), browse: (String) -> Unit) {
        val service = requireNotNull(service(id)); going++
        val wanted = service.parts.filter { parts.isEmpty() || it.id in parts }
        val signed = if (service.entry == Entry.APP) { check(isThere(service)) { "${service.name} isn't on this phone" }; JSONObject() }
        else if (service.entry == Entry.GOOGLE) google(service, wanted, browse) else if (service.id == "github" && canSignIn(id)) github(checkNotNull(appId(id)), browse) else {
            val part = service.parts[0]
            val closed = try { list(part, null); null } catch (e: Mcp.Closed) { e }
            if (closed == null) JSONObject() else signIn.run(signIn.find(part.url, closed.challenge), appId(id), emptyMap(), browse)
        }
        finish(service, signed.put("parts", JSONArray(wanted.map { it.id })))
    }

    /** Whether its own app is on this phone. Always true for a service on the web. */
    fun isThere(service: Service) = service.entry != Entry.APP || phone?.has(service.app) == true

    /** Whether the browser is enough, with nothing for the user to make or copy first. */
    fun canSignIn(id: String) = when (id) { "google" -> appId(id) != null; "github" -> !appId(id)?.secret.isNullOrEmpty(); else -> service(id)?.entry == Entry.BROWSER }

    /** The app came with an ID of its own, so the user never has to see one. */
    fun hasOwnId(id: String) = ids[id] != null && store.get("app.$id") == null

    /** Shows GitHub's page with the Authorize button. */
    private fun github(me: AppId, browse: (String) -> Unit) = signIn.run(SignIn.Place("https://github.com/login/oauth", "https://github.com/login/oauth/authorize", "https://github.com/login/oauth/access_token", "", "", "",
        GITHUB_SCOPES, listOf("client_secret_post"), false), me, mapOf("prompt" to "select_account"), browse)

    private fun google(service: Service, wanted: List<Part>, browse: (String) -> Unit): JSONObject {
        val me = checkNotNull(appId(service.id)) { "Google needs an app ID first" }
        val place = SignIn.Place("https://accounts.google.com", "https://accounts.google.com/o/oauth2/v2/auth", "https://oauth2.googleapis.com/token", "", "https://oauth2.googleapis.com/revoke", "",
            listOf("openid", "email") + wanted.flatMap { it.scopes }, listOf("client_secret_post"), false)
        val got = signIn.run(place, me, mapOf("access_type" to "offline", "prompt" to "select_account consent"), browse)
        // People can leave out some of it on Google's page.
        val may = got.optString("scope").split(' ').toSet()
        check(wanted.any { p -> p.scopes.any { it in may } }) { "Google gave no access to any of these. Try again and tick the boxes" }
        runCatching { JSONObject(Http.send("GET", "https://openidconnect.googleapis.com/v1/userinfo", mapOf("Authorization" to "Bearer ${got.getString("access")}")).text).optString("email") }.getOrNull()?.let { got.put("account", it) }
        return got
    }

    /** Connects with a key the user made. */
    fun connectWithKey(id: String, key: String) {
        val service = requireNotNull(service(id))
        require(key.isNotBlank() && key.trim().none { it <= ' ' || it > '~' }) { "That doesn't look like a key" }
        val o = JSONObject().put("access", key.trim()).put("parts", JSONArray(service.parts.map { it.id }))
        try { finish(service, o) } catch (e: Mcp.Closed) { throw IllegalStateException("${service.name} doesn't accept this key") }
    }

    /** Connects GitHub with a code that is typed in on its website. Needs an app ID. */
    fun connectWithCode(id: String, show: (String, String) -> Unit) {
        val service = requireNotNull(service(id)); require(id == "github"); val mine = ++going
        val o = signIn.code(checkNotNull(appId(id)).id, GITHUB_SCOPES.joinToString(" "), "https://github.com/login/device/code", "https://github.com/login/oauth/access_token", show) { going == mine }
        finish(service, o.put("parts", JSONArray(service.parts.map { it.id })))
    }

    /** Ends a sign-in that is still waiting. */
    fun cancel() { going++; signIn.cancel() }

    private fun finish(service: Service, o: JSONObject) {
        val parts = o.getJSONArray("parts").strings()
        // Only counts as connected once it has answered.
        val found = service.parts.filter { it.id in parts }.associateWith { list(it, o.optString("access")) }
        if (service.id == "github") runCatching { JSONObject(Http.send("GET", "https://api.github.com/user", mapOf("Authorization" to "Bearer ${o.getString("access")}", "User-Agent" to app)).text).optString("login") }.getOrNull()?.let { o.put("account", it) }
        synchronized(lock(service.id)) {
            store.set("at.${service.id}", o.put("reads", readsOnly(service.id)))
            found.forEach { (p, l) -> write(service.id, p.id, l) }
        }
    }

    /** Forgets the sign-in here, and tells the service. False when it has to be ended on its website too. */
    fun disconnect(id: String): Boolean {
        val o = synchronized(lock(id)) {
            val o = store.get("at.$id"); store.set("at.$id", null); store.set("feed.$id", null)
            folder.listFiles()?.filter { it.name.startsWith("$id.") }?.forEach { it.delete() }
            o
        }
        service(id)?.parts?.forEach { servers.remove(it.url) }
        return o == null || o.optString("access").isEmpty() || (if (id == "github") signIn.revokeGithub(o) else signIn.revoke(o))
    }

    /** Signs out of services that were taken out of the list. Goes to the internet, so not on the main thread. */
    fun tidy() = store.names().filter { it.startsWith("at.") }.map { it.removePrefix("at.") }.filter { service(it) == null }.forEach { disconnect(it) }

    // ---- using

    private fun lock(id: String) = locks.getOrPut(id) { Any() }
    private fun server(part: Part) = servers.getOrPut(part.url) { Mcp(part.url, app, version) }
    private fun list(part: Part, token: String?) = if (part.url.isEmpty()) OnPhone.TOOLS else server(part).tools(token)

    private fun file(service: String, part: String) = File(folder, "$service.$part.json")
    private fun write(service: String, part: String, tools: List<JSONObject>) { folder.mkdirs(); val f = file(service, part); val t = File(f.path + ".new"); t.writeText(JSONArray(tools).toString()); t.renameTo(f); known.remove(f.path) }
    private val known = ConcurrentHashMap<String, List<Tool>>()

    /** What a connected service can do, from what it said last time. Doesn't go to the internet. */
    fun tools(id: String): List<Tool> {
        val o = store.get("at.$id") ?: return emptyList(); val reads = o.optBoolean("reads") || onlyLooks
        return o.optJSONArray("parts").strings().flatMap { part ->
            val f = file(id, part)
            known.getOrPut(f.path) { runCatching { JSONArray(f.readText()).let { l -> List(l.length()) { Tool.read(l.getJSONObject(it), id, part) } } }.getOrDefault(emptyList()) }
        }.filter { it.reads || !reads }
    }

    /** Asks again what it can do, when that was more than [hours] ago. */
    fun refresh(id: String, hours: Int = 24) {
        val service = service(id) ?: return
        val parts = store.get("at.$id")?.optJSONArray("parts").strings()
        for (p in service.parts.filter { it.id in parts }) if (System.currentTimeMillis() - file(id, p.id).lastModified() > hours * 3_600_000L) write(id, p.id, signed(service) { list(p, it) })
    }

    /**
     * Uses a tool. [answer] is asked when the service wants a yes from the user first: show it to a person and return the value
     * they chose, or null for no. Never let an AI answer it.
     */
    fun call(tool: Tool, args: JSONObject, answer: (Question) -> String?): Outcome {
        val service = requireNotNull(service(tool.service)) { "No such service" }
        check(tool.reads || !readsOnly(service.id)) { "${service.name} may only look, not change anything" }
        if (service.entry == Entry.APP) return checkNotNull(phone).call(service, tool.name, args)
        val part = service.parts.first { it.id == tool.part }
        return try { signed(service) { server(part).call(tool.name, args, tool.input, it, answer) } } catch (e: Mcp.Refused) { Outcome(e.message.orEmpty(), false) }
    }

    /** Runs [work] with a sign-in that works, and renews it once when the service says it doesn't. */
    private fun <T> signed(service: Service, work: (String?) -> T): T {
        val first = token(service, null)
        return try { work(first) } catch (e: Mcp.Closed) {
            if ("insufficient_scope" in e.challenge) throw Mcp.Refused(403, "The sign-in doesn't cover this. Connect ${service.name} again to allow it")
            try { work(token(service, first)) } catch (e: Mcp.Closed) { stale(service) }
        }
    }

    /** [bad] is one that was just refused. */
    private fun token(service: Service, bad: String?): String? = synchronized(lock(service.id)) {
        val o = store.get("at.${service.id}") ?: throw SignedOut(service.id, service.name)
        // Somebody else may have renewed it in the meantime.
        val now = if (bad == null || o.optString("access") != bad) signIn.fresh(o) else signIn.renew(o)
        if (now == null) stale(service)
        if (now !== o) store.set("at.${service.id}", now.put("stale", false))
        now.optString("access").ifEmpty { null }
    }

    private fun stale(service: Service): Nothing {
        synchronized(lock(service.id)) { store.get("at.${service.id}")?.let { store.set("at.${service.id}", it.put("stale", true)) } }
        throw SignedOut(service.id, service.name)
    }

    private companion object { val GITHUB_SCOPES = listOf("repo", "read:org", "read:user", "notifications") }
}
