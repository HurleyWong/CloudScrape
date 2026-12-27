@file:OptIn(ExperimentalMaterial3Api::class)
package com.cloudscrape.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import com.cloudscrape.app.R
import com.cloudscrape.app.domain.*
import com.cloudscrape.app.ui.theme.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val SortField.label get() = when (this) {
    SortField.NAME -> R.string.sort_name
    SortField.CREATED_AT -> R.string.sort_created
    SortField.UPDATED_AT -> R.string.sort_updated
    SortField.SIZE -> R.string.sort_size
    SortField.TYPE -> R.string.sort_type
}

private val SortField.icon get() = when (this) {
    SortField.NAME -> Icons.Outlined.TextFields
    SortField.CREATED_AT -> Icons.Outlined.CalendarToday
    SortField.UPDATED_AT -> Icons.Outlined.Schedule
    SortField.SIZE -> Icons.Outlined.DataUsage
    SortField.TYPE -> Icons.Outlined.Category
}

private val SortDirection.label get() =
    if (this == SortDirection.ASC) R.string.sort_asc else R.string.sort_desc
private val SortDirection.icon get() =
    if (this == SortDirection.ASC) Icons.Outlined.ArrowUpward else Icons.Outlined.ArrowDownward

private val datePattern = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

internal fun formatTimestamp(millis: Long): String =
    datePattern.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

@Composable
internal fun DriveItemMetadata(file: CloudFile, field: SortField, original: String) {
    val timestamp = when (field) {
        SortField.CREATED_AT -> file.createdAt
        SortField.UPDATED_AT -> file.updatedAt
        else -> null
    }
    val date = remember(timestamp) { timestamp?.let(::formatTimestamp) }
    Sub(when {
        date == null -> original
        file.folder -> date
        else -> file.ext.uppercase() + "  ·  " + date
    })
}

@Composable
internal fun DriveSortBar(option: SortOption, count: Int, enabled: Boolean, open: () -> Unit) {
    val field = stringResource(option.sortField.label)
    val direction = stringResource(option.sortDirection.label)
    val action = stringResource(R.string.sort_title)
    Row(
        Modifier.fillMaxWidth().background(cloud.background).heightIn(min = CloudSize.minTouch),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm)
    ) {
        Text(pluralStringResource(R.plurals.sort_items, count, count), Modifier.weight(1f),
            style = CloudType.metadata, color = cloud.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(
            Modifier.clip(CloudShape.button)
                .semantics { stateDescription = direction }
                .clickable(enabled = enabled, role = Role.Button, onClickLabel = action, onClick = open)
                .heightIn(min = CloudSize.minTouch),
            contentAlignment = Alignment.Center
        ) {
            Row(
                Modifier.background(cloud.surface, CloudShape.button)
                    .border(CloudSize.cardBorder, cloud.interactiveBorder, CloudShape.button)
                    .heightIn(min = CloudSize.filterVisualHeight)
                    .padding(horizontal = CloudSpace.md, vertical = CloudSpace.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CloudSpace.xs)
            ) {
                Text(field, color = cloud.text, style = CloudType.filter)
                Glyph(option.sortDirection.icon, blue, 16)
            }
        }
    }
}

@Composable
private fun Directions(option: SortOption, enabled: Boolean, onChange: (SortOption) -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectableGroup()
            .background(cloud.inset, CloudShape.input)
            .border(CloudSize.cardBorder, cloud.cardBorder, CloudShape.input)
            .padding(CloudSpace.xs),
        horizontalArrangement = Arrangement.spacedBy(CloudSpace.xs)
    ) {
        SortDirection.entries.forEach { direction ->
            val active = direction == option.sortDirection
            val ink = if (active) cloud.text else cloud.body
            Row(
                Modifier.weight(1f).heightIn(min = CloudSize.minTouch).clip(CloudShape.segment)
                    .background(if (active) cloud.surface else cloud.inset)
                    .then(if (active) Modifier.border(CloudSize.cardBorder, cloud.cardBorder, CloudShape.segment) else Modifier)
                    .selectable(active, enabled = enabled, role = Role.RadioButton) {
                        if (!active) onChange(option.copy(sortDirection = direction))
                    }.padding(horizontal = CloudSpace.sm),
                horizontalArrangement = Arrangement.spacedBy(CloudSpace.xs, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Glyph(direction.icon, if (active) blue else ink, 17)
                Text(stringResource(direction.label), style = CloudType.filter, color = ink)
            }
        }
    }
}

@Composable
internal fun DriveSortSheet(
    option: SortOption, files: List<CloudFile>, enabled: Boolean,
    onChange: (SortOption) -> Unit, dismiss: () -> Unit
) {
    val missing = remember(files, option.sortField) {
        when {
            files.isEmpty() -> null
            option.sortField == SortField.CREATED_AT && files.none { it.createdAt != null } -> R.string.sort_missing_created
            option.sortField == SortField.UPDATED_AT && files.none { it.updatedAt != null } -> R.string.sort_missing_updated
            else -> null
        }
    }
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = CloudShape.sheet,
        containerColor = cloud.dialog,
        tonalElevation = CloudSize.surfaceElevation
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = CloudSpace.sheetPadding).padding(bottom = CloudSpace.lg),
            verticalArrangement = Arrangement.spacedBy(CloudSpace.md)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Strong(stringResource(R.string.sort_title), Modifier.weight(1f))
                TextButton(onClick = dismiss) { Text(stringResource(R.string.sort_done), style = CloudType.filter) }
            }
            Directions(option, enabled, onChange)
            Column(Modifier.fillMaxWidth().selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(CloudSpace.xs)) {
                SortField.entries.forEach { field ->
                    val active = field == option.sortField
                    val hint = stringResource(R.string.sort_toggle_direction)
                    val direction = stringResource(option.sortDirection.label)
                    Row(
                        Modifier.fillMaxWidth().clip(CloudShape.input)
                            .background(if (active) cloud.selected else cloud.dialog)
                            .selectable(active, enabled = enabled, role = Role.RadioButton) {
                                onChange(option.select(field))
                            }.semantics { if (active) stateDescription = "$direction · $hint" }
                            .heightIn(min = CloudSize.minToggleHeight)
                            .padding(horizontal = CloudSpace.md, vertical = CloudSpace.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(CloudSpace.md)
                    ) {
                        Glyph(field.icon, if (active) blue else cloud.meta, 21)
                        Text(stringResource(field.label), Modifier.weight(1f), color = if (active) blue else cloud.text,
                            style = if (active) CloudType.listTitle else CloudType.body)
                        if (active) Glyph(Icons.Outlined.Check, blue, 22)
                    }
                }
            }
            if (missing != null) Sub(stringResource(missing))
            Hairline()
            Toggle(stringResource(R.string.sort_folders_first), option.foldersFirst, enabled) {
                onChange(option.copy(foldersFirst = it))
            }
        }
    }
}
