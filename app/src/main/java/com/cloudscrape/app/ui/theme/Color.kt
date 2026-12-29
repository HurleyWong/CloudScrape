package com.cloudscrape.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/** accent 用于图标和状态点，ink 用于浅底或深底上的高对比度文字。 */
@Immutable
internal data class CloudTone(val accent: Color, val container: Color, val ink: Color)

/**
 * 色彩系统参照 thesysdev/openui (openui-defaults.scss) 语义令牌设计：
 * - 纯净中性画布 (#F5F5F5 / #0A0A0A) 与卡片层 (#FDFDFD / #171717)
 * - 极细微半透明描边 (border-default / border-interactive)
 * - 克制高辨识度交互蓝 (#2563EB / #3B82F6) 与清晰语义色阶
 */
@Immutable
internal data class CloudColors(
    val background: Color,
    val surface: Color,
    val inset: Color,
    val elevated: Color,
    val brand: CloudTone,
    val brandGradientEnd: Color,
    val pressed: Color,
    val onBrand: Color,
    val inverted: Color,
    val onInverted: Color,
    val folder: Color,
    val folderBack: Color,
    val text: Color,
    val body: Color,
    val meta: Color,
    val disabled: Color,
    val divider: Color,
    val cardBorder: Color,
    val interactiveBorder: Color,
    val rating: Color,
    val success: CloudTone,
    val warning: CloudTone,
    val danger: CloudTone,
    val onDanger: Color,
) {
    val card get() = surface
    val dialog get() = surface
    val navigation get() = background
    val actionBar get() = surface
    val selected get() = brand.container
    val activeIcon get() = brand.accent
    val inactiveIcon get() = meta
    val originalName get() = meta
    val targetName get() = text
    val changedPart get() = brand.accent
    val capacityTrack get() = elevated
    val capacityFill get() = brand.accent
    val video get() = brand
    val subtitle get() = success
    val unmatched get() = CloudTone(meta, inset, body)
    val folderHighlight get() = Color.White
}

internal val CloudLight = CloudColors(
    background = Color(0xFFF5F5F5),          // --openui-background: oklch(0.97 0 89.876)
    surface = Color(0xFFFDFDFD),             // --openui-foreground: oklch(0.994 0 89.876)
    inset = Color(0xFFF2F2F2),               // --openui-sunk composited on foreground
    elevated = Color(0xFFE9E9E9),            // --openui-elevated composited on foreground
    brand = CloudTone(
        accent = Color(0xFF2563EB),          // --openui-interactive-accent-default
        container = Color(0xFFEBF2FE),       // --openui-info-background (12%)
        ink = Color(0xFF1E40AF),             // --openui-text-info-primary
    ),
    brandGradientEnd = Color(0xFF1D4ED8),
    pressed = Color(0xFF1D4ED8),
    onBrand = Color(0xFFFDFDFD),             // --openui-text-accent-primary
    inverted = Color(0xFF030303),            // --openui-inverted-background
    onInverted = Color(0xFFFDFDFD),
    folder = Color(0xFFF5B72F),
    folderBack = Color(0xFFD99307),
    text = Color(0xFF030303),                // --openui-text-neutral-primary
    body = Color(0xFF525252),                // --openui-text-neutral-secondary (~65%)
    meta = Color(0xFF737373),
    disabled = Color(0xFFA3A3A3),
    divider = Color(0x12030303),             // --openui-border-default (~7%)
    cardBorder = Color(0x16030303),          // --openui-border-default crisp card stroke (~8.5%)
    interactiveBorder = Color(0x24030303),   // --openui-border-interactive (~14%)
    rating = Color(0xFFEAB305),
    success = CloudTone(
        accent = Color(0xFF16A34A),          // --openui-border-success-emphasis
        container = Color(0xFFE8F7EE),       // --openui-success-background
        ink = Color(0xFF166534),             // --openui-text-success-primary
    ),
    warning = CloudTone(
        accent = Color(0xFFCA8A06),          // --openui-border-alert-emphasis
        container = Color(0xFFFCF4DB),       // --openui-alert-background
        ink = Color(0xFF854D0F),             // --openui-text-alert-primary
    ),
    danger = CloudTone(
        accent = Color(0xFFDC2626),          // --openui-interactive-destructive-accent-default
        container = Color(0xFFFCEBEB),       // --openui-danger-background
        ink = Color(0xFFB91C1C),             // --openui-text-danger-primary
    ),
    onDanger = Color(0xFFFDFDFD),
)

internal val CloudDark = CloudColors(
    background = Color(0xFF0A0A0A),          // --openui-background (dark)
    surface = Color(0xFF171717),             // --openui-foreground (dark)
    inset = Color(0xFF1F1F1F),               // --openui-sunk composited on dark foreground
    elevated = Color(0xFF292929),            // --openui-elevated composited on dark foreground
    brand = CloudTone(
        accent = Color(0xFF3B82F6),          // vibrant crisp blue on dark neutral
        container = Color(0xFF17253D),       // --openui-info-background (dark)
        ink = Color(0xFF93C5FD),             // --openui-text-info-primary (dark)
    ),
    brandGradientEnd = Color(0xFF2563EB),
    pressed = Color(0xFF2563EB),
    onBrand = Color(0xFFFDFDFD),             // --openui-text-accent-primary
    inverted = Color(0xFFFAFAFA),            // --openui-inverted-background (dark)
    onInverted = Color(0xFF0A0A0A),
    folder = Color(0xFFF5BC3A),
    folderBack = Color(0xFFCA8A06),
    text = Color(0xFFFAFAFA),                // --openui-text-neutral-primary (dark)
    body = Color(0xFFA3A3A3),                // --openui-text-neutral-secondary (dark)
    meta = Color(0xFF808080),
    disabled = Color(0xFF525252),
    divider = Color(0x14FDFDFD),             // --openui-border-default (dark)
    cardBorder = Color(0x18FDFDFD),          // --openui-border-default crisp card stroke
    interactiveBorder = Color(0x28FDFDFD),   // --openui-border-interactive (dark)
    rating = Color(0xFFFACC15),
    success = CloudTone(
        accent = Color(0xFF22C55E),
        container = Color(0xFF13291C),       // --openui-success-background (dark)
        ink = Color(0xFF86EFAC),             // --openui-text-success-primary (dark)
    ),
    warning = CloudTone(
        accent = Color(0xFFEAB305),
        container = Color(0xFF2C2410),       // --openui-alert-background (dark)
        ink = Color(0xFFFDE046),             // --openui-text-alert-primary (dark)
    ),
    danger = CloudTone(
        accent = Color(0xFFEF4444),
        container = Color(0xFF2D1616),       // --openui-danger-background (dark)
        ink = Color(0xFFFCA5A5),             // --openui-text-danger-primary (dark)
    ),
    onDanger = Color(0xFFFDFDFD),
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
    outline = interactiveBorder, outlineVariant = divider, scrim = Color.Black,
    primaryFixed = CloudLight.selected, primaryFixedDim = CloudDark.brand.ink,
    onPrimaryFixed = CloudLight.text, onPrimaryFixedVariant = CloudLight.brand.ink,
    secondaryFixed = CloudLight.selected, secondaryFixedDim = CloudDark.brand.ink,
    onSecondaryFixed = CloudLight.text, onSecondaryFixedVariant = CloudLight.brand.ink,
    tertiaryFixed = CloudLight.selected, tertiaryFixedDim = CloudDark.brand.ink,
    onTertiaryFixed = CloudLight.text, onTertiaryFixedVariant = CloudLight.brand.ink,
)

internal val CloudLightScheme = CloudLight.scheme(lightColorScheme(), CloudDark)
internal val CloudDarkScheme = CloudDark.scheme(darkColorScheme(), CloudLight)
