package com.cloudscrape.app.data

import com.cloudscrape.app.domain.CloudFile
import com.cloudscrape.app.domain.CloudStorageProvider
import com.cloudscrape.app.domain.DriveItemComparator
import com.cloudscrape.app.domain.SortOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.TreeSet

/** AliPan and OpenList use RFC 3339. Some bridges return seconds or milliseconds. */
internal fun driveTime(value: String): Long? {
    if (value.isBlank()) return null
    val numeric = value.toLongOrNull()
    val millis = if (numeric != null) {
        if (numeric in 1..9_999_999_999L) numeric * 1000L else numeric
    } else try {
        OffsetDateTime.parse(value).toInstant().toEpochMilli()
    } catch (_: DateTimeParseException) {
        null
    } catch (_: ArithmeticException) {
        null
    }
    return millis?.takeIf { it > 0 }
}

internal suspend fun List<CloudFile>.orderedBy(option: SortOption) =
    withContext(Dispatchers.Default) { sortedWith(DriveItemComparator(option)) }

/**
 * Merge all pages in one ordered index. The UI never receives independently sorted chunks.
 * On a deep return publish only the complete listing, preserving the saved scroll anchor.
 */
internal fun CloudStorageProvider.orderedListings(
    parent: String, option: SortOption, atomic: Boolean
): Flow<List<CloudFile>> = flow {
    val sorted = TreeSet(DriveItemComparator(option))
    val byId = HashMap<String, CloudFile>()
    var published = false
    browsePages(parent, option).collect { page ->
        for (item in page) {
            byId.put(item.id, item)?.let { sorted.remove(it) }
            sorted.add(item)
        }
        if (!atomic) {
            emit(sorted.toList())
            published = true
        }
    }
    if (!published) emit(sorted.toList())
}.flowOn(Dispatchers.Default).buffer(0)
