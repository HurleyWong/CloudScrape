package com.cloudscrape.app.update

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

internal enum class IntegrityReason(val code: String) {
    HASH("integrity"),
    ARCHIVE("integrity_archive"),
    VERSION("integrity_ver"),
    SIGNATURE("integrity_sig")
}

internal class IntegrityError(val reason: IntegrityReason = IntegrityReason.HASH) : IOException(reason.code)

internal data class TransferProgress(
    val bytesDone: Long,
    val bytesPerSec: Long,
    val usingMirror: Boolean,
    val sourceLabel: String,
    val activeStreams: Int,
)

internal data class RankedSource(
    val source: DownloadSource,
    val bytesPerSec: Long,
)

private val rangeHeader = Regex("""bytes (\d+)-(\d+)/(\d+)""")
private val zipMagic = byteArrayOf(0x50, 0x4B, 0x03, 0x04)

private const val IO_BUFFER_BYTES = 256 * 1024
private const val DEFAULT_PARALLEL_THRESHOLD = 2L * 1024 * 1024
private const val DEFAULT_CHUNK_SIZE = 1024L * 1024
private const val DEFAULT_PROBE_BYTES = 128L * 1024
private const val PROBE_TIMEOUT_MS = 5_500L
private const val SPEED_WINDOW_MS = 3_000L
private const val STALL_GRACE_MS = 8_000L
private const val STALL_MIN_BPS = 24_000L

internal fun chunkMetaFile(part: File): File = File(part.parentFile, "${part.name}.chunks")

internal fun clearPartialFiles(part: File) {
    part.delete()
    chunkMetaFile(part).delete()
    File(part.parentFile, "${part.name}.chunks.tmp").delete()
}

private data class ChunkCheckpoint(
    val totalSize: Long,
    val chunkSize: Long,
    val chunkCount: Int,
    val completed: Set<Int>,
)

private fun chunkLength(index: Int, chunkSize: Long, totalSize: Long): Long {
    val start = index.toLong() * chunkSize
    val end = minOf(totalSize - 1L, start + chunkSize - 1L)
    return (end - start + 1L).coerceAtLeast(0L)
}

private fun readChunkCheckpoint(part: File, expectedSize: Long): ChunkCheckpoint? {
    val meta = chunkMetaFile(part)
    if (!meta.isFile) return null
    return runCatching {
        val lines = meta.readLines()
        val header = lines.firstOrNull()?.trim()?.split(' ') ?: return null
        if (header.size != 4 || header[0] != "v1") return null
        val size = header[1].toLong()
        val chunkSize = header[2].toLong()
        val count = header[3].toInt()
        if (size != expectedSize || chunkSize <= 0L || count <= 0) return null
        val expectedCount = ((expectedSize + chunkSize - 1L) / chunkSize).toInt()
        if (count != expectedCount) return null
        val done = lines.getOrNull(1).orEmpty().trim()
            .takeIf { it.isNotEmpty() }
            ?.split(',')
            ?.mapNotNull { it.toIntOrNull()?.takeIf { idx -> idx in 0 until count } }
            ?.toSet()
            ?: emptySet()
        ChunkCheckpoint(size, chunkSize, count, done)
    }.getOrNull()
}

private fun writeChunkCheckpoint(part: File, totalSize: Long, chunkSize: Long, count: Int, completed: Set<Int>) {
    val meta = chunkMetaFile(part)
    val tmp = File(part.parentFile, "${part.name}.chunks.tmp")
    val body = buildString {
        append("v1 ").append(totalSize).append(' ').append(chunkSize).append(' ').append(count).append('\n')
        append(completed.sorted().joinToString(","))
    }
    tmp.writeText(body)
    if (!tmp.renameTo(meta)) {
        meta.writeText(body)
        tmp.delete()
    }
}

/**
 * 准确计算磁盘上已真实完成的字节数（兼容单线程断点文件与多线程预分配分片文件）。
 */
internal fun downloadedBytesFor(part: File, release: Release): Long {
    if (!part.isFile) return 0L
    val checkpoint = readChunkCheckpoint(part, release.size)
    if (checkpoint != null) {
        if (part.length() != release.size) return 0L
        return checkpoint.completed.sumOf { idx -> chunkLength(idx, checkpoint.chunkSize, release.size) }
            .coerceIn(0L, release.size)
    }
    return part.length().coerceIn(0L, release.size)
}

internal fun verifyBytes(file: File, release: Release) {
    if (file.length() != release.size) throw IntegrityError(IntegrityReason.HASH)
    val hash = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered(IO_BUFFER_BYTES).use { input ->
        val buffer = ByteArray(IO_BUFFER_BYTES)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            hash.update(buffer, 0, count)
        }
    }
    if (hash.digest().joinToString("") { "%02x".format(it) } != release.digest) throw IntegrityError(IntegrityReason.HASH)
}

/** 3 秒滑动窗口瞬时吞吐量统计器（跨多线程聚合统计）。 */
private class SpeedMeter {
    private data class Sample(val timeMs: Long, val bytes: Long)

    private val lock = Any()
    private val samples = ArrayDeque<Sample>()
    private var windowBytes = 0L

    fun record(bytes: Long, nowMs: Long = System.nanoTime() / 1_000_000L): Long = synchronized(lock) {
        if (bytes > 0L) {
            samples.addLast(Sample(nowMs, bytes))
            windowBytes += bytes
        }
        val cutoff = nowMs - SPEED_WINDOW_MS
        while (samples.isNotEmpty() && samples.first().timeMs < cutoff) {
            windowBytes -= samples.removeFirst().bytes
        }
        if (samples.isEmpty() || windowBytes <= 0L) return 0L
        val spanMs = (nowMs - samples.first().timeMs).coerceAtLeast(350L)
        windowBytes * 1000L / spanMs
    }
}

private class RangeUnsupportedException : IOException("Range unsupported")
private class SlowSourceException : IOException("Source stalled")

// Only a validated 206 may append/write range. A full 200 always replaces the partial file.
internal class Transfer(
    private val client: OkHttpClient = updateClient,
    private val parallelThreshold: Long = DEFAULT_PARALLEL_THRESHOLD,
    private val chunkSize: Long = DEFAULT_CHUNK_SIZE,
    private val singleHostStreams: Int = 4,
    private val streamsPerMirror: Int = 2,
    private val maxTotalStreams: Int = 6,
    private val probeBytes: Long = DEFAULT_PROBE_BYTES,
) {
    /**
     * 兼容单 URL 接口（保留给单测及小文件顺序续传）。
     */
    suspend fun fetch(
        release: Release, part: File, url: String, progress: suspend (Long) -> Unit
    ) {
        fetchSequential(release, part, url) { done, _ -> progress(done) }
    }

    /**
     * 并发探测各候选源，验证 HTTP 206 分片响应、Content-Range 与（可选）APK ZIP 魔数，按实测速率降序排序。
     */
    suspend fun probeAndRankSources(
        sources: List<DownloadSource>,
        release: Release,
        requireZipMagic: Boolean = false,
    ): List<RankedSource> = withContext(Dispatchers.IO) {
        if (sources.isEmpty()) return@withContext emptyList()
        val endByte = minOf(release.size - 1L, probeBytes - 1L)
        val expectedBytes = endByte + 1L
        val probeClient = client.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()

        coroutineScope {
            sources.map { source ->
                async {
                    withTimeoutOrNull(PROBE_TIMEOUT_MS) {
                        probeOne(probeClient, source, release.size, endByte, expectedBytes, requireZipMagic)
                    }
                }
            }.awaitAll().filterNotNull().sortedByDescending { it.bytesPerSec }
        }
    }

    private suspend fun probeOne(
        probeClient: OkHttpClient,
        source: DownloadSource,
        totalSize: Long,
        endByte: Long,
        expectedBytes: Long,
        requireZipMagic: Boolean,
    ): RankedSource? = coroutineScope {
        val request = Request.Builder()
            .url(source.url)
            .header("Accept-Encoding", "identity")
            .header("Range", "bytes=0-$endByte")
            .build()
        val call = probeClient.newCall(request)
        val cancelCall = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        val startedNs = System.nanoTime()
        try {
            call.execute().use { response ->
                if (response.code != 206) return@coroutineScope null
                val body = response.body ?: return@coroutineScope null
                if (body.contentType()?.type == "text") return@coroutineScope null
                val values = rangeHeader.matchEntire(response.header("Content-Range").orEmpty())?.groupValues
                    ?: return@coroutineScope null
                if (values[1].toLongOrNull() != 0L ||
                    values[2].toLongOrNull() != endByte ||
                    values[3].toLongOrNull() != totalSize
                ) return@coroutineScope null
                if (body.contentLength() >= 0L && body.contentLength() != expectedBytes) return@coroutineScope null

                val input = body.byteStream()
                val buf = ByteArray(32 * 1024)
                var readTotal = 0L
                val head = ByteArray(4)
                var headLen = 0
                while (true) {
                    ensureActive()
                    val count = input.read(buf)
                    if (count < 0) break
                    if (headLen < 4) {
                        val take = minOf(4 - headLen, count)
                        System.arraycopy(buf, 0, head, headLen, take)
                        headLen += take
                    }
                    readTotal += count
                    if (readTotal > expectedBytes) return@coroutineScope null
                }
                if (readTotal != expectedBytes) return@coroutineScope null
                if (requireZipMagic && totalSize >= 4L) {
                    if (headLen < 4 || !head.contentEquals(zipMagic)) return@coroutineScope null
                }
                val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
                RankedSource(source, readTotal * 1000L / elapsedMs)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            cancelCall.cancel()
        }
    }

    /**
     * 高速多源测速 + 多线程 HTTP 206 分片下载（自动断点续传、慢源降级切换与单流回退）。
     */
    suspend fun fetchAccelerated(
        release: Release,
        part: File,
        sources: List<DownloadSource>,
        requireZipMagic: Boolean = false,
        onProbing: suspend () -> Unit = {},
        onProgress: suspend (TransferProgress) -> Unit,
    ) = withContext(Dispatchers.IO) {
        require(sources.isNotEmpty())
        part.parentFile?.mkdirs()

        // 已完成下载（且无未完成分片清单）：直接校验，避免重复拉取。
        if (part.isFile && !chunkMetaFile(part).exists() && part.length() == release.size) {
            try {
                verifyBytes(part, release)
                val first = sources.first()
                onProgress(TransferProgress(release.size, 0L, first.isMirror, first.label, 0))
                return@withContext
            } catch (_: IntegrityError) {
                clearPartialFiles(part)
            }
        }

        // 小于并行阈值：按候选源顺序走单流续传。
        if (release.size < parallelThreshold) {
            fetchSequentialFromSources(release, part, sources, onProgress)
            return@withContext
        }

        // 多候选源时先并发测速优选；单源（直连）直接发起多线程分片。
        val ranked = if (sources.size > 1) {
            onProbing()
            probeAndRankSources(sources, release, requireZipMagic)
        } else {
            emptyList()
        }

        val orderedSources = if (ranked.isNotEmpty()) {
            val topSpeed = ranked.first().bytesPerSec
            // 将实测速率达到冠军 40% 以上的前 3 个节点作为主力并发池，其余保留作故障切换备份。
            val primary = ranked.filter { it.bytesPerSec * 10 >= topSpeed * 4 }.take(3).map { it.source }
            val backup = ranked.map { it.source }.filterNot { it in primary }
            primary to (primary + backup)
        } else {
            listOf(sources.first()) to sources
        }

        try {
            fetchParallel(
                release = release,
                part = part,
                primarySources = orderedSources.first,
                allSources = orderedSources.second,
                onProgress = onProgress,
            )
        } catch (_: RangeUnsupportedException) {
            // 服务器不支持 HTTP 206 Range：清理分片状态，平滑回退单流续传。
            chunkMetaFile(part).delete()
            part.delete()
            fetchSequentialFromSources(release, part, orderedSources.second, onProgress)
        }
    }

    private suspend fun fetchSequentialFromSources(
        release: Release,
        part: File,
        sources: List<DownloadSource>,
        onProgress: suspend (TransferProgress) -> Unit,
    ) {
        var lastError: IOException? = null
        for ((index, source) in sources.withIndex()) {
            currentCoroutineContext().ensureActive()
            try {
                fetchSequential(release, part, source.url) { done, bps ->
                    onProgress(TransferProgress(done, bps, source.isMirror, source.label, 1))
                }
                return
            } catch (e: IntegrityError) {
                clearPartialFiles(part)
                if (index == sources.lastIndex) throw e
                lastError = e
            } catch (e: IOException) {
                lastError = e
                if (index == sources.lastIndex) throw e
            }
        }
        throw lastError ?: IOException("No sources available")
    }

    private suspend fun fetchParallel(
        release: Release,
        part: File,
        primarySources: List<DownloadSource>,
        allSources: List<DownloadSource>,
        onProgress: suspend (TransferProgress) -> Unit,
    ) {
        val totalSize = release.size
        val chunkCount = ((totalSize + chunkSize - 1L) / chunkSize).toInt()

        // 恢复已有分片进度；若存在旧版单流半成品，无缝复用已完整落盘的前缀分片！
        val completed = LinkedHashSet<Int>()
        val existingMeta = readChunkCheckpoint(part, totalSize)
        if (existingMeta != null && existingMeta.chunkSize == chunkSize && part.isFile && part.length() == totalSize) {
            completed.addAll(existingMeta.completed)
        } else if (part.isFile && !chunkMetaFile(part).exists() && part.length() in 1L until totalSize) {
            val reusableChunks = (part.length() / chunkSize).toInt().coerceIn(0, chunkCount)
            for (i in 0 until reusableChunks) completed.add(i)
        } else if (part.isFile && part.length() != totalSize) {
            clearPartialFiles(part)
        }

        val initialDone = completed.sumOf { idx -> chunkLength(idx, chunkSize, totalSize) }
        val pending = ArrayDeque<Int>((0 until chunkCount).filter { it !in completed })

        if (pending.isEmpty()) {
            try {
                verifyBytes(part, release)
                chunkMetaFile(part).delete()
                val first = primarySources.first()
                onProgress(TransferProgress(totalSize, 0L, first.isMirror, first.label, 0))
                return
            } catch (e: IntegrityError) {
                clearPartialFiles(part)
                throw e
            }
        }

        // 分配并发工作协程：单主机最多 4 路，多镜像节点每节点 2 路（总计最多 6 路），避免触发单节点限流。
        val workerAssignments = if (primarySources.size == 1) {
            val count = minOf(singleHostStreams, maxTotalStreams, pending.size)
            List(count) { primarySources[0] }
        } else {
            buildList {
                for (round in 0 until streamsPerMirror) {
                    for (src in primarySources) {
                        if (size < maxTotalStreams && size < pending.size) add(src)
                    }
                }
            }
        }.ifEmpty { listOf(allSources.first()) }

        val stateMutex = Mutex()
        val progressMutex = Mutex()
        val bytesDone = AtomicLong(initialDone)
        val activeWorkers = AtomicInteger(workerAssignments.size)
        val speedMeter = SpeedMeter()
        val sourceFailures = HashMap<String, Int>()
        val demotedSources = HashSet<String>()
        var primaryUsed = workerAssignments.first()
        var lastReportMs = 0L

        // 预分配目标文件并先落盘初始分片表，确保中途暂停也能精确读取真实进度。
        RandomAccessFile(part, "rw").use { raf ->
            if (raf.length() != totalSize) raf.setLength(totalSize)
            writeChunkCheckpoint(part, totalSize, chunkSize, chunkCount, completed)
            val channel = raf.channel

            suspend fun pickHealthySource(preferred: DownloadSource): DownloadSource? = stateMutex.withLock {
                if (preferred.url !in demotedSources && (sourceFailures[preferred.url] ?: 0) < 3) {
                    return@withLock preferred
                }
                allSources.firstOrNull { it.url !in demotedSources && (sourceFailures[it.url] ?: 0) < 3 }
                    ?: allSources.firstOrNull { (sourceFailures[it.url] ?: 0) < 4 }
            }

            suspend fun hasAlternativeHealthySource(currentUrl: String): Boolean = stateMutex.withLock {
                allSources.any { it.url != currentUrl && it.url !in demotedSources && (sourceFailures[it.url] ?: 0) < 2 }
            }

            suspend fun reportProgress(source: DownloadSource, force: Boolean = false) {
                val nowMs = System.nanoTime() / 1_000_000L
                val shouldEmit = progressMutex.withLock {
                    if (!force && nowMs - lastReportMs < 250L) false
                    else {
                        lastReportMs = nowMs
                        true
                    }
                }
                if (shouldEmit) {
                    val done = bytesDone.get().coerceIn(0L, totalSize)
                    val bps = speedMeter.record(0L, nowMs)
                    onProgress(
                        TransferProgress(
                            bytesDone = done,
                            bytesPerSec = bps,
                            usingMirror = source.isMirror,
                            sourceLabel = source.label,
                            activeStreams = activeWorkers.get().coerceAtLeast(1),
                        )
                    )
                }
            }

            var fatalError: IOException? = null

            coroutineScope {
                val jobs = workerAssignments.map { initialSource ->
                    launch {
                        var currentSource = initialSource
                        try {
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val chunkIndex = stateMutex.withLock {
                                    if (pending.isEmpty()) null else pending.removeFirst()
                                } ?: break

                                val source = pickHealthySource(currentSource)
                                if (source == null) {
                                    stateMutex.withLock { pending.addFirst(chunkIndex) }
                                    break
                                }
                                currentSource = source

                                val start = chunkIndex.toLong() * chunkSize
                                val end = minOf(totalSize - 1L, start + chunkSize - 1L)
                                val expectedLen = end - start + 1L
                                var written = 0L

                                try {
                                    downloadChunk(
                                        channel = channel,
                                        url = source.url,
                                        start = start,
                                        end = end,
                                        totalSize = totalSize,
                                        canEvictOnStall = { hasAlternativeHealthySource(source.url) },
                                    ) { delta ->
                                        written += delta
                                        bytesDone.addAndGet(delta)
                                        speedMeter.record(delta)
                                        reportProgress(source)
                                    }
                                    if (written != expectedLen) throw IOException("Incomplete chunk $chunkIndex")
                                    stateMutex.withLock {
                                        completed.add(chunkIndex)
                                        primaryUsed = source
                                        writeChunkCheckpoint(part, totalSize, chunkSize, chunkCount, completed)
                                    }
                                    reportProgress(source)
                                } catch (e: RangeUnsupportedException) {
                                    if (written > 0L) bytesDone.addAndGet(-written)
                                    throw e
                                } catch (e: SlowSourceException) {
                                    if (written > 0L) bytesDone.addAndGet(-written)
                                    stateMutex.withLock {
                                        demotedSources.add(source.url)
                                        pending.addFirst(chunkIndex)
                                    }
                                } catch (e: IOException) {
                                    currentCoroutineContext().ensureActive()
                                    if (written > 0L) bytesDone.addAndGet(-written)
                                    val exhausted = stateMutex.withLock {
                                        val count = (sourceFailures[source.url] ?: 0) + 1
                                        sourceFailures[source.url] = count
                                        pending.addFirst(chunkIndex)
                                        allSources.none { (sourceFailures[it.url] ?: 0) < 4 }
                                    }
                                    if (exhausted) {
                                        fatalError = e
                                        throw e
                                    }
                                }
                            }
                        } finally {
                            activeWorkers.decrementAndGet()
                        }
                    }
                }
                jobs.joinAll()
            }

            if (completed.size < chunkCount) {
                throw fatalError ?: IOException("Parallel download incomplete (${completed.size}/$chunkCount)")
            }
            channel.force(false)
        }

        try {
            verifyBytes(part, release)
            chunkMetaFile(part).delete()
            onProgress(TransferProgress(totalSize, speedMeter.record(0L), primaryUsed.isMirror, primaryUsed.label, 0))
        } catch (error: IntegrityError) {
            clearPartialFiles(part)
            throw error
        }
    }

    private suspend fun downloadChunk(
        channel: FileChannel,
        url: String,
        start: Long,
        end: Long,
        totalSize: Long,
        canEvictOnStall: suspend () -> Boolean,
        onBytes: suspend (Long) -> Unit,
    ) = coroutineScope {
        val expectedLen = end - start + 1L
        val request = Request.Builder()
            .url(url)
            .header("Accept-Encoding", "identity")
            .header("Range", "bytes=$start-$end")
            .build()
        val call = client.newCall(request)
        val cancelCall = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            call.execute().use { response ->
                if (response.code == 200) throw RangeUnsupportedException()
                if (response.code != 206) throw IOException("HTTP ${response.code}")
                val body = response.body ?: throw IOException("Empty body")
                if (body.contentType()?.type == "text") throw IOException("Expected an APK")
                val values = rangeHeader.matchEntire(response.header("Content-Range").orEmpty())
                    ?.groupValues ?: throw IOException("Missing Content-Range")
                if (values[1].toLongOrNull() != start ||
                    values[2].toLongOrNull() != end ||
                    values[3].toLongOrNull() != totalSize
                ) throw IOException("Range mismatch")
                if (body.contentLength() >= 0L && body.contentLength() != expectedLen) {
                    throw IOException("Length mismatch")
                }

                val input = body.byteStream()
                val buffer = ByteArray(IO_BUFFER_BYTES)
                var writePos = start
                var chunkWritten = 0L
                val startedMs = System.nanoTime() / 1_000_000L
                var lastStallCheckMs = startedMs

                while (true) {
                    ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (chunkWritten + count > expectedLen) throw IOException("Excess bytes")
                    val byteBuf = ByteBuffer.wrap(buffer, 0, count)
                    while (byteBuf.hasRemaining()) {
                        writePos += channel.write(byteBuf, writePos)
                    }
                    chunkWritten += count
                    onBytes(count.toLong())

                    val nowMs = System.nanoTime() / 1_000_000L
                    if (nowMs - lastStallCheckMs >= 1_500L) {
                        lastStallCheckMs = nowMs
                        val elapsedMs = nowMs - startedMs
                        if (elapsedMs >= STALL_GRACE_MS && chunkWritten * 1000L / elapsedMs < STALL_MIN_BPS) {
                            if (canEvictOnStall()) throw SlowSourceException()
                        }
                    }
                }
                if (chunkWritten != expectedLen) throw IOException("Incomplete chunk")
            }
        } finally {
            cancelCall.cancel()
        }
    }

    private suspend fun fetchSequential(
        release: Release,
        part: File,
        url: String,
        progress: suspend (Long, Long) -> Unit,
    ) = withContext(Dispatchers.IO) {
        if (part.length() > release.size && !part.delete()) throw IOException()
        val speedMeter = SpeedMeter()
        var reset = false
        while (part.length() < release.size) {
            ensureActive()
            val offset = part.length()
            val request = Request.Builder().url(url).header("Accept-Encoding", "identity").apply {
                if (offset > 0) header("Range", "bytes=$offset-")
            }.build()
            val call = client.newCall(request)
            val cancelCall = launch(start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { call.cancel() }
            }
            try {
                call.execute().use { response ->
                    if (response.code == 416 && !reset && offset > 0) {
                        if (!part.delete()) throw IOException()
                        reset = true
                        return@use
                    }
                    val body = response.body ?: throw IOException()
                    val append = response.code == 206
                    val first = if (append) offset else 0L
                    val end = when (response.code) {
                        200 -> release.size
                        206 -> {
                            val values = rangeHeader.matchEntire(response.header("Content-Range").orEmpty())
                                ?.groupValues ?: throw IOException("Missing Content-Range")
                            val last = values[2].toLongOrNull() ?: throw IOException()
                            if (values[1].toLongOrNull() != offset || last !in offset until release.size ||
                                values[3].toLongOrNull() != release.size
                            ) throw IOException("Range mismatch")
                            last + 1
                        }
                        else -> throw IOException("HTTP ${response.code}")
                    }
                    if (body.contentLength() >= 0 && body.contentLength() != end - first)
                        throw IOException("Length mismatch")
                    if (body.contentType()?.type == "text") throw IOException("Expected an APK")
                    FileOutputStream(part, append).use { out ->
                        val input = body.byteStream()
                        val buffer = ByteArray(IO_BUFFER_BYTES)
                        var total = first
                        while (true) {
                            ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (total + count > end) throw IOException("Excess bytes")
                            out.write(buffer, 0, count)
                            total += count
                            val bps = speedMeter.record(count.toLong())
                            progress(total, bps)
                        }
                        if (total != end) throw IOException("Incomplete response")
                    }
                }
            } finally {
                cancelCall.cancel()
            }
        }
        try {
            verifyBytes(part, release)
        } catch (error: IntegrityError) {
            clearPartialFiles(part)
            throw error
        }
    }
}
