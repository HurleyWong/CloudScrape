package com.cloudscrape.app

import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.*
import com.cloudscrape.app.ui.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Test

class UpgradeTest {
    @Test fun nameAndExtensionProtection() {
        listOf(""," ",".","..","file."," bad","a/b","a\\b","a*","a:","a?","b|","a\u0000","名".repeat(86)).forEach {
            assertFalse(it,SafeName.valid(it))
        }
        val file=CloudFile("id","p","Movie.zh-Hans.SRT")
        assertEquals(".SRT",SafeName.suffix(file))
        assertEquals("",SafeName.suffix(file.copy(folder=true)))
        assertEquals("",SafeName.suffix(file.copy(name=".hidden")))
        assertTrue(runCatching { SafeName.confirm(file,"Movie") }.isFailure)
        assertTrue(runCatching { SafeName.confirm(file,".SRT") }.isFailure)
        SafeName.confirm(file,"电影.zh.SRT")
    }

    @Test fun independentAccountState() {
        val local=Account("dir","","",treeUri="content://folder")
        val account=Account("ol-a","","",mountId=1)
        assertEquals(AccountState.Unlinked,AccountState.from(listOf(local),"dir"))
        assertTrue(AccountState.from(listOf(local,account),"dir") is AccountState.Linked)
        assertTrue(AccountState.from(listOf(account.copy(expired=true),local),"dir") is AccountState.TokenExpired)
        assertEquals(AccountState.Unlinked,AccountState.from(emptyList(),""))
    }

    @Test fun aliPanRenameAndTrashUseFileIdNeverDelete()=runBlocking {
        MockWebServer().use { server ->
            listOf("""{"default_drive_id":"d"}""","{}","{}","{}").forEach {
                server.enqueue(MockResponse().setBody(it))
            }
            val provider=AliyunDriveClient(Account("a","","",access="test",until=Long.MAX_VALUE),{},
                api=service(server.url("/").toString()))
            provider.profile()
            provider.rename("folder-1","Film (2026)")
            provider.trash("folder-1")
            assertTrue(runCatching { provider.trash("root") }.isFailure)
            val requests=List(4) { server.takeRequest() }
            assertEquals("/adrive/v1.0/openFile/update",requests[2].path)
            assertEquals("/adrive/v1.0/openFile/recyclebin/trash",requests[3].path)
            for (request in requests.takeLast(2)) {
                val body=codec.parseToJsonElement(request.body.readUtf8()).jsonObject
                assertEquals("d",body.str("drive_id"))
                assertEquals("folder-1",body.str("file_id"))
            }
            assertEquals(4,server.requestCount)
        }
    }

    @Test fun expiredGrantAndRateLimitAreDistinct()=runBlocking {
        val expired=AliyunDriveClient(Account("a","",""),{})
        assertTrue(runCatching { expired.profile() }.exceptionOrNull() is ExpiredGrant)
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After","180"))
            val drive=AliyunDriveClient(Account("a","","",access="a",until=Long.MAX_VALUE),{},
                api=service(server.url("/").toString()))
            val reason=runCatching { drive.profile() }.exceptionOrNull()!!.reason()
            assertTrue(reason.contains("Rate limited"))
        }
    }

    @Test fun refusePermanentRemovalAndVerifyFolderStamp()=runBlocking {
        val paths=mutableListOf<String>()
        var way="delete"
        var created="original"
        val features=object:OpenListApi {
            override suspend fun call(route:String,body:JsonObject,upload:Pair<String,ByteArray>?):JsonObject {
                paths+=route
                return when(route) {
                    "admin/storage/get?id=7" -> buildJsonObject {
                        put("driver","AliyundriveOpen"); put("mount_path","/ol-test"); put("remove_way",way)
                    }
                    "fs/list" -> buildJsonObject {
                        put("provider","AliyundriveOpen"); put("total",1)
                        putJsonArray("content") { addJsonObject {
                            put("name","season"); put("size",0); put("created",created); put("is_dir",true)
                        } }
                    }
                    "fs/remove" -> {
                        assertEquals("/ol-test",body.str("dir"))
                        assertEquals("season",body["names"]!!.jsonArray.single().jsonPrimitive.content)
                        buildJsonObject {}
                    }
                    else -> error("Unexpected route")
                }
            }
        }
        var evicted=false
        val nodes=object:DocumentDao {
            override suspend fun find(drive:String,id:String)=DocumentNode(drive,id,"root","/ol-test/season\ndir|original")
            override suspend fun known(drive:String,raw:List<String>)=emptyList<DocumentNode>()
            override suspend fun remap(node:DocumentNode) {}
            override suspend fun upsert(items:List<DocumentNode>) {}
            override suspend fun rewrite(drive:String,old:String,prefix:String) {}
            override suspend fun evict(drive:String,id:String,path:String) { evicted=true }
        }
        val drive=OpenListDrive(features,Account("ol-test","","",mountId=7),nodes) { 300 }
        assertTrue(runCatching { drive.trash("d") }.isFailure)
        way="trash"; created="replacement"
        assertTrue(runCatching { drive.trash("d") }.isFailure)
        assertFalse(evicted)
        assertFalse("fs/remove" in paths)
        created="original"
        drive.trash("d")
        assertEquals(1,paths.count { it=="fs/remove" })
        assertTrue(evicted)
    }

    @Test fun safeFolderTemplates() {
        assertTrue(FolderPlanner.valid("{title} ({year})"))
        assertFalse(FolderPlanner.valid("{title}/{year}"))
        assertFalse(FolderPlanner.valid("{title}.{ext}"))
        assertFalse(FolderPlanner.valid("{season:02d}"))
        assertTrue(FolderPlanner.valid("Season {season:02d}",true))
        val show=Show(1,"A:B","Original",null,true)
        assertEquals("A B",FolderPlanner.render("{title} ({year})",show,null))
        assertEquals("Season 00",FolderPlanner.render("Season {season:02d}",show,null,0))
    }
    @Test fun sharedSeasonAndSeriesAreDeduplicated() {
        val root=CloudFile("root","","/",true)
        val series=CloudFile("title","root","untitled",true)
        val season=CloudFile("season","title","S1",true)
        val plans=(1..8).map { i ->
            val src=Source(CloudFile("f$i","season","EP$i.mkv"),Parsed("Dark","mkv"),lineage=listOf(root,series,season))
            Plan(src,Show(1,"Dark","Dark",2017,true),Episode(1,i,""),Match.EXACT,"Dark.S01E0$i.mkv")
        }
        val rules=Rules(renameFolders=true,renameSeasons=true)
        val tasks=FolderPlanner.build(plans,rules)
        assertEquals(listOf("season","title"),tasks.map { it.file.id })
        assertEquals(listOf("Season 01","Dark (2017)"),tasks.map { it.target })
        assertTrue(tasks.all { it.sources.size==8 && it.ready })
        val folderOnly=State().rebuild(plans,rules.copy(renameFiles=false))
        assertTrue(folderOnly.chosenFiles.isEmpty())
        assertEquals(2,folderOnly.chosenFolders.size)
        assertEquals(1,FolderPlanner.build(plans,rules.copy(renameSeasons=false)).size)
        assertTrue(FolderPlanner.build(plans,Rules()).isEmpty())
        val mixed=plans.drop(1)+plans.first().copy(show=Show(2,"Lost","Lost",2004,true))
        assertTrue(FolderPlanner.build(mixed,rules).all { it.review && !it.ready })
    }

    @Test fun collidingFoldersUseStrictChronologicalSuffixes() {
        val root = CloudFile("root", "", "/", true)
        val show = Show(1, "Dark", "Dark", 2017, false)
        val rules = Rules(renameFolders = true)
        fun planFor(folder: CloudFile, fileId: String, fileTime: Long? = null): Plan {
            val video = CloudFile(fileId, folder.id, "Dark.2017.mkv", createdAt = fileTime, updatedAt = fileTime)
            val src = Source(video, Parsed("Dark", "mkv", 2017), lineage = listOf(root, folder))
            return Plan(src, show, null, Match.EXACT, "Dark.2017.mkv")
        }

        // 1. Out-of-order inputs still strictly assign -1 to earliest createdAt, -2 to second, -3 to latest.
        val late = CloudFile("d3", "root", "Dark.Remux", true, createdAt = 3000L, updatedAt = 3000L)
        val early = CloudFile("d1", "root", "Dark.1080p", true, createdAt = 1000L, updatedAt = 5000L)
        val mid = CloudFile("d2", "root", "Dark.4K", true, createdAt = 2000L, updatedAt = 2000L)
        val tasks = FolderPlanner.build(listOf(planFor(late, "f3"), planFor(early, "f1"), planFor(mid, "f2")), rules)
        assertEquals(listOf("d1", "d2", "d3"), tasks.map { it.file.id })
        assertEquals(listOf("Dark (2017)-1", "Dark (2017)-2", "Dark (2017)-3"), tasks.map { it.target })

        // 2. Fallback to updatedAt and earliest child file time when createdAt is null.
        val noCreatedLater = CloudFile("u2", "root", "CopyA", true, createdAt = null, updatedAt = 9000L)
        val noCreatedEarlier = CloudFile("u1", "root", "CopyB", true, createdAt = null, updatedAt = 4000L)
        val byUpdated = FolderPlanner.build(listOf(planFor(noCreatedLater, "fu2"), planFor(noCreatedEarlier, "fu1")), rules)
        assertEquals(listOf("u1", "u2"), byUpdated.map { it.file.id })
        assertEquals(listOf("Dark (2017)-1", "Dark (2017)-2"), byUpdated.map { it.target })

        val noFolderTimeLater = CloudFile("c2", "root", "FolderA", true)
        val noFolderTimeEarlier = CloudFile("c1", "root", "FolderB", true)
        val byChildTime = FolderPlanner.build(listOf(planFor(noFolderTimeLater, "fc2", 8000L), planFor(noFolderTimeEarlier, "fc1", 2000L)), rules)
        assertEquals(listOf("c1", "c2"), byChildTime.map { it.file.id })
        assertEquals(listOf("Dark (2017)-1", "Dark (2017)-2"), byChildTime.map { it.target })

        // 3. Existing folder already named "Dark (2017)" scanned with newer duplicate gets -1 and -2.
        val existingExact = CloudFile("e1", "root", "Dark (2017)", true, createdAt = 1000L)
        val newDup = CloudFile("e2", "root", "Dark.HDR", true, createdAt = 2000L)
        val withExact = FolderPlanner.build(listOf(planFor(newDup, "fe2"), planFor(existingExact, "fe1")), rules)
        assertEquals(listOf("e1", "e2"), withExact.map { it.file.id })
        assertEquals(listOf("Dark (2017)-1", "Dark (2017)-2"), withExact.map { it.target })

        // 4. Existing folder already named "Dark (2017)-1" stays unchanged while newer folder gets -2.
        val alreadyOne = CloudFile("a1", "root", "Dark (2017)-1", true, createdAt = 1000L)
        val secondDup = CloudFile("a2", "root", "Dark.4K", true, createdAt = 2000L)
        val keepOne = FolderPlanner.build(listOf(planFor(secondDup, "fa2"), planFor(alreadyOne, "fa1")), rules)
        assertEquals(listOf("a2"), keepOne.map { it.file.id })
        assertEquals(listOf("Dark (2017)-2"), keepOne.map { it.target })

        // 5. Unselected existing sibling series in same parent skips occupied indices cleanly.
        val unselected1 = CloudFile("s1", "root", "Dark (2017)-1", true, createdAt = 1000L)
        val unselected2 = CloudFile("s2", "root", "Dark (2017)-2", true, createdAt = 2000L)
        val thirdOnly = CloudFile("s3", "root", "Dark.DV", true, createdAt = 3000L)
        val nextSeries = FolderPlanner.build(listOf(planFor(thirdOnly, "fs3")), rules, listOf(unselected1, unselected2, thirdOnly))
        assertEquals(listOf("Dark (2017)-3"), nextSeries.map { it.target })

        // 6. Different parent folders do NOT receive conflict suffixes.
        val parentA = CloudFile("pA", "root", "A", true)
        val parentB = CloudFile("pB", "root", "B", true)
        val childA = CloudFile("x1", "pA", "OldA", true, createdAt = 1000L)
        val childB = CloudFile("x2", "pB", "OldB", true, createdAt = 2000L)
        val p1 = Plan(Source(CloudFile("fx1", "x1", "Dark.mkv"), Parsed("Dark", "mkv", 2017), lineage = listOf(root, parentA, childA)), show, null, Match.EXACT, "Dark.mkv")
        val p2 = Plan(Source(CloudFile("fx2", "x2", "Dark.mkv"), Parsed("Dark", "mkv", 2017), lineage = listOf(root, parentB, childB)), show, null, Match.EXACT, "Dark.mkv")
        val separateParents = FolderPlanner.build(listOf(p1, p2), rules)
        assertEquals(listOf("Dark (2017)", "Dark (2017)"), separateParents.map { it.target })
    }

    @Test fun cloudFileTimestampsSurviveJsonSerialization() {
        val original = CloudFile("id1", "root", "Folder", true, 0L, createdAt = 1700000000000L, updatedAt = 1700000500000L)
        val encoded = codec.encodeToString(original)
        assertEquals(original, codec.decodeFromString<CloudFile>(encoded))
        // Legacy JSON without timestamp fields still decodes cleanly with nulls.
        val legacy = codec.decodeFromString<CloudFile>("""{"id":"id1","parent":"root","name":"Folder","folder":true,"size":0}""")
        assertNull(legacy.createdAt)
        assertNull(legacy.updatedAt)
    }

    @Test fun noCredentialsInPortableHistoryAndBadInputRejected() {
        val row=ChangeEntity(batch="b",fileId="x",oldParent="root",newParent="root",
            oldName="A",newName="B",itemType="FOLDER",status="DONE")
        val file=HistoryFile("CloudScrape",1,"R","drive",1,
            listOf(SavedBatch(BatchEntity("b","drive",1,"/"),listOf(row))),emptyList(),emptyList())
        assertEquals(file,HistoryFile.parse(file.encode()))
        assertFalse(file.encode().decodeToString().contains("access_token"))
        assertTrue(runCatching { HistoryFile.parse("{}".toByteArray()) }.isFailure)
        assertTrue(runCatching { file.copy(version=2).encode() }.isFailure)
        assertTrue(runCatching { file.copy(batches=file.batches+file.batches).encode() }.isFailure)
        assertTrue(runCatching { file.copy(batches=listOf(file.batches.single().copy(items=listOf(row.copy(newName="../bad"))))).encode() }.isFailure)
    }
}
