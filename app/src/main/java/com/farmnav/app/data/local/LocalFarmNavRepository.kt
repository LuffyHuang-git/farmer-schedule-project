package com.farmnav.app.data.local

import com.farmnav.app.data.model.FieldPlot
import com.farmnav.app.data.model.GrainPickupRequest
import com.farmnav.app.data.model.Landowner
import com.farmnav.app.data.model.LatLngPoint
import com.farmnav.app.data.model.ModelJsonCodec
import com.farmnav.app.data.model.PickupStatus
import com.farmnav.app.data.model.PickupUrgency
import com.farmnav.app.data.model.ScheduleTask
import com.farmnav.app.data.model.TaskStatus
import com.farmnav.app.data.model.TeamGroup
import com.farmnav.app.data.model.TeamVehicle
import com.farmnav.app.data.model.VehicleRole
import com.farmnav.app.data.model.WorkType
import com.farmnav.app.data.remote.RemoteSnapshot
import com.farmnav.app.data.repository.FarmNavRepository
import com.farmnav.app.domain.GeoUtils
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

class LocalFarmNavRepository(
    private val db: FarmNavDatabase
) : FarmNavRepository {

    private var simTick = 0

    override fun observeGroups(): Flow<List<TeamGroup>> =
        db.teamGroupDao().observeAll().map { list -> list.map { it.toDomain() } }

    override fun observeLandowners(): Flow<List<Landowner>> =
        db.landownerDao().observeAll().map { list -> list.map { it.toDomain() } }

    override fun observeFields(): Flow<List<FieldPlot>> =
        db.fieldPlotDao().observeAll().map { list -> list.map { it.toDomain() } }

    override fun observeField(fieldId: String): Flow<FieldPlot?> =
        db.fieldPlotDao().observeById(fieldId).map { it?.toDomain() }

    override fun observeTasksByDate(date: String): Flow<List<ScheduleTask>> =
        db.scheduleTaskDao().observeByDate(date).map { list -> list.map { it.toDomain() } }

    override fun observeTasksByField(fieldId: String): Flow<List<ScheduleTask>> =
        db.scheduleTaskDao().observeByField(fieldId).map { list -> list.map { it.toDomain() } }

    override fun observeActivePickups(): Flow<List<GrainPickupRequest>> =
        db.grainPickupDao().observeActive().map { list -> list.map { it.toDomain() } }

    override fun observeAllPickups(): Flow<List<GrainPickupRequest>> =
        db.grainPickupDao().observeAll().map { list -> list.map { it.toDomain() } }

    override fun observeVehicles(): Flow<List<TeamVehicle>> =
        db.teamVehicleDao().observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun upsertLandowner(landowner: Landowner): Landowner {
        val now = System.currentTimeMillis()
        val clean = landowner.copy(
            id = landowner.id.ifBlank { UUID.randomUUID().toString() },
            name = landowner.name.trim().ifBlank { "未命名地主" },
            phone = landowner.phone.trim(),
            updatedAt = now
        )
        db.withTransaction {
            db.landownerDao().upsert(clean.toEntity())
            db.fieldPlotDao().updateOwnerInfoForLandowner(clean.id, clean.name, clean.phone, now)
        }
        return clean
    }

    override suspend fun deleteLandowner(landownerId: String) {
        db.withTransaction {
            db.fieldPlotDao().clearLandownerId(landownerId)
            db.landownerDao().deleteById(landownerId)
        }
    }

    override suspend fun upsertField(field: FieldPlot) {
        val now = System.currentTimeMillis()
        var resolvedLandownerId = field.landownerId
        var resolvedOwnerName = field.ownerName.trim()
        var resolvedOwnerPhone = field.ownerPhone.trim()

        if (!resolvedLandownerId.isNullOrBlank()) {
            val existingOwner = db.landownerDao().getByIdOnce(resolvedLandownerId)
            if (existingOwner != null) {
                if (resolvedOwnerName.isBlank()) resolvedOwnerName = existingOwner.name
                if (resolvedOwnerPhone.isBlank()) resolvedOwnerPhone = existingOwner.phone
            }
        } else if (resolvedOwnerName.isNotBlank()) {
            val found = db.landownerDao().findByNameOnce(resolvedOwnerName)
            if (found != null) {
                resolvedLandownerId = found.id
                if (resolvedOwnerPhone.isBlank()) resolvedOwnerPhone = found.phone
            } else {
                val created = LandownerEntity(
                    id = UUID.randomUUID().toString(),
                    name = resolvedOwnerName,
                    phone = resolvedOwnerPhone,
                    updatedAt = now
                )
                db.landownerDao().upsert(created)
                resolvedLandownerId = created.id
            }
        }

        val finalField = field.copy(
            landownerId = resolvedLandownerId,
            ownerName = resolvedOwnerName,
            ownerPhone = resolvedOwnerPhone,
            updatedAt = now
        )
        db.fieldPlotDao().upsert(finalField.toEntity())
    }

    override suspend fun deleteField(fieldId: String) {
        db.grainPickupDao().deleteByFieldId(fieldId)
        db.scheduleTaskDao().deleteByFieldId(fieldId)
        db.fieldPlotDao().deleteById(fieldId)
    }

    override suspend fun addTasksForDate(
        fieldIds: List<String>,
        date: String,
        cropSeason: String,
        workType: WorkType,
        groupId: String?
    ) {
        val existing = db.scheduleTaskDao().getByDateOnce(date)
        var nextOrder = (existing.maxOfOrNull { it.sortOrder } ?: -1) + 1
        val now = System.currentTimeMillis()
        val entities = fieldIds.map { fid ->
            ScheduleTaskEntity(
                id = UUID.randomUUID().toString(),
                fieldId = fid,
                groupId = groupId,
                scheduledDate = date,
                cropSeason = cropSeason,
                workType = workType.name,
                sortOrder = nextOrder++,
                status = TaskStatus.PENDING.name,
                assignedVehicleId = null,
                assignedVehicleName = null,
                completedAt = null,
                completedByName = null,
                updatedAt = now
            )
        }
        db.scheduleTaskDao().upsertAll(entities)
    }

    override suspend fun updateTaskStatus(
        taskId: String,
        newStatus: TaskStatus,
        actorVehicleId: String?,
        actorVehicleName: String?
    ) {
        val existing = db.scheduleTaskDao().getByIdOnce(taskId) ?: return
        val now = System.currentTimeMillis()
        val updated = existing.copy(
            status = newStatus.name,
            assignedVehicleId = when (newStatus) {
                TaskStatus.IN_PROGRESS -> actorVehicleId ?: existing.assignedVehicleId
                TaskStatus.COMPLETED -> actorVehicleId ?: existing.assignedVehicleId
                TaskStatus.PENDING -> null
            },
            assignedVehicleName = when (newStatus) {
                TaskStatus.IN_PROGRESS -> actorVehicleName ?: existing.assignedVehicleName
                TaskStatus.COMPLETED -> actorVehicleName ?: existing.assignedVehicleName
                TaskStatus.PENDING -> null
            },
            completedAt = if (newStatus == TaskStatus.COMPLETED) now else null,
            completedByName = if (newStatus == TaskStatus.COMPLETED) actorVehicleName else null,
            updatedAt = now
        )
        db.scheduleTaskDao().upsert(updated)
    }

    override suspend fun updateTaskOrder(orderedTaskIds: List<String>) {
        val now = System.currentTimeMillis()
        orderedTaskIds.forEachIndexed { index, taskId ->
            db.scheduleTaskDao().updateSortOrder(taskId, index, now)
        }
    }

    override suspend fun deleteTask(taskId: String) {
        db.scheduleTaskDao().deleteById(taskId)
    }

    override suspend fun requestGrainPickup(
        taskId: String?,
        fieldId: String,
        requesterVehicleName: String,
        note: String,
        groupId: String?,
        urgency: PickupUrgency
    ): String {
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val resolvedGroupId = groupId ?: taskId?.let { db.scheduleTaskDao().getByIdOnce(it)?.groupId }
        db.grainPickupDao().upsert(
            GrainPickupRequestEntity(
                id = id,
                taskId = taskId,
                fieldId = fieldId,
                groupId = resolvedGroupId,
                urgency = urgency.name,
                requesterVehicleName = requesterVehicleName,
                carrierVehicleName = null,
                status = PickupStatus.WAITING.name,
                note = note,
                createdAt = now,
                updatedAt = now
            )
        )
        return id
    }

    override suspend fun updatePickupStatus(
        requestId: String,
        status: PickupStatus,
        carrierVehicleName: String?
    ) {
        val existing = db.grainPickupDao().getByIdOnce(requestId) ?: return
        val now = System.currentTimeMillis()
        db.grainPickupDao().upsert(
            existing.copy(
                status = status.name,
                carrierVehicleName = carrierVehicleName ?: existing.carrierVehicleName,
                updatedAt = now
            )
        )
    }

    override suspend fun upsertSelfVehicle(
        displayName: String,
        role: VehicleRole,
        isSharingLocation: Boolean
    ) {
        val existing = db.teamVehicleDao().getSelfOnce()
        val now = System.currentTimeMillis()
        val entity = existing?.copy(
            displayName = displayName,
            role = role.name,
            isSharingLocation = isSharingLocation,
            isOnline = true,
            lastSeenAt = now
        ) ?: TeamVehicleEntity(
            id = SELF_VEHICLE_ID,
            groupId = "group-1",
            displayName = displayName,
            role = role.name,
            lat = 23.7965,
            lng = 120.4640,
            isSharingLocation = isSharingLocation,
            isOnline = true,
            isLocalSelf = true,
            lastSeenAt = now
        )
        db.teamVehicleDao().upsert(entity)
    }

    override suspend fun updateSelfLocation(lat: Double, lng: Double) {
        val existing = db.teamVehicleDao().getSelfOnce() ?: return
        db.teamVehicleDao().upsert(
            existing.copy(
                lat = lat,
                lng = lng,
                lastSeenAt = System.currentTimeMillis()
            )
        )
    }

    override suspend fun seedTaiwanDemoDataIfEmpty(forceReset: Boolean) {
        val existingFields = db.fieldPlotDao().getAllOnce()
        if (!forceReset && existingFields.isNotEmpty()) return

        if (forceReset) {
            db.grainPickupDao().clearAll()
            db.scheduleTaskDao().clearAll()
            db.fieldPlotDao().clearAll()
            db.landownerDao().clearAll()
            db.teamVehicleDao().clearAll()
            db.teamGroupDao().clearAll()
        }

        db.teamGroupDao().upsertAll(
            listOf(
                TeamGroupEntity("group-1", "第一組", "#EA580C"),
                TeamGroupEntity("group-2", "第二組", "#2563EB")
            )
        )

        val now = System.currentTimeMillis()
        val today = LocalDate.now().toString()
        val yesterday = LocalDate.now().minusDays(1).toString()

        // 台灣雲林西螺平原區範例農地（真實農田尺度與多邊形外框）
        val poly1 = listOf(
            LatLngPoint(23.7991, 120.4622),
            LatLngPoint(23.7991, 120.4631),
            LatLngPoint(23.7984, 120.4631),
            LatLngPoint(23.7984, 120.4622)
        )
        val poly2 = listOf(
            LatLngPoint(23.7972, 120.4655),
            LatLngPoint(23.7973, 120.4666),
            LatLngPoint(23.7965, 120.4665),
            LatLngPoint(23.7964, 120.4655)
        )
        val poly3 = listOf(
            LatLngPoint(23.7948, 120.4612),
            LatLngPoint(23.7948, 120.4623),
            LatLngPoint(23.7941, 120.4620),
            LatLngPoint(23.7941, 120.4612)
        )
        val poly4 = listOf(
            LatLngPoint(23.8012, 120.4678),
            LatLngPoint(23.8012, 120.4689),
            LatLngPoint(23.8004, 120.4689),
            LatLngPoint(23.8004, 120.4678)
        )

        val f1 = FieldPlot(
            id = "demo-field-1",
            name = "大圳旁三角田",
            ownerName = "林阿伯",
            ownerPhone = "0912-345-678",
            entryLat = 23.7984,
            entryLng = 120.4622,
            polygon = poly1,
            areaFen = GeoUtils.calculatePolygonAreaFen(poly1),
            isAreaAutoCalculated = true,
            notes = "北側出入口較窄，運穀車請倒車進入；右下角水溝邊土較軟易陷車。",
            updatedAt = now
        )
        val f2 = FieldPlot(
            id = "demo-field-2",
            name = "廟口大塊田",
            ownerName = "陳叔公",
            ownerPhone = "0928-111-222",
            entryLat = 23.7964,
            entryLng = 120.4655,
            polygon = poly2,
            areaFen = GeoUtils.calculatePolygonAreaFen(poly2),
            isAreaAutoCalculated = true,
            notes = "路寬好會車，電線桿在西南角，割稻機轉彎注意。",
            updatedAt = now - 1000
        )
        val f3 = FieldPlot(
            id = "demo-field-3",
            name = "抽水站南側長條田",
            ownerName = "張大哥",
            ownerPhone = "0933-888-999",
            entryLat = 23.7941,
            entryLng = 120.4612,
            polygon = poly3,
            areaFen = GeoUtils.calculatePolygonAreaFen(poly3),
            isAreaAutoCalculated = true,
            notes = "稻穀需分開裝袋送西螺農會烘穀場。",
            updatedAt = now - 2000
        )
        val f4 = FieldPlot(
            id = "demo-field-4",
            name = "福安宮北邊田",
            ownerName = "王大姊",
            ownerPhone = "0955-666-777",
            entryLat = 23.8004,
            entryLng = 120.4678,
            polygon = poly4,
            areaFen = GeoUtils.calculatePolygonAreaFen(poly4),
            isAreaAutoCalculated = true,
            notes = "出入口在柏油產業道路旁，兩台車可並排接穀。",
            updatedAt = now - 3000
        )

        db.fieldPlotDao().upsertAll(listOf(f1, f2, f3, f4).map { it.toEntity() })

        val vehicles = listOf(
            TeamVehicle(
                id = SELF_VEHICLE_ID,
                groupId = "group-1",
                displayName = "1號割稻機（本機）",
                role = VehicleRole.HARVESTER,
                lat = 23.7985,
                lng = 120.4625,
                isSharingLocation = true,
                isOnline = true,
                isLocalSelf = true,
                lastSeenAt = now
            ),
            TeamVehicle(
                id = "sim-truck-1",
                groupId = "group-1",
                displayName = "阿明運穀車",
                role = VehicleRole.GRAIN_TRUCK,
                lat = 23.7958,
                lng = 120.4648,
                isSharingLocation = true,
                isOnline = false,
                isLocalSelf = false,
                lastSeenAt = now
            ),
            TeamVehicle(
                id = "sim-harvester-2",
                groupId = "group-2",
                displayName = "2號割稻機（阿宏）",
                role = VehicleRole.HARVESTER,
                lat = 23.7968,
                lng = 120.4660,
                isSharingLocation = true,
                isOnline = false,
                isLocalSelf = false,
                lastSeenAt = now
            ),
            TeamVehicle(
                id = "sim-tractor-1",
                groupId = "group-2",
                displayName = "阿忠耕耘機",
                role = VehicleRole.TRACTOR,
                lat = 23.8007,
                lng = 120.4682,
                isSharingLocation = true,
                isOnline = false,
                isLocalSelf = false,
                lastSeenAt = now
            )
        )
        db.teamVehicleDao().upsertAll(vehicles.map { it.toEntity() })

        val tasks = listOf(
            ScheduleTaskEntity(
                id = "demo-task-1",
                fieldId = f1.id,
                groupId = "group-1",
                scheduledDate = today,
                cropSeason = "2026 二期稻",
                workType = WorkType.HARVEST.name,
                sortOrder = 0,
                status = TaskStatus.IN_PROGRESS.name,
                assignedVehicleId = SELF_VEHICLE_ID,
                assignedVehicleName = "1號割稻機（本機）",
                completedAt = null,
                completedByName = null,
                updatedAt = now
            ),
            ScheduleTaskEntity(
                id = "demo-task-2",
                fieldId = f2.id,
                groupId = "group-1",
                scheduledDate = today,
                cropSeason = "2026 二期稻",
                workType = WorkType.HARVEST.name,
                sortOrder = 1,
                status = TaskStatus.PENDING.name,
                assignedVehicleId = null,
                assignedVehicleName = null,
                completedAt = null,
                completedByName = null,
                updatedAt = now
            ),
            ScheduleTaskEntity(
                id = "demo-task-3",
                fieldId = f3.id,
                groupId = "group-2",
                scheduledDate = today,
                cropSeason = "2026 二期稻",
                workType = WorkType.HARVEST.name,
                sortOrder = 2,
                status = TaskStatus.PENDING.name,
                assignedVehicleId = null,
                assignedVehicleName = null,
                completedAt = null,
                completedByName = null,
                updatedAt = now
            ),
            ScheduleTaskEntity(
                id = "demo-task-4",
                fieldId = f4.id,
                groupId = "group-2",
                scheduledDate = today,
                cropSeason = "2026 二期稻",
                workType = WorkType.TILLING.name,
                sortOrder = 3,
                status = TaskStatus.COMPLETED.name,
                assignedVehicleId = "sim-tractor-1",
                assignedVehicleName = "阿忠耕耘機",
                completedAt = now - 3600_000L,
                completedByName = "阿忠耕耘機",
                updatedAt = now - 3600_000L
            ),
            // 歷史紀錄範例（前一期／昨日）
            ScheduleTaskEntity(
                id = "demo-history-1",
                fieldId = f1.id,
                groupId = "group-1",
                scheduledDate = yesterday,
                cropSeason = "2026 一期稻",
                workType = WorkType.HARVEST.name,
                sortOrder = 0,
                status = TaskStatus.COMPLETED.name,
                assignedVehicleId = SELF_VEHICLE_ID,
                assignedVehicleName = "1號割稻機（本機）",
                completedAt = now - 86_400_000L,
                completedByName = "1號割稻機（本機）",
                updatedAt = now - 86_400_000L
            )
        )
        db.scheduleTaskDao().upsertAll(tasks)
    }

    override suspend fun stepSimulatedVehicles() {
        simTick++
        val vehicles = db.teamVehicleDao().getAllOnce()
        val now = System.currentTimeMillis()
        vehicles.filter { !it.isLocalSelf && it.isSharingLocation }.forEachIndexed { idx, v ->
            val angle = (simTick * 0.35) + (idx * 1.4)
            val dLat = sin(angle) * 0.00025
            val dLng = cos(angle) * 0.00025
            db.teamVehicleDao().upsert(
                v.copy(
                    lat = v.lat + dLat,
                    lng = v.lng + dLng,
                    lastSeenAt = now
                )
            )
        }
    }

    override suspend fun triggerSimulatedPickupRequest(): String? {
        val fields = db.fieldPlotDao().getAllOnce()
        if (fields.isEmpty()) return null
        val targetField = fields.getOrNull(1) ?: fields.first()
        val todayTasks = db.scheduleTaskDao().getByDateOnce(LocalDate.now().toString())
        val matchedTask = todayTasks.firstOrNull { it.fieldId == targetField.id }
        return requestGrainPickup(
            taskId = matchedTask?.id,
            fieldId = targetField.id,
            requesterVehicleName = "2號割稻機（阿宏）",
            note = "穀槽 90% 快滿了，請從南側入口進來接穀！"
        )
    }

    suspend fun getSelfVehicleOnce(): TeamVehicle? =
        db.teamVehicleDao().getSelfOnce()?.toDomain()

    /**
     * 以網頁後台最新快照更新本機 Room 快取，同時保留本機已拍攝的現場照片路徑。
     */
    suspend fun replaceAllFromRemote(snapshot: RemoteSnapshot) {
        val localPhotosByField = db.fieldPlotDao()
            .getAllOnce()
            .associate { it.id to ModelJsonCodec.decodeStringList(it.photoUrisJson) }

        db.withTransaction {
            db.teamGroupDao().clearAll()
            db.landownerDao().clearAll()
            db.fieldPlotDao().clearAll()
            db.scheduleTaskDao().clearAll()
            db.grainPickupDao().clearAll()
            db.teamVehicleDao().clearAll()

            val mergedFields = snapshot.fields.map { remoteField ->
                val localOnlyPhotos = localPhotosByField[remoteField.id].orEmpty().filter { uri ->
                    !uri.startsWith("/uploads/") && !uri.startsWith("http://") && !uri.startsWith("https://")
                }
                val mergedPhotos = (remoteField.photoUris + localOnlyPhotos).distinct()
                remoteField.copy(photoUris = mergedPhotos).toEntity()
            }

            db.teamGroupDao().upsertAll(snapshot.groups.map { it.toEntity() })
            db.landownerDao().upsertAll(snapshot.landowners.map { it.toEntity() })
            db.fieldPlotDao().upsertAll(mergedFields)
            db.scheduleTaskDao().upsertAll(snapshot.tasks.map { it.toEntity() })
            snapshot.pickups.forEach { db.grainPickupDao().upsert(it.toEntity()) }
            db.teamVehicleDao().upsertAll(snapshot.vehicles.map { it.toEntity() })
        }
    }

    companion object {
        const val SELF_VEHICLE_ID = "local-self-vehicle"
    }
}

private fun LandownerEntity.toDomain() = Landowner(
    id = id,
    name = name,
    phone = phone,
    updatedAt = updatedAt
)

private fun Landowner.toEntity() = LandownerEntity(
    id = id,
    name = name,
    phone = phone,
    updatedAt = updatedAt
)

private fun FieldPlotEntity.toDomain() = FieldPlot(
    id = id,
    name = name,
    landownerId = landownerId,
    ownerName = ownerName,
    ownerPhone = ownerPhone,
    entryLat = entryLat,
    entryLng = entryLng,
    polygon = ModelJsonCodec.decodePolygon(polygonJson),
    areaFen = areaFen,
    isAreaAutoCalculated = isAreaAutoCalculated,
    notes = notes,
    photoUris = ModelJsonCodec.decodeStringList(photoUrisJson),
    updatedAt = updatedAt
)

private fun FieldPlot.toEntity() = FieldPlotEntity(
    id = id,
    name = name,
    landownerId = landownerId,
    ownerName = ownerName,
    ownerPhone = ownerPhone,
    entryLat = entryLat,
    entryLng = entryLng,
    polygonJson = if (polygon.isEmpty()) null else ModelJsonCodec.encodePolygon(polygon),
    areaFen = areaFen,
    isAreaAutoCalculated = isAreaAutoCalculated,
    notes = notes,
    photoUrisJson = ModelJsonCodec.encodeStringList(photoUris),
    updatedAt = updatedAt
)

private fun TeamGroupEntity.toDomain() = TeamGroup(
    id = id,
    name = name,
    colorHex = colorHex
)

private fun TeamGroup.toEntity() = TeamGroupEntity(
    id = id,
    name = name,
    colorHex = colorHex
)

private fun ScheduleTaskEntity.toDomain() = ScheduleTask(
    id = id,
    fieldId = fieldId,
    groupId = groupId,
    scheduledDate = scheduledDate,
    cropSeason = cropSeason,
    workType = WorkType.fromName(workType),
    sortOrder = sortOrder,
    status = TaskStatus.fromName(status),
    assignedVehicleId = assignedVehicleId,
    assignedVehicleName = assignedVehicleName,
    completedAt = completedAt,
    completedByName = completedByName,
    updatedAt = updatedAt
)

private fun ScheduleTask.toEntity() = ScheduleTaskEntity(
    id = id,
    fieldId = fieldId,
    groupId = groupId,
    scheduledDate = scheduledDate,
    cropSeason = cropSeason,
    workType = workType.name,
    sortOrder = sortOrder,
    status = status.name,
    assignedVehicleId = assignedVehicleId,
    assignedVehicleName = assignedVehicleName,
    completedAt = completedAt,
    completedByName = completedByName,
    updatedAt = updatedAt
)

private fun GrainPickupRequestEntity.toDomain() = GrainPickupRequest(
    id = id,
    taskId = taskId,
    fieldId = fieldId,
    groupId = groupId,
    urgency = PickupUrgency.fromName(urgency),
    requesterVehicleName = requesterVehicleName,
    carrierVehicleName = carrierVehicleName,
    status = PickupStatus.fromName(status),
    note = note,
    createdAt = createdAt,
    updatedAt = updatedAt
)

private fun GrainPickupRequest.toEntity() = GrainPickupRequestEntity(
    id = id,
    taskId = taskId,
    fieldId = fieldId,
    groupId = groupId,
    urgency = urgency.name,
    requesterVehicleName = requesterVehicleName,
    carrierVehicleName = carrierVehicleName,
    status = status.name,
    note = note,
    createdAt = createdAt,
    updatedAt = updatedAt
)

private fun TeamVehicleEntity.toDomain() = TeamVehicle(
    id = id,
    groupId = groupId,
    displayName = displayName,
    role = VehicleRole.fromName(role),
    lat = lat,
    lng = lng,
    isSharingLocation = isSharingLocation,
    isOnline = isOnline,
    isLocalSelf = isLocalSelf,
    lastSeenAt = lastSeenAt
)

private fun TeamVehicle.toEntity() = TeamVehicleEntity(
    id = id,
    groupId = groupId,
    displayName = displayName,
    role = role.name,
    lat = lat,
    lng = lng,
    isSharingLocation = isSharingLocation,
    isOnline = isOnline,
    isLocalSelf = isLocalSelf,
    lastSeenAt = lastSeenAt
)
