@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
package com.cloudscrape.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cloudscrape.app.R
import com.cloudscrape.app.data.*
import com.cloudscrape.app.ui.theme.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import kotlinx.coroutines.launch

@Composable fun Stats(ok: Int,skipped: Int,failed: Int) {
    FlowRow(horizontalArrangement=Arrangement.spacedBy(CloudSpace.sm),verticalArrangement=Arrangement.spacedBy(CloudSpace.xs)) {
        Pill(stringResource(R.string.label_done)+" $ok",mint)
        Pill(stringResource(R.string.label_skipped)+" $skipped",muted)
        Pill(stringResource(R.string.label_failed)+" $failed",if (failed>0) danger else muted)
    }
}
@Composable private fun BackupPanel(vm:LibraryViewModel,s:State) {
    HistoryBackupCard(vm, s, stringResource(R.string.history_backup))
}

// 两个页面复用同一组备份控件，保留原来的账号范围、授权条件和操作回调。
@Composable internal fun HistoryBackupCard(vm: LibraryViewModel, s: State, title: String) {
    val drive=s.profile?.drive
    var target by rememberSaveable { mutableStateOf("") }
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri!=null) vm.exportHistory(uri,target)
    }
    val import=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri!=null) vm.importHistory(uri,target)
    }
    Column(
        Modifier.fillMaxWidth().clip(CloudShape.group).background(surface)
            .border(CloudSize.cardBorder, cloud.cardBorder, CloudShape.group)
            .padding(CloudSpace.cardPadding),
        verticalArrangement=Arrangement.spacedBy(CloudSpace.sm)
    ) {
        FlowRow(verticalArrangement=Arrangement.spacedBy(CloudSpace.sm),horizontalArrangement=Arrangement.spacedBy(CloudSpace.sm)) {
            Glyph(Icons.Outlined.CloudSync,blue)
            Strong(title)
            if (!s.folderSource && drive!=null) Pill(stringResource(when(s.sync) {
                SyncStatus.IDLE -> R.string.backup_idle
                SyncStatus.CHECKING -> R.string.backup_check
                SyncStatus.AVAILABLE -> R.string.backup_available
                SyncStatus.PENDING -> R.string.backup_pending
                SyncStatus.SYNCING -> R.string.backup_upload
                SyncStatus.SYNCED -> R.string.backup_synced
                SyncStatus.FAILED -> R.string.backup_failed
            }),when(s.sync) {
                SyncStatus.FAILED,SyncStatus.AVAILABLE -> amber
                SyncStatus.SYNCED -> mint
                else -> blue
            })
        }
        Hairline()
        if (drive==null) Sub(stringResource(R.string.backup_connect))
        else {
            if (!s.folderSource) {
                Sub(stringResource(R.string.backup_location)+"  /"+CloudJournal.DIRECTORY+"/")
                if (s.sync in listOf(SyncStatus.SYNCING,SyncStatus.CHECKING))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                s.syncError?.let { Text(it,color=cloud.warning.ink,style=CloudType.metadata) }
                FlowRow {
                    TextButton(onClick=vm::checkBackup,enabled=!s.busy && s.sync !in listOf(SyncStatus.CHECKING,SyncStatus.SYNCING)) {
                        Glyph(Icons.Outlined.CloudDownload,blue,18)
                        Text("  "+stringResource(R.string.cloud_restore))
                    }
                    if (s.sync==SyncStatus.FAILED) TextButton(onClick=vm::retryBackup,enabled=!s.busy) {
                        Text(stringResource(R.string.retry_sync))
                    }
                }
            } else Sub(stringResource(R.string.backup_offline))
            FlowRow(horizontalArrangement=Arrangement.spacedBy(CloudSpace.sm),verticalArrangement=Arrangement.spacedBy(CloudSpace.xs)) {
                SoftButton(onClick={ target=drive; export.launch("CloudScrape-history.json") },enabled=!s.busy) {
                    Text(stringResource(R.string.export_history),style=CloudType.filter)
                }
                SoftButton(onClick={ target=drive; import.launch(arrayOf("application/json","text/*","application/octet-stream")) },enabled=!s.busy) {
                    Text(stringResource(R.string.import_history),style=CloudType.filter)
                }
            }
            Sub(stringResource(R.string.history_scope))
        }
    }
}

@Composable private fun HistoryCard(
    summary: HistorySummary, time: String, enabled: Boolean, detail: () -> Unit, rollback: () -> Unit
) {
    val b = summary.batch
    val folder = b.path.trimEnd('/').substringAfterLast('/').ifBlank { stringResource(R.string.history_root) }
    val (label, tone) = when (b.status) {
        "DONE" -> R.string.label_complete to mint
        "PARTIAL" -> R.string.label_partial to amber
        "UNDONE" -> R.string.history_reverted to muted
        else -> R.string.label_interrupted to amber
    }
    Block(Modifier.clip(shape).clickable(enabled=enabled,onClick=detail)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(CloudSpace.sm)) {
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(CloudSpace.xs)) {
                Text(time,style=CloudType.batchTime)
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(CloudSpace.xs)) {
                    FolderIcon(CloudSize.iconSmall)
                    Text(folder,style=CloudType.path,color=cloud.body,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            Pill(stringResource(label),tone)
        }
        FlowRow(horizontalArrangement=Arrangement.spacedBy(CloudSpace.sm),
            verticalArrangement=Arrangement.spacedBy(CloudSpace.xs)) {
            val success = stringResource(R.string.history_success,b.changed)
            Text(success,style=CloudType.count,color=cloud.success.ink)
            if (summary.folderSuccess > 0) {
                Text(stringResource(R.string.history_folders,summary.folderSuccess),style=CloudType.metadata,color=cloud.body)
            }
            Text("·",style=CloudType.count,color=muted)
            Text(stringResource(R.string.history_skipped,b.skipped),style=CloudType.count,color=cloud.body)
            Text("·",style=CloudType.count,color=muted)
            Text(stringResource(R.string.history_failed,b.failed),style=CloudType.count,
                color=if (b.failed>0) cloud.danger.ink else cloud.body)
        }
        Column(Modifier.fillMaxWidth().background(cloud.inset,CloudShape.input).padding(CloudSpace.md),
            verticalArrangement=Arrangement.spacedBy(CloudSpace.sm)) {
            if (b.failed > 0 || summary.failure != null) {
                val why = summary.failure?.takeIf { it.isNotBlank() } ?: stringResource(R.string.history_generic)
                Text(stringResource(R.string.history_error,why),style=CloudType.metadata,
                    color=cloud.danger.ink,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            if (summary.lines.isEmpty()) Sub(stringResource(R.string.history_nodata))
            val folderDescription = stringResource(R.string.label_folder)
            summary.lines.forEach { line ->
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(CloudSpace.xs)) {
                    if (line.folder) {
                        Box(Modifier.semantics { contentDescription = folderDescription }) { FolderIcon(CloudSize.iconSmall) }
                    } else Glyph(Icons.AutoMirrored.Outlined.InsertDriveFile,muted,18,stringResource(R.string.file_type))
                    Text(if (line.generated) stringResource(R.string.history_created) else line.oldName,
                        Modifier.weight(1f),style=CloudType.metadata,color=cloud.body,
                        maxLines=1,overflow=TextOverflow.Ellipsis)
                    Glyph(Icons.AutoMirrored.Outlined.ArrowForward,muted,16)
                    Text(line.newName,Modifier.weight(1.12f),style=CloudType.filter,
                        color=when(line.status) {
                            "FAILED", "UNDO_FAILED" -> cloud.danger.ink
                            "SKIPPED", "PENDING" -> muted
                            else -> cloud.text
                        },maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            if (summary.count > 3) Text(pluralStringResource(R.plurals.history_more,summary.count - 3,summary.count - 3),
                style=CloudType.metadata,color=cloud.brand.ink)
        }
        FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
            TextButton(onClick=detail,enabled=enabled) {
                Text(stringResource(R.string.history_details),style=CloudType.filter)
                Glyph(Icons.Outlined.ChevronRight,LocalContentColor.current,18)
            }
            if (summary.canUndo) SoftButton(onClick=rollback,enabled=enabled) {
                Glyph(Icons.AutoMirrored.Outlined.Undo,LocalContentColor.current,18)
                Spacer(Modifier.width(CloudSpace.xs))
                Text(stringResource(R.string.history_undo))
            }
        }
    }
}

@Composable fun HistoryScreen(vm: LibraryViewModel,s: State,wide: Boolean) {
    val history by vm.history.collectAsStateWithLifecycle()
    val drive = s.profile?.drive
    val all = remember(history,drive) { history.filter { it.batch.drive == drive } }
    var filter by rememberSaveable(drive) { mutableIntStateOf(0) }
    val list = remember(all, filter) {
        when (filter) {
            1 -> all.filter { it.batch.status == "DONE" }
            2 -> all.filter { it.batch.status == "PARTIAL" || it.batch.status == "RUNNING" }
            3 -> all.filter { it.batch.status == "UNDONE" }
            else -> all
        }
    }
    val totalOrganized = remember(all) { all.sumOf { it.batch.changed } }
    var request by remember(drive) { mutableStateOf<BatchEntity?>(null) }
    LazyVerticalGrid(GridCells.Fixed(if (wide) 2 else 1),
        contentPadding=PaddingValues(horizontal=CloudSpace.pageHorizontal,vertical=CloudSpace.xs),
        verticalArrangement=Arrangement.spacedBy(CloudSpace.cardGap),horizontalArrangement=Arrangement.spacedBy(CloudSpace.cardGap)) {
        if (all.isNotEmpty()) {
            item(span={ GridItemSpan(maxLineSpan) }, contentType = "stats") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CloudSpace.cardGap)) {
                    Block(Modifier.weight(1f)) {
                        Sub(stringResource(R.string.history_stats_batches))
                        Text("${all.size}", style = CloudType.pageTitle, color = cloud.text)
                    }
                    Block(Modifier.weight(1f)) {
                        Sub(stringResource(R.string.history_stats_items))
                        Text("$totalOrganized", style = CloudType.pageTitle, color = blue)
                    }
                }
            }
        }
        item(span={ GridItemSpan(maxLineSpan) }, contentType = "backup") { BackupPanel(vm,s) }
        if (all.isNotEmpty()) {
            item(span={ GridItemSpan(maxLineSpan) }, contentType = "filters") {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm)
                ) {
                    listOf(
                        R.string.history_filter_all, R.string.history_filter_done,
                        R.string.history_filter_partial, R.string.history_filter_undone
                    ).forEachIndexed { idx, resId ->
                        Choice(filter == idx, { filter = idx }, { Text(stringResource(resId), style = CloudType.filter) })
                    }
                }
            }
        }
        if (list.isEmpty()) item(span={ GridItemSpan(maxLineSpan) }, contentType = "empty") {
            Empty(Icons.Outlined.History,stringResource(R.string.label_no_changes_yet),stringResource(R.string.label_only_batches_for_the_current_drive_appear_here))
        }
        items(list,key={ it.batch.id }, contentType = { "batch" }) { summary ->
            val b = summary.batch
            val formattedTime = remember(b.time) { formatTimestamp(b.time) }
            HistoryCard(summary,formattedTime,!s.busy,
                detail={ vm.detail(b) }, rollback={ request=b })
        }
    }
    request?.let { b ->
        val path = b.path.ifBlank { stringResource(R.string.history_root) }
        Confirm(stringResource(R.string.history_undo_title),
            stringResource(R.string.history_undo_summary,formatTimestamp(b.time),path,
                stringResource(R.string.label_files_are_verified_by_id_conflicts_and_newer_edi)),
            { request=null }) { vm.rollback(b) }
    }
}

@Composable fun BatchSheet(vm: LibraryViewModel,s: State) {
    val b = s.batch ?: return
    var confirm by remember { mutableStateOf(false) }
    var retry by remember { mutableStateOf<ChangeEntity?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val undoCount=s.changes.count { !it.generated && it.status in listOf("DONE","UNDO_FAILED") }
    val canUndo = b.status!="UNDONE" && (undoCount>0 || s.changes.any { !it.generated && it.status in listOf("PENDING","FAILED") })
    ModalBottomSheet(shape=CloudShape.sheet,containerColor=cloud.dialog,tonalElevation=CloudSize.surfaceElevation,onDismissRequest={ vm.detail(null) },sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal=CloudSpace.sheetPadding,vertical=CloudSpace.sm),verticalArrangement=Arrangement.spacedBy(CloudSpace.cardGap)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Strong(stringResource(R.string.label_batch_details),Modifier.weight(1f))
                Symbol(Icons.Outlined.DeleteOutline,stringResource(R.string.delete_batch),danger) { if (!s.busy) deleting=true }
                Symbol(Icons.Outlined.Close,stringResource(R.string.label_close_2)) { vm.detail(null) }
            }
            Sub(b.path)
            if (b.status == "UNDONE") Pill(stringResource(R.string.label_undone)+" · "+b.changed,mint) else Stats(b.changed,b.skipped,b.failed)
            LazyColumn(Modifier.weight(1f,fill=false),verticalArrangement=Arrangement.spacedBy(CloudSpace.md)) {
                items(s.changes,key={ it.key }, contentType = { "change" }) { row ->
                    Column(Modifier.fillMaxWidth().clip(CloudShape.input).background(cloud.inset).border(CloudSize.hairline, cloud.cardBorder, CloudShape.input).padding(CloudSpace.md),verticalArrangement=Arrangement.spacedBy(CloudSpace.xs)) {
                        Pill(stringResource(if (row.folder) R.string.label_folder else R.string.file_type),if (row.folder) blue else muted)
                        if (!row.generated) Sub(row.oldName)
                        Text("→ "+(if (row.path.isBlank()) "" else row.path+"/")+row.newName,style=CloudType.targetName,color=cloud.brand.ink)
                        if (!row.generated && row.oldParent != row.newParent) Sub(stringResource(R.string.label_source_and_destination_recorded))
                        when (row.status) {
                            "UNDONE" -> Pill(stringResource(R.string.label_undone),mint)
                            "CREATED" -> Pill(stringResource(R.string.label_created_kept_on_undo))
                            "DONE" -> Pill(stringResource(R.string.label_done_2),mint)
                            "SKIPPED" -> Sub(stringResource(R.string.label_skipped_2)+" · "+row.error)
                            else -> {
                                Text(row.error.ifBlank { stringResource(R.string.label_interrupted) },color=cloud.danger.ink)
                                TextButton(onClick={ retry=row },enabled=!s.busy) { Text(stringResource(R.string.label_retry_file)) }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().navigationBarsPadding(),
                horizontalArrangement=Arrangement.spacedBy(CloudSpace.md)) {
                Button(onClick=vm::finishResult,enabled=!s.busy,shape=CloudShape.button,
                    modifier=Modifier.weight(1f).heightIn(min=CloudSize.minButtonHeight),
                    colors=ButtonDefaults.buttonColors(containerColor=blue,contentColor=cloud.onBrand)) {
                    Text(stringResource(R.string.label_confirm),style=CloudType.button)
                }
                if (canUndo) SoftButton(onClick={ confirm=true },enabled=!s.busy,
                    modifier=Modifier.weight(1f).heightIn(min=CloudSize.minButtonHeight),
                    tint=cloud.danger.ink,background=cloud.danger.container) {
                    Glyph(Icons.AutoMirrored.Outlined.Undo,cloud.danger.ink,20)
                    Spacer(Modifier.width(CloudSpace.sm))
                    Text(stringResource(R.string.result_undo),style=CloudType.button)
                }
            }
            Spacer(Modifier.height(CloudSpace.sm))
        }
    }
    if (deleting) Confirm(stringResource(R.string.history_delete),stringResource(R.string.history_delete_help),
        { deleting=false }) { vm.deleteHistory(b) }
    if (confirm) Confirm(if (undoCount>0) pluralStringResource(R.plurals.result_confirm,undoCount,undoCount)
        else stringResource(R.string.label_restore_original_paths),
        if (undoCount>0) stringResource(R.string.label_files_are_verified_by_id_conflicts_and_newer_edi)
        else stringResource(R.string.result_uncertain),
        { confirm=false }) { vm.rollback(b) }
    retry?.let { row -> Confirm(stringResource(R.string.label_retry_this_file),row.newName,{ retry=null }) { vm.rollback(b,row.key) } }
}
