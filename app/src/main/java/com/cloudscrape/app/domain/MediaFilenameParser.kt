package com.cloudscrape.app.domain

import java.text.Normalizer

object MediaFilenameParser {
    private fun rx(s: String) = Regex(s, RegexOption.IGNORE_CASE)
    private val season = rx("""(?<![a-z])S(?:eason[ ._-]*)?(\d{1,2})(?!\d)|第([零一二两三四五六七八九十百〇\d]+)[季部]|(?<!\d)(\d{1,2})x(?=\d{2}\b)""")
    private val ep = rx("""(?<![a-z])E(?:P(?:ISODE)?)?[ ._-]*0*(\d{1,4})(?!\d)|第([零一二两三四五六七八九十百〇\d]+)[集话話回]|(?<=\d)x(\d{2})\b""")
    private val special = rx("""(?<![a-z])(?:OVA|OAD|SP(?:ECIAL)?|番外篇?|特别篇|特別篇|花絮)(?![a-z])[ ._-]*(\d{1,3})?(?!\d)""")
    private val res = rx("""(?<!\d)(2160p?|1080[pi]?|720p?|4320p|4K|8K)(?!\d)""")
    private val origin = rx("""WEB[ ._-]?(?:DL|RIP)|BLU[ ._-]?RAY|REMUX|BDRIP|HDTV|DVDRIP""")
    private val video = rx("""[xh][ ._-]?26[45]|HEVC|AV1|AVC""")
    private val sound = rx("""(?:TRUEHD|DTS(?:-HD)?|EAC3|AC3|AAC|FLAC|DDP?|ATMOS)(?:[ ._-]?[257]\.[01])?\b""")
    private val year = rx("""(?<!\d)(?:19\d\d|20\d\d)(?!\d)""")
    private val number = rx("""(?:^|[\[【(]|[ ._-]+)(\d{1,3})(?:v\d|END)?(?=[\]】) ._-]|$)""")
    private val ads = rx("""(?:www\.|https?://)[a-z0-9.-]+\.(?:com|cn|net|org|tv|cc)|[\[【(][^\]】)]*(?:字幕组|字幕社|公众号|下载|关注|交流群|资源|影视|www\.|@|ANi\b|DMG\b|SubsPlease|发布组)[^\]】)]*[\]】)]""")
    private val junk = rx("""(?:全\d+集|全集|合集|完结|双语字幕|国粤双语|简繁|简中|中字|杜比视界|HDR10\+?|\b(?:HDR|DV|DoVi|HLG|10bit|UHD|BD|CHS|CHT)\b)""")
    private val dvTag = rx("""杜比视界|Dolby[ ._-]?Vision|\b(?:DoVi|DV)\b""")
    private val hdrTag = rx("""HDR10\+|HDR10|\bHDR\b|\bHLG\b""")

    // 预编译所有高频解析正则，避免列表滚动与批量扫描期间重复构造 Pattern 对象。
    private val cleanSeparators = Regex("""[\[\]【】()（）._]+""")
    private val cleanWhitespace = Regex("""\s+""")
    private val leadingGroupTag = rx("""^\[[A-Za-z0-9&_-]+]\s*(?=\S)""")
    private val bilingualTitle = rx("""^([\u4e00-\u9fff][\u4e00-\u9fff\d ·-]*?)\s+[A-Za-z]{2,}.*$""")
    private val ovaOadTag = rx("OVA|OAD")
    private val animeHintTag = rx("""字幕组|动漫|番剧|[\[【](?:ANi|DMG|SubsPlease)|第.+[话話]""")
    private val multiEpisodeTag = rx("""(?:E\d+[-+~]?E\d+|(?:EP?|\[)\d+\s*[-~]\s*\d+|合集|全集|全\d+集)""")
    private val codecDelimiter = Regex("[ ._-]")
    private val mixedCjkLatin = rx("""[\u4e00-\u9fff].*[a-z]{3}""")

    private fun source(s: String): String {
        val tokens = origin.findAll(s).map { it.value.uppercase().filter(Char::isLetter) }.toList()
        if ("REMUX" in tokens) return "REMUX"
        return when (val v = tokens.firstOrNull()) {
            "WEBDL" -> "WEB-DL"
            "WEBRIP" -> "WEBRip"
            "BLURAY" -> "BluRay"
            else -> v.orEmpty()
        }
    }

    private fun hdr(s: String): String {
        val dv = dvTag.containsMatchIn(s)
        val hdrMatch = hdrTag.find(s)?.value?.uppercase()
        return when {
            dv && hdrMatch != null -> "DV.$hdrMatch"
            dv -> "DV"
            hdrMatch != null -> hdrMatch
            else -> ""
        }
    }

    private fun chinese(s: String): Int? {
        s.toIntOrNull()?.let { return it }
        var n = 0
        var d = 0
        for (c in s.replace('两','二').replace('〇','零')) {
            when (c) {
                '百','十' -> { n += d.coerceAtLeast(1) * if (c == '百') 100 else 10; d = 0 }
                else -> d = d * 10 + "零一二三四五六七八九".indexOf(c)
            }
        }
        return (n + d).takeIf { s.isNotEmpty() }
    }

    private fun MatchResult.num() = groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.let(::chinese)
    private fun clean(s: String) = s.replace(cleanSeparators, " ")
        .replace(cleanWhitespace, " ").trim(' ', '-', '+', '~', '·')

    fun parse(name: String, parent: String = ""): Parsed {
        val raw = Normalizer.normalize(name.substringBeforeLast('.'), Normalizer.Form.NFKC)
        val s = raw.replace(ads, " ").trim()
        val y = year.findAll(s).firstOrNull { clean(s.take(it.range.first)).isNotEmpty() }
        val sea = season.find(s)
        val part = ep.find(s)
        val sp = special.find(s)
        val bracket = number.findAll(s).firstOrNull {
            val v = it.groupValues[1]
            (it.value.first().isDigit() || it.value.first() in "[【(" || it.value.contains("-") ||
                v.startsWith('0') || sea != null || season.containsMatchIn(parent)) &&
                !it.value.contains("720") && (v.length > 1 || it.value.contains("-") || sea != null)
        }.takeIf { part == null && sp == null }
        val e = part?.num() ?: sp?.num() ?: bracket?.num() ?: if (sp != null) 1 else null
        val r = res.find(s)
        val videoMatch = video.find(s)
        val soundMatch = sound.find(s)
        val titleEnd = listOfNotNull(y, sea, part, sp, bracket, r, origin.find(s), videoMatch,
            soundMatch, junk.find(s)).minOfOrNull { it.range.first } ?: s.length
        val fragment = s.take(titleEnd).trim()
        val preferred = fragment.replace(leadingGroupTag, "")
        var title = clean(preferred)
        // Prefer the leading CJK title over a duplicate Latin release title.
        val bilingual = bilingualTitle.matchEntire(title)
        if (bilingual != null) title = bilingual.groupValues[1]
        val fromPath = title.isBlank()
        if (fromPath) title = clean(parent.replace(season, "").replace(year, "").replace(junk, ""))
        val tv = sea != null || e != null
        val anime = sp?.value?.contains(ovaOadTag) == true ||
            raw.contains(animeHintTag) ||
            (bracket != null && s.contains('['))
        val seasonNo = when {
            sp != null -> 0
            !tv -> null
            else -> sea?.num() ?: season.find(parent)?.num() ?: 1
        }
        val multiple = multiEpisodeTag.containsMatchIn(s)
        return Parsed(title, name.substringAfterLast('.', "").lowercase(),
            y?.value?.toIntOrNull() ?: if (fromPath) year.find(parent)?.value?.toIntOrNull() else null,
            seasonNo, e, when (val v = r?.value?.lowercase()) {
                null -> ""
                "4k","2160" -> "2160p"
                "8k" -> "4320p"
                "720","1080" -> v + "p"
                else -> v
            }, source(s), videoMatch?.value?.replace(codecDelimiter, "")?.uppercase()?.replace('X','x').orEmpty(),
            soundMatch?.value?.uppercase().orEmpty(),
            if (anime) Kind.ANIME else if (tv) Kind.TV else Kind.MOVIE,
            title.isNotBlank() && bilingual == null && !multiple && (!tv || e != null) && (!fromPath || parent.isNotEmpty()) &&
                (sp == null || sp.num() != null || part != null) && !title.contains(mixedCjkLatin),
            hdr(s))
    }

    // A longer exact stem always wins. Equal stems are ambiguous and are left untouched.
    fun associate(files: List<CloudFile>): Map<String, List<Link>> {
        val videos = files.filter { it.video }.groupBy { it.parent to it.stem.lowercase() }
        val result = mutableMapOf<String, MutableList<Link>>()
        for (f in files) {
            if (!f.sidecar) continue
            val base = f.stem
            val end = (base.indices.filter { base[it] in " .-_([【" } + base.length).asReversed()
            for (i in end) {
                val matches = videos[f.parent to base.take(i).lowercase()] ?: continue
                if (matches.size == 1) result.getOrPut(matches.first().id) { mutableListOf() }
                    .add(Link(f, f.name.drop(i)))
                break
            }
        }
        return result
    }
}
