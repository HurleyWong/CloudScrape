package com.cloudscrape.app.data

import androidx.compose.runtime.Immutable
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Query
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** Read-only projections. No stored columns or migrations. */
@Immutable
data class HistoryLine(
    val oldName: String, val newName: String, val folder: Boolean,
    val status: String, val generated: Boolean
)

@Immutable
data class HistorySummary(
    val batch: BatchEntity,
    val count: Int,
    val folderSuccess: Int,
    val failure: String?,
    val canUndo: Boolean,
    val lines: List<HistoryLine>
)

data class SummaryRow(
    @Embedded val batch: BatchEntity,
    val itemCount: Int, val folderSuccess: Int, val eligible: Int, val failure: String?,
    val sampleKey: Long?, val sampleOld: String?, val sampleNew: String?,
    val sampleType: String?, val sampleStatus: String?, val sampleGenerated: Boolean?
)

@Dao
interface SummaryDao {
    // One snapshot per emission. Group within the active drive and use the existing
    // batch index + INTEGER PRIMARY KEY. No window functions (Android 8 SQLite).
    @Query("""
        WITH stats AS (
            SELECT c.batch AS bid, COUNT(*) AS n,
                SUM(CASE WHEN c.item_type = 'FOLDER' AND c.status IN ('DONE','UNDONE')
                         THEN 1 ELSE 0 END) AS folders,
                MAX(CASE WHEN c.generated = 0 AND c.status IN ('DONE','PENDING','UNDO_FAILED','FAILED')
                         THEN 1 ELSE 0 END) AS eligible,
                COALESCE(MIN(CASE WHEN c.status IN ('FAILED','UNDO_FAILED') THEN c.`key` END),
                         MIN(CASE WHEN c.status = 'PENDING' THEN c.`key` END)) AS failureKey
            FROM BatchEntity AS active JOIN ChangeEntity AS c ON c.batch = active.id
            WHERE active.drive = :drive
            GROUP BY c.batch
        )
        SELECT b.*, COALESCE(s.n,0) AS itemCount, COALESCE(s.folders,0) AS folderSuccess,
            COALESCE(s.eligible,0) AS eligible,
            COALESCE(NULLIF(TRIM(f.error),''), NULLIF(f.oldName,''), f.newName) AS failure,
            p.`key` AS sampleKey, p.oldName AS sampleOld, p.newName AS sampleNew,
            p.item_type AS sampleType, p.status AS sampleStatus, p.generated AS sampleGenerated
        FROM BatchEntity AS b
        LEFT JOIN stats AS s ON s.bid = b.id
        LEFT JOIN ChangeEntity AS f ON f.`key` = s.failureKey
        LEFT JOIN ChangeEntity AS p ON p.`key` IN (
            SELECT x.`key` FROM ChangeEntity AS x WHERE x.batch = b.id ORDER BY x.`key` LIMIT 3
        )
        WHERE b.drive = :drive
        ORDER BY b.time DESC, b.id, p.`key`
    """)
    fun observe(drive: String): Flow<List<SummaryRow>>
}

internal fun List<SummaryRow>.asSummaries(): List<HistorySummary> =
    groupBy { it.batch.id }.values.map { rows ->
        val first = rows.first()
        HistorySummary(
            first.batch, first.itemCount, first.folderSuccess, first.failure,
            first.eligible != 0 && first.batch.status != "UNDONE",
            rows.mapNotNull { row ->
                if (row.sampleKey == null) null else HistoryLine(
                    row.sampleOld.orEmpty(), row.sampleNew.orEmpty(), row.sampleType == "FOLDER",
                    row.sampleStatus.orEmpty(), row.sampleGenerated == true
                )
            }
        )
    }

internal fun SummaryDao.historyFor(drive: String) =
    observe(drive).map { it.asSummaries() }.flowOn(Dispatchers.Default)
