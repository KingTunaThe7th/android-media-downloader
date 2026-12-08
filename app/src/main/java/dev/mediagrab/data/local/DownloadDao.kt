package dev.mediagrab.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {

    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE id = :id")
    fun observeById(id: Long): Flow<DownloadEntity?>

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun findById(id: Long): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE status IN ('QUEUED', 'DOWNLOADING', 'CONVERTING') ORDER BY createdAt ASC")
    fun observeActive(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE status IN ('QUEUED', 'DOWNLOADING', 'CONVERTING') ORDER BY createdAt ASC")
    suspend fun findActive(): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE status = 'PAUSED' ORDER BY createdAt DESC")
    suspend fun findPaused(): List<DownloadEntity>

    @Insert
    suspend fun insert(entity: DownloadEntity): Long

    @Update
    suspend fun update(entity: DownloadEntity)

    @Query(
        "UPDATE downloads SET status = :status, downloadedBytes = :downloadedBytes, " +
            "totalBytes = :totalBytes, updatedAt = :now WHERE id = :id",
    )
    suspend fun updateProgress(id: Long, status: String, downloadedBytes: Long, totalBytes: Long, now: Long)

    @Query("UPDATE downloads SET status = :status, errorMessage = :error, updatedAt = :now WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String, error: String?, now: Long)

    @Query(
        "UPDATE downloads SET status = 'COMPLETED', outputUri = :uri, outputPath = :path, " +
            "fileName = :fileName, mimeType = :mimeType, downloadedBytes = totalBytes, " +
            "errorMessage = NULL, updatedAt = :now WHERE id = :id",
    )
    suspend fun markCompleted(id: Long, uri: String, path: String?, fileName: String, mimeType: String, now: Long)

    @Query("UPDATE downloads SET totalBytes = :totalBytes, updatedAt = :now WHERE id = :id")
    suspend fun updateTotal(id: Long, totalBytes: Long, now: Long)

    @Delete
    suspend fun delete(entity: DownloadEntity)

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM downloads WHERE status IN ('COMPLETED', 'FAILED', 'CANCELLED')")
    suspend fun clearFinished()

    @Query("DELETE FROM downloads")
    suspend fun clearAll()

    @Query("SELECT COUNT(*) FROM downloads WHERE status = 'COMPLETED'")
    fun observeCompletedCount(): Flow<Int>
}
