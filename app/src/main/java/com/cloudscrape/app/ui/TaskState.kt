package com.cloudscrape.app.ui

import com.cloudscrape.app.data.SearchHit
import com.cloudscrape.app.domain.*
import com.cloudscrape.app.work.ScanGroup
import com.cloudscrape.app.work.TaskKind
import com.cloudscrape.app.work.TaskSpec

data class DriveFind(
    val home: List<CloudFile>, val query: String = "", val hereOnly: Boolean = false,
    val hits: List<SearchHit> = emptyList(), val picked: Set<String> = emptySet(),
    val loading: Boolean = false, val paused: Boolean = false, val error: String? = null, val entered: String? = null,
    val first: Int = 0, val offset: Int = 0
)

internal fun List<SearchHit>.scanGroups(): List<ScanGroup> {
    val unique = distinctBy { it.file.id }
    val folders = unique.filter { it.file.folder }.map { it.file.id }.toSet()
    return unique.filter { hit -> hit.parents.none { it.id in folders } }
        .groupBy { it.parents.last().id }.values.map { group ->
            ScanGroup(group.first().parents,group.map { it.file })
        }
}

internal data class PreviewChoices(val files: Set<String>, val folders: Set<String>) {
    val count get() = files.size+folders.size
    fun selected(s: State) = files.count { it in s.checked } + folders.count { it in s.folderChecks }
    fun apply(s: State, inverse: Boolean): State {
        val clear = selected(s) == count
        fun choose(existing: Set<String>, ids: Set<String>) = when {
            inverse -> (existing - ids) + (ids - existing)
            clear -> existing - ids
            else -> existing + ids
        }
        return s.copy(checked=choose(s.checked,files),folderChecks=choose(s.folderChecks,folders))
    }
}

internal fun State.choices(visible: List<Plan>, directories: List<FolderPlan>) = PreviewChoices(
    if (rules.renameFiles) visible.filter { it.ready }.mapTo(linkedSetOf()) { it.id } else emptySet(),
    if (rules.renameFolders) directories.filter { it.ready }.mapTo(linkedSetOf()) { it.file.id } else emptySet()
)

internal fun State.applySpec(): TaskSpec {
    val selected = chosenFiles
    val selectedFolders = chosenFolders
    require(selected.isNotEmpty() || selectedFolders.isNotEmpty())
    // Keep folder membership only for selected files (archive suppression). The
    // worker never receives unselected video plans or unrelated folder plans.
    val ids = selected.map { it.id }.toSet()
    return TaskSpec(TaskKind.APPLY,account,requireNotNull(profile).drive,rules,origin,
        files=selected,folders=selectedFolders.map { it.copy(sources=it.sources.intersect(ids)) })
}
