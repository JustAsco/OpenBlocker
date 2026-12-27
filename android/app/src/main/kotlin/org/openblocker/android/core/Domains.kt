package org.openblocker.android.core

import java.net.IDN
import java.util.Locale

/** What the user typed or pasted into the "add website" field. */
sealed interface SiteInput {
    data class Site(val domain: String) : SiteInput

    /** Part of a website, like `youtube.com/shorts`: only [domain] as a whole can be blocked here. */
    data class PartOfSite(val domain: String) : SiteInput

    data object Invalid : SiteInput
}

object Domains {
    /**
     * Turns input like `www.YouTube.com/watch?v=1` into `youtube.com`, or null if it isn't
     * a plausible domain. Same rules as `normalize_domain` in src-tauri/core/src/hosts.rs, plus
     * international names (`müller.de`), which become their ASCII form.
     */
    fun normalize(input: String): String? {
        var s = input.trim().lowercase(Locale.ROOT)
        s = s.substringAfter("://", s)
        s = s.takeWhile { it != '/' && it != '?' && it != '#' }
        s = s.substringAfterLast('@').substringBefore(':')
        s = s.removePrefix("*.").trimStart('.').trimEnd('.').removePrefix("www.")
        if (s.isEmpty() || s.any { it.isWhitespace() }) return null
        s = runCatching { IDN.toASCII(s, IDN.USE_STD3_ASCII_RULES) }.getOrNull()?.lowercase(Locale.ROOT) ?: return null
        val labels = s.split('.')
        // IP addresses and names inside the local network aren't websites.
        if (labels.all { l -> l.isNotEmpty() && l.all { it in '0'..'9' } }) return null
        if (s.endsWith(".localhost") || s.endsWith(".local")) return null
        val valid = s.length <= 253 && labels.size >= 2 && labels.all { l ->
            l.length in 1..63 && !l.startsWith('-') && !l.endsWith('-') &&
                l.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }
        }
        return s.takeIf { valid }
    }

    fun parse(input: String): SiteInput {
        val domain = normalize(input) ?: return SiteInput.Invalid
        val rest = input.trim().substringAfter("://", input.trim())
        val path = rest.dropWhile { it != '/' && it != '?' && it != '#' }.takeWhile { it != '?' && it != '#' }.trim('/')
        return if (path.isEmpty()) SiteInput.Site(domain) else SiteInput.PartOfSite(domain)
    }

    /** `xn--mller-kva.de` → `müller.de`, for showing. */
    fun display(domain: String): String = runCatching { IDN.toUnicode(domain) }.getOrDefault(domain)
}

/** Is [host], or a domain it belongs to, in this set? `m.youtube.com` is covered by `youtube.com`. */
fun Set<String>.coversHost(host: String): Boolean {
    var name = host.trimEnd('.').lowercase(Locale.ROOT)
    while (true) {
        if (name in this) return true
        val dot = name.indexOf('.')
        if (dot < 0) return false
        name = name.substring(dot + 1)
    }
}
