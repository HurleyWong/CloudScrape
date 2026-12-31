@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
package com.cloudscrape.app.ui

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import kotlinx.coroutines.flow.first
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import com.cloudscrape.app.R
import com.cloudscrape.app.domain.*
import com.cloudscrape.app.ui.theme.*

@Composable fun Storage(s: State, settings: () -> Unit) {
    val p = s.profile
    val context = LocalContext.current
    val fraction = (p?.used?.toFloat() ?: 0f)/(p?.total ?: 1L).coerceAtLeast(1L)
    val (videoCount, folderCount) = remember(s.files) {
        var videos = 0
        var folders = 0
        for (f in s.files) {
            if (f.video) videos++
            else if (f.folder) folders++
        }
        videos to folders
    }
    Column(
        Modifier.fillMaxWidth().clip(CloudShape.group).background(surface)
            .border(CloudSize.cardBorder, cloud.cardBorder, CloudShape.group)
            .clickable(onClick = settings).padding(CloudSpace.cardPadding),
        verticalArrangement = Arrangement.spacedBy(CloudSpace.sm)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CloudSpace.md)) {
            Box(
                Modifier.size(CloudSize.avatar).clip(CloudShape.fileIcon)
                    .background(if (p?.avatar.isNullOrBlank() && !s.folderSource) cloud.selected else cloud.inset)
                    .border(CloudSize.hairline, cloud.cardBorder, CloudShape.fileIcon),
                contentAlignment = Alignment.Center
            ) {
                if (p?.avatar.isNullOrBlank()) {
                    when {
                        s.webDavSource -> Glyph(Icons.Outlined.Dns, blue, 22)
                        s.folderSource -> FolderIcon(CloudSize.icon)
                        else -> Glyph(Icons.Outlined.Cloud, blue, 23)
                    }
                } else AsyncImage(p?.avatar, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(CloudSpace.xs)) {
                Text(p?.name ?: stringResource(R.string.label_connect), style = CloudType.sectionTitle,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(CloudSpace.xs), verticalArrangement = Arrangement.spacedBy(CloudSpace.xs)) {
                    Pill(when {
                        s.webDavSource -> stringResource(R.string.webdav_connected)
                        s.folderSource -> stringResource(R.string.folder_access_granted)
                        p == null -> stringResource(R.string.label_sign_in)
                        else -> stringResource(R.string.label_alipan_connected)
                    }, if (p == null) muted else mint)
                    if (s.files.isNotEmpty()) {
                        MicroTag(stringResource(R.string.drive_video_summary, videoCount, folderCount), cloud.body, cloud.inset)
                    }
                }
            }
            Glyph(Icons.Outlined.ChevronRight)
        }
        if (p != null && p.total > 0) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm)) {
                Sub(Formatter.formatFileSize(context,p.used)+"  /  "+Formatter.formatFileSize(context,p.total), Modifier.weight(1f))
                Sub("${(fraction*100).toInt()}%")
            }
            CapacityBar(fraction)
        }
    }
}

@Composable fun DriveScreen(vm: LibraryViewModel,s: State,wide: Boolean,settings: ()->Unit,scan: ()->Unit) {
    var grid by rememberSaveable { mutableStateOf(false) }
    var videosOnly by rememberSaveable { mutableStateOf(false) }
    var showCreateFolder by rememberSaveable { mutableStateOf(false) }
    val query = s.find
    if (query != null && query.entered == null) {
        DriveSearchScreen(vm,s,query,settings,scan)
        return
    }
    val visibleFiles = remember(s.files, videosOnly) {
        if (videosOnly) s.files.filter { it.video || it.folder } else s.files
    }
    val hasVideos = remember(s.files) { s.files.any { it.video } }
    val favoriteIds = remember(s.favorites) { s.favorites.mapTo(hashSetOf()) { it.id } }
    val folder = s.here.id
    // Full-span rows are account (narrow only), path and the pinned sort bar.
    val headers = if (wide) 2 else 3
    var showSort by rememberSaveable(folder, s.account) { mutableStateOf(false) }
    if (showSort) {
        DriveSortSheet(s.sort, s.files, !s.busy, vm::changeSort) { showSort = false }
    }
    if (showCreateFolder) {
        CreateFolderDialog({ showCreateFolder = false }) { vm.createFolder(it) }
    }
    val ticket = s.directoryGeneration
    val bookmark = remember(folder, grid, ticket, headers) { vm.position(folder, grid) }
    val state = remember(folder, grid, ticket, headers) {
        val initial = bookmark?.resolve(s.files, headers)
        LazyGridState(initial?.firstVisibleItemIndex ?: 0, initial?.firstVisibleItemScrollOffset ?: 0)
    }
    var restored by remember(state) { mutableStateOf(bookmark == null) }
    val currentFiles by rememberUpdatedState(s.files)
    fun saveViewport() {
        if (!restored || state.layoutInfo.totalItemsCount == 0) return
        val index = state.firstVisibleItemIndex
        vm.rememberPosition(folder, grid, ticket, ScrollPosition(
            index, state.firstVisibleItemScrollOffset, headers, currentFiles.getOrNull(index - headers)?.id
        ))
    }
    fun openPath(path: List<CloudFile>) {
        if (s.busy) return
        saveViewport()
        vm.browse(path)
    }
    // Restore once after measurement. Later page emissions must not pull a scrolling user back.
    LaunchedEffect(state, folder, s.files.size, s.busy) {
        if (restored || s.busy || bookmark == null) return@LaunchedEffect
        val target = bookmark.resolve(s.files, headers)
        snapshotFlow { state.layoutInfo.totalItemsCount }.first { it >= headers + s.files.size }
        state.scrollToItem(target.firstVisibleItemIndex, target.firstVisibleItemScrollOffset)
        restored = true
    }
    DisposableEffect(state) { onDispose { saveViewport() } }
    fun returnOneLevel() {
        if (query?.entered == folder) {
            saveViewport()
            vm.returnToFind()
        } else openPath(s.crumbs.dropLast(1))
    }
    var backQueued by remember(folder, ticket) { mutableStateOf(false) }
    BackHandler(s.crumbs.size > 1) {
        if (s.busy) backQueued = true else returnOneLevel()
    }
    LaunchedEffect(backQueued, s.busy) {
        if (backQueued && !s.busy) {
            backQueued = false
            if (s.crumbs.size > 1) returnOneLevel()
        }
    }
    val account: @Composable () -> Unit = {
        Storage(s,settings)
        if (s.favorites.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(CloudSpace.sm)) {
                s.favorites.forEach { fav ->
                    AssistChip(shape=CloudShape.chip, border=BorderStroke(CloudSize.cardBorder, cloud.interactiveBorder), colors=AssistChipDefaults.assistChipColors(containerColor=surface),onClick={ openPath(listOf(s.crumbs.first(),CloudFile(fav.id,"",fav.name,true))) },
                        label={ Text(fav.name, style = CloudType.filter) },leadingIcon={ Glyph(Icons.Outlined.Star,amber,16) })
                }
            }
        }
    }
    Row(Modifier.fillMaxSize().padding(horizontal=CloudSpace.pageHorizontal),horizontalArrangement=Arrangement.spacedBy(CloudSpace.xl)) {
        if (wide) Column(Modifier.width(CloudSize.driveRail).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(CloudSpace.md)) {
            account()
            Block {
                Strong(stringResource(R.string.label_quick_access))
                Sub(stringResource(R.string.label_star_a_folder_to_open_it_here))
                TextButton(onClick=settings) { Text(stringResource(R.string.label_manage_accounts)) }
            }
        }
        Column(Modifier.weight(1f)) {
            PullToRefreshBox(
                isRefreshing = s.refreshing, onRefresh = vm::refreshFolder,
                modifier = Modifier.weight(1f).fillMaxWidth()
            ) {
                LazyVerticalGrid(if (grid) GridCells.Adaptive(CloudSize.gridCell) else GridCells.Fixed(1),state=state,
                    modifier=Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(if (grid) CloudSpace.sm else 0.dp),horizontalArrangement=Arrangement.spacedBy(CloudSpace.sm),
                    contentPadding=PaddingValues(bottom=CloudSpace.md)) {
                    if (!wide) item(span={ GridItemSpan(maxLineSpan) }) { Column { account() } }
                    item(span={ GridItemSpan(maxLineSpan) }) {
                        Column {
                            DriveSearchButton(!s.busy) { saveViewport(); vm.startFind() }
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                                val trail = rememberScrollState()
                                LaunchedEffect(s.here.id, trail.maxValue) {
                                    if (trail.maxValue != Int.MAX_VALUE) trail.scrollTo(trail.maxValue)
                                }
                                Row(Modifier.weight(1f).horizontalScroll(trail),verticalAlignment=Alignment.CenterVertically) {
                                    s.crumbs.forEachIndexed { i,f ->
                                        if (i!=0) Glyph(Icons.Outlined.ChevronRight,muted,18)
                                        Text(if (i==0) stringResource(R.string.label_files) else f.name,
                                            Modifier.clip(CloudShape.input).clickable(enabled=s.profile!=null) { openPath(s.crumbs.take(i+1)) }
                                                .sizeIn(minWidth=CloudSize.minTouch,minHeight=CloudSize.minTouch)
                                                .wrapContentSize().padding(horizontal=CloudSpace.xs),
                                            color=if (i==s.crumbs.lastIndex) blue else muted,style=if (i==s.crumbs.lastIndex) CloudType.filter else CloudType.path)
                                    }
                                }
                                TextButton(onClick=vm::pickAll,enabled=!s.busy) { Text(if (s.picked.isEmpty()) stringResource(R.string.label_all) else stringResource(R.string.label_clear)) }
                                Symbol(Icons.Outlined.CreateNewFolder, stringResource(R.string.drive_new_folder), if (s.busy) cloud.disabled else muted) {
                                    if (!s.busy) showCreateFolder = true
                                }
                                Symbol(if (grid) Icons.AutoMirrored.Outlined.ViewList else Icons.Outlined.GridView,stringResource(R.string.label_switch_view)) { saveViewport(); grid=!grid }
                            }
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = CloudSpace.xs),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm)
                            ) {
                                Choice(videosOnly, { videosOnly = !videosOnly }, { Text(stringResource(R.string.drive_videos_only), style = CloudType.metadata) }, enabled = !s.busy)
                                if (hasVideos) {
                                    val allVideosPicked = remember(s.files, s.picked) {
                                        var count = 0
                                        var allIn = true
                                        for (file in s.files) {
                                            if (file.video) {
                                                count++
                                                if (file.id !in s.picked) { allIn = false; break }
                                            }
                                        }
                                        count > 0 && allIn && s.picked.size == count
                                    }
                                    Choice(allVideosPicked, vm::pickVideosOnly, { Text(stringResource(R.string.drive_select_videos), style = CloudType.metadata) }, enabled = !s.busy)
                                }
                            }
                        }
                    }
                    stickyHeader {
                        DriveSortBar(s.sort, visibleFiles.size, !s.busy) { showSort = true }
                    }
                    if (visibleFiles.isEmpty() && !s.busy) item(span={ GridItemSpan(maxLineSpan) }, contentType = "empty") {
                        Empty(Icons.Outlined.FolderOpen,stringResource(R.string.label_no_files),stringResource(R.string.label_check_the_account_or_open_another_folder))
                    }
                    itemsIndexed(visibleFiles,key={ _, file -> file.id }, contentType = { _, file -> if (grid) "grid" else if (file.folder) "folder" else "file" }) { index, f ->
                        DriveEntry(
                            vm = vm,
                            f = f,
                            sortField = s.sort.sortField,
                            starred = f.id in favoriteIds,
                            busy = s.busy,
                            folderSource = s.folderSource,
                            canManualRename = s.canManualRename,
                            canTrash = s.canTrash,
                            index = index,
                            count = visibleFiles.size,
                            grid = grid,
                            select = f.id in s.picked,
                            pick = { vm.pick(f.id) },
                            enter = { openPath(s.crumbs + f) },
                        )
                    }
                }
            }
            ActionTray {
                Action(stringResource(R.string.label_identify_2)+if (s.picked.isNotEmpty()) "  ·  ${s.picked.size}" else "",
                    Icons.Outlined.CenterFocusStrong,s.picked.isNotEmpty() && !s.busy,scan)
            }
        }
    }
}

@Composable private fun CreateFolderDialog(close: () -> Unit, create: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    val trimmed = name.trim()
    val valid = trimmed.isNotEmpty() && SafeName.valid(trimmed)
    AlertDialog(
        onDismissRequest = close,
        title = { Strong(stringResource(R.string.drive_new_folder)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(CloudSpace.sm)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    shape = CloudShape.input, isError = name.isNotEmpty() && !valid,
                    label = { Text(stringResource(R.string.drive_folder_name)) }
                )
                if (name.isNotEmpty() && !valid) {
                    Text(stringResource(R.string.bad_name), style = CloudType.metadata, color = cloud.danger.ink)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { close(); create(trimmed) }) {
                Text(stringResource(R.string.label_confirm))
            }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.label_cancel)) } }
    )
}

@Composable internal fun DriveEntry(
    vm: LibraryViewModel,
    f: CloudFile,
    sortField: SortField,
    starred: Boolean,
    busy: Boolean,
    folderSource: Boolean,
    canManualRename: Boolean,
    canTrash: Boolean,
    index: Int,
    count: Int,
    grid: Boolean,
    select: Boolean,
    path: String? = null,
    pick: () -> Unit,
    enter: () -> Unit,
) {
    val context = LocalContext.current
    val tone = if (f.video) cloud.video else if (f.sidecar) cloud.subtitle else cloud.unmatched
    val can = f.video || f.folder
    val parsed = remember(f.name, f.video) { if (f.video) MediaFilenameParser.parse(f.name) else null }
    val displayName = remember(f.name, grid) { if (grid) f.name.replace(".", ".\u200B") else f.name }
    val formattedSize = remember(f.size, context) { if (f.size > 0) Formatter.formatFileSize(context, f.size) else "" }
    val open = { if (f.folder) enter() else if (f.video) pick() }
    val icon: @Composable () -> Unit = {
        val size = if (grid) CloudSize.gridIcon else CloudSize.fileIcon
        if (f.folder) FolderIcon(size) else Box(
            Modifier.size(size).background(tone.container,CloudShape.fileIcon),
            contentAlignment = Alignment.Center
        ) {
            Glyph(when {
                f.video -> Icons.Outlined.Slideshow
                f.sidecar -> Icons.Outlined.Subtitles
                else -> Icons.AutoMirrored.Outlined.InsertDriveFile
            }, tone.accent, if (grid) 28 else 24)
        }
    }
    val label: @Composable () -> Unit = {
        // 只在网格的显示文本中为分隔点提供换行机会，原始名称仍由文件对象传递。
        Text(displayName,
            minLines=if (grid) 2 else 1,maxLines=2,overflow=TextOverflow.Ellipsis,style=CloudType.fileName)
        val meta = if (f.folder) stringResource(R.string.label_folder) else f.ext.uppercase() +
            if (formattedSize.isNotEmpty()) "  ·  $formattedSize" else ""
        if (path == null) DriveItemMetadata(f, sortField, meta)
        else {
            val time = remember(f.updatedAt) { f.updatedAt?.let(::formatTimestamp) }
            Sub(listOfNotNull(meta,time).joinToString("  ·  "))
            Text(path,color=cloud.body,style=CloudType.metadata,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        if (parsed != null && !grid) {
            val colors = cloud
            val tags = remember(parsed, colors) {
                buildList {
                    if (parsed.season != null && parsed.episode != null) {
                        add(Triple("S%02dE%02d".format(parsed.season, parsed.episode), colors.brand.ink, colors.selected))
                    } else if (parsed.episode != null) {
                        add(Triple("EP%02d".format(parsed.episode), colors.brand.ink, colors.selected))
                    }
                    if (parsed.resolution.isNotEmpty()) {
                        val resLabel = if (parsed.resolution == "2160p") "4K" else parsed.resolution
                        add(Triple(resLabel, colors.success.ink, colors.success.container))
                    }
                    if (parsed.hdr.isNotEmpty()) {
                        add(Triple(parsed.hdr, colors.warning.ink, colors.warning.container))
                    }
                    if (parsed.videoCodec.isNotEmpty()) {
                        add(Triple(parsed.videoCodec, colors.body, colors.inset))
                    }
                }
            }
            if (tags.isNotEmpty()) {
                FlowRow(
                    Modifier.padding(top = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    tags.forEach { (text, tint, bgTint) -> MicroTag(text, tint, bgTint) }
                }
            }
        }
    }
    val actions: @Composable () -> Unit = {
        if (f.folder && (!grid || folderSource)) Symbol(if (starred) Icons.Outlined.Star else Icons.Outlined.StarBorder,stringResource(R.string.label_favorite),if (starred) amber else muted) { vm.favorite(f) }
        if (can) Symbol(if (select) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
            stringResource(R.string.label_select)+f.name,if (select) blue else muted) { if (!busy) pick() }
        if (canManualRename) FileMenu(vm, f, !busy, canTrash = canTrash)
    }
    val rowShape = when {
        grid || count == 1 -> shape
        index == 0 -> CloudShape.first
        index == count - 1 -> CloudShape.last
        else -> RectangleShape
    }
    val fill by animateColorAsState(
        if (select) cloud.selected else surface,
        tween(CloudMotion.colorMillis), label = "selection"
    )
    val mod = Modifier.fillMaxWidth().clip(rowShape).background(fill)
        .then(if (grid) Modifier.border(CloudSize.cardBorder, if (select) blue.copy(alpha = 0.45f) else cloud.cardBorder, rowShape) else Modifier)
        .clickable(enabled=can && !busy,onClick=open)
    if (grid) {
        Column(mod.padding(CloudSpace.md),verticalArrangement=Arrangement.spacedBy(CloudSpace.sm)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                icon()
                Spacer(Modifier.weight(1f))
                if (!folderSource && f.folder) {
                    Symbol(if (starred) Icons.Outlined.Star else Icons.Outlined.StarBorder,stringResource(R.string.label_favorite),if (starred) amber else muted) { vm.favorite(f) }
                }
            }
            Column { label() }
            Row(Modifier.fillMaxWidth().heightIn(min=CloudSize.minTouch),horizontalArrangement=Arrangement.End) { actions() }
        }
    } else {
        Column(mod) {
            Row(
                Modifier.fillMaxWidth().heightIn(min=CloudSize.minRowHeight)
                    .padding(start=CloudSpace.cardPadding,end=CloudSpace.xs,top=CloudSpace.sm,bottom=CloudSpace.sm),
                verticalAlignment=Alignment.CenterVertically
            ) {
                icon()
                Column(Modifier.weight(1f).padding(start=CloudSpace.iconGap)) { label() }
                actions()
            }
            if (index < count - 1) Hairline(Modifier.padding(start=CloudSize.dividerInset))
        }
    }
}
