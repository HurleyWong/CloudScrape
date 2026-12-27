package com.cloudscrape.app.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

internal object CloudSpace {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
    val pageHorizontal = lg
    val cardPadding = lg
    val cardGap = md
    val groupGap = xl
    val rowVertical = md
    val iconGap = md
    val badgeHorizontal = sm
    val badgeVertical = xs
    val sheetPadding = xl
}

/** 圆角阶梯对齐 OpenUI radius-s / m / l / 3xl / 4xl 规范。 */
internal object CloudShape {
    val tag = RoundedCornerShape(6.dp)       // --openui-radius-s
    val chip = RoundedCornerShape(8.dp)      // --openui-radius-m
    val segment = RoundedCornerShape(8.dp)   // --openui-radius-m
    val button = RoundedCornerShape(10.dp)   // --openui-radius-l
    val poster = RoundedCornerShape(10.dp)   // --openui-radius-l
    val input = RoundedCornerShape(10.dp)    // --openui-radius-l
    val fileIcon = RoundedCornerShape(10.dp) // --openui-radius-l
    val card = RoundedCornerShape(16.dp)     // --openui-radius-3xl
    val group = RoundedCornerShape(16.dp)    // --openui-radius-3xl
    val dialog = RoundedCornerShape(20.dp)   // --openui-radius-4xl
    val sheet = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    val first = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    val last = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
    val pill = RoundedCornerShape(50)
    val avatar = CircleShape
    val material = Shapes(
        extraSmall = tag,
        small = input,
        medium = card,
        large = group,
        extraLarge = dialog,
    )
}

internal object CloudSize {
    // 组件视觉尺寸与点击热区分开。文字放大时以最小高度约束，允许内容撑高。
    val wideLayout = 700.dp
    val driveRail = 252.dp
    val gridCell = 148.dp
    val gridIcon = 52.dp
    val dialogWidth = 452.dp
    val dialogHeight = 760.dp
    val loginWidth = 480.dp
    val illustrationWidth = 184.dp
    val emptyIcon = 60.dp
    val minTouch = 48.dp
    val minButtonHeight = 48.dp
    val minRowHeight = 68.dp
    val minSettingHeight = 56.dp
    val minToggleHeight = 52.dp
    val filterVisualHeight = 32.dp
    val badgeDot = 6.dp
    val iconSmall = 18.dp
    val icon = 22.dp
    val iconStroke = 1.8.dp
    val fileIcon = 40.dp
    val avatar = 46.dp
    val dividerInset = CloudSpace.cardPadding + fileIcon + CloudSpace.iconGap
    val hairline = 0.75.dp
    val cardBorder = 1.dp
    val capacityBar = 5.dp
    val timelineDot = 8.dp
    val posterWidth = 76.dp
    val heroPosterWidth = 84.dp
    val searchPosterWidth = 52.dp
    val widePosterWidth = 88.dp
    const val posterRatio = 2f / 3f
    val posterElevation = 1.dp
    val surfaceElevation = 0.dp
    val navIcon = 22.dp
    val minNavContentHeight = 62.dp // 不含系统手势导航区
}

internal object CloudMotion {
    const val pressMillis = 110
    const val colorMillis = 150
    const val rippleAlpha = 0.08f
}
