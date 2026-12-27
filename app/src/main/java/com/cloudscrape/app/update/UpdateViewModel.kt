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
    val mirror: Boolean = false,
    val running: Boolean = false,
    val waiting: Boolean = false,
    val bytes: Long = 0,
    val ready: Boolean = false,
    val installing: Boolean = false,
    val autoInstall: Boolean = false,
    val error: Int? = null,
    val usingMirror: Boolean = false,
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
            mirror = prefs.getBoolean("updateMirror", false),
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
        val (ready, bytes) = withContext(Dispatchers.IO) {
            (files.apk(r).length() == r.size) to files.part(r).length()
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
        mutable.update {
            val wantAuto = (it.autoInstall || pendingDigest == r.digest) && failure == null && (active || ready)
            it.copy(
                ready = ready,
                bytes = if (ready) r.size else bytes,
                running = active,
                waiting = active && info?.state != WorkInfo.State.RUNNING,
                autoInstall = wantAuto,
                usingMirror = info?.progress?.getBoolean("mirror", it.mirror) ?: it.mirror,
                error = if (active || ready) null else failure ?: it.error
            )
        }
    }

    fun mirror(enabled: Boolean) {
        prefs.edit { putBoolean("updateMirror", enabled) }
        mutable.update { it.copy(mirror = enabled) }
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
                mutable.update { it.copy(release = release, bytes = 0, ready = false, autoInstall = false) }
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
        mutable.update { it.copy(running = true, waiting = true, autoInstall = autoInstall, error = null) }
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
                mutable.update { it.copy(running = false, waiting = false, autoInstall = false, error = R.string.up_failed) }
            }
        }
    }

    fun pause() {
        setAutoInstallDigest(null)
        mutable.update { it.copy(autoInstall = false) }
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
