package com.farmnav.app.data.repository

import com.farmnav.app.data.model.AuthSession
import com.farmnav.app.data.model.FieldPlot
import com.farmnav.app.data.model.GrainPickupRequest
import com.farmnav.app.data.model.Landowner
import com.farmnav.app.data.model.PickupStatus
import com.farmnav.app.data.model.PickupUrgency
import com.farmnav.app.data.model.ScheduleTask
import com.farmnav.app.data.model.TaskStatus
import com.farmnav.app.data.model.TeamGroup
import com.farmnav.app.data.model.TeamVehicle
import com.farmnav.app.data.model.VehicleRole
import com.farmnav.app.data.model.WorkType
import com.farmnav.app.data.remote.SyncStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * 農地排程與團隊協作資料層抽象介面。
 * 階段一由 LocalFarmNavRepository（Room 本機資料庫）實作；
 * 階段二可直接新增 FirebaseFarmNavRepository 替換，UI 與 ViewModel 無須改寫。
 */
interface FarmNavRepository {
    fun observeGroups(): Flow<List<TeamGroup>> = flowOf(emptyList())
    fun observeLandowners(): Flow<List<Landowner>> = flowOf(emptyList())
    fun observeFields(): Flow<List<FieldPlot>>
    fun observeField(fieldId: String): Flow<FieldPlot?>
    fun observeTasksByDate(date: String): Flow<List<ScheduleTask>>
    fun observeTasksByField(fieldId: String): Flow<List<ScheduleTask>>
    fun observeActivePickups(): Flow<List<GrainPickupRequest>>
    fun observeAllPickups(): Flow<List<GrainPickupRequest>>
    fun observeVehicles(): Flow<List<TeamVehicle>>

    suspend fun upsertLandowner(landowner: Landowner): Landowner = landowner
    suspend fun deleteLandowner(landownerId: String) {}
    suspend fun upsertField(field: FieldPlot)
    suspend fun deleteField(fieldId: String)

    suspend fun addTasksForDate(
        fieldIds: List<String>,
        date: String,
        cropSeason: String,
        workType: WorkType,
        groupId: String? = null
    )

    suspend fun updateTaskStatus(
        taskId: String,
        newStatus: TaskStatus,
        actorVehicleId: String?,
        actorVehicleName: String?
    )

    suspend fun updateTaskOrder(orderedTaskIds: List<String>)
    suspend fun deleteTask(taskId: String)

    suspend fun requestGrainPickup(
        taskId: String?,
        fieldId: String,
        requesterVehicleName: String,
        note: String = "",
        groupId: String? = null,
        urgency: PickupUrgency = PickupUrgency.FULL
    ): String

    suspend fun updatePickupStatus(
        requestId: String,
        status: PickupStatus,
        carrierVehicleName: String? = null
    )

    suspend fun upsertSelfVehicle(
        displayName: String,
        role: VehicleRole,
        isSharingLocation: Boolean
    )

    suspend fun updateSelfLocation(lat: Double, lng: Double)

    // 階段一模擬測試工具方法
    suspend fun seedTaiwanDemoDataIfEmpty(forceReset: Boolean = false)
    suspend fun stepSimulatedVehicles()
    suspend fun triggerSimulatedPickupRequest(): String?

    // 帳號驗證、語音播報與網頁後台雙向同步介面
    fun observeAuthSession(): Flow<AuthSession?> = flowOf(null)
    fun observeVoiceAlertEnabled(): Flow<Boolean> = flowOf(true)
    fun setVoiceAlertEnabled(enabled: Boolean) {}
    suspend fun login(
        username: String,
        password: String,
        serverUrl: String,
        enableWebSync: Boolean
    ): Result<AuthSession> = Result.failure(UnsupportedOperationException("Not configured"))
    suspend fun logout() {}

    fun observeSyncStatus(): Flow<SyncStatus> = flowOf(SyncStatus())
    suspend fun configureWebSync(enabled: Boolean, serverUrl: String): Result<Unit> = Result.success(Unit)
    suspend fun syncFromServerNow(): Result<Unit> = Result.success(Unit)
}
