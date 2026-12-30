package org.iptvnator.androidtv.core.network

import org.iptvnator.androidtv.core.model.CatalogueCategory
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.CataloguePage
import org.iptvnator.androidtv.core.model.CatalogueSort
import java.io.BufferedReader
import java.util.Locale

object M3uParser {
    private val vodExtensions = setOf("mp4", "mkv", "avi", "mov", "m4v", "webm", "flv", "wmv")
    private val attributeRegex = Regex("""([A-Za-z0-9_-]+)=(?:"([^"]*)"|'([^']*)'|([^\s,]+))""")

    private data class PendingEntry(
        val tvgId: String = "",
        val tvgName: String = "",
        val tvgLogo: String = "",
        val groupTitle: String = "",
        val displayTitle: String = ""
    )

    fun parse(
        reader: BufferedReader,
        sourceId: String
    ): Pair<List<CatalogueCategory>, List<CatalogueItem>> {
        val categories = linkedMapOf<String, CatalogueCategory>()
        val items = mutableListOf<CatalogueItem>()
        val seenIds = mutableSetOf<String>()
        var pending: PendingEntry? = null
        var isFirstLine = true

        reader.forEachLine { rawLine ->
            val line = (if (isFirstLine) rawLine.removePrefix("\uFEFF") else rawLine).trim()
            isFirstLine = false
            if (line.isEmpty()) return@forEachLine

            when {
                line.startsWith("#EXTINF:", ignoreCase = true) -> {
                    pending = parseExtInf(line)
                }
                line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                    val group = line.substringAfter(':').trim()
                    if (group.isNotEmpty() && pending != null && pending!!.groupTitle.isBlank()) {
                        pending = pending!!.copy(groupTitle = group)
                    }
                }
                line.startsWith("#") -> {
                    // Skip #EXTM3U, #EXTVLCOPT, #KODIPROP, and other comment directives.
                }
                else -> {
                    val entry = pending ?: PendingEntry()
                    pending = null
                    val ext = extractExtension(line)
                    val isVod = ext in vodExtensions
                    val group = entry.groupTitle.ifBlank { "Uncategorized" }
                    categories.putIfAbsent(group, CatalogueCategory(id = group, name = group))
                    val stableId = chooseItemId(entry.tvgId, sourceId, line, seenIds)
                    val name = entry.displayTitle.ifBlank { entry.tvgName }.ifBlank { stableId }
                    items.add(
                        CatalogueItem(
                            id = stableId,
                            name = name,
                            kind = if (isVod) CatalogueKind.MOVIE else CatalogueKind.LIVE,
                            categoryId = group,
                            imageUrl = entry.tvgLogo,
                            containerExtension = if (isVod) ext else "m3u8",
                            directUrl = line
                        )
                    )
                }
            }
        }
        return categories.values.toList() to items
    }

    internal fun filterAndPaginate(
        categories: List<CatalogueCategory>,
        items: List<CatalogueItem>,
        kind: CatalogueKind,
        sort: CatalogueSort,
        page: Int,
        limit: Int,
        query: String,
        categoryId: String
    ): CataloguePage {
        val safePage = page.coerceAtLeast(0)
        val safeLimit = limit.coerceIn(1, 200)
        val normalizedQuery = query.trim().lowercase(Locale.US)
        val filtered = items.asSequence()
            .filter { it.kind == kind }
            .filter { categoryId.isBlank() || it.categoryId == categoryId }
            .filter {
                normalizedQuery.isEmpty() ||
                    it.name.lowercase(Locale.US).contains(normalizedQuery) ||
                    it.categoryId.lowercase(Locale.US).contains(normalizedQuery)
            }
            .toList()
        val sorted = when (sort) {
            CatalogueSort.TITLE -> filtered.sortedBy { it.name.lowercase(Locale.US) }
            CatalogueSort.RECENT -> filtered.reversed()
            CatalogueSort.PROVIDER -> filtered
        }
        val fromIndex = (safePage * safeLimit).coerceAtMost(sorted.size)
        val toIndex = (fromIndex + safeLimit).coerceAtMost(sorted.size)
        val usedCats = items.asSequence().filter { it.kind == kind }.map { it.categoryId }.toSet()
        return CataloguePage(
            categories = categories.filter { it.id in usedCats },
            items = sorted.subList(fromIndex, toIndex),
            page = safePage,
            limit = safeLimit,
            total = sorted.size,
            revision = 1
        )
    }

    private fun parseExtInf(line: String): PendingEntry {
        val commaIndex = findFirstUnquotedComma(line)
        val header = if (commaIndex >= 0) line.substring(0, commaIndex) else line
        val title = if (commaIndex >= 0) line.substring(commaIndex + 1).trim() else ""
        val attrs = mutableMapOf<String, String>()
        attributeRegex.findAll(header).forEach { match ->
            val key = match.groupValues[1].lowercase(Locale.US)
            val value = match.groupValues[2]
                .ifEmpty { match.groupValues[3] }
                .ifEmpty { match.groupValues[4] }
                .trim()
            attrs[key] = value
        }
        return PendingEntry(
            tvgId = attrs["tvg-id"].orEmpty(),
            tvgName = attrs["tvg-name"].orEmpty(),
            tvgLogo = attrs["tvg-logo"].orEmpty(),
            groupTitle = attrs["group-title"].orEmpty(),
            displayTitle = title
        )
    }

    private fun findFirstUnquotedComma(line: String): Int {
        var inDouble = false
        var inSingle = false
        for (i in line.indices) {
            when (line[i]) {
                '"' -> if (!inSingle) inDouble = !inDouble
                '\'' -> if (!inDouble) inSingle = !inSingle
                ',' -> if (!inDouble && !inSingle) return i
            }
        }
        return -1
    }

    private fun extractExtension(url: String): String {
        val clean = url.substringBefore('?').substringBefore('#')
        val lastSegment = clean.substringAfterLast('/')
        val dot = lastSegment.lastIndexOf('.')
        if (dot <= 0 || dot == lastSegment.lastIndex) return ""
        return lastSegment.substring(dot + 1).lowercase(Locale.US)
    }

    private fun chooseItemId(
        tvgId: String,
        sourceId: String,
        url: String,
        seenIds: MutableSet<String>
    ): String {
        if (tvgId.isNotBlank() && seenIds.add(tvgId)) return tvgId
        val fallback = sha256Hex("$sourceId:$url").take(12)
        if (seenIds.add(fallback)) return fallback
        var suffix = 2
        while (!seenIds.add("$fallback-$suffix")) suffix++
        return "$fallback-$suffix"
    }
}
