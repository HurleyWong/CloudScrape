package com.cloudscrape.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import com.cloudscrape.app.R
import com.cloudscrape.app.ui.theme.*

@Composable
internal fun DriveSearchButton(enabled: Boolean, open: () -> Unit) {
    Row(Modifier.padding(top=CloudSpace.sm).fillMaxWidth().clip(CloudShape.input)
        .background(surface).border(CloudSize.cardBorder, cloud.interactiveBorder, CloudShape.input)
        .clickable(enabled=enabled,onClick=open)
        .heightIn(min=CloudSize.minTouch).padding(horizontal=CloudSpace.md),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(CloudSpace.sm)) {
        Glyph(Icons.Outlined.Search,muted,19)
        Text(stringResource(R.string.drive_find),style=CloudType.path,color=muted)
    }
}

@Composable
internal fun DriveSearchScreen(vm: LibraryViewModel,s: State,q: DriveFind,settings: () -> Unit,scan: () -> Unit) {
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    val list = rememberLazyListState(q.first,q.offset)
    val expired = remember(s.accounts, s.account) { s.accounts.any { it.key == s.account && it.expired } }
    val favoriteIds = remember(s.favorites) { s.favorites.mapTo(hashSetOf()) { it.id } }
    BackHandler { if (!s.busy) vm.closeFind() }
    LaunchedEffect(Unit) { if (q.query.isEmpty()) requester.requestFocus() }
    LaunchedEffect(q.query,q.hereOnly) { if (q.first==0 && q.offset==0) list.scrollToItem(0) }
    Column(Modifier.fillMaxSize().padding(horizontal=CloudSpace.pageHorizontal)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            TextField(value=q.query,onValueChange={ vm.runFind(it,q.hereOnly) },
                modifier=Modifier.weight(1f).focusRequester(requester),
                enabled=!s.busy, singleLine=true, shape=CloudShape.card, textStyle=CloudType.body,
                leadingIcon={ Glyph(Icons.Outlined.Search,blue,21) },
                trailingIcon={ if (q.query.isNotEmpty()) Symbol(Icons.Outlined.Close,
                    stringResource(R.string.drive_find_clear)) { vm.runFind("",q.hereOnly); requester.requestFocus() } },
                placeholder={ Text(stringResource(R.string.drive_find),style=CloudType.path) },
                keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),
                keyboardActions=KeyboardActions(onSearch={ focus.clearFocus(); vm.runFind(q.query,q.hereOnly,true) }),
                colors=TextFieldDefaults.colors(focusedContainerColor=surface,unfocusedContainerColor=surface,
                    focusedIndicatorColor=surface,unfocusedIndicatorColor=surface))
            TextButton(onClick=vm::closeFind,enabled=!s.busy) { Text(stringResource(R.string.label_cancel)) }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(CloudSpace.sm)) {
            listOf(false,true).forEach { here ->
                Choice(q.hereOnly==here, { if (here!=q.hereOnly) vm.runFind(q.query,here,true) },
                    label={ Text(stringResource(if (here) R.string.drive_find_here else R.string.drive_find_all)) },
                    enabled=!s.busy)
            }
            if (q.hits.isNotEmpty()) Sub(stringResource(R.string.drive_found,q.hits.size))
        }
        if (q.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (q.paused && q.error==null) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Sub(stringResource(R.string.drive_find_partial),Modifier.weight(1f))
                TextButton(enabled=!s.busy,onClick={ vm.runFind(q.query,q.hereOnly,true) }) {
                    Text(stringResource(R.string.drive_retry))
                }
            }
        }
        if (q.error!=null) {
            Block {
                Text(if (expired) stringResource(R.string.drive_find_reauth) else q.error,
                    style=CloudType.path,color=cloud.danger.ink)
                TextButton(onClick={ if (expired) settings() else vm.runFind(q.query,q.hereOnly,true) }) {
                    Text(stringResource(if (expired) R.string.label_settings else R.string.drive_retry))
                }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state=list,
            contentPadding=PaddingValues(vertical=CloudSpace.sm)) {
            if (q.hits.isEmpty() && q.error == null) item {
                when {
                    q.query.isBlank() -> Empty(Icons.Outlined.Search,stringResource(R.string.drive_find),
                        stringResource(if (q.hereOnly) R.string.drive_find_here_help else R.string.drive_find_help))
                    q.loading -> Sub(stringResource(R.string.drive_finding), Modifier.padding(CloudSpace.lg))
                    else -> Empty(Icons.Outlined.SearchOff,stringResource(R.string.drive_empty),stringResource(R.string.drive_empty_hint))
                }
            }
            itemsIndexed(q.hits,key={ _,hit -> hit.file.id }, contentType = { _, hit -> if (hit.file.folder) "folder" else "file" }) { index,hit ->
                DriveEntry(
                    vm = vm,
                    f = hit.file,
                    sortField = s.sort.sortField,
                    starred = hit.file.id in favoriteIds,
                    busy = s.busy,
                    folderSource = s.folderSource,
                    canManualRename = s.canManualRename,
                    canTrash = s.canTrash,
                    index = index,
                    count = q.hits.size,
                    grid = false,
                    select = hit.file.id in q.picked,
                    path = hit.path,
                    pick = { vm.pickHit(hit.file.id) },
                    enter = { focus.clearFocus(); vm.openHit(hit, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset) },
                )
            }
        }
        if (q.picked.isNotEmpty()) ActionTray {
            Action(stringResource(R.string.label_identify_2)+"  ·  "+q.picked.size,
                Icons.Outlined.CenterFocusStrong,!s.busy) { focus.clearFocus(); scan() }
        }
    }
}
