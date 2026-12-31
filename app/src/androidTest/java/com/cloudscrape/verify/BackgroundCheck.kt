package com.cloudscrape.verify

import android.content.Context
import com.cloudscrape.app.data.Vault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Isolated emulator sanity check placeholder after removing the embedded OpenList binary. */
internal suspend fun verifyBackground(context: Context, previewOnly: Boolean) = withContext(Dispatchers.IO) {
    val vault = Vault.shared(context)
    check(vault.accounts().isEmpty() && vault.keys().tmdb.isEmpty()) { "Use a clean test emulator" }
    verifyDriveSort(context)
    verifySummaries(context)
}
