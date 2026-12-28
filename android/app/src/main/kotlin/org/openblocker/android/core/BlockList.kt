package org.openblocker.android.core

import java.time.Instant
import java.time.ZoneId

/** How hard it is to end a block early, from easy to impossible. */
enum class Lock(val id: String) {
    /** Any time. */
    NONE("none"),

    /** After typing a long text. */
    TEXT("text"),

    /** Not at all. */
    TIMER("timer"),
}

/** How long a block can be. [minutes] is null for the two that depend on the clock or never end. */
enum class Duration(val id: String, val minutes: Int?) {
    MIN_25("25m", 25),
    HOUR_1("1h", 60),
    HOURS_2("2h", 120),
    HOURS_4("4h", 240),
    HOURS_8("8h", 480),
    REST_OF_DAY("day", null),
    ALWAYS("always", null);

    /** When a block started [now] ends, or null for never. */
    fun endsAt(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long? = when (this) {
        REST_OF_DAY -> endOfDay(now, zone)
        ALWAYS -> null
        else -> now + minutes!! * 60_000L
    }
}

/** The next midnight on the phone's clock, also on days when the clocks change. */
fun endOfDay(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
    Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

/** A running block. [endsAt] is null for "until I turn it off"; times are Unix milliseconds. */
data class Block(val startedAt: Long, val endsAt: Long?, val lock: Lock) {
    init {
        // As on the desktop: a lock without an end would be a trap.
        require(lock != Lock.TIMER || endsAt != null) { "a block without an end can't be locked" }
    }

    fun isActive(now: Long): Boolean = endsAt == null || now < endsAt
}

/**
 * One thing to block, e.g. "Instagram": what it covers, how it's blocked when it's started, and the
 * running [block], if there is one. Each list runs on its own, next to any others.
 */
data class BlockList(
    val id: Int,
    /** Ids of built-in categories. */
    val categories: Set<String> = emptySet(),
    /** Ids of single [Service]s from the catalog. */
    val services: Set<String> = emptySet(),
    /** The user's own websites (normalised domains), newest first. */
    val sites: List<String> = emptyList(),
    /** Package names of the user's own choice of apps; categories and services bring more. */
    val apps: Set<String> = emptySet(),
    /** Used when it's started, and remembered for the next time. */
    val duration: Duration = Duration.HOUR_1,
    val lock: Lock = Lock.NONE,
    val unlockText: UnlockSettings = UnlockSettings(),
    val block: Block? = null,
) {
    val isEmpty: Boolean get() = categories.isEmpty() && services.isEmpty() && sites.isEmpty() && apps.isEmpty()

    /** How strict it will really be: a block without an end can't be locked. */
    val effectiveLock: Lock get() = if (lock == Lock.TIMER && duration == Duration.ALWAYS) Lock.NONE else lock

    fun activeBlock(now: Long): Block? = block?.takeIf { it.isActive(now) }

    /** Is a block running that isn't meant to be stopped just like that? */
    fun isLocked(now: Long): Boolean = activeBlock(now).let { it != null && it.lock != Lock.NONE }

    private fun services(catalog: Catalog): List<Service> =
        categories.mapNotNull(catalog::category).flatMap { it.services } + services.map(catalog::service)

    /** Domains to block; each one covers its subdomains. */
    fun domains(catalog: Catalog): Set<String> = services(catalog).flatMapTo(sites.toMutableSet()) { it.domains }

    /** The websites the user would name, without the addresses that merely belong to them. */
    fun websites(catalog: Catalog): Set<String> = services(catalog).mapTo(sites.toMutableSet()) { it.id }

    fun blocksApp(app: String, isGame: Boolean, catalog: Catalog): Boolean =
        app in apps || services.any { app in catalog.service(it).apps } ||
            categories.mapNotNull(catalog::category).any { app in it.apps || (isGame && it.includesGames) }

    // Changes. Each returns the new list, or null when a locked block forbids it: while locked,
    // the block can get longer, stricter and cover more, never the other way round.

    /** Starts it as set up. */
    fun start(now: Long): BlockList? = start(now, duration.endsAt(now), lock)

    fun start(now: Long, endsAt: Long?, lock: Lock): BlockList? {
        val running = activeBlock(now)
        val new = Block(running?.startedAt ?: now, endsAt, if (lock == Lock.TIMER && endsAt == null) Lock.NONE else lock)
        if (running != null && isLocked(now)) {
            val shorter = (new.endsAt ?: Long.MAX_VALUE) < (running.endsAt ?: Long.MAX_VALUE)
            if (shorter || new.lock < running.lock) return null
        }
        if (!new.isActive(now)) return null
        return copy(block = new)
    }

    fun extend(now: Long, millis: Long): BlockList? {
        val running = activeBlock(now) ?: return null
        val end = running.endsAt ?: return null
        require(millis > 0)
        return copy(block = running.copy(endsAt = end + millis))
    }

    fun stop(now: Long): BlockList? = if (isLocked(now)) null else copy(block = null)

    /** Ends a [Lock.TEXT] block, once the text has been typed. */
    fun unlock(now: Long): BlockList? = if (activeBlock(now)?.lock == Lock.TIMER) null else copy(block = null)

    /** Not during a block that needs the text, or one could make it short first. */
    fun setUnlockText(settings: UnlockSettings, now: Long): BlockList? = if (isLocked(now)) null else copy(unlockText = settings)

    fun setCategory(category: Category, on: Boolean, now: Long): BlockList? = when {
        // It covers its services, so they needn't be listed one by one any more.
        on -> copy(categories = categories + category.id, services = services - category.services.map { it.id }.toSet())
        isLocked(now) && category.id in categories -> null
        else -> copy(categories = categories - category.id)
    }

    fun setService(id: String, on: Boolean, now: Long): BlockList? = when {
        on -> copy(services = services + id)
        isLocked(now) && id in services -> null
        else -> copy(services = services - id)
    }

    fun addSite(domain: String): BlockList = if (domain in sites) this else copy(sites = listOf(domain) + sites)

    fun removeSite(domain: String, now: Long): BlockList? = if (isLocked(now) && domain in sites) null else copy(sites = sites - domain)

    fun addApp(app: String): BlockList = copy(apps = apps + app)

    fun removeApp(app: String, now: Long): BlockList? = if (isLocked(now) && app in apps) null else copy(apps = apps - app)
}
