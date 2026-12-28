package org.openblocker.android.core

import org.json.JSONObject

data class CatalogSite(val name: String, val domains: List<String>)

data class Category(
    val id: String,
    val name: String,
    val icon: String,
    val color: String,
    val sites: List<CatalogSite>,
    /** Package names of Android apps. */
    val apps: Set<String>,
    /** Names of the programs this category has on the desktop. */
    val programs: List<String>,
) {
    val domains: List<String> get() = sites.flatMap { it.domains }

    /** There are far too many games to list, but Android knows which apps are games. */
    val includesGames: Boolean get() = id == "gaming"
}

/**
 * The built-in categories, from the same catalog.json the desktop app uses (copied into the APK at
 * build time). Only whole websites can be blocked here, so categories about parts of websites
 * ("Short videos": youtube.com/shorts, …) are left out.
 */
class Catalog(val categories: List<Category>) {
    fun category(id: String): Category? = categories.find { it.id == id }

    companion object {
        fun parse(json: String): Catalog {
            val all = JSONObject(json).getJSONArray("categories")
            val categories = (0 until all.length()).map { i ->
                val c = all.getJSONObject(i)
                val sites = c.getJSONArray("sites")
                val apps = c.optJSONArray("androidApps")
                val programs = c.getJSONArray("apps")
                Category(
                    id = c.getString("id"),
                    name = c.getString("name"),
                    icon = c.getString("icon"),
                    color = c.getString("color"),
                    sites = (0 until sites.length()).map { j ->
                        val s = sites.getJSONObject(j)
                        val related = s.optJSONArray("related")
                        CatalogSite(
                            name = s.getString("name"),
                            domains = listOf(s.getString("domain")) +
                                (0 until (related?.length() ?: 0)).map { related!!.getString(it) },
                        )
                    },
                    apps = (0 until (apps?.length() ?: 0)).map { apps!!.getString(it) }.toSet(),
                    programs = (0 until programs.length()).map { programs.getJSONObject(it).getString("name") },
                )
            }
            return Catalog(categories.filter { c -> (c.sites.isNotEmpty() || c.apps.isNotEmpty()) && c.domains.none { '/' in it } })
        }
    }
}
