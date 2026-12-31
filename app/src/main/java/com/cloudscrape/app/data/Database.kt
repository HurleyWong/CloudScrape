package com.cloudscrape.app.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface LibraryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun save(scan: ScanEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveAll(scans: List<ScanEntity>)
    @Query("SELECT * FROM ScanEntity WHERE drive=:drive AND id=:id") suspend fun cached(drive: String, id: String): ScanEntity?
    @Query("SELECT * FROM ScanEntity WHERE drive=:drive AND id IN (:ids)") suspend fun cachedBatch(drive: String, ids: List<String>): List<ScanEntity>
    @Query("DELETE FROM ScanEntity WHERE time < :before") suspend fun prune(before: Long)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun save(rules: RuleEntity)
    @Query("SELECT * FROM RuleEntity WHERE id=1") suspend fun rules(): RuleEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun save(favorite: FavoriteEntity)
    @Delete suspend fun forget(favorite: FavoriteEntity)
    @Query("SELECT * FROM FavoriteEntity WHERE drive=:drive") suspend fun favorites(drive: String): List<FavoriteEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun save(batch: BatchEntity)
    @Query("SELECT * FROM BatchEntity ORDER BY time DESC") fun batches(): Flow<List<BatchEntity>>
    @Query("SELECT * FROM ChangeEntity WHERE batch=:id ORDER BY `key`") suspend fun entries(id: String): List<ChangeEntity>
    @Insert suspend fun record(change: ChangeEntity): Long
    @Update suspend fun update(change: ChangeEntity)
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM BatchEntity WHERE drive=:drive ORDER BY time") suspend fun batches(drive: String): List<BatchEntity>
    @Query("SELECT * FROM BatchEntity WHERE id=:id") suspend fun batch(id: String): BatchEntity?
    @Query("DELETE FROM BatchEntity WHERE drive=:drive AND id=:id") suspend fun deleteBatch(drive: String,id: String)
    @Query("DELETE FROM ChangeEntity WHERE batch=:id") suspend fun deleteItems(id: String)
    @Insert(onConflict=OnConflictStrategy.REPLACE) suspend fun save(row: RemovedBatch)
    @Query("SELECT * FROM RemovedBatch WHERE drive=:drive") suspend fun removed(drive: String): List<RemovedBatch>
    @Query("SELECT * FROM SyncEntity WHERE drive=:drive") suspend fun sync(drive: String): SyncEntity?
    @Insert(onConflict=OnConflictStrategy.REPLACE) suspend fun save(row: SyncEntity)
    @Query("SELECT * FROM DocumentNode WHERE drive=:drive AND id IN (:ids)") suspend fun nodes(drive: String,ids: List<String>): List<DocumentNode>
    @Query("DELETE FROM ScanEntity WHERE drive=:drive") suspend fun invalidate(drive: String)
    @Query("UPDATE FavoriteEntity SET name=:name WHERE drive=:drive AND id=:id") suspend fun renameStar(drive: String,id: String,name: String)
    @Query("DELETE FROM FavoriteEntity WHERE drive=:drive AND id=:id") suspend fun unstar(drive: String,id: String)
    @Query("DELETE FROM FavoriteEntity WHERE drive=:drive AND id NOT IN (SELECT id FROM DocumentNode WHERE drive=:drive)")
    suspend fun purgeStars(drive: String)
    @Query("UPDATE BatchEntity SET drive=:newDrive WHERE drive=:oldDrive") suspend fun rebindBatches(oldDrive: String, newDrive: String)
    @Query("UPDATE OR IGNORE RemovedBatch SET drive=:newDrive WHERE drive=:oldDrive") suspend fun rebindRemoved(oldDrive: String, newDrive: String)
    @Query("DELETE FROM RemovedBatch WHERE drive=:oldDrive") suspend fun deleteRemovedByDrive(oldDrive: String)
    @Query("DELETE FROM FavoriteEntity WHERE drive=:drive") suspend fun clearFavorites(drive: String)
    @Query("DELETE FROM DocumentNode WHERE drive=:drive") suspend fun clearDocuments(drive: String)

    @Transaction
    suspend fun migrateLegacyDrive(oldDrive: String, newDrive: String) {
        if (oldDrive == newDrive || oldDrive.isBlank() || newDrive.isBlank()) return
        rebindBatches(oldDrive, newDrive)
        rebindRemoved(oldDrive, newDrive)
        deleteRemovedByDrive(oldDrive)
        clearFavorites(oldDrive)
        invalidate(oldDrive)
        clearDocuments(oldDrive)
    }
}

@Database(entities = [ScanEntity::class,RuleEntity::class,FavoriteEntity::class,BatchEntity::class,ChangeEntity::class,DocumentNode::class,SyncEntity::class,RemovedBatch::class],
    version = 3, autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)], exportSchema = true)
abstract class LibraryDatabase : RoomDatabase() {
    abstract fun dao(): LibraryDao
    abstract fun history(): HistoryDao
    abstract fun summaries(): SummaryDao
    abstract fun documents(): DocumentDao
    companion object {
        @Volatile private var instance: LibraryDatabase? = null
        fun open(context: Context): LibraryDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, LibraryDatabase::class.java, "library.db")
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build().also { instance = it }
        }
    }
}
