package com.cloudscrape.app.ui

import com.cloudscrape.app.data.orderedBy
import com.cloudscrape.app.domain.CloudFile
import com.cloudscrape.app.domain.SortOption

internal data class ScrollPosition(
    val firstVisibleItemIndex: Int,
    val firstVisibleItemScrollOffset: Int,
    val headers: Int,
    val anchor: String? = null
) {
    /** Top rows are account (narrow only), path, then sorting. Keep partially visible headers too. */
    fun resolve(files: List<CloudFile>, headerCount: Int): ScrollPosition {
        val relative = firstVisibleItemIndex - headers
        val found = anchor?.let { id ->
            if (files.getOrNull(relative)?.id == id) relative else files.indexOfFirst { it.id == id }
        } ?: -1
        val desired = when {
            relative < 0 -> if (firstVisibleItemIndex == 0) 0 else (headerCount + relative).coerceAtLeast(0)
            found >= 0 -> headerCount + found
            else -> headerCount + relative
        }
        val index = desired.coerceIn(0, (headerCount + files.size - 1).coerceAtLeast(0))
        val offset = if (index == desired) firstVisibleItemScrollOffset.coerceAtLeast(0) else 0
        return ScrollPosition(index, offset, headerCount, files.getOrNull(index - headerCount)?.id)
    }
}

/** Main-thread only. Large listings are disposable, scroll bookmarks are not. */
internal class DirectoryMemory(private val maxListings: Int = 24) {
    private var owner: Pair<String, String>? = null
    private val positions = mutableMapOf<Pair<String, Boolean>, ScrollPosition>()
    private data class Snapshot(val files: List<CloudFile>, val sort: SortOption)
    private val listings = LinkedHashMap<String, Snapshot>(16, 0.75f, true)
    var generation = 0L
        private set

    fun activate(account: String, drive: String) {
        val next = account to drive
        if (owner != next) {
            owner = next
            generation++
            listings.clear()
            positions.clear()
        }
    }

    fun save(id: String, grid: Boolean, ticket: Long, position: ScrollPosition) {
        if (ticket == generation) positions[id to grid] = position
    }

    fun position(id: String, grid: Boolean) = positions[id to grid]
    fun listing(id: String) = listings[id]?.files

    // A child may have changed the global preference. Preserve the parent's viewport
    // and resolve its anchor by file id in the new order instead of showing stale data.
    suspend fun listing(id: String, sort: SortOption): List<CloudFile>? {
        val cached = listings[id] ?: return null
        if (cached.sort == sort) return cached.files
        return cached.files.orderedBy(sort).also { completed(id, it, sort) }
    }

    fun completed(id: String, files: List<CloudFile>, sort: SortOption = SortOption()) {
        listings[id] = Snapshot(files, sort)
        while (listings.size > maxListings) listings.remove(listings.keys.first())
    }

    fun invalidateListings() = listings.clear()

    fun reordered(id: String, files: List<CloudFile>, sort: SortOption) {
        // Only the directory where the gesture occurred should start at the top.
        refresh(id)
        completed(id, files, sort)
    }

    fun refresh(id: String) {
        generation++ // ignore a late onDispose from the old composition
        listings.remove(id)
        positions.remove(id to true)
        positions.remove(id to false)
    }
}
