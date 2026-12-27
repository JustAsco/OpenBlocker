package org.openblocker.android.core

import org.json.JSONArray
import org.json.JSONObject

/** A running block. [endsAt] is null for "until I turn it off"; times are Unix milliseconds. */
data class Block(val startedAt: Long, val endsAt: Long?, val locked: Boolean) {
    init {
        // As on the desktop: a lock without an end would be a trap.
        require(!locked || endsAt != null) { "a block without an end can't be locked" }
    }

    fun isActive(now: Long): Boolean = endsAt == null || now < endsAt
}

/** Everything the app remembers. It lives in one small file on the phone and nowhere else. */
data class AppState(
    /** Ids of the built-in categories to block. */
    val categories: Set<String> = setOf("social"),
    /** The user's own websites (normalised domains), newest first. */
    val sites: List<String> = emptyList(),
    val block: Block? = null,
) {
    fun activeBlock(now: Long): Block? = block?.takeIf { it.isActive(now) }

    fun isLocked(now: Long): Boolean = activeBlock(now)?.locked == true

    /** Domains to block; each one covers its subdomains. */
    fun domains(catalog: Catalog): Set<String> =
        categories.mapNotNull(catalog::category).flatMapTo(sites.toMutableSet()) { it.domains }

    // Changes. Each returns the new state, or null when a locked block forbids it: while locked,
    // the block can get longer and cover more, never the other way round.

    fun start(now: Long, endsAt: Long?, locked: Boolean): AppState? {
        val running = activeBlock(now)
        val new = Block(running?.startedAt ?: now, endsAt, locked && endsAt != null)
        if (running?.locked == true && (!new.locked || endsAt!! < running.endsAt!!)) return null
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

    fun setCategory(id: String, on: Boolean, now: Long): AppState? = when {
        on -> copy(categories = categories + id)
        isLocked(now) && id in categories -> null
        else -> copy(categories = categories - id)
    }

    fun addSite(domain: String): AppState = if (domain in sites) this else copy(sites = listOf(domain) + sites)

    fun removeSite(domain: String, now: Long): AppState? =
        if (isLocked(now) && domain in sites) null else copy(sites = sites - domain)

    fun toJson(): String = JSONObject()
        .put("version", 1)
        .put("categories", JSONArray(categories.sorted()))
        .put("sites", JSONArray(sites))
        .apply {
            block?.let {
                put("block", JSONObject().put("startedAt", it.startedAt).put("endsAt", it.endsAt ?: JSONObject.NULL).put("locked", it.locked))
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
                block = o.optJSONObject("block")?.let { b ->
                    val endsAt = if (b.isNull("endsAt")) null else b.getLong("endsAt")
                    Block(b.getLong("startedAt"), endsAt, b.optBoolean("locked") && endsAt != null)
                },
            )
        }
    }
}
