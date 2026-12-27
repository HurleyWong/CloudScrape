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
    val brandGradientEnd: Color,
    val pressed: Color,
    val onBrand: Color,
    val folder: Color,
    val folderBack: Color,
    val text: Color,
    val body: Color,
    val meta: Color,
    val disabled: Color,
    val divider: Color,
    val cardBorder: Color,
    val rating: Color,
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
    val folderHighlight get() = Color.White
}

internal val CloudLight = CloudColors(
    background = Color(0xFFF3F5FA),
    surface = Color(0xFFFFFFFF),
    inset = Color(0xFFF4F6FB),
    brand = CloudTone(Color(0xFF5470FF), Color(0xFFECF0FF), Color(0xFF3953D4)),
    brandGradientEnd = Color(0xFF7B61FF),
    pressed = Color(0xFF425BE8),
    onBrand = Color.White,
    folder = Color(0xFFFFC53D),
    folderBack = Color(0xFFF5A600),
    text = Color(0xFF161922),
    body = Color(0xFF4B5162),
    meta = Color(0xFF868D9E),
    disabled = Color(0xFFB5BBC9),
    divider = Color(0xFFE9ECF4),
    cardBorder = Color(0xFFE5E9F3),
    rating = Color(0xFFF59E0B),
    success = CloudTone(Color(0xFF12B886), Color(0xFFE6F8F2), Color(0xFF087454)),
    warning = CloudTone(Color(0xFFF59E0B), Color(0xFFFEF5E5), Color(0xFF945700)),
    danger = CloudTone(Color(0xFFEF4444), Color(0xFFFDECEC), Color(0xFFC12731)),
    onDanger = Color.White,
)

internal val CloudDark = CloudColors(
    background = Color(0xFF0C0E14),
    surface = Color(0xFF161923),
    inset = Color(0xFF1F2432),
    brand = CloudTone(Color(0xFF7189FF), Color(0xFF212948), Color(0xFFB9C7FF)),
    brandGradientEnd = Color(0xFF9074FF),
    pressed = Color(0xFF5D76F0),
    onBrand = Color(0xFF090C16),
    folder = Color(0xFFFFC745),
    folderBack = Color(0xFFEFA400),
    text = Color(0xFFF2F4FA),
    body = Color(0xFFC6CCDC),
    meta = Color(0xFF8E96AB),
    disabled = Color(0xFF5E6578),
    divider = Color(0xFF262B3A),
    cardBorder = Color(0xFF282E40),
    rating = Color(0xFFFBBF24),
    success = CloudTone(Color(0xFF3AD19E), Color(0xFF13362C), Color(0xFF85E5C2)),
    warning = CloudTone(Color(0xFFFFBE55), Color(0xFF392C19), Color(0xFFFFD38C)),
    danger = CloudTone(Color(0xFFFF7A82), Color(0xFF3D2129), Color(0xFFFFABB0)),
    onDanger = Color(0xFF230E13),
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
