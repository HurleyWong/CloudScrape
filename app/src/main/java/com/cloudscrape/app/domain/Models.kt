package com.cloudscrape.app.domain

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

private val VIDEO_EXTENSIONS = hashSetOf(
    "mkv", "mp4", "avi", "mov", "wmv", "ts", "m2ts", "iso", "flv", "rmvb", "webm", "m4v", "mpg", "mpeg"
)
private val SIDECAR_EXTENSIONS = hashSetOf("srt", "ass", "ssa", "sup", "nfo")

@Immutable
@Serializable
data class CloudFile(val id: String, val parent: String, val name: String, val folder: Boolean = false, val size: Long = 0,
    val createdAt: Long? = null,
    val updatedAt: Long? = null
) {
    // The list and metadata endpoints need not supply identical optional timestamps.
    fun sameSourceAs(other: CloudFile) = id == other.id && parent == other.parent &&
        name == other.name && folder == other.folder && size == other.size

    val ext get() = name.substringAfterLast('.', "").lowercase()
    val stem get() = name.substringBeforeLast('.')
    val video get() = !folder && ext in VIDEO_EXTENSIONS
    val sidecar get() = !folder && ext in SIDECAR_EXTENSIONS
}

@Immutable
@Serializable
data class Profile(val drive: String, val name: String, val avatar: String = "", val used: Long = 0, val total: Long = 0)

enum class Kind { MOVIE, TV, ANIME }
enum class Match { EXACT, REVIEW, MISSING }
enum class Conflict { SKIP, SUFFIX, IGNORE }

@Immutable
@Serializable
data class Parsed(
    val title: String, val ext: String, val year: Int? = null, val season: Int? = null,
    val episode: Int? = null, val resolution: String = "", val source: String = "",
    val videoCodec: String = "", val audio: String = "", val kind: Kind = Kind.MOVIE,
    val confident: Boolean = true, val hdr: String = ""
)

@Immutable
@Serializable
data class Show(val id: Int, val title: String, val original: String, val year: Int?,
    val tv: Boolean, val poster: String = "", val anime: Boolean = false, val overview: String = "",
    val backdrop: String = "", val rating: Double = 0.0, val genres: List<String> = emptyList(),
    val tagline: String = "", val releaseDate: String = "")

@Immutable
@Serializable
data class Episode(val season: Int, val number: Int, val title: String,
    val overview: String = "", val airDate: String = "", val still: String = "", val rating: Double = 0.0)

@Immutable
@Serializable
data class Group(val id: String, val name: String)

@Immutable
@Serializable
data class Link(val file: CloudFile, val suffix: String)

@Immutable
@Serializable
data class Source(val file: CloudFile, val parsed: Parsed, val links: List<Link> = emptyList(),
    val lineage: List<CloudFile> = emptyList(), val partial: Boolean = false)

@Immutable
@Serializable
data class Plan(val src: Source, val show: Show?, val episode: Episode?, val match: Match,
    val target: String = "", val folders: List<String> = emptyList(), val note: String = "",
    val group: Group? = null) {
    val id get() = src.file.id
    val ready get() = target.isNotBlank() && show != null
    val kind get() = when {
        show?.anime == true -> Kind.ANIME
        show?.tv == true -> Kind.TV
        show != null -> Kind.MOVIE
        else -> src.parsed.kind
    }
}

@Immutable
@Serializable
data class Rules(
    val movie: String = "{title}.{year}.{resolution}.{videoCodec}.{ext}",
    val series: String = "{title}.S{season:02d}E{episode:02d}.{resolution}.{source}.{ext}",
    val special: String = "{title}.S00E{episode:02d}.{episodeTitle}.{ext}",
    val archive: Boolean = false, val strict: Boolean = true, val sync: Boolean = true,
    val language: String = "zh-CN", val conflict: Conflict = Conflict.SKIP, val interval: Int = 400,
    val nfo: Boolean = false, val poster: Boolean = false, val aiAuto: Boolean = false,
    val renameFiles: Boolean = true, val renameFolders: Boolean = false, val renameSeasons: Boolean = false,
    val movieFolder: String = "{title} ({year})", val seriesFolder: String = "{title} ({year})",
    val seasonFolder: String = "Season {season:02d}",
    val fanart: Boolean = false, val folderCover: Boolean = false, val tvshowNfo: Boolean = false,
    val playerPreset: String = "vidhub"
)
