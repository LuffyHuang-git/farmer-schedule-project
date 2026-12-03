package com.farmnav.app.data.model

import org.json.JSONArray
import org.json.JSONObject

data class LatLngPoint(
    val lat: Double,
    val lng: Double
)

enum class WorkType(val label: String) {
    SOWING("播種"),
    HARVEST("割稻");

    companion object {
        fun fromName(name: String): WorkType = when (name) {
            "SOWING", "TILLING" -> SOWING
            else -> HARVEST
        }
    }
}

enum class TaskStatus(val label: String) {
    PENDING("待作業"),
    IN_PROGRESS("作業中"),
    COMPLETED("已完成");

    companion object {
        fun fromName(name: String): TaskStatus =
            entries.firstOrNull { it.name == name } ?: PENDING
    }
}

enum class PickupStatus(val label: String) {
    WAITING("呼叫載穀中"),
    EN_ROUTE("載稻車前往中"),
    DONE("已載畢");

    companion object {
        fun fromName(name: String): PickupStatus =
            entries.firstOrNull { it.name == name } ?: WAITING
    }
}

enum class UserRole(val label: String) {
    MAINTAINER("維護者"),
    USER("一般使用者");

    companion object {
        fun fromName(name: String): UserRole =
            entries.firstOrNull { it.name == name } ?: USER
    }
}

enum class PickupUrgency(val label: String) {
    ALMOST_FULL("快滿了（先準備）"),
    FULL("滿了！馬上來");

    companion object {
        fun fromName(name: String): PickupUrgency =
            entries.firstOrNull { it.name == name } ?: FULL
    }
}

data class TeamGroup(
    val id: String,
    val name: String,
    val colorHex: String = "#EA580C"
)

data class AuthSession(
    val token: String,
    val userId: String,
    val username: String,
    val displayName: String,
    val role: UserRole,
    val vehicleRole: VehicleRole = VehicleRole.HARVESTER,
    val groupId: String? = null,
    val isOffline: Boolean = false
) {
    val isMaintainer: Boolean get() = role == UserRole.MAINTAINER
}

enum class VehicleRole(val label: String, val shortBadge: String) {
    NONE("管理者", "管"),
    TRACTOR("播稻機", "播"),
    HARVESTER("割稻機", "割"),
    GRAIN_TRUCK("載稻車", "載");

    companion object {
        fun fromName(name: String): VehicleRole =
            entries.firstOrNull { it.name == name } ?: NONE
    }
}

data class Landowner(
    val id: String,
    val name: String,
    val phone: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

data class FieldPlot(
    val id: String,
    val name: String,
    val landownerId: String? = null,
    val ownerName: String,
    val ownerPhone: String,
    val entryLat: Double,
    val entryLng: Double,
    val polygon: List<LatLngPoint> = emptyList(),
    val areaFen: Double = 0.0,
    val isAreaAutoCalculated: Boolean = false,
    val notes: String = "",
    val photoUris: List<String> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class ScheduleTask(
    val id: String,
    val fieldId: String,
    val groupId: String? = null,
    val scheduledDate: String, // YYYY-MM-DD
    val cropSeason: String,    // 例如：2026 二期稻
    val workType: WorkType,
    val sortOrder: Int,
    val status: TaskStatus = TaskStatus.PENDING,
    val assignedVehicleId: String? = null,
    val assignedVehicleName: String? = null,
    val completedAt: Long? = null,
    val completedByName: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

data class GrainPickupRequest(
    val id: String,
    val taskId: String?,
    val fieldId: String,
    val groupId: String? = null,
    val urgency: PickupUrgency = PickupUrgency.FULL,
    val requesterVehicleName: String,
    val carrierVehicleName: String? = null,
    val status: PickupStatus = PickupStatus.WAITING,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class TeamVehicle(
    val id: String,
    val groupId: String? = null,
    val displayName: String,
    val role: VehicleRole,
    val lat: Double,
    val lng: Double,
    val isSharingLocation: Boolean = true,
    val isOnline: Boolean = false,
    val isLocalSelf: Boolean = false,
    val lastSeenAt: Long = System.currentTimeMillis()
)

data class ScheduleItemWithField(
    val task: ScheduleTask,
    val field: FieldPlot,
    val group: TeamGroup? = null,
    val activePickup: GrainPickupRequest? = null,
    val distanceKm: Double? = null
)

data class ActivePickupBanner(
    val request: GrainPickupRequest,
    val field: FieldPlot,
    val group: TeamGroup? = null
)

object ModelJsonCodec {
    fun encodePolygon(points: List<LatLngPoint>): String {
        val arr = JSONArray()
        points.forEach { pt ->
            val obj = JSONObject()
            obj.put("lat", pt.lat)
            obj.put("lng", pt.lng)
            arr.put(obj)
        }
        return arr.toString()
    }

    fun decodePolygon(json: String?): List<LatLngPoint> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            List(arr.length()) { idx ->
                val obj = arr.getJSONObject(idx)
                LatLngPoint(
                    lat = obj.getDouble("lat"),
                    lng = obj.getDouble("lng")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun encodeStringList(items: List<String>): String {
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        return arr.toString()
    }

    fun decodeStringList(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            List(arr.length()) { idx -> arr.getString(idx) }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
