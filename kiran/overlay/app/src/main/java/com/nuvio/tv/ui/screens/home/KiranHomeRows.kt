package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogDescriptor
import java.util.Locale

/**
 * KiranChorati's rules for the rows on Home. Edit the two lists below, commit, and the next build follows them.
 *
 * Matching ignores case, spaces and punctuation, and looks at the addon's name (and, for pinned rows, its web address) and at the row's name,
 * so "TorBox - Library", "TorBox Torrents - Other" and "TorBox WebDL - Other" are all caught by "torbox".
 * Only Home is affected: the addons keep working for streams and search.
 */
internal object KiranHomeRows {
    /** Rows matching any of these never appear on Home. */
    private val hidden = listOf("torbox")

    /** Rows matching any of these go to the very top of the catalog rows (below Continue Watching). */
    private val pinned = listOf("seetiyo")

    private fun norm(text: String?): String =
        text.orEmpty().lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private fun matches(words: List<String>, vararg texts: String?): Boolean {
        val haystacks = texts.map { norm(it) }
        return words.any { word ->
            val needle = norm(word)
            needle.isNotEmpty() && haystacks.any { it.contains(needle) }
        }
    }

    /** Removes the hidden rows from the addons that feed Home. */
    fun apply(addons: List<Addon>): List<Addon> = addons.map { addon ->
        val kept = addon.catalogs.filterNot { matches(hidden, addon.name, it.name, it.id) }
        if (kept.size == addon.catalogs.size) addon else addon.copy(catalogs = kept)
    }

    /** Also checks the addon's web address, so it works whatever name the addon shows for itself. */
    fun isPinned(addon: Addon, catalog: CatalogDescriptor): Boolean =
        matches(pinned, addon.name, addon.id, addon.baseUrl, catalog.name)
}
