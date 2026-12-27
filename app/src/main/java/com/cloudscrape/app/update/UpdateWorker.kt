package com.cloudscrape.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.net.ConnectivityManager
import android.system.ErrnoException
import android.system.OsConstants
import android.os.SystemClock
import androidx.core.content.FileProvider
import androidx.work.*
import com.cloudscrape.app.BuildConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.jar.JarFile

internal fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** Fallback for Android OEM ROMs where getPackageArchiveInfo omits signingInfo. */
internal fun jarSignerDigests(file: File): Set<String> = runCatching {
    JarFile(file, true).use { jar ->
        val manifest = jar.getJarEntry("AndroidManifest.xml") ?: return emptySet()
        jar.getInputStream(manifest).use { input ->
            val buf = ByteArray(16384)
            while (input.read(buf) >= 0) { /* drain to trigger JAR signature verification */ }
        }
        val certs = manifest.certificates?.toList()
            ?: manifest.codeSigners?.mapNotNull { it.signerCertPath?.certificates?.firstOrNull() }
            ?: emptyList()
        certs.mapTo(linkedSetOf()) { sha256Hex(it.encoded) }
    }
}.getOrDefault(emptySet())

internal const val UPDATE_WORK = "cloudscrape.apk"
private val writer = Mutex()

internal class UpdateFiles(private val app: Context) {
    private val root = File(app.filesDir, "updates")
    private val ready = File(root, "ready")
    private val metadata = File(root, "release.json")
    fun part(r: Release) = File(root, "${r.digest}.apk")
    fun apk(r: Release) = File(ready, "${r.digest}.apk")
    fun cached(): Release? = runCatching {
        Json.decodeFromString<Release>(metadata.readText()).takeIf { it.newerThan(BuildConfig.VERSION_NAME) }
    }.getOrNull()

    // A successful in-place upgrade leaves the previous APK behind until first launch.
    suspend fun clearInstalled() = writer.withLock {
        if (metadata.exists() && cached() == null) {
            root.deleteRecursively()
        }
    }

    // This directory is private, excluded from backups and only contains updater files.
    suspend fun retain(r: Release?) = writer.withLock {
        ready.mkdirs()
        if (r != null) {
            val tmp = File(root, "new.json")
            tmp.writeText(Json.encodeToString(r))
            if (!tmp.renameTo(metadata)) throw IOException()
        } else metadata.delete()
        for (dir in listOf(root, ready)) dir.listFiles()?.filter {
            it.extension == "apk" && it.nameWithoutExtension != r?.digest
        }?.forEach { it.delete() }
    }

    @Suppress("DEPRECATION")
    fun verifyPackage(r: Release, file: File) {
        val manager = app.packageManager
        // Combine GET_SIGNING_CERTIFICATES and GET_SIGNATURES to avoid AOSP/OEM bugs
        // (#159537841 / #243324820) where getPackageArchiveInfo returns null signingInfo.
        val flags = if (Build.VERSION.SDK_INT >= 28)
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        else PackageManager.GET_SIGNATURES
        fun PackageInfo.signerDigests(): Set<String> {
            val raw = buildList {
                if (Build.VERSION.SDK_INT >= 28) {
                    signingInfo?.let { info ->
                        val certs = if (info.hasMultipleSigners()) info.apkContentsSigners
                        else info.signingCertificateHistory
                        if (!certs.isNullOrEmpty()) addAll(certs)
                        else info.apkContentsSigners?.let(::addAll)
                    }
                }
                if (isEmpty()) signatures?.let(::addAll)
            }
            return raw.mapTo(linkedSetOf()) { sha256Hex(it.toByteArray()) }
        }
        fun PackageInfo.code() = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()
        val installed = manager.getPackageInfo(app.packageName, flags)
        val candidate = manager.getPackageArchiveInfo(file.absolutePath, flags)
            ?: throw IntegrityError(IntegrityReason.ARCHIVE)
        if (candidate.packageName != app.packageName || candidate.versionName != r.version ||
            candidate.code() <= installed.code()) throw IntegrityError(IntegrityReason.VERSION)
        val installedSigners = installed.signerDigests()
        val candidateSigners = candidate.signerDigests().ifEmpty { jarSignerDigests(file) }
        if (installedSigners.isEmpty() || candidateSigners != installedSigners) {
            throw IntegrityError(IntegrityReason.SIGNATURE)
        }
    }

    suspend fun installer(r: Release): Intent = writer.withLock {
        val file = apk(r)
        try {
            verifyBytes(file, r)
            verifyPackage(r, file)
        } catch (e: IntegrityError) {
            file.delete()
            throw e
        }
        Intent(Intent.ACTION_VIEW).setDataAndType(
            FileProvider.getUriForFile(app, "${app.packageName}.updates", file),
            "application/vnd.android.package-archive"
        )
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
    }
}

internal fun downloadRequest(r: Release, mirror: Boolean) =
    OneTimeWorkRequestBuilder<UpdateWorker>()
        .setInputData(workDataOf("release" to Json.encodeToString(r), "mirror" to mirror))
        .addTag(r.digest)
        // CONNECTED can require a successful system validation probe even when GitHub
        // is reachable. Test the real endpoint and back off on transport failures.
        .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.SECONDS)
        .build()

class UpdateWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        writer.withLock { download() }
    }

    private suspend fun download(): Result {
        val r = Json.decodeFromString<Release>(requireNotNull(inputData.getString("release")))
        val files = UpdateFiles(applicationContext)
        if (!r.newerThan(BuildConfig.VERSION_NAME) || files.cached() != r) return Result.failure()
        if (files.apk(r).exists()) return Result.success()
        val part = files.part(r)
        val network = applicationContext.getSystemService(ConnectivityManager::class.java)
        if (part.length() < r.size && network.activeNetwork == null) return Result.retry()
        val sources = if (inputData.getBoolean("mirror", false)) listOf(MIRROR + r.url, r.url) else listOf(r.url)
        val started = SystemClock.elapsedRealtime()
        var last = 0L
        for ((index, url) in sources.withIndex()) {
            currentCoroutineContext().ensureActive()
            try {
                Transfer().fetch(r, part, url) { done ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - last >= 400 || done == r.size) {
                        setProgress(workDataOf("bytes" to done, "mirror" to (url != r.url)))
                        last = now
                    }
                    // Yield before the regular WorkManager execution limit, retaining the partial APK.
                    if (now - started > 420_000 && done < r.size) throw SliceFinished()
                }
                currentCoroutineContext().ensureActive()
                files.verifyPackage(r, part)
                if (!part.renameTo(files.apk(r))) throw IOException()
                return Result.success()
            } catch (e: SliceFinished) {
                return Result.retry()
            } catch (e: IntegrityError) {
                part.delete()
                val retryable = e.reason == IntegrityReason.HASH || e.reason == IntegrityReason.ARCHIVE
                if (!retryable || index == sources.lastIndex) {
                    return Result.failure(workDataOf("error" to e.reason.code))
                }
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                if (generateSequence<Throwable>(e) { it.cause }.any {
                        it is ErrnoException && it.errno == OsConstants.ENOSPC
                    }) return Result.failure(workDataOf("error" to "space"))
                if (network.activeNetwork == null) return Result.retry()
                if (index == sources.lastIndex && runAttemptCount >= 4)
                    return Result.failure(workDataOf("error" to "network"))
            }
        }
        return Result.retry()
    }

    private class SliceFinished : Exception()
}
