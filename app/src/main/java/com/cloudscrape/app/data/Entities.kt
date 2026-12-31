package com.cloudscrape.app.data

import androidx.compose.runtime.Immutable
import androidx.room.*
import kotlinx.serialization.Serializable
import java.util.UUID

@Entity(primaryKeys = ["drive","id"])
data class ScanEntity(val drive: String, val id: String, val parent: String, val name: String, val parsed: String, val time: Long)

@Entity
data class RuleEntity(@PrimaryKey val id: Int = 1, val json: String)

@Immutable
@Serializable
@Entity
data class BatchEntity(@PrimaryKey val id: String, val drive: String, val time: Long, val path: String,
    val status: String = "RUNNING", val changed: Int = 0, val skipped: Int = 0, val failed: Int = 0, val root: String = "root",
    @ColumnInfo(defaultValue="0") val updated: Long = 0)

@Immutable
@Serializable
@Entity(indices = [Index("batch")])
data class ChangeEntity(@PrimaryKey(autoGenerate = true) val key: Long = 0,
    val batch: String, val fileId: String, val oldParent: String, val oldName: String,
    val newParent: String, val newName: String, val status: String = "PENDING", val error: String = "",
    val path: String = "", val generated: Boolean = false,
    @ColumnInfo(name="item_type",defaultValue="'FILE'") val itemType: String = "FILE",
    @ColumnInfo(defaultValue="''") val itemId: String = UUID.randomUUID().toString()) {
    val folder get() = itemType=="FOLDER"
    val identity get() = itemId.ifBlank { "v2-$key" }
}

@Entity
data class SyncEntity(@PrimaryKey val drive: String, val pending: Boolean = true, val revision: String = "", val generation: Long = 0)

@Serializable
@Entity(primaryKeys=["drive","id"])
data class RemovedBatch(val drive: String, val id: String, val time: Long)

@Immutable
@Entity(primaryKeys = ["drive","id"])
data class FavoriteEntity(val drive: String, val id: String, val name: String)
