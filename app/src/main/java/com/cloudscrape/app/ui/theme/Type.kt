package com.cloudscrape.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** 继承系统无衬线字体和字号缩放。仅对支持 tnum 的字形启用等宽数字。 */
internal object CloudType {
    private fun style(size: Int, height: Int, weight: FontWeight) = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = weight,
        fontSize = size.sp,
        lineHeight = height.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = "tnum",
    )

    val pageTitle = style(26, 36, FontWeight.SemiBold)
    val sectionTitle = style(18, 26, FontWeight.SemiBold)
    val dialogTitle = sectionTitle
    val listTitle = style(16, 24, FontWeight.Medium)
    val fileName = style(15, 22, FontWeight.Medium)
    val targetName = style(15, 22, FontWeight.SemiBold)
    val originalName = style(14, 21, FontWeight.Normal)
    val body = style(15, 23, FontWeight.Normal)
    val introduction = body.copy(lineBreak = androidx.compose.ui.text.style.LineBreak.Heading)
    val path = style(14, 21, FontWeight.Normal)
    val metadata = style(13, 20, FontWeight.Normal)
    val count = style(14, 20, FontWeight.Medium)
    val batchTime = listTitle
    val capacity = metadata
    val button = style(16, 24, FontWeight.SemiBold)
    val filter = style(14, 20, FontWeight.Medium)
    val badge = style(12, 18, FontWeight.Medium)
    val navigation = style(12, 18, FontWeight.Medium)

    val material = Typography(
        displayLarge = style(40, 52, FontWeight.SemiBold),
        displayMedium = style(36, 46, FontWeight.SemiBold),
        displaySmall = style(32, 42, FontWeight.SemiBold),
        headlineLarge = style(28, 38, FontWeight.SemiBold),
        headlineMedium = pageTitle,
        headlineSmall = style(22, 30, FontWeight.SemiBold),
        titleLarge = sectionTitle,
        titleMedium = listTitle,
        titleSmall = fileName,
        bodyLarge = body,
        bodyMedium = path,
        bodySmall = metadata,
        labelLarge = button,
        labelMedium = filter,
        labelSmall = badge,
    )
}
