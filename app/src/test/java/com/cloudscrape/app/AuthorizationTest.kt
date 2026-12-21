package com.cloudscrape.app

import com.cloudscrape.app.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class AuthorizationTest {
    @Test fun appHandoffUsesStateAndS256() {
        val pending = MobileAuthorization.start("public-application")
        val url = pending.requestUrl().toHttpUrl()
        assertEquals("openapi.alipan.com",url.host)
        assertEquals("S256",url.queryParameter("code_challenge_method"))
        assertEquals(43,url.queryParameter("code_challenge")!!.length)
        assertEquals(MobileAuthorization.REDIRECT,url.queryParameter("redirect_uri"))
        assertEquals(pending.state,url.queryParameter("state"))
        assertFalse(pending.requestUrl().contains(pending.verifier))
        assertNotEquals(pending.state,MobileAuthorization.start(pending.client).state)
    }

    @Test fun callbackRequiresMatchingSessionAndOrigin() {
        val s = MobileAuthorization.start("client",10)
        val ok = MobileAuthorization.REDIRECT+"?state="+s.state+"&code=signed%2Bvalue"
        assertEquals("signed+value",s.code(ok,"client",20))
        assertNull(s.code(ok,"other",20))
        assertNull(s.code(ok,"client",600011))
        assertNull(s.code(ok.replace(s.state,"other"),"client",20))
        assertNull(s.code(ok.replace("://oauth/","://unrelated/"),"client",20))
        assertNull(s.code(ok+"&error=access_denied","client",20))
        assertNull(s.code(ok+"&code=ambiguous","client",20))
        assertNull(s.code(ok+"#fragment","client",20))
    }

    @Test fun publicClientExchangesCodeWithoutSecret() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"access_token":"fixture","expires_in":2592000}"""))
            val session = MobileAuthorization.start("abc")
            val client = AliyunDriveClient(Account("a",session.client,""),{},api=service(server.url("/").toString()))
            client.authorize("code",MobileAuthorization.REDIRECT,session.verifier)
            val data = codec.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            assertFalse("client_secret" in data)
            assertEquals(session.verifier,data.getValue("code_verifier").jsonPrimitive.content)
        }
    }

    @Test fun previousAccountStillDecodes() {
        val account=codec.decodeFromString<Account>("""{"key":"a","client":"old","secret":"old","refresh":"r"}""")
        assertFalse(account.isFolder)
        assertEquals("r",account.refresh)
        assertEquals("default",account.driveType)
    }
}
