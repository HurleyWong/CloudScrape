package com.cloudscrape.app.update

import android.app.Application
import android.content.Intent
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.cloudscrape.app.BuildConfig
import com.cloudscrape.app.R
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.IOException

internal data class UpdateState(
    val release: Release? = null,
    val checking: Boolean = true,
    val mirror: Boolean = true,
    val running: Boolean = false,
    val waiting: Boolean = false,
    val probing: Boolean = false,
    val bytes: Long = 0,
    val speedBytesPerSec: Long = 0,
    val activeStreams: Int = 0,
    val sourceLabel: String = "",
    val ready: Boolean = false,
    val installing: Boolean = false,
    val autoInstall: Boolean = false,
    val error: Int? = null,
    val usingMirror: Boolean = true,
) {
    val shouldAutoLaunchInstaller: Boolean
        get() = ready && autoInstall && !installing && !checking
}

internal class UpdateViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("ui", 0)
    private val files = UpdateFiles(app)
    private val manager = WorkManager.getInstance(app)
    private val work = manager.getWorkInfosForUniqueWorkFlow(UPDATE_WORK)
    private val mutable = MutableStateFlow(
        UpdateState(
            mirror = prefs.getBoolean("updateMirror", true),
            autoInstall = prefs.getString("autoInstallDigest", null) != null,
        )
    )
    val state = mutable.asStateFlow()

    private fun setAutoInstallDigest(digest: String?) {
        prefs.edit {
            if (digest == null) remove("autoInstallDigest") else putString("autoInstallDigest", digest)
        }
    }

    init {
        viewModelScope.launch {
            val cached = withContext(Dispatchers.IO) { files.cached() }
            mutable.update { it.copy(release = cached) }
            val initial = work.first()
            display(initial)
            if (!state.value.running && !state.value.ready) checkNow()
            else mutable.update { it.copy(checking = false) }
            work.collect { display(it) }
        }
    }

    private suspend fun display(list: List<WorkInfo>) {
        val r = state.value.release ?: return
        val info = list.firstOrNull { r.digest in it.tags && !it.state.isFinished }
            ?: list.firstOrNull { r.digest in it.tags }
        val active = info != null && !info.state.isFinished
        val runningNow = active && info?.state == WorkInfo.State.RUNNING
        val (ready, diskBytes) = withContext(Dispatchers.IO) {
            (files.apk(r).length() == r.size) to files.downloadedBytes(r)
        }
        if (r != state.value.release) return
        val failure = if (info?.state == WorkInfo.State.FAILED) when (info.outputData.getString("error")) {
            "space" -> R.string.up_space
            "integrity" -> R.string.up_integrity
            "integrity_sig" -> R.string.up_integrity_sig
            "integrity_archive" -> R.string.up_integrity_archive
            "integrity_ver" -> R.string.up_integrity_ver
            else -> R.string.up_failed
        } else null
        if (failure != null) setAutoInstallDigest(null)
        val pendingDigest = prefs.getString("autoInstallDigest", null)
        val progress = info?.progress
        val hasProgressBytes = runningNow && progress != null && progress.keyValueMap.containsKey("bytes")
        val liveBytes = if (hasProgressBytes) {
            progress!!.getLong("bytes", diskBytes).coerceIn(0L, r.size)
        } else {
            diskBytes
        }
        val liveSpeed = if (runningNow) progress?.getLong("speed", 0L)?.coerceAtLeast(0L) ?: 0L else 0L
        val liveProbing = runningNow && (progress?.getBoolean("probing", false) == true)
        val liveStreams = if (runningNow) progress?.getInt("streams", 0)?.coerceAtLeast(0) ?: 0 else 0
        val liveSource = if (runningNow) progress?.getString("source").orEmpty() else ""

        mutable.update {
            val wantAuto = (it.autoInstall || pendingDigest == r.digest) && failure == null && (active || ready)
            it.copy(
                ready = ready,
                bytes = if (ready) r.size else liveBytes,
                speedBytesPerSec = if (ready) 0L else liveSpeed,
                probing = !ready && liveProbing,
                activeStreams = if (ready) 0 else liveStreams,
                sourceLabel = if (ready) "" else liveSource,
                running = active,
                waiting = active && !runningNow,
                autoInstall = wantAuto,
                usingMirror = progress?.getBoolean("mirror", it.mirror) ?: it.mirror,
                error = if (active || ready) null else failure ?: it.error
            )
        }
    }

    fun mirror(enabled: Boolean) {
        prefs.edit { putBoolean("updateMirror", enabled) }
        mutable.update { it.copy(mirror = enabled) }
    }

    /** 下载中若正在走慢速直连，可一键切换至多节点镜像加速且完整保留已下分片。 */
    fun switchToMirror() {
        val s = state.value
        val release = s.release ?: return
        if (s.mirror || s.ready || s.checking || s.installing) return
        prefs.edit { putBoolean("updateMirror", true) }
        setAutoInstallDigest(release.digest)
        mutable.update {
            it.copy(
                mirror = true,
                usingMirror = true,
                running = true,
                waiting = true,
                probing = true,
                speedBytesPerSec = 0L,
                activeStreams = 0,
                autoInstall = true,
                error = null,
            )
        }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    manager.enqueueUniqueWork(
                        UPDATE_WORK, ExistingWorkPolicy.REPLACE,
                        downloadRequest(release, mirror = true)
                    ).result.get()
                }
            } catch (e: Exception) {
                setAutoInstallDigest(null)
                mutable.update {
                    it.copy(
                        running = false,
                        waiting = false,
                        probing = false,
                        autoInstall = false,
                        error = R.string.up_failed,
                    )
                }
            }
        }
    }

    fun checkNow() {
        val s = state.value
        if (s.running || s.installing) return
        setAutoInstallDigest(null)
        mutable.update { it.copy(checking = true, autoInstall = false, error = null) }
        viewModelScope.launch {
            try {
                val release = withContext(Dispatchers.IO) {
                    val candidate = latestRelease(s.mirror)
                    // A stale mirror must not discard a newer verified or partial download.
                    require(s.release?.newerThan(candidate.version) != true)
                    candidate.takeIf { it.newerThan(BuildConfig.VERSION_NAME) }
                }
                withContext(Dispatchers.IO) { files.retain(release) }
                mutable.update {
                    it.copy(
                        release = release,
                        bytes = 0,
                        speedBytesPerSec = 0L,
                        probing = false,
                        activeStreams = 0,
                        sourceLabel = "",
                        ready = false,
                        autoInstall = false,
                    )
                }
                display(work.first())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutable.update {
                    it.copy(error = when (e) {
                        is RateLimit -> R.string.up_limit
                        is IOException -> R.string.up_offline
                        else -> R.string.up_invalid
                    })
                }
            } finally {
                mutable.update { it.copy(checking = false) }
            }
        }
    }

    fun start(autoInstall: Boolean = true) {
        val s = state.value
        val release = s.release ?: return
        if (s.running || s.checking || s.ready) return
        setAutoInstallDigest(if (autoInstall) release.digest else null)
        mutable.update {
            it.copy(
                running = true,
                waiting = true,
                probing = s.mirror,
                speedBytesPerSec = 0L,
                activeStreams = 0,
                autoInstall = autoInstall,
                error = null,
            )
        }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    manager.enqueueUniqueWork(
                        UPDATE_WORK, ExistingWorkPolicy.KEEP,
                        downloadRequest(release, s.mirror)
                    ).result.get()
                }
            } catch (e: Exception) {
                setAutoInstallDigest(null)
                mutable.update {
                    it.copy(
                        running = false,
                        waiting = false,
                        probing = false,
                        autoInstall = false,
                        error = R.string.up_failed,
                    )
                }
            }
        }
    }

    fun pause() {
        setAutoInstallDigest(null)
        mutable.update { it.copy(autoInstall = false, speedBytesPerSec = 0L, probing = false, activeStreams = 0) }
        manager.cancelUniqueWork(UPDATE_WORK)
    }

    fun consumeAutoInstall() {
        setAutoInstallDigest(null)
        mutable.update { it.copy(autoInstall = false) }
    }

    fun install(open: (Intent) -> Unit) {
        val r = state.value.release ?: return
        if (!state.value.ready || state.value.installing) return
        setAutoInstallDigest(null)
        mutable.update { it.copy(installing = true, autoInstall = false, error = null) }
        viewModelScope.launch {
            try {
                open(withContext(Dispatchers.IO) { files.installer(r) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: IntegrityError) {
                val msg = when (e.reason) {
                    IntegrityReason.SIGNATURE -> R.string.up_integrity_sig
                    IntegrityReason.ARCHIVE -> R.string.up_integrity_archive
                    IntegrityReason.VERSION -> R.string.up_integrity_ver
                    IntegrityReason.HASH -> R.string.up_integrity
                }
                mutable.update { it.copy(ready = false, bytes = 0, autoInstall = false, error = msg) }
            } catch (e: Exception) {
                installFailed()
            } finally {
                mutable.update { it.copy(installing = false) }
            }
        }
    }

    fun installFailed() {
        mutable.update { it.copy(autoInstall = false, error = R.string.up_no_installer) }
    }
}
