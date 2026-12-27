@file:OptIn(ExperimentalLayoutApi::class)
package com.cloudscrape.app.ui

import android.text.format.Formatter
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import coil.compose.AsyncImage
import com.cloudscrape.app.R
import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.*
import com.cloudscrape.app.ui.theme.*

@Composable internal fun NameDialog(file:CloudFile,initial:String,close:()->Unit,save:(String)->Unit) {
    val suffix=SafeName.suffix(file)
    val stem=initial.removeSuffix(suffix)
    var value by rememberSaveable(file.id,stateSaver=TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(stem,TextRange(0,stem.length)))
    }
    val full=value.text+suffix
    val valid=value.text.isNotBlank() && SafeName.valid(full)
    AlertDialog(onDismissRequest=close, containerColor=cloud.dialog, shape=CloudShape.dialog,
        title={ Strong(stringResource(R.string.manual_rename)) },
        text={
            Column(verticalArrangement=Arrangement.spacedBy(CloudSpace.md)) {
                Sub(file.name)
                OutlinedTextField(value,{ value=it },modifier=Modifier.fillMaxWidth(),singleLine=true,
                    shape=CloudShape.input,isError=!valid,label={ Text(stringResource(R.string.new_name)) },
                    suffix={ if (suffix.isNotEmpty()) Text(suffix,color=blue,fontWeight=FontWeight.Bold) })
                if (!valid) Text(stringResource(R.string.bad_name),style=CloudType.metadata,color=cloud.danger.ink)
                else if (suffix.isNotEmpty()) Sub(stringResource(R.string.keep_ext)+"  "+suffix)
            }
        },confirmButton={
            TextButton(enabled=valid && full!=file.name,onClick={ close(); save(full) }) {
                Text(stringResource(R.string.label_confirm))
            }
        },dismissButton={ TextButton(onClick=close) { Text(stringResource(R.string.label_cancel)) } })
}

@Composable internal fun FileMenu(vm:LibraryViewModel,file:CloudFile,enabled:Boolean,canTrash:Boolean=true) {
    var expanded by remember { mutableStateOf(false) }
    var action by rememberSaveable(file.id) { mutableIntStateOf(0) }
    Box {
        IconButton(enabled=enabled,onClick={ expanded=true }) {
            Glyph(Icons.Outlined.MoreVert,muted,22,stringResource(R.string.more_actions)+" "+file.name)
        }
        DropdownMenu(shape=CloudShape.card,containerColor=cloud.dialog,tonalElevation=CloudSize.surfaceElevation,shadowElevation=CloudSize.posterElevation,expanded=expanded,onDismissRequest={ expanded=false }) {
            DropdownMenuItem(text={ Text(stringResource(R.string.manual_rename)) },enabled=enabled,
                leadingIcon={ Glyph(Icons.Outlined.DriveFileRenameOutline,blue) },
                onClick={ expanded=false; action=1 })
            if (canTrash) {
                Hairline(Modifier.padding(horizontal=CloudSpace.md))
                DropdownMenuItem(text={ Text(stringResource(R.string.manual_delete),color=cloud.danger.ink) },enabled=enabled,
                    leadingIcon={ Glyph(Icons.Outlined.DeleteOutline,danger) },
                    onClick={ expanded=false; action=2 })
            }
        }
    }
    if (action==1) NameDialog(file,file.name,{ action=0 }) { vm.rename(file,it) }
    if (action==2) AlertDialog(onDismissRequest={ action=0 }, containerColor=cloud.dialog, shape=CloudShape.dialog,
        icon={ Glyph(if (file.folder) Icons.Outlined.Warning else Icons.Outlined.DeleteOutline,danger,32) },
        title={ Strong(stringResource(R.string.trash_title)) },
        text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(CloudSpace.md)) {
                Pill(stringResource(if (file.folder) R.string.label_folder else R.string.file_type))
                Text(file.name,style=CloudType.fileName)
                if (file.folder) Text(stringResource(R.string.trash_risk),
                    Modifier.fillMaxWidth().background(cloud.danger.container,CloudShape.input).padding(CloudSpace.md),
                    color=cloud.danger.ink,style=CloudType.filter)
            }
        },confirmButton={
            Button(enabled=enabled,onClick={ action=0; vm.trash(file) },colors=ButtonDefaults.buttonColors(containerColor=danger,contentColor=cloud.onDanger)) {
                Text(stringResource(R.string.trash_confirm))
            }
        },dismissButton={ TextButton(onClick={ action=0 }) { Text(stringResource(R.string.label_cancel)) } })
}

@Composable internal fun LinkedCard(a:Account,expired:Boolean,s:State,vm:LibraryViewModel,
    access:AccessActions,drive:()->Unit,unlink:()->Unit) {
    val context=LocalContext.current
    val active=a.key==s.account && s.profile!=null
    val nickname=a.nickname.ifBlank { if (a.isWebDav) "WebDAV" else "AliPan" }
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(CloudSpace.md)) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(CloudSpace.md)) {
            Box(Modifier.size(CloudSize.avatar).clip(CloudShape.avatar).background(cloud.selected),contentAlignment=Alignment.Center) {
                Glyph(if (a.isWebDav) Icons.Outlined.Dns else Icons.Outlined.Cloud,blue,25)
                if (a.avatar.isNotBlank()) AsyncImage(a.avatar,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
            }
            Column(Modifier.weight(1f)) {
                Strong(nickname)
                if (a.isWebDav) Sub(a.client)
                else if (a.isOpenList && nickname.startsWith("AliPan ·")) Sub(stringResource(R.string.account_source_alias))
            }
            if (!expired) Pill(stringResource(R.string.account_linked),mint)
        }
        if (expired) Text(stringResource(R.string.account_expired),color=cloud.warning.ink,style=CloudType.filter)
        if (a.total>0) {
            Sub(Formatter.formatFileSize(context,a.used)+" / "+Formatter.formatFileSize(context,a.total))
            CapacityBar((a.used.toFloat()/a.total).coerceIn(0f,1f))
        } else if (!a.isWebDav) Sub(stringResource(R.string.account_space_missing))
        if (!active && !expired) TextButton(enabled=!s.busy,onClick={ vm.switch(a); drive() }) {
            Text(stringResource(R.string.account_open))
        }
        Hairline()
        FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(CloudSpace.sm)) {
            SoftButton(enabled=!s.busy,onClick={ vm.refreshAccount(a) }) { Text(stringResource(R.string.account_refresh)) }
            if (!a.isWebDav) SoftButton(enabled=!s.busy,onClick={ access.reauthorize(a) }) { Text(stringResource(R.string.account_relink)) }
            SoftButton(enabled=!s.busy,onClick=unlink,background=cloud.danger.container,tint=cloud.danger.ink) {
                Text(stringResource(R.string.account_unlink))
            }
        }
    }
}
