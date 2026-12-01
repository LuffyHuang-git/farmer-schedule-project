package com.farmnav.app.data.remote

import com.farmnav.app.data.model.AuthSession
import com.farmnav.app.data.model.FieldPlot
import com.farmnav.app.data.model.GrainPickupRequest
import com.farmnav.app.data.model.Landowner
import com.farmnav.app.data.model.LatLngPoint
import com.farmnav.app.data.model.PickupStatus
import com.farmnav.app.data.model.PickupUrgency
import com.farmnav.app.data.model.ScheduleTask
import com.farmnav.app.data.model.TaskStatus
import com.farmnav.app.data.model.TeamGroup
import com.farmnav.app.data.model.TeamVehicle
import com.farmnav.app.data.model.UserRole
import com.farmnav.app.data.model.VehicleRole
import com.farmnav.app.data.model.WorkType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class RemoteSnapshot(
    val groups: List<TeamGroup>,
    val landowners: List<Landowner> = emptyList(),
    val fields: List<FieldPlot>,
    val tasks: List<ScheduleTask>,
    val pickups: List<GrainPickupRequest>,
    val vehicles: List<TeamVehicle>,
    val currentUserGroupId: String? = null,
    val currentUserVehicleRole: VehicleRole? = null
)

/**
 * 使用 Android 內建 HttpURLConnection 與網頁管理後台進行 REST API 認證與雙向同步。
 */
class ServerSyncClient {

    suspend fun login(baseUrl: String, username: String, password: String): Result<AuthSession> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = JSONObject()
                    .put("username", username.trim())
                    .put("password", password)
                val raw = request(baseUrl, "POST", "/api/auth/login", body.toString(), token = null)
                val root = JSONObject(raw)
                val token = root.getString("token")
                val u = root.getJSONObject("user")
                AuthSession(
                    token = token,
                    userId = u.getString("id"),
                    username = u.getString("username"),
                    displayName = u.optString("displayName", username),
                    role = UserRole.fromName(u.optString("role", "USER")),
                    vehicleRole = VehicleRole.fromName(u.optString("vehicleRole", "NONE")),
                    groupId = u.optStringOrNull("groupId"),
                    isOffline = false
                )
            }
        }

    suspend fun logout(baseUrl: String, token: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            request(baseUrl, "POST", "/api/auth/logout", "{}", token = token)
            Unit
        }
    }

    suspend fun fetchSnapshot(baseUrl: String, token: String): Result<RemoteSnapshot> =
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = request(baseUrl, "GET", "/api/snapshot", null, token = token)
                val root = JSONObject(raw)

                val groups = parseJsonArray(root.optJSONArray("groups")) { obj ->
                    TeamGroup(
                        id = obj.getString("id"),
                        name = obj.optString("name", "未命名群組"),
                        colorHex = obj.optString("colorHex", "#EA580C")
                    )
                }

                val landowners = parseJsonArray(root.optJSONArray("landowners")) { obj ->
                    Landowner(
                        id = obj.getString("id"),
                        name = obj.optString("name", "未命名地主"),
                        phone = obj.optString("phone", ""),
                        updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                    )
                }

                val fields = parseJsonArray(root.optJSONArray("fields")) { obj ->
                    val poly = parseJsonArray(obj.optJSONArray("polygon")) { pt ->
                        LatLngPoint(pt.getDouble("lat"), pt.getDouble("lng"))
                    }
                    val photos = parseStringArray(obj.optJSONArray("photoUris"))
                    FieldPlot(
                        id = obj.getString("id"),
                        name = obj.optString("name", "未命名農地"),
                        landownerId = obj.optStringOrNull("landownerId"),
                        ownerName = obj.optString("ownerName", ""),
                        ownerPhone = obj.optString("ownerPhone", ""),
                        entryLat = obj.optDouble("entryLat", 23.7975),
                        entryLng = obj.optDouble("entryLng", 120.4640),
                        polygon = poly,
                        areaFen = obj.optDouble("areaFen", 0.0),
                        isAreaAutoCalculated = obj.optBoolean("isAreaAutoCalculated", false),
                        notes = obj.optString("notes", ""),
                        photoUris = photos,
                        updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                    )
                }

                val tasks = parseJsonArray(root.optJSONArray("tasks")) { obj ->
                    ScheduleTask(
                        id = obj.getString("id"),
                        fieldId = obj.getString("fieldId"),
                        groupId = obj.optStringOrNull("groupId"),
                        scheduledDate = obj.getString("scheduledDate"),
                        cropSeason = obj.optString("cropSeason", ""),
                        workType = WorkType.fromName(obj.optString("workType", "HARVEST")),
                        sortOrder = obj.optInt("sortOrder", 0),
                        status = TaskStatus.fromName(obj.optString("status", "PENDING")),
                        assignedVehicleId = obj.optStringOrNull("assignedVehicleId"),
                        assignedVehicleName = obj.optStringOrNull("assignedVehicleName"),
                        completedAt = if (obj.isNull("completedAt")) null else obj.optLong("completedAt"),
                        completedByName = obj.optStringOrNull("completedByName"),
                        updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                    )
                }

                val pickups = parseJsonArray(root.optJSONArray("pickups")) { obj ->
                    GrainPickupRequest(
                        id = obj.getString("id"),
                        taskId = obj.optStringOrNull("taskId"),
                        fieldId = obj.getString("fieldId"),
                        groupId = obj.optStringOrNull("groupId"),
                        urgency = PickupUrgency.fromName(obj.optString("urgency", "FULL")),
                        requesterVehicleName = obj.optString("requesterVehicleName", ""),
                        carrierVehicleName = obj.optStringOrNull("carrierVehicleName"),
                        status = PickupStatus.fromName(obj.optString("status", "WAITING")),
                        note = obj.optString("note", ""),
                        createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                        updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                    )
                }

                val vehicles = parseJsonArray(root.optJSONArray("vehicles")) { obj ->
                    TeamVehicle(
                        id = obj.getString("id"),
                        groupId = obj.optStringOrNull("groupId"),
                        displayName = obj.optString("displayName", "農機車輛"),
                        role = VehicleRole.fromName(obj.optString("role", "NONE")),
                        lat = obj.optDouble("lat", 23.7965),
                        lng = obj.optDouble("lng", 120.4640),
                        isSharingLocation = obj.optBoolean("isSharingLocation", true),
                        isOnline = obj.optBoolean("isOnline", false),
                        isLocalSelf = obj.optBoolean("isLocalSelf", false),
                        lastSeenAt = obj.optLong("lastSeenAt", System.currentTimeMillis())
                    )
                }

                val currentUserObj = root.optJSONObject("currentUser")
                RemoteSnapshot(
                    groups = groups,
                    landowners = landowners,
                    fields = fields,
                    tasks = tasks,
                    pickups = pickups,
                    vehicles = vehicles,
                    currentUserGroupId = currentUserObj?.optStringOrNull("groupId"),
                    currentUserVehicleRole = currentUserObj?.let {
                        VehicleRole.fromName(it.optString("vehicleRole", "NONE"))
                    }
                )
            }
        }

    suspend fun upsertLandowner(baseUrl: String, token: String, landowner: Landowner): Result<Landowner> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = JSONObject()
                    .put("id", landowner.id)
                    .put("name", landowner.name)
                    .put("phone", landowner.phone)
                    .put("updatedAt", landowner.updatedAt)
                val raw = request(baseUrl, "POST", "/api/landowners", body.toString(), token = token)
                val obj = JSONObject(raw)
                Landowner(
                    id = obj.getString("id"),
                    name = obj.optString("name", landowner.name),
                    phone = obj.optString("phone", landowner.phone),
                    updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                )
            }
        }

    suspend fun deleteLandowner(baseUrl: String, token: String, landownerId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                request(baseUrl, "DELETE", "/api/landowners/$landownerId", null, token = token)
                Unit
            }
        }

    suspend fun uploadPhoto(baseUrl: String, token: String, jpegBytes: ByteArray): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = URL("${SyncPreferences.normalizeUrl(baseUrl)}/api/photos")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8_000
                    readTimeout = 25_000
                    doOutput = true
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Content-Type", "image/jpeg")
                    if (token.isNotBlank()) {
                        setRequestProperty("Authorization", "Bearer $token")
                    }
                }
                try {
                    conn.outputStream.use { os -> os.write(jpegBytes) }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                    if (code !in 200..299) {
                        val parsedMsg = runCatching { JSONObject(text).optString("error") }.getOrNull()
                        error(parsedMsg?.takeIf { it.isNotBlank() } ?: "照片上傳失敗 HTTP $code")
                    }
                    JSONObject(text).getString("url")
                } finally {
                    conn.disconnect()
                }
            }
        }

    suspend fun upsertField(baseUrl: String, token: String, field: FieldPlot): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val polyArr = JSONArray().apply {
                    field.polygon.forEach { pt ->
                        put(JSONObject().put("lat", pt.lat).put("lng", pt.lng))
                    }
                }
                val photoArr = JSONArray().apply { field.photoUris.forEach { put(it) } }
                val body = JSONObject()
                    .put("id", field.id)
                    .put("name", field.name)
                    .put("landownerId", field.landownerId ?: JSONObject.NULL)
                    .put("ownerName", field.ownerName)
                    .put("ownerPhone", field.ownerPhone)
                    .put("entryLat", field.entryLat)
                    .put("entryLng", field.entryLng)
                    .put("polygon", polyArr)
                    .put("areaFen", field.areaFen)
                    .put("isAreaAutoCalculated", field.isAreaAutoCalculated)
                    .put("notes", field.notes)
                    .put("photoUris", photoArr)
                    .put("updatedAt", field.updatedAt)
                request(baseUrl, "POST", "/api/fields", body.toString(), token = token)
                Unit
            }
        }

    suspend fun deleteField(baseUrl: String, token: String, fieldId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                request(baseUrl, "DELETE", "/api/fields/$fieldId", null, token = token)
                Unit
            }
        }

    suspend fun addTasksBatch(
        baseUrl: String,
        token: String,
        fieldIds: List<String>,
        date: String,
        cropSeason: String,
        workType: WorkType,
        groupId: String?
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val arr = JSONArray().apply { fieldIds.forEach { put(it) } }
            val body = JSONObject()
                .put("fieldIds", arr)
                .put("scheduledDate", date)
                .put("cropSeason", cropSeason)
                .put("workType", workType.name)
                .put("groupId", groupId ?: JSONObject.NULL)
            request(baseUrl, "POST", "/api/tasks/batch", body.toString(), token = token)
            Unit
        }
    }

    suspend fun updateTaskStatus(
        baseUrl: String,
        token: String,
        taskId: String,
        newStatus: TaskStatus,
        actorVehicleId: String?,
        actorVehicleName: String?
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject()
                .put("status", newStatus.name)
                .put("actorVehicleId", actorVehicleId ?: JSONObject.NULL)
                .put("actorVehicleName", actorVehicleName ?: JSONObject.NULL)
            request(baseUrl, "PATCH", "/api/tasks/$taskId/status", body.toString(), token = token)
            Unit
        }
    }

    suspend fun updateTaskOrder(baseUrl: String, token: String, orderedTaskIds: List<String>): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val arr = JSONArray().apply { orderedTaskIds.forEach { put(it) } }
                val body = JSONObject().put("orderedTaskIds", arr)
                request(baseUrl, "PUT", "/api/tasks/order", body.toString(), token = token)
                Unit
            }
        }

    suspend fun deleteTask(baseUrl: String, token: String, taskId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                request(baseUrl, "DELETE", "/api/tasks/$taskId", null, token = token)
                Unit
            }
        }

    suspend fun createPickup(
        baseUrl: String,
        token: String,
        taskId: String?,
        fieldId: String,
        requesterVehicleName: String,
        note: String,
        groupId: String?,
        urgency: PickupUrgency
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject()
                .put("taskId", taskId ?: JSONObject.NULL)
                .put("fieldId", fieldId)
                .put("groupId", groupId ?: JSONObject.NULL)
                .put("urgency", urgency.name)
                .put("requesterVehicleName", requesterVehicleName)
                .put("note", note)
            val raw = request(baseUrl, "POST", "/api/pickups", body.toString(), token = token)
            JSONObject(raw).getString("id")
        }
    }

    suspend fun updatePickupStatus(
        baseUrl: String,
        token: String,
        requestId: String,
        status: PickupStatus,
        carrierVehicleName: String?
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject()
                .put("status", status.name)
                .put("carrierVehicleName", carrierVehicleName ?: JSONObject.NULL)
            request(baseUrl, "PATCH", "/api/pickups/$requestId/status", body.toString(), token = token)
            Unit
        }
    }

    suspend fun upsertVehicle(baseUrl: String, token: String, vehicle: TeamVehicle): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = JSONObject()
                    .put("id", vehicle.id)
                    .put("displayName", vehicle.displayName)
                    .put("role", vehicle.role.name)
                    .put("lat", vehicle.lat)
                    .put("lng", vehicle.lng)
                    .put("isSharingLocation", vehicle.isSharingLocation)
                    .put("isLocalSelf", vehicle.isLocalSelf)
                request(baseUrl, "POST", "/api/vehicles", body.toString(), token = token)
                Unit
            }
        }

    suspend fun resetDemo(baseUrl: String, token: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            request(baseUrl, "POST", "/api/demo/reset", "{}", token = token)
            Unit
        }
    }

    suspend fun stepSimVehicles(baseUrl: String, token: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            request(baseUrl, "POST", "/api/demo/sim-step", "{}", token = token)
            Unit
        }
    }

    private fun request(
        baseUrl: String,
        method: String,
        path: String,
        jsonBody: String?,
        token: String?
    ): String {
        val url = URL("${SyncPreferences.normalizeUrl(baseUrl)}$path")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 4_000
            readTimeout = 5_000
            setRequestProperty("Accept", "application/json")
            if (!token.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $token")
            }
            if (jsonBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (jsonBody != null) {
                conn.outputStream.use { os ->
                    os.write(jsonBody.toByteArray(Charsets.UTF_8))
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val parsedMsg = runCatching { JSONObject(text).optString("error") }.getOrNull()
                error(parsedMsg?.takeIf { it.isNotBlank() } ?: "HTTP $code: $text")
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun <T> parseJsonArray(arr: JSONArray?, mapper: (JSONObject) -> T): List<T> {
        if (arr == null) return emptyList()
        return List(arr.length()) { idx -> mapper(arr.getJSONObject(idx)) }
    }

    private fun parseStringArray(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return List(arr.length()) { idx -> arr.getString(idx) }
    }

    private fun JSONObject.optStringOrNull(key: String): String? {
        return if (isNull(key)) null else optString(key).ifBlank { null }
    }
}
