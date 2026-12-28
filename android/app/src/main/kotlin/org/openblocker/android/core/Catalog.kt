package org.openblocker.android.core

import org.json.JSONArray
import org.json.JSONObject

/** Something to block as one thing: its website with everything that belongs to it, and its apps. */
data class Service(val name: String, val domains: List<String>, val apps: Set<String> = emptySet()) {
    /** The main website, which never changes. */
    val id: String get() = domains.first()
}

data class Category(
    val id: String,
    val name: String,
    val icon: String,
    val color: String,
    val services: List<Service>,
    /** Package names of apps that aren't one of the [services]. */
    val otherApps: Set<String>,
    /** Names of the programs this category has on the desktop. */
    val programs: List<String>,
) {
    val domains: List<String> get() = services.flatMap { it.domains }

    /** Package names of Android apps. */
    val apps: Set<String> = services.flatMapTo(otherApps.toMutableSet()) { it.apps }

    /** There are far too many games to list, but Android knows which apps are games. */
    val includesGames: Boolean get() = id == "gaming"
}

/**
 * The built-in categories, from the same catalog.json the desktop app uses (copied into the APK at
 * build time). Only whole websites can be blocked here, so categories about parts of websites
 * ("Short videos": youtube.com/shorts, …) are left out.
 */
class Catalog(val categories: List<Category>) {
    private val services = categories.flatMap { it.services }

    fun category(id: String): Category? = categories.find { it.id == id }

    /** Never null: a website that is no longer in the catalog stays blocked as long as it's on a list. */
    fun service(id: String): Service = services.find { it.id == id } ?: Service(id, listOf(id))

    /** Services with [text] in their name or address, those starting with it first. */
    fun search(text: String): List<Service> {
        val wanted = text.trim().lowercase()
        if (wanted.isEmpty()) return emptyList()
        return services.filter { wanted in it.name.lowercase() || wanted in it.id }
            .sortedByDescending { it.name.lowercase().startsWith(wanted) || it.id.startsWith(wanted) }
    }

    companion object {
        private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map(::getString)

        fun parse(json: String): Catalog {
            val all = JSONObject(json).getJSONArray("categories")
            val categories = (0 until all.length()).map { i ->
                val c = all.getJSONObject(i)
                val sites = c.getJSONArray("sites")
                val programs = c.getJSONArray("apps")
                Category(
                    id = c.getString("id"),
                    name = c.getString("name"),
                    icon = c.getString("icon"),
                    color = c.getString("color"),
                    services = (0 until sites.length()).map { j ->
                        val s = sites.getJSONObject(j)
                        val apps = s.optJSONArray("androidApps").strings().toSet()
                        Service(
                            // "WhatsApp Web" is just WhatsApp where it's about the app as well.
                            name = s.getString("name").let { if (apps.isEmpty()) it else it.removeSuffix(" Web") },
                            domains = listOf(s.getString("domain")) + s.optJSONArray("related").strings(),
                            apps = apps,
                        )
                    },
                    otherApps = c.optJSONArray("androidApps").strings().toSet(),
                    programs = (0 until programs.length()).map { programs.getJSONObject(it).getString("name") },
                )
            }
            return Catalog(categories.filter { c -> (c.services.isNotEmpty() || c.apps.isNotEmpty()) && c.domains.none { '/' in it } })
        }
    }
}
