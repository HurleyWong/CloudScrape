package com.cloudscrape.app.ui

import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.*

sealed interface AccountState {
    data object Loading: AccountState
    data object Unlinked: AccountState
    data class Linked(val account: Account): AccountState
    data class TokenExpired(val account: Account): AccountState
    companion object {
        fun from(accounts:List<Account>,active:String): AccountState {
            val cloud=accounts.filterNot { it.isFolder }
            val account=cloud.firstOrNull { it.key==active } ?: cloud.firstOrNull() ?: return Unlinked
            return if (account.expired) TokenExpired(account) else Linked(account)
        }
    }
}

enum class SyncStatus { IDLE, CHECKING, AVAILABLE, PENDING, SYNCING, SYNCED, FAILED }
data class RestoreOffer(val count:Int,val cloud:Boolean,val rebound:Boolean)

internal fun State.rebuild(next:List<Plan>,rule:Rules=rules,reset:Boolean=false): State {
    val previous=if (reset) emptyMap() else folders.associateBy { it.file.id }
    val proposed=FolderPlanner.build(next,rule,files)
    val selected=mutableSetOf<String>()
    val list=proposed.map { item ->
        val old=previous[item.file.id]
        val outsideSelection=origin.any { it.id==item.file.id }
        val same=old!=null && old.sources==item.sources && (old.target==item.target || old.custom)
        val keep=if (same && old?.custom==true) item.copy(target=old.target,custom=true) else if (outsideSelection) item.copy(review=true) else item
        if (keep.ready && (if (old==null) !keep.review else same && item.file.id in folderChecks)) selected+=item.file.id
        keep
    }
    return copy(plans=next,rules=rule,folders=list,folderChecks=selected)
}

internal fun mergeKeysForPage(page: SettingsPage?, persisted: Keys, edited: Keys): Keys = when (page) {
    SettingsPage.TMDB -> persisted.copy(tmdb = edited.tmdb.trim())
    SettingsPage.AI -> persisted.copy(
        endpoint = edited.endpoint.trim(),
        ai = edited.ai.trim(),
        model = edited.model.trim(),
    )
    SettingsPage.NAMES, SettingsPage.ORGANIZE -> persisted
    else -> edited
}

internal fun State.clearPreview()=copy(plans=emptyList(),checked=emptySet(),folders=emptyList(),folderChecks=emptySet())
