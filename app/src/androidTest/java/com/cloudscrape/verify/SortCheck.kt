package com.cloudscrape.verify

import android.content.Context
import androidx.room.Room
import com.cloudscrape.app.data.*
import com.cloudscrape.app.domain.*
import kotlinx.coroutines.flow.single
import kotlinx.serialization.json.*

/** Exercise Android's locale data, OpenList time fields and Room-backed stable IDs. */
internal suspend fun verifyDriveSort(context: Context) {
    val db = Room.inMemoryDatabaseBuilder(context, LibraryDatabase::class.java).build()
    try {
        val backend = object : OpenListApi {
            override suspend fun call(route: String, body: JsonObject, upload: Pair<String, ByteArray>?): JsonObject {
                check(route == "fs/list")
                val page = body.str("page").toInt()
                check(page in 1..2 && body.str("refresh") == (page == 1).toString())
                val names = if (page == 1) listOf("上海","安徽","第10集") else listOf("北京","第2集")
                return buildJsonObject {
                    put("provider","AliyundriveOpen")
                    put("total",5)
                    putJsonArray("content") {
                        for (name in names) addJsonObject {
                            put("name",name)
                            put("size",0)
                            put("is_dir",true)
                            put("created",if (page == 1) "2024-02-01T00:00:00Z" else "2024-01-01T00:00:00Z")
                            put("modified",if (page == 1) "2025-01-01T00:00:00+08:00" else "2025-03-01T00:00:00Z")
                        }
                    }
                }
            }
        }
        val drive = OpenListDrive(backend, Account("ol-sort-test","","",mountId=1), db.documents()) { 300 }
        suspend fun read(field: SortField) = drive.orderedListings("root",SortOption(field),true).single()
        val names = read(SortField.NAME)
        check(names.map { it.name } == listOf("安徽","北京","第2集","第10集","上海"))
        val created = read(SortField.CREATED_AT)
        val modified = read(SortField.UPDATED_AT)
        check(created.first().name == "北京" && modified.first().name == "安徽")
        check(created.associateBy { it.id } == modified.associateBy { it.id })
        check(DriveItemComparator().compare(CloudFile("a","root","s01E2"),CloudFile("b","root","S01e10")) < 0)
    } finally { db.close() }
}
