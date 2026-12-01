package com.farmnav.app

import com.farmnav.app.data.model.FieldPlot
import com.farmnav.app.data.model.GrainPickupRequest
import com.farmnav.app.data.model.PickupStatus
import com.farmnav.app.data.model.PickupUrgency
import com.farmnav.app.data.model.ScheduleTask
import com.farmnav.app.data.model.TaskStatus
import com.farmnav.app.data.model.TeamVehicle
import com.farmnav.app.data.model.VehicleRole
import com.farmnav.app.data.model.WorkType
import com.farmnav.app.data.repository.FarmNavRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class WorkflowLogicTest {

    @Test
    fun `grain pickup lifecycle transitions from WAITING to EN_ROUTE to DONE`() = runTest {
        val repo = InMemoryFarmNavRepository()
        repo.upsertField(
            FieldPlot(
                id = "f1",
                name = "測試稻田",
                ownerName = "林農友",
                ownerPhone = "0912345678",
                entryLat = 23.798,
                entryLng = 120.462
            )
        )

        val reqId = repo.requestGrainPickup(
            taskId = "t1",
            fieldId = "f1",
            requesterVehicleName = "1號割稻機",
            note = "滿槽需接穀"
        )

        var active = repo.observeActivePickups().first()
        assertEquals(1, active.size)
        assertEquals(PickupStatus.WAITING, active.first().status)

        repo.updatePickupStatus(reqId, PickupStatus.EN_ROUTE, carrierVehicleName = "阿明載稻車")
        active = repo.observeActivePickups().first()
        assertEquals(PickupStatus.EN_ROUTE, active.first().status)
        assertEquals("阿明載稻車", active.first().carrierVehicleName)

        repo.updatePickupStatus(reqId, PickupStatus.DONE, carrierVehicleName = "阿明載稻車")
        active = repo.observeActivePickups().first()
        assertTrue("完成載穀後應不再顯示於緊急橫幅", active.isEmpty())

        val all = repo.observeAllPickups().first()
        assertEquals(1, all.size)
        assertEquals(PickupStatus.DONE, all.first().status)
    }

    @Test
    fun `schedule task status completion records timestamp and actor`() = runTest {
        val repo = InMemoryFarmNavRepository()
        repo.addTasksForDate(
            fieldIds = listOf("f1", "f2"),
            date = "2026-11-29",
            cropSeason = "2026 二期稻",
            workType = WorkType.HARVEST
        )

        val tasks = repo.observeTasksByDate("2026-11-29").first()
        assertEquals(2, tasks.size)
        val firstTaskId = tasks.first().id

        repo.updateTaskStatus(firstTaskId, TaskStatus.IN_PROGRESS, "v1", "1號割稻機")
        val inProgress = repo.observeTasksByDate("2026-11-29").first().first { it.id == firstTaskId }
        assertEquals(TaskStatus.IN_PROGRESS, inProgress.status)
        assertEquals("1號割稻機", inProgress.assignedVehicleName)

        repo.updateTaskStatus(firstTaskId, TaskStatus.COMPLETED, "v1", "1號割稻機")
        val completed = repo.observeTasksByDate("2026-11-29").first().first { it.id == firstTaskId }
        assertEquals(TaskStatus.COMPLETED, completed.status)
        assertNotNull(completed.completedAt)
        assertEquals("1號割稻機", completed.completedByName)
    }

    private class InMemoryFarmNavRepository : FarmNavRepository {
        private val fields = MutableStateFlow<List<FieldPlot>>(emptyList())
        private val tasks = MutableStateFlow<List<ScheduleTask>>(emptyList())
        private val pickups = MutableStateFlow<List<GrainPickupRequest>>(emptyList())
        private val vehicles = MutableStateFlow<List<TeamVehicle>>(emptyList())

        override fun observeFields(): Flow<List<FieldPlot>> = fields
        override fun observeField(fieldId: String): Flow<FieldPlot?> =
            fields.map { list -> list.firstOrNull { it.id == fieldId } }
        override fun observeTasksByDate(date: String): Flow<List<ScheduleTask>> =
            tasks.map { list -> list.filter { it.scheduledDate == date }.sortedBy { it.sortOrder } }
        override fun observeTasksByField(fieldId: String): Flow<List<ScheduleTask>> =
            tasks.map { list -> list.filter { it.fieldId == fieldId } }
        override fun observeActivePickups(): Flow<List<GrainPickupRequest>> =
            pickups.map { list -> list.filter { it.status != PickupStatus.DONE } }
        override fun observeAllPickups(): Flow<List<GrainPickupRequest>> = pickups
        override fun observeVehicles(): Flow<List<TeamVehicle>> = vehicles

        override suspend fun upsertField(field: FieldPlot) {
            fields.value = fields.value.filterNot { it.id == field.id } + field
        }

        override suspend fun deleteField(fieldId: String) {
            fields.value = fields.value.filterNot { it.id == fieldId }
        }

        override suspend fun addTasksForDate(
            fieldIds: List<String>,
            date: String,
            cropSeason: String,
            workType: WorkType,
            groupId: String?
        ) {
            var order = tasks.value.count { it.scheduledDate == date }
            val added = fieldIds.map { fid ->
                ScheduleTask(
                    id = UUID.randomUUID().toString(),
                    fieldId = fid,
                    groupId = groupId,
                    scheduledDate = date,
                    cropSeason = cropSeason,
                    workType = workType,
                    sortOrder = order++
                )
            }
            tasks.value = tasks.value + added
        }

        override suspend fun updateTaskStatus(
            taskId: String,
            newStatus: TaskStatus,
            actorVehicleId: String?,
            actorVehicleName: String?
        ) {
            tasks.value = tasks.value.map { t ->
                if (t.id == taskId) {
                    t.copy(
                        status = newStatus,
                        assignedVehicleId = actorVehicleId,
                        assignedVehicleName = actorVehicleName,
                        completedAt = if (newStatus == TaskStatus.COMPLETED) System.currentTimeMillis() else null,
                        completedByName = if (newStatus == TaskStatus.COMPLETED) actorVehicleName else null
                    )
                } else t
            }
        }

        override suspend fun updateTaskOrder(orderedTaskIds: List<String>) {
            val map = orderedTaskIds.withIndex().associate { it.value to it.index }
            tasks.value = tasks.value.map { t -> map[t.id]?.let { t.copy(sortOrder = it) } ?: t }
        }

        override suspend fun deleteTask(taskId: String) {
            tasks.value = tasks.value.filterNot { it.id == taskId }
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
            pickups.value = pickups.value + GrainPickupRequest(
                id = id,
                taskId = taskId,
                fieldId = fieldId,
                groupId = groupId,
                urgency = urgency,
                requesterVehicleName = requesterVehicleName,
                status = PickupStatus.WAITING,
                note = note
            )
            return id
        }

        override suspend fun updatePickupStatus(
            requestId: String,
            status: PickupStatus,
            carrierVehicleName: String?
        ) {
            pickups.value = pickups.value.map { p ->
                if (p.id == requestId) {
                    p.copy(status = status, carrierVehicleName = carrierVehicleName ?: p.carrierVehicleName)
                } else p
            }
        }

        override suspend fun upsertSelfVehicle(
            displayName: String,
            role: VehicleRole,
            isSharingLocation: Boolean
        ) = Unit

        override suspend fun updateSelfLocation(lat: Double, lng: Double) = Unit
        override suspend fun seedTaiwanDemoDataIfEmpty(forceReset: Boolean) = Unit
        override suspend fun stepSimulatedVehicles() = Unit
        override suspend fun triggerSimulatedPickupRequest(): String? = null
    }
}
