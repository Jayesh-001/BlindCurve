package com.blindcurve.app.remote

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import java.security.MessageDigest

@Entity(tableName = "hazard_region", primaryKeys = ["slot"])
internal data class CachedRegion(
    val slot: Int = 1,
    val owner: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Double,
    val versionFloor: Long = 0,
    val acceptedVersion: Long? = null,
    val bootCount: Int? = null,
    val startedAtNanos: Long? = null,
    val deadlineNanos: Long? = null,
    val payloadSha256: String? = null,
    val checkingInvalidations: Boolean = false,
    val retirementCutoff: Long = 0,
    val recordedRetirements: String = "",
) {
    fun scope() = RegionScope(latitude, longitude, radiusMeters)

    fun removeSnapshot() = copy(
        acceptedVersion = null, bootCount = null, startedAtNanos = null, deadlineNanos = null, payloadSha256 = null,
    )
}

@Entity(tableName = "hazard_payload_chunks", primaryKeys = ["position"])
internal data class HazardPayloadChunk(val position: Int, val contents: ByteArray)

@Dao
internal interface HazardCacheDao {
    @Query("SELECT * FROM hazard_region WHERE slot = 1")
    suspend fun region(): CachedRegion?

    @Query("SELECT * FROM hazard_payload_chunks ORDER BY position")
    suspend fun chunks(): List<HazardPayloadChunk>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setRegion(row: CachedRegion)

    @Insert
    suspend fun insertChunks(chunks: List<HazardPayloadChunk>)

    @Query("DELETE FROM hazard_payload_chunks")
    suspend fun deleteChunks()

    @Query("DELETE FROM hazard_region")
    suspend fun deleteRegion()
}

@Database(entities = [CachedRegion::class, HazardPayloadChunk::class], version = 1, exportSchema = true)
internal abstract class HazardCacheDatabase : RoomDatabase() {
    abstract fun cache(): HazardCacheDao

    suspend fun replace(region: CachedRegion, body: ByteArray?) = withTransaction {
        val dao = cache()
        dao.deleteChunks()
        if (body != null) {
            val chunks = (body.indices step CHUNK_BYTES).mapIndexed { index, offset ->
                HazardPayloadChunk(index, body.copyOfRange(offset, minOf(offset + CHUNK_BYTES, body.size)))
            }
            dao.insertChunks(chunks)
        }
        dao.setRegion(region)
    }

    suspend fun clear() = withTransaction {
        cache().deleteChunks()
        cache().deleteRegion()
    }

    suspend fun readPayload(region: CachedRegion): String? = withTransaction {
        if (cache().region() != region) return@withTransaction null
        val parts = cache().chunks()
        val size = parts.sumOf { it.contents.size.toLong() }
        if (size !in 1..BackendHttp.SNAPSHOT_MAX_BYTES.toLong() || parts.size > 64 ||
            parts.withIndex().any { it.index != it.value.position || it.value.contents.size !in 1..CHUNK_BYTES }
        ) return@withTransaction null
        val bytes = ByteArray(size.toInt())
        var offset = 0
        for (part in parts) {
            part.contents.copyInto(bytes, offset)
            offset += part.contents.size
        }
        if (snapshotDigest(bytes) != region.payloadSha256) return@withTransaction null
        bytes.decodeToString()
    }

    private companion object { const val CHUNK_BYTES = 64 * 1024 }
}

internal fun snapshotDigest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
    .joinToString("") { "%02x".format(it) }
