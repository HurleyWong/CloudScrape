package com.cloudscrape.app.domain

/**
 * Filmix-style scraping & naming presets tailored for downstream players and media servers.
 */
enum class PlayerStrategy(val id: String, val displayName: String) {
    INFUSE("infuse", "Infuse"),
    VIDHUB("vidhub", "VidHub"),
    EMBY("emby", "Emby / Jellyfin"),
    PLEX("plex", "Plex"),
    KODI("kodi", "Kodi");

    fun apply(base: Rules): Rules = when (this) {
        INFUSE -> base.copy(
            movie = "{title}.{year}.{resolution}.{hdr}.{videoCodec}.{ext}",
            series = "{title}.S{season:02d}E{episode:02d}.{resolution}.{source}.{ext}",
            special = "{title}.S00E{episode:02d}.{episodeTitle}.{ext}",
            movieFolder = "{title} ({year})",
            seriesFolder = "{title} ({year})",
            seasonFolder = "Season {season:02d}",
            archive = true, sync = true, nfo = true, tvshowNfo = true,
            poster = true, fanart = true, folderCover = true,
            playerPreset = id
        )
        VIDHUB -> base.copy(
            movie = "{title}.{year}.{resolution}.{videoCodec}.{ext}",
            series = "{title}.S{season:02d}E{episode:02d}.{resolution}.{source}.{ext}",
            special = "{title}.S00E{episode:02d}.{episodeTitle}.{ext}",
            movieFolder = "{title} ({year})",
            seriesFolder = "{title} ({year})",
            seasonFolder = "Season {season:02d}",
            archive = false, sync = true, nfo = true, tvshowNfo = false,
            poster = true, fanart = false, folderCover = false,
            playerPreset = id
        )
        EMBY -> base.copy(
            movie = "{title}.{year}.{resolution}.{hdr}.{videoCodec}.{ext}",
            series = "{title}.S{season:02d}E{episode:02d}.{episodeTitle}.{ext}",
            special = "{title}.S00E{episode:02d}.{episodeTitle}.{ext}",
            movieFolder = "{title} ({year}) [tmdbid={tmdbId}]",
            seriesFolder = "{title} ({year}) [tmdbid={tmdbId}]",
            seasonFolder = "Season {season:02d}",
            archive = true, sync = true, nfo = true, tvshowNfo = true,
            poster = true, fanart = true, folderCover = false,
            playerPreset = id
        )
        PLEX -> base.copy(
            movie = "{title} ({year}) {resolution}.{ext}",
            series = "{title} - S{season:02d}E{episode:02d} - {episodeTitle}.{ext}",
            special = "{title} - S00E{episode:02d} - {episodeTitle}.{ext}",
            movieFolder = "{title} ({year})",
            seriesFolder = "{title} ({year})",
            seasonFolder = "Season {season:02d}",
            archive = true, sync = true, nfo = false, tvshowNfo = false,
            poster = false, fanart = false, folderCover = false,
            playerPreset = id
        )
        KODI -> base.copy(
            movie = "{title} ({year}).{resolution}.{ext}",
            series = "{title}.S{season:02d}E{episode:02d}.{episodeTitle}.{ext}",
            special = "{title}.S00E{episode:02d}.{episodeTitle}.{ext}",
            movieFolder = "{title} ({year})",
            seriesFolder = "{title} ({year})",
            seasonFolder = "Season {season:02d}",
            archive = true, sync = true, nfo = true, tvshowNfo = true,
            poster = true, fanart = true, folderCover = true,
            playerPreset = id
        )
    }

    companion object {
        fun from(id: String): PlayerStrategy? = entries.firstOrNull { it.id == id }
    }
}

object ScraperPreview {
    fun treeLines(rules: Rules, tv: Boolean): List<String> {
        val show = if (tv) Show(70523, "暗黑", "Dark", 2017, true, backdrop = "/b.jpg", poster = "/p.jpg")
        else Show(157336, "星际穿越", "Interstellar", 2014, false, backdrop = "/b.jpg", poster = "/p.jpg")
        val ep = if (tv) Episode(1, 2, "谎言") else null
        val parsed = Parsed(show.title, "mkv", show.year, ep?.season, ep?.number, "2160p", "WEB-DL", "HEVC", "DDP5.1", hdr = "DV")
        val videoName = runCatching { Naming.name(rules, parsed, show, ep) }.getOrDefault("—")
        val stem = videoName.substringBeforeLast('.')
        val dirs = Naming.folders(rules, show, ep, show.year)
        val out = mutableListOf<String>()
        var indent = ""
        if (dirs.isNotEmpty()) {
            out += "${dirs.first()}/"
            indent = "  "
            if (tv && rules.tvshowNfo) out += "${indent}├─ tvshow.nfo"
            if (tv && rules.folderCover) out += "${indent}├─ folder.jpg"
            if (tv && rules.fanart) out += "${indent}├─ fanart.jpg"
            if (dirs.size > 1) {
                out += "${indent}└─ ${dirs[1]}/"
                indent = "      "
            }
        }
        val leafFiles = buildList {
            add(videoName)
            if (rules.sync) add("$stem.zh.srt")
            if (rules.nfo) add("$stem.nfo")
            if (rules.poster) add("$stem-poster.jpg")
            if (!tv || dirs.size <= 1) {
                if (rules.fanart) add("fanart.jpg")
                if (rules.folderCover) add("folder.jpg")
            }
            if (tv && dirs.isEmpty() && rules.tvshowNfo) add("tvshow.nfo")
        }
        leafFiles.forEachIndexed { idx, file ->
            val branch = if (idx == leafFiles.lastIndex) "└─ " else "├─ "
            out += "$indent$branch$file"
        }
        return out
    }
}
