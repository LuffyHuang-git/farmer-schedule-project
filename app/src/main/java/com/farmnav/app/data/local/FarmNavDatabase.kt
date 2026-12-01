package com.farmnav.app.data.local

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

@Entity(tableName = "landowners")
data class LandownerEntity(
    @PrimaryKey val id: String,
    val name: String,
    val phone: String,
    val updatedAt: Long
)

@Entity(tableName = "field_plots")
data class FieldPlotEntity(
    @PrimaryKey val id: String,
    val name: String,
    val landownerId: String? = null,
    val ownerName: String,
    val ownerPhone: String,
    val entryLat: Double,
    val entryLng: Double,
    val polygonJson: String?,
    val areaFen: Double,
    val isAreaAutoCalculated: Boolean,
    val notes: String,
    val photoUrisJson: String,
    val updatedAt: Long
)

@Entity(tableName = "team_groups")
data class TeamGroupEntity(
    @PrimaryKey val id: String,
    val name: String,
    val colorHex: String
)

@Entity(tableName = "schedule_tasks")
data class ScheduleTaskEntity(
    @PrimaryKey val id: String,
    val fieldId: String,
    val groupId: String?,
    val scheduledDate: String,
    val cropSeason: String,
    val workType: String,
    val sortOrder: Int,
    val status: String,
    val assignedVehicleId: String?,
    val assignedVehicleName: String?,
    val completedAt: Long?,
    val completedByName: String?,
    val updatedAt: Long
)

@Entity(tableName = "grain_pickup_requests")
data class GrainPickupRequestEntity(
    @PrimaryKey val id: String,
    val taskId: String?,
    val fieldId: String,
    val groupId: String?,
    val urgency: String,
    val requesterVehicleName: String,
    val carrierVehicleName: String?,
    val status: String,
    val note: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(tableName = "team_vehicles")
data class TeamVehicleEntity(
    @PrimaryKey val id: String,
    val groupId: String?,
    val displayName: String,
    val role: String,
    val lat: Double,
    val lng: Double,
    val isSharingLocation: Boolean,
    val isOnline: Boolean,
    val isLocalSelf: Boolean,
    val lastSeenAt: Long
)

@Dao
interface TeamGroupDao {
    @Query("SELECT * FROM team_groups ORDER BY id ASC")
    fun observeAll(): Flow<List<TeamGroupEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<TeamGroupEntity>)

    @Query("DELETE FROM team_groups")
    suspend fun clearAll()
}

@Dao
interface LandownerDao {
    @Query("SELECT * FROM landowners ORDER BY name ASC, updatedAt DESC")
    fun observeAll(): Flow<List<LandownerEntity>>

    @Query("SELECT * FROM landowners WHERE id = :id LIMIT 1")
    suspend fun getByIdOnce(id: String): LandownerEntity?

    @Query("SELECT * FROM landowners WHERE LOWER(TRIM(name)) = LOWER(TRIM(:name)) LIMIT 1")
    suspend fun findByNameOnce(name: String): LandownerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: LandownerEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<LandownerEntity>)

    @Query("DELETE FROM landowners WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM landowners")
    suspend fun clearAll()
}

@Dao
interface FieldPlotDao {
    @Query("SELECT * FROM field_plots ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<FieldPlotEntity>>

    @Query("SELECT * FROM field_plots WHERE id = :id LIMIT 1")
    fun observeById(id: String): Flow<FieldPlotEntity?>

    @Query("SELECT * FROM field_plots")
    suspend fun getAllOnce(): List<FieldPlotEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: FieldPlotEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<FieldPlotEntity>)

    @Query("UPDATE field_plots SET ownerName = :ownerName, ownerPhone = :ownerPhone, updatedAt = :updatedAt WHERE landownerId = :landownerId")
    suspend fun updateOwnerInfoForLandowner(landownerId: String, ownerName: String, ownerPhone: String, updatedAt: Long)

    @Query("UPDATE field_plots SET landownerId = NULL WHERE landownerId = :landownerId")
    suspend fun clearLandownerId(landownerId: String)

    @Query("DELETE FROM field_plots WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM field_plots")
    suspend fun clearAll()
}

@Dao
interface ScheduleTaskDao {
    @Query("SELECT * FROM schedule_tasks WHERE scheduledDate = :date ORDER BY sortOrder ASC, updatedAt ASC")
    fun observeByDate(date: String): Flow<List<ScheduleTaskEntity>>

    @Query("SELECT * FROM schedule_tasks WHERE fieldId = :fieldId ORDER BY scheduledDate DESC, updatedAt DESC")
    fun observeByField(fieldId: String): Flow<List<ScheduleTaskEntity>>

    @Query("SELECT * FROM schedule_tasks WHERE scheduledDate = :date")
    suspend fun getByDateOnce(date: String): List<ScheduleTaskEntity>

    @Query("SELECT * FROM schedule_tasks WHERE id = :id LIMIT 1")
    suspend fun getByIdOnce(id: String): ScheduleTaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ScheduleTaskEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<ScheduleTaskEntity>)

    @Query("UPDATE schedule_tasks SET sortOrder = :order, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateSortOrder(id: String, order: Int, updatedAt: Long)

    @Query("DELETE FROM schedule_tasks WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM schedule_tasks WHERE fieldId = :fieldId")
    suspend fun deleteByFieldId(fieldId: String)

    @Query("DELETE FROM schedule_tasks")
    suspend fun clearAll()
}

@Dao
interface GrainPickupDao {
    @Query("SELECT * FROM grain_pickup_requests WHERE status != 'DONE' ORDER BY createdAt DESC")
    fun observeActive(): Flow<List<GrainPickupRequestEntity>>

    @Query("SELECT * FROM grain_pickup_requests ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<GrainPickupRequestEntity>>

    @Query("SELECT * FROM grain_pickup_requests WHERE id = :id LIMIT 1")
    suspend fun getByIdOnce(id: String): GrainPickupRequestEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: GrainPickupRequestEntity)

    @Query("DELETE FROM grain_pickup_requests WHERE fieldId = :fieldId")
    suspend fun deleteByFieldId(fieldId: String)

    @Query("DELETE FROM grain_pickup_requests")
    suspend fun clearAll()
}

@Dao
interface TeamVehicleDao {
    @Query("SELECT * FROM team_vehicles ORDER BY isLocalSelf DESC, displayName ASC")
    fun observeAll(): Flow<List<TeamVehicleEntity>>

    @Query("SELECT * FROM team_vehicles")
    suspend fun getAllOnce(): List<TeamVehicleEntity>

    @Query("SELECT * FROM team_vehicles WHERE isLocalSelf = 1 LIMIT 1")
    suspend fun getSelfOnce(): TeamVehicleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: TeamVehicleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<TeamVehicleEntity>)

    @Query("DELETE FROM team_vehicles")
    suspend fun clearAll()
}

@Database(
    entities = [
        TeamGroupEntity::class,
        LandownerEntity::class,
        FieldPlotEntity::class,
        ScheduleTaskEntity::class,
        GrainPickupRequestEntity::class,
        TeamVehicleEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class FarmNavDatabase : RoomDatabase() {
    abstract fun teamGroupDao(): TeamGroupDao
    abstract fun landownerDao(): LandownerDao
    abstract fun fieldPlotDao(): FieldPlotDao
    abstract fun scheduleTaskDao(): ScheduleTaskDao
    abstract fun grainPickupDao(): GrainPickupDao
    abstract fun teamVehicleDao(): TeamVehicleDao

    companion object {
        @Volatile
        private var INSTANCE: FarmNavDatabase? = null

        fun getInstance(context: Context): FarmNavDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    FarmNavDatabase::class.java,
                    "farm_nav_local.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
