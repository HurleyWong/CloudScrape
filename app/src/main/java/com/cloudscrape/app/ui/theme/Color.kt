package com.cloudscrape.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/** accent 用于图标和状态点，ink 用于浅底或深底上的小号文字。 */
@Immutable
internal data class CloudTone(val accent: Color, val container: Color, val ink: Color)

@Immutable
internal data class CloudColors(
    val background: Color,
    val surface: Color,
    val inset: Color,
    val brand: CloudTone,
    val pressed: Color,
    val onBrand: Color,
    val folder: Color,
    val folderBack: Color,
    val text: Color,
    val body: Color,
    val meta: Color,
    val disabled: Color,
    val divider: Color,
    val success: CloudTone,
    val warning: CloudTone,
    val danger: CloudTone,
    val onDanger: Color,
) {
    val card get() = surface
    val dialog get() = surface
    val navigation get() = surface
    val actionBar get() = surface
    val selected get() = brand.container
    val activeIcon get() = brand.accent
    val inactiveIcon get() = meta
    val originalName get() = meta
    val targetName get() = text
    val changedPart get() = brand.accent
    val capacityTrack get() = divider
    val capacityFill get() = brand.accent
    val video get() = brand
    val subtitle get() = success
    val unmatched get() = CloudTone(meta, inset, body)
    // 扫码区域必须始终保留白色静区，不能跟随深色表面反转。
    val qrBackground get() = Color.White
    val folderHighlight get() = Color.White
}

internal val CloudLight = CloudColors(
    background = Color(0xFFF5F6FA),
    surface = Color(0xFFFFFFFF),
    inset = Color(0xFFF5F6FA),
    brand = CloudTone(Color(0xFF637DFF), Color(0xFFEEF0FF), Color(0xFF425BCD)),
    pressed = Color(0xFF4F68E6),
    onBrand = Color.White,
    folder = Color(0xFFFFCA47),
    folderBack = Color(0xFFFFB800),
    text = Color(0xFF1F2129),
    body = Color(0xFF4E525E),
    meta = Color(0xFF8C909B),
    disabled = Color(0xFFB8BBC5),
    divider = Color(0xFFECEEF3),
    success = CloudTone(Color(0xFF18B57C), Color(0xFFE8F8F2), Color(0xFF08764F)),
    warning = CloudTone(Color(0xFFF59E0B), Color(0xFFFEF6E6), Color(0xFF905600)),
    danger = CloudTone(Color(0xFFEF4444), Color(0xFFFDECEC), Color(0xFFBE2932)),
    onDanger = Color.White,
)

internal val CloudDark = CloudColors(
    background = Color(0xFF111216),
    surface = Color(0xFF1B1D23),
    inset = Color(0xFF252831),
    brand = CloudTone(Color(0xFF6F87FF), Color(0xFF282F50), Color(0xFFB7C4FF)),
    pressed = Color(0xFF6079E9),
    onBrand = Color(0xFF0B0D17),
    folder = Color(0xFFFFCA47),
    folderBack = Color(0xFFFFB800),
    text = Color(0xFFF1F3FA),
    body = Color(0xFFCBD0DE),
    meta = Color(0xFF9CA3B5),
    disabled = Color(0xFF686F80),
    divider = Color(0xFF30343F),
    success = CloudTone(Color(0xFF41D3A1), Color(0xFF153A30), Color(0xFF86E5C2)),
    warning = CloudTone(Color(0xFFFFBE55), Color(0xFF3D301D), Color(0xFFFFD28B)),
    danger = CloudTone(Color(0xFFFF8187), Color(0xFF41242B), Color(0xFFFFADB0)),
    onDanger = Color(0xFF250F14),
)

// 固定色在两套模式下保持一致。其余角色显式映射，避免组件落回 Material 默认紫色。
private fun CloudColors.scheme(base: ColorScheme, inverse: CloudColors) = base.copy(
    primary = brand.accent, onPrimary = onBrand,
    primaryContainer = selected, onPrimaryContainer = brand.ink,
    inversePrimary = inverse.brand.accent,
    secondary = brand.accent, onSecondary = onBrand,
    secondaryContainer = selected, onSecondaryContainer = brand.ink,
    tertiary = brand.accent, onTertiary = onBrand,
    tertiaryContainer = selected, onTertiaryContainer = brand.ink,
    background = background, onBackground = text,
    surface = surface, onSurface = text,
    surfaceVariant = inset, onSurfaceVariant = body,
    surfaceTint = Color.Transparent,
    surfaceBright = surface, surfaceDim = background,
    surfaceContainerLowest = background, surfaceContainerLow = surface,
    surfaceContainer = surface, surfaceContainerHigh = dialog, surfaceContainerHighest = inset,
    inverseSurface = inverse.surface, inverseOnSurface = inverse.text,
    error = danger.accent, onError = onDanger,
    errorContainer = danger.container, onErrorContainer = danger.ink,
    outline = divider, outlineVariant = divider, scrim = Color.Black,
    primaryFixed = CloudLight.selected, primaryFixedDim = CloudDark.brand.ink,
    onPrimaryFixed = CloudLight.text, onPrimaryFixedVariant = CloudLight.brand.ink,
    secondaryFixed = CloudLight.selected, secondaryFixedDim = CloudDark.brand.ink,
    onSecondaryFixed = CloudLight.text, onSecondaryFixedVariant = CloudLight.brand.ink,
    tertiaryFixed = CloudLight.selected, tertiaryFixedDim = CloudDark.brand.ink,
    onTertiaryFixed = CloudLight.text, onTertiaryFixedVariant = CloudLight.brand.ink,
)

internal val CloudLightScheme = CloudLight.scheme(lightColorScheme(), CloudDark)
internal val CloudDarkScheme = CloudDark.scheme(darkColorScheme(), CloudLight)
