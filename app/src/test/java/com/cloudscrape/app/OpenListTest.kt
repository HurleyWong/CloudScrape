package com.cloudscrape.app

import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.*
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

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

    private fun fakeJwt(payloadJson: String): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        return enc.encodeToString("""{"alg":"HS256"}""".toByteArray()) + "." +
            enc.encodeToString(payloadJson.toByteArray()) + ".sig"
    }

    @Test fun callbackIsBoundToSessionAndCreatesNativeRelayAccount() = runBlocking {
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
                    """{"refresh_token":"test-refresh","access_token":"test-access","nick_name":"Tester"}"""
                }
                else -> error("Unexpected route")
            }
        }
        val challenge=flow.start()
        assertEquals("https://www.aliyundrive.com/o/oauth/authorize?sid=$sid",challenge.link)
        val grant=flow.awaitGrant(challenge) {}
        assertEquals(listOf("api.oplist.org","openapi.aliyundrive.com","api.oplist.org"),seen)
        assertEquals("test-refresh", grant.refresh)
        assertEquals("test-access", grant.access)
        assertEquals("Tester", grant.nickname)

        val account = Account(
            key = "ol-native-1",
            client = AliyunDriveClient.OPENLIST_RELAY,
            secret = "",
            refresh = grant.refresh,
            access = grant.access,
            driveType = "backup",
            nickname = grant.nickname,
        )
        assertTrue(account.isOpenList)
        assertFalse(account.isLegacyOpenList)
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

    @Test fun pathComponentsCannotEscapeTheMount() {
        for (name in listOf(".","..","a/../b","a\\b","x\u0000y","\n","")) assertFalse(validSegment(name))
        assertTrue(validSegment("中文剧集 #1 + 20%"))
    }

    @Test fun nativeRelayRenewsTokenChecksSubAndUses200PageLimit() = runBlocking {
        val oldRefresh = fakeJwt("""{"sub":"user-42"}""")
        val newRefresh = fakeJwt("""{"sub":"user-42"}""")
        val newAccess = fakeJwt("""{"sub":"user-42","exp":4102444800}""")
        MockWebServer().use { relay ->
            MockWebServer().use { ali ->
                relay.enqueue(MockResponse().setBody("""{"refresh_token":"$newRefresh","access_token":"$newAccess"}"""))
                ali.enqueue(MockResponse().setResponseCode(403).setBody("""{"code":"I400JD","message":"expired"}"""))
                ali.enqueue(MockResponse().setBody("""{"default_drive_id":"d0","resource_drive_id":"res-1","name":"AliUser"}"""))
                ali.enqueue(MockResponse().setBody("""{"personal_space_info":{"used_size":10,"total_size":100}}"""))
                ali.enqueue(MockResponse().setBody("""{"items":[{"file_id":"f1","parent_file_id":"root","name":"Movie.mkv","type":"file","size":12}]}"""))

                var saved = Account(
                    key = "ol-1",
                    client = AliyunDriveClient.OPENLIST_RELAY,
                    secret = "",
                    refresh = oldRefresh,
                    access = "stale-access",
                    until = Long.MAX_VALUE,
                    driveType = "resource",
                )
                val client = AliyunDriveClient(
                    initial = saved,
                    persist = { saved = it },
                    api = service(ali.url("/").toString()),
                    renewUrl = relay.url("/alicloud/renewapi").toString(),
                )
                val profile = client.profile()
                assertEquals("res-1", profile.drive)
                assertEquals("AliUser", profile.name)
                assertEquals(newRefresh, saved.refresh)
                assertEquals(newAccess, saved.access)
                assertEquals(4102444800_000L, saved.until)

                val files = client.children("root")
                assertEquals(listOf("Movie.mkv"), files.map { it.name })

                val relayReq = relay.takeRequest()
                assertEquals(oldRefresh, relayReq.requestUrl?.queryParameter("refresh_ui"))
                assertEquals("true", relayReq.requestUrl?.queryParameter("server_use"))
                assertEquals("alicloud_qr", relayReq.requestUrl?.queryParameter("driver_txt"))

                // Verify openFile/list uses limit=200
                repeat(3) { ali.takeRequest() }
                val listReq = ali.takeRequest()
                assertTrue(listReq.body.readUtf8().contains(""""limit":200"""))
            }
        }
    }

    @Test fun nativeRelayRejectsInvalidTokenOrMismatchedSubject() = runBlocking {
        MockWebServer().use { relay ->
            MockWebServer().use { ali ->
                relay.enqueue(MockResponse().setResponseCode(500).setBody("""{"text":"invalid refresh_token"}"""))
                val client = AliyunDriveClient(
                    initial = Account("ol-bad", AliyunDriveClient.OPENLIST_RELAY, "", refresh = "bad-tok"),
                    persist = {},
                    api = service(ali.url("/").toString()),
                    renewUrl = relay.url("/alicloud/renewapi").toString(),
                )
                assertTrue(runCatching { client.profile() }.exceptionOrNull() is ExpiredGrant)

                val oldRefresh = fakeJwt("""{"sub":"user-1"}""")
                val otherRefresh = fakeJwt("""{"sub":"user-2"}""")
                relay.enqueue(MockResponse().setBody("""{"refresh_token":"$otherRefresh","access_token":"at"}"""))
                val mismatch = AliyunDriveClient(
                    initial = Account("ol-sub", AliyunDriveClient.OPENLIST_RELAY, "", refresh = oldRefresh),
                    persist = {},
                    api = service(ali.url("/").toString()),
                    renewUrl = relay.url("/alicloud/renewapi").toString(),
                )
                assertTrue(runCatching { mismatch.profile() }.exceptionOrNull() is ExpiredGrant)
            }
        }
    }

    @Test fun legacyStorageAdditionAndJwtHelpersParseCleanly() {
        val parsed = parseOpenListStorageAddition(
            """{"drive_type":"resource","refresh_token":"r-tok-123","AccessToken":"a-tok-456"}"""
        )
        assertNotNull(parsed)
        assertEquals("r-tok-123", parsed!!.refreshToken)
        assertEquals("a-tok-456", parsed.accessToken)
        assertEquals("resource", parsed.driveType)
        assertNull(parseOpenListStorageAddition("""{"drive_type":"resource"}"""))
        assertNull(parseOpenListStorageAddition("not-json"))

        val jwt = fakeJwt("""{"sub":"uid-7","exp":2000000000}""")
        assertEquals("uid-7", jwtSubject(jwt))
        assertEquals(2000000000_000L, jwtExpiryMillis(jwt))
        assertEquals(0L, jwtExpiryMillis(""))
    }
}
