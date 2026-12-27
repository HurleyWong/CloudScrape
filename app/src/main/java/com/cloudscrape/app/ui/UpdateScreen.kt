package com.cloudscrape.app.ui

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

@Composable
internal fun UpdateScreen(vm: UpdateViewModel = viewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val release = s.release
    val busy = s.checking || s.running || s.installing
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.packageManager.canRequestPackageInstalls()) vm.install { context.startActivity(it) }
        else vm.installFailed()
    }
    Block {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(CloudSize.minTouch).background(cloud.selected, CloudShape.fileIcon),
                contentAlignment = Alignment.Center) {
                Glyph(if (s.ready) Icons.Outlined.Verified else Icons.Outlined.SystemUpdate, blue, 26)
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
        }
        if (s.checking || s.installing) LinearProgressIndicator(Modifier.fillMaxWidth())
        s.error?.let { Text(stringResource(it), style = CloudType.path, color = cloud.danger.ink) }
        if (release != null && !s.checking) {
            if (release.notes.isNotBlank()) {
                Column(
                    Modifier.fillMaxWidth().background(cloud.inset, CloudShape.input).padding(CloudSpace.md),
                    verticalArrangement = Arrangement.spacedBy(CloudSpace.xs)
                ) {
                    Text(stringResource(R.string.up_changelog, release.version), style = CloudType.filter, color = cloud.brand.ink)
                    Text(release.notes, style = CloudType.metadata, color = cloud.body)
                }
            }
            val size = release.size
            when {
                s.ready -> {
                    Text(stringResource(if (s.installing) R.string.up_verify else R.string.up_ready),
                        style = CloudType.filter, color = cloud.success.ink)
                    Action(stringResource(R.string.up_install), Icons.Outlined.InstallMobile, !busy) {
                        if (context.packageManager.canRequestPackageInstalls()) {
                            vm.install { context.startActivity(it) }
                        } else runCatching {
                            permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                "package:${context.packageName}".toUri()))
                        }.onFailure { vm.installFailed() }
                    }
                    Sub(stringResource(R.string.up_permission))
                }
                else -> {
                    if (s.running || s.bytes > 0) {
                        val done = s.bytes.coerceIn(0L, size)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.up_progress, done / 1e6, size / 1e6, done * 100 / size),
                                Modifier.weight(1f), style = CloudType.count)
                            if (s.running && !s.waiting)
                                Pill(stringResource(if (s.usingMirror) R.string.up_proxy else R.string.up_direct))
                        }
                        LinearProgressIndicator(progress = { done.toFloat() / size }, Modifier.fillMaxWidth())
                    }
                    Sub(stringResource(when {
                        s.waiting -> R.string.up_wait
                        s.bytes == size && s.running -> R.string.up_verify
                        else -> R.string.up_continue
                    }))
                    if (s.running) SoftButton(vm::pause, Modifier.fillMaxWidth()) {
                        Glyph(Icons.Outlined.Pause, blue, 20)
                        Text(stringResource(R.string.up_pause))
                    } else Action(if (s.bytes > 0) stringResource(R.string.up_resume)
                        else stringResource(R.string.up_download, size / 1e6), Icons.Outlined.Download, onClick = vm::start)
                }
            }
        }
        if (!busy) {
            if (release == null) Action(stringResource(R.string.up_again), Icons.Outlined.Refresh, onClick = vm::checkNow)
            else TextButton(onClick = vm::checkNow, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.up_again))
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
