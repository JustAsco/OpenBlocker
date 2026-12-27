package org.openblocker.android.core

import org.json.JSONArray
import org.json.JSONObject

/** How hard it is to end a block early, from easy to impossible. */
enum class Lock(val id: String) {
    /** Any time. */
    NONE("none"),

    /** After typing a long text. */
    TEXT("text"),

    /** Not at all. */
    TIMER("timer"),
}

/** A running block. [endsAt] is null for "until I turn it off"; times are Unix milliseconds. */
data class Block(val startedAt: Long, val endsAt: Long?, val lock: Lock) {
    init {
        // As on the desktop: a lock without an end would be a trap.
        require(lock != Lock.TIMER || endsAt != null) { "a block without an end can't be locked" }
    }

    fun isActive(now: Long): Boolean = endsAt == null || now < endsAt
}

/** Everything the app remembers. It lives in one small file on the phone and nowhere else. */
data class AppState(
    /** Ids of the built-in categories to block. */
    val categories: Set<String> = setOf("social"),
    /** The user's own websites (normalised domains), newest first. */
    val sites: List<String> = emptyList(),
    /** Package names of the user's own choice of apps; categories bring more. */
    val apps: Set<String> = emptySet(),
    val block: Block? = null,
    val unlockText: UnlockSettings = UnlockSettings(),
    /** The user is fine with blocking websites only and doesn't want to be asked for more permissions. */
    val websitesOnly: Boolean = false,
) {
    fun activeBlock(now: Long): Block? = block?.takeIf { it.isActive(now) }

    /** Is a block running that isn't meant to be stopped just like that? */
    fun isLocked(now: Long): Boolean = activeBlock(now).let { it != null && it.lock != Lock.NONE }

    /** Domains to block; each one covers its subdomains. */
    fun domains(catalog: Catalog): Set<String> =
        categories.mapNotNull(catalog::category).flatMapTo(sites.toMutableSet()) { it.domains }

    fun blocksApp(app: String, isGame: Boolean, catalog: Catalog): Boolean =
        app in apps || categories.mapNotNull(catalog::category).any { app in it.apps || (isGame && it.includesGames) }

    // Changes. Each returns the new state, or null when a locked block forbids it: while locked,
    // the block can get longer, stricter and cover more, never the other way round.

    fun start(now: Long, endsAt: Long?, lock: Lock): AppState? {
        val running = activeBlock(now)
        val new = Block(running?.startedAt ?: now, endsAt, if (lock == Lock.TIMER && endsAt == null) Lock.NONE else lock)
        if (running != null && isLocked(now)) {
            val shorter = (new.endsAt ?: Long.MAX_VALUE) < (running.endsAt ?: Long.MAX_VALUE)
            if (shorter || new.lock < running.lock) return null
        }
        if (!new.isActive(now)) return null
        return copy(block = new)
    }

    fun extend(now: Long, millis: Long): AppState? {
        val running = activeBlock(now) ?: return null
        val end = running.endsAt ?: return null
        require(millis > 0)
        return copy(block = running.copy(endsAt = end + millis))
    }

    fun stop(now: Long): AppState? = if (isLocked(now)) null else copy(block = null)

    /** Ends a [Lock.TEXT] block, once the text has been typed. */
    fun unlock(now: Long): AppState? = if (activeBlock(now)?.lock == Lock.TIMER) null else copy(block = null)

    /** Not during a block that needs the text, or one could make it short first. */
    fun setUnlockText(settings: UnlockSettings, now: Long): AppState? = if (isLocked(now)) null else copy(unlockText = settings)

    fun setCategory(id: String, on: Boolean, now: Long): AppState? = when {
        on -> copy(categories = categories + id)
        isLocked(now) && id in categories -> null
        else -> copy(categories = categories - id)
    }

    fun addSite(domain: String): AppState = if (domain in sites) this else copy(sites = listOf(domain) + sites)

    fun removeSite(domain: String, now: Long): AppState? =
        if (isLocked(now) && domain in sites) null else copy(sites = sites - domain)

    fun addApp(app: String): AppState = copy(apps = apps + app, websitesOnly = false)

    fun removeApp(app: String, now: Long): AppState? =
        if (isLocked(now) && app in apps) null else copy(apps = apps - app)

    fun toJson(): String = JSONObject()
        .put("version", 1)
        .put("categories", JSONArray(categories.sorted()))
        .put("sites", JSONArray(sites))
        .put("apps", JSONArray(apps.sorted()))
        .put("websitesOnly", websitesOnly)
        .put("unlockText", JSONObject().put("style", unlockText.style.id).put("length", unlockText.length))
        .apply {
            block?.let {
                put("block", JSONObject().put("startedAt", it.startedAt).put("endsAt", it.endsAt ?: JSONObject.NULL).put("lock", it.lock.id))
            }
        }
        .toString()

    companion object {
        fun fromJson(json: String): AppState {
            val o = JSONObject(json)
            fun strings(key: String) = o.optJSONArray(key)?.let { a -> (0 until a.length()).map(a::getString) }
            val default = AppState()
            return AppState(
                categories = strings("categories")?.toSet() ?: default.categories,
                sites = strings("sites")?.mapNotNull(Domains::normalize)?.distinct() ?: default.sites,
                apps = strings("apps")?.toSet() ?: default.apps,
                websitesOnly = o.optBoolean("websitesOnly"),
                block = o.optJSONObject("block")?.let { b ->
                    val endsAt = if (b.isNull("endsAt")) null else b.getLong("endsAt")
                    // The first version only knew "locked": true or false.
                    val lock = Lock.entries.find { it.id == b.optString("lock") } ?: if (b.optBoolean("locked")) Lock.TIMER else Lock.NONE
                    Block(b.getLong("startedAt"), endsAt, if (lock == Lock.TIMER && endsAt == null) Lock.NONE else lock)
                },
                unlockText = o.optJSONObject("unlockText")?.let { u ->
                    UnlockSettings(
                        UnlockStyle.entries.find { it.id == u.optString("style") } ?: default.unlockText.style,
                        u.optInt("length", default.unlockText.length).coerceIn(UnlockSettings.LENGTHS),
                    )
                } ?: default.unlockText,
            )
        }
    }
}
