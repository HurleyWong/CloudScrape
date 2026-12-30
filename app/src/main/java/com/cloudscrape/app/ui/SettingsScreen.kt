@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
package com.cloudscrape.app.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cloudscrape.app.R
import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.*
import com.cloudscrape.app.ui.theme.*


@Composable fun conflictLabel(c: Conflict) = when(c) {
    Conflict.SKIP -> stringResource(R.string.label_skip_conflict)
    Conflict.SUFFIX -> stringResource(R.string.label_add_suffix)
    Conflict.IGNORE -> stringResource(R.string.label_ignore_conflict)
}
@Composable
internal fun SettingsScreen(
    page: SettingsPage, vm: LibraryViewModel, s: State, locale: (String)->Unit,
    access: AccessActions, openGuide: ()->Unit, drive: ()->Unit, back: ()->Unit
) {
    val editor = viewModel { SettingsEditor(s.rules,s.keys) }
    LaunchedEffect(s.rules,s.keys) { editor.sync(s.rules,s.keys) }
    var r by editor.rules
    var k by editor.keys
    var forget by remember { mutableStateOf<Account?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var discard by rememberSaveable { mutableStateOf(false) }
    val dirty = page.editable && (r != s.rules || k != s.keys)
    val leave = { if (dirty) discard = true else back() }
    BackHandler(enabled = dirty) { discard = true }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(horizontal = CloudSpace.sm, vertical = CloudSpace.sm),
            verticalAlignment = Alignment.CenterVertically) {
            Symbol(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.settings_back), cloud.text, action = leave)
            Text(stringResource(page.title), style = CloudType.sectionTitle)
        }
        Column(Modifier.weight(1f).widthIn(max = 620.dp).fillMaxWidth()
            .verticalScroll(rememberScrollState()).padding(horizontal = CloudSpace.pageHorizontal)
            .padding(bottom = CloudSpace.lg), verticalArrangement = Arrangement.spacedBy(CloudSpace.md)) {
            when (page) {
                SettingsPage.ACCOUNT -> Block {
                    val link by vm.accountState.collectAsStateWithLifecycle()
                    when (val status=link) {
                        AccountState.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        AccountState.Unlinked -> {
                            Action(stringResource(R.string.label_connect_alipan_2),Icons.Outlined.Add,!s.busy,access.ali)
                            TextButton(onClick=access.options,enabled=!s.busy) { Text(stringResource(R.string.ol_options)) }
                            Sub(stringResource(R.string.grant_hint))
                        }
                        is AccountState.Linked, is AccountState.TokenExpired -> {
                            val current=if (status is AccountState.Linked) status.account else (status as AccountState.TokenExpired).account
                            LinkedCard(current,status is AccountState.TokenExpired,s,vm,access,drive) { forget=current }
                            s.accounts.filter { !it.isFolder && it.key!=current.key }.forEach { other ->
                                Hairline()
                                LinkedCard(other,other.expired,s,vm,access,drive) { forget=other }
                            }
                        }
                    }
                    s.accounts.filter { it.isFolder }.forEach { account ->
                        Hairline()
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                            TextButton(onClick={ vm.switch(account); drive() },modifier=Modifier.weight(1f),enabled=!s.busy) {
                                if (s.account==account.key) Glyph(Icons.Outlined.CheckCircle,mint,18)
                                Text(" "+account.nickname+" · "+stringResource(R.string.bound_folder))
                            }
                            Symbol(Icons.Outlined.RemoveCircleOutline,stringResource(R.string.label_remove_account)) { if (!s.busy) forget=account }
                        }
                    }
                    Hairline()
                    TextButton(enabled=!s.busy,onClick=access.webdav,modifier=Modifier.fillMaxWidth()) {
                        Glyph(Icons.Outlined.Dns,blue,20)
                        Spacer(Modifier.width(CloudSpace.sm))
                        Text(stringResource(R.string.webdav_add),style=CloudType.filter)
                    }
                    Hairline()
                    TextButton(enabled=!s.busy,onClick=access.folder,modifier=Modifier.fillMaxWidth()) {
                        Glyph(Icons.Outlined.FolderOpen,blue,20)
                        Spacer(Modifier.width(CloudSpace.sm))
                        Text(stringResource(R.string.choose_folder),style=CloudType.filter)
                    }
                }
                SettingsPage.TMDB -> {
                    Block {
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                            Text("TMDB",Modifier.weight(1f),style=CloudType.listTitle)
                            TextButton(onClick=openGuide) {
                                Glyph(Icons.AutoMirrored.Outlined.HelpOutline, blue, 18)
                                Spacer(Modifier.width(CloudSpace.xs))
                                Text(stringResource(R.string.tmdb_how),style=CloudType.filter)
                            }
                        }
                        Entry("API Key / Read Token", k.tmdb, secret=true, change=editor::editTmdb)
                        val testing = editor.checking.value
                        SoftButton(onClick=editor::testConnection,enabled=!testing && k.tmdb.isNotBlank() && !s.busy) {
                            if (testing) CircularProgressIndicator(Modifier.size(CloudSize.iconSmall),strokeWidth=CloudSize.iconStroke)
                            else Glyph(Icons.Outlined.NetworkCheck,LocalContentColor.current,18)
                            Spacer(Modifier.width(CloudSpace.sm))
                            Text(stringResource(if (testing) R.string.tmdb_testing else R.string.tmdb_test))
                        }
                        editor.result.value?.let { check ->
                            LaunchedEffect(check, k.tmdb) {
                                if (check == TmdbCheck.OK) vm.persistVerifiedTmdb(k.tmdb)
                            }
                            val result = when(check) {
                                TmdbCheck.OK -> if (k.tmdb == s.keys.tmdb) R.string.tmdb_ready else R.string.tmdb_unsaved
                                TmdbCheck.INVALID -> R.string.tmdb_invalid
                                TmdbCheck.FORMAT -> R.string.tmdb_format
                                TmdbCheck.RATE_LIMITED -> R.string.tmdb_limit
                                TmdbCheck.NETWORK -> R.string.tmdb_network
                                TmdbCheck.UNAVAILABLE -> R.string.tmdb_unavailable
                            }
                            Text(stringResource(result),style=CloudType.path,
                                color=if (check==TmdbCheck.OK) cloud.success.ink else cloud.danger.ink)
                        }
                        Sub(stringResource(R.string.label_metadata_language_english_fallback))
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(CloudSpace.sm)) {
                            listOf("zh-CN","en-US","zh-TW","ja-JP").forEach { lang ->
                                Choice(r.language==lang,{ r=r.copy(language=lang) },{ Text(lang,style=CloudType.filter) })
                            }
                        }
                    }
                    Sub("This product uses the TMDB API but is not endorsed or certified by TMDB.")
                }
                SettingsPage.AI -> {
                    Block {
                        Strong(stringResource(R.string.ai_presets_title))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm), verticalArrangement = Arrangement.spacedBy(CloudSpace.xs)) {
                            AiPreset.entries.forEach { preset ->
                                Choice(
                                    selected = k.endpoint.trimEnd('/') == preset.endpoint.trimEnd('/'),
                                    onClick = { editor.editAi(k.copy(endpoint = preset.endpoint, model = preset.model)) },
                                    label = { Text(preset.label, style = CloudType.filter) }
                                )
                            }
                        }
                        Hairline()
                        Sub(stringResource(R.string.label_filenames_go_to_this_endpoint_on_manual_requests))
                        Entry("HTTPS Base URL",k.endpoint) { editor.editAi(k.copy(endpoint=it.trim())) }
                        Entry("Model",k.model) { editor.editAi(k.copy(model=it.trim())) }
                        Entry("AI API Key",k.ai,secret=true) { editor.editAi(k.copy(ai=it.trim())) }
                        val testingAi = editor.checkingAi.value
                        SoftButton(onClick = editor::testAiConnection, enabled = !testingAi && k.ai.isNotBlank() && !s.busy) {
                            if (testingAi) CircularProgressIndicator(Modifier.size(CloudSize.iconSmall), strokeWidth = CloudSize.iconStroke)
                            else Glyph(Icons.Outlined.NetworkCheck, LocalContentColor.current, 18)
                            Spacer(Modifier.width(CloudSpace.sm))
                            Text(stringResource(if (testingAi) R.string.ai_testing else R.string.ai_test))
                        }
                        editor.aiResult.value?.let { check ->
                            val msg = when (check) {
                                AiCheck.OK -> R.string.ai_ready
                                AiCheck.INVALID -> R.string.ai_invalid
                                AiCheck.FORMAT -> R.string.ai_format
                                AiCheck.NETWORK -> R.string.ai_network
                                AiCheck.UNAVAILABLE -> R.string.ai_unavailable
                            }
                            Text(
                                stringResource(msg), style = CloudType.path,
                                color = if (check == AiCheck.OK) cloud.success.ink else cloud.danger.ink
                            )
                        }
                        Hairline()
                        Toggle(stringResource(R.string.label_use_for_uncertain_names),r.aiAuto) { r=r.copy(aiAuto=it) }
                    }
                }
                SettingsPage.NAMES -> {
                    var activeField by rememberSaveable { mutableIntStateOf(0) }
                    Block {
                        Strong(stringResource(R.string.preset_title))
                        Sub(stringResource(R.string.preset_subtitle))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm), verticalArrangement = Arrangement.spacedBy(CloudSpace.xs)) {
                            PlayerStrategy.entries.forEach { preset ->
                                Choice(
                                    selected = r.playerPreset == preset.id,
                                    onClick = { r = preset.apply(r) },
                                    label = { Text(preset.displayName, style = CloudType.filter) }
                                )
                            }
                        }
                        PlayerStrategy.from(r.playerPreset)?.let { current ->
                            val desc = when (current) {
                                PlayerStrategy.INFUSE -> R.string.preset_infuse_desc
                                PlayerStrategy.VIDHUB -> R.string.preset_vidhub_desc
                                PlayerStrategy.EMBY -> R.string.preset_emby_desc
                                PlayerStrategy.PLEX -> R.string.preset_plex_desc
                                PlayerStrategy.KODI -> R.string.preset_kodi_desc
                            }
                            Text(stringResource(desc), style = CloudType.metadata, color = cloud.brand.ink)
                        }
                    }
                    Block {
                        Sub(stringResource(R.string.label_start_with_title_end_in_ext_fields))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm)) {
                            Choice(activeField == 0, { activeField = 0 }, { Text(kindName(Kind.MOVIE), style = CloudType.metadata) })
                            Choice(activeField == 1, { activeField = 1 }, { Text(kindName(Kind.TV), style = CloudType.metadata) })
                            Choice(activeField == 2, { activeField = 2 }, { Text(stringResource(R.string.label_special), style = CloudType.metadata) })
                        }
                        Sub(stringResource(R.string.template_insert_vars))
                        val chips = listOf("{originalTitle}", "{year}", "{resolution}", "{hdr}", "{source}", "{videoCodec}", "{audio}", "{season:02d}", "{episode:02d}", "{episodeTitle}", "{tmdbId}")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            chips.forEach { token ->
                                Box(
                                    Modifier.clip(CloudShape.tag)
                                        .background(cloud.inset)
                                        .border(CloudSize.hairline, cloud.interactiveBorder, CloudShape.tag)
                                        .clickable {
                                            fun insert(t: String): String =
                                                if (t.endsWith(".{ext}")) t.removeSuffix(".{ext}") + "." + token + ".{ext}" else t + token
                                            r = when (activeField) {
                                                0 -> r.copy(movie = insert(r.movie), playerPreset = "custom")
                                                1 -> r.copy(series = insert(r.series), playerPreset = "custom")
                                                else -> r.copy(special = insert(r.special), playerPreset = "custom")
                                            }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 5.dp)
                                ) {
                                    Text("+ $token", style = CloudType.badge, color = cloud.text)
                                }
                            }
                        }
                        Entry(kindName(Kind.MOVIE),r.movie) { activeField = 0; r=r.copy(movie=it, playerPreset="custom") }; Sub(Naming.sample(r,0))
                        Entry(kindName(Kind.TV),r.series) { activeField = 1; r=r.copy(series=it, playerPreset="custom") }; Sub(Naming.sample(r,1))
                        Entry(stringResource(R.string.label_special),r.special) { activeField = 2; r=r.copy(special=it, playerPreset="custom") }; Sub(Naming.sample(r,2))
                        FlowRow {
                            TextButton(onClick={ val d=Rules(); r=r.copy(movie=d.movie,series=d.series,special=d.special,playerPreset="vidhub") }) { Text(stringResource(R.string.label_vidhub_defaults)) }
                            TextButton(onClick={ r=r.copy(movie="{title}.{originalTitle}.{year}.{resolution}.{ext}",playerPreset="custom") }) { Text(stringResource(R.string.label_bilingual_films)) }
                        }
                    }
                    TreePreviewCard(r)
                }
                SettingsPage.ORGANIZE -> {
                    Block {
                        Toggle(stringResource(R.string.rename_files),r.renameFiles) { r=r.copy(renameFiles=it) }
                        Hairline()
                        Toggle(stringResource(R.string.rename_folders),r.renameFolders) { r=r.copy(renameFolders=it) }
                        if (r.renameFolders) {
                            Sub(stringResource(R.string.folder_hint))
                            Entry(stringResource(R.string.movie_folder),r.movieFolder) { r=r.copy(movieFolder=it) }
                            Entry(stringResource(R.string.series_folder),r.seriesFolder) { r=r.copy(seriesFolder=it) }
                            Hairline()
                            Toggle(stringResource(R.string.rename_seasons),r.renameSeasons) { r=r.copy(renameSeasons=it) }
                            if (r.renameSeasons) Entry(stringResource(R.string.season_folder),r.seasonFolder) { r=r.copy(seasonFolder=it) }
                        }
                        Hairline()
                        Toggle(stringResource(R.string.label_strict),r.strict) { r=r.copy(strict=it) }
                        Hairline()
                        Toggle(stringResource(R.string.label_sync_sidecars),r.sync) { r=r.copy(sync=it) }
                        Hairline()
                        Toggle(stringResource(R.string.label_organize_into_folders),r.archive) { r=r.copy(archive=it) }
                        if (r.archive) Sub(stringResource(R.string.label_create_title_and_season_folders_under_the_scan_r))
                        Hairline()
                        Toggle(stringResource(R.string.label_upload_nfo),r.nfo) { r=r.copy(nfo=it) }
                        Hairline()
                        Toggle(stringResource(R.string.organize_tvshow_nfo),r.tvshowNfo) { r=r.copy(tvshowNfo=it) }
                        Hairline()
                        Toggle(stringResource(R.string.label_upload_posters),r.poster) { r=r.copy(poster=it) }
                        Hairline()
                        Toggle(stringResource(R.string.organize_fanart),r.fanart) { r=r.copy(fanart=it) }
                        Hairline()
                        Toggle(stringResource(R.string.organize_folder_cover),r.folderCover) { r=r.copy(folderCover=it) }
                        if (r.tvshowNfo || r.fanart || r.folderCover) Sub(stringResource(R.string.organize_artwork_hint))
                        Hairline()
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(CloudSpace.sm)) {
                            Conflict.entries.forEach { c -> Choice(r.conflict==c,{ r=r.copy(conflict=c) },{ Text(conflictLabel(c)) }) }
                        }
                        if (r.conflict==Conflict.IGNORE) Sub(stringResource(R.string.label_the_provider_may_allow_duplicates_or_reject_writ))
                        Sub(stringResource(R.string.label_write_interval)+" · ${r.interval} ms")
                        Slider(r.interval.toFloat(),{ r=r.copy(interval=it.toInt()/50*50) },valueRange=300f..2000f)
                    }
                    TreePreviewCard(r)
                }
                SettingsPage.BACKUP -> HistoryBackupCard(vm, s, stringResource(R.string.ui_backup))
                SettingsPage.APPEARANCE -> AppearanceScreen()
                SettingsPage.UPDATE -> UpdateScreen()
                SettingsPage.LANGUAGE -> {
                    val current = currentLanguage()
                    Block(Modifier.selectableGroup()) {
                        listOf("", "zh-CN", "en-US").forEachIndexed { index, code ->
                            if (index > 0) Hairline()
                            val active = current == code
                            Row(Modifier.fillMaxWidth().heightIn(min = CloudSize.minTouch)
                                .selectable(active, role = Role.RadioButton) { if (!active) locale(code) },
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(languageName(code), Modifier.weight(1f), style = CloudType.listTitle,
                                    color = if (active) cloud.brand.ink else cloud.text)
                                if (active) Glyph(Icons.Outlined.Check, blue)
                            }
                        }
                    }
                }
            }
        }
        if (page.editable) Box(Modifier.widthIn(max = 620.dp).fillMaxWidth().padding(horizontal = CloudSpace.pageHorizontal)) {
            ActionTray {
                Action(stringResource(R.string.label_save_settings), Icons.Outlined.Done, s.loaded && !s.busy && dirty) {
                    if (s.plans.isNotEmpty()) confirm = true else vm.save(r,k,page)
                }
            }
        }
    }
    if (discard) AlertDialog(onDismissRequest = { discard = false },
        title = { Strong(stringResource(R.string.settings_unsaved)) },
        dismissButton = { TextButton(onClick = { discard = false }) { Text(stringResource(R.string.settings_keep)) } },
        confirmButton = { TextButton(onClick = { discard = false; back() }) {
            Text(stringResource(R.string.settings_discard), color = cloud.danger.ink)
        } })
    if (confirm) Confirm(stringResource(R.string.label_save_and_clear_preview),stringResource(R.string.label_rescan_to_use_these_rules),{ confirm=false }) { vm.save(r,k,page) }
    forget?.let { a -> Confirm(stringResource(R.string.label_remove_local_credentials),if (a.isOpenList) stringResource(R.string.ol_revoke) else a.nickname,{ forget=null }) { vm.remove(a) } }
}

@Composable
private fun TreePreviewCard(rules: Rules) {
    var tv by rememberSaveable { mutableStateOf(true) }
    val lines = remember(rules, tv) { ScraperPreview.treeLines(rules, tv) }
    Block {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Glyph(Icons.Outlined.AccountTree, blue, 20)
            Spacer(Modifier.width(CloudSpace.sm))
            Strong(stringResource(R.string.template_tree_title), Modifier.weight(1f))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm)) {
            Choice(!tv, { tv = false }, { Text(stringResource(R.string.template_tree_movie), style = CloudType.metadata) })
            Choice(tv, { tv = true }, { Text(stringResource(R.string.template_tree_tv), style = CloudType.metadata) })
        }
        Column(
            Modifier.fillMaxWidth().clip(CloudShape.input)
                .background(cloud.inset)
                .border(CloudSize.hairline, cloud.cardBorder, CloudShape.input)
                .padding(CloudSpace.md),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            lines.forEach { line ->
                Text(
                    line,
                    style = CloudType.metadata.copy(fontFamily = FontFamily.Monospace),
                    color = if (line.endsWith("/")) cloud.brand.ink else cloud.text
                )
            }
        }
    }
}

