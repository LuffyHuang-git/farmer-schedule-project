package com.farmnav.app.data.local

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
import com.farmnav.app.data.model.UserRole
import com.farmnav.app.data.model.VehicleRole
import com.farmnav.app.data.model.WorkType
import com.farmnav.app.data.remote.ServerSyncClient
import com.farmnav.app.data.remote.SyncPreferences
import com.farmnav.app.data.remote.SyncStatus
import com.farmnav.app.data.repository.FarmNavRepository
import com.farmnav.app.location.ExternalIntents
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 離線優先 + 帳號權限保護 + 網頁管理後台雙向同步 Repository。
 */
class SyncedFarmNavRepository(
    private val local: LocalFarmNavRepository,
    private val client: ServerSyncClient,
    private val prefs: SyncPreferences
) : FarmNavRepository {

    private val syncMutex = Mutex()
    private val _syncStatus = MutableStateFlow(
        SyncStatus(
            enabled = prefs.settings.value.enabled,
            serverUrl = prefs.settings.value.serverUrl
        )
    )

    override fun observeAuthSession(): Flow<AuthSession?> = prefs.authSession
    override fun observeVoiceAlertEnabled(): Flow<Boolean> = prefs.voiceAlertEnabled
    override fun setVoiceAlertEnabled(enabled: Boolean) = prefs.setVoiceAlertEnabled(enabled)
    override fun observeSyncStatus(): Flow<SyncStatus> = _syncStatus.asStateFlow()

    override fun observeGroups(): Flow<List<TeamGroup>> = local.observeGroups()
    override fun observeLandowners(): Flow<List<Landowner>> = local.observeLandowners()
    override fun observeFields(): Flow<List<FieldPlot>> = local.observeFields()
    override fun observeField(fieldId: String): Flow<FieldPlot?> = local.observeField(fieldId)
    override fun observeTasksByDate(date: String): Flow<List<ScheduleTask>> = local.observeTasksByDate(date)
    override fun observeTasksByField(fieldId: String): Flow<List<ScheduleTask>> = local.observeTasksByField(fieldId)
    override fun observeActivePickups(): Flow<List<GrainPickupRequest>> = local.observeActivePickups()
    override fun observeAllPickups(): Flow<List<GrainPickupRequest>> = local.observeAllPickups()
    override fun observeVehicles(): Flow<List<TeamVehicle>> = local.observeVehicles()

    private fun currentToken(): String = prefs.authSession.value?.token.orEmpty()
    private fun isCurrentMaintainer(): Boolean = prefs.authSession.value?.isMaintainer == true

    override suspend fun login(
        username: String,
        password: String,
        serverUrl: String,
        enableWebSync: Boolean
    ): Result<AuthSession> {
        val cleanUser = username.trim()
        val normalizedUrl = SyncPreferences.normalizeUrl(serverUrl)

        if (enableWebSync) {
            val remoteResult = client.login(normalizedUrl, cleanUser, password)
            if (remoteResult.isSuccess) {
                val session = remoteResult.getOrThrow()
                prefs.saveSession(session)
                prefs.update(enabled = true, serverUrl = normalizedUrl)
                _syncStatus.value = SyncStatus(
                    enabled = true,
                    serverUrl = normalizedUrl,
                    isConnected = true,
                    lastSyncTimeMillis = System.currentTimeMillis()
                )
                syncFromServerNow()
                return Result.success(session)
            } else {
                val msg = remoteResult.exceptionOrNull()?.message.orEmpty()
                // 若是伺服器明確回覆帳號密碼錯誤，直接回報，不誤走離線登入
                if (msg.contains("帳號或密碼錯誤") || msg.contains("401")) {
                    return Result.failure(IllegalArgumentException("帳號或密碼錯誤，請重新確認"))
                }
                return Result.failure(
                    IllegalStateException("無法連線網頁伺服器（$normalizedUrl）：$msg；若要離線操作請取消勾選「連線網頁同步」")
                )
            }
        }

        // 本機離線模式驗證（與網頁端預設測試帳號一致，方便田間無網路時使用）
        val offlineSession = when {
            cleanUser.equals("admin", ignoreCase = true) && password == "admin123" -> AuthSession(
                token = "",
                userId = "user-admin",
                username = "admin",
                displayName = "隊長（維護者）",
                role = UserRole.MAINTAINER,
                vehicleRole = VehicleRole.HARVESTER,
                groupId = "group-1",
                isOffline = true
            )
            cleanUser.equals("driver", ignoreCase = true) && password == "driver123" -> AuthSession(
                token = "",
                userId = "user-driver",
                username = "driver",
                displayName = "阿明（運穀車）",
                role = UserRole.USER,
                vehicleRole = VehicleRole.GRAIN_TRUCK,
                groupId = "group-1",
                isOffline = true
            )
            else -> return Result.failure(
                IllegalArgumentException("離線模式帳號或密碼錯誤（測試帳號：admin/admin123 或 driver/driver123）")
            )
        }

        prefs.saveSession(offlineSession)
        prefs.update(enabled = false, serverUrl = normalizedUrl)
        _syncStatus.value = SyncStatus(enabled = false, serverUrl = normalizedUrl, isConnected = false)
        return Result.success(offlineSession)
    }

    override suspend fun logout() {
        val cfg = prefs.settings.value
        val token = currentToken()
        if (cfg.enabled && token.isNotBlank()) {
            client.logout(cfg.serverUrl, token)
        }
        prefs.clearSession()
        _syncStatus.value = _syncStatus.value.copy(isConnected = false, lastError = null)
    }

    override suspend fun configureWebSync(enabled: Boolean, serverUrl: String): Result<Unit> {
        prefs.update(enabled, serverUrl)
        val current = prefs.settings.value
        _syncStatus.value = _syncStatus.value.copy(
            enabled = current.enabled,
            serverUrl = current.serverUrl,
            lastError = null
        )
        return if (current.enabled) {
            syncFromServerNow()
        } else {
            _syncStatus.value = _syncStatus.value.copy(isConnected = false, lastError = null)
            Result.success(Unit)
        }
    }

    override suspend fun syncFromServerNow(): Result<Unit> {
        val cfg = prefs.settings.value
        val token = currentToken()
        if (!cfg.enabled) return Result.success(Unit)
        if (token.isBlank()) {
            val err = IllegalStateException("目前為離線登入狀態，請先登出並勾選「連線網頁同步」重新登入")
            _syncStatus.value = _syncStatus.value.copy(
                enabled = true,
                isConnected = false,
                lastError = err.message
            )
            return Result.failure(err)
        }

        return syncMutex.withLock {
            val result = client.fetchSnapshot(cfg.serverUrl, token)
            result.fold(
                onSuccess = { snapshot ->
                    local.replaceAllFromRemote(snapshot)
                    prefs.authSession.value?.let { cur ->
                        val nextGroup = snapshot.currentUserGroupId
                        val nextVehRole = snapshot.currentUserVehicleRole ?: cur.vehicleRole
                        if (cur.groupId != nextGroup || cur.vehicleRole != nextVehRole) {
                            prefs.saveSession(cur.copy(groupId = nextGroup, vehicleRole = nextVehRole))
                        }
                    }
                    _syncStatus.value = SyncStatus(
                        enabled = true,
                        serverUrl = cfg.serverUrl,
                        isConnected = true,
                        lastSyncTimeMillis = System.currentTimeMillis(),
                        lastError = null
                    )
                    Result.success(Unit)
                },
                onFailure = { err ->
                    _syncStatus.value = _syncStatus.value.copy(
                        enabled = true,
                        serverUrl = cfg.serverUrl,
                        isConnected = false,
                        lastError = err.message ?: "無法連線至網頁伺服器"
                    )
                    Result.failure(err)
                }
            )
        }
    }

    override suspend fun upsertLandowner(landowner: Landowner): Landowner {
        if (!isCurrentMaintainer()) return landowner
        val saved = local.upsertLandowner(landowner)
        val cfg = prefs.settings.value
        val token = currentToken()
        if (cfg.enabled && token.isNotBlank()) {
            val res = client.upsertLandowner(cfg.serverUrl, token, saved)
            if (res.isSuccess) {
                syncFromServerNow()
                return res.getOrThrow()
            } else {
                _syncStatus.value = _syncStatus.value.copy(
                    isConnected = false,
                    lastError = res.exceptionOrNull()?.message ?: "推送地主資料至網頁伺服器失敗"
                )
            }
        }
        return saved
    }

    override suspend fun deleteLandowner(landownerId: String) {
        if (!isCurrentMaintainer()) return
        local.deleteLandowner(landownerId)
        pushAndRefresh { baseUrl, token -> client.deleteLandowner(baseUrl, token, landownerId) }
    }

    override suspend fun upsertField(field: FieldPlot) {
        if (!isCurrentMaintainer()) return
        val cfg = prefs.settings.value
        val token = currentToken()

        // 若已啟用網頁同步，先將本機新拍的現場照片自動壓縮並上傳至電腦伺服器，再把 /uploads/... 網址同步存檔
        val resolvedPhotoUris = if (cfg.enabled && token.isNotBlank() && field.photoUris.isNotEmpty()) {
            field.photoUris.map { uri ->
                if (uri.startsWith("/uploads/") || uri.startsWith("http://") || uri.startsWith("https://")) {
                    uri
                } else {
                    val file = File(uri)
                    val bytes = ExternalIntents.compressImageToJpegBytes(file)
                    if (bytes != null) {
                        val uploaded = client.uploadPhoto(cfg.serverUrl, token, bytes)
                        uploaded.getOrElse { uri }
                    } else {
                        uri
                    }
                }
            }
        } else {
            field.photoUris
        }

        val finalField = field.copy(photoUris = resolvedPhotoUris)
        local.upsertField(finalField)
        pushAndRefresh { baseUrl, tok -> client.upsertField(baseUrl, tok, finalField) }
    }

    override suspend fun deleteField(fieldId: String) {
        if (!isCurrentMaintainer()) return
        local.deleteField(fieldId)
        pushAndRefresh { baseUrl, token -> client.deleteField(baseUrl, token, fieldId) }
    }

    override suspend fun addTasksForDate(
        fieldIds: List<String>,
        date: String,
        cropSeason: String,
        workType: WorkType,
        groupId: String?
    ) {
        if (!isCurrentMaintainer()) return
        val cfg = prefs.settings.value
        val token = currentToken()
        if (cfg.enabled && token.isNotBlank()) {
            val res = client.addTasksBatch(cfg.serverUrl, token, fieldIds, date, cropSeason, workType, groupId)
            if (res.isSuccess) {
                syncFromServerNow()
                return
            }
        }
        local.addTasksForDate(fieldIds, date, cropSeason, workType, groupId)
    }

    override suspend fun updateTaskStatus(
        taskId: String,
        newStatus: TaskStatus,
        actorVehicleId: String?,
        actorVehicleName: String?
    ) {
        local.updateTaskStatus(taskId, newStatus, actorVehicleId, actorVehicleName)
        pushAndRefresh { baseUrl, token ->
            client.updateTaskStatus(baseUrl, token, taskId, newStatus, actorVehicleId, actorVehicleName)
        }
    }

    override suspend fun updateTaskOrder(orderedTaskIds: List<String>) {
        if (!isCurrentMaintainer()) return
        local.updateTaskOrder(orderedTaskIds)
        pushAndRefresh { baseUrl, token -> client.updateTaskOrder(baseUrl, token, orderedTaskIds) }
    }

    override suspend fun deleteTask(taskId: String) {
        if (!isCurrentMaintainer()) return
        local.deleteTask(taskId)
        pushAndRefresh { baseUrl, token -> client.deleteTask(baseUrl, token, taskId) }
    }

    override suspend fun requestGrainPickup(
        taskId: String?,
        fieldId: String,
        requesterVehicleName: String,
        note: String,
        groupId: String?,
        urgency: PickupUrgency
    ): String {
        val cfg = prefs.settings.value
        val token = currentToken()
        val resolvedGroup = groupId ?: prefs.authSession.value?.groupId
        if (cfg.enabled && token.isNotBlank()) {
            val remoteRes = client.createPickup(
                baseUrl = cfg.serverUrl,
                token = token,
                taskId = taskId,
                fieldId = fieldId,
                requesterVehicleName = requesterVehicleName,
                note = note,
                groupId = resolvedGroup,
                urgency = urgency
            )
            if (remoteRes.isSuccess) {
                syncFromServerNow()
                return remoteRes.getOrThrow()
            }
        }
        return local.requestGrainPickup(taskId, fieldId, requesterVehicleName, note, resolvedGroup, urgency)
    }

    override suspend fun updatePickupStatus(
        requestId: String,
        status: PickupStatus,
        carrierVehicleName: String?
    ) {
        local.updatePickupStatus(requestId, status, carrierVehicleName)
        pushAndRefresh { baseUrl, token ->
            client.updatePickupStatus(baseUrl, token, requestId, status, carrierVehicleName)
        }
    }

    override suspend fun upsertSelfVehicle(
        displayName: String,
        role: VehicleRole,
        isSharingLocation: Boolean
    ) {
        local.upsertSelfVehicle(displayName, role, isSharingLocation)
        val self = local.getSelfVehicleOnce() ?: return
        pushAndRefresh { baseUrl, token -> client.upsertVehicle(baseUrl, token, self) }
    }

    override suspend fun updateSelfLocation(lat: Double, lng: Double) {
        local.updateSelfLocation(lat, lng)
        val cfg = prefs.settings.value
        val token = currentToken()
        if (cfg.enabled && token.isNotBlank()) {
            val self = local.getSelfVehicleOnce() ?: return
            client.upsertVehicle(cfg.serverUrl, token, self)
        }
    }

    override suspend fun seedTaiwanDemoDataIfEmpty(forceReset: Boolean) {
        val cfg = prefs.settings.value
        val token = currentToken()
        // 啟用網頁同步模式時，完全以網頁伺服器資料為準，不自動塞本機假農地造成兩邊資料不一致
        if (cfg.enabled) {
            if (token.isNotBlank()) {
                if (forceReset && isCurrentMaintainer()) {
                    client.resetDemo(cfg.serverUrl, token)
                }
                syncFromServerNow()
            }
            return
        }
        if (!forceReset && prefs.isDemoSeeded()) return
        local.seedTaiwanDemoDataIfEmpty(forceReset)
        prefs.markDemoSeeded()
    }

    override suspend fun stepSimulatedVehicles() {
        if (!isCurrentMaintainer()) return
        val cfg = prefs.settings.value
        val token = currentToken()
        if (cfg.enabled && token.isNotBlank()) {
            val res = client.stepSimVehicles(cfg.serverUrl, token)
            if (res.isSuccess) {
                syncFromServerNow()
                return
            }
        }
        local.stepSimulatedVehicles()
    }

    override suspend fun triggerSimulatedPickupRequest(): String? {
        val cfg = prefs.settings.value
        val token = currentToken()
        if (cfg.enabled && token.isNotBlank()) {
            val res = client.createPickup(
                baseUrl = cfg.serverUrl,
                token = token,
                taskId = null,
                fieldId = "demo-field-2",
                requesterVehicleName = "1號割稻機",
                note = "穀槽快滿了，請準備進來接穀！",
                groupId = prefs.authSession.value?.groupId ?: "group-1",
                urgency = PickupUrgency.FULL
            )
            if (res.isSuccess) {
                syncFromServerNow()
                return res.getOrNull()
            }
        }
        return local.triggerSimulatedPickupRequest()
    }

    private suspend fun pushAndRefresh(action: suspend (String, String) -> Result<*>) {
        val cfg = prefs.settings.value
        val token = currentToken()
        if (!cfg.enabled || token.isBlank()) return
        val res = action(cfg.serverUrl, token)
        if (res.isSuccess) {
            syncFromServerNow()
        } else {
            _syncStatus.value = _syncStatus.value.copy(
                isConnected = false,
                lastError = res.exceptionOrNull()?.message ?: "推送至網頁伺服器失敗"
            )
        }
    }
}
