@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
package com.cloudscrape.app.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.compose.*
import com.cloudscrape.app.R
import com.cloudscrape.app.work.*
import com.cloudscrape.app.ui.theme.*

// 原有颜色名称仅作为语义别名，页面从同一套 OpenUI 主题令牌读取。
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
        Glyph(icon, color, 21, desc)
    }
}

/** 参照 OpenUI `.openui-tag`：6dp 圆角语义标签。 */
@Composable fun Pill(text: String, color: Color=blue) {
    val tone = when (color) {
        mint -> cloud.success
        amber -> cloud.warning
        danger -> cloud.danger
        muted -> cloud.unmatched
        else -> cloud.brand
    }
    Row(
        Modifier.clip(CloudShape.tag)
            .background(tone.container, CloudShape.tag)
            .then(if (color == muted) Modifier.border(CloudSize.hairline, cloud.cardBorder, CloudShape.tag) else Modifier)
            .padding(horizontal = CloudSpace.badgeHorizontal, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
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

/** 参照 OpenUI Card：16dp 圆角、纯净前景底色与 1dp 微描边。 */
@Composable fun Block(modifier: Modifier=Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(shape).background(surface)
            .border(CloudSize.cardBorder, cloud.cardBorder, shape)
            .padding(CloudSpace.cardPadding),
        verticalArrangement = Arrangement.spacedBy(CloudSpace.md), content = content
    )
}

/** 参照 OpenUI `.openui-button-base-primary`：10dp 圆角纯色主按钮，干练克制。 */
@Composable fun Action(label: String, icon: ImageVector, enabled: Boolean=true, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val container by animateColorAsState(
        if (pressed) cloud.pressed else primary, tween(CloudMotion.pressMillis), label = "press"
    )
    Button(
        onClick = onClick, enabled = enabled, interactionSource = interaction,
        modifier = Modifier.fillMaxWidth().heightIn(min = CloudSize.minButtonHeight),
        colors = ButtonDefaults.buttonColors(
            containerColor = container, contentColor = cloud.onBrand,
            disabledContainerColor = cloud.elevated, disabledContentColor = cloud.meta,
        ),
        border = if (enabled) BorderStroke(CloudSize.cardBorder, cloud.brand.accent.copy(alpha = 0.16f)) else null,
        elevation = null, shape = CloudShape.button
    ) {
        Glyph(icon, LocalContentColor.current, 19)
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
                checkedBorderColor = Color.Transparent,
                uncheckedBorderColor = cloud.interactiveBorder, uncheckedTrackColor = cloud.elevated,
                uncheckedThumbColor = cloud.surface
            ))
    }
}

@Composable fun Entry(label: String, value: String, modifier: Modifier=Modifier, secret: Boolean=false, number: Boolean=false, change:(String)->Unit) {
    OutlinedTextField(
        value = value, onValueChange = change, modifier = modifier.fillMaxWidth(),
        label = { Text(label) }, singleLine = true, shape = CloudShape.input,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = blue,
            unfocusedBorderColor = cloud.interactiveBorder,
            focusedContainerColor = cloud.surface,
            unfocusedContainerColor = cloud.surface,
        ),
        keyboardOptions = KeyboardOptions(keyboardType = when {
            secret -> KeyboardType.Password; number -> KeyboardType.Number; else -> KeyboardType.Text
        }),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None
    )
}

@Composable fun Empty(icon: ImageVector, title: String, hint: String) {
    Column(
        Modifier.fillMaxWidth().padding(CloudSpace.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CloudSpace.md)
    ) {
        Box(
            Modifier.size(CloudSize.emptyIcon)
                .clip(CloudShape.card)
                .background(cloud.inset, CloudShape.card)
                .border(CloudSize.cardBorder, cloud.cardBorder, CloudShape.card),
            contentAlignment = Alignment.Center
        ) { Glyph(icon, cloud.body, 28) }
        Strong(title)
        Text(hint, style = CloudType.body, color = cloud.body, textAlign = TextAlign.Center)
    }
}

@Composable fun Confirm(title: String, text: String, close: () -> Unit, yes: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        containerColor = cloud.dialog,
        shape = CloudShape.dialog,
        title = { Strong(title) },
        text = { Text(text, style = CloudType.body, color = cloud.body) },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.label_cancel)) } },
        confirmButton = { TextButton(onClick = { close(); yes() }) { Text(stringResource(R.string.label_confirm)) } }
    )
}

private val dockIcons = listOf(Icons.Outlined.Cloud, Icons.Outlined.CenterFocusStrong, Icons.Outlined.History, Icons.Outlined.Settings)
private val dockActiveIcons = listOf(Icons.Rounded.Cloud, Icons.Rounded.CenterFocusStrong, Icons.Rounded.History, Icons.Rounded.Settings)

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
        val t0 = stringResource(R.string.label_drive)
        val t1 = stringResource(R.string.label_identify)
        val t2 = stringResource(R.string.label_history)
        val t3 = stringResource(R.string.label_settings)
        val tabs = remember(t0, t1, t2, t3) { listOf(t0, t1, t2, t3) }
        val h0 = stringResource(R.string.label_my_drive)
        val h1 = stringResource(R.string.label_preview)
        val h2 = stringResource(R.string.label_history_2)
        val titles = remember(h0, h1, h2, t3) { listOf(h0, h1, h2, t3) }
        var showSources by rememberSaveable { mutableStateOf(false) }
        fun go(i: Int) = nav.navigate(i.toString()) {
            popUpTo("0") { saveState=true }
            launchSingleTop=true
            restoreState=true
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
                if (!guide && s.profile!=null) Box(
                    Modifier.clip(CloudShape.button).clickable(enabled = !s.busy) { showSources = true }
                ) {
                    Row(
                        Modifier.background(surface, CloudShape.button)
                            .border(CloudSize.cardBorder, cloud.interactiveBorder, CloudShape.button)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(Modifier.size(6.dp).background(mint, CircleShape))
                        Text(when {
                            s.webDavSource -> stringResource(R.string.webdav_title)
                            s.localFolder -> stringResource(R.string.local_folder)
                            s.folderSource -> stringResource(R.string.bound_folder)
                            else -> "AliPan"
                        }, color = cloud.text, style = CloudType.badge, maxLines = 1)
                        Glyph(Icons.Outlined.KeyboardArrowDown, cloud.meta, 15)
                    }
                }
                if (tab==0 && s.profile != null) Symbol(Icons.Outlined.Refresh,stringResource(R.string.label_reload)) {
                    val q=s.find
                    if (q!=null && q.entered==null) vm.runFind(q.query,q.hereOnly,true) else vm.refreshFolder()
                }
                else Spacer(Modifier.width(CloudSpace.sm))
            }
        },bottomBar={
            if (!guide && !detail) {
                CloudFloatingDock(
                    tabs = tabs,
                    icons = dockIcons,
                    activeIcons = dockActiveIcons,
                    selectedTab = tab,
                    identifyBadgeCount = s.plans.size,
                    onSelect = ::go
                )
            }
        }) { pad ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding()) {
                val wide = maxWidth >= CloudSize.wideLayout
                NavHost(nav,"0",modifier=Modifier.fillMaxSize(),enterTransition={ fadeIn(tween(140)) },exitTransition={ fadeOut(tween(120)) }) {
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
            AlertDialog(onDismissRequest=vm::declineRestore, containerColor=cloud.dialog, shape=CloudShape.dialog,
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
            AlertDialog(onDismissRequest={}, containerColor=cloud.dialog, shape=CloudShape.dialog, confirmButton={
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
                }
            })
        } else if (s.batch != null) BatchSheet(vm,s)
        if (s.error != null) AlertDialog(onDismissRequest=vm::dismissError, containerColor=cloud.dialog, shape=CloudShape.dialog,
            title={ Strong(stringResource(R.string.label_action_incomplete)) },
            text={ Text(s.error.orEmpty()) },confirmButton={ TextButton(onClick=vm::dismissError) { Text(stringResource(R.string.label_close)) } })
        if (showSources) SourceSwitcherSheet(s, vm, access,
            openAccounts = { showSources = false; nav.navigate(SettingsPage.ACCOUNT.route) { launchSingleTop = true } },
            dismiss = { showSources = false }
        )
    }
}

/**
 * 参照 LiveRecord 悬浮胶囊底部导航栏：
 * - 底部柔光渐变托底 + 居中定宽悬浮胶囊（宽屏/折叠屏上限 428dp，手机自适应左右 16dp）
 * - 纯绘制层弹簧滑块（60dp 胶囊高度、4dp 内边距、0.8dp 微描边），切换流畅无重排抖动
 */
@Composable
private fun CloudFloatingDock(
    tabs: List<String>,
    icons: List<ImageVector>,
    activeIcons: List<ImageVector>,
    selectedTab: Int,
    identifyBadgeCount: Int,
    onSelect: (Int) -> Unit,
) {
    val dark = cloud.surface.luminance() < 0.4f
    val capsuleShadow = if (dark) Color.Black.copy(alpha = 0.42f) else Color.Black.copy(alpha = 0.10f)
    val capsuleBorder = if (dark) Color(0xFF2C2C32) else Color(0xFFE4E4E8)
    val pillFill = cloud.elevated
    val pillBorder = cloud.cardBorder
    val activeSlot by animateFloatAsState(
        targetValue = selectedTab.toFloat(),
        animationSpec = spring(dampingRatio = 0.86f, stiffness = 500f),
        label = "dockTab"
    )
    Box(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, cloud.background.copy(alpha = 0.96f))))
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)))
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .widthIn(max = 428.dp)
                .fillMaxWidth()
                .height(60.dp)
                .shadow(6.dp, CircleShape, ambientColor = capsuleShadow, spotColor = capsuleShadow)
                .background(cloud.surface.copy(alpha = 0.98f), CircleShape)
                .border(1.dp, capsuleBorder, CircleShape)
                .padding(4.dp)
        ) {
            Row(
                Modifier.fillMaxSize().drawBehind {
                    val segW = size.width / tabs.size.toFloat()
                    val left = segW * activeSlot
                    val r = size.height / 2f
                    drawRoundRect(pillFill, Offset(left, 0f), Size(segW, size.height), CornerRadius(r, r))
                    drawRoundRect(
                        pillBorder,
                        Offset(left, 0f),
                        Size(segW, size.height),
                        CornerRadius(r, r),
                        style = Stroke(0.8.dp.toPx())
                    )
                }
            ) {
                tabs.forEachIndexed { i, label ->
                    val selected = i == selectedTab
                    val tint by animateColorAsState(
                        if (selected) cloud.text else muted,
                        tween(CloudMotion.colorMillis),
                        label = "dockTint"
                    )
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .selectable(selected = selected, role = Role.Tab) { onSelect(i) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                if (selected) activeIcons[i] else icons[i],
                                contentDescription = null,
                                modifier = Modifier.size(21.dp),
                                tint = tint
                            )
                            if (i == 1 && identifyBadgeCount > 0) {
                                Box(
                                    Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 10.dp, y = (-4).dp)
                                        .defaultMinSize(minWidth = 15.dp, minHeight = 15.dp)
                                        .background(blue, CircleShape)
                                        .padding(horizontal = 4.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = identifyBadgeCount.coerceAtMost(99).toString(),
                                        color = cloud.onBrand,
                                        fontSize = 9.5.sp,
                                        lineHeight = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                        Text(
                            text = label,
                            color = tint,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceSwitcherSheet(
    s: State, vm: LibraryViewModel, access: AccessActions,
    openAccounts: () -> Unit, dismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = dismiss,
        shape = CloudShape.sheet,
        containerColor = cloud.dialog,
        tonalElevation = CloudSize.surfaceElevation,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = CloudSpace.sheetPadding).padding(bottom = CloudSpace.xl),
            verticalArrangement = Arrangement.spacedBy(CloudSpace.md)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Strong(stringResource(R.string.drive_source_switch), Modifier.weight(1f))
                TextButton(onClick = openAccounts) { Text(stringResource(R.string.label_manage_accounts)) }
            }
            s.accounts.forEach { acc ->
                val active = acc.key == s.account
                Row(
                    Modifier.fillMaxWidth().clip(CloudShape.input)
                        .background(if (active) cloud.selected else cloud.inset)
                        .border(CloudSize.cardBorder, if (active) blue.copy(alpha = 0.45f) else cloud.cardBorder, CloudShape.input)
                        .clickable(enabled = !s.busy) {
                            dismiss()
                            if (!active) vm.switch(acc)
                        }
                        .padding(CloudSpace.md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(CloudSpace.md)
                ) {
                    Box(
                        Modifier.size(CloudSize.fileIcon)
                            .clip(CloudShape.fileIcon)
                            .background(surface, CloudShape.fileIcon)
                            .border(CloudSize.hairline, cloud.cardBorder, CloudShape.fileIcon),
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            acc.isWebDav -> Glyph(Icons.Outlined.Dns, if (active) blue else cloud.body, 20)
                            acc.isFolder -> FolderIcon(22.dp)
                            else -> Glyph(Icons.Outlined.Cloud, if (active) blue else cloud.body, 20)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(acc.nickname.ifBlank { if (acc.isWebDav) "WebDAV" else "AliPan" },
                            style = CloudType.listTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Sub(when {
                            acc.isWebDav -> acc.client
                            acc.isFolder -> stringResource(R.string.bound_folder)
                            else -> stringResource(R.string.label_alipan_connected)
                        })
                    }
                    if (active) Glyph(Icons.Outlined.CheckCircle, blue, 20)
                }
            }
            Hairline()
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm), verticalArrangement = Arrangement.spacedBy(CloudSpace.sm)) {
                SoftButton(onClick = { dismiss(); access.ali() }, enabled = !s.busy) {
                    Glyph(Icons.Outlined.Cloud, cloud.body, 17)
                    Spacer(Modifier.width(CloudSpace.xs))
                    Text(stringResource(R.string.label_connect_alipan_2))
                }
                SoftButton(onClick = { dismiss(); access.webdav() }, enabled = !s.busy) {
                    Glyph(Icons.Outlined.Dns, cloud.body, 17)
                    Spacer(Modifier.width(CloudSpace.xs))
                    Text(stringResource(R.string.webdav_add))
                }
                SoftButton(onClick = { dismiss(); access.folder() }, enabled = !s.busy) {
                    Glyph(Icons.Outlined.FolderOpen, cloud.body, 17)
                    Spacer(Modifier.width(CloudSpace.xs))
                    Text(stringResource(R.string.choose_folder))
                }
            }
        }
    }
}
