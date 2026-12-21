package com.cloudscrape.app

import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class OpenListTest {
    private val sid="test_session_123"
    private fun login(responder: (HttpUrl)->String): OpenListLogin {
        val client=OkHttpClient.Builder().addInterceptor { chain ->
            val req=chain.request()
            check(req.url.isHttps)
            Response.Builder().protocol(Protocol.HTTP_1_1).code(200).message("OK").request(req)
                .body(responder(req.url).toResponseBody()).build()
        }.build()
        return OpenListLogin(client)
    }

    @Test fun callbackIsBoundToSessionAndGrantNotStoredInAccount() = runBlocking {
        val seen=mutableListOf<String>()
        val flow=login { url ->
            seen+=url.host
            when(url.encodedPath) {
                "/alicloud/requests" -> {
                    assertEquals("alicloud_qr",url.queryParameter("driver_txt"))
                    """{"sid":"$sid","text":"https://openapi.alipan.com/oauth/image"}"""
                }
                "/oauth/qrcode/$sid/status" -> """{"status":"LoginSuccess"}"""
                "/alicloud/callback" -> {
                    assertEquals(sid,url.queryParameter("code"))
                    """{"refresh_token":"test-refresh","access_token":"test-access"}"""
                }
                else -> error("Unexpected route")
            }
        }
        val challenge=flow.start()
        assertEquals("https://www.aliyundrive.com/o/oauth/authorize?sid=$sid",challenge.link)
        val grant=flow.awaitGrant(challenge) {}
        assertEquals(listOf("api.oplist.org","openapi.aliyundrive.com","api.oplist.org"),seen)
        val api=object: OpenListApi {
            override suspend fun call(route: String,body: JsonObject,upload: Pair<String,ByteArray>?): JsonObject {
                assertEquals("admin/storage/create",route)
                assertEquals("AliyundriveOpen",body.str("driver"))
                val addition=codec.parseToJsonElement(body.str("addition")).jsonObject
                assertEquals("backup",addition.str("drive_type"))
                assertEquals("test-refresh",addition.str("refresh_token"))
                assertEquals("test-access",addition.str("AccessToken"))
                return buildJsonObject { put("id",17) }
            }
        }
        val account=api.mount(grant,"backup","Backup")
        assertEquals(17,account.mountId)
        assertTrue(account.isOpenList && account.access.isEmpty() && account.refresh.isEmpty())
        assertFalse(account.isFolder)
    }

    @Test fun handoffUsesOnlyTheValidatedOfficialPage() {
        val challenge = AliChallenge(sid)
        val uri = java.net.URI(challenge.appLink)
        assertEquals("smartdrive",uri.scheme)
        assertEquals("webview",uri.host)
        assertEquals("source_type=scheme",uri.rawQuery.substringBefore('&'))
        assertEquals(challenge.link, java.net.URLDecoder.decode(uri.rawQuery.substringAfter("&url="),"UTF-8"))
        assertFalse(challenge.appLink.contains("refresh_token"))
        assertTrue(runCatching { AliChallenge("invalid&url=https://example.com") }.isFailure)
    }

    @Test fun restoredHandoffHasBoundedLifetimeAndDoesNotRequestNewSession() = runBlocking {
        val pending = PendingAliLogin(sid,"resource","Resource",null)
        assertTrue(pending.valid(pending.started))
        assertFalse(pending.valid(pending.started - 1))
        assertFalse(pending.valid(pending.started + PendingAliLogin.TTL))
        assertFalse(PendingAliLogin(sid,"another","",null).valid())
        val restored = codec.decodeFromString<PendingAliLogin>(codec.encodeToString(pending))
        var checked = false
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val body = when (req.url.encodedPath) {
                "/oauth/qrcode/$sid/status" -> {
                    checked = true
                    """{"status":"LoginSuccess"}"""
                }
                "/alicloud/callback" -> {
                    check(checked && req.url.queryParameter("code") == sid && req.url.host=="api.oplist.org")
                    """{"refresh_token":"fixture"}"""
                }
                else -> error("No image or second session expected")
            }
            Response.Builder().protocol(Protocol.HTTP_1_1).code(200).message("OK").request(req)
                .body(body.toResponseBody()).build()
        }.build()
        val flow=OpenListLogin(client)
        val grant=flow.awaitGrant(flow.resume(restored),restored.started) {}
        assertEquals("fixture",grant.refresh)
    }

    @Test fun returningToTheAppDoesNotGrantConsent() = runBlocking {
        var count = 0
        val flow=login { url ->
            check(url.encodedPath == "/oauth/qrcode/$sid/status")
            if (++count==1) """{"status":"WaitConfirm"}""" else """{"status":"LoginCanceled"}"""
        }
        var awaiting = false
        val result=runCatching {
            flow.awaitGrant(AliChallenge(sid)) {
                awaiting = true
                flow.clientReturned()
            }
        }
        assertTrue(awaiting)
        assertEquals(2,count)
        assertTrue(result.exceptionOrNull() is BridgeError)
    }

    @Test fun expiredSessionNeverCallsCallback() = runBlocking {
        val flow=login { url ->
            when(url.encodedPath) {
                "/alicloud/requests" -> """{"sid":"$sid","text":"https://openapi.aliyundrive.com/image"}"""
                "/oauth/qrcode/$sid/status" -> """{"status":"QRCodeExpired"}"""
                else -> error("No exchange before consent")
            }
        }
        val result=runCatching { flow.awaitGrant(flow.start()) {} }
        assertTrue(result.exceptionOrNull() is BridgeError)
    }

    @Test fun rejectForeignImageInsecureSchemeAndInvalidSession() = runBlocking {
        for (img in listOf("http://openapi.alipan.com/image","https://openapi.alipan.com.example.org/",
            "https://openapi.alipan.com@other.example/image","file:///tmp/image")) {
            val flow=login { """{"sid":"$sid","text":"$img"}""" }
            assertTrue(runCatching { flow.start() }.exceptionOrNull() is BridgeError)
        }
        val flow=login { """{"sid":"../callback","text":"https://openapi.alipan.com/image"}""" }
        assertTrue(runCatching { flow.start() }.exceptionOrNull() is BridgeError)
    }

    @Test fun failedMountOnlyRemovesCreatedStorage() = runBlocking {
        val seen=mutableListOf<String>()
        val api=object: OpenListApi {
            override suspend fun call(route: String,body: JsonObject,upload: Pair<String,ByteArray>?): JsonObject {
                seen+=route
                if (route.endsWith("/create")) throw BridgeError("error",5)
                return buildJsonObject {}
            }
        }
        assertTrue(runCatching { api.mount(AliGrant("grant"),"resource","Resource") }.isFailure)
        assertEquals(listOf("admin/storage/create","admin/storage/delete?id=5"),seen)
    }

    @Test fun pathComponentsCannotEscapeTheMount() {
        for (name in listOf(".","..","a/../b","a\\b","x\u0000y","\n","")) assertFalse(validSegment(name))
        assertTrue(validSegment("中文剧集 #1 + 20%"))
    }

    @Test fun unixReplySupportsChunkingAndRejectsOversize() {
        val prefix="HTTP/1.1 200 OK\r\n"
        assertEquals("ok",readResponse(Buffer().writeUtf8(prefix+"Content-Length: 2\r\n\r\nok")))
        assertEquals("中文",readResponse(Buffer().writeUtf8(prefix+"Transfer-Encoding: chunked\r\n\r\n3\r\n中\r\n3\r\n文\r\n0\r\n\r\n")))
        assertTrue(runCatching { readResponse(Buffer().writeUtf8(prefix+"Content-Length: 17000000\r\n\r\n")) }.isFailure)
    }

    @Test fun pagesKeepStableIdsAndChangedContentCannotBeRenamed() = runBlocking {
        val db=object : DocumentDao {
            val index=mutableMapOf<String,DocumentNode>()
            override suspend fun known(drive: String,raw:List<String>)=index.values.filter { it.document in raw }
            override suspend fun rewrite(drive:String,old:String,prefix:String) {}
            override suspend fun evict(drive:String,id:String,path:String) {}
            override suspend fun remap(node:DocumentNode) { index[node.id]=node }
            override suspend fun upsert(items: List<DocumentNode>) { items.forEach { remap(it) } }
            override suspend fun find(drive: String,id: String)=index[id]
        }
        var digest="original"
        val api=object : OpenListApi {
            override suspend fun call(route: String,body: JsonObject,upload: Pair<String,ByteArray>?): JsonObject {
                assertEquals("fs/list",route)
                val page=body.str("page").toInt()
                assertEquals(page==1,body.str("refresh").toBoolean())
                return buildJsonObject {
                    put("total",2); put("provider","AliyundriveOpen")
                    putJsonArray("content") {
                        addJsonObject {
                            put("name","film$page.mkv"); put("is_dir",false); put("size",12L)
                            putJsonObject("hash_info") { put("sha1",digest) }
                        }
                    }
                }
            }
        }
        val drive=OpenListDrive(api,Account("ol-drive","","",mountId=1),db) { 300 }
        val files=drive.children("root")
        assertEquals(listOf("film1.mkv","film2.mkv"),files.map { it.name })
        assertEquals(files,drive.children("root"))
        digest="replaced"
        assertTrue(runCatching { drive.rename(files.first().id,"changed.mkv") }.exceptionOrNull() is IllegalStateException)
    }
}
