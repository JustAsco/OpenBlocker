package org.openblocker.android.core

import org.json.JSONObject

data class CatalogSite(val name: String, val domains: List<String>)

data class Category(val id: String, val name: String, val icon: String, val color: String, val sites: List<CatalogSite>) {
    val domains: List<String> get() = sites.flatMap { it.domains }
}

/**
 * The built-in categories, from the same catalog.json the desktop app uses (copied into the APK at
 * build time). Only whole websites can be blocked here, so categories about parts of websites
 * ("Short videos": youtube.com/shorts, …) or about programs only ("Web browsers") are left out.
 */
class Catalog(val categories: List<Category>) {
    fun category(id: String): Category? = categories.find { it.id == id }

    companion object {
        fun parse(json: String): Catalog {
            val all = JSONObject(json).getJSONArray("categories")
            val categories = (0 until all.length()).map { i ->
                val c = all.getJSONObject(i)
                val sites = c.getJSONArray("sites")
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
                )
            }
            return Catalog(categories.filter { c -> c.sites.isNotEmpty() && c.domains.none { '/' in it } })
        }
    }
}
