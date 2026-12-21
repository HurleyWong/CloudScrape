package com.cloudscrape.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

private val LocalCloudColors = staticCompositionLocalOf { CloudLight }

internal val cloud: CloudColors
    @Composable @ReadOnlyComposable get() = LocalCloudColors.current

@Composable
internal fun CloudTheme(content: @Composable () -> Unit) {
    val systemDark = isSystemInDarkTheme()
    val dark = LocalAppearance.current.mode.isDark(systemDark)
    // Some three-button and tablet taskbars keep the system icon tint. Match
    // the surface under those buttons to the device, leaving gestures edge-to-edge.
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val nav = WindowInsets.navigationBars
    val taps = WindowInsets.tappableElement
    val bottom = minOf(nav.getBottom(density), taps.getBottom(density))
    val left = minOf(nav.getLeft(density, direction), taps.getLeft(density, direction))
    val right = minOf(nav.getRight(density, direction), taps.getRight(density, direction))
    val buttons = WindowInsets(left = left, right = right, bottom = bottom)
    val buttonBar = bottom > 0 || left > 0 || right > 0
    val window = LocalActivity.current?.window
    val view = LocalView.current
    if (window != null && !view.isInEditMode) SideEffect {
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = if (buttonBar) !systemDark else !dark
        }
    }
    val palette = if (dark) CloudDark else CloudLight
    MaterialTheme(
        colorScheme = if (dark) CloudDarkScheme else CloudLightScheme,
        typography = CloudType.material,
        shapes = CloudShape.material,
    ) {
        CompositionLocalProvider(
            LocalCloudColors provides palette,
            LocalContentColor provides palette.text,
            LocalMinimumInteractiveComponentSize provides CloudSize.minTouch,
        ) {
            Box(Modifier.fillMaxSize()) {
                content()
                if (buttonBar && dark != systemDark) {
                    val color = if (systemDark) CloudDark.navigation else CloudLight.navigation
                    Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsBottomHeight(buttons).background(color))
                    Spacer(Modifier.align(Alignment.CenterStart).fillMaxHeight().windowInsetsStartWidth(buttons).background(color))
                    Spacer(Modifier.align(Alignment.CenterEnd).fillMaxHeight().windowInsetsEndWidth(buttons).background(color))
                }
            }
        }
    }
}
