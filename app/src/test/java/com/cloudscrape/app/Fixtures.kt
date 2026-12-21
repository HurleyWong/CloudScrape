package com.cloudscrape.app.data

import com.cloudscrape.app.domain.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import java.util.UUID

class DemoDrive(saved: String = "", private val save: (String) -> Unit = {}) : CloudStorageProvider {
    private val files = (if (saved.isBlank()) listOf(
        CloudFile("movies","root","电影 · Movies",true),CloudFile("series","root","剧集 · TV",true),
        CloudFile("anime","root","动漫 · Anime",true),
        CloudFile("f1","movies","Interstellar.2014.4K.BluRay.x265.mkv",size = 13_541_829_313),
        CloudFile("sub","movies","Interstellar.2014.4K.BluRay.x265.zh-Hans.srt"),
        CloudFile("f2","movies","【高清资源】沙丘.2021.2160p.WEB-DL.HEVC.mp4",size = 7_812_222_211),
        CloudFile("f3","series","Dark.S02E01.1080p.WEB-DL.mkv",size = 3_123_202_181),
        CloudFile("f4","series","Dark.S02E02.1080p.WEB-DL.mkv",size = 3_234_234_123),
        CloudFile("f5","series","Dark.S02E99.mkv"),CloudFile("f6","anime","[ANi] 葬送的芙莉莲 - 07 [1080P].mkv"),
        CloudFile("f7","root","The.Martian.2015.1080p.WEB-DL.x264.mp4",size = 3_812_234_123),
        CloudFile("f8","root","未命名.2024.mkv",size = 1_024_125_123)
    ) else codec.decodeFromString<List<CloudFile>>(saved)).associateBy { it.id }.toMutableMap()
    override suspend fun profile() = Profile("demo","CloudScrape",used=385L shl 30,total=1024L shl 30)
    override fun pages(parent: String) = flow { emit(files.values.filter { it.parent == parent }) }
    override suspend fun get(id: String) = files.getValue(id)
    private suspend fun change(f: CloudFile): String {
        delay(120)
        files[f.id] = f
        save(codec.encodeToString(files.values.toList()))
        return f.id
    }
    override suspend fun createFolder(parent: String, name: String) = change(CloudFile(UUID.randomUUID().toString(),parent,name,true))
    override suspend fun move(id: String, parent: String, ignore: Boolean) { change(get(id).copy(parent=parent)) }
    override suspend fun rename(id: String, name: String, ignore: Boolean) { change(get(id).copy(name=name)) }
    override suspend fun upload(parent: String, name: String, bytes: ByteArray) =
        change(CloudFile(UUID.randomUUID().toString(),parent,name,size=bytes.size.toLong()))
}

class DemoCatalog : Catalog {
    private val list = listOf(Show(157336,"星际穿越","Interstellar",2014,false),Show(438631,"沙丘","Dune",2021,false),
        Show(70523,"暗黑","Dark",2017,true),Show(209867,"葬送的芙莉莲","Frieren",2023,true,anime=true),
        Show(286217,"火星救援","The Martian",2015,false))
    override suspend fun search(query: String, tv: Boolean, year: Int?) = list.filter {
        it.tv == tv && (it.title.contains(query,true) || it.original.contains(query,true)) && (year == null || year == it.year)
    }
    override suspend fun details(id: Int, tv: Boolean) = list.first { it.id == id && it.tv == tv }
    override suspend fun groups(id: Int) = listOf(Group("demo","DVD · 01–08"))
    override suspend fun episode(id: Int, season: Int, number: Int, group: String?) =
        if (number in 1..8) Episode(season,if (group == null) number else 9-number,"Episode $number") else null
    override suspend fun poster(show: Show) = "DEMO".toByteArray()
}
