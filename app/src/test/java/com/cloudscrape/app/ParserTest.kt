package com.cloudscrape.app

import com.cloudscrape.app.domain.*
import org.junit.Assert.*
import org.junit.Test

class ParserTest {
    private fun parse(name: String) = MediaFilenameParser.parse(name)
    @Test fun film() {
        val p = parse("【公众号：高清资源】流浪地球2.2023.4K.WEB-DL.HEVC.DDP5.1.MKV")
        assertEquals("流浪地球2", p.title)
        assertEquals(2023, p.year)
        assertEquals(listOf("2160p","WEB-DL","HEVC","DDP5.1","mkv"), listOf(p.resolution,p.source,p.videoCodec,p.audio,p.ext))
    }
    @Test fun numericFilm() { assertEquals("1917",parse("1917.2019.BluRay.REMUX.1080p.mkv").title) }
    @Test fun season() {
        val p = parse("The.Last.of.Us.S02E09.1080p.WEB-DL.x265-GROUP.mkv")
        assertEquals("The Last of Us",p.title)
        assertEquals(2,p.season); assertEquals(9,p.episode); assertEquals("x265",p.videoCodec)
    }
    @Test fun chinese() {
        val p = parse("庆余年 第二季 第三十六集 2160p.mp4")
        assertEquals("庆余年",p.title); assertEquals(2,p.season); assertEquals(36,p.episode)
    }
    @Test fun anime() {
        val p = parse("[ANi] 葬送的芙莉莲 - 07 [1080P][AV1].mkv")
        assertEquals("葬送的芙莉莲",p.title); assertEquals(7,p.episode); assertEquals(Kind.ANIME,p.kind)
    }
    @Test fun specials() {
        assertEquals(0,parse("Violet.Evergarden.OVA01.mkv").season)
        assertEquals(3,parse("三体.SP03.mkv").episode)
    }
    @Test fun episode() { assertEquals(8,parse("漫长的季节.EP08.mp4").episode) }
    @Test fun ranges() { assertFalse(parse("Lost.S03E01E02.合集.mkv").confident) }
    @Test fun inherited() {
        val p = MediaFilenameParser.parse("03.mkv","Dark Season 2")
        assertEquals("Dark",p.title); assertEquals(2,p.season); assertEquals(3,p.episode)
    }
    @Test fun associations() {
        val list = listOf("A.mkv","A.Extended.mp4","A.Extended.zh-Hans.ass","A.nfo","A2.srt","A.sup","A.ssa")
            .mapIndexed { i,v -> CloudFile(i.toString(),"p",v) } + CloudFile("b","q","A.srt")
        val linked = MediaFilenameParser.associate(list)
        assertEquals(listOf(".nfo",".sup",".ssa"),linked["0"]?.map { it.suffix })
        assertEquals(".zh-Hans.ass",linked["1"]?.single()?.suffix)
        assertTrue(MediaFilenameParser.associate(list+CloudFile("a","p","A.avi"))["0"] == null)
    }

    @Test fun bilingualReleaseNeedsReview() {
        val p=parse("【下载资源】星际穿越.Interstellar.2014.BluRay.REMUX.2160p.HEVC.TrueHD.7.1.mkv")
        assertEquals("星际穿越",p.title)
        assertEquals("REMUX",p.source)
        assertFalse(p.confident)
    }
    @Test fun alternateSeasonFormat() {
        val p=parse("Gravity.Falls.2x13.720p.HDTV.x264.mkv")
        assertEquals("Gravity Falls",p.title)
        assertEquals(2,p.season); assertEquals(13,p.episode)
    }
    @Test fun animeBrackets() {
        val p=parse("[字幕组] [迷宫饭] [12] [1080p] [HEVC].mkv")
        assertEquals("迷宫饭",p.title); assertEquals(12,p.episode)
    }
}
