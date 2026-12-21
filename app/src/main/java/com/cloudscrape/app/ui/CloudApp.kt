@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
package com.cloudscrape.app.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.compose.*
import com.cloudscrape.app.R
import com.cloudscrape.app.work.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import android.provider.Settings
import com.cloudscrape.app.ui.theme.*

// 原有颜色名称仅作为语义别名，页面从同一套主题读取。
val bg: Color @Composable get() = cloud.background
val surface: Color @Composable get() = cloud.surface
val panel: Color @Composable get() = cloud.inset
val blue: Color @Composable get() = cloud.brand.accent
val primary: Color @Composable get() = cloud.brand.accent
val muted: Color @Composable get() = cloud.meta
val mint: Color @Composable get() = cloud.success.accent
val amber: Color @Composable get() = cloud.warning.accent
val danger: Color @Composable get() = cloud.danger.accent
val shape = CloudShape.card
val scheme: ColorScheme @Composable get() = MaterialTheme.colorScheme

@Composable fun Glyph(icon: ImageVector, color: Color = muted, size: Int = 22, desc: String? = null) =
    Icon(icon, desc, Modifier.size(size.dp), tint = color)

@Composable fun Symbol(icon: ImageVector, desc: String, color: Color=muted, action: () -> Unit) {
    IconButton(onClick = action, modifier = Modifier.sizeIn(CloudSize.minTouch, CloudSize.minTouch)) {
        Glyph(icon, color, 22, desc)
    }
}

@Composable fun Pill(text: String, color: Color=blue) {
    val tone = when (color) {
        mint -> cloud.success
        amber -> cloud.warning
        danger -> cloud.danger
        muted -> cloud.unmatched
        else -> cloud.brand
    }
    Row(
        Modifier.background(tone.container, CloudShape.pill)
            .padding(horizontal = CloudSpace.badgeHorizontal, vertical = CloudSpace.badgeVertical),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CloudSpace.xs),
    ) {
        if (color == amber || color == mint || color == danger) {
            Box(Modifier.size(CloudSize.badgeDot).background(tone.accent, CircleShape))
        }
        Text(text, color = tone.ink, style = CloudType.badge,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable fun Sub(text: String, modifier: Modifier=Modifier) =
    Text(text, modifier, color = muted, style = CloudType.metadata)

@Composable fun Strong(text: String, modifier: Modifier=Modifier) =
    Text(text, modifier, color = cloud.text, style = CloudType.sectionTitle)

@Composable fun Block(modifier: Modifier=Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(shape).background(surface).padding(CloudSpace.cardPadding),
        verticalArrangement = Arrangement.spacedBy(CloudSpace.md), content = content
    )
}

@Composable fun Action(label: String, icon: ImageVector, enabled: Boolean=true, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val color by animateColorAsState(
        if (pressed) cloud.pressed else primary, tween(CloudMotion.pressMillis), label = "press"
    )
    Button(
        onClick = onClick, enabled = enabled, interactionSource = interaction,
        modifier = Modifier.fillMaxWidth().heightIn(min = CloudSize.minButtonHeight),
        colors = ButtonDefaults.buttonColors(
            containerColor = color, contentColor = cloud.onBrand,
            disabledContainerColor = cloud.selected, disabledContentColor = cloud.meta,
        ),
        elevation = null, shape = CloudShape.pill
    ) {
        Glyph(icon, LocalContentColor.current, 20)
        Spacer(Modifier.width(CloudSpace.sm))
        Text(label, style = CloudType.button)
    }
}

@Composable fun Toggle(label: String, on: Boolean, enabled: Boolean = true, change: (Boolean)->Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = CloudSize.minToggleHeight)
            .clip(CloudShape.input).toggleable(
                value = on, enabled = enabled, role = Role.Switch, onValueChange = change
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm)
    ) {
        Text(label, Modifier.weight(1f), style = CloudType.body, color = if (enabled) cloud.text else cloud.disabled)
        Switch(on, onCheckedChange = null, enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = blue, checkedThumbColor = cloud.onBrand,
                uncheckedBorderColor = cloud.divider, uncheckedTrackColor = cloud.divider,
                uncheckedThumbColor = muted
            ))
    }
}

@Composable fun Entry(label: String, value: String, modifier: Modifier=Modifier, secret: Boolean=false, number: Boolean=false, change:(String)->Unit) {
    OutlinedTextField(value,change,modifier.fillMaxWidth(),label={ Text(label) },singleLine=true,
        shape=CloudShape.input,keyboardOptions=KeyboardOptions(keyboardType=when {
            secret -> KeyboardType.Password; number -> KeyboardType.Number; else -> KeyboardType.Text }),
        visualTransformation=if (secret) PasswordVisualTransformation() else VisualTransformation.None)
}

@Composable fun Empty(icon: ImageVector, title: String, hint: String) {
    Column(
        Modifier.fillMaxWidth().padding(CloudSpace.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CloudSpace.md)
    ) {
        Box(Modifier.size(CloudSize.emptyIcon).background(cloud.selected, CloudShape.group),
            contentAlignment = Alignment.Center) { Glyph(icon, blue, 32) }
        Strong(title)
        Text(hint, style = CloudType.body, color = cloud.body, textAlign = TextAlign.Center)
    }
}

@Composable fun Confirm(title: String, text: String, close: () -> Unit, yes: () -> Unit) {
    AlertDialog(onDismissRequest=close,title={ Strong(title) },text={ Text(text) },
        dismissButton={ TextButton(onClick=close) { Text(stringResource(R.string.label_cancel)) } },
        confirmButton={ TextButton(onClick={ close(); yes() }) { Text(stringResource(R.string.label_confirm)) } })
}
@Composable fun CloudApp(vm: LibraryViewModel, locale: (String) -> Unit) {
    CloudTheme {
        val s by vm.ui.collectAsStateWithLifecycle()
        LifecycleResumeEffect(s.receipt) {
            s.receipt?.let(vm::acknowledge)
            onPauseOrDispose { }
        }
        val nav = rememberNavController()
        val entry by nav.currentBackStackEntryAsState()
        val guide = entry?.destination?.route == TMDB_GUIDE_ROUTE
        val detail = SettingsPage.entries.any { it.route == entry?.destination?.route }
        val tab = if (guide || detail) 3 else entry?.destination?.route?.toIntOrNull() ?: 0
        val closeGuide: () -> Unit = {
            if (nav.currentDestination?.route == TMDB_GUIDE_ROUTE) nav.popBackStack()
        }
        val tabs = listOf(stringResource(R.string.label_drive),stringResource(R.string.label_identify),stringResource(R.string.label_history),stringResource(R.string.label_settings))
        val titles = listOf(stringResource(R.string.label_my_drive),stringResource(R.string.label_preview),stringResource(R.string.label_history_2),stringResource(R.string.label_settings))
        val icons = listOf(Icons.Outlined.Cloud,Icons.Outlined.CenterFocusStrong,Icons.Outlined.History,Icons.Outlined.Settings)
        fun go(i: Int) = nav.navigate(i.toString()) {
            popUpTo("0") { saveState=true }
            launchSingleTop=true
            restoreState=true
        }
        val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            vm.notificationAnswered()
        }
        LaunchedEffect(s.askNotifications) {
            if (s.askNotifications) {
                if (android.os.Build.VERSION.SDK_INT>=33)
                    notify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                else vm.notificationAnswered()
            }
        }
        val requested by vm.destination.collectAsStateWithLifecycle()
        val access = rememberAccessActions(vm)
        var previous by rememberSaveable { mutableStateOf(s.account) }
        LaunchedEffect(s.account,requested,s.loaded) {
            if (requested!=null && s.loaded && s.profile!=null) {
                go(requested!!)
                vm.navigated()
            } else if (previous != s.account && s.account.isNotEmpty() && tab != 0) go(0)
            previous = s.account
        }
        Scaffold(containerColor=bg,topBar={
            if (!detail) Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(start=CloudSpace.pageHorizontal,end=CloudSpace.sm,top=CloudSpace.sm,bottom=CloudSpace.md)
                .heightIn(min=CloudSize.minTouch),
                verticalAlignment=Alignment.CenterVertically) {
                if (guide) Symbol(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.guide_return),
                    cloud.text, closeGuide)
                Text(if (guide) stringResource(R.string.tmdb_guide) else titles[tab],
                    Modifier.weight(1f),style=if (guide) CloudType.sectionTitle else CloudType.pageTitle)
                if (!guide && s.profile!=null) Pill(when {
                    s.localFolder -> stringResource(R.string.local_folder)
                    s.folderSource -> stringResource(R.string.bound_folder)
                    else -> "AliPan"
                },blue)
                if (tab==0 && s.profile != null) Symbol(Icons.Outlined.Refresh,stringResource(R.string.label_reload)) {
                    val q=s.find
                    if (q!=null && q.entered==null) vm.runFind(q.query,q.hereOnly,true) else vm.refreshFolder()
                }
                else Spacer(Modifier.width(CloudSpace.sm))
            }
        },bottomBar={
            if (!guide && !detail) Column(Modifier.background(cloud.navigation)) {
                Hairline()
                NavigationBar(containerColor=cloud.navigation,tonalElevation=CloudSize.surfaceElevation) {
                    tabs.forEachIndexed { i, label ->
                        NavigationBarItem(
                            selected = i == tab, onClick = { go(i) },
                            icon = { Icon(icons[i], null, Modifier.size(CloudSize.navIcon)) },
                            label = { Text(label, style = CloudType.navigation) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = blue, selectedTextColor = blue,
                                unselectedIconColor = muted, unselectedTextColor = muted,
                                indicatorColor = cloud.navigation,
                            )
                        )
                    }
                }
            }
        }) { pad ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding()) {
                val wide = maxWidth >= CloudSize.wideLayout
                NavHost(nav,"0",modifier=Modifier.fillMaxSize(),enterTransition={ fadeIn() },exitTransition={ fadeOut() }) {
                    composable("0") {
                        if (s.profile == null) ConnectionScreen(s,access) { nav.navigate(SettingsPage.ACCOUNT.route) { launchSingleTop = true } }
                        else DriveScreen(vm,s,wide,{ nav.navigate(SettingsPage.ACCOUNT.route) { launchSingleTop = true } }) { vm.scan(); go(1) }
                    }
                    composable("1") { PreviewScreen(vm,s,wide) { go(0) } }
                    composable("2") { HistoryScreen(vm,s,wide) }
                    composable("3") {
                        SettingsDirectory(vm, s, wide) { page ->
                            nav.navigate(page.route) { launchSingleTop = true }
                        }
                    }
                    SettingsPage.entries.forEach { page ->
                        composable(page.route) {
                            SettingsScreen(page, vm, s, locale, access, openGuide = {
                                nav.navigate(TMDB_GUIDE_ROUTE) { launchSingleTop = true }
                            }, drive = { go(0) }, back = {
                                if (nav.currentDestination?.route == page.route) nav.popBackStack()
                            })
                        }
                    }
                    composable(TMDB_GUIDE_ROUTE) { TmdbGuideScreen(wide, closeGuide) }
                }
                if (s.busy && !s.refreshing && s.progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        val context=LocalContext.current
        LaunchedEffect(s.notice) {
            s.notice?.let { android.widget.Toast.makeText(context,it,android.widget.Toast.LENGTH_SHORT).show(); vm.clearNotice() }
        }
        s.offer?.takeIf { !s.busy && s.error==null && s.batch==null }?.let { offer ->
            AlertDialog(onDismissRequest=vm::declineRestore,
                title={ Strong(stringResource(if (offer.cloud) R.string.offer_cloud else R.string.offer_json)) },
                text={ Column(verticalArrangement=Arrangement.spacedBy(CloudSpace.sm)) {
                    Pill(stringResource(R.string.batch_count)+"  "+offer.count)
                    Text(stringResource(if (offer.cloud) R.string.cloud_merge_note else R.string.merge_note))
                    if (offer.rebound) Text(stringResource(R.string.mount_rebind),color=cloud.warning.ink)
                } },
                confirmButton={ TextButton(onClick=vm::acceptRestore) { Text(stringResource(R.string.restore_label)) } },
                dismissButton={ TextButton(onClick=vm::declineRestore) { Text(stringResource(R.string.not_now)) } })
        }
        if (s.progress != null) {
            val p = s.progress!!
            val task=s.taskKind
            AlertDialog(onDismissRequest={},confirmButton={
                if (task!=null) TextButton(enabled=!s.stopping,onClick=vm::cancelTask) {
                    Text(stringResource(R.string.label_cancel),color=cloud.danger.ink)
                }
            },title={ Strong(stringResource(task?.title ?: R.string.label_processing_files)) },text={
                Column(verticalArrangement=Arrangement.spacedBy(CloudSpace.md)) {
                    if (p.total>0) {
                        LinearProgressIndicator(progress={ (p.count.toFloat()/p.total).coerceIn(0f,1f) },modifier=Modifier.fillMaxWidth())
                        Sub(stringResource(R.string.task_progress,p.count,p.total))
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Sub(stringResource(R.string.task_preparing))
                    }
                    Stats(p.ok,p.skipped,p.failed)
                    if (s.stopping) Sub(stringResource(R.string.task_stopping))
                    if (task!=null && !canNotify(context)) {
                        Sub(stringResource(R.string.task_notify))
                        TextButton(onClick={
                            val intent=Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName)
                            runCatching { context.startActivity(intent) }
                        }) { Text(stringResource(R.string.task_enable)) }
                    }
                }
            })
        } else if (s.batch != null) BatchSheet(vm,s)
        if (s.error != null) AlertDialog(onDismissRequest=vm::dismissError,title={ Strong(stringResource(R.string.label_action_incomplete)) },
            text={ Text(s.error.orEmpty()) },confirmButton={ TextButton(onClick=vm::dismissError) { Text(stringResource(R.string.label_close)) } })
    }
}
