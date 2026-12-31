@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
package com.cloudscrape.app.ui

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.cloudscrape.app.R
import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.*
import com.cloudscrape.app.ui.theme.*
import kotlinx.coroutines.launch

private val DIFF_SPLIT_REGEX = Regex("""[\s._]+""")
private val DIFF_TOKEN_REGEX = Regex("""[^.\s]+|[.\s]+""")

// diff 保留原有分词、比较与换行规则，仅记录变化区间，渲染时再取主题色。
private fun diff(old: String, target: String): AnnotatedString {
    val original = old.split(DIFF_SPLIT_REGEX).map { it.lowercase() }.toSet()
    return buildAnnotatedString {
        DIFF_TOKEN_REGEX.findAll(target).forEach {
            val changed = it.value.lowercase() !in original
            val start = length
            append(it.value.replace(".", ".\u200B"))
            if (changed) addStringAnnotation("diff", "changed", start, length)
        }
    }
}

@Composable private fun TargetName(value: AnnotatedString) {
    val highlight = cloud.changedPart
    val rendered = remember(value, highlight) {
        buildAnnotatedString {
            append(value)
            value.getStringAnnotations("diff", 0, value.length).forEach {
                addStyle(SpanStyle(color=highlight,fontWeight=FontWeight.Bold), it.start, it.end)
            }
        }
    }
    Text(rendered, style = CloudType.targetName, color = cloud.targetName)
}

@Composable fun Poster(p: Plan, widthOverride: Dp? = null, onClick: (() -> Unit)? = null) {
    val image = p.show?.poster.orEmpty()
    PosterBox(image, p.show?.title ?: p.src.parsed.title, widthOverride, onClick)
}

@Composable private fun PosterBox(image: String, title: String, widthOverride: Dp? = null, onClick: (() -> Unit)? = null) {
    val w = widthOverride ?: run {
        val windowWidth = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width
        val wide = with(androidx.compose.ui.platform.LocalDensity.current) { windowWidth.toDp() >= CloudSize.wideLayout }
        if (wide) CloudSize.widePosterWidth else CloudSize.posterWidth
    }
    val sizeSegment = if (w <= 60.dp) "w185" else "w342"
    val imageUrl = remember(image, sizeSegment) {
        if (image.isEmpty()) "" else "https://image.tmdb.org/t/p/$sizeSegment$image"
    }
    Box(
        Modifier.width(w)
            .aspectRatio(CloudSize.posterRatio)
            .shadow(CloudSize.posterElevation, CloudShape.poster)
            .clip(CloudShape.poster)
            .background(cloud.selected)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    ) {
        Column(
            Modifier.align(Alignment.Center).padding(CloudSpace.xs),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(CloudSpace.xs)
        ) {
            Glyph(Icons.Outlined.Theaters, blue, if (w < 60.dp) 18 else 24)
            Text(
                title, style = CloudType.badge, color = cloud.brand.ink,
                maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center
            )
        }
        if (imageUrl.isNotEmpty()) {
            AsyncImage(
                imageUrl, title,
                Modifier.fillMaxSize(), contentScale = ContentScale.Crop
            )
        }
    }
}

@Composable fun matchName(match: Match) = when (match) {
    Match.EXACT -> stringResource(R.string.label_matched)
    Match.REVIEW -> stringResource(R.string.label_review)
    Match.MISSING -> stringResource(R.string.label_no_match)
}
@Composable fun kindName(kind: Kind) = when (kind) {
    Kind.MOVIE -> stringResource(R.string.label_movie)
    Kind.TV -> stringResource(R.string.label_tv)
    Kind.ANIME -> stringResource(R.string.label_anime)
}

@Composable private fun AssetTags(show: Show?, r: Rules, sidecars: Int) {
    if (show == null) return
    val tags = remember(show.tv, show.poster, show.backdrop, r.nfo, r.tvshowNfo, r.poster, r.fanart, r.folderCover, r.sync, sidecars) {
        buildList {
            if (r.nfo) add("NFO")
            if (r.tvshowNfo && show.tv) add("tvshow.nfo")
            if (r.poster && show.poster.isNotBlank()) add("Poster")
            if (r.fanart && show.backdrop.isNotBlank()) add("Fanart")
            if (r.folderCover && show.poster.isNotBlank()) add("folder.jpg")
            if (r.sync && sidecars > 0) add("SUB ×$sidecars")
        }
    }
    if (tags.isEmpty()) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        tags.forEach { tag ->
            MicroTag(tag, cloud.body, cloud.inset)
        }
    }
}

@Composable fun PlanCard(
    p: Plan, rules: Rules, selected: Boolean, busy: Boolean, stayInFolder: Boolean,
    pick: () -> Unit, correct: () -> Unit, inspect: (() -> Unit)? = null
) {
    var expanded by rememberSaveable(p.id) { mutableStateOf(false) }
    val color = when(p.match) { Match.EXACT -> mint; Match.REVIEW -> amber; Match.MISSING -> danger }
    val sourceDisplay = remember(p.src.file.name) { p.src.file.name.replace(".", ".\u200B") }
    Box(
        Modifier.fillMaxWidth().clip(shape).background(surface)
            .border(CloudSize.cardBorder, if (selected) blue.copy(alpha = 0.35f) else cloud.cardBorder, shape)
            .clickable(enabled=!busy) { if (rules.renameFiles && p.ready) pick() else correct() }
            .animateContentSize()
    ) {
        Column(Modifier.padding(CloudSpace.cardPadding)) {
            Row(horizontalArrangement=Arrangement.spacedBy(CloudSpace.md)) {
                Poster(p, onClick = if (p.show != null && inspect != null) inspect else null)
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(CloudSpace.xs)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        FlowRow(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(CloudSpace.xs),
                            verticalArrangement=Arrangement.spacedBy(CloudSpace.xs)) {
                            Pill(matchName(p.match),color)
                            Pill(kindName(p.kind))
                            p.show?.let { if (it.rating > 0) RatingBadge(it.rating) }
                        }
                        Symbol(Icons.Outlined.Edit,stringResource(R.string.select_edit),blue) { if (!busy) correct() }
                        Checkbox(selected,{ pick() },enabled=p.ready && rules.renameFiles && !busy)
                    }
                    Text(sourceDisplay,style=CloudType.originalName,color=cloud.originalName)
                    if (rules.renameFiles && p.folders.isNotEmpty() && !stayInFolder) Sub("📁 " + p.folders.joinToString("/")+"/")
                    if (p.ready) {
                        val highlighted = remember(p.src.file.name, p.target) { diff(p.src.file.name, "→ " + p.target) }
                        TargetName(highlighted)
                    }
                    else Text(p.note.ifBlank { stringResource(R.string.label_tap_to_match) },color=cloud.warning.ink,style=CloudType.path)
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(CloudSpace.sm), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        (p.show?.year ?: p.src.parsed.year)?.let { Sub(it.toString()) }
                        if (p.src.parsed.resolution.isNotEmpty()) MicroTag(if (p.src.parsed.resolution == "2160p") "4K" else p.src.parsed.resolution, cloud.success.ink, cloud.success.container)
                        if (p.src.parsed.hdr.isNotEmpty()) MicroTag(p.src.parsed.hdr, cloud.warning.ink, cloud.warning.container)
                        p.group?.let { Sub(it.name) }
                    }
                    if (rules.renameFiles && p.ready) AssetTags(p.show, rules, p.src.links.size)
                }
            }
            if (rules.renameFiles && rules.sync && p.src.links.isNotEmpty()) {
                Spacer(Modifier.height(CloudSpace.md))
                Hairline()
                TextButton(onClick={ expanded=!expanded }) {
                    Glyph(Icons.Outlined.Subtitles,blue,18)
                    Text("  "+stringResource(R.string.label_sidecars)+"  ${p.src.links.size}",style=CloudType.filter)
                    Glyph(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,blue,19)
                }
                if (expanded) p.src.links.forEach {
                    Sub(it.file.name+if (p.ready) "\n→ "+p.target.substringBeforeLast('.')+it.suffix else "")
                }
            }
        }
    }
}

@Immutable
private data class ShowGroup(val key: String, val show: Show, val plans: List<Plan>)

@Composable
private fun ShowGroupCard(
    group: ShowGroup,
    rules: Rules,
    checked: Set<String>,
    stayingFileIds: Set<String>,
    busy: Boolean,
    vm: LibraryViewModel,
    onEditPlan: (Plan, Boolean) -> Unit,
    onShiftShow: (ShowGroup) -> Unit,
    onInspect: (Plan) -> Unit
) {
    val show = group.show
    val readyPlans = remember(group.plans) { group.plans.filter { it.ready } }
    val groupIds = remember(group.plans) { group.plans.map { it.id }.toSet() }
    val selectedCount = remember(readyPlans, checked, rules.renameFiles) {
        if (!rules.renameFiles) 0 else readyPlans.count { it.id in checked }
    }
    val allSelected = readyPlans.isNotEmpty() && selectedCount == readyPlans.size
    val matchedCount = remember(group.plans) { group.plans.count { it.match == Match.EXACT } }
    val totalSidecars = remember(group.plans) { group.plans.sumOf { it.src.links.size } }
    var expanded by rememberSaveable(group.key) { mutableStateOf(group.plans.size <= 6) }
    val kind = when {
        show.anime -> Kind.ANIME
        show.tv -> Kind.TV
        else -> Kind.MOVIE
    }
    Column(
        Modifier.fillMaxWidth().clip(shape).background(surface)
            .border(CloudSize.cardBorder, if (selectedCount > 0) blue.copy(alpha = 0.35f) else cloud.cardBorder, shape)
            .animateContentSize()
    ) {
        // Filmix-style cinema hero header with subtle backdrop scrim (w500 saves ~60% memory/bandwidth at 22% alpha)
        Box(Modifier.fillMaxWidth()) {
            if (show.backdrop.isNotBlank()) {
                AsyncImage(
                    "https://image.tmdb.org/t/p/w500${show.backdrop}", null,
                    Modifier.matchParentSize(), contentScale = ContentScale.Crop, alpha = 0.22f
                )
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(listOf(Color.Transparent, surface.copy(alpha = 0.85f), surface))
                    )
                )
            }
            Column(Modifier.padding(CloudSpace.cardPadding), verticalArrangement = Arrangement.spacedBy(CloudSpace.sm)) {
                Row(horizontalArrangement = Arrangement.spacedBy(CloudSpace.md), verticalAlignment = Alignment.Top) {
                    PosterBox(show.poster, show.title, CloudSize.heroPosterWidth) {
                        onInspect(group.plans.first())
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(CloudSpace.xs)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(show.title, style = CloudType.sectionTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (show.original.isNotBlank() && !show.original.equals(show.title, true)) {
                                    Sub(show.original)
                                }
                            }
                            if (rules.renameFiles && readyPlans.isNotEmpty()) {
                                Checkbox(
                                    checked = allSelected,
                                    onCheckedChange = { vm.toggleGroupPlans(groupIds) },
                                    enabled = !busy
                                )
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(CloudSpace.xs),
                            verticalArrangement = Arrangement.spacedBy(CloudSpace.xs)
                        ) {
                            Pill(kindName(kind))
                            show.year?.let { MicroTag(it.toString(), cloud.body, cloud.inset) }
                            RatingBadge(show.rating)
                            show.genres.take(2).forEach { g -> MicroTag(g, cloud.body, cloud.inset) }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Pill(
                                stringResource(R.string.preview_matched_ratio, matchedCount, group.plans.size),
                                if (matchedCount == group.plans.size) mint else amber
                            )
                            if (show.tv) {
                                MicroTag(stringResource(R.string.preview_episodes_count, group.plans.size), cloud.brand.ink, cloud.selected)
                            }
                        }
                        AssetTags(show, rules, totalSidecars)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(CloudSpace.xs),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SoftButton(onClick = { onEditPlan(group.plans.first(), show.tv) }, enabled = !busy) {
                        Glyph(Icons.Outlined.Edit, blue, 16)
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.preview_fix_show), style = CloudType.metadata)
                    }
                    if (show.tv) {
                        SoftButton(onClick = { onShiftShow(group) }, enabled = !busy) {
                            Glyph(Icons.Outlined.SwapVert, blue, 16)
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.preview_shift_episodes), style = CloudType.metadata)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(
                            if (expanded) stringResource(R.string.label_close_2) else stringResource(R.string.history_details),
                            style = CloudType.metadata
                        )
                        Glyph(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, blue, 18)
                    }
                }
            }
        }
        if (expanded) {
            Hairline()
            Column(Modifier.padding(horizontal = CloudSpace.md, vertical = CloudSpace.sm), verticalArrangement = Arrangement.spacedBy(CloudSpace.sm)) {
                group.plans.forEachIndexed { idx, p ->
                    if (idx > 0) Hairline()
                    val rowChecked = rules.renameFiles && p.id in checked
                    val statusColor = when (p.match) { Match.EXACT -> mint; Match.REVIEW -> amber; Match.MISSING -> danger }
                    val sourceDisplay = remember(p.src.file.name) { p.src.file.name.replace(".", ".\u200B") }
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(CloudShape.input)
                            .clickable(enabled = !busy) {
                                if (rules.renameFiles && p.ready) vm.checkPlan(p.id) else onEditPlan(p, false)
                            }
                            .padding(vertical = CloudSpace.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm)
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(CloudSpace.xs), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                p.episode?.let { ep ->
                                    MicroTag("S%02dE%02d".format(ep.season, ep.number), cloud.brand.ink, cloud.selected)
                                }
                                Pill(matchName(p.match), statusColor)
                                if (p.src.parsed.resolution.isNotEmpty()) {
                                    MicroTag(if (p.src.parsed.resolution == "2160p") "4K" else p.src.parsed.resolution, cloud.success.ink, cloud.success.container)
                                }
                                if (p.src.parsed.hdr.isNotEmpty()) {
                                    MicroTag(p.src.parsed.hdr, cloud.warning.ink, cloud.warning.container)
                                }
                                if (rules.sync && p.src.links.isNotEmpty()) {
                                    MicroTag("SUB ×${p.src.links.size}", cloud.body, cloud.inset)
                                }
                            }
                            Text(sourceDisplay, style = CloudType.metadata, color = cloud.originalName)
                            if (rules.renameFiles && p.folders.isNotEmpty() && p.id !in stayingFileIds) {
                                Sub("📁 " + p.folders.joinToString("/") + "/")
                            }
                            if (p.ready) {
                                val highlighted = remember(p.src.file.name, p.target) { diff(p.src.file.name, "→ " + p.target) }
                                TargetName(highlighted)
                            }
                            else Text(p.note.ifBlank { stringResource(R.string.label_tap_to_match) }, color = cloud.warning.ink, style = CloudType.metadata)
                        }
                        Symbol(Icons.Outlined.Edit, stringResource(R.string.select_edit), blue) {
                            if (!busy) onEditPlan(p, false)
                        }
                        Checkbox(rowChecked, { vm.checkPlan(p.id) }, enabled = p.ready && rules.renameFiles && !busy)
                    }
                }
            }
        }
    }
}

@Composable private fun FolderCard(item: FolderPlan, checked: Boolean, busy: Boolean, vm: LibraryViewModel) {
    var editing by rememberSaveable(item.file.id) { mutableStateOf(false) }
    Block(Modifier.clip(shape).clickable(enabled=!busy) {
        if (item.ready) vm.toggleFolder(item.file.id) else editing=true
    }) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            FolderIcon()
            Spacer(Modifier.width(CloudSpace.sm))
            Pill(stringResource(R.string.label_folder))
            Spacer(Modifier.weight(1f))
            Symbol(Icons.Outlined.Edit,stringResource(R.string.manual_rename)) { if (!busy) editing=true }
            Checkbox(checked,{ vm.toggleFolder(item.file.id) },enabled=item.ready && !busy)
        }
        Text(item.file.name,style=CloudType.originalName,color=cloud.originalName)
        if (item.target.isNotBlank()) {
            val highlighted = remember(item.file.name, item.target) { diff(item.file.name, "→ " + item.target) }
            TargetName(highlighted)
        }
        if (item.review && !item.custom) Text(stringResource(R.string.folder_review),color=cloud.warning.ink,style=CloudType.metadata)
        Sub(stringResource(R.string.folder_match_count)+" · "+item.sources.size)
    }
    if (editing) NameDialog(item.file,item.target.ifBlank { item.file.name },{ editing=false }) {
        vm.editFolder(item,it)
    }
}

@Composable fun PreviewScreen(vm: LibraryViewModel,s: State,wide: Boolean,drive: ()->Unit) {
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var grouped by rememberSaveable { mutableStateOf(true) }
    var edit by remember { mutableStateOf<Pair<Plan, Boolean>?>(null) }
    var shiftTarget by remember { mutableStateOf<ShowGroup?>(null) }
    var inspectTarget by remember { mutableStateOf<Plan?>(null) }
    var confirm by remember { mutableStateOf(false) }

    val counts = remember(s.plans) {
        listOf(
            s.plans.size,
            s.plans.count { it.kind == Kind.MOVIE },
            s.plans.count { it.kind == Kind.TV },
            s.plans.count { it.kind == Kind.ANIME },
            s.plans.count { it.match == Match.REVIEW },
            s.plans.count { it.match == Match.MISSING }
        )
    }
    val uncertainCount = counts[4] + counts[5]
    val list = remember(s.plans,filter) { s.plans.filter { when (filter) {
        1 -> it.kind==Kind.MOVIE; 2 -> it.kind==Kind.TV; 3 -> it.kind==Kind.ANIME
        4 -> it.match==Match.REVIEW; 5 -> it.match==Match.MISSING; else -> true
    } } }
    val showGroups = remember(list) {
        list.filter { it.show != null }
            .groupBy { "${it.show!!.tv}:${it.show.id}" }
            .map { (key, items) -> ShowGroup(key, items.first().show!!, items) }
    }
    val unmatchedPlans = remember(list) { list.filter { it.show == null } }
    val visibleFolders=remember(s.folders,list) {
        val ids=list.mapTo(hashSetOf()) { it.id }
        s.folders.filter { item -> item.sources.any { it in ids } }
    }
    val stayingFileIds = remember(s.rules.renameFolders, s.folders, s.folderChecks) {
        if (!s.rules.renameFolders) emptySet()
        else buildSet {
            for (folder in s.folders) {
                if (folder.ready && folder.file.id in s.folderChecks) addAll(folder.sources)
            }
        }
    }
    val total = remember(s.rules.renameFiles, s.rules.renameFolders, s.plans, s.checked, s.folders, s.folderChecks) {
        s.chosenFiles.size + s.chosenFolders.size
    }
    val choices=remember(list,visibleFolders,s.rules) { s.choices(list,visibleFolders) }
    val picked=remember(choices, s.checked, s.folderChecks) { choices.selected(s) }
    val controls: @Composable () -> Unit = {
        Column(
            Modifier.fillMaxWidth().clip(shape).background(surface)
                .border(CloudSize.cardBorder, cloud.cardBorder, shape)
                .padding(horizontal=CloudSpace.cardPadding)
        ) {
            Toggle(stringResource(R.string.rename_files),s.rules.renameFiles,!s.busy) {
                vm.operations(!s.rules.renameFiles,s.rules.renameFolders)
            }
            Hairline()
            Toggle(stringResource(R.string.rename_folders),s.rules.renameFolders,!s.busy) {
                vm.operations(s.rules.renameFiles,!s.rules.renameFolders)
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal=CloudSpace.pageHorizontal)) {
        if (s.plans.isEmpty() && !s.busy) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(CloudSpace.md)) {
                controls()
                Empty(Icons.Outlined.CenterFocusStrong,stringResource(R.string.label_no_preview_yet),stringResource(R.string.label_select_videos_or_folders_in_drive_to_preview_cha))
                Action(stringResource(R.string.label_browse_files),Icons.Outlined.FolderOpen,onClick=drive)
            }
        } else {
            Row(
                Modifier.fillMaxWidth().clip(CloudShape.input).background(cloud.inset)
                    .border(CloudSize.cardBorder, cloud.cardBorder, CloudShape.input)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal=CloudSpace.xs),
                horizontalArrangement=Arrangement.spacedBy(CloudSpace.xs)
            ) {
                val baseLabels = listOf(
                    stringResource(R.string.label_all_2), kindName(Kind.MOVIE), kindName(Kind.TV),
                    kindName(Kind.ANIME), matchName(Match.REVIEW), matchName(Match.MISSING)
                )
                baseLabels.forEachIndexed { i, title ->
                    val label = if (counts[i] > 0) "$title ${counts[i]}" else title
                    PreviewFilter(label, filter==i) { filter=i }
                }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CloudSpace.xs)
            ) {
                Text(stringResource(R.string.select_total,picked,choices.count),style=CloudType.count,color=cloud.brand.ink)
                TextButton(enabled=choices.count>0 && !s.busy,onClick={ vm.choose(choices,false) }) {
                    Text(stringResource(if (choices.count>0 && picked==choices.count) R.string.select_none else R.string.select_toggle))
                }
                TextButton(enabled=choices.count>0 && !s.busy,onClick={ vm.choose(choices,true) }) {
                    Text(stringResource(R.string.select_invert))
                }
                Choice(
                    selected = grouped,
                    onClick = { grouped = !grouped },
                    label = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Glyph(if (grouped) Icons.Outlined.ViewAgenda else Icons.AutoMirrored.Outlined.ViewList, if (grouped) blue else cloud.body, 16)
                            Text(stringResource(if (grouped) R.string.preview_grouped else R.string.preview_flat), style = CloudType.metadata)
                        }
                    }
                )
                if (s.keys.ai.isNotBlank() && uncertainCount > 0) {
                    SoftButton(onClick = vm::batchAiResolve, enabled = !s.busy) {
                        Glyph(Icons.Outlined.AutoAwesome, blue, 16)
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.preview_ai_batch, uncertainCount), style = CloudType.metadata)
                    }
                }
                if (filter!=0) Sub(stringResource(R.string.select_filtered))
            }
            LazyVerticalGrid(GridCells.Fixed(if (wide) 2 else 1),Modifier.weight(1f),
                contentPadding=PaddingValues(vertical=CloudSpace.md),
                verticalArrangement=Arrangement.spacedBy(CloudSpace.cardGap),
                horizontalArrangement=Arrangement.spacedBy(CloudSpace.cardGap)) {
                item(span={ GridItemSpan(maxLineSpan) }, contentType = "controls") {
                    Column {
                        controls()
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) { Toggle(stringResource(R.string.label_strict),s.rules.strict,!s.busy,vm::strict) }
                        }
                    }
                }
                if (s.rules.renameFolders) {
                    item(span={ GridItemSpan(maxLineSpan) }, contentType = "header") {
                        Column(verticalArrangement=Arrangement.spacedBy(CloudSpace.sm)) {
                            Strong(stringResource(R.string.folder_plans)+"  ·  "+visibleFolders.size)
                            Sub(stringResource(when {
                                visibleFolders.isEmpty() -> R.string.folder_empty
                                !s.rules.renameFiles -> R.string.folder_only
                                s.rules.archive -> R.string.stay_notice
                                else -> R.string.folder_last
                            }))
                        }
                    }
                    items(visibleFolders,key={ "folder-"+it.file.id }, contentType = { "folder" }) {
                        FolderCard(it, checked = it.file.id in s.folderChecks, busy = s.busy, vm = vm)
                    }
                    item(span={ GridItemSpan(maxLineSpan) }, contentType = "header") {
                        Strong(stringResource(R.string.file_plans)+"  ·  "+list.size)
                    }
                }
                if (grouped) {
                    items(showGroups, key = { "group-" + it.key }, contentType = { "showGroup" }) { g ->
                        ShowGroupCard(
                            group = g,
                            rules = s.rules,
                            checked = s.checked,
                            stayingFileIds = stayingFileIds,
                            busy = s.busy,
                            vm = vm,
                            onEditPlan = { plan, applyAll -> edit = plan to applyAll },
                            onShiftShow = { shiftTarget = it },
                            onInspect = { inspectTarget = it }
                        )
                    }
                    if (unmatchedPlans.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
                            Strong(stringResource(R.string.preview_unmatched_group) + "  ·  " + unmatchedPlans.size)
                        }
                        items(unmatchedPlans, key = { it.id }, contentType = { "plan" }) { p ->
                            PlanCard(
                                p = p,
                                rules = s.rules,
                                selected = s.rules.renameFiles && p.id in s.checked,
                                busy = s.busy,
                                stayInFolder = p.id in stayingFileIds,
                                pick = { vm.checkPlan(p.id) },
                                correct = { edit = p to false },
                            )
                        }
                    }
                } else {
                    items(list,key={ it.id }, contentType = { "plan" }) { p ->
                        PlanCard(
                            p = p,
                            rules = s.rules,
                            selected = s.rules.renameFiles && p.id in s.checked,
                            busy = s.busy,
                            stayInFolder = p.id in stayingFileIds,
                            pick = { vm.checkPlan(p.id) },
                            correct = { edit = p to false },
                            inspect = { inspectTarget = p },
                        )
                    }
                }
            }
            ActionTray {
                Sub(if (s.busy) stringResource(R.string.label_matching) else stringResource(R.string.select_preview))
                Action(stringResource(R.string.select_run,total),Icons.Outlined.DriveFileRenameOutline,total>0 && !s.busy) { confirm=true }
            }
        }
    }
    if (confirm) {
        val count = if (s.rules.sync) s.chosenFiles.sumOf { it.src.links.size } else 0
        val generatedLabels = buildList {
            if (s.rules.nfo) add("NFO")
            if (s.rules.tvshowNfo) add("tvshow.nfo")
            if (s.rules.poster) add("Poster")
            if (s.rules.fanart) add("fanart.jpg")
            if (s.rules.folderCover) add("folder.jpg")
        }
        Confirm(stringResource(when {
            s.webDavSource -> R.string.change_webdav
            s.localFolder -> R.string.change_local
            s.folderSource -> R.string.change_folder
            else -> R.string.label_change_files_in_alipan
        }),
            stringResource(R.string.label_videos_including_hidden_selections)+" ${s.chosenFiles.size}\n"+
                stringResource(R.string.folder_plans)+" ${s.chosenFolders.size}\n"+
                (if (s.rules.archive && s.chosenFolders.isNotEmpty() && s.chosenFiles.isNotEmpty()) stringResource(R.string.stay_notice)+"\n" else "")+
                stringResource(R.string.label_sidecars)+" $count\n"+stringResource(R.string.label_archive_root)+"  "+
                (if (s.rules.archive && s.chosenFiles.isNotEmpty()) s.origin.last().name else stringResource(R.string.label_keep_location))+
                "\n"+conflictLabel(s.rules.conflict)+
                (if (s.chosenFiles.isNotEmpty() && generatedLabels.isNotEmpty())
                    "\n" + stringResource(R.string.preview_assets_label) + " " + generatedLabels.joinToString(" · ") +
                        "\n" + stringResource(R.string.label_new_assets_are_retained_on_undo) else ""),
            { confirm=false },vm::execute)
    }
    edit?.let { (p, applyAllDefault) -> Correction(vm, p, s, applyAllDefault) { edit = null } }
    shiftTarget?.let { group -> EpisodeShiftSheet(vm, group) { shiftTarget = null } }
    inspectTarget?.let { plan -> ShowDetailSheet(plan) { inspectTarget = null } }
}

@Composable
private fun ShowDetailSheet(plan: Plan, close: () -> Unit) {
    val show = plan.show ?: return
    ModalBottomSheet(
        onDismissRequest = close,
        shape = CloudShape.sheet,
        containerColor = cloud.dialog,
        tonalElevation = CloudSize.surfaceElevation,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(bottom = CloudSpace.xxl),
            verticalArrangement = Arrangement.spacedBy(CloudSpace.md)
        ) {
            if (show.backdrop.isNotBlank()) {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                    AsyncImage(
                        "https://image.tmdb.org/t/p/w780${show.backdrop}", show.title,
                        Modifier.fillMaxSize(), contentScale = ContentScale.Crop
                    )
                    Box(
                        Modifier.matchParentSize().background(
                            Brush.verticalGradient(listOf(Color.Transparent, cloud.dialog.copy(alpha = 0.6f), cloud.dialog))
                        )
                    )
                }
            }
            Column(
                Modifier.padding(horizontal = CloudSpace.sheetPadding),
                verticalArrangement = Arrangement.spacedBy(CloudSpace.md)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(CloudSpace.md), verticalAlignment = Alignment.Top) {
                    PosterBox(show.poster, show.title, CloudSize.heroPosterWidth)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(CloudSpace.xs)) {
                        Strong(show.title)
                        if (show.original.isNotBlank() && !show.original.equals(show.title, true)) {
                            Sub(show.original)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(CloudSpace.xs), verticalArrangement = Arrangement.spacedBy(CloudSpace.xs)) {
                            RatingBadge(show.rating)
                            show.year?.let { MicroTag(it.toString(), cloud.body, cloud.inset) }
                            MicroTag(stringResource(R.string.preview_tmdb_id, show.id), cloud.brand.ink, cloud.selected)
                        }
                        if (show.genres.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                show.genres.forEach { g -> MicroTag(g, cloud.body, cloud.inset) }
                            }
                        }
                        if (show.releaseDate.isNotBlank()) {
                            Sub(stringResource(R.string.preview_aired, show.releaseDate))
                        }
                    }
                }
                if (show.tagline.isNotBlank()) {
                    Text(show.tagline, style = CloudType.body.copy(fontStyle = FontStyle.Italic), color = cloud.brand.ink)
                }
                Column(verticalArrangement = Arrangement.spacedBy(CloudSpace.xs)) {
                    Strong(stringResource(R.string.preview_show_plot))
                    Text(
                        show.overview.ifBlank { stringResource(R.string.preview_no_overview) },
                        style = CloudType.body, color = cloud.body
                    )
                }
                plan.episode?.let { ep ->
                    Hairline()
                    Column(verticalArrangement = Arrangement.spacedBy(CloudSpace.xs)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm)) {
                            MicroTag("S%02dE%02d".format(ep.season, ep.number), cloud.brand.ink, cloud.selected)
                            Text(ep.title.ifBlank { stringResource(R.string.preview_episode_plot) }, style = CloudType.listTitle)
                        }
                        if (ep.airDate.isNotBlank()) Sub(stringResource(R.string.preview_aired, ep.airDate))
                        if (ep.overview.isNotBlank()) Text(ep.overview, style = CloudType.body, color = cloud.body)
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeShiftSheet(vm: LibraryViewModel, group: ShowGroup, close: () -> Unit) {
    var sequential by rememberSaveable { mutableStateOf(false) }
    var offsetInput by rememberSaveable { mutableStateOf("0") }
    var startInput by rememberSaveable { mutableStateOf("1") }
    var seasonInput by rememberSaveable { mutableStateOf("") }
    val validOffset = offsetInput.trim().toIntOrNull() != null
    val validStart = (startInput.trim().toIntOrNull() ?: 0) in 1..9999
    val validSeason = seasonInput.isBlank() || (seasonInput.trim().toIntOrNull() ?: -1) in 0..999
    ModalBottomSheet(
        onDismissRequest = close,
        shape = CloudShape.sheet,
        containerColor = cloud.dialog,
        tonalElevation = CloudSize.surfaceElevation,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = CloudSpace.sheetPadding, vertical = CloudSpace.sm),
            verticalArrangement = Arrangement.spacedBy(CloudSpace.md)
        ) {
            Strong(stringResource(R.string.preview_shift_title))
            Sub("${group.show.title}  ·  ${stringResource(R.string.preview_episodes_count, group.plans.size)}")
            Sub(stringResource(R.string.preview_shift_hint))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm)) {
                Choice(!sequential, { sequential = false }, { Text(stringResource(R.string.preview_shift_mode_offset)) })
                Choice(sequential, { sequential = true }, { Text(stringResource(R.string.preview_shift_mode_seq)) })
            }
            if (!sequential) {
                Entry(stringResource(R.string.preview_shift_offset), offsetInput) { offsetInput = it }
            } else {
                Entry(stringResource(R.string.preview_shift_sequential), startInput, number = true) { startInput = it }
            }
            Entry(stringResource(R.string.preview_shift_season), seasonInput, number = true) { seasonInput = it }
            Action(
                stringResource(R.string.preview_shift_apply),
                Icons.Outlined.Done,
                enabled = validSeason && (if (sequential) validStart else validOffset)
            ) {
                val ids = group.plans.map { it.id }.toSet()
                val targetSeason = seasonInput.trim().toIntOrNull()
                if (sequential) {
                    vm.shiftShowEpisodes(group.show, ids, targetSeason, 0, sequentialFrom = startInput.trim().toInt())
                } else {
                    vm.shiftShowEpisodes(group.show, ids, targetSeason, offsetInput.trim().toInt())
                }
                close()
            }
            Spacer(Modifier.height(CloudSpace.xl))
        }
    }
}

@Composable private fun Correction(vm: LibraryViewModel,p: Plan,s: State,applyAllDefault: Boolean,close:()->Unit) {
    val scope = rememberCoroutineScope()
    var tv by remember { mutableStateOf(p.show?.tv ?: (p.src.parsed.episode != null)) }
    var q by remember { mutableStateOf(p.src.parsed.title) }
    var byId by remember { mutableStateOf(false) }
    var season by remember { mutableStateOf((p.episode?.season ?: p.src.parsed.season ?: 1).toString()) }
    var number by remember { mutableStateOf((p.episode?.number ?: p.src.parsed.episode)?.toString().orEmpty()) }
    var offset by remember { mutableStateOf("0") }
    var results by remember { mutableStateOf(listOf<Show>()) }
    var chosen by remember { mutableStateOf(p.show) }
    var groups by remember { mutableStateOf(listOf<Group>()) }
    var group by remember { mutableStateOf(p.group) }
    var all by remember { mutableStateOf(applyAllDefault) }
    var err by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    fun query(block:suspend ()->Unit) {
        working=true; err=""
        scope.launch {
            attempt { block() }.onFailure { err=it.reason() }
            working=false
        }
    }
    ModalBottomSheet(shape=CloudShape.sheet,containerColor=cloud.dialog,tonalElevation=CloudSize.surfaceElevation,onDismissRequest=close,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal=CloudSpace.sheetPadding,vertical=CloudSpace.sm),
            verticalArrangement=Arrangement.spacedBy(CloudSpace.sm)) {
            Strong(stringResource(R.string.label_correct_match)); Sub(p.src.file.name.replace(".", ".\u200B"))
            FlowRow(horizontalArrangement=Arrangement.spacedBy(CloudSpace.sm)) {
                Choice(!tv,{ tv=false; chosen=null; results=emptyList(); group=null },{ Text(kindName(Kind.MOVIE)) },enabled=!working)
                Choice(tv,{ tv=true; chosen=null; results=emptyList() },{ Text(kindName(Kind.TV)) },enabled=!working)
                Choice(byId,{ byId=!byId; q="" },{ Text("TMDB ID") })
            }
            Entry(if (byId) "TMDB ID" else stringResource(R.string.label_title),q,number=byId) { q=it }
            Row(horizontalArrangement=Arrangement.spacedBy(CloudSpace.md)) {
                FilledTonalButton(enabled=!working && q.isNotBlank(),onClick={ query {
                    results=vm.search(q.trim(),tv,byId); chosen=null; groups=emptyList(); group=null
                    if (results.isEmpty()) err="TMDB · 0"
                } }) { Text(stringResource(R.string.label_search)) }
                TextButton(enabled=!working && s.keys.ai.isNotBlank(),onClick={ query {
                    val guess = vm.ai(p)
                    q=guess.title; byId=false; tv=guess.episode!=null || guess.kind==Kind.TV
                    season=(guess.season ?: 1).toString(); number=guess.episode?.toString().orEmpty()
                    chosen=null; group=null; groups=emptyList(); results=vm.search(q,tv,false)
                } }) {
                    Glyph(Icons.Outlined.AutoAwesome, blue, 18)
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.label_ask_ai))
                }
            }
            if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (err.isNotEmpty()) Text(err,color=cloud.danger.ink)
            results.forEach { hit ->
                Row(
                    Modifier.fillMaxWidth().clip(CloudShape.card).background(cloud.inset)
                        .border(CloudSize.cardBorder, cloud.cardBorder, CloudShape.card)
                        .clickable { chosen = hit; group = null; groups = emptyList(); results = emptyList() }
                        .padding(CloudSpace.sm),
                    horizontalArrangement = Arrangement.spacedBy(CloudSpace.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PosterBox(hit.poster, hit.title, CloudSize.searchPosterWidth)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(hit.title, style = CloudType.listTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(CloudSpace.xs), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            hit.year?.let { Sub(it.toString()) }
                            RatingBadge(hit.rating)
                            Sub("#${hit.id}")
                        }
                        if (hit.overview.isNotBlank()) {
                            Text(hit.overview, style = CloudType.metadata, color = cloud.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            chosen?.let { show ->
                Row(
                    Modifier.fillMaxWidth().clip(CloudShape.card).background(cloud.selected)
                        .padding(CloudSpace.md),
                    horizontalArrangement = Arrangement.spacedBy(CloudSpace.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PosterBox(show.poster, show.title, CloudSize.searchPosterWidth)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Strong("${show.title}  #${show.id}")
                        if (show.original.isNotBlank() && !show.original.equals(show.title, true)) Sub(show.original)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(CloudSpace.xs)) {
                            show.year?.let { Sub(it.toString()) }
                            RatingBadge(show.rating)
                        }
                    }
                }
                if (tv) {
                    Row(horizontalArrangement=Arrangement.spacedBy(CloudSpace.md)) {
                        Entry(stringResource(R.string.label_season),season,Modifier.weight(1f),number=true) { season=it }
                        Entry(stringResource(R.string.label_episode),number,Modifier.weight(1f),number=true) { number=it }
                    }
                    TextButton(enabled=!working,onClick={ query { groups=vm.groups(show); if (groups.isEmpty()) err="Episode Groups · 0" } }) {
                        Text(stringResource(R.string.label_episode_groups)+" · "+(group?.name ?: "TMDB"))
                    }
                    if (groups.isNotEmpty()) {
                        TextButton(onClick={ group=null; groups=emptyList() }) { Text(stringResource(R.string.label_air_order)) }
                        groups.forEach { g -> TextButton(onClick={ group=g; groups=emptyList() }) { Text(g.name) } }
                    }
                    Toggle(stringResource(R.string.label_apply_to_this_season_in_folder),all) { all=it }
                    if (all) {
                        Entry(stringResource(R.string.preview_episode_offset_hint), offset) { offset = it }
                    }
                }
                Action(stringResource(R.string.label_update_preview),Icons.Outlined.Done,!working && (!tv ||
                    ((season.toIntOrNull() ?: -1) in 0..999 && (number.toIntOrNull() ?: -1) in 1..9999))) {
                    vm.correct(p,show,season.toIntOrNull(),number.toIntOrNull(),group,all, offset.trim().toIntOrNull() ?: 0); close()
                }
            }
            Spacer(Modifier.height(CloudSpace.xl))
        }
    }
}
