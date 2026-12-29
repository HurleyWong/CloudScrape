package com.cloudscrape.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cloudscrape.app.ui.theme.*
import java.util.Locale

@Composable
internal fun Hairline(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier, thickness = CloudSize.hairline, color = cloud.divider)
}

@Composable
internal fun FolderIcon(size: Dp = CloudSize.fileIcon) {
    val colors = cloud
    Canvas(Modifier.size(size)) {
        val u = this.size.minDimension / 40f
        val flap = Path().apply {
            moveTo(2*u, 11*u)
            quadraticTo(2*u, 6*u, 7*u, 6*u)
            lineTo(14*u, 6*u)
            cubicTo(17*u, 6*u, 18*u, 11*u, 21*u, 11*u)
            lineTo(33*u, 11*u)
            quadraticTo(38*u, 11*u, 38*u, 16*u)
            lineTo(38*u, 25*u)
            lineTo(2*u, 25*u)
            close()
        }
        drawPath(flap, colors.folderBack)
        drawRoundRect(colors.surface, Offset(6*u, 13*u), Size(28*u, 12*u), CornerRadius(2*u))
        drawRoundRect(colors.folder, Offset(2*u, 15*u), Size(36*u, 20*u), CornerRadius(4*u))
    }
}

@Composable
internal fun CapacityBar(fraction: Float) {
    Box(
        Modifier.fillMaxWidth().height(CloudSize.capacityBar)
            .clip(CloudShape.pill).background(cloud.capacityTrack)
    ) {
        Box(
            Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight()
                .background(cloud.capacityFill, CloudShape.pill)
        )
    }
}

/** 参照 OpenUI `.openui-tag`：克制圆角矩形标签 + 语义浅底。 */
@Composable
internal fun MicroTag(text: String, tint: Color = cloud.brand.ink, container: Color = cloud.selected) {
    val neutral = container == cloud.inset
    Text(
        text = text,
        color = tint,
        style = CloudType.badge.copy(fontWeight = FontWeight.Medium),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(CloudShape.tag)
            .background(container, CloudShape.tag)
            .then(if (neutral) Modifier.border(CloudSize.hairline, cloud.cardBorder, CloudShape.tag) else Modifier)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

@Composable
internal fun RatingBadge(rating: Double) {
    if (rating <= 0.0) return
    Row(
        Modifier.clip(CloudShape.tag)
            .background(cloud.warning.container, CloudShape.tag)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(Icons.Rounded.Star, null, Modifier.size(12.dp), tint = cloud.rating)
        Text(
            String.format(Locale.US, "%.1f", rating),
            color = cloud.warning.ink,
            style = CloudType.badge.copy(fontWeight = FontWeight.SemiBold)
        )
    }
}

/** 参照 OpenUI `.openui-callout`：左侧 2.5dp 语义强调条 + 柔和下沉容器。 */
@Composable
internal fun OpenUiCallout(
    tone: CloudTone = cloud.brand,
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val barColor = tone.accent
    val bgColor = if (tone == cloud.unmatched) cloud.inset else tone.container.copy(alpha = 0.65f)
    Column(
        modifier
            .fillMaxWidth()
            .clip(CloudShape.input)
            .background(bgColor, CloudShape.input)
            .border(CloudSize.hairline, tone.accent.copy(alpha = 0.22f), CloudShape.input)
            .drawBehind {
                drawRect(color = barColor, topLeft = Offset.Zero, size = Size(3.dp.toPx(), size.height))
            }
            .padding(start = CloudSpace.md + 3.dp, end = CloudSpace.md, top = CloudSpace.md, bottom = CloudSpace.md),
        verticalArrangement = Arrangement.spacedBy(CloudSpace.xs)
    ) {
        if (!title.isNullOrBlank()) {
            Text(title, style = CloudType.filter.copy(fontWeight = FontWeight.SemiBold), color = tone.ink)
        }
        content()
    }
}

/** 参照 OpenUI 筛选芯片：8dp 圆角 + 清晰描边，选中态干净高亮。 */
@Composable
internal fun Choice(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    enabled: Boolean = true,
) {
    FilterChip(
        selected = selected, onClick = onClick, label = label, enabled = enabled,
        modifier = Modifier.minimumInteractiveComponentSize().heightIn(min = CloudSize.filterVisualHeight),
        shape = CloudShape.chip,
        border = BorderStroke(
            CloudSize.cardBorder,
            if (selected) cloud.brand.accent.copy(alpha = 0.45f) else cloud.interactiveBorder
        ),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = cloud.surface, labelColor = cloud.body,
            selectedContainerColor = cloud.selected, selectedLabelColor = cloud.brand.ink,
            disabledLabelColor = cloud.disabled, disabledContainerColor = cloud.inset,
        )
    )
}

@Composable
internal fun ActionTray(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = CloudSpace.sm, bottom = CloudSpace.xs)
            .clip(CloudShape.card)
            .background(cloud.actionBar)
            .border(CloudSize.cardBorder, cloud.cardBorder, CloudShape.card)
            .padding(CloudSpace.md),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CloudSpace.sm),
        content = content,
    )
}

/** 参照 OpenUI `.openui-button-base-secondary`：10dp 圆角 + 清晰描边，语义色时保持浅底。 */
@Composable
internal fun SoftButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = cloud.text,
    background: Color = cloud.surface,
    content: @Composable RowScope.() -> Unit,
) {
    val isNeutral = background == cloud.surface
    val stroke = when {
        !enabled -> cloud.divider
        background == cloud.danger.container -> cloud.danger.accent.copy(alpha = 0.25f)
        isNeutral -> cloud.interactiveBorder
        else -> cloud.brand.accent.copy(alpha = 0.20f)
    }
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = CloudShape.button,
        border = BorderStroke(CloudSize.cardBorder, stroke),
        contentPadding = PaddingValues(horizontal = CloudSpace.md, vertical = CloudSpace.sm),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = background,
            contentColor = tint,
            disabledContainerColor = cloud.inset,
            disabledContentColor = cloud.disabled,
        )
    ) {
        ProvideTextStyle(CloudType.filter) { content() }
    }
}

/** 参照 OpenUI `.openui-tabs-trigger`：48dp 热区包裹，选中态为高亮圆角标签。 */
@Composable
internal fun PreviewFilter(title: String, selected: Boolean, onClick: () -> Unit) {
    val fill by animateColorAsState(
        if (selected) cloud.surface else Color.Transparent, tween(CloudMotion.colorMillis), label = "filter"
    )
    val border by animateColorAsState(
        if (selected) cloud.cardBorder else Color.Transparent, tween(CloudMotion.colorMillis), label = "filterBorder"
    )
    Box(
        Modifier.clip(CloudShape.segment)
            .selectable(selected, role = Role.Tab, onClick = onClick)
            .sizeIn(minWidth = CloudSize.minTouch, minHeight = CloudSize.minTouch),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.defaultMinSize(minWidth = CloudSize.minTouch, minHeight = CloudSize.filterVisualHeight)
                .clip(CloudShape.segment)
                .background(fill, CloudShape.segment)
                .border(CloudSize.cardBorder, border, CloudShape.segment)
                .padding(horizontal = CloudSpace.md, vertical = CloudSpace.xs),
            contentAlignment = Alignment.Center
        ) {
            Text(
                title,
                style = if (selected) CloudType.filter.copy(fontWeight = FontWeight.SemiBold) else CloudType.filter,
                color = if (selected) cloud.text else cloud.body,
                maxLines = 1
            )
        }
    }
}
