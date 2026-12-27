package com.cloudscrape.app.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.cloudscrape.app.R
import com.cloudscrape.app.ui.theme.*

@Composable
internal fun appearanceName(mode: Appearance) = stringResource(when (mode) {
    Appearance.SYSTEM -> R.string.label_system
    Appearance.LIGHT -> R.string.settings_light
    Appearance.DARK -> R.string.settings_dark
})

// Preview the same drive layout with the real light and dark tokens.
@Composable
private fun DriveSwatch(mode: Appearance) {
    Canvas(Modifier.widthIn(max = 116.dp).fillMaxWidth().aspectRatio(.77f).clip(CloudShape.input)) {
        val u = size.width / 100f
        fun rect(x: Int, y: Int, w: Int, h: Int, r: Int, color: Color) =
            drawRoundRect(color, Offset(x*u, y*u), Size(w*u, h*u), CornerRadius(r*u))
        fun paint(palette: CloudColors) = with(palette) {
            drawRect(background)
            rect(9, 11, 30, 6, 3, text)
            rect(81, 10, 9, 9, 5, brand.accent)
            rect(8, 26, 84, 12, 6, surface)
            rect(14, 31, 34, 2, 1, disabled)
            rect(8, 44, 84, 56, 7, surface)
            repeat(3) { i ->
                val y = 50 + i*17
                rect(14, y, 6, 4, 1, folderBack)
                rect(14, y+2, 13, 9, 2, folder)
                rect(33, y+1, 35-i*6, 3, 1, body)
                rect(33, y+7, 20, 2, 1, disabled)
                rect(80, y+3, 5, 5, 3, divider)
            }
            rect(9, 108, 82, 13, 7, brand.accent)
            rect(39, 113, 22, 3, 2, onBrand)
        }
        when (mode) {
            Appearance.LIGHT -> paint(CloudLight)
            Appearance.DARK -> paint(CloudDark)
            Appearance.SYSTEM -> {
                paint(CloudLight)
                clipRect(left = size.width / 2) { paint(CloudDark) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppearanceScreen() {
    val settings = LocalAppearance.current
    val current = settings.mode
    val systemDark = isSystemInDarkTheme()
    Column(
        Modifier.fillMaxWidth().clip(CloudShape.group).background(surface)
            .border(CloudSize.cardBorder, cloud.cardBorder, CloudShape.group)
            .padding(CloudSpace.md),
        verticalArrangement = Arrangement.spacedBy(CloudSpace.lg)
    ) {
        FlowRow(Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm),
            verticalArrangement = Arrangement.spacedBy(CloudSpace.sm)) {
            listOf(Appearance.LIGHT, Appearance.DARK, Appearance.SYSTEM).forEach { mode ->
                val active = current == mode
                Column(Modifier.weight(1f).widthIn(min = 76.dp).clip(CloudShape.card)
                    .background(if (active) cloud.selected else surface)
                    .border(if (active) 2.dp else CloudSize.hairline, if (active) blue else cloud.divider, CloudShape.card)
                    .selectable(active, role = Role.RadioButton) { settings.select(mode) }
                    .padding(horizontal = CloudSpace.sm, vertical = CloudSpace.md),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(CloudSpace.md)) {
                    DriveSwatch(mode)
                    Text(appearanceName(mode), style = CloudType.filter,
                        color = if (active) cloud.brand.ink else cloud.body)
                    Box(Modifier.size(20.dp).clip(CloudShape.pill)
                        .background(if (active) blue else surface)
                        .border(1.dp, if (active) blue else muted, CloudShape.pill),
                        contentAlignment = Alignment.Center) {
                        if (active) Glyph(Icons.Outlined.Check, cloud.onBrand, 16)
                    }
                }
            }
        }
        Text(if (current == Appearance.SYSTEM) stringResource(R.string.settings_auto_hint,
            appearanceName(if (systemDark) Appearance.DARK else Appearance.LIGHT))
            else stringResource(R.string.settings_fixed_hint),
            Modifier.padding(horizontal = CloudSpace.xs, vertical = CloudSpace.xs),
            style = CloudType.path, color = cloud.body)
    }
}
