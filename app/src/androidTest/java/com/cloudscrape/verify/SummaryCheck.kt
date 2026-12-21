package com.cloudscrape.verify

import android.content.Context
import androidx.room.Room
import com.cloudscrape.app.data.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout

/** Run on the device SQLite version. Never touches library.db or a cloud account. */
internal suspend fun verifySummaries(context: Context) {
    val db = Room.inMemoryDatabaseBuilder(context,LibraryDatabase::class.java).build()
    try {
        val dao = db.dao()
        dao.save(BatchEntity("a","drive",30,"/one","PARTIAL",5,1,1))
        dao.save(BatchEntity("b","drive",20,"/two","UNDONE",1))
        dao.save(BatchEntity("empty","drive",10,"/empty","RUNNING"))
        dao.save(BatchEntity("other","other",90,"/other","DONE",7))
        for (i in 1..7) dao.record(ChangeEntity(
            batch="a",fileId="$i",oldParent="p",oldName="old$i",newParent="p",newName="new$i",
            itemType=if (i in listOf(2,5,6)) "FOLDER" else "FILE",
            status=when (i) { 6 -> "SKIPPED"; 7 -> "FAILED"; else -> "DONE" },
            error=if (i==7) "outside preview" else ""
        ))
        dao.record(ChangeEntity(batch="b",fileId="8",oldParent="p",oldName="old",newParent="p",
            newName="new",status="UNDONE",itemType="FOLDER"))
        val rows = withTimeout(5000) { db.summaries().observe("drive").first() }
        check(rows.size == 5 && rows.none { it.batch.id == "other" })
        val a = rows.filter { it.batch.id == "a" }
        check(a.map { it.sampleNew } == listOf("new1","new2","new3"))
        check(a.all { it.folderSuccess == 2 && it.itemCount == 7 && it.eligible == 1 && it.failure == "outside preview" })
        check(rows[3].eligible == 0 && rows[3].folderSuccess == 1)
        check(rows[4].sampleKey == null && rows[4].itemCount == 0)
    } finally { db.close() }
}
