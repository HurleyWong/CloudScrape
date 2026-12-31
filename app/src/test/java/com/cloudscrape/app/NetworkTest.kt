package com.cloudscrape.app

import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.*
import kotlinx.coroutines.*
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Test

class NetworkTest {
    private fun MockWebServer.json(body: String, status: Int = 200) = enqueue(MockResponse().setResponseCode(status).setBody(body))
    @Test fun rotateRetryAndPages() = runBlocking {
        MockWebServer().use { s ->
            s.json("{}",401)
            s.json("""{"access_token":"new","refresh_token":"r2","expires_in":7200}""")
            s.json("""{"default_drive_id":"d","name":"Alice"}""")
            s.json("{}")
            s.json("{}",429)
            s.json("""{"items":[{"file_id":"x","name":"A.mkv"}],"next_marker":"two"}""")
            s.json("""{"items":[{"file_id":"y","name":"B.mkv"}]}""")
            var saved = Account("a","client","secret","r","expired",Long.MAX_VALUE)
            val c = AliyunDriveClient(saved,{ saved = it },api = service(s.url("/").toString()))
            assertEquals("d",c.profile().drive)
            assertEquals("r2",saved.refresh)
            assertEquals(2,c.children("root").size)
            val reqs = List(7) { s.takeRequest() }
            assertEquals("/oauth/access_token",reqs[1].path)
            assertEquals("Bearer new",reqs[2].getHeader("Authorization"))
            assertTrue(reqs.last().body.readUtf8().contains("two"))
        }
    }
    @Test fun localizedAndCached() = runBlocking {
        MockWebServer().use { s ->
            s.json("""{"results":[]}""")
            s.json("""{"results":[{"id":7,"name":"Dark"}]}""")
            s.json("""{"episodes":[{"season_number":1,"episode_number":2,"name":"Truth"}]}""")
            s.json("""{"groups":[{"order":1,"episodes":[{"order":0,"season_number":2,"episode_number":7}]}]}""")
            val c = TmdbCatalog("key","zh-CN",service(s.url("/").toString()))
            (1..8).map { async { c.search("Dark",true).single() } }.awaitAll()
            assertEquals("Truth",c.episode(7,1,2)?.title)
            assertNull(c.episode(7,1,9))
            assertEquals(7,c.episode(7,1,1,"dvd")?.number)
            assertEquals(4,s.requestCount)
        }
    }

    @Test fun writeContracts() = runBlocking {
        MockWebServer().use { s ->
            s.json("""{"access_token":"at","refresh_token":"new","expires_in":7200}""")
            s.json("""{"default_drive_id":"d","name":"A"}""")
            s.json("{}")
            s.json("""{"file_id":"dir","type":"folder"}""")
            s.json("{}"); s.json("{}")
            s.json("""{"file_id":"item","parent_file_id":"dir","name":"Movie.mkv","type":"file"}""")
            val c = AliyunDriveClient(Account("id","app","secret"),{},api=service(s.url("/").toString()))
            c.authorize("abc","https://example.org/callback")
            c.profile()
            val parent = c.createFolder("root","Movie")
            c.move("item",parent)
            c.rename("item","Movie.mkv")
            assertEquals(parent,c.get("item").parent)
            val requests = List(7) { s.takeRequest() }
            assertTrue(requests.first().body.readUtf8().contains("authorization_code"))
            assertEquals("/adrive/v1.0/openFile/create",requests[3].path)
            assertTrue(requests[4].body.readUtf8().contains("to_parent_file_id"))
            assertEquals("/adrive/v1.0/openFile/update",requests[5].path)
            assertTrue(requests[5].body.readUtf8().contains("refuse"))
        }
    }

    @Test fun posterAndBackdropDownloadsAreCachedAcrossEpisodes() = runBlocking {
        MockWebServer().use { imgServer ->
            imgServer.enqueue(MockResponse().setBody("POSTER-BYTES"))
            imgServer.enqueue(MockResponse().setBody("BACKDROP-BYTES"))
            val catalog = TmdbCatalog(
                key = "key",
                lang = "zh-CN",
                api = service(imgServer.url("/").toString()),
                postersApi = service(imgServer.url("/").toString()),
            )
            val show = Show(1, "Dark", "Dark", 2017, true, poster = "/p1.jpg", backdrop = "/b1.jpg")
            repeat(5) {
                assertEquals("POSTER-BYTES", catalog.poster(show).decodeToString())
                assertEquals("BACKDROP-BYTES", catalog.backdrop(show).decodeToString())
            }
            assertEquals(2, imgServer.requestCount)
        }
    }
}
