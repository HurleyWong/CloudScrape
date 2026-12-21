package com.cloudscrape.app.ui

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.cloudscrape.app.R
import com.cloudscrape.app.ui.theme.*

internal const val TMDB_GUIDE_ROUTE = "settings/tmdb-guide"
private const val API_SETTINGS = "https://www.themoviedb.org/settings/api"

@Composable private fun BrowserLink(label: Int, url: String) {
    val opener = LocalUriHandler.current
    val context = LocalContext.current
    SoftButton(onClick = {
        try { opener.openUri(url) }
        catch (_: Exception) { Toast.makeText(context, R.string.guide_no_browser, Toast.LENGTH_SHORT).show() }
    }) {
        Glyph(Icons.AutoMirrored.Outlined.OpenInNew, cloud.brand.ink, 18)
        Spacer(Modifier.width(CloudSpace.sm))
        Text(stringResource(label))
    }
}

@Composable private fun Instruction(number: Int, title: Int, body: Int, extra: @Composable () -> Unit = {}) {
    Block {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(CloudSpace.md)) {
            Box(Modifier.size(CloudSpace.xxl).background(blue, CircleShape), contentAlignment = Alignment.Center) {
                Text(number.toString(), style = CloudType.count, color = cloud.onBrand)
            }
            Text(stringResource(title), style = CloudType.listTitle)
        }
        Text(stringResource(body), style = CloudType.body, color = cloud.body)
        extra()
    }
}

@Composable private fun Example(title: Int, body: Int) {
    Column(Modifier.fillMaxWidth().background(cloud.inset, CloudShape.input).padding(CloudSpace.md),
        verticalArrangement = Arrangement.spacedBy(CloudSpace.xs)) {
        Text(stringResource(title), style = CloudType.filter, color = cloud.brand.ink)
        Text(stringResource(body), style = CloudType.path, color = cloud.body)
    }
}

@Composable private fun Question(title: Int, answer: Int) {
    var open by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }
        .heightIn(min = CloudSize.minTouch), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(title), Modifier.weight(1f), style = CloudType.fileName)
        Glyph(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore)
    }
    AnimatedVisibility(visible = open) {
        Text(stringResource(answer), Modifier.padding(bottom = CloudSpace.md), style = CloudType.path, color = cloud.body)
    }
}

/** The parent Scaffold consumes safe drawing insets, including the bottom navigation area. */
@Composable internal fun TmdbGuideScreen(wide: Boolean, back: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = CloudSpace.pageHorizontal),
        horizontalAlignment = Alignment.CenterHorizontally) {
        val width = if (wide) Modifier.widthIn(max = CloudSize.wideLayout) else Modifier
        Column(width.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(CloudSpace.cardGap)) {
            Block {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm)) {
                    Glyph(Icons.Outlined.Movie, blue)
                    Strong(stringResource(R.string.guide_about_title))
                }
                Text(stringResource(R.string.guide_about), color = cloud.body, style = CloudType.body)
            }
            Instruction(1, R.string.guide_one, R.string.guide_one_body) {
                BrowserLink(R.string.guide_signup, "https://www.themoviedb.org/signup")
            }
            Instruction(2, R.string.guide_two, R.string.guide_two_body) {
                BrowserLink(R.string.guide_api, API_SETTINGS)
            }
            Instruction(3, R.string.guide_three, R.string.guide_three_body) {
                Example(R.string.guide_key, R.string.guide_key_body)
                Example(R.string.guide_token, R.string.guide_token_body)
                BrowserLink(R.string.guide_credentials, API_SETTINGS)
            }
            Instruction(4, R.string.guide_four, R.string.guide_four_body)
            Block {
                Strong(stringResource(R.string.guide_faq))
                Column {
                    Question(R.string.guide_401, R.string.guide_401_body)
                    Hairline()
                    Question(R.string.guide_timeout, R.string.guide_timeout_body)
                    Hairline()
                    Question(R.string.guide_spaces, R.string.guide_spaces_body)
                }
            }
        }
        Box(width) {
            ActionTray { Action(stringResource(R.string.guide_return), Icons.AutoMirrored.Outlined.ArrowBack, onClick = back) }
        }
    }
}
