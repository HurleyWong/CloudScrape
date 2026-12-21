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
    Column(
        Modifier.fillMaxWidth().clip(CloudShape.group).background(surface)
            .clickable(onClick = settings).padding(CloudSpace.cardPadding),
        verticalArrangement = Arrangement.spacedBy(CloudSpace.sm)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CloudSpace.md)) {
            Box(Modifier.size(CloudSize.avatar).clip(CloudShape.avatar).background(cloud.selected),
                contentAlignment = Alignment.Center) {
                if (p?.avatar.isNullOrBlank()) {
                    if (s.folderSource) FolderIcon(CloudSize.icon) else Glyph(Icons.Outlined.Cloud, blue, 26)
                } else AsyncImage(p?.avatar, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(CloudSpace.xs)) {
                Text(p?.name ?: stringResource(R.string.label_connect), style = CloudType.sectionTitle,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Pill(if (s.folderSource) stringResource(R.string.folder_access_granted)
                    else if (p == null) stringResource(R.string.label_sign_in)
                    else stringResource(R.string.label_alipan_connected), if (p == null) muted else mint)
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
    val query = s.find
    if (query != null && query.entered == null) {
        DriveSearchScreen(vm,s,query,settings,scan)
        return
    }
    val folder = s.here.id
    // Full-span rows are account (narrow only), path and the pinned sort bar.
    val headers = if (wide) 2 else 3
    var showSort by rememberSaveable(folder, s.account) { mutableStateOf(false) }
    if (showSort) {
        DriveSortSheet(s.sort, s.files, !s.busy, vm::changeSort) { showSort = false }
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
                    AssistChip(shape=CloudShape.pill, border=null, colors=AssistChipDefaults.assistChipColors(containerColor=surface),onClick={ openPath(listOf(s.crumbs.first(),CloudFile(fav.id,"",fav.name,true))) },
                        label={ Text(fav.name) },leadingIcon={ Glyph(Icons.Outlined.Star,amber,16) })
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
                                Symbol(if (grid) Icons.AutoMirrored.Outlined.ViewList else Icons.Outlined.GridView,stringResource(R.string.label_switch_view)) { saveViewport(); grid=!grid }
                            }
                        }
                    }
                    stickyHeader {
                        DriveSortBar(s.sort, s.files.size, !s.busy) { showSort = true }
                    }
                    if (s.files.isEmpty() && !s.busy) item(span={ GridItemSpan(maxLineSpan) }) {
                        Empty(Icons.Outlined.FolderOpen,stringResource(R.string.label_no_files),stringResource(R.string.label_check_the_account_or_open_another_folder))
                    }
                    itemsIndexed(s.files,key={ _, file -> file.id }) { index, f ->
                        DriveEntry(vm,s,f,index,s.files.size,grid,f.id in s.picked,
                            pick={ vm.pick(f.id) },enter={ openPath(s.crumbs+f) })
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

@Composable internal fun DriveEntry(vm: LibraryViewModel, s: State, f: CloudFile, index: Int, count: Int,
    grid: Boolean, select: Boolean, path: String? = null, pick: () -> Unit, enter: () -> Unit) {
    val tone = if (f.video) cloud.video else if (f.sidecar) cloud.subtitle else cloud.unmatched
    val can = f.video || f.folder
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
        Text(if (grid) f.name.replace(".", ".\u200B") else f.name,
            minLines=if (grid) 2 else 1,maxLines=2,overflow=TextOverflow.Ellipsis,style=CloudType.fileName)
        val meta = if (f.folder) stringResource(R.string.label_folder) else f.ext.uppercase() +
            if (f.size>0) "  ·  "+Formatter.formatFileSize(LocalContext.current,f.size) else ""
        if (path == null) DriveItemMetadata(f,s.sort.sortField,meta)
        else {
            val time = f.updatedAt?.let { java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",java.util.Locale.getDefault()).format(java.util.Date(it)) }
            Sub(listOfNotNull(meta,time).joinToString("  ·  "))
            Text(path,color=cloud.body,style=CloudType.metadata,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
    val actions: @Composable () -> Unit = {
        val star = s.favorites.any { it.id==f.id }
        if (f.folder && (!grid || s.folderSource)) Symbol(if (star) Icons.Outlined.Star else Icons.Outlined.StarBorder,stringResource(R.string.label_favorite),if (star) amber else muted) { vm.favorite(f) }
        if (can) Symbol(if (select) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
            stringResource(R.string.label_select)+f.name,if (select) blue else muted) { if (!s.busy) pick() }
        if (!s.folderSource) FileMenu(vm,f,!s.busy)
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
        .clickable(enabled=can && !s.busy,onClick=open)
    if (grid) {
        Column(mod.padding(CloudSpace.md),verticalArrangement=Arrangement.spacedBy(CloudSpace.sm)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                icon()
                Spacer(Modifier.weight(1f))
                if (!s.folderSource && f.folder) {
                    val star=s.favorites.any { it.id==f.id }
                    Symbol(if (star) Icons.Outlined.Star else Icons.Outlined.StarBorder,stringResource(R.string.label_favorite),if (star) amber else muted) { vm.favorite(f) }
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
