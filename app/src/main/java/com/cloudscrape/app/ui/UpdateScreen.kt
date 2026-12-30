package com.cloudscrape.app.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cloudscrape.app.BuildConfig
import com.cloudscrape.app.R
import com.cloudscrape.app.ui.theme.*
import com.cloudscrape.app.update.RELEASES
import com.cloudscrape.app.update.UpdateViewModel
import java.util.Locale

internal fun formatTransferSpeed(bytesPerSec: Long): String = when {
    bytesPerSec >= 1_048_576L -> String.format(Locale.US, "%.2f MB/s", bytesPerSec / 1_048_576.0)
    bytesPerSec >= 1_024L -> String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1_024.0)
    bytesPerSec > 0L -> "$bytesPerSec B/s"
    else -> ""
}

@Suppress("DEPRECATION")
private fun launchPackageInstaller(context: Context, intent: Intent) {
    val prepared = if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else intent
    runCatching { context.startActivity(prepared) }.getOrElse {
        val fallback = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            data = intent.data
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
        }
        context.startActivity(fallback)
    }
}

@Composable
internal fun UpdateScreen(vm: UpdateViewModel = viewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val release = s.release
    val busy = s.checking || s.running || s.installing

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.packageManager.canRequestPackageInstalls()) {
            vm.install { launchPackageInstaller(context, it) }
        } else {
            vm.installFailed()
        }
    }

    val triggerInstall: () -> Unit = {
        if (context.packageManager.canRequestPackageInstalls()) {
            vm.install { launchPackageInstaller(context, it) }
        } else {
            runCatching {
                permission.launch(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())
                )
            }.onFailure { vm.installFailed() }
        }
    }

    // 下载并校验完成后，自动直接调起系统应用安装器。
    LaunchedEffect(s.shouldAutoLaunchInstaller) {
        if (s.shouldAutoLaunchInstaller) {
            vm.consumeAutoInstall()
            triggerInstall()
        }
    }

    Block {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val badgeBg = if (s.ready) cloud.success.container else cloud.inset
            val badgeTint = if (s.ready) cloud.success.accent else blue
            Box(
                Modifier.size(CloudSize.minTouch)
                    .clip(CloudShape.fileIcon)
                    .background(badgeBg, CloudShape.fileIcon)
                    .border(CloudSize.hairline, cloud.cardBorder, CloudShape.fileIcon),
                contentAlignment = Alignment.Center
            ) {
                Glyph(if (s.ready) Icons.Outlined.Verified else Icons.Outlined.SystemUpdate, badgeTint, 24)
            }
            Spacer(Modifier.width(CloudSpace.md))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(CloudSpace.xs)) {
                Strong(when {
                    s.checking -> stringResource(R.string.up_checking)
                    release != null -> stringResource(R.string.up_new, release.version)
                    s.error != null -> stringResource(R.string.up_check)
                    else -> stringResource(R.string.up_latest)
                })
                Sub(stringResource(R.string.up_current, BuildConfig.VERSION_NAME))
            }
            if (!s.checking) {
                when {
                    s.ready -> Pill(stringResource(R.string.up_ready_badge), mint)
                    release != null -> Pill("v${release.version}", blue)
                    s.error == null -> Pill(stringResource(R.string.up_latest_badge), mint)
                }
            }
        }
        if (s.checking || s.installing) LinearProgressIndicator(Modifier.fillMaxWidth())
        s.error?.let { errRes ->
            OpenUiCallout(tone = cloud.danger) {
                Text(stringResource(errRes), style = CloudType.path, color = cloud.danger.ink)
            }
        }
        if (release != null && !s.checking) {
            if (release.notes.isNotBlank()) {
                OpenUiCallout(
                    tone = cloud.brand,
                    title = stringResource(R.string.up_changelog, release.version)
                ) {
                    ReleaseNotesMarkdown(markdown = release.notes, version = release.version)
                }
            }
            val size = release.size
            when {
                s.ready -> {
                    OpenUiCallout(tone = cloud.success) {
                        Text(
                            stringResource(if (s.installing) R.string.up_launching else R.string.up_ready),
                            style = CloudType.filter, color = cloud.success.ink
                        )
                    }
                    Action(stringResource(R.string.up_install), Icons.Outlined.InstallMobile, !busy, triggerInstall)
                    Sub(stringResource(R.string.up_permission))
                }
                else -> {
                    if (s.running || s.bytes > 0) {
                        val done = s.bytes.coerceIn(0L, size)
                        val speedText = remember(s.speedBytesPerSec) { formatTransferSpeed(s.speedBytesPerSec) }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm),
                        ) {
                            Text(
                                stringResource(R.string.up_progress, done / 1e6, size / 1e6, done * 100 / size),
                                Modifier.weight(1f), style = CloudType.count
                            )
                            if (s.running && !s.waiting) {
                                if (speedText.isNotEmpty() && !s.probing) {
                                    Text(speedText, style = CloudType.count, color = cloud.brand.ink)
                                }
                                val routeBadge = when {
                                    s.probing -> stringResource(R.string.up_probing_badge)
                                    s.activeStreams > 1 && s.usingMirror -> stringResource(R.string.up_proxy_multi, s.activeStreams)
                                    s.activeStreams > 1 -> stringResource(R.string.up_direct_multi, s.activeStreams)
                                    s.usingMirror -> stringResource(R.string.up_proxy)
                                    else -> stringResource(R.string.up_direct)
                                }
                                Pill(routeBadge, if (s.usingMirror) blue else cloud.meta)
                            }
                        }
                        if (s.probing && done == 0L) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(progress = { done.toFloat() / size }, Modifier.fillMaxWidth())
                        }
                    }
                    Sub(stringResource(when {
                        s.waiting -> R.string.up_wait
                        s.probing && s.running -> R.string.up_probing
                        s.bytes == size && s.running -> R.string.up_verify
                        else -> R.string.up_continue
                    }))
                    if (s.running) {
                        if (!s.mirror) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm),
                            ) {
                                SoftButton(
                                    onClick = vm::switchToMirror,
                                    modifier = Modifier.weight(1f),
                                    tint = cloud.brand.ink,
                                    background = cloud.brand.container,
                                ) {
                                    Glyph(Icons.Outlined.Bolt, cloud.brand.accent, 18)
                                    Spacer(Modifier.width(CloudSpace.xs))
                                    Text(stringResource(R.string.up_switch_mirror))
                                }
                                SoftButton(vm::pause, Modifier.weight(1f)) {
                                    Glyph(Icons.Outlined.Pause, cloud.text, 19)
                                    Spacer(Modifier.width(CloudSpace.xs))
                                    Text(stringResource(R.string.up_pause))
                                }
                            }
                        } else {
                            SoftButton(vm::pause, Modifier.fillMaxWidth()) {
                                Glyph(Icons.Outlined.Pause, cloud.text, 19)
                                Spacer(Modifier.width(CloudSpace.xs))
                                Text(stringResource(R.string.up_pause))
                            }
                        }
                    } else {
                        Action(
                            if (s.bytes > 0) stringResource(R.string.up_resume)
                            else stringResource(R.string.up_download, size / 1e6),
                            Icons.Outlined.Download
                        ) { vm.start(autoInstall = true) }
                    }
                }
            }
        }
        if (!busy) {
            if (release == null) {
                Action(stringResource(R.string.up_again), Icons.Outlined.Refresh, onClick = vm::checkNow)
            } else {
                TextButton(onClick = vm::checkNow, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.up_again))
                }
            }
        }
    }
    Block {
        Toggle(stringResource(R.string.up_mirror), s.mirror, !busy, vm::mirror)
        Sub(stringResource(R.string.up_hint))
        Hairline()
        TextButton(onClick = {
            val path = release?.let { "tag/v${it.version}" } ?: "latest"
            runCatching { uri.openUri("$RELEASES/$path") }.onFailure {
                Toast.makeText(context, "$RELEASES/$path", Toast.LENGTH_LONG).show()
            }
        }) {
            Glyph(Icons.AutoMirrored.Outlined.OpenInNew, blue, 18)
            Spacer(Modifier.width(CloudSpace.sm))
            Text(stringResource(R.string.up_notes))
        }
    }
}
