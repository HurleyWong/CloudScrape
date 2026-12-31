package com.cloudscrape.verify

import android.content.Context
import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.*
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.single

/** Exercise Android's locale data and natural CJK/numeric sort ordering. */
internal suspend fun verifyDriveSort(context: Context) {
    val stub = object : CloudStorageProvider {
        override suspend fun profile() = Profile("sort-test", "Sort")
        override fun pages(parent: String) = flow {
            emit(listOf(
                CloudFile("1", "root", "上海", true, 0, driveTime("2024-02-01T00:00:00Z"), driveTime("2025-01-01T00:00:00+08:00")),
                CloudFile("2", "root", "安徽", true, 0, driveTime("2024-02-01T00:00:00Z"), driveTime("2025-01-01T00:00:00+08:00")),
                CloudFile("3", "root", "第10集", true, 0, driveTime("2024-02-01T00:00:00Z"), driveTime("2025-01-01T00:00:00+08:00")),
            ))
            emit(listOf(
                CloudFile("4", "root", "北京", true, 0, driveTime("2024-01-01T00:00:00Z"), driveTime("2025-03-01T00:00:00Z")),
                CloudFile("5", "root", "第2集", true, 0, driveTime("2024-01-01T00:00:00Z"), driveTime("2025-03-01T00:00:00Z")),
            ))
        }
        override suspend fun get(id: String) = error("unused")
        override suspend fun createFolder(parent: String, name: String) = error("unused")
        override suspend fun rename(id: String, name: String, ignore: Boolean) = Unit
        override suspend fun move(id: String, parent: String, ignore: Boolean) = Unit
        override suspend fun upload(parent: String, name: String, bytes: ByteArray) = error("unused")
    }
    suspend fun read(field: SortField) = stub.orderedListings("root", SortOption(field), true).single()
    val names = read(SortField.NAME)
    check(names.map { it.name } == listOf("安徽", "北京", "第2集", "第10集", "上海"))
    val created = read(SortField.CREATED_AT)
    val modified = read(SortField.UPDATED_AT)
    check(created.first().name == "北京" && modified.first().name == "安徽")
    check(DriveItemComparator().compare(CloudFile("a", "root", "s01E2"), CloudFile("b", "root", "S01e10")) < 0)
}
