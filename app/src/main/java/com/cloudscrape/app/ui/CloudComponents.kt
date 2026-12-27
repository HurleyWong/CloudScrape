package com.cloudscrape.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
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
    val brush = Brush.horizontalGradient(listOf(cloud.brand.accent, cloud.brandGradientEnd))
    Box(
        Modifier.fillMaxWidth().height(CloudSize.capacityBar)
            .clip(CloudShape.pill).background(cloud.capacityTrack)
    ) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight()
            .background(brush, CloudShape.pill))
    }
}

@Composable
internal fun MicroTag(text: String, tint: Color = cloud.brand.ink, container: Color = cloud.selected) {
    Text(
        text = text,
        color = tint,
        style = CloudType.badge.copy(fontWeight = FontWeight.SemiBold),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .background(container, CloudShape.chip)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

@Composable
internal fun RatingBadge(rating: Double) {
    if (rating <= 0.0) return
    Row(
        Modifier.background(cloud.warning.container, CloudShape.pill)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(Icons.Rounded.Star, null, Modifier.size(13.dp), tint = cloud.rating)
        Text(
            String.format(Locale.US, "%.1f", rating),
            color = cloud.warning.ink,
            style = CloudType.badge.copy(fontWeight = FontWeight.SemiBold)
        )
    }
}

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
        shape = CloudShape.pill,
        border = if (selected) BorderStroke(1.dp, cloud.brand.accent.copy(alpha = 0.35f)) else BorderStroke(CloudSize.cardBorder, cloud.cardBorder),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = cloud.inset, labelColor = cloud.body,
            selectedContainerColor = cloud.selected, selectedLabelColor = blue,
            disabledLabelColor = cloud.disabled, disabledContainerColor = cloud.inset,
        )
    )
}

@Composable
internal fun ActionTray(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = CloudSpace.sm)
            .clip(CloudShape.group)
            .background(cloud.actionBar)
            .border(CloudSize.cardBorder, cloud.cardBorder, CloudShape.group)
            .padding(CloudSpace.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CloudSpace.sm),
        content = content,
    )
}

@Composable
internal fun SoftButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = cloud.brand.ink,
    background: Color = cloud.selected,
    content: @Composable RowScope.() -> Unit,
) {
    FilledTonalButton(
        onClick = onClick, enabled = enabled, modifier = modifier,
        shape = CloudShape.pill,
        contentPadding = PaddingValues(horizontal = CloudSpace.md, vertical = CloudSpace.sm),
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = background, contentColor = tint)
    ) {
        ProvideTextStyle(CloudType.filter) { content() }
    }
}

/** 48dp 的外层负责点击，34dp 的内层只绘制选中的胶囊。 */
@Composable
internal fun PreviewFilter(title: String, selected: Boolean, onClick: () -> Unit) {
    val fill by animateColorAsState(
        if (selected) cloud.selected else surface, tween(CloudMotion.colorMillis), label = "filter"
    )
    Box(
        Modifier.clip(CloudShape.pill)
            .selectable(selected, role = Role.Tab, onClick = onClick)
            .sizeIn(minWidth = CloudSize.minTouch, minHeight = CloudSize.minTouch),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.defaultMinSize(minWidth = CloudSize.minTouch, minHeight = CloudSize.filterVisualHeight)
            .background(fill, CloudShape.pill).padding(horizontal = CloudSpace.sm, vertical = CloudSpace.xs),
            contentAlignment = Alignment.Center) {
            Text(title, style = CloudType.filter, color = if (selected) blue else cloud.body, maxLines = 1)
        }
    }
}
