package screentime.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import screentime.core.Action
import screentime.core.Allowlist
import screentime.core.ExtraBalance
import screentime.core.Pending
import screentime.core.Place
import screentime.core.Presence
import screentime.core.Schedule
import screentime.core.Session
import screentime.core.Settings
import screentime.core.changeFromJson
import screentime.core.toJson

// Rows that a later sync would exchange carry updatedAt and a deletedAt tombstone; the rest
// (presence, extra time, pending edits) are this device's own state.

@Entity(tableName = "allowlists")
data class AllowlistRow(
    @PrimaryKey val id: String,
    val name: String,
    val apps: Set<String>,
    val updatedAt: Long,
    val deletedAt: Long? = null,
) {
    fun toModel() = Allowlist(id, name, apps)
}

fun Allowlist.toRow(now: Long) = AllowlistRow(id, name, apps, now)

@Entity(tableName = "schedules")
data class ScheduleRow(
    @PrimaryKey val id: String,
    val name: String,
    val days: Set<Int>,
    val start: Int,
    val end: Int,
    val action: Action,
    val allowlistId: String?,
    val enabled: Boolean,
    val updatedAt: Long,
    val deletedAt: Long? = null,
) {
    fun toModel() = Schedule(id, name, days, start, end, action, allowlistId, enabled)
}

fun Schedule.toRow(now: Long) = ScheduleRow(id, name, days, start, end, action, allowlistId, enabled, now)

@Entity(tableName = "places")
data class PlaceRow(
    @PrimaryKey val id: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val radiusM: Int,
    val action: Action?,
    val allowlistId: String?,
    val graceMin: Int,
    val enabled: Boolean,
    val updatedAt: Long,
    val deletedAt: Long? = null,
) {
    fun toModel() = Place(id, name, lat, lng, radiusM, action, allowlistId, graceMin, enabled)
}

fun Place.toRow(now: Long) = PlaceRow(id, name, lat, lng, radiusM, action, allowlistId, graceMin, enabled, now)

/** The single settings row ([ID]). */
@Entity(tableName = "settings")
data class SettingsRow(
    @PrimaryKey val id: String = ID,
    val defaultAction: Action,
    val defaultAllowlistId: String?,
    val extraMinutes: Int,
    val rechargeHours: Int,
    val updatedAt: Long,
) {
    fun toModel() = Settings(defaultAction, defaultAllowlistId, extraMinutes, rechargeHours)

    companion object {
        const val ID = "settings"
    }
}

fun Settings.toRow(now: Long) = SettingsRow(SettingsRow.ID, defaultAction, defaultAllowlistId, extraMinutes, rechargeHours, now)

@Entity(tableName = "sessions")
data class SessionRow(
    @PrimaryKey val id: String,
    val kind: Session.Kind,
    val startsAt: Long,
    val endsAt: Long?,
    val allowlistId: String?,
    val untilLeavePlaceId: String?,
    val endRequestedAt: Long?,
    val updatedAt: Long,
    val deletedAt: Long? = null,
) {
    fun toModel() = Session(id, kind, startsAt, endsAt, allowlistId, untilLeavePlaceId, endRequestedAt)
}

fun Session.toRow(now: Long) = SessionRow(id, kind, startsAt, endsAt, allowlistId, untilLeavePlaceId, endRequestedAt, now)

@Entity(tableName = "presence")
data class PresenceRow(@PrimaryKey val placeId: String, val enteredAt: Long, val exitedAt: Long?) {
    fun toModel() = Presence(placeId, enteredAt, exitedAt)
}

fun Presence.toRow() = PresenceRow(placeId, enteredAt, exitedAt)

/** A loosening edit waiting to take effect; [key] is what it edits (Change.key). */
@Entity(tableName = "pending")
data class PendingRow(
    @PrimaryKey val id: String,
    val key: String,
    val change: String,
    val requestedAt: Long,
    val effectiveAt: Long,
) {
    fun toModel() = Pending(id, changeFromJson(change), requestedAt, effectiveAt)
}

fun Pending.toRow() = PendingRow(id, change.key, change.toJson(), requestedAt, effectiveAt)

/** The single extra-time row ([ID]). */
@Entity(tableName = "extra")
data class ExtraRow(
    @PrimaryKey val id: String = ID,
    val spentMs: Long,
    val windowStartedAt: Long?,
    val inUse: Boolean,
    val lastUsedAt: Long?,
) {
    fun toModel() = ExtraBalance(spentMs, windowStartedAt, inUse, lastUsedAt)

    companion object {
        const val ID = "extra"
    }
}

fun ExtraBalance.toRow() = ExtraRow(ExtraRow.ID, spentMs, windowStartedAt, inUse, lastUsedAt)

class Converters {
    @TypeConverter fun fromStrings(v: Set<String>): String = v.sorted().joinToString("\n")
    @TypeConverter fun toStrings(v: String): Set<String> = if (v.isEmpty()) emptySet() else v.split("\n").toSet()
    @TypeConverter fun fromInts(v: Set<Int>): String = v.sorted().joinToString(",")
    @TypeConverter fun toInts(v: String): Set<Int> = if (v.isEmpty()) emptySet() else v.split(",").map { it.toInt() }.toSet()
}

@Dao
interface RulesDao {
    @Query("SELECT * FROM allowlists WHERE deletedAt IS NULL ORDER BY name COLLATE NOCASE")
    fun allowlists(): Flow<List<AllowlistRow>>

    @Query("SELECT * FROM schedules WHERE deletedAt IS NULL ORDER BY start")
    fun schedules(): Flow<List<ScheduleRow>>

    @Query("SELECT * FROM places WHERE deletedAt IS NULL ORDER BY name COLLATE NOCASE")
    fun places(): Flow<List<PlaceRow>>

    @Query("SELECT * FROM settings WHERE id = 'settings'")
    fun settings(): Flow<SettingsRow?>

    @Query("SELECT * FROM allowlists WHERE deletedAt IS NULL") suspend fun allowlistsNow(): List<AllowlistRow>
    @Query("SELECT * FROM schedules WHERE deletedAt IS NULL") suspend fun schedulesNow(): List<ScheduleRow>
    @Query("SELECT * FROM places WHERE deletedAt IS NULL") suspend fun placesNow(): List<PlaceRow>
    @Query("SELECT * FROM settings WHERE id = 'settings'") suspend fun settingsNow(): SettingsRow?

    @Upsert suspend fun put(row: AllowlistRow)
    @Upsert suspend fun put(row: ScheduleRow)
    @Upsert suspend fun put(row: PlaceRow)
    @Upsert suspend fun put(row: SettingsRow)

    @Query("UPDATE allowlists SET deletedAt = :now, updatedAt = :now WHERE id = :id")
    suspend fun deleteAllowlist(id: String, now: Long)

    @Query("UPDATE schedules SET deletedAt = :now, updatedAt = :now WHERE id = :id")
    suspend fun deleteSchedule(id: String, now: Long)

    @Query("UPDATE places SET deletedAt = :now, updatedAt = :now WHERE id = :id")
    suspend fun deletePlace(id: String, now: Long)
}

@Dao
interface StateDao {
    @Query("SELECT * FROM sessions WHERE deletedAt IS NULL ORDER BY startsAt")
    fun sessions(): Flow<List<SessionRow>>

    @Query("SELECT * FROM sessions WHERE deletedAt IS NULL") suspend fun sessionsNow(): List<SessionRow>
    @Query("SELECT * FROM presence") suspend fun presenceNow(): List<PresenceRow>
    @Query("SELECT * FROM extra WHERE id = 'extra'") suspend fun extraNow(): ExtraRow?

    @Upsert suspend fun put(row: SessionRow)

    @Query("UPDATE sessions SET deletedAt = :now, updatedAt = :now WHERE id = :id")
    suspend fun deleteSession(id: String, now: Long)

    @Query("SELECT * FROM presence")
    fun presence(): Flow<List<PresenceRow>>

    @Query("SELECT * FROM presence WHERE placeId = :placeId")
    suspend fun presenceOf(placeId: String): PresenceRow?

    @Upsert suspend fun put(row: PresenceRow)

    @Query("DELETE FROM presence WHERE placeId = :placeId")
    suspend fun deletePresence(placeId: String)

    @Query("SELECT * FROM pending ORDER BY effectiveAt")
    fun pending(): Flow<List<PendingRow>>

    @Query("SELECT * FROM pending WHERE effectiveAt <= :now ORDER BY effectiveAt")
    suspend fun due(now: Long): List<PendingRow>

    @Upsert suspend fun put(row: PendingRow)

    @Query("DELETE FROM pending WHERE id = :id")
    suspend fun deletePending(id: String)

    @Query("DELETE FROM pending WHERE `key` = :key")
    suspend fun deletePendingFor(key: String)

    @Query("SELECT * FROM extra WHERE id = 'extra'")
    fun extra(): Flow<ExtraRow?>

    @Upsert suspend fun put(row: ExtraRow)
}

@Database(
    entities = [
        AllowlistRow::class, ScheduleRow::class, PlaceRow::class, SettingsRow::class,
        SessionRow::class, PresenceRow::class, PendingRow::class, ExtraRow::class,
    ],
    version = 1,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class Db : RoomDatabase() {
    abstract fun rules(): RulesDao
    abstract fun state(): StateDao

    companion object {
        @Volatile private var instance: Db? = null

        fun get(context: Context): Db = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, Db::class.java, "screentime.db").build().also { instance = it }
        }
    }
}
