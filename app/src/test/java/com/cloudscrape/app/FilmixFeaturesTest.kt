package com.cloudscrape.app

import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.*
import com.cloudscrape.app.update.parseRelease
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class FilmixFeaturesTest {
    @Test fun parseHdrAndDolbyVisionTags() {
        val dv = MediaFilenameParser.parse("Dune.Part.Two.2024.2160p.WEB-DL.DV.HDR10+.HEVC.DDP5.1.mkv")
        assertEquals("DV.HDR10+", dv.hdr)
        assertEquals("2160p", dv.resolution)
        assertEquals("HEVC", dv.videoCodec)

        val cnDv = MediaFilenameParser.parse("流浪地球2.2023.4K.杜比视界.HEVC.mkv")
        assertEquals("DV", cnDv.hdr)

        val hdr10 = MediaFilenameParser.parse("Interstellar.2014.2160p.BluRay.HDR10.x265.mkv")
        assertEquals("HDR10", hdr10.hdr)
    }

    @Test fun namingSupportsHdrAndTmdbIdAndPresets() {
        val show = Show(157336, "星际穿越", "Interstellar", 2014, false, poster = "/p.jpg", backdrop = "/b.jpg", rating = 8.4)
        val parsed = Parsed("星际穿越", "mkv", 2014, resolution = "2160p", videoCodec = "HEVC", hdr = "DV")
        val infuse = PlayerStrategy.INFUSE.apply(Rules())
        assertTrue(infuse.nfo && infuse.poster && infuse.fanart && infuse.folderCover && infuse.tvshowNfo && infuse.archive)
        assertEquals("星际穿越.2014.2160p.DV.HEVC.mkv", Naming.name(infuse, parsed, show, null))

        val emby = PlayerStrategy.EMBY.apply(Rules())
        assertEquals(listOf("星际穿越 (2014) [tmdbid=157336]"), Naming.folders(emby, show, null))
        assertTrue(FolderPlanner.valid(emby.movieFolder))
        assertTrue(FolderPlanner.valid(emby.seriesFolder))
        assertTrue(FolderPlanner.valid(emby.seasonFolder, season = true))

        PlayerStrategy.entries.forEach { strategy ->
            val applied = strategy.apply(Rules())
            assertTrue(Naming.valid(applied.movie))
            assertTrue(Naming.valid(applied.series))
            assertTrue(Naming.valid(applied.special))
            assertTrue(ScraperPreview.treeLines(applied, false).isNotEmpty())
            assertTrue(ScraperPreview.treeLines(applied, true).isNotEmpty())
        }
    }

    @Test fun richMetadataAndDeduplicatedFolderAssets() = runBlocking {
        val uploads = mutableListOf<Pair<String, String>>()
        val payloads = mutableMapOf<String, String>()
        val baseDrive = DemoDrive()
        val recordingDrive = object : CloudStorageProvider by baseDrive {
            override suspend fun upload(parent: String, name: String, bytes: ByteArray): String {
                uploads += parent to name
                payloads[name] = bytes.decodeToString()
                return baseDrive.upload(parent, name, bytes)
            }
        }
        val richShow = Show(
            70523, "暗黑", "Dark", 2017, true,
            poster = "/poster.jpg", backdrop = "/backdrop.jpg",
            overview = "A missing child sets four families on a frantic hunt.",
            rating = 8.4, genres = listOf("悬疑", "科幻"), tagline = "Everything is connected",
            releaseDate = "2017-12-01"
        )
        val catalog = object : Catalog by DemoCatalog() {
            override suspend fun backdrop(show: Show) = "BACKDROP".toByteArray()
        }
        val dao = object : LibraryDao {
            val rows = mutableMapOf<Long, ChangeEntity>()
            override suspend fun save(scan: ScanEntity) {}
            override suspend fun saveAll(scans: List<ScanEntity>) {}
            override suspend fun cached(drive: String, id: String): ScanEntity? = null
            override suspend fun cachedBatch(drive: String, ids: List<String>): List<ScanEntity> = emptyList()
            override suspend fun prune(before: Long) {}
            override suspend fun save(rules: RuleEntity) {}
            override suspend fun rules(): RuleEntity? = null
            override suspend fun save(favorite: FavoriteEntity) {}
            override suspend fun forget(favorite: FavoriteEntity) {}
            override suspend fun favorites(drive: String) = emptyList<FavoriteEntity>()
            override suspend fun save(batch: BatchEntity) {}
            override fun batches() = kotlinx.coroutines.flow.flowOf(emptyList<BatchEntity>())
            override suspend fun entries(id: String) = rows.values.filter { it.batch == id }
            override suspend fun record(change: ChangeEntity): Long {
                val n = rows.size.toLong() + 1
                rows[n] = change.copy(key = n)
                return n
            }
            override suspend fun update(change: ChangeEntity) { rows[change.key] = change }
        }
        val f3 = baseDrive.get("f3")
        val f4 = baseDrive.get("f4")
        val rules = PlayerStrategy.INFUSE.apply(Rules())
        val ep1 = Episode(2, 1, "Beginnings", overview = "Ep 1 plot", airDate = "2019-06-21", rating = 8.5)
        val ep2 = Episode(2, 2, "Dark Matter", overview = "Ep 2 plot", airDate = "2019-06-21", rating = 8.7)
        val p1 = Plan(Source(f3, MediaFilenameParser.parse(f3.name)), richShow, ep1, Match.EXACT,
            Naming.name(rules, MediaFilenameParser.parse(f3.name), richShow, ep1), Naming.folders(rules, richShow, ep1))
        val p2 = Plan(Source(f4, MediaFilenameParser.parse(f4.name)), richShow, ep2, Match.EXACT,
            Naming.name(rules, MediaFilenameParser.parse(f4.name), richShow, ep2), Naming.folders(rules, richShow, ep2))

        val batch = BatchRunner(dao, recordingDrive, catalog, "demo") {}.execute("root", "/", listOf(p1, p2), rules)
        assertEquals("DONE", batch.status)
        // Folder-level assets should only be uploaded ONCE for the 2 episodes
        assertEquals(1, uploads.count { it.second == "tvshow.nfo" })
        assertEquals(1, uploads.count { it.second == "fanart.jpg" })
        assertEquals(1, uploads.count { it.second == "folder.jpg" })
        val tvshowXml = payloads.getValue("tvshow.nfo")
        assertTrue(tvshowXml.contains("<tvshow>"))
        assertTrue(tvshowXml.contains("<originaltitle>Dark</originaltitle>"))
        assertTrue(tvshowXml.contains("<rating>8.4</rating>"))
        assertTrue(tvshowXml.contains("<genre>悬疑</genre>"))
        assertTrue(tvshowXml.contains("<tmdbid>70523</tmdbid>"))
        assertEquals("BACKDROP", payloads.getValue("fanart.jpg"))
    }

    @Test fun webDavPropfindMkcolMoveAndUpload() = runBlocking {
        MockWebServer().use { server ->
            val xmlList = """<?xml version="1.0" encoding="utf-8"?>
<d:multistatus xmlns:d="DAV:">
  <d:response>
    <d:href>/dav/</d:href>
    <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
  </d:response>
  <d:response>
    <d:href>/dav/%E7%94%B5%E5%BD%B1/</d:href>
    <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
  </d:response>
  <d:response>
    <d:href>/dav/Dune.2021.mkv</d:href>
    <d:propstat><d:prop><d:resourcetype/><d:getcontentlength>4096</d:getcontentlength><d:getlastmodified>Sun, 27 Dec 2026 09:00:00 GMT</d:getlastmodified></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
  </d:response>
</d:multistatus>"""
            val nodesMap = mutableMapOf<String, DocumentNode>()
            val dao = object : DocumentDao {
                override suspend fun find(drive: String, id: String) = nodesMap[id]
                override suspend fun known(drive: String, raw: List<String>) = nodesMap.values.filter { it.document in raw }
                override suspend fun remap(node: DocumentNode) { nodesMap[node.id] = node }
                override suspend fun upsert(items: List<DocumentNode>) { items.forEach { nodesMap[it.id] = it } }
                override suspend fun rewrite(drive: String, old: String, prefix: String) {}
                override suspend fun evict(drive: String, id: String, path: String) { nodesMap.remove(id) }
            }
            val baseUrl = server.url("/dav").toString()
            val account = Account("dav-test", baseUrl, "alice", refresh = "secret", nickname = "Home NAS", driveType = "webdav")
            val drive = WebDavDrive(account, dao, { 150 }, allowInsecure = true)

            // profile + list
            server.enqueue(MockResponse().setResponseCode(207).setBody(xmlList))
            server.enqueue(MockResponse().setResponseCode(207).setBody(xmlList))
            val profile = drive.profile()
            assertEquals("Home NAS", profile.name)
            val items = drive.pages("root").toList().flatten()
            assertEquals(2, items.size)
            assertTrue(items.any { it.name == "电影" && it.folder })
            val video = items.first { it.name == "Dune.2021.mkv" }
            assertEquals(4096L, video.size)
            assertNotNull(video.updatedAt)

            // rename (PROPFIND source + MOVE)
            server.enqueue(MockResponse().setResponseCode(207).setBody(xmlList))
            server.enqueue(MockResponse().setResponseCode(201))
            drive.rename(video.id, "沙丘.2021.mkv")
            val reqs = List(4) { server.takeRequest() }
            assertEquals("PROPFIND", reqs[0].method)
            assertTrue(reqs[0].getHeader("Authorization")!!.startsWith("Basic "))
            assertEquals("MOVE", reqs[3].method)
            assertEquals("F", reqs[3].getHeader("Overwrite"))
            assertTrue(reqs[3].getHeader("Destination")!!.endsWith("/dav/%E6%B2%99%E4%B8%98.2021.mkv"))

            // checkWebDav validation
            server.enqueue(MockResponse().setResponseCode(207).setBody(xmlList))
            assertEquals(WebDavCheck.OK, checkWebDav(baseUrl, "alice", "secret", allowInsecure = true))
            server.enqueue(MockResponse().setResponseCode(401))
            assertEquals(WebDavCheck.UNAUTHORIZED, checkWebDav(baseUrl, "alice", "wrong", allowInsecure = true))
            assertEquals(WebDavCheck.INVALID_URL, checkWebDav("http://insecure.example.com/dav", "a", "b", allowInsecure = false))
        }
    }

    @Test fun aiCheckAndReleaseNotesParsing() = runBlocking {
        MockWebServer().use { server ->
            val url = server.url("/v1/").toString()
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}"""))
            assertEquals(AiCheck.OK, checkAi(Keys(endpoint = "https://api.openai.com/v1/", ai = "sk-test", model = "gpt-4o-mini")) {
                service(url)
            })
            server.enqueue(MockResponse().setResponseCode(401))
            assertEquals(AiCheck.INVALID, checkAi(Keys(endpoint = "https://api.openai.com/v1/", ai = "sk-bad", model = "gpt-4o-mini")) {
                service(url)
            })
            assertEquals(AiCheck.FORMAT, checkAi(Keys(endpoint = "http://insecure/v1", ai = "sk", model = "m")))
        }

        val hash = "bef57ec7f53a6d40beb640a780a639c83bc29ac8a9816f1fc6c5c6dcd93c4721"
        val json = """{"tag_name":"v1.8.0","draft":false,"prerelease":false,"body":"- Filmix style upgrade\n- WebDAV support",
            "assets":[{"name":"CloudScrape-1.8.0-release.apk","size":1024,"state":"uploaded","digest":"sha256:$hash"}]}"""
        val parsed = parseRelease(json)
        assertEquals("1.8.0", parsed.version)
        assertTrue(parsed.notes.contains("Filmix style upgrade"))
    }
}
