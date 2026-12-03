package com.blindcurve.app.remote

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "reports", primaryKeys = ["owner", "clientId"])
internal data class LocalReport(
    val owner: String,
    val clientId: String,
    val observedAtMillis: Long,
    val body: String?,
    val state: String = "PENDING",
    val serverId: String? = null,
    val moderation: String? = null,
    val failure: String? = null,
    val revision: Int = 0,
    val attempts: Int = 0,
    val retryAfterMillis: Long = 0,
)

@Entity(tableName = "report_throttle", primaryKeys = ["owner"])
internal data class ReportThrottle(val owner: String, val untilMillis: Long)

@Dao
internal interface ReportDao {
    @Query("SELECT * FROM reports WHERE owner = :owner ORDER BY observedAtMillis DESC, clientId DESC")
    fun observe(owner: String): Flow<List<LocalReport>>

    @Query("SELECT * FROM reports WHERE owner = :owner AND clientId = :id")
    suspend fun find(owner: String, id: String): LocalReport?

    @Query("SELECT * FROM reports WHERE owner = :owner AND state = 'PENDING' ORDER BY observedAtMillis, clientId LIMIT 20")
    suspend fun pending(owner: String): List<LocalReport>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(report: LocalReport): Long

    @Update
    suspend fun update(report: LocalReport)

    @Query("UPDATE reports SET state = 'PENDING', failure = NULL, attempts = 0 WHERE owner = :owner AND state = 'RETRY_PAUSED'")
    suspend fun resume(owner: String)

    @Query("SELECT untilMillis FROM report_throttle WHERE owner = :owner")
    suspend fun cooldown(owner: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setCooldown(throttle: ReportThrottle)
}

@Database(entities = [LocalReport::class, ReportThrottle::class], version = 1, exportSchema = true)
internal abstract class ReportDatabase : RoomDatabase() {
    abstract fun reports(): ReportDao
}
