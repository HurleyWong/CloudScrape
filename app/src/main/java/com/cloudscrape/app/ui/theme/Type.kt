package com.cloudscrape.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 字体阶梯参照 thesysdev/openui：
 * - 紧凑标题行高 (1.2–1.25) + 轻微负字距 (-0.01em)
 * - 舒适正文行高 (1.45–1.5)
 * - 全局等宽数字 (tnum)，保证数量、进度与版本号对齐
 */
internal object CloudType {
    private fun style(size: Int, height: Int, weight: FontWeight, tracking: Float = -0.1f) = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = weight,
        fontSize = size.sp,
        lineHeight = height.sp,
        letterSpacing = tracking.sp,
        fontFeatureSettings = "tnum",
    )

    val pageTitle = style(24, 30, FontWeight.SemiBold, -0.35f)
    val sectionTitle = style(17, 23, FontWeight.SemiBold, -0.2f)
    val dialogTitle = sectionTitle
    val listTitle = style(15, 22, FontWeight.Medium, -0.1f)
    val fileName = style(15, 21, FontWeight.Medium, -0.1f)
    val targetName = style(15, 21, FontWeight.SemiBold, -0.1f)
    val originalName = style(13, 19, FontWeight.Normal, 0f)
    val body = style(15, 22, FontWeight.Normal, -0.05f)
    val introduction = body.copy(lineBreak = androidx.compose.ui.text.style.LineBreak.Heading)
    val path = style(14, 20, FontWeight.Normal, 0f)
    val metadata = style(13, 19, FontWeight.Normal, 0f)
    val count = style(14, 20, FontWeight.Medium, -0.05f)
    val batchTime = listTitle
    val capacity = metadata
    val button = style(15, 22, FontWeight.SemiBold, -0.1f)
    val filter = style(13, 18, FontWeight.Medium, -0.05f)
    val badge = style(12, 16, FontWeight.Medium, 0f)
    val navigation = style(12, 16, FontWeight.Medium, 0f)

    val material = Typography(
        displayLarge = style(38, 44, FontWeight.SemiBold, -0.4f),
        displayMedium = style(34, 40, FontWeight.SemiBold, -0.35f),
        displaySmall = style(28, 34, FontWeight.SemiBold, -0.3f),
        headlineLarge = style(26, 32, FontWeight.SemiBold, -0.35f),
        headlineMedium = pageTitle,
        headlineSmall = style(20, 26, FontWeight.SemiBold, -0.25f),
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
