package com.cloudscrape.app.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList

interface CloudStorageProvider {
    suspend fun profile(): Profile
    fun pages(parent: String): Flow<List<CloudFile>>
    // Ordering is scoped to browsing. Scans, conflict checks and backups still call pages().
    fun browsePages(parent: String, sort: SortOption): Flow<List<CloudFile>> = pages(parent)
    suspend fun get(id: String): CloudFile
    suspend fun createFolder(parent: String, name: String): String
    suspend fun move(id: String, parent: String, ignore: Boolean = false)
    suspend fun rename(id: String, name: String, ignore: Boolean = false)
    suspend fun upload(parent: String, name: String, bytes: ByteArray): String
}
suspend fun CloudStorageProvider.children(parent: String) = pages(parent).toList().flatten()

interface CloudDrive : CloudStorageProvider {
    suspend fun trash(id: String)
    suspend fun download(id: String): ByteArray
}

interface Catalog {
    suspend fun search(query: String, tv: Boolean, year: Int? = null): List<Show>
    suspend fun details(id: Int, tv: Boolean): Show
    suspend fun groups(id: Int): List<Group>
    suspend fun episode(id: Int, season: Int, number: Int, group: String? = null): Episode?
    suspend fun poster(show: Show): ByteArray
    suspend fun backdrop(show: Show): ByteArray = throw UnsupportedOperationException("No backdrop")
}
fun interface AiNameResolver { suspend fun resolve(name: String): Parsed }
