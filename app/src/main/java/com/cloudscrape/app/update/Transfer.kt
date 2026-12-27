package com.cloudscrape.app.update

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

internal enum class IntegrityReason(val code: String) {
    HASH("integrity"),
    ARCHIVE("integrity_archive"),
    VERSION("integrity_ver"),
    SIGNATURE("integrity_sig")
}

internal class IntegrityError(val reason: IntegrityReason = IntegrityReason.HASH) : IOException(reason.code)
private val range = Regex("""bytes (\d+)-(\d+)/(\d+)""")

internal fun verifyBytes(file: File, release: Release) {
    if (file.length() != release.size) throw IntegrityError(IntegrityReason.HASH)
    val hash = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(65536)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            hash.update(buffer, 0, count)
        }
    }
    if (hash.digest().joinToString("") { "%02x".format(it) } != release.digest) throw IntegrityError(IntegrityReason.HASH)
}

// Only a validated 206 may append. A full 200 always replaces the partial file.
internal class Transfer(private val client: OkHttpClient = updateClient) {
    suspend fun fetch(
        release: Release, part: File, url: String, progress: suspend (Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (part.length() > release.size && !part.delete()) throw IOException()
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
                            val values = range.matchEntire(response.header("Content-Range").orEmpty())
                                ?.groupValues ?: throw IOException("Missing Content-Range")
                            val last = values[2].toLongOrNull() ?: throw IOException()
                            if (values[1].toLongOrNull() != offset || last !in offset until release.size ||
                                values[3].toLongOrNull() != release.size) throw IOException("Range mismatch")
                            last + 1
                        }
                        else -> throw IOException("HTTP ${response.code}")
                    }
                    if (body.contentLength() >= 0 && body.contentLength() != end - first)
                        throw IOException("Length mismatch")
                    if (body.contentType()?.type == "text") throw IOException("Expected an APK")
                    FileOutputStream(part, append).use { out ->
                        val input = body.byteStream()
                        val buffer = ByteArray(65536)
                        var total = first
                        while (true) {
                            ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (total + count > end) throw IOException("Excess bytes")
                            out.write(buffer, 0, count)
                            total += count
                            progress(total)
                        }
                        if (total != end) throw IOException("Incomplete response")
                    }
                }
            } finally { cancelCall.cancel() }
        }
        try { verifyBytes(part, release) } catch (error: IntegrityError) {
            part.delete()
            throw error
        }
    }
}
