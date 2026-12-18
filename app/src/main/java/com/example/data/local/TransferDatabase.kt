package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "pending_transfers")
data class PendingTransferEntity(
    @PrimaryKey val versionId: String,
    val worldId: String,
    val direction: String, // "UPLOAD" or "DOWNLOAD"
    val versionNumber: Long,
    val localRawFilePath: String,
    val localCompressedFilePath: String,
    val rawSizeBytes: Long,
    val compressedSizeBytes: Long,
    val rawSha256: String,
    val compressedSha256: String,
    val totalChunks: Int,
    val completedChunksCsv: String,
    val fencingToken: Long,
    val notes: String,
    val parentVersionId: String,
    val updatedAtMs: Long
) {
    fun completedChunkSet(): Set<Int> =
        completedChunksCsv.split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .toSet()
}

@Entity(tableName = "cached_worlds")
data class CachedWorldEntity(
    @PrimaryKey val worldId: String,
    val versionId: String,
    val versionNumber: Long,
    val localFilePath: String,
    val rawSizeBytes: Long,
    val rawSha256: String,
    val savedAtMs: Long
)

@Dao
interface TransferDao {
    @Query("SELECT * FROM pending_transfers WHERE worldId = :worldId ORDER BY updatedAtMs DESC LIMIT 1")
    fun observePendingForWorld(worldId: String): Flow<PendingTransferEntity?>

    @Query("SELECT * FROM pending_transfers WHERE versionId = :versionId LIMIT 1")
    suspend fun getPendingByVersion(versionId: String): PendingTransferEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPending(entity: PendingTransferEntity)

    @Query("DELETE FROM pending_transfers WHERE versionId = :versionId")
    suspend fun deletePending(versionId: String)

    @Query("SELECT * FROM cached_worlds WHERE worldId = :worldId LIMIT 1")
    fun observeCachedWorld(worldId: String): Flow<CachedWorldEntity?>

    @Query("SELECT * FROM cached_worlds WHERE worldId = :worldId LIMIT 1")
    suspend fun getCachedWorld(worldId: String): CachedWorldEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCachedWorld(entity: CachedWorldEntity)

    @Query("DELETE FROM cached_worlds WHERE worldId = :worldId")
    suspend fun deleteCachedWorld(worldId: String)
}

@Database(
    entities = [PendingTransferEntity::class, CachedWorldEntity::class],
    version = 1,
    exportSchema = false
)
abstract class TransferDatabase : RoomDatabase() {
    abstract fun transferDao(): TransferDao

    companion object {
        @Volatile
        private var INSTANCE: TransferDatabase? = null

        fun getInstance(context: Context): TransferDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    TransferDatabase::class.java,
                    "terraria_transfer_recovery.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
