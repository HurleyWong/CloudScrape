package com.cloudscrape.app

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.*
import com.cloudscrape.app.ui.DirectoryMemory
import com.cloudscrape.app.ui.ScrollPosition
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DriveSortTest {
    @get:Rule val temp = TemporaryFolder()
    private val byName = SortOption()
    private fun item(name: String, folder: Boolean = false, size: Long = 0) =
        CloudFile(name, "root", name, folder, size)
    private fun List<CloudFile>.names(option: SortOption = byName) =
        sortedWith(DriveItemComparator(option)).map { it.name }

    @Test fun episodesMixedCaseChineseAndPinyin() {
        val input = listOf("s02E1.mkv", "S01E10.mkv", "s01e2.mkv", "S01E01.mkv").map { item(it) }
        assertEquals(listOf("S01E01.mkv","s01e2.mkv","S01E10.mkv","s02E1.mkv"), input.names())
        val chinese = listOf("重庆","上海","北京","安徽","第10集","第2集").map { item(it) }
        // Compare unambiguous pinyin examples across ICU and desktop JDK locale data.
        assertEquals(listOf("安徽","北京","第2集","第10集","上海"), chinese.drop(1).names())
        val mixed = listOf("远岸.S2E10","远岸.s02E2","远岸.S10E1","远岸.S2E01").map { item(it) }
        assertEquals(listOf("远岸.S2E01","远岸.s02E2","远岸.S2E10","远岸.S10E1"), mixed.names())
        assertEquals(input.names().reversed(), input.names(byName.select(SortField.NAME)))
    }

    @Test fun hugeNumbersPaddingAndStableTies() {
        val huge = "9".repeat(90)
        val examples = listOf("A1"+huge,"A"+huge,"A02","A0","A2","A00").map { item(it) }
        assertEquals(listOf("A0","A00","A2","A02","A"+huge,"A1"+huge),examples.names())
        val x = item("Film.2").copy(id="1")
        val y = item("FILM.2").copy(id="2")
        assertEquals(listOf(x,y),listOf(y,x).sortedWith(DriveItemComparator()))
    }

    @Test fun foldersArePinnedEvenDescendingAndMixedWhenDisabled() {
        val source = listOf(item("z",true),item("a",size=Long.MAX_VALUE),item("b",true,-1),item("c",size=1))
        val size = SortOption(SortField.SIZE,SortDirection.DESC)
        assertEquals(listOf("b","z","a","c"),source.names(size))
        assertEquals(listOf("a","c","b","z"),source.names(size.copy(foldersFirst=false)))
        assertEquals(listOf("a","b","c","z"),source.names(byName.copy(foldersFirst=false)))
        assertEquals(listOf("z","b","c","a"),source.names(byName.select(SortField.NAME)))
    }

    @Test fun groupByExtensionThenOrderEpisodesNaturally() {
        val input = listOf("a.nfo","a.SRT","a.ASS","a.mp4","s10.MKV","s2.mkv","z.jpg").map { item(it) } + item("folder.avi",true)
        val type = SortOption(SortField.TYPE)
        assertEquals(listOf("folder.avi","s2.mkv","s10.MKV","a.mp4","a.ASS","a.SRT","a.nfo","z.jpg"),input.names(type))
        assertEquals(listOf("z.jpg","a.nfo","a.SRT","a.ASS","a.mp4","s2.mkv","s10.MKV","folder.avi"),
            input.names(type.select(SortField.TYPE).copy(foldersFirst=false)))
    }

    @Test fun independentTimesAndMissingValuesStayLast() {
        val early = item("甲").copy(createdAt=100, updatedAt=200)
        val late = item("乙").copy(createdAt=200, updatedAt=100)
        val input = listOf(item("A"),late,early)
        val created = SortOption(SortField.CREATED_AT)
        assertEquals(listOf("甲","乙","A"),input.names(created))
        assertEquals(listOf("乙","甲","A"),input.names(created.select(SortField.CREATED_AT)))
        assertEquals(listOf("乙","甲","A"),input.names(SortOption(SortField.UPDATED_AT)))
        assertEquals(listOf("甲","乙","A"),input.names(SortOption(SortField.UPDATED_AT,SortDirection.DESC)))
        assertEquals(driveTime("2025-02-01T08:00:00.234+08:00"),driveTime("2025-02-01T00:00:00.234Z"))
        assertEquals(driveTime("1700000000"),driveTime("1700000000000"))
        assertNull(driveTime("0001-01-01T00:00:00Z"))
        assertNull(driveTime("unavailable"))
        assertTrue(early.sameSourceAs(early.copy(updatedAt=null)))
        assertFalse(early.sameSourceAs(early.copy(size=1)))
        assertFalse(early.sameSourceAs(early.copy(parent="other")))
    }

    @Test fun optionTapNeverMutatesOtherSettings() {
        val previous = SortOption(SortField.SIZE, SortDirection.DESC,false)
        assertEquals(previous.copy(sortDirection=SortDirection.ASC),previous.select(SortField.SIZE))
        assertEquals(previous.copy(sortField=SortField.NAME),previous.select(SortField.NAME))
    }

    @Test fun verifyEveryPageAndMapping() = runBlocking {
        MockWebServer().use { server ->
            fun reply(text: String) = server.enqueue(MockResponse().setBody(text))
            reply("""{"default_drive_id":"d"}""")
            reply("{}")
            val client = AliyunDriveClient(Account("a","id","secret","r","token",Long.MAX_VALUE),
                {}, api=service(server.url("/").toString()))
            client.profile()
            repeat(2) { server.takeRequest() }
            val fields = mapOf(SortField.NAME to "name", SortField.SIZE to "size",
                SortField.CREATED_AT to "created_at", SortField.UPDATED_AT to "updated_at", SortField.TYPE to "name")
            for ((field, wire) in fields) {
                reply("""{"items":[{"file_id":"a","name":"S01E2.mkv","size":1,"created_at":"2024-01-01T00:00:00Z","updated_at":"2024-02-01T00:00:00Z"}],"next_marker":"next"}""")
                reply("""{"items":[{"file_id":"b","name":"S01E10.mkv","size":5,"created_at":"2025-01-01T00:00:00Z","updated_at":"2025-02-01T00:00:00Z"}]}""")
                val order = SortOption(field, SortDirection.DESC, false)
                val pages = client.orderedListings("root",order,false).toList()
                assertEquals(1,pages.first().size)
                val expect = if (field == SortField.TYPE) listOf("a","b") else listOf("b","a")
                assertEquals(expect,pages.last().map { it.id })
                assertEquals(driveTime("2024-02-01T00:00:00Z"),pages.first().single().updatedAt)
                for (marker in listOf("", "next")) {
                    val body = codec.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
                    assertEquals(wire,body.str("order_by"))
                    assertEquals("DESC",body.str("order_direction"))
                    assertEquals(marker,body.str("marker"))
                }
            }
        }
    }

    @Test fun sortAllPagesOnceOnReturnAndDeduplicateIds() = runBlocking {
        val provider = object : CloudStorageProvider by DemoDrive() {
            override fun browsePages(parent: String, sort: SortOption) = flow {
                (1..350).reversed().map { item("第"+it+"集") }.chunked(100).forEach { emit(it) }
                emit(listOf(item("第2集",size=20)))
            }
        }
        val merged = provider.orderedListings("root",byName,true).single()
        assertEquals(350,merged.size)
        assertEquals(20L,merged[1].size)
        assertEquals("第110集", merged[109].name)
        val progress = provider.orderedListings("root",byName,false).toList()
        assertEquals(listOf(100,200,300,350,350),progress.map { it.size })
        assertEquals(merged,progress.last())
    }

    @Test fun partiallyVisibleBreadcrumbDoesNotJumpToPinnedSortBar() {
        val breadcrumb = ScrollPosition(1,42,3)
        val toolbar = ScrollPosition(2,10,3)
        val files = listOf(item("S02E10.mkv"))
        assertEquals(breadcrumb,breadcrumb.resolve(files,3))
        assertEquals(toolbar,toolbar.resolve(files,3))
        assertEquals(0,breadcrumb.resolve(files,2).firstVisibleItemIndex)
        assertEquals(1,toolbar.resolve(files,2).firstVisibleItemIndex)
        assertEquals(42,breadcrumb.resolve(files,2).firstVisibleItemScrollOffset)
    }

    @Test fun sortingInChildKeepsParentAnchorAndInvalidatesOnlyChild() = runBlocking {
        val memory = DirectoryMemory()
        memory.activate("account","drive")
        val old = memory.generation
        val items = (1..200).map { item("S01E"+it) }
        memory.completed("parent",items,byName)
        val anchor = ScrollPosition(112,51,3,"S01E110")
        memory.save("parent",false,old,anchor)
        memory.save("parent",true,old,anchor.copy(firstVisibleItemScrollOffset=27))
        memory.save("child",false,old,anchor)
        val descending = byName.select(SortField.NAME)
        memory.reordered("child",emptyList(),descending)
        memory.save("child",false,old,anchor)
        assertNull(memory.position("child",false))
        assertSame(items,memory.listing("parent",byName))
        val resorted = memory.listing("parent",descending)!!
        val restored = memory.position("parent",false)!!.resolve(resorted,3)
        assertEquals("S01E110",resorted[restored.firstVisibleItemIndex-3].name)
        assertEquals(51,restored.firstVisibleItemScrollOffset)
        assertEquals(27,memory.position("parent",true)!!.resolve(resorted,2).firstVisibleItemScrollOffset)
    }

    @Test fun dataStoreSurvivesCloseAndUnknownFields() = runBlocking {
        val file = temp.root.resolve("sort.preferences_pb")
        val saved = SortOption(SortField.TYPE,SortDirection.DESC,false)
        repeat(2) { round ->
            val job = SupervisorJob()
            try {
                val store = PreferenceDataStoreFactory.create(scope=CoroutineScope(job+Dispatchers.IO)) { file }
                val prefs = SortPreferences(store)
                if (round == 0) {
                    assertEquals(SortOption(),prefs.read())
                    prefs.save(saved)
                } else {
                    assertEquals(saved,prefs.read())
                    store.edit { it[stringPreferencesKey("sortField")] = "future_sort" }
                    assertEquals(saved.copy(sortField=SortField.NAME),prefs.read())
                }
            } finally { job.cancelAndJoin() }
        }
    }
}
