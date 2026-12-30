package com.cloudscrape.app

import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.CloudFile
import com.cloudscrape.app.ui.DirectoryMemory
import com.cloudscrape.app.ui.ScrollPosition
import com.cloudscrape.app.ui.SettingsPage
import com.cloudscrape.app.ui.mergeKeysForPage
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.GeneralSecurityException

class ExperienceTest {
    @get:Rule val temp = TemporaryFolder()
    private val files = List(350) { CloudFile("item-$it", "root", "Movie $it.mkv") }
    private val mark = ScrollPosition(228, 41, 2, "item-226")

    @Test fun folderModeAndAccountIsolation() {
        val cache = DirectoryMemory()
        cache.activate("user", "disk")
        val ticket = cache.generation
        cache.save("root", false, ticket, mark)
        cache.save("root", true, ticket, mark.copy(firstVisibleItemScrollOffset=9))
        cache.save("child", false, ticket, mark)
        cache.completed("root", files)
        cache.activate("user", "disk")
        assertSame(files, cache.listing("root"))
        assertEquals(41, cache.position("root", false)?.firstVisibleItemScrollOffset)
        assertEquals(9, cache.position("root", true)?.firstVisibleItemScrollOffset)
        cache.refresh("root")
        cache.save("root", false, ticket, mark)
        assertNull(cache.position("root", true))
        assertNull(cache.position("root", false))
        assertNull(cache.listing("root"))
        assertEquals(mark,cache.position("child",false))
        cache.activate("second", "disk")
        assertNull(cache.position("child",false))
        cache.save("root",true,cache.generation,mark)
        cache.activate("second","other")
        assertNull(cache.position("root",true))
    }

    @Test fun anchorAndBounds() {
        assertEquals(mark, mark.resolve(files, 2))
        assertEquals(227, mark.resolve(files, 1).firstVisibleItemIndex)
        assertEquals(218, mark.resolve(files.drop(10), 2).firstVisibleItemIndex)
        assertEquals(3, mark.resolve(files.take(2), 2).firstVisibleItemIndex)
        assertEquals(0, mark.resolve(emptyList(), 1).firstVisibleItemScrollOffset)
        assertEquals(0, mark.resolve(emptyList(), 1).firstVisibleItemIndex)
    }

    @Test fun positionsOutlivePageInvalidation() {
        val cache = DirectoryMemory(1)
        cache.activate("user","disk")
        cache.save("root", false, cache.generation, mark)
        cache.completed("root", files)
        cache.completed("child", emptyList())
        assertNull(cache.listing("root"))
        assertEquals(emptyList<CloudFile>(),cache.listing("child"))
        cache.invalidateListings()
        assertNull(cache.listing("child"))
        assertEquals(mark,cache.position("root",false))
    }

    @Test fun connectionTestUsesExistingAuthModes() = runBlocking {
        MockWebServer().use { server ->
            val root = server.url("/3/").toString()
            for (key in listOf("abc123","eyJ.payload.sig")) {
                server.enqueue(MockResponse().setBody("""{"success":true,"status_code":1}"""))
                assertEquals(TmdbCheck.OK,checkTmdb(" $key\n") { tmdbService(it,root) })
                val request = server.takeRequest()
                assertEquals("/3/authentication",request.requestUrl?.encodedPath)
                val bearer = key.contains('.')
                assertEquals(if (bearer) "Bearer $key" else null,request.getHeader("Authorization"))
                assertEquals(if (bearer) null else key,request.requestUrl?.queryParameter("api_key"))
            }
        }
    }

    @Test fun connectionTestFailureAndEmptyInput() = runBlocking {
        MockWebServer().use { server ->
            val root = server.url("/3/").toString()
            for (bad in listOf("  ","Bearer bad","bad\ntoken")) {
                assertEquals(TmdbCheck.FORMAT,checkTmdb(bad) { tmdbService(it,root) })
            }
            assertEquals(0,server.requestCount)
            for ((code, expected) in listOf(401 to TmdbCheck.INVALID, 403 to TmdbCheck.INVALID,
                429 to TmdbCheck.RATE_LIMITED, 503 to TmdbCheck.UNAVAILABLE, 200 to TmdbCheck.INVALID)) {
                server.enqueue(MockResponse().setResponseCode(code).setBody("""{"success":false}"""))
                assertEquals(expected,checkTmdb("test") { tmdbService(it,root) })
            }
            assertEquals(TmdbCheck.NETWORK,checkTmdb("test") { throw java.net.SocketTimeoutException() })
        }
    }

    @Test fun historyLinesDoNotExposeOtherBatchesOrOfferDuplicateRollback() {
        val b = BatchEntity("a","drive",1,"/A","PARTIAL",3,0,1)
        val rows = (1L..3L).map { n ->
            SummaryRow(b,4,1,1,"network",n,"old$n","new$n",
                if(n == 1L) "FOLDER" else "FILE","DONE",false)
        }
        val second = rows[0].copy(batch=b.copy(id="b",status="UNDONE"),sampleKey=null)
        val summaries = (rows+second).asSummaries()
        assertEquals(2,summaries.size)
        assertEquals(4,summaries[0].count)
        assertEquals(3,summaries[0].lines.size)
        assertTrue(summaries[0].lines[0].folder)
        assertEquals("network",summaries[0].failure)
        assertTrue(summaries[0].canUndo)
        assertFalse(summaries[1].canUndo)
        assertTrue(summaries[1].lines.isEmpty())
    }

    @Test fun atomicKeysFileRoundTripsAndRejectsCorruption() {
        val file = File(temp.root, "nested/api_keys.v1")
        val saved = Keys(tmdb = "tmdb-secret-key", endpoint = "https://api.deepseek.com/v1/", ai = "sk-ai", model = "deepseek-chat")
        AtomicKeysFile.write(file, saved)
        assertEquals(saved, AtomicKeysFile.read(file))

        // Corrupt a byte in payload and verify checksum rejects corrupted content cleanly.
        val raw = file.readBytes()
        raw[raw.lastIndex - 2] = (raw[raw.lastIndex - 2].toInt() xor 0x0F).toByte()
        file.writeBytes(raw)
        assertNull(AtomicKeysFile.read(file))
    }

    @Test fun resilientKeysStoreMigratesRecoversFromKeystoreFailureAndSupportsClear() {
        var primary: Keys? = null
        var primaryBroken = false
        var backup: Keys? = null
        var legacy: Keys? = Keys(tmdb = "legacy-tmdb-key", ai = "legacy-ai")

        val store = ResilientKeysStore(
            readPrimary = { if (primaryBroken) throw GeneralSecurityException("Keystore invalidated") else primary },
            writePrimary = { if (primaryBroken) throw GeneralSecurityException("Keystore unavailable") else { primary = it; true } },
            readBackup = { backup },
            writeBackup = { backup = it },
            readLegacy = { legacy },
            writeLegacy = { legacy = it },
        )

        // 1. First load migrates existing legacy key into primary + backup.
        val migrated = store.load()
        assertEquals("legacy-tmdb-key", migrated.tmdb)
        assertEquals(migrated, primary)
        assertEquals(migrated, backup)

        // 2. If Android Keystore fails and legacy is wiped, backup seamlessly recovers key.
        primaryBroken = true
        legacy = null
        assertEquals("legacy-tmdb-key", store.load().tmdb)

        // 3. When Keystore works again, load self-heals primary from backup.
        primaryBroken = false
        primary = null
        assertEquals("legacy-tmdb-key", store.load().tmdb)
        assertEquals("legacy-tmdb-key", primary?.tmdb)

        // 4. Explicit save with empty tmdb updates all tiers and does not resurrect old key.
        store.save(Keys(tmdb = "", ai = "legacy-ai"))
        assertEquals("", store.load().tmdb)
        assertEquals("", primary?.tmdb)
        assertEquals("", backup?.tmdb)
    }

    @Test fun pageScopedKeyMergeNeverClobbersTmdbFromUnrelatedPages() {
        val persisted = Keys(tmdb = "my-tmdb", endpoint = "https://api.openai.com/v1/", ai = "my-ai", model = "gpt-4o-mini")
        val staleEmpty = Keys()

        // Saving Organize or Naming Templates with stale empty Keys must never wipe tmdb or ai.
        assertEquals(persisted, mergeKeysForPage(SettingsPage.ORGANIZE, persisted, staleEmpty))
        assertEquals(persisted, mergeKeysForPage(SettingsPage.NAMES, persisted, staleEmpty))

        // Saving AI settings must never touch tmdb.
        val aiEdited = Keys(tmdb = "", endpoint = "https://api.deepseek.com/v1/", ai = "new-ai", model = "deepseek-chat")
        val afterAi = mergeKeysForPage(SettingsPage.AI, persisted, aiEdited)
        assertEquals("my-tmdb", afterAi.tmdb)
        assertEquals("new-ai", afterAi.ai)
        assertEquals("deepseek-chat", afterAi.model)

        // Saving TMDB settings only updates tmdb and preserves AI fields.
        val tmdbEdited = Keys(tmdb = "  new-tmdb  ", endpoint = "", ai = "", model = "")
        val afterTmdb = mergeKeysForPage(SettingsPage.TMDB, afterAi, tmdbEdited)
        assertEquals("new-tmdb", afterTmdb.tmdb)
        assertEquals("new-ai", afterTmdb.ai)
        assertEquals("https://api.deepseek.com/v1/", afterTmdb.endpoint)
    }
}
