package com.cloudscrape.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.cloudscrape.app.domain.SortDirection
import com.cloudscrape.app.domain.SortField
import com.cloudscrape.app.domain.SortOption
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import java.io.IOException

private val Context.driveSortStore by preferencesDataStore(
    name = "drive_sort",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

internal class SortPreferences(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.driveSortStore)

    suspend fun read(): SortOption {
        val values = store.data.catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }.first()
        return SortOption(
            SortField.entries.firstOrNull { it.name == values[field] } ?: SortField.NAME,
            SortDirection.entries.firstOrNull { it.name == values[direction] } ?: SortDirection.ASC,
            values[folders] ?: true
        )
    }

    suspend fun save(option: SortOption) {
        store.edit { values ->
            values[field] = option.sortField.name
            values[direction] = option.sortDirection.name
            values[folders] = option.foldersFirst
        }
    }

    private companion object {
        val field = stringPreferencesKey("sortField")
        val direction = stringPreferencesKey("sortDirection")
        val folders = booleanPreferencesKey("foldersFirst")
    }
}
