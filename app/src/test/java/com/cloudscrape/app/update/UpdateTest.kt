package com.cloudscrape.app.update

import com.cloudscrape.app.ui.formatTransferSpeed
import kotlinx.coroutines.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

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

    private fun apkPayload(size: Int): ByteArray = ByteArray(size) { i ->
        when (i) {
            0 -> 0x50
            1 -> 0x4B
            2 -> 0x03
            3 -> 0x04
            else -> ((i * 31 + 17) and 0xFF).toByte()
        }
    }

    private fun rangeDispatcher(payload: ByteArray, delayMs: Long = 0L, failAfterRequests: Int = Int.MAX_VALUE): Dispatcher {
        val rangePattern = Regex("""bytes=(\d+)-(\d*)""")
        val count = AtomicInteger(0)
        return object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (count.incrementAndGet() > failAfterRequests) {
                    return MockResponse().setResponseCode(503)
                }
                val header = request.getHeader("Range")
                if (header != null) {
                    val m = rangePattern.matchEntire(header)
                    if (m != null) {
                        val start = m.groupValues[1].toInt()
                        val end = m.groupValues[2].toIntOrNull() ?: (payload.size - 1)
                        val slice = payload.copyOfRange(start, end + 1)
                        val resp = MockResponse()
                            .setResponseCode(206)
                            .setHeader("Content-Type", "application/vnd.android.package-archive")
                            .setHeader("Content-Range", "bytes $start-$end/${payload.size}")
                            .setBody(Buffer().write(slice))
                        if (delayMs > 0) resp.setHeadersDelay(delayMs, TimeUnit.MILLISECONDS)
                        return resp
                    }
                }
                val resp = MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/vnd.android.package-archive")
                    .setBody(Buffer().write(payload))
                if (delayMs > 0) resp.setHeadersDelay(delayMs, TimeUnit.MILLISECONDS)
                return resp
            }
        }
    }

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

    @Test fun parallelRangedDownloadAssemblesAndVerifiesChunks() {
        val payload = apkPayload(250_000)
        val bigRelease = Release("1.9.5", payload.size.toLong(), sha256Hex(payload))
        val requestedRanges = CopyOnWriteArrayList<String>()

        MockWebServer().use { mock ->
            val base = rangeDispatcher(payload)
            mock.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    request.getHeader("Range")?.let(requestedRanges::add)
                    return base.dispatch(request)
                }
            }
            val part = folder.newFile("parallel.apk")
            val transfer = Transfer(
                parallelThreshold = 64_000L,
                chunkSize = 64_000L,
                singleHostStreams = 4,
                probeBytes = 16_000L,
            )
            val updates = CopyOnWriteArrayList<TransferProgress>()
            runBlocking {
                transfer.fetchAccelerated(
                    release = bigRelease,
                    part = part,
                    sources = listOf(DownloadSource(mock.url("/app.apk").toString(), "GitHub", isMirror = false)),
                    requireZipMagic = true,
                    onProgress = { updates += it },
                )
            }
            assertArrayEquals(payload, part.readBytes())
            assertFalse(chunkMetaFile(part).exists())
            assertEquals(4, requestedRanges.size)
            assertTrue(updates.any { it.bytesDone == bigRelease.size })
        }
    }

    @Test fun parallelResumeSkipsCompletedChunksAndReportsExactDiskBytes() {
        val payload = apkPayload(192_000)
        val bigRelease = Release("1.9.5", payload.size.toLong(), sha256Hex(payload))
        val part = folder.newFile("resume.apk")
        // Simulate an interrupted single-stream partial file of 100 KB (chunk 0 of 64 KB is complete).
        part.writeBytes(payload.copyOfRange(0, 100_000))

        val requestedRanges = CopyOnWriteArrayList<String>()
        MockWebServer().use { mock ->
            val base = rangeDispatcher(payload)
            mock.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    request.getHeader("Range")?.let(requestedRanges::add)
                    return base.dispatch(request)
                }
            }
            val transfer = Transfer(
                parallelThreshold = 64_000L,
                chunkSize = 64_000L,
                singleHostStreams = 3,
                probeBytes = 16_000L,
            )
            runBlocking {
                transfer.fetchAccelerated(
                    release = bigRelease,
                    part = part,
                    sources = listOf(DownloadSource(mock.url("/app.apk").toString(), "Mirror", isMirror = true)),
                    requireZipMagic = true,
                    onProgress = {},
                )
            }
            assertArrayEquals(payload, part.readBytes())
            // Chunk 0 (0-63999) must NOT be redownloaded; only chunks 1 and 2 are fetched!
            assertEquals(2, requestedRanges.size)
            assertFalse(requestedRanges.any { it.startsWith("bytes=0-") })
            assertEquals(bigRelease.size, downloadedBytesFor(part, bigRelease))
        }
    }

    @Test fun downloadedBytesForReadsCheckpointInsteadOfPreallocatedLength() {
        val payload = apkPayload(192_000)
        val bigRelease = Release("1.9.5", payload.size.toLong(), sha256Hex(payload))
        val part = folder.newFile("prealloc.apk")
        part.writeBytes(ByteArray(payload.size)) // full pre-allocated size on disk
        chunkMetaFile(part).writeText("v1 ${payload.size} 64000 3\n0,2")

        // Chunks 0 (64000) + 2 (64000) = 128000, NOT 192000!
        assertEquals(128_000L, downloadedBytesFor(part, bigRelease))
    }

    @Test fun probeRanksFastestHealthyMirrorAndRejectsHtmlOrNonZip() {
        val payload = apkPayload(128_000)
        val bigRelease = Release("1.9.5", payload.size.toLong(), sha256Hex(payload))

        MockWebServer().use { fast ->
            MockWebServer().use { slow ->
                MockWebServer().use { htmlBad ->
                    MockWebServer().use { nonZipBad ->
                        fast.dispatcher = rangeDispatcher(payload, delayMs = 0L)
                        slow.dispatcher = rangeDispatcher(payload, delayMs = 260L)
                        htmlBad.dispatcher = object : Dispatcher() {
                            override fun dispatch(request: RecordedRequest) = MockResponse()
                                .setResponseCode(206)
                                .setHeader("Content-Type", "text/html")
                                .setHeader("Content-Range", "bytes 0-15999/${payload.size}")
                                .setBody("x".repeat(16_000))
                        }
                        nonZipBad.dispatcher = rangeDispatcher(ByteArray(payload.size) { 0x41 })

                        val transfer = Transfer(probeBytes = 16_000L)
                        val ranked = runBlocking {
                            transfer.probeAndRankSources(
                                sources = listOf(
                                    DownloadSource(htmlBad.url("/a.apk").toString(), "bad-html", true),
                                    DownloadSource(slow.url("/a.apk").toString(), "slow-mirror", true),
                                    DownloadSource(nonZipBad.url("/a.apk").toString(), "bad-magic", true),
                                    DownloadSource(fast.url("/a.apk").toString(), "fast-mirror", true),
                                ),
                                release = bigRelease,
                                requireZipMagic = true,
                            )
                        }
                        assertEquals(listOf("fast-mirror", "slow-mirror"), ranked.map { it.source.label })
                        assertTrue(ranked[0].bytesPerSec >= ranked[1].bytesPerSec)
                    }
                }
            }
        }
    }

    @Test fun parallelFailoverSwitchesToBackupMirrorMidDownload() {
        val payload = apkPayload(192_000)
        val bigRelease = Release("1.9.5", payload.size.toLong(), sha256Hex(payload))

        MockWebServer().use { flaky ->
            MockWebServer().use { healthy ->
                // Flaky passes the 1st probe request + 1st chunk, then returns 503 for everything else!
                flaky.dispatcher = rangeDispatcher(payload, delayMs = 0L, failAfterRequests = 2)
                healthy.dispatcher = rangeDispatcher(payload, delayMs = 120L)

                val part = folder.newFile("failover.apk")
                val transfer = Transfer(
                    parallelThreshold = 64_000L,
                    chunkSize = 64_000L,
                    singleHostStreams = 2,
                    streamsPerMirror = 1,
                    maxTotalStreams = 2,
                    probeBytes = 16_000L,
                )
                runBlocking {
                    transfer.fetchAccelerated(
                        release = bigRelease,
                        part = part,
                        sources = listOf(
                            DownloadSource(flaky.url("/a.apk").toString(), "flaky", true),
                            DownloadSource(healthy.url("/a.apk").toString(), "healthy", true),
                        ),
                        requireZipMagic = true,
                        onProgress = {},
                    )
                }
                assertArrayEquals(payload, part.readBytes())
                assertFalse(chunkMetaFile(part).exists())
            }
        }
    }

    @Test fun serverWithoutRangeSupportFallsBackToSequential200() {
        val payload = apkPayload(128_000)
        val bigRelease = Release("1.9.5", payload.size.toLong(), sha256Hex(payload))

        MockWebServer().use { noRange ->
            noRange.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/vnd.android.package-archive")
                    .setBody(Buffer().write(payload))
            }
            val part = folder.newFile("fallback.apk")
            val transfer = Transfer(
                parallelThreshold = 64_000L,
                chunkSize = 64_000L,
                singleHostStreams = 2,
                probeBytes = 16_000L,
            )
            runBlocking {
                transfer.fetchAccelerated(
                    release = bigRelease,
                    part = part,
                    sources = listOf(DownloadSource(noRange.url("/a.apk").toString(), "GitHub", false)),
                    requireZipMagic = true,
                    onProgress = {},
                )
            }
            assertArrayEquals(payload, part.readBytes())
            assertFalse(chunkMetaFile(part).exists())
        }
    }

    @Test fun downloadSourcesPoolAndSpeedFormatting() {
        val directOnly = downloadSources(release, mirror = false)
        assertEquals(1, directOnly.size)
        assertFalse(directOnly.single().isMirror)

        val withMirrors = downloadSources(release, mirror = true)
        assertTrue(withMirrors.size == MIRRORS.size + 1)
        assertTrue(withMirrors.dropLast(1).all { it.isMirror && it.url.endsWith(release.url) })
        assertFalse(withMirrors.last().isMirror)
        assertEquals(release.url, withMirrors.last().url)

        assertEquals("", formatTransferSpeed(0L))
        assertEquals("512 B/s", formatTransferSpeed(512L))
        assertEquals("384 KB/s", formatTransferSpeed(384 * 1024L))
        assertEquals("2.50 MB/s", formatTransferSpeed((2.5 * 1_048_576).toLong()))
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
