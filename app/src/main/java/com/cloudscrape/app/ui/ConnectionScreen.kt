package com.cloudscrape.app.ui

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.*
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.cloudscrape.app.BuildConfig
import com.cloudscrape.app.R
import com.cloudscrape.app.data.Account
import com.cloudscrape.app.data.MobileAuthorization
import com.cloudscrape.app.data.WebDavCheck
import com.cloudscrape.app.data.checkWebDav
import com.cloudscrape.app.ui.theme.*
import kotlinx.coroutines.launch

data class AccessActions(val ali: () -> Unit, val folder: () -> Unit, val webdav: () -> Unit, val reauthorize: (Account)->Unit, val options: () -> Unit)
private enum class AccessNotice { NO_PICKER }

private fun pickerIntent() = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)

@Composable fun rememberAccessActions(vm: LibraryViewModel): AccessActions {
    val context = LocalContext.current
    val pm = context.packageManager
    var notice by rememberSaveable { mutableStateOf<AccessNotice?>(null) }
    var showWebDav by rememberSaveable { mutableStateOf(false) }
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        val uri = data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null) {
            vm.addFolder(uri,data.flags)
        }
    }
    val folder: ()->Unit = {
        notice = null
        runCatching { tree.launch(pickerIntent()) }.onFailure { notice=AccessNotice.NO_PICKER }
    }

    val add: (Account?)->Unit = add@{ prior ->
        if (BuildConfig.ALI_CLIENT_ID.isNotEmpty() && prior?.isOpenList!=true) {
            val auth=Intent(Intent.ACTION_VIEW,vm.startOAuth(prior).toUri()).setPackage(MobileAuthorization.PACKAGE)
            if (auth.resolveActivity(pm)!=null && runCatching { context.startActivity(auth) }.isSuccess) return@add
            vm.cancelOAuth()
        }
        if (prior != null) {
            vm.showAli(prior)
        } else if (runCatching { pm.getPackageInfo(MobileAuthorization.PACKAGE,0) }.isFailure) {
            vm.showAli(error = context.getString(R.string.alipan_missing))
        } else {
            vm.showAli()
            vm.beginAli("resource","AliPan · " + context.getString(R.string.label_resource))
        }
    }
    LifecycleResumeEffect(vm) {
        vm.returnedFromAli()
        onPauseOrDispose { }
    }
    val session by vm.aliBinding.collectAsStateWithLifecycle()
    session?.let { BindAli(vm,it) }
    if (showWebDav) WebDavDialog(vm) { showWebDav = false }
    if (notice!=null) AlertDialog(onDismissRequest={ notice=null },
        title={ Strong(stringResource(R.string.picker_missing)) },
        text={ Text(stringResource(R.string.picker_missing_help)) },
        confirmButton={ TextButton(onClick={ notice=null }) { Text(stringResource(R.string.label_close)) } })
    return AccessActions({ add(null) },folder,{ showWebDav = true },{ add(it) },{ vm.showAli() })
}

@Composable private fun WebDavDialog(vm: LibraryViewModel, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("") }
    var user by rememberSaveable { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<WebDavCheck?>(null) }
    Dialog(onDismissRequest = close, properties = DialogProperties(
        usePlatformDefaultWidth = false,
        securePolicy = SecureFlagPolicy.SecureOn
    )) {
        Surface(
            Modifier.safeDrawingPadding().imePadding().padding(CloudSpace.lg)
                .widthIn(max = CloudSize.dialogWidth).fillMaxWidth().heightIn(max = CloudSize.dialogHeight),
            shape = CloudShape.dialog, color = cloud.dialog
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(CloudSpace.sheetPadding),
                verticalArrangement = Arrangement.spacedBy(CloudSpace.md)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Glyph(Icons.Outlined.Dns, blue, 26)
                    Spacer(Modifier.width(CloudSpace.sm))
                    Strong(stringResource(R.string.webdav_connect), Modifier.weight(1f))
                    Symbol(Icons.Outlined.Close, stringResource(R.string.label_close), action = close)
                }
                Sub(stringResource(R.string.webdav_intro))
                Entry(stringResource(R.string.webdav_name), name) { name = it }
                Entry(stringResource(R.string.webdav_url), url) { url = it.trim(); result = null }
                Entry(stringResource(R.string.webdav_user), user) { user = it.trim(); result = null }
                Entry(stringResource(R.string.webdav_pass), pass, secret = true) { pass = it; result = null }
                SoftButton(
                    onClick = {
                        testing = true; result = null
                        scope.launch {
                            result = checkWebDav(url, user, pass)
                            testing = false
                        }
                    },
                    enabled = !testing && url.isNotBlank()
                ) {
                    if (testing) CircularProgressIndicator(Modifier.size(CloudSize.iconSmall), strokeWidth = CloudSize.iconStroke)
                    else Glyph(Icons.Outlined.NetworkCheck, LocalContentColor.current, 18)
                    Spacer(Modifier.width(CloudSpace.sm))
                    Text(stringResource(if (testing) R.string.webdav_testing else R.string.webdav_test))
                }
                result?.let { status ->
                    val textRes = when (status) {
                        WebDavCheck.OK -> R.string.webdav_ok
                        WebDavCheck.INVALID_URL -> R.string.webdav_bad_url
                        WebDavCheck.UNAUTHORIZED -> R.string.webdav_auth_failed
                        WebDavCheck.NETWORK -> R.string.webdav_network
                        WebDavCheck.UNAVAILABLE -> R.string.webdav_unavailable
                    }
                    Text(
                        stringResource(textRes),
                        style = CloudType.path,
                        color = if (status == WebDavCheck.OK) cloud.success.ink else cloud.danger.ink
                    )
                }
                Action(
                    stringResource(R.string.webdav_connect),
                    Icons.Outlined.CloudDone,
                    enabled = !testing && url.startsWith("https://", true)
                ) {
                    val p = pass
                    pass = ""
                    close()
                    vm.addWebDav(name, url, user, p)
                }
            }
        }
    }
}

@Composable private fun BindAli(vm: LibraryViewModel, state: AliBinding) {
    val context=LocalContext.current
    val phase=state.phase
    val waiting=phase==LoginPhase.WAITING || phase==LoginPhase.CONFIRMING
    var drive by rememberSaveable(state.type) { mutableStateOf(state.type) }
    var manual by rememberSaveable(phase) { mutableStateOf(false) }
    var token by remember { mutableStateOf("") }
    val title=stringResource(when (drive) {
        "resource" -> R.string.label_resource
        "backup" -> R.string.label_backup
        else -> R.string.label_default
    })
    val label="AliPan · $title"
    fun open(intent: Intent)=runCatching { context.startActivity(intent) }.isSuccess
    var unavailable by remember(state.link) { mutableStateOf(false) }
    val client = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // The return itself is not proof of consent. Only AliPan's status API is authoritative.
        vm.returnedFromAli()
    }
    fun launchClient(retry: Boolean = false) {
        if (state.link.isBlank()) return
        val uri=state.link.toUri()
        val fallback=uri.getQueryParameter("url") ?: return
        // Some client releases accept a scheme but route it to the home tab.
        // On an explicit retry prefer the official HTTPS handler in the same package.
        val links = if (retry) listOf(fallback,state.link) else listOf(state.link,fallback)
        unavailable = links.none { url ->
            val intent=Intent(Intent.ACTION_VIEW,url.toUri()).setPackage(MobileAuthorization.PACKAGE)
            intent.resolveActivity(context.packageManager) != null && runCatching { client.launch(intent) }.isSuccess
        }
    }
    LaunchedEffect(state.launch) {
        if (state.launch) {
            vm.openedAli()
            launchClient()
        }
    }
    Dialog(onDismissRequest=vm::dismissAli,properties=DialogProperties(
        usePlatformDefaultWidth=false,
        securePolicy=if (manual) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit
    )) {
        Surface(Modifier.safeDrawingPadding().imePadding().padding(CloudSpace.lg).widthIn(max=CloudSize.dialogWidth).fillMaxWidth().heightIn(max=CloudSize.dialogHeight),
            shape=CloudShape.dialog,color=cloud.dialog) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(CloudSpace.sheetPadding),
                verticalArrangement=Arrangement.spacedBy(CloudSpace.md)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Glyph(Icons.Outlined.Cloud,blue,26)
                    Spacer(Modifier.width(CloudSpace.sm))
                    Strong(stringResource(if (waiting) R.string.ol_wait_title else if (vm.reauthorizing) R.string.account_relink else R.string.label_connect_alipan_2),Modifier.weight(1f))
                    if (phase!=LoginPhase.MOUNTING) Symbol(Icons.Outlined.Close,stringResource(R.string.label_close),action=vm::dismissAli)
                }
                when {
                    phase==LoginPhase.CHOICE -> {
                        if (vm.reauthorizing) Text(stringResource(R.string.reauth_notice),color=cloud.warning.ink,style=CloudType.path)
                        Sub(stringResource(R.string.ol_select))
                        FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(CloudSpace.xs)) {
                            listOf("resource" to R.string.label_resource,"backup" to R.string.label_backup,
                                "default" to R.string.label_default).forEach { (key,res) ->
                                Choice(selected=drive==key,onClick={ drive=key },label={
                                    Text(stringResource(res),style=CloudType.metadata)
                                })
                            }
                        }
                        Column(Modifier.fillMaxWidth().background(panel,shape).padding(CloudSpace.md),
                            verticalArrangement=Arrangement.spacedBy(CloudSpace.sm)) {
                            Text(stringResource(R.string.ol_via),fontWeight=FontWeight.SemiBold,color=cloud.brand.ink,style=CloudType.fileName)
                            Text(stringResource(R.string.ol_scope),style=CloudType.path)
                            Sub(stringResource(R.string.ol_privacy))
                        }
                        state.error?.let { Text(it,color=cloud.warning.ink,style=CloudType.path) }
                        if (!manual) {
                            Action(stringResource(R.string.ol_start),Icons.AutoMirrored.Outlined.OpenInNew) { vm.beginAli(drive,label) }
                            TextButton(onClick={ manual=true },modifier=Modifier.align(Alignment.CenterHorizontally)) {
                                Text(stringResource(R.string.ol_alternative),style=CloudType.metadata)
                            }
                        } else {
                            Sub(stringResource(R.string.ol_manual_hint))
                            TextButton(onClick={
                                if (!open(Intent(Intent.ACTION_VIEW,"https://api.oplist.org/".toUri())))
                                    Toast.makeText(context,"https://api.oplist.org/",Toast.LENGTH_LONG).show()
                            }) { Text(stringResource(R.string.ol_web)) }
                            Entry("OpenList Refresh Token",token,secret=true) { token=it.trim() }
                            Action(stringResource(R.string.ol_mount),Icons.Outlined.CloudDone,token.isNotBlank()) {
                                vm.beginAli(drive,label,token)
                                token=""
                            }
                            TextButton(onClick={ token=""; manual=false }) { Text(stringResource(R.string.ol_back)) }
                        }
                    }
                    waiting -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(stringResource(if (phase==LoginPhase.CONFIRMING) R.string.ol_confirm else R.string.ol_wait),
                            color=cloud.brand.ink,style=CloudType.fileName)
                        if (unavailable) Text(stringResource(R.string.ol_no_link),color=cloud.warning.ink,style=CloudType.path)
                        Text(stringResource(R.string.ol_step),style=CloudType.path)
                        Action(stringResource(R.string.ol_open),Icons.AutoMirrored.Outlined.OpenInNew) { launchClient(retry=true) }
                        TextButton(onClick={ vm.restartAli() },modifier=Modifier.align(Alignment.CenterHorizontally)) {
                            Text(stringResource(R.string.ol_another))
                        }
                    }
                    else -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(stringResource(if (phase==LoginPhase.MOUNTING) R.string.ol_loading else R.string.ol_request))
                    }
                }
            }
        }
    }
}

// 小幅矢量插画，跟随系统主题，不使用网络图片。
@Composable private fun LibraryMark() {
    val palette = cloud
    Canvas(Modifier.width(CloudSize.illustrationWidth).aspectRatio(1.4f)) {
        val u = size.width / 184f
        fun round(x: Float, y: Float, w: Float, h: Float, radius: Float, color: Color) {
            drawRoundRect(color, Offset(x*u,y*u), Size(w*u,h*u), CornerRadius(radius*u))
        }
        drawOval(palette.brand.container,Offset(10*u,104*u),Size(164*u,16*u))
        drawCircle(palette.brand.container,58*u,Offset(91*u,62*u))
        drawCircle(palette.folder,4*u,Offset(27*u,32*u))
        drawCircle(palette.brand.accent,3*u,Offset(168*u,88*u))
        rotate(-8f,Offset(86*u,66*u)) {
            round(37f,35f,47f,25f,8f,palette.folderBack)
            round(37f,44f,102f,59f,10f,palette.folderBack)
            rotate(16f,Offset(94*u,63*u)) {
                round(67f,13f,63f,77f,8f,palette.surface)
                round(72f,18f,53f,58f,5f,palette.brand.accent)
                drawCircle(palette.folder,6*u,Offset(108*u,31*u))
                val mountain = Path().apply {
                    moveTo(72*u,48*u); lineTo(88*u,33*u); lineTo(103*u,48*u)
                    lineTo(114*u,40*u); lineTo(125*u,50*u); lineTo(125*u,62*u)
                    lineTo(72*u,62*u); close()
                }
                drawPath(mountain,palette.brand.container)
            }
            round(37f,54f,102f,49f,10f,palette.folder)
            round(47f,64f,26f,4f,2f,palette.folderHighlight)
        }
        val center = Offset(137*u,86*u)
        drawCircle(palette.surface,25*u,center)
        drawCircle(palette.brand.accent,21*u,center)
        val play = Path().apply {
            moveTo(132*u,77*u); lineTo(146*u,86*u); lineTo(132*u,95*u); close()
        }
        drawPath(play,palette.onBrand)
    }
}

@Composable fun ConnectionScreen(s: State, access: AccessActions, settings: () -> Unit) {
    Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
        Column(Modifier.widthIn(max=CloudSize.loginWidth).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal=CloudSpace.pageHorizontal,vertical=CloudSpace.md)
            .background(surface,CloudShape.group).padding(CloudSpace.xl),
            horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(CloudSpace.md)) {
            LibraryMark()
            Text(stringResource(R.string.connect_library),style=CloudType.pageTitle,textAlign=TextAlign.Center)
            Text(stringResource(R.string.connect_intro),style=CloudType.introduction,color=cloud.body,textAlign=TextAlign.Center)
            Spacer(Modifier.height(CloudSpace.xs))
            if (s.loaded && s.accounts.none { !it.isFolder })
                Action(stringResource(R.string.label_connect_alipan_2),Icons.Outlined.Cloud,!s.busy,access.ali)
            else if (s.loaded) Action(stringResource(R.string.label_manage_accounts),Icons.Outlined.ManageAccounts,!s.busy,settings)
            if (s.loaded && s.accounts.none { !it.isFolder })
                TextButton(onClick=access.options, enabled=!s.busy) { Text(stringResource(R.string.ol_options)) }
            SoftButton(enabled=!s.busy,onClick=access.webdav,modifier=Modifier.fillMaxWidth().heightIn(min=CloudSize.minButtonHeight)) {
                Glyph(Icons.Outlined.Dns,blue,20)
                Spacer(Modifier.width(CloudSpace.sm))
                Text(stringResource(R.string.webdav_add),style=CloudType.button)
            }
            SoftButton(enabled=!s.busy,onClick=access.folder,modifier=Modifier.fillMaxWidth().heightIn(min=CloudSize.minButtonHeight)) {
                Glyph(Icons.Outlined.FolderOpen,blue,20)
                Spacer(Modifier.width(CloudSpace.sm))
                Text(stringResource(R.string.choose_folder),style=CloudType.button)
            }
            Text(stringResource(if (BuildConfig.ALI_CLIENT_ID.isEmpty()) R.string.grant_hint else R.string.grant_hint_registered),
                style=CloudType.metadata,color=muted,textAlign=TextAlign.Center)
            if (s.accounts.isNotEmpty() && s.accounts.all { it.isFolder }) TextButton(onClick=settings) { Text(stringResource(R.string.label_manage_accounts)) }
        }
    }
}
