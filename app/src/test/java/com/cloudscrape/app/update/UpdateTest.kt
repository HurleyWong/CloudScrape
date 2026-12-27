package com.cloudscrape.app.update

import kotlinx.coroutines.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.concurrent.TimeUnit

class UpdateTest {
    @get:Rule val folder = TemporaryFolder()
    private val hash = "bef57ec7f53a6d40beb640a780a639c83bc29ac8a9816f1fc6c5c6dcd93c4721"
    private val release = Release("1.7.10", 6, hash)
    private val listing = """{"tag_name":"v1.7.10","draft":false,"prerelease":false,
        "assets":[{"name":"debug.apk","size":1,"state":"uploaded"},
        {"name":"CloudScrape-1.7.10-release.apk","size":6,"state":"uploaded",
        "browser_download_url":"https://example.org/bad","digest":"sha256:$hash"}]}"""

    @Test fun compareNumbersRatherThanStrings() {
        assertTrue(release.newerThan("1.7.2"))
        assertTrue(release.newerThan("1.6.99"))
        assertFalse(release.newerThan("1.7.10"))
        assertFalse(release.newerThan("1.8.0"))
        assertFalse(release.newerThan("2.0.0"))
    }

    @Test fun restrictSourceAndAsset() {
        val update = parseRelease(listing)
        assertEquals(release, update)
        assertEquals("https://github.com/HurleyWong/CloudScrape/releases/download/v1.7.10/CloudScrape-1.7.10-release.apk", update.url)
    }

    @Test fun rejectMalformedUpdates() {
        for (invalid in listOf(
            listing.replace("false", "true"), listing.replace("release.apk", "debug.apk"),
            listing.replace("1.7.10","1.7.10-rc1"), listing.replace("uploaded","starter"),
            listing.replace(hash, "invalid"), listing.replace("sha256:", "other:"),
            listing.replace("\"size\":6", "\"size\":0")
        )) assertThrows(IllegalArgumentException::class.java) { parseRelease(invalid) }
    }

    private fun server(test: suspend (MockWebServer, java.io.File, String) -> Unit) {
        MockWebServer().use { server ->
            val url = server.url("/package.apk").toString()
            runBlocking { test(server, folder.newFile(), url) }
        }
    }
    private fun partial(range: String, body: String) = MockResponse().setResponseCode(206)
        .setHeader("Content-Range", "bytes $range/6").setBody(body)

    @Test fun resumeMultipleRanges() = server { mock, part, url ->
        part.writeText("ab")
        mock.enqueue(partial("2-3","cd"))
        mock.enqueue(partial("4-5","ef"))
        Transfer().fetch(release, part, url) {}
        assertEquals("bytes=2-", mock.takeRequest().getHeader("Range"))
        assertEquals("bytes=4-", mock.takeRequest().getHeader("Range"))
        assertEquals("abcdef", part.readText())
    }

    @Test fun ignoredRangeReplacesPartial() = server { mock, part, url ->
        part.writeText("abc")
        mock.enqueue(MockResponse().setBody("abcdef"))
        Transfer().fetch(release, part, url) {}
        assertEquals("abcdef", part.readText())
    }

    @Test fun unsatisfiableRangeRestartsOnce() = server { mock, part, url ->
        part.writeText("abc")
        mock.enqueue(MockResponse().setResponseCode(416))
        mock.enqueue(MockResponse().setBody("abcdef"))
        Transfer().fetch(release, part, url) {}
        assertEquals("bytes=3-", mock.takeRequest().getHeader("Range"))
        assertNull(mock.takeRequest().getHeader("Range"))
        assertEquals("abcdef", part.readText())
    }

    @Test fun invalidRangeAndHtmlLeavePartialIntact() = server { mock, part, url ->
        part.writeText("abc")
        for (bad in listOf(partial("2-5","cdef"), partial("3-5","xx"),
            MockResponse().setBody("abcdef").setHeader("Content-Type","text/html"),
            MockResponse().setResponseCode(503))) {
            mock.enqueue(bad)
            assertTrue(runCatching { Transfer().fetch(release, part, url) {} }.exceptionOrNull() is IOException)
            assertEquals("abc", part.readText())
        }
    }

    @Test fun interruptedTransferResumesFromDisk() = server { mock, part, url ->
        mock.enqueue(MockResponse().setBody("abcdef").throttleBody(2, 300, TimeUnit.MILLISECONDS))
        val firstChunk = CompletableDeferred<Unit>()
        coroutineScope {
            val job = launch { Transfer().fetch(release, part, url) { firstChunk.complete(Unit); awaitCancellation() } }
            withTimeout(5000) { firstChunk.await() }
            job.cancelAndJoin()
        }
        val offset = part.length().toInt()
        assertTrue(offset in 1..5)
        mock.enqueue(partial("$offset-5","abcdef".substring(offset)))
        Transfer().fetch(release, part, url) {}
        mock.takeRequest()
        assertEquals("bytes=$offset-", mock.takeRequest().getHeader("Range"))
        assertEquals("abcdef", part.readText())
    }

    @Test fun rejectWrongChecksumAndRemoveBadFile() = server { mock, part, url ->
        mock.enqueue(MockResponse().setBody("abcdeX"))
        assertTrue(runCatching { Transfer().fetch(release, part, url) {} }.exceptionOrNull() is IntegrityError)
        assertFalse(part.exists())
    }

    @Test fun completedFileDoesNotRedownload() = server { mock, part, url ->
        part.writeText("abcdef")
        Transfer().fetch(release, part, url) {}
        assertEquals(0, mock.requestCount)
    }

    @Test fun integrityReasonsAndJarFallbackAreSafe() {
        assertEquals("integrity", IntegrityError(IntegrityReason.HASH).reason.code)
        assertEquals("integrity_sig", IntegrityError(IntegrityReason.SIGNATURE).reason.code)
        assertEquals("integrity_archive", IntegrityError(IntegrityReason.ARCHIVE).reason.code)
        assertEquals("integrity_ver", IntegrityError(IntegrityReason.VERSION).reason.code)
        assertEquals(emptySet<String>(), jarSignerDigests(folder.newFile("not-a-jar.apk")))
        assertEquals("bef57ec7f53a6d40beb640a780a639c83bc29ac8a9816f1fc6c5c6dcd93c4721", sha256Hex("abcdef".toByteArray()))
    }

    @Test fun autoLaunchInstallerOnlyWhenReadyAndRequested() {
        assertFalse(UpdateState(checking = false, ready = false, autoInstall = true).shouldAutoLaunchInstaller)
        assertFalse(UpdateState(checking = false, ready = true, autoInstall = false).shouldAutoLaunchInstaller)
        assertFalse(UpdateState(checking = true, ready = true, autoInstall = true).shouldAutoLaunchInstaller)
        assertFalse(UpdateState(checking = false, ready = true, autoInstall = true, installing = true).shouldAutoLaunchInstaller)
        assertTrue(UpdateState(checking = false, ready = true, autoInstall = true, installing = false).shouldAutoLaunchInstaller)
    }
}
