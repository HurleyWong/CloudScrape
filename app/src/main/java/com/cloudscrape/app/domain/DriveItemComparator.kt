package com.cloudscrape.app.domain

import androidx.compose.runtime.Immutable
import java.text.CollationKey
import java.text.Collator
import java.util.Locale

enum class SortField { NAME, CREATED_AT, UPDATED_AT, SIZE, TYPE }
enum class SortDirection { ASC, DESC }

@Immutable
data class SortOption(
    val sortField: SortField = SortField.NAME,
    val sortDirection: SortDirection = SortDirection.ASC,
    val foldersFirst: Boolean = true
) {
    fun select(field: SortField): SortOption = when {
        field != sortField -> copy(sortField = field)
        sortDirection == SortDirection.ASC -> copy(sortDirection = SortDirection.DESC)
        else -> copy(sortDirection = SortDirection.ASC)
    }
}

/**
 * One instance per sort or directory load. Never share the mutable Collator or the
 * token cache between concurrent jobs. No conversion of numeric runs to Long.
 */
class DriveItemComparator(private val option: SortOption = SortOption()) : Comparator<CloudFile> {
    private val chinese = Collator.getInstance(Locale.CHINA).apply { strength = Collator.SECONDARY }
    private val tokenCache = HashMap<String, List<Part>>()
    private val typeCache = HashMap<String, FileType>()

    private sealed interface Part {
        class Text(val key: CollationKey) : Part
        class Number(val digits: String, val width: Int) : Part
    }

    private fun parts(name: String) = tokenCache.getOrPut(name) {
        runs.findAll(name).map { match ->
            val run = match.value
            if (run.first() in '0'..'9') Part.Number(run.trimStart('0'), run.length)
            else Part.Text(chinese.getCollationKey(run.lowercase(Locale.ROOT)))
        }.toList()
    }

    private fun natural(left: String, right: String): Int {
        if (left == right) return 0
        val a = parts(left)
        val b = parts(right)
        var padding = 0
        for (index in 0 until minOf(a.size, b.size)) {
            val x = a[index]
            val y = b[index]
            val difference = when {
                x is Part.Number && y is Part.Number -> {
                    if (padding == 0) padding = x.width.compareTo(y.width)
                    val magnitude = x.digits.length.compareTo(y.digits.length)
                    if (magnitude != 0) magnitude else x.digits.compareTo(y.digits)
                }
                x is Part.Text && y is Part.Text -> x.key.compareTo(y.key)
                x is Part.Number -> -1
                else -> 1
            }
            if (difference != 0) return difference
        }
        return if (a.size != b.size) a.size.compareTo(b.size) else padding
    }

    private data class FileType(val category: Int, val extension: String)

    private fun type(file: CloudFile): FileType {
        if (file.folder) return folderType
        val ext = file.ext
        return typeCache.getOrPut(ext) {
            val group = when {
                file.video -> 1
                ext == "nfo" -> 3
                file.sidecar || ext in moreSubtitles -> 2
                ext in images -> 4
                ext in audio -> 5
                else -> 6
            }
            FileType(group, ext)
        }
    }

    private fun byType(a: CloudFile, b: CloudFile): Int {
        val left = type(a)
        val right = type(b)
        val group = left.category.compareTo(right.category)
        return if (group != 0) group else left.extension.compareTo(right.extension)
    }

    // Reverse only the selected key. Unknown dates stay last and ties stay easy to scan.
    private fun byTime(a: Long?, b: Long?): Int = when {
        a == null && b == null -> 0
        a == null -> 1
        b == null -> -1
        option.sortDirection == SortDirection.ASC -> a.compareTo(b)
        else -> b.compareTo(a)
    }

    override fun compare(a: CloudFile, b: CloudFile): Int {
        if (a === b) return 0
        if (option.foldersFirst && a.folder != b.folder) return if (a.folder) -1 else 1
        val ascending = option.sortDirection == SortDirection.ASC
        val left = if (ascending) a else b
        val right = if (ascending) b else a
        val key = when (option.sortField) {
            SortField.NAME -> natural(left.name, right.name)
            SortField.CREATED_AT -> byTime(a.createdAt, b.createdAt)
            SortField.UPDATED_AT -> byTime(a.updatedAt, b.updatedAt)
            SortField.SIZE -> left.size.coerceAtLeast(0L).compareTo(right.size.coerceAtLeast(0L))
            SortField.TYPE -> byType(left, right)
        }
        if (key != 0) return key
        if (option.sortField != SortField.NAME) {
            val byName = natural(a.name, b.name)
            if (byName != 0) return byName
        }
        // Deterministic even when the provider changes page order between refreshes.
        return a.id.compareTo(b.id)
    }

    private companion object {
        val runs = Regex("[0-9]+|[^0-9]+")
        val folderType = FileType(0, "")
        val moreSubtitles = setOf("vtt", "sub", "idx", "smi")
        val images = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "avif", "heic")
        val audio = setOf("aac", "flac", "wav", "mp3", "m4a", "ogg", "opus", "dts")
    }
}
