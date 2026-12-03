package com.farmnav.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.farmnav.app.data.model.ActivePickupBanner
import com.farmnav.app.data.model.AuthSession
import com.farmnav.app.data.model.FieldPlot
import com.farmnav.app.data.model.Landowner
import com.farmnav.app.data.model.LatLngPoint
import com.farmnav.app.data.model.PickupStatus
import com.farmnav.app.data.model.PickupUrgency
import com.farmnav.app.data.model.ScheduleItemWithField
import com.farmnav.app.data.model.ScheduleTask
import com.farmnav.app.data.model.TaskStatus
import com.farmnav.app.data.model.TeamGroup
import com.farmnav.app.data.model.TeamVehicle
import com.farmnav.app.data.model.VehicleRole
import com.farmnav.app.data.model.WorkType
import com.farmnav.app.data.remote.SyncStatus
import com.farmnav.app.data.repository.FarmNavRepository
import com.farmnav.app.domain.GeoUtils
import com.farmnav.app.location.LocationTracker
import com.farmnav.app.location.VoiceAnnouncer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.UUID

data class FarmUiState(
    val groups: List<TeamGroup> = emptyList(),
    val landowners: List<Landowner> = emptyList(),
    val fields: List<FieldPlot> = emptyList(),
    val selectedDate: LocalDate = LocalDate.now(),
    val workTypeFilter: WorkType? = null,
    val groupFilterId: String? = null,
    val scheduleItems: List<ScheduleItemWithField> = emptyList(),
    val allTasksForToday: List<ScheduleTask> = emptyList(),
    val allTodayItemsWithField: List<ScheduleItemWithField> = emptyList(),
    val activePickups: List<ActivePickupBanner> = emptyList(),
    val vehicles: List<TeamVehicle> = emptyList(),
    val selfVehicle: TeamVehicle? = null,
    val isSimMoving: Boolean = false,
    val authSession: AuthSession? = null,
    val voiceAlertEnabled: Boolean = true,
    val isLoggingIn: Boolean = false,
    val loginError: String? = null,
    val syncStatus: SyncStatus = SyncStatus(),
    val statusMessage: String? = null
) {
    val isMaintainer: Boolean get() = authSession?.isMaintainer == true
    val myGroupId: String? get() = authSession?.groupId
    val myGroup: TeamGroup? get() = groups.firstOrNull { it.id == myGroupId }
}

@OptIn(ExperimentalCoroutinesApi::class)
class FarmNavViewModel(
    private val repository: FarmNavRepository,
    private val locationTracker: LocationTracker,
    private val voiceAnnouncer: VoiceAnnouncer? = null
) : ViewModel() {

    private val _selectedDate = MutableStateFlow(LocalDate.now())
    private val _workTypeFilter = MutableStateFlow<WorkType?>(null)
    private val _groupFilterId = MutableStateFlow<String?>(null)
    private val _isSimMoving = MutableStateFlow(false)
    private val _statusMessage = MutableStateFlow<String?>(null)
    private val _isLoggingIn = MutableStateFlow(false)
    private val _loginError = MutableStateFlow<String?>(null)

    private var simJob: Job? = null
    private val announcedPickupIds = mutableSetOf<String>()
    private val nearFieldSinceMs = mutableMapOf<String, Long>()

    private val groupsFlow = repository.observeGroups()
    private val landownersFlow = repository.observeLandowners()
    private val fieldsFlow = repository.observeFields()
    private val vehiclesFlow = repository.observeVehicles()
    private val activePickupsFlow = repository.observeActivePickups()
    private val authSessionFlow = repository.observeAuthSession()
    private val voiceEnabledFlow = repository.observeVoiceAlertEnabled()
    private val syncStatusFlow = repository.observeSyncStatus()
    private val tasksForSelectedDateFlow = _selectedDate.flatMapLatest { date ->
        repository.observeTasksByDate(date.toString())
    }
    private val todayTasksFlow = repository.observeTasksByDate(LocalDate.now().toString())

    val uiState: StateFlow<FarmUiState> = combine(
        combine(groupsFlow, landownersFlow, fieldsFlow, tasksForSelectedDateFlow, todayTasksFlow) { groups, landowners, fields, tasks, todayTasks ->
            Quint(groups, landowners, fields, tasks, todayTasks)
        },
        combine(activePickupsFlow, vehiclesFlow, _selectedDate, _workTypeFilter, _groupFilterId) { pickups, vehicles, date, filter, groupFilter ->
            Quint(pickups, vehicles, date, filter, groupFilter)
        },
        combine(_isSimMoving, _statusMessage, syncStatusFlow, voiceEnabledFlow) { simMoving, msg, syncStatus, voice ->
            Quad(simMoving, msg, syncStatus, voice)
        },
        combine(authSessionFlow, _isLoggingIn, _loginError) { session, loading, err ->
            Triple(session, loading, err)
        }
    ) { (groups, landowners, fields, tasks, todayTasks), (pickups, vehicles, date, filter, groupFilter), (simMoving, msg, syncStatus, voice), (session, loading, loginErr) ->
        val fieldMap = fields.associateBy { it.id }
        val groupMap = groups.associateBy { it.id }
        val selfVehicle = vehicles.firstOrNull { it.isLocalSelf }
        val isMaintainer = session?.isMaintainer == true
        val myGroupId = session?.groupId

        // 一般使用者嚴格隔離：只顯示自己同組的載穀呼叫，不互相干擾
        val scopedPickups = pickups.filter { req ->
            if (isMaintainer || myGroupId == null || req.groupId == null) true
            else req.groupId == myGroupId
        }

        val activeBanners = scopedPickups.mapNotNull { req ->
            fieldMap[req.fieldId]?.let { field ->
                ActivePickupBanner(req, field, groupMap[req.groupId])
            }
        }

        // 一般使用者只顯示自己所屬群組的排程清單；維護者可篩選各組
        val groupFilteredTasks = when {
            !isMaintainer && myGroupId != null -> tasks.filter { it.groupId == myGroupId }
            isMaintainer && groupFilter != null -> tasks.filter { it.groupId == groupFilter }
            else -> tasks
        }

        val filteredTasks = if (filter == null) groupFilteredTasks else groupFilteredTasks.filter { it.workType == filter }
        val scheduleItems = filteredTasks.mapNotNull { task ->
            val field = fieldMap[task.fieldId] ?: return@mapNotNull null
            val activePickup = scopedPickups.firstOrNull { it.taskId == task.id || it.fieldId == field.id }
            val dist = selfVehicle?.let { sv ->
                GeoUtils.distanceKm(sv.lat, sv.lng, field.entryLat, field.entryLng)
            }
            ScheduleItemWithField(
                task = task,
                field = field,
                group = groupMap[task.groupId],
                activePickup = activePickup,
                distanceKm = dist
            )
        }

        // 地圖上需要全部組別的今日排程來畫出「各組專屬顏色的預定排程路徑」
        val allTodayItems = todayTasks.mapNotNull { task ->
            val field = fieldMap[task.fieldId] ?: return@mapNotNull null
            ScheduleItemWithField(
                task = task,
                field = field,
                group = groupMap[task.groupId],
                activePickup = pickups.firstOrNull { it.taskId == task.id || it.fieldId == field.id }
            )
        }

        FarmUiState(
            groups = groups,
            landowners = landowners,
            fields = fields,
            selectedDate = date,
            workTypeFilter = filter,
            groupFilterId = groupFilter,
            scheduleItems = scheduleItems,
            allTasksForToday = todayTasks,
            allTodayItemsWithField = allTodayItems,
            activePickups = activeBanners,
            vehicles = vehicles,
            selfVehicle = selfVehicle,
            isSimMoving = simMoving,
            authSession = session,
            voiceAlertEnabled = voice,
            isLoggingIn = loading,
            loginError = loginErr,
            syncStatus = syncStatus,
            statusMessage = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = FarmUiState()
    )

    init {
        viewModelScope.launch {
            repository.seedTaiwanDemoDataIfEmpty(forceReset = false)
        }
        // 開啟網頁同步且已登入時，每 3 秒自動從網頁後台拉取最新編輯與載穀呼叫
        viewModelScope.launch {
            while (isActive) {
                val state = uiState.value
                if (state.authSession != null && state.syncStatus.enabled) {
                    repository.syncFromServerNow()
                }
                delay(3_000L)
            }
        }
        // 監聽新的同組載穀呼叫，自動觸發免費內建中文語音播報（TTS）
        viewModelScope.launch {
            uiState.collect { state ->
                if (state.authSession == null || !state.voiceAlertEnabled) return@collect
                state.activePickups
                    .filter { it.request.status == PickupStatus.WAITING }
                    .forEach { banner ->
                        val announceKey = "${banner.request.id}_${banner.request.urgency.name}"
                        if (announcedPickupIds.add(announceKey)) {
                            val groupText = banner.group?.name?.let { "$it，" } ?: ""
                            val msg = if (banner.request.urgency == PickupUrgency.ALMOST_FULL) {
                                "注意！${groupText}${banner.request.requesterVehicleName}在${banner.field.name}快滿了，請準備出發。"
                            } else {
                                "緊急通知！${groupText}${banner.request.requesterVehicleName}在${banner.field.name}已經滿了，請馬上前往接穀！"
                            }
                            voiceAnnouncer?.speak(msg)
                        }
                    }
            }
        }
        // 現場司機自動開始作業：今日排程中任何待作業農地，只要在 120 公尺內停留滿 3 分鐘，即自動切為「作業中」
        viewModelScope.launch {
            while (isActive) {
                evaluateAutoStartNearbyTasks()
                delay(15_000L)
            }
        }
    }

    private suspend fun evaluateAutoStartNearbyTasks() {
        val state = uiState.value
        val session = state.authSession ?: run {
            nearFieldSinceMs.clear()
            return
        }
        if (session.isMaintainer) {
            nearFieldSinceMs.clear()
            return
        }
        val self = state.selfVehicle ?: return
        if (!self.isOnline || !self.isSharingLocation) return

        val now = System.currentTimeMillis()
        val pendingToday = state.allTodayItemsWithField.filter { item ->
            item.task.status == TaskStatus.PENDING &&
                (session.groupId == null || item.task.groupId == null || item.task.groupId == session.groupId)
        }
        val activeIds = pendingToday.map { it.task.id }.toSet()
        nearFieldSinceMs.keys.retainAll(activeIds)

        for (item in pendingToday) {
            val distMeters = GeoUtils.distanceToFieldMeters(self.lat, self.lng, item.field)
            if (distMeters <= AUTO_START_RADIUS_METERS) {
                val firstSeen = nearFieldSinceMs.getOrPut(item.task.id) { now }
                if (now - firstSeen >= AUTO_START_DWELL_MS) {
                    nearFieldSinceMs.remove(item.task.id)
                    repository.updateTaskStatus(
                        taskId = item.task.id,
                        newStatus = TaskStatus.IN_PROGRESS,
                        actorVehicleId = self.id,
                        actorVehicleName = self.displayName
                    )
                    _statusMessage.value = "已偵測停留在「${item.field.name}」滿 3 分鐘，自動開始作業"
                }
            } else {
                nearFieldSinceMs.remove(item.task.id)
            }
        }
    }

    fun setVoiceAlertEnabled(enabled: Boolean) {
        repository.setVoiceAlertEnabled(enabled)
        _statusMessage.value = if (enabled) "已開啟中文語音播報" else "已靜音語音播報"
    }

    fun testVoiceAnnouncement() {
        voiceAnnouncer?.speak("測試語音播報成功！收到同組載穀呼叫時，系統會自動大聲提醒您。")
        _statusMessage.value = "已播放語音測試"
    }

    fun announceSpeech(message: String) {
        if (message.isNotBlank()) {
            voiceAnnouncer?.speak(message)
        }
    }

    fun setGroupFilter(groupId: String?) {
        _groupFilterId.value = groupId
    }

    fun login(username: String, password: String, serverUrl: String, enableWebSync: Boolean) {
        viewModelScope.launch {
            _isLoggingIn.value = true
            _loginError.value = null
            val result = repository.login(username, password, serverUrl, enableWebSync)
            _isLoggingIn.value = false
            result.fold(
                onSuccess = { session ->
                    _statusMessage.value = "歡迎登入：${session.displayName}（${session.role.label}）"
                },
                onFailure = { err ->
                    _loginError.value = err.message ?: "登入失敗，請確認帳號密碼"
                }
            )
        }
    }

    fun logout() {
        viewModelScope.launch {
            simJob?.cancel()
            _isSimMoving.value = false
            announcedPickupIds.clear()
            nearFieldSinceMs.clear()
            repository.logout()
            _loginError.value = null
            _statusMessage.value = "已登出帳號"
        }
    }

    fun configureWebSync(enabled: Boolean, serverUrl: String) {
        viewModelScope.launch {
            val result = repository.configureWebSync(enabled, serverUrl)
            _statusMessage.value = when {
                !enabled -> "已切換回本機離線模式"
                result.isSuccess -> "已成功連線網頁後台並完成同步！"
                else -> "連線網頁失敗：${result.exceptionOrNull()?.message ?: "請確認電腦已啟動伺服器"}"
            }
        }
    }

    fun syncNow() {
        viewModelScope.launch {
            val result = repository.syncFromServerNow()
            _statusMessage.value = if (result.isSuccess) {
                "已與網頁後台完成雙向同步"
            } else {
                "同步失敗：${result.exceptionOrNull()?.message ?: "請確認網址與網路"}"
            }
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun observeFieldById(fieldId: String): Flow<FieldPlot?> = repository.observeField(fieldId)

    fun observeFieldHistory(fieldId: String): Flow<List<ScheduleTask>> = repository.observeTasksByField(fieldId)

    fun selectDate(date: LocalDate) {
        _selectedDate.value = date
    }

    fun shiftDate(days: Long) {
        _selectedDate.value = _selectedDate.value.plusDays(days)
    }

    fun setWorkTypeFilter(workType: WorkType?) {
        _workTypeFilter.value = workType
    }

    fun saveLandowner(
        existingId: String?,
        name: String,
        phone: String,
        onSaved: (Landowner) -> Unit = {}
    ) {
        val cleanName = name.trim()
        if (cleanName.isBlank()) {
            _statusMessage.value = "請輸入地主姓名"
            return
        }
        viewModelScope.launch {
            val saved = repository.upsertLandowner(
                Landowner(
                    id = existingId ?: UUID.randomUUID().toString(),
                    name = cleanName,
                    phone = phone.trim(),
                    updatedAt = System.currentTimeMillis()
                )
            )
            _statusMessage.value = if (existingId == null) {
                "已新增地主「${saved.name}」"
            } else {
                "已更新地主「${saved.name}」並同步名下農地"
            }
            onSaved(saved)
        }
    }

    fun deleteLandowner(landownerId: String) {
        viewModelScope.launch {
            repository.deleteLandowner(landownerId)
            _statusMessage.value = "已移除地主資料（原農地仍保留）"
        }
    }

    fun nextAutoFieldNameForOwner(
        landownerId: String?,
        ownerName: String,
        extraExistingNames: Set<String> = emptySet()
    ): String {
        val cleanName = ownerName.trim()
        if (cleanName.isBlank()) return ""
        val ownerFields = uiState.value.fields.filter { f ->
            (!landownerId.isNullOrBlank() && f.landownerId == landownerId) ||
                f.ownerName.trim().equals(cleanName, ignoreCase = true)
        }
        val usedNames = ownerFields.map { it.name.trim() }.toSet() + extraExistingNames
        var idx = ownerFields.size + 1
        while (usedNames.contains("$cleanName-$idx")) {
            idx++
        }
        return "$cleanName-$idx"
    }

    fun saveField(
        existingId: String?,
        name: String,
        landownerId: String? = null,
        ownerName: String,
        ownerPhone: String,
        entryLat: Double,
        entryLng: Double,
        polygon: List<LatLngPoint>,
        areaFen: Double,
        isAreaAutoCalculated: Boolean,
        notes: String,
        photoUris: List<String>,
        onSaved: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            val id = existingId ?: UUID.randomUUID().toString()
            val field = FieldPlot(
                id = id,
                name = name.trim().ifBlank { "未命名農地" },
                landownerId = landownerId?.ifBlank { null },
                ownerName = ownerName.trim(),
                ownerPhone = ownerPhone.trim(),
                entryLat = entryLat,
                entryLng = entryLng,
                polygon = polygon,
                areaFen = areaFen,
                isAreaAutoCalculated = isAreaAutoCalculated,
                notes = notes.trim(),
                photoUris = photoUris,
                updatedAt = System.currentTimeMillis()
            )
            repository.upsertField(field)
            _statusMessage.value = "已儲存農地「${field.name}」"
            onSaved(id)
        }
    }

    fun deleteField(fieldId: String, onDeleted: () -> Unit = {}) {
        viewModelScope.launch {
            repository.deleteField(fieldId)
            _statusMessage.value = "已刪除農地與相關排程"
            onDeleted()
        }
    }

    fun addFieldsToSchedule(
        fieldIds: List<String>,
        date: LocalDate = _selectedDate.value,
        cropSeason: String = defaultCropSeason(date),
        workType: WorkType,
        groupId: String? = uiState.value.myGroupId
    ) {
        if (fieldIds.isEmpty()) return
        viewModelScope.launch {
            repository.addTasksForDate(
                fieldIds = fieldIds,
                date = date.toString(),
                cropSeason = cropSeason,
                workType = workType,
                groupId = groupId
            )
            _statusMessage.value = "已加入 ${fieldIds.size} 塊農地至 $date 排程"
        }
    }

    fun updateTaskStatus(taskId: String, newStatus: TaskStatus) {
        viewModelScope.launch {
            val actor = uiState.value.authSession?.displayName
                ?: uiState.value.selfVehicle?.displayName
                ?: "本機農機"
            repository.updateTaskStatus(
                taskId = taskId,
                newStatus = newStatus,
                actorVehicleId = uiState.value.selfVehicle?.id,
                actorVehicleName = actor
            )
            _statusMessage.value = "排程狀態已更新為「${newStatus.label}」"
        }
    }

    fun deleteTask(taskId: String) {
        viewModelScope.launch {
            repository.deleteTask(taskId)
            _statusMessage.value = "已移除此筆排程"
        }
    }

    fun moveTask(fromIndex: Int, toIndex: Int) {
        val current = uiState.value.scheduleItems
        if (fromIndex !in current.indices || toIndex !in current.indices || fromIndex == toIndex) return
        val mutable = current.map { it.task.id }.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        viewModelScope.launch {
            repository.updateTaskOrder(mutable)
        }
    }

    fun sortScheduleByDistance(
        startFromFirstItem: Boolean = true,
        preferSameOwner: Boolean = true
    ) {
        viewModelScope.launch {
            val items = uiState.value.scheduleItems
            if (items.size <= 1) {
                _statusMessage.value = "排程至少需要 2 塊農地才能規劃最短路線"
                return@launch
            }
            var originLat: Double? = null
            var originLng: Double? = null
            if (!startFromFirstItem) {
                val liveLoc = locationTracker.getCurrentLocationOrNull()
                val self = uiState.value.selfVehicle
                originLat = liveLoc?.lat ?: self?.lat ?: 23.7965
                originLng = liveLoc?.lng ?: self?.lng ?: 120.4640
                if (liveLoc != null) {
                    repository.updateSelfLocation(liveLoc.lat, liveLoc.lng)
                }
            }
            val result = GeoUtils.optimizeShortestRoute(
                items = items,
                startFromFirstItem = startFromFirstItem,
                originLat = originLat,
                originLng = originLng,
                preferSameOwner = preferSameOwner
            )
            repository.updateTaskOrder(result.orderedItems.map { it.task.id })
            val savedKm = result.beforeKm - result.afterKm
            _statusMessage.value = if (savedKm >= 0.05) {
                String.format(
                    java.util.Locale.TAIWAN,
                    "已排好最短路線！總移動距離由 %.1f 公里縮短為 %.1f 公里",
                    result.beforeKm,
                    result.afterKm
                )
            } else {
                String.format(
                    java.util.Locale.TAIWAN,
                    "已是最佳最短路線！（預估總移動 %.1f 公里）",
                    result.afterKm
                )
            }
        }
    }

    fun requestGrainPickup(
        taskId: String?,
        fieldId: String,
        urgency: PickupUrgency = PickupUrgency.FULL,
        note: String = ""
    ) {
        viewModelScope.launch {
            val requester = uiState.value.authSession?.displayName
                ?: uiState.value.selfVehicle?.displayName
                ?: "本機割稻機"
            val defaultNote = if (urgency == PickupUrgency.ALMOST_FULL) {
                "穀槽快滿了，請先準備出發"
            } else {
                "穀槽滿了！請馬上過來接穀"
            }
            repository.requestGrainPickup(
                taskId = taskId,
                fieldId = fieldId,
                requesterVehicleName = requester,
                note = note.ifBlank { defaultNote },
                groupId = uiState.value.myGroupId,
                urgency = urgency
            )
            _statusMessage.value = if (urgency == PickupUrgency.ALMOST_FULL) {
                "已通知同組運穀車「快滿了（先準備）」！"
            } else {
                "已緊急呼叫同組運穀車「滿了！馬上來」！"
            }
        }
    }

    fun acceptGrainPickup(requestId: String) {
        viewModelScope.launch {
            val carrier = uiState.value.authSession?.displayName
                ?: uiState.value.selfVehicle?.displayName
                ?: "本機運穀車"
            repository.updatePickupStatus(
                requestId = requestId,
                status = PickupStatus.EN_ROUTE,
                carrierVehicleName = carrier
            )
            _statusMessage.value = "已回報「我出發接穀中」"
        }
    }

    fun completeGrainPickup(requestId: String) {
        viewModelScope.launch {
            val carrier = uiState.value.authSession?.displayName ?: uiState.value.selfVehicle?.displayName
            repository.updatePickupStatus(
                requestId = requestId,
                status = PickupStatus.DONE,
                carrierVehicleName = carrier
            )
            _statusMessage.value = "已回報「載好了」"
        }
    }

    fun updateSelfVehicleProfile(displayName: String, role: VehicleRole, isSharing: Boolean) {
        viewModelScope.launch {
            repository.upsertSelfVehicle(
                displayName = displayName.trim().ifBlank { "我的農機" },
                role = role,
                isSharingLocation = isSharing
            )
            _statusMessage.value = "已更新車輛設定（${role.label}）"
        }
    }

    suspend fun fetchCurrentGpsOrFallback(): LatLngPoint {
        val live = locationTracker.getCurrentLocationOrNull()
        if (live != null) {
            repository.updateSelfLocation(live.lat, live.lng)
            return live
        }
        val self = uiState.value.selfVehicle
        return if (self != null) {
            LatLngPoint(self.lat, self.lng)
        } else {
            LatLngPoint(23.7975, 120.4640)
        }
    }

    fun toggleSimulatedVehicleMovement(enabled: Boolean) {
        _isSimMoving.value = enabled
        simJob?.cancel()
        if (enabled) {
            simJob = viewModelScope.launch {
                while (isActive) {
                    repository.stepSimulatedVehicles()
                    delay(2_500L)
                }
            }
            _statusMessage.value = "已啟動多農機即時移動模擬（每 2.5 秒更新）"
        } else {
            _statusMessage.value = "已停止模擬農機移動"
        }
    }

    fun triggerSimulatedPickup() {
        viewModelScope.launch {
            repository.triggerSimulatedPickupRequest()
            _statusMessage.value = "已模擬同組割稻機發出載穀呼叫！"
        }
    }

    fun resetTaiwanDemoData() {
        viewModelScope.launch {
            repository.seedTaiwanDemoDataIfEmpty(forceReset = true)
            _selectedDate.value = LocalDate.now()
            _statusMessage.value = "已重設台灣農地範例資料與模擬團隊"
        }
    }

    override fun onCleared() {
        super.onCleared()
        simJob?.cancel()
    }

    companion object {
        private const val AUTO_START_RADIUS_METERS = 120.0
        private const val AUTO_START_DWELL_MS = 3 * 60 * 1000L

        fun defaultCropSeason(date: LocalDate): String {
            val half = if (date.monthValue <= 6) "一期稻" else "二期稻"
            return "${date.year} $half"
        }

        fun factory(
            repository: FarmNavRepository,
            locationTracker: LocationTracker,
            voiceAnnouncer: VoiceAnnouncer
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return FarmNavViewModel(repository, locationTracker, voiceAnnouncer) as T
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
private data class Quint<A, B, C, D, E>(val first: A, val second: B, val third: C, val fourth: D, val fifth: E)
