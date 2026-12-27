package com.cloudscrape.app.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cloudscrape.app.R
import com.cloudscrape.app.domain.PlayerStrategy
import com.cloudscrape.app.ui.theme.*

internal enum class SettingsPage(val route: String, val title: Int, val icon: ImageVector, val editable: Boolean = false) {
    ACCOUNT("settings/account", R.string.label_accounts, Icons.Outlined.Cloud),
    BACKUP("settings/backup", R.string.ui_backup, Icons.Outlined.CloudSync),
    TMDB("settings/tmdb", R.string.settings_tmdb, Icons.Outlined.Movie, true),
    AI("settings/ai", R.string.label_optional_ai, Icons.Outlined.AutoAwesome, true),
    NAMES("settings/templates", R.string.label_naming_templates, Icons.Outlined.DriveFileRenameOutline, true),
    ORGANIZE("settings/organize", R.string.label_organize, Icons.Outlined.Tune, true),
    APPEARANCE("settings/appearance", R.string.settings_appearance, Icons.Outlined.Contrast),
    UPDATE("settings/update", R.string.up_check, Icons.Outlined.SystemUpdate),
    LANGUAGE("settings/language", R.string.label_app_language, Icons.Outlined.Language)
}

@Composable
internal fun currentLanguage(): String =
    LocalContext.current.getSharedPreferences("ui", 0).getString("locale", "").orEmpty()

@Composable
internal fun languageName(code: String) = when (code) {
    "zh-CN" -> "中文"
    "en-US" -> "English"
    else -> stringResource(R.string.label_system)
}

@Composable
internal fun SettingsDirectory(vm: LibraryViewModel, s: State, wide: Boolean, open: (SettingsPage) -> Unit) {
    val status by vm.accountState.collectAsStateWithLifecycle()
    val drive: @Composable () -> Unit = {
        MenuGroup(R.string.settings_drive) {
            val account = when (status) {
                AccountState.Loading -> ""
                AccountState.Unlinked -> stringResource(R.string.settings_unlinked)
                is AccountState.Linked -> stringResource(R.string.account_linked)
                is AccountState.TokenExpired -> stringResource(R.string.settings_expired)
            }
            MenuRow(SettingsPage.ACCOUNT, open, account, status is AccountState.TokenExpired)
            Separator()
            MenuRow(SettingsPage.BACKUP, open)
        }
    }
    val media: @Composable () -> Unit = {
        MenuGroup(R.string.ui_scrape) {
            MenuRow(SettingsPage.TMDB, open, stringResource(
                if (s.keys.tmdb.isNotBlank()) R.string.settings_configured else R.string.settings_not_set
            ))
            Separator()
            MenuRow(SettingsPage.AI, open, stringResource(
                if (s.keys.ai.isNotBlank()) R.string.settings_configured else R.string.settings_not_set
            ))
            Separator()
            MenuRow(SettingsPage.NAMES, open, PlayerStrategy.from(s.rules.playerPreset)?.displayName.orEmpty())
            Separator()
            MenuRow(SettingsPage.ORGANIZE, open)
        }
    }
    val general: @Composable () -> Unit = {
        MenuGroup(R.string.ui_general) {
            MenuRow(SettingsPage.APPEARANCE, open, appearanceName(LocalAppearance.current.mode))
            Separator()
            MenuRow(SettingsPage.LANGUAGE, open, languageName(currentLanguage()))
            Separator()
            MenuRow(SettingsPage.UPDATE, open, "v" + com.cloudscrape.app.BuildConfig.VERSION_NAME)
        }
    }
    Row(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(horizontal = CloudSpace.pageHorizontal).padding(bottom = CloudSpace.xxl),
        horizontalArrangement = Arrangement.spacedBy(CloudSpace.lg)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(CloudSpace.lg)) {
            drive()
            if (!wide) media()
            general()
        }
        if (wide) Column(Modifier.weight(1f)) { media() }
    }
}

@Composable
private fun MenuGroup(label: Int, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(CloudSpace.sm)) {
        Text(stringResource(label), Modifier.padding(start = CloudSpace.md),
            color = cloud.body, style = CloudType.filter)
        Column(
            Modifier.fillMaxWidth().clip(CloudShape.group).background(surface)
                .border(CloudSize.cardBorder, cloud.cardBorder, CloudShape.group),
            content = content
        )
    }
}

@Composable private fun Separator() = Hairline(Modifier.padding(start = CloudSize.dividerInset))

@Composable
private fun MenuRow(page: SettingsPage, open: (SettingsPage) -> Unit, value: String = "", warning: Boolean = false) {
    Row(Modifier.fillMaxWidth().clickable { open(page) }
        .heightIn(min = CloudSize.minSettingHeight)
        .padding(horizontal = CloudSpace.lg, vertical = CloudSpace.sm),
        verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(CloudSize.fileIcon)
                .clip(CloudShape.fileIcon)
                .background(cloud.inset, CloudShape.fileIcon)
                .border(CloudSize.hairline, cloud.cardBorder, CloudShape.fileIcon),
            contentAlignment = Alignment.Center
        ) { Glyph(page.icon, cloud.text, 20) }
        Spacer(Modifier.width(CloudSpace.iconGap))
        Text(stringResource(page.title), Modifier.weight(1f), style = CloudType.listTitle)
        if (value.isNotEmpty()) {
            Text(value, Modifier.padding(start = CloudSpace.xs),
                style = CloudType.path, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (warning) cloud.warning.ink else cloud.meta)
            Spacer(Modifier.width(CloudSpace.xs))
        }
        Glyph(Icons.Outlined.ChevronRight, cloud.disabled, 20)
    }
}
