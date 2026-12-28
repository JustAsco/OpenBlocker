package org.openblocker.android.core

import org.json.JSONArray
import org.json.JSONObject

/** Everything the app remembers. It lives in one small file on the phone and nowhere else. */
data class AppState(
    val lists: List<BlockList> = listOf(BlockList(id = 1, categories = setOf("social"))),
    /** The user is fine with blocking websites only and doesn't want to be asked for more permissions. */
    val websitesOnly: Boolean = false,
) {
    fun list(id: Int): BlockList? = lists.find { it.id == id }

    /** The lists being blocked right now. Whatever is on any of them is blocked. */
    fun active(now: Long): List<BlockList> = lists.filter { it.activeBlock(now) != null }

    fun isBlocking(now: Long): Boolean = lists.any { it.activeBlock(now) != null }

    /** When the first of the running blocks ends, or null if none of them does. */
    fun nextEnd(now: Long): Long? = active(now).mapNotNull { it.block?.endsAt }.minOrNull()

    fun domains(catalog: Catalog, now: Long): Set<String> = active(now).flatMapTo(mutableSetOf()) { it.domains(catalog) }

    /** The running lists that block [app]. */
    fun blocking(app: String, isGame: Boolean, catalog: Catalog, now: Long): List<BlockList> =
        active(now).filter { it.blocksApp(app, isGame, catalog) }

    /** Changes one list; null if that isn't allowed (see [BlockList]) or the list is gone. */
    fun edit(id: Int, change: (BlockList) -> BlockList?): AppState? {
        val new = change(list(id) ?: return null) ?: return null
        return copy(lists = lists.map { if (it.id == id) new else it })
    }

    /** Adds an empty list, the last one of [lists]. */
    fun add(): AppState = copy(lists = lists + BlockList(id = (lists.maxOfOrNull { it.id } ?: 0) + 1))

    fun remove(id: Int, now: Long): AppState? = if (list(id)?.isLocked(now) == true) null else copy(lists = lists.filter { it.id != id })

    /** Without lists that have nothing on them, e.g. from a new block that was never filled. */
    fun tidy(now: Long): AppState = copy(lists = lists.filter { !it.isEmpty || it.activeBlock(now) != null })

    fun toJson(): String = JSONObject()
        .put("version", 2)
        .put("lists", JSONArray(lists.map(::toJson)))
        .put("websitesOnly", websitesOnly)
        .toString()

    companion object {
        fun fromJson(json: String): AppState {
            val o = JSONObject(json)
            val lists = o.optJSONArray("lists")?.let { a -> (0 until a.length()).map { list(a.getJSONObject(it), BlockList(it + 1)) } }
                ?: listOf(firstList(o))
            return AppState(lists.distinctBy { it.id }, o.optBoolean("websitesOnly"))
        }

        /** Before version 2 there was a single list with a single block. */
        private fun firstList(o: JSONObject): BlockList {
            val list = list(o, AppState().lists.single())
            val block = list.block ?: return list
            return list.copy(duration = if (block.endsAt == null) Duration.ALWAYS else list.duration, lock = block.lock)
        }

        private fun toJson(list: BlockList): JSONObject = JSONObject()
            .put("id", list.id)
            .put("categories", JSONArray(list.categories.sorted()))
            .put("services", JSONArray(list.services.sorted()))
            .put("sites", JSONArray(list.sites))
            .put("apps", JSONArray(list.apps.sorted()))
            .put("duration", list.duration.id)
            .put("lock", list.lock.id)
            .put("unlockText", JSONObject().put("style", list.unlockText.style.id).put("length", list.unlockText.length))
            .apply {
                list.block?.let {
                    put("block", JSONObject().put("startedAt", it.startedAt).put("endsAt", it.endsAt ?: JSONObject.NULL).put("lock", it.lock.id))
                }
            }

        private fun list(o: JSONObject, default: BlockList): BlockList {
            fun strings(key: String) = o.optJSONArray(key)?.let { a -> (0 until a.length()).map(a::getString) }
            fun lock(id: String) = Lock.entries.find { it.id == id }
            return BlockList(
                id = o.optInt("id", default.id),
                categories = strings("categories")?.toSet() ?: default.categories,
                services = strings("services")?.toSet() ?: default.services,
                sites = strings("sites")?.mapNotNull(Domains::normalize)?.distinct() ?: default.sites,
                apps = strings("apps")?.toSet() ?: default.apps,
                duration = Duration.entries.find { it.id == o.optString("duration") } ?: default.duration,
                lock = lock(o.optString("lock")) ?: default.lock,
                unlockText = o.optJSONObject("unlockText")?.let { u ->
                    UnlockSettings(
                        UnlockStyle.entries.find { it.id == u.optString("style") } ?: default.unlockText.style,
                        u.optInt("length", default.unlockText.length).coerceIn(UnlockSettings.LENGTHS),
                    )
                } ?: default.unlockText,
                block = o.optJSONObject("block")?.let { b ->
                    val endsAt = if (b.isNull("endsAt")) null else b.getLong("endsAt")
                    // The very first version only knew "locked": true or false.
                    val lock = lock(b.optString("lock")) ?: if (b.optBoolean("locked")) Lock.TIMER else Lock.NONE
                    Block(b.getLong("startedAt"), endsAt, if (lock == Lock.TIMER && endsAt == null) Lock.NONE else lock)
                },
            )
        }
    }
}
