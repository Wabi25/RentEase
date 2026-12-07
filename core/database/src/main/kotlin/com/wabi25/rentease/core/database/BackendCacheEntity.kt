package com.wabi25.rentease.core.database

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "backend_cache",
    indices = [
        Index(value = ["propertyId", "recordType", "recordId"], unique = true),
        Index(value = ["propertyId", "recordType", "updatedAtEpochMillis"]),
    ],
)
data class BackendCacheEntity(
    @androidx.room.PrimaryKey(autoGenerate = true) val sequence: Long = 0,
    val propertyId: String,
    val recordType: String,
    val recordId: String,
    val payloadJson: String,
    val updatedAtEpochMillis: Long,
)

@Dao
interface BackendCacheDao {
    @Query(
        "SELECT * FROM backend_cache WHERE propertyId = :propertyId AND recordType = :recordType AND recordId = :recordId LIMIT 1",
    )
    suspend fun getSnapshot(propertyId: String, recordType: String, recordId: String = "snapshot"): BackendCacheEntity?

    @Query(
        "SELECT * FROM backend_cache WHERE propertyId = :propertyId AND recordType = :recordType ORDER BY updatedAtEpochMillis DESC",
    )
    fun observe(propertyId: String, recordType: String): Flow<List<BackendCacheEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(records: List<BackendCacheEntity>)

    @Query("DELETE FROM backend_cache WHERE propertyId = :propertyId AND recordType = :recordType")
    suspend fun clear(propertyId: String, recordType: String)
}
