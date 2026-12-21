package com.cloudscrape.app

import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.*
import com.cloudscrape.app.ui.State
import com.cloudscrape.app.ui.applySpec
import com.cloudscrape.app.ui.choices
import com.cloudscrape.app.ui.scanGroups
import com.cloudscrape.app.work.TaskSpec
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Test

class TaskAndSearchTest {
    private val root = CloudFile("root","","/",true)
    private val tv = CloudFile("tv","root","Series",true)
    private val other = CloudFile("other","root","Other",true)
    private val movie = Show(13,"远岸","Far",2025,false)
    private fun video(id: String, parent: String="tv") = CloudFile(id,parent,"File-$id.mkv",size=2048)
    private fun plan(i: Int) = Plan(Source(video("$i"),Parsed("远岸","mkv"),emptyList(),listOf(root,tv)),
        movie,null,Match.EXACT,"Far.$i.mkv")
    private val folder = FolderPlan(tv,"远岸 (2025)",1,setOf("1","2"))
    private val state = State(profile=Profile("drive","name"),account="account",rules=Rules(renameFolders=true),
        keys=Keys("DO_NOT_SERIALIZE"),plans=listOf(plan(1),plan(2),plan(3).copy(target="")),folders=listOf(folder))

    @Test fun invertSelectAndClearIncludesOnlyReadyItems() {
        val choices=state.choices(state.plans,state.folders)
        assertEquals(3,choices.count)
        val initial=state.copy(checked=setOf("1"))
        val inverse=choices.apply(initial,true)
        assertEquals(setOf("2"),inverse.checked)
        assertEquals(setOf("tv"),inverse.folderChecks)
        val all=choices.apply(inverse,false)
        assertEquals(3,choices.selected(all))
        val none=choices.apply(all,false)
        assertEquals(0,choices.selected(none))
        assertTrue(runCatching { none.applySpec() }.isFailure)
        val hidden=state.choices(listOf(plan(1)),emptyList()).apply(all,false)
        assertEquals(setOf("2"),hidden.checked)
        assertEquals(setOf("tv"),hidden.folderChecks)
    }

    @Test fun taskSnapshotExcludesHiddenSecretsAndUnselectedFiles() {
        val request=state.copy(checked=setOf("1"),folderChecks=setOf("tv")).applySpec()
        val text=codec.encodeToString(request)
        assertFalse(text.contains("DO_NOT_SERIALIZE"))
        assertFalse(text.contains("File-2.mkv"))
        assertEquals(setOf("1"),request.folders.single().sources)
        val loaded=codec.decodeFromString<TaskSpec>(text)
        assertEquals(request,loaded)
        assertEquals(listOf("1"),loaded.files.map { it.id })
        val foldersOnly=state.copy(rules=state.rules.copy(renameFiles=false),checked=setOf("2"),folderChecks=setOf("tv"))
        assertEquals(0,foldersOnly.applySpec().files.size)
        assertEquals(1,foldersOnly.choices(foldersOnly.plans,foldersOnly.folders).count)
    }

    @Test fun largeSnapshotKeepsLinksAndEpisodeGroup() {
        val plans=(1..180).map { i ->
            val p=plan(i)
            p.copy(src=p.src.copy(links=listOf(Link(CloudFile("sub$i","tv","$i.zh.srt"),".zh.srt"))),
                group=Group("g","Edition"))
        }
        val request=state.copy(plans=plans,checked=plans.map { it.id }.toSet()).applySpec()
        val encoded=codec.encodeToString(request)
        assertTrue(encoded.length>10240)
        assertEquals(request,codec.decodeFromString<TaskSpec>(encoded))
    }

    @Test fun searchGroupsByParentAndDoesNotRescanChildren() {
        val a=SearchHit(video("1"),listOf(root,tv))
        val b=SearchHit(video("2","other"),listOf(root,other))
        val grouped=listOf(a,b,a).scanGroups()
        assertEquals(listOf("tv","other"),grouped.map { it.parents.last().id })
        val selected=listOf(a,b,SearchHit(tv,listOf(root))).scanGroups()
        assertEquals(setOf("2","tv"),selected.flatMap { it.items }.map { it.id }.toSet())
    }

    @Test fun recursiveSearchIsCancellableAndScoped() = runBlocking {
        var reads=0
        val backend = object : CloudStorageProvider by DemoDrive() {
            override fun pages(parent: String) = flow {
                reads++
                if (parent=="root") {
                    emit(listOf(tv,other))
                    emit(listOf(video("direct","root")))
                } else emit(listOf(video("item-"+parent,parent),video("item-"+parent,parent)))
            }
        }
        val repo=DriveSearchRepository(backend)
        assertEquals(1,repo.find("FILE",listOf(root),true).toList().flatten().size)
        assertEquals(1,reads)
        val all=repo.find("file",listOf(root),false).toList().flatten()
        assertEquals(listOf("/","/Series","/Other"),all.map { it.path })
        val cancel = CompletableDeferred<Unit>()
        val slow=object: CloudStorageProvider by backend {
            override fun pages(parent:String) = flow<List<CloudFile>> {
                try { emit(listOf(video("1"))); awaitCancellation() } finally { cancel.complete(Unit) }
            }
        }
        DriveSearchRepository(slow).find("File",listOf(root),false).first()
        withTimeout(1500L) { cancel.await() }
    }

    private fun MockWebServer.reply(data: String,code: Int=200) =
        enqueue(MockResponse().setResponseCode(code).setBody(data))

    private suspend fun MockWebServer.client(): AliyunDriveClient {
        reply("""{"default_drive_id":"drive"}""")
        reply("{}")
        val client=AliyunDriveClient(Account("a","app","","r","access",Long.MAX_VALUE),
            {},api=service(url("/").toString()))
        client.profile()
        repeat(2) { takeRequest() }
        return client
    }

    @Test fun aliSearchPagesIncludeEscapedLiteralPathAndReuseParentMetadata() = runBlocking {
        MockWebServer().use { server ->
            val client=server.client()
            server.reply("""{"items":[{"file_id":"1","name":"Film","parent_file_id":"series"}],"next_marker":"part2"}""")
            server.reply("""{"file_id":"series","name":"Library","type":"folder","parent_file_id":"root"}""")
            server.reply("""{"items":[{"file_id":"1","name":"Film","parent_file_id":"series"},{"file_id":"2","name":"Film2","type":"folder","parent_file_id":"series"}]}""")
            val key="a\" or type=\\"
            val hits=DriveSearchRepository(client).find(key,listOf(root),false).toList().flatten()
            assertEquals(listOf("1","2"),hits.map { it.file.id })
            assertEquals("/Library",hits.last().path)
            val requests=List(3) { server.takeRequest() }
            assertEquals("/adrive/v1.0/openFile/search",requests.first().path)
            assertEquals("Bearer access",requests.last().getHeader("Authorization"))
            val payload=codec.parseToJsonElement(requests.last().body.readUtf8()).jsonObject
            assertEquals("part2",payload.str("marker"))
            assertEquals("drive",payload.str("drive_id"))
            assertEquals("name match "+JsonPrimitive(key),payload.str("query"))
        }
    }

    @Test fun aliScopeMarkerAndExpiration() = runBlocking {
        MockWebServer().use { server ->
            val client=server.client()
            repeat(2) { server.reply("""{"items":[],"next_marker":"stuck"}""") }
            assertTrue(runCatching { client.searchFiles("test","parent").toList() }.isFailure)
            val payload=codec.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            assertEquals("parent_file_id = \"parent\" and name match \"test\"",payload.str("query"))
            server.reply("{}",401)
            server.reply("{}",400)
            assertTrue(runCatching { client.searchFiles("test").toList() }.exceptionOrNull() is ExpiredGrant)
        }
    }
}
