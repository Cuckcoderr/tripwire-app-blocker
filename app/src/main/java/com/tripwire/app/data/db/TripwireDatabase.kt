package com.tripwire.app.data.db

import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.RoomDatabase

/** One counted open of a guarded app. Kept for 2 days. */
@Entity(tableName = "open_event")
data class OpenEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pkg: String,
    val ts: Long,
)

/** Small persistent counters, such as how far opens have been counted. */
@Entity(tableName = "kv")
data class KvEntity(@PrimaryKey val key: String, val value: Long)

@Dao
interface UsageDao {
    @Insert
    suspend fun insertOpens(opens: List<OpenEventEntity>)

    @Query("SELECT * FROM open_event WHERE ts >= :since ORDER BY ts")
    suspend fun opensSince(since: Long): List<OpenEventEntity>

    @Query("DELETE FROM open_event WHERE ts < :before")
    suspend fun deleteOpensBefore(before: Long)

    @Query("SELECT value FROM kv WHERE `key` = :key")
    suspend fun getLong(key: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putLong(entry: KvEntity)
}

@Database(entities = [OpenEventEntity::class, KvEntity::class], version = 1, exportSchema = true)
abstract class TripwireDatabase : RoomDatabase() {
    abstract fun usageDao(): UsageDao
}
