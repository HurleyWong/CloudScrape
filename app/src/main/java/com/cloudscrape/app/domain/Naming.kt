package com.cloudscrape.app.domain

object Naming {
    private val variable = Regex("""\{(\w+)(:02d)?\}""")
    private val illegal = Regex("""[\\/:*?"<>|\p{Cc}]""")
    private val fields = setOf("title","originalTitle","year","resolution","hdr","source","videoCodec","audio",
        "ext","season","episode","episodeTitle","tmdbId")
    fun clean(s: String) = s.replace(illegal," ")
        .replace(Regex("""\(\s*\)|（\s*）|\[\s*]"""),"")
        .replace(Regex("""\s+""")," ")
        .replace(Regex("""\s*\.+\s*"""),".").trim(' ','.')
    fun valid(t: String): Boolean {
        val literals = t.replace(variable,"")
        return t.startsWith("{title}") && t.endsWith(".{ext}") &&
            !literals.contains('{') && !literals.contains('}') && variable.findAll(t).all {
                it.groupValues[1] in fields && (it.groupValues[2].isEmpty() || it.groupValues[1] in listOf("season","episode"))
            }
    }
    fun name(r: Rules, p: Parsed, show: Show, ep: Episode?, duplicate: Boolean = false): String {
        val template = when {
            !show.tv -> r.movie
            ep?.season == 0 -> r.special
            else -> r.series
        }
        require(valid(template) && (!show.tv || ep != null)) { "Invalid template or episode" }
        val values = mapOf("title" to show.title, "originalTitle" to show.original, "year" to (show.year ?: p.year),
            "resolution" to p.resolution, "hdr" to p.hdr, "source" to p.source, "videoCodec" to p.videoCodec,
            "audio" to p.audio, "season" to ep?.season, "episode" to ep?.number, "episodeTitle" to ep?.title,
            "tmdbId" to show.id.takeIf { it > 0 }, "ext" to p.ext)
        val forced = if (duplicate && !show.tv) {
            require(values["year"] != null) { "Missing year" }
            if ("{year}" !in template) template.replace("{title}","{title}.{year}") else template
        } else template
        val result = clean(variable.replace(forced) {
            val v = values[it.groupValues[1]]?.toString().orEmpty()
            if (v.isNotBlank() && it.groupValues[2].isNotEmpty()) v.padStart(2,'0') else v
        })
        require(clean(show.title).isNotBlank() && result.toByteArray().size <= 255 && result.endsWith("."+p.ext)) { "Invalid filename" }
        return result
    }
    fun folders(r: Rules, show: Show, ep: Episode?, year: Int? = show.year): List<String> = buildList {
        if (r.archive) {
            val showTemplate = if (show.tv) r.seriesFolder else r.movieFolder
            val top = if (FolderPlanner.valid(showTemplate)) FolderPlanner.render(showTemplate, show, year)
            else clean(show.title) + (year?.let { " ($it)" } ?: "")
            add(top)
            if (ep != null) {
                val seasonDir = if (FolderPlanner.valid(r.seasonFolder, true))
                    FolderPlanner.render(r.seasonFolder, show, year, ep.season)
                else "Season " + ep.season.toString().padStart(2, '0')
                add(seasonDir)
            }
        }
    }
    fun sample(r: Rules, type: Int): String {
        val show = Show(157336,"星际穿越","Interstellar",2014,type != 0)
        val ep = if (type == 0) null else Episode(if (type == 1) 1 else 0,2,"幕后")
        return runCatching { name(r,Parsed("","mkv", resolution = "2160p",source = "WEB-DL",videoCodec = "HEVC",audio = "DDP5.1",hdr = "DV"),show,ep) }
            .getOrDefault("—")
    }
}
