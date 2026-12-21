@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
package com.cloudscrape.app.ui

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import coil.compose.AsyncImage
import com.cloudscrape.app.R
import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.*
import com.cloudscrape.app.ui.theme.*
import kotlinx.coroutines.launch

// diff 保留原有分词、比较与换行规则，仅记录变化区间，渲染时再取主题色。
private fun diff(old: String, target: String): AnnotatedString {
    val original = old.split(Regex("""[\s._]+""")).map { it.lowercase() }.toSet()
    return buildAnnotatedString {
        Regex("""[^.\s]+|[.\s]+""").findAll(target).forEach {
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

@Composable fun Poster(p: Plan) {
    val image = p.show?.poster.orEmpty()
    val width = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width
    val wide = with(androidx.compose.ui.platform.LocalDensity.current) { width.toDp() >= CloudSize.wideLayout }
    Box(Modifier.width(if (wide) CloudSize.widePosterWidth else CloudSize.posterWidth)
        .aspectRatio(CloudSize.posterRatio).shadow(CloudSize.posterElevation,CloudShape.poster)
        .clip(CloudShape.poster).background(cloud.selected)) {
        Column(Modifier.align(Alignment.Center).padding(CloudSpace.sm),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(CloudSpace.sm)) {
            Glyph(Icons.Outlined.Theaters, blue, 26)
            Text(p.show?.title ?: p.src.parsed.title, style=CloudType.badge, color=cloud.brand.ink,
                maxLines=3, overflow=TextOverflow.Ellipsis, textAlign=androidx.compose.ui.text.style.TextAlign.Center)
        }
        if (image.isNotEmpty()) AsyncImage("https://image.tmdb.org/t/p/w342$image",p.show?.title,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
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
@Composable fun PlanCard(p: Plan,s: State,pick:()->Unit,correct:()->Unit) {
    var expanded by rememberSaveable(p.id) { mutableStateOf(false) }
    val selected = s.rules.renameFiles && p.id in s.checked
    val color = when(p.match) { Match.EXACT -> mint; Match.REVIEW -> amber; Match.MISSING -> danger }
    Box(Modifier.fillMaxWidth().clip(shape).background(surface)
        .clickable(enabled=!s.busy) { if (s.rules.renameFiles && p.ready) pick() else correct() }.animateContentSize()) {
        Column(Modifier.padding(CloudSpace.cardPadding)) {
            Row(horizontalArrangement=Arrangement.spacedBy(CloudSpace.md)) {
                Poster(p)
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(CloudSpace.xs)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        FlowRow(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(CloudSpace.xs),
                            verticalArrangement=Arrangement.spacedBy(CloudSpace.xs)) {
                            Pill(matchName(p.match),color)
                            Pill(kindName(p.kind))
                        }
                        Symbol(Icons.Outlined.Edit,stringResource(R.string.select_edit),blue) { if (!s.busy) correct() }
                        Checkbox(selected,{ pick() },enabled=p.ready && s.rules.renameFiles && !s.busy)
                    }
                    Text(p.src.file.name.replace(".", ".\u200B"),style=CloudType.originalName,color=cloud.originalName)
                    if (s.rules.renameFiles && p.folders.isNotEmpty() && s.chosenFolders.none { p.id in it.sources }) Sub(p.folders.joinToString("/")+"/")
                    if (p.ready) TargetName(diff(p.src.file.name,"→ "+p.target))
                    else Text(p.note.ifBlank { stringResource(R.string.label_tap_to_match) },color=cloud.warning.ink,style=CloudType.path)
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(CloudSpace.md)) {
                        (p.show?.year ?: p.src.parsed.year)?.let { Sub(it.toString()) }
                        if (p.src.parsed.resolution.isNotEmpty()) Sub(p.src.parsed.resolution)
                        p.group?.let { Sub(it.name) }
                    }
                }
            }
            if (s.rules.renameFiles && s.rules.sync && p.src.links.isNotEmpty()) {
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
@Composable private fun FolderCard(item:FolderPlan,s:State,vm:LibraryViewModel) {
    var editing by rememberSaveable(item.file.id) { mutableStateOf(false) }
    Block(Modifier.clip(shape).clickable(enabled=!s.busy) {
        if (item.ready) vm.toggleFolder(item.file.id) else editing=true
    }) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            FolderIcon()
            Spacer(Modifier.width(CloudSpace.sm))
            Pill(stringResource(R.string.label_folder))
            Spacer(Modifier.weight(1f))
            Symbol(Icons.Outlined.Edit,stringResource(R.string.manual_rename)) { if (!s.busy) editing=true }
            Checkbox(item.file.id in s.folderChecks,{ vm.toggleFolder(item.file.id) },enabled=item.ready && !s.busy)
        }
        Text(item.file.name,style=CloudType.originalName,color=cloud.originalName)
        if (item.target.isNotBlank()) TargetName(diff(item.file.name,"→ "+item.target))
        if (item.review && !item.custom) Text(stringResource(R.string.folder_review),color=cloud.warning.ink,style=CloudType.metadata)
        Sub(stringResource(R.string.folder_match_count)+" · "+item.sources.size)
    }
    if (editing) NameDialog(item.file,item.target.ifBlank { item.file.name },{ editing=false }) {
        vm.editFolder(item,it)
    }
}

@Composable fun PreviewScreen(vm: LibraryViewModel,s: State,wide: Boolean,drive: ()->Unit) {
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var edit by remember { mutableStateOf<Plan?>(null) }
    var confirm by remember { mutableStateOf(false) }
    val list = remember(s.plans,filter) { s.plans.filter { when (filter) {
        1 -> it.kind==Kind.MOVIE; 2 -> it.kind==Kind.TV; 3 -> it.kind==Kind.ANIME
        4 -> it.match==Match.REVIEW; 5 -> it.match==Match.MISSING; else -> true
    } } }
    val visibleFolders=remember(s.folders,list) {
        val ids=list.map { it.id }.toSet()
        s.folders.filter { item -> item.sources.any { it in ids } }
    }
    val total=s.chosenFiles.size+s.chosenFolders.size
    val choices=remember(list,visibleFolders,s.rules) { s.choices(list,visibleFolders) }
    val picked=choices.selected(s)
    val controls: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().background(surface,shape).padding(horizontal=CloudSpace.cardPadding)) {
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
            Row(Modifier.fillMaxWidth().clip(shape).background(surface).horizontalScroll(rememberScrollState())
                .padding(horizontal=CloudSpace.xs),horizontalArrangement=Arrangement.SpaceEvenly) {
                listOf(stringResource(R.string.label_all_2),kindName(Kind.MOVIE),kindName(Kind.TV),kindName(Kind.ANIME),
                    matchName(Match.REVIEW),matchName(Match.MISSING)).forEachIndexed { i,title ->
                    PreviewFilter(title, filter==i) { filter=i }
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment=Alignment.CenterVertically) {
                Text(stringResource(R.string.select_total,picked,choices.count),style=CloudType.count,color=cloud.brand.ink)
                Spacer(Modifier.width(CloudSpace.sm))
                TextButton(enabled=choices.count>0 && !s.busy,onClick={ vm.choose(choices,false) }) {
                    Text(stringResource(if (choices.count>0 && picked==choices.count) R.string.select_none else R.string.select_toggle))
                }
                TextButton(enabled=choices.count>0 && !s.busy,onClick={ vm.choose(choices,true) }) {
                    Text(stringResource(R.string.select_invert))
                }
                if (filter!=0) Sub(stringResource(R.string.select_filtered))
            }
            LazyVerticalGrid(GridCells.Fixed(if (wide) 2 else 1),Modifier.weight(1f),
                contentPadding=PaddingValues(vertical=CloudSpace.md),
                verticalArrangement=Arrangement.spacedBy(CloudSpace.cardGap),
                horizontalArrangement=Arrangement.spacedBy(CloudSpace.cardGap)) {
                item(span={ GridItemSpan(maxLineSpan) }) {
                    Column {
                        controls()
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) { Toggle(stringResource(R.string.label_strict),s.rules.strict,!s.busy,vm::strict) }
                        }
                    }
                }
                if (s.rules.renameFolders) {
                    item(span={ GridItemSpan(maxLineSpan) }) {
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
                    items(visibleFolders,key={ "folder-"+it.file.id }) { FolderCard(it,s,vm) }
                    item(span={ GridItemSpan(maxLineSpan) }) {
                        Strong(stringResource(R.string.file_plans)+"  ·  "+list.size)
                    }
                }
                items(list,key={ it.id }) { p -> PlanCard(p,s,{ vm.checkPlan(p.id) }) { edit=p } }
            }
            ActionTray {
                Sub(if (s.busy) stringResource(R.string.label_matching) else stringResource(R.string.select_preview))
                Action(stringResource(R.string.select_run,total),Icons.Outlined.DriveFileRenameOutline,total>0 && !s.busy) { confirm=true }
            }
        }
    }
    if (confirm) {
        val count = if (s.rules.sync) s.chosenFiles.sumOf { it.src.links.size } else 0
        Confirm(stringResource(when {
            s.localFolder -> R.string.change_local
            s.folderSource -> R.string.change_folder
            else -> R.string.label_change_files_in_alipan
        }),
            stringResource(R.string.label_videos_including_hidden_selections)+" ${s.chosenFiles.size}\n"+
                stringResource(R.string.folder_plans)+" ${s.chosenFolders.size}\n"+
                (if (s.rules.archive && s.chosenFolders.isNotEmpty() && s.chosenFiles.isNotEmpty()) stringResource(R.string.stay_notice)+"\n" else "")+
                stringResource(R.string.label_sidecars)+" $count\n"+stringResource(R.string.label_archive_root)+"  "+
                (if (s.rules.archive && s.chosenFiles.isNotEmpty()) s.origin.last().name else stringResource(R.string.label_keep_location))+
                "\n"+conflictLabel(s.rules.conflict)+if (s.chosenFiles.isNotEmpty() && (s.rules.nfo || s.rules.poster)) "\n"+stringResource(R.string.label_new_assets_are_retained_on_undo) else "",
            { confirm=false },vm::execute)
    }
    edit?.let { p -> Correction(vm,p,s) { edit=null } }
}

@Composable private fun Correction(vm: LibraryViewModel,p: Plan,s: State,close:()->Unit) {
    val scope = rememberCoroutineScope()
    var tv by remember { mutableStateOf(p.show?.tv ?: (p.src.parsed.episode != null)) }
    var q by remember { mutableStateOf(p.src.parsed.title) }
    var byId by remember { mutableStateOf(false) }
    var season by remember { mutableStateOf((p.src.parsed.season ?: 1).toString()) }
    var number by remember { mutableStateOf(p.src.parsed.episode?.toString().orEmpty()) }
    var results by remember { mutableStateOf(listOf<Show>()) }
    var chosen by remember { mutableStateOf(p.show) }
    var groups by remember { mutableStateOf(listOf<Group>()) }
    var group by remember { mutableStateOf(p.group) }
    var all by remember { mutableStateOf(false) }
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
                } }) { Text(stringResource(R.string.label_ask_ai)) }
            }
            if (working) LinearProgressIndicator()
            if (err.isNotEmpty()) Text(err,color=cloud.danger.ink)
            results.forEach { hit ->
                TextButton(onClick={ chosen=hit; group=null; groups=emptyList(); results=emptyList() }) {
                    Text("${hit.title}  ·  ${hit.year ?: "—"}  #${hit.id}")
                }
            }
            chosen?.let { show ->
                Strong("${show.title}  #${show.id}")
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
                }
                Action(stringResource(R.string.label_update_preview),Icons.Outlined.Done,!working && (!tv ||
                    ((season.toIntOrNull() ?: -1) in 0..999 && (number.toIntOrNull() ?: -1) in 1..9999))) {
                    vm.correct(p,show,season.toIntOrNull(),number.toIntOrNull(),group,all); close()
                }
            }
            Spacer(Modifier.height(CloudSpace.xl))
        }
    }
}
