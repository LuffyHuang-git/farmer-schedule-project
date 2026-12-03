package com.farmnav.app.data.remote

import android.content.Context
import android.util.Base64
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
import com.farmnav.app.data.repository.FarmNavRepository
import com.farmnav.app.location.ExternalIntents
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/**
 * 將存於 Firestore field_photos 集合的壓縮照片快取至本機 cacheDir，
 * 讓手機瀏覽滑動順暢、省讀取流量且離線仍可查看。
 */
object FirestorePhotoCache {
    const val PREFIX = "fsphoto://"

    suspend fun resolveToLocalFile(context: Context, uri: String): File? {
        if (!uri.startsWith(PREFIX)) return null
        val photoId = uri.removePrefix(PREFIX).trim()
        if (photoId.isBlank()) return null

        val dir = File(context.cacheDir, "fsphotos").apply { mkdirs() }
        val cached = File(dir, "$photoId.jpg")
        if (cached.exists() && cached.length() > 0L) return cached

        return withContext(Dispatchers.IO) {
            runCatching {
                val snap = FirebaseFirestore.getInstance()
                    .collection("field_photos")
                    .document(photoId)
                    .get()
                    .await()
                val b64 = snap.getString("dataBase64").orEmpty()
                if (b64.isBlank()) return@runCatching null
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                cached.writeBytes(bytes)
                cached
            }.getOrNull()
        }
    }

    fun writeToCache(context: Context, photoId: String, bytes: ByteArray) {
        runCatching {
            val dir = File(context.cacheDir, "fsphotos").apply { mkdirs() }
            File(dir, "$photoId.jpg").writeBytes(bytes)
        }
    }
}

/**
 * Google Firebase（Auth + Cloud Firestore）即時雙向同步與離線快取 Repository。
 * 免開電腦伺服器、免填伺服器網址，支援免綁信用卡 Spark 方案（含 Firestore 現場照片同步）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FirebaseFarmNavRepository(
    private val context: Context,
    private val prefs: SyncPreferences
) : FarmNavRepository {

    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance().apply {
        firestoreSettings = FirebaseFirestoreSettings.Builder()
            .setLocalCacheSettings(PersistentCacheSettings.newBuilder().build())
            .build()
    }

    private var simTick = 0
    private val _syncStatus = MutableStateFlow(
        SyncStatus(
            enabled = true,
            serverUrl = "Firebase 雲端（farmer-teams）",
            isConnected = true,
            lastSyncTimeMillis = System.currentTimeMillis()
        )
    )

    private val authUidFlow: Flow<String?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            trySend(firebaseAuth.currentUser?.uid)
        }
        auth.addAuthStateListener(listener)
        trySend(auth.currentUser?.uid)
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lastMarkedOnlineUid: String? = null
    private val cachedSession = MutableStateFlow<AuthSession?>(null)

    override fun observeVoiceAlertEnabled(): Flow<Boolean> = prefs.voiceAlertEnabled
    override fun setVoiceAlertEnabled(enabled: Boolean) = prefs.setVoiceAlertEnabled(enabled)
    override fun observeSyncStatus(): Flow<SyncStatus> = _syncStatus.asStateFlow()

    override fun observeAuthSession(): Flow<AuthSession?> = authUidFlow.flatMapLatest { uid ->
        if (uid == null) {
            cachedSession.value = null
            lastMarkedOnlineUid = null
            flowOf(null)
        } else {
            callbackFlow {
                val reg = db.collection("users").document(uid)
                    .addSnapshotListener { snap, err ->
                        if (err != null) return@addSnapshotListener
                        val session = if (snap != null && snap.exists()) {
                            snap.toAuthSession(uid, auth.currentUser)
                        } else {
                            defaultSessionForFirebaseUser(auth.currentUser)
                        }
                        cachedSession.value = session
                        if (lastMarkedOnlineUid != uid) {
                            lastMarkedOnlineUid = uid
                            repoScope.launch {
                                runCatching { markSelfVehicleOnline(session, isOnline = true) }
                            }
                        }
                        _syncStatus.value = _syncStatus.value.copy(
                            isConnected = true,
                            lastSyncTimeMillis = System.currentTimeMillis(),
                            lastError = null
                        )
                        trySend(session)
                    }
                awaitClose { reg.remove() }
            }
        }
    }

    override fun observeGroups(): Flow<List<TeamGroup>> = authUidFlow.flatMapLatest { uid ->
        if (uid == null) flowOf(emptyList())
        else callbackFlow {
            val reg = db.collection("team_groups").addSnapshotListener { snap, err ->
                if (err != null || snap == null) return@addSnapshotListener
                val list = snap.documents
                    .mapNotNull { it.toTeamGroup() }
                    .sortedBy { it.id }
                trySend(list)
            }
            awaitClose { reg.remove() }
        }
    }

    override fun observeLandowners(): Flow<List<Landowner>> = authUidFlow.flatMapLatest { uid ->
        if (uid == null) flowOf(emptyList())
        else callbackFlow {
            val reg = db.collection("landowners").addSnapshotListener { snap, err ->
                if (err != null || snap == null) return@addSnapshotListener
                val list = snap.documents
                    .mapNotNull { it.toLandowner() }
                    .sortedByDescending { it.updatedAt }
                trySend(list)
            }
            awaitClose { reg.remove() }
        }
    }

    override fun observeFields(): Flow<List<FieldPlot>> = authUidFlow.flatMapLatest { uid ->
        if (uid == null) flowOf(emptyList())
        else callbackFlow {
            val reg = db.collection("field_plots").addSnapshotListener { snap, err ->
                if (err != null || snap == null) return@addSnapshotListener
                val list = snap.documents
                    .mapNotNull { it.toFieldPlot() }
                    .sortedByDescending { it.updatedAt }
                _syncStatus.value = _syncStatus.value.copy(
                    isConnected = !snap.metadata.isFromCache || true,
                    lastSyncTimeMillis = System.currentTimeMillis()
                )
                trySend(list)
            }
            awaitClose { reg.remove() }
        }
    }

    override fun observeField(fieldId: String): Flow<FieldPlot?> = authUidFlow.flatMapLatest { uid ->
        if (uid == null) flowOf(null)
        else callbackFlow {
            val reg = db.collection("field_plots").document(fieldId)
                .addSnapshotListener { snap, err ->
                    if (err != null) return@addSnapshotListener
                    trySend(if (snap != null && snap.exists()) snap.toFieldPlot() else null)
                }
            awaitClose { reg.remove() }
        }
    }

    override fun observeTasksByDate(date: String): Flow<List<ScheduleTask>> = authUidFlow.flatMapLatest { uid ->
        if (uid == null) flowOf(emptyList())
        else callbackFlow {
            val reg = db.collection("schedule_tasks")
                .whereEqualTo("scheduledDate", date)
                .addSnapshotListener { snap, err ->
                    if (err != null || snap == null) return@addSnapshotListener
                    val list = snap.documents
                        .mapNotNull { it.toScheduleTask() }
                        .sortedWith(compareBy<ScheduleTask> { it.sortOrder }.thenBy { it.updatedAt })
                    trySend(list)
                }
            awaitClose { reg.remove() }
        }
    }

    override fun observeTasksByField(fieldId: String): Flow<List<ScheduleTask>> = authUidFlow.flatMapLatest { uid ->
        if (uid == null) flowOf(emptyList())
        else callbackFlow {
            val reg = db.collection("schedule_tasks")
                .whereEqualTo("fieldId", fieldId)
                .addSnapshotListener { snap, err ->
                    if (err != null || snap == null) return@addSnapshotListener
                    val list = snap.documents
                        .mapNotNull { it.toScheduleTask() }
                        .sortedWith(compareByDescending<ScheduleTask> { it.scheduledDate }.thenByDescending { it.updatedAt })
                    trySend(list)
                }
            awaitClose { reg.remove() }
        }
    }

    override fun observeActivePickups(): Flow<List<GrainPickupRequest>> = authUidFlow.flatMapLatest { uid ->
        if (uid == null) flowOf(emptyList())
        else callbackFlow {
            val reg = db.collection("grain_pickup_requests").addSnapshotListener { snap, err ->
                if (err != null || snap == null) return@addSnapshotListener
                val list = snap.documents
                    .mapNotNull { it.toPickupRequest() }
                    .filter { it.status != PickupStatus.DONE }
                    .sortedByDescending { it.createdAt }
                trySend(list)
            }
            awaitClose { reg.remove() }
        }
    }

    override fun observeAllPickups(): Flow<List<GrainPickupRequest>> = authUidFlow.flatMapLatest { uid ->
        if (uid == null) flowOf(emptyList())
        else callbackFlow {
            val reg = db.collection("grain_pickup_requests").addSnapshotListener { snap, err ->
                if (err != null || snap == null) return@addSnapshotListener
                val list = snap.documents
                    .mapNotNull { it.toPickupRequest() }
                    .sortedByDescending { it.createdAt }
                trySend(list)
            }
            awaitClose { reg.remove() }
        }
    }

    override fun observeVehicles(): Flow<List<TeamVehicle>> = authUidFlow.flatMapLatest { uid ->
        if (uid == null) flowOf(emptyList())
        else callbackFlow {
            val selfVehId = "veh_$uid"
            val reg = db.collection("team_vehicles").addSnapshotListener { snap, err ->
                if (err != null || snap == null) return@addSnapshotListener
                val list = snap.documents
                    .mapNotNull { it.toTeamVehicle(selfVehId) }
                    .sortedWith(compareByDescending<TeamVehicle> { it.isLocalSelf }.thenBy { it.displayName })
                trySend(list)
            }
            awaitClose { reg.remove() }
        }
    }

    override suspend fun login(
        username: String,
        password: String,
        serverUrl: String,
        enableWebSync: Boolean
    ): Result<AuthSession> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanUser = username.trim().lowercase()
            require(cleanUser.isNotBlank()) { "請輸入登入帳號" }
            val email = if (cleanUser.contains("@")) cleanUser else "$cleanUser@farmnav.app"
            val result = auth.signInWithEmailAndPassword(email, password).await()
            val fbUser = result.user ?: error("登入失敗，請稍後再試")
            val userDoc = db.collection("users").document(fbUser.uid).get().await()
            val session = if (userDoc.exists()) {
                userDoc.toAuthSession(fbUser.uid, fbUser)
            } else {
                val created = defaultSessionForFirebaseUser(fbUser)
                val now = System.currentTimeMillis()
                db.collection("users").document(fbUser.uid).set(
                    mapOf(
                        "id" to fbUser.uid,
                        "username" to created.username,
                        "displayName" to created.displayName,
                        "role" to created.role.name,
                        "vehicleRole" to created.vehicleRole.name,
                        "groupId" to created.groupId,
                        "createdAt" to now,
                        "updatedAt" to now
                    )
                ).await()
                created
            }
            cachedSession.value = session
            markSelfVehicleOnline(session, isOnline = true)
            session
        }.recoverCatching { err ->
            val msg = err.message.orEmpty()
            if (msg.contains("INVALID_LOGIN_CREDENTIALS", true) ||
                msg.contains("password is invalid", true) ||
                msg.contains("no user record", true) ||
                msg.contains("incorrect", true)
            ) {
                error("帳號或密碼錯誤，請重新確認")
            } else {
                error("登入失敗：${err.localizedMessage ?: "請確認網路連線"}")
            }
        }
    }

    override suspend fun logout() {
        val current = cachedSession.value
        if (current != null) {
            runCatching { markSelfVehicleOnline(current, isOnline = false) }
        }
        cachedSession.value = null
        auth.signOut()
    }

    private suspend fun markSelfVehicleOnline(session: AuthSession, isOnline: Boolean) {
        if (session.vehicleRole == VehicleRole.NONE) return
        val vehId = "veh_${session.userId}"
        val ref = db.collection("team_vehicles").document(vehId)
        val snap = runCatching { ref.get().await() }.getOrNull()
        val now = System.currentTimeMillis()
        if (snap != null && snap.exists()) {
            ref.update(
                mapOf(
                    "displayName" to session.displayName,
                    "role" to session.vehicleRole.name,
                    "groupId" to session.groupId,
                    "isSharingLocation" to true,
                    "isOnline" to isOnline,
                    "lastSeenAt" to now
                )
            ).await()
        } else if (isOnline) {
            ref.set(
                mapOf(
                    "id" to vehId,
                    "userId" to session.userId,
                    "groupId" to session.groupId,
                    "displayName" to session.displayName,
                    "role" to session.vehicleRole.name,
                    "lat" to 23.7975,
                    "lng" to 120.4640,
                    "isSharingLocation" to true,
                    "isOnline" to true,
                    "lastSeenAt" to now
                )
            ).await()
        }
    }

    private fun isCurrentMaintainer(): Boolean = cachedSession.value?.isMaintainer == true

    override suspend fun upsertLandowner(landowner: Landowner): Landowner {
        if (!isCurrentMaintainer()) return landowner
        val now = System.currentTimeMillis()
        val oid = landowner.id.ifBlank { UUID.randomUUID().toString() }
        val cleanName = landowner.name.trim().ifBlank { "未命名地主" }
        val cleanPhone = landowner.phone.trim()
        val saved = landowner.copy(id = oid, name = cleanName, phone = cleanPhone, updatedAt = now)

        val ownerRef = db.collection("landowners").document(oid)
        ownerRef.set(
            mapOf(
                "id" to oid,
                "name" to cleanName,
                "phone" to cleanPhone,
                "createdAt" to now,
                "updatedAt" to now
            )
        ).await()

        // 同步更新名下所有農地的地主姓名與電話
        val relatedFields = db.collection("field_plots")
            .whereEqualTo("landownerId", oid)
            .get()
            .await()
        if (!relatedFields.isEmpty) {
            val batch = db.batch()
            relatedFields.documents.forEach { d ->
                batch.update(
                    d.reference,
                    mapOf(
                        "ownerName" to cleanName,
                        "ownerPhone" to cleanPhone,
                        "updatedAt" to now
                    )
                )
            }
            batch.commit().await()
        }
        return saved
    }

    override suspend fun deleteLandowner(landownerId: String) {
        if (!isCurrentMaintainer()) return
        val related = db.collection("field_plots")
            .whereEqualTo("landownerId", landownerId)
            .get()
            .await()
        val batch = db.batch()
        related.documents.forEach { d ->
            batch.update(d.reference, mapOf("landownerId" to null, "updatedAt" to System.currentTimeMillis()))
        }
        batch.delete(db.collection("landowners").document(landownerId))
        batch.commit().await()
    }

    override suspend fun upsertField(field: FieldPlot) {
        if (!isCurrentMaintainer()) return
        val now = System.currentTimeMillis()
        val id = field.id.ifBlank { UUID.randomUUID().toString() }

        // 1. 處理地主歸戶（若未選地主但有填姓名，自動匹配或建立地主主檔）
        var resolvedOwnerId = field.landownerId?.ifBlank { null }
        var resolvedOwnerName = field.ownerName.trim()
        var resolvedOwnerPhone = field.ownerPhone.trim()

        if (resolvedOwnerId != null) {
            val snap = runCatching { db.collection("landowners").document(resolvedOwnerId!!).get().await() }.getOrNull()
            if (snap != null && snap.exists()) {
                resolvedOwnerName = snap.getString("name").orEmpty().ifBlank { resolvedOwnerName }
                resolvedOwnerPhone = snap.getString("phone").orEmpty().ifBlank { resolvedOwnerPhone }
            } else {
                resolvedOwnerId = null
            }
        }
        if (resolvedOwnerId == null && resolvedOwnerName.isNotBlank()) {
            val allOwners = runCatching { db.collection("landowners").get().await() }.getOrNull()
            val matched = allOwners?.documents?.firstOrNull {
                it.getString("name")?.trim()?.equals(resolvedOwnerName, ignoreCase = true) == true
            }
            if (matched != null) {
                resolvedOwnerId = matched.id
                if (resolvedOwnerPhone.isBlank()) {
                    resolvedOwnerPhone = matched.getString("phone").orEmpty()
                }
            } else {
                val created = upsertLandowner(
                    Landowner(id = UUID.randomUUID().toString(), name = resolvedOwnerName, phone = resolvedOwnerPhone)
                )
                resolvedOwnerId = created.id
            }
        }

        // 2. 將本機新拍的現場照片壓縮成輕量 JPEG（約 100~180KB）並存入 Firestore field_photos 集合（免綁卡！）
        val uploadedPhotoUris = withContext(Dispatchers.IO) {
            field.photoUris.map { uri ->
                if (uri.startsWith(FirestorePhotoCache.PREFIX) ||
                    uri.startsWith("http://") ||
                    uri.startsWith("https://")
                ) {
                    uri
                } else {
                    uploadLocalPhotoToFirestore(File(uri)) ?: uri
                }
            }
        }

        val polyList = field.polygon.map { mapOf("lat" to it.lat, "lng" to it.lng) }
        db.collection("field_plots").document(id).set(
            mapOf(
                "id" to id,
                "landownerId" to resolvedOwnerId,
                "name" to field.name.trim().ifBlank { "未命名農地" },
                "ownerName" to resolvedOwnerName,
                "ownerPhone" to resolvedOwnerPhone,
                "entryLat" to field.entryLat,
                "entryLng" to field.entryLng,
                "polygon" to polyList,
                "areaFen" to field.areaFen,
                "isAreaAutoCalculated" to field.isAreaAutoCalculated,
                "notes" to field.notes.trim(),
                "photoUris" to uploadedPhotoUris,
                "updatedAt" to now
            )
        ).await()
    }

    private suspend fun uploadLocalPhotoToFirestore(file: File): String? {
        if (!file.exists() || file.length() <= 0L) return null
        var bytes = ExternalIntents.compressImageToJpegBytes(file, maxDimension = 1280, quality = 72) ?: return null
        // 確保 Base64 後遠低於 Firestore 單文件 1MB 限制
        if (bytes.size > 650_000) {
            bytes = ExternalIntents.compressImageToJpegBytes(file, maxDimension = 960, quality = 60) ?: bytes
        }
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val photoId = "p_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        return runCatching {
            db.collection("field_photos").document(photoId).set(
                mapOf(
                    "id" to photoId,
                    "mimeType" to "image/jpeg",
                    "dataBase64" to b64,
                    "createdAt" to System.currentTimeMillis()
                )
            ).await()
            FirestorePhotoCache.writeToCache(context, photoId, bytes)
            "${FirestorePhotoCache.PREFIX}$photoId"
        }.getOrNull()
    }

    override suspend fun deleteField(fieldId: String) {
        if (!isCurrentMaintainer()) return
        val tasks = db.collection("schedule_tasks").whereEqualTo("fieldId", fieldId).get().await()
        val pickups = db.collection("grain_pickup_requests").whereEqualTo("fieldId", fieldId).get().await()
        val batch = db.batch()
        tasks.documents.forEach { batch.delete(it.reference) }
        pickups.documents.forEach { batch.delete(it.reference) }
        batch.delete(db.collection("field_plots").document(fieldId))
        batch.commit().await()
    }

    override suspend fun addTasksForDate(
        fieldIds: List<String>,
        date: String,
        cropSeason: String,
        workType: WorkType,
        groupId: String?
    ) {
        if (!isCurrentMaintainer() || fieldIds.isEmpty()) return
        val existing = db.collection("schedule_tasks").whereEqualTo("scheduledDate", date).get().await()
        var nextOrder = (existing.documents.maxOfOrNull { (it.getLong("sortOrder") ?: 0L).toInt() } ?: -1) + 1
        val now = System.currentTimeMillis()
        val batch = db.batch()
        fieldIds.forEach { fid ->
            val id = UUID.randomUUID().toString()
            batch.set(
                db.collection("schedule_tasks").document(id),
                mapOf(
                    "id" to id,
                    "fieldId" to fid,
                    "groupId" to groupId,
                    "scheduledDate" to date,
                    "cropSeason" to cropSeason,
                    "workType" to workType.name,
                    "sortOrder" to nextOrder++,
                    "status" to TaskStatus.PENDING.name,
                    "assignedVehicleId" to null,
                    "assignedVehicleName" to null,
                    "completedAt" to null,
                    "completedByName" to null,
                    "updatedAt" to now
                )
            )
        }
        batch.commit().await()
    }

    override suspend fun updateTaskStatus(
        taskId: String,
        newStatus: TaskStatus,
        actorVehicleId: String?,
        actorVehicleName: String?
    ) {
        val now = System.currentTimeMillis()
        val patch = mapOf(
            "status" to newStatus.name,
            "assignedVehicleId" to if (newStatus == TaskStatus.PENDING) null else actorVehicleId,
            "assignedVehicleName" to if (newStatus == TaskStatus.PENDING) null else actorVehicleName,
            "completedAt" to if (newStatus == TaskStatus.COMPLETED) now else null,
            "completedByName" to if (newStatus == TaskStatus.COMPLETED) actorVehicleName else null,
            "updatedAt" to now
        )
        db.collection("schedule_tasks").document(taskId).update(patch).await()
    }

    override suspend fun updateTaskOrder(orderedTaskIds: List<String>) {
        if (!isCurrentMaintainer() || orderedTaskIds.isEmpty()) return
        val now = System.currentTimeMillis()
        val batch = db.batch()
        orderedTaskIds.forEachIndexed { idx, taskId ->
            batch.update(
                db.collection("schedule_tasks").document(taskId),
                mapOf("sortOrder" to idx, "updatedAt" to now)
            )
        }
        batch.commit().await()
    }

    override suspend fun deleteTask(taskId: String) {
        if (!isCurrentMaintainer()) return
        db.collection("schedule_tasks").document(taskId).delete().await()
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
        val resolvedGroup = groupId ?: cachedSession.value?.groupId
        db.collection("grain_pickup_requests").document(id).set(
            mapOf(
                "id" to id,
                "taskId" to taskId,
                "fieldId" to fieldId,
                "groupId" to resolvedGroup,
                "urgency" to urgency.name,
                "requesterVehicleName" to requesterVehicleName,
                "carrierVehicleName" to null,
                "status" to PickupStatus.WAITING.name,
                "note" to note,
                "createdAt" to now,
                "updatedAt" to now
            )
        ).await()
        return id
    }

    override suspend fun updatePickupStatus(
        requestId: String,
        status: PickupStatus,
        carrierVehicleName: String?
    ) {
        val patch = mutableMapOf<String, Any?>(
            "status" to status.name,
            "updatedAt" to System.currentTimeMillis()
        )
        if (!carrierVehicleName.isNullOrBlank()) {
            patch["carrierVehicleName"] = carrierVehicleName
        }
        db.collection("grain_pickup_requests").document(requestId).update(patch).await()
    }

    override suspend fun upsertSelfVehicle(
        displayName: String,
        role: VehicleRole,
        isSharingLocation: Boolean
    ) {
        val session = cachedSession.value ?: return
        val vehId = "veh_${session.userId}"
        val now = System.currentTimeMillis()
        val ref = db.collection("team_vehicles").document(vehId)
        val existing = runCatching { ref.get().await() }.getOrNull()
        val lat = existing?.getDouble("lat") ?: 23.7975
        val lng = existing?.getDouble("lng") ?: 120.4640
        ref.set(
            mapOf(
                "id" to vehId,
                "userId" to session.userId,
                "groupId" to session.groupId,
                "displayName" to displayName,
                "role" to role.name,
                "lat" to lat,
                "lng" to lng,
                "isSharingLocation" to isSharingLocation,
                "isOnline" to true,
                "lastSeenAt" to now
            )
        ).await()
    }

    override suspend fun updateSelfLocation(lat: Double, lng: Double) {
        val session = cachedSession.value ?: return
        if (session.vehicleRole == VehicleRole.NONE) return
        val vehId = "veh_${session.userId}"
        val ref = db.collection("team_vehicles").document(vehId)
        val now = System.currentTimeMillis()
        runCatching {
            ref.update(mapOf("lat" to lat, "lng" to lng, "isOnline" to true, "lastSeenAt" to now)).await()
        }.onFailure {
            ref.set(
                mapOf(
                    "id" to vehId,
                    "userId" to session.userId,
                    "groupId" to session.groupId,
                    "displayName" to session.displayName,
                    "role" to session.vehicleRole.name,
                    "lat" to lat,
                    "lng" to lng,
                    "isSharingLocation" to true,
                    "isOnline" to true,
                    "lastSeenAt" to now
                )
            )
        }
    }

    override suspend fun seedTaiwanDemoDataIfEmpty(forceReset: Boolean) {
        // Firebase 雲端正式版絕不覆蓋使用者的雲端農地資料
    }

    override suspend fun stepSimulatedVehicles() {
        if (!isCurrentMaintainer()) return
        simTick++
        val snap = db.collection("team_vehicles").get().await()
        val now = System.currentTimeMillis()
        val batch = db.batch()
        snap.documents.forEachIndexed { idx, d ->
            if (d.getBoolean("isSharingLocation") == true) {
                val angle = (simTick * 0.35) + (idx * 1.4)
                val lat = (d.getDouble("lat") ?: 23.7975) + sin(angle) * 0.0002
                val lng = (d.getDouble("lng") ?: 120.4640) + cos(angle) * 0.0002
                batch.update(d.reference, mapOf("lat" to lat, "lng" to lng, "lastSeenAt" to now))
            }
        }
        batch.commit().await()
    }

    override suspend fun triggerSimulatedPickupRequest(): String? {
        val fields = db.collection("field_plots").limit(1).get().await().documents
        val firstFieldId = fields.firstOrNull()?.id ?: return null
        return requestGrainPickup(
            taskId = null,
            fieldId = firstFieldId,
            requesterVehicleName = cachedSession.value?.displayName ?: "測試割稻機",
            note = "穀槽快滿了，請準備進來接穀！",
            groupId = cachedSession.value?.groupId,
            urgency = PickupUrgency.FULL
        )
    }

    override suspend fun configureWebSync(enabled: Boolean, serverUrl: String): Result<Unit> = Result.success(Unit)
    override suspend fun syncFromServerNow(): Result<Unit> = Result.success(Unit)

    private fun defaultSessionForFirebaseUser(fbUser: FirebaseUser?): AuthSession {
        val uid = fbUser?.uid.orEmpty()
        val email = fbUser?.email.orEmpty()
        val uname = email.removeSuffix("@farmnav.app").substringBefore("@").ifBlank { "user" }
        val isAdmin = uname.equals("admin", ignoreCase = true)
        return AuthSession(
            token = uid,
            userId = uid,
            username = uname,
            displayName = if (isAdmin) "隊長（維護者）" else uname,
            role = if (isAdmin) UserRole.MAINTAINER else UserRole.USER,
            vehicleRole = if (isAdmin) VehicleRole.HARVESTER else VehicleRole.NONE,
            groupId = if (isAdmin) "group-1" else null,
            isOffline = false
        )
    }

    private fun DocumentSnapshot.toAuthSession(uid: String, fbUser: FirebaseUser?): AuthSession {
        val email = fbUser?.email.orEmpty()
        val fallbackUser = email.removeSuffix("@farmnav.app").substringBefore("@").ifBlank { "user" }
        return AuthSession(
            token = uid,
            userId = uid,
            username = getString("username").orEmpty().ifBlank { fallbackUser },
            displayName = getString("displayName").orEmpty().ifBlank { fallbackUser },
            role = UserRole.fromName(getString("role") ?: "USER"),
            vehicleRole = VehicleRole.fromName(getString("vehicleRole") ?: "NONE"),
            groupId = getString("groupId")?.ifBlank { null },
            isOffline = false
        )
    }

    private fun DocumentSnapshot.toTeamGroup(): TeamGroup? {
        return TeamGroup(
            id = getString("id") ?: id,
            name = getString("name") ?: "未命名群組",
            colorHex = getString("colorHex") ?: "#EA580C"
        )
    }

    private fun DocumentSnapshot.toLandowner(): Landowner? {
        return Landowner(
            id = getString("id") ?: id,
            name = getString("name") ?: "未命名地主",
            phone = getString("phone") ?: "",
            updatedAt = getLong("updatedAt") ?: System.currentTimeMillis()
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun DocumentSnapshot.toFieldPlot(): FieldPlot? {
        val rawPoly = get("polygon") as? List<*>
        val polygon = rawPoly?.mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            val lat = (map["lat"] as? Number)?.toDouble() ?: return@mapNotNull null
            val lng = (map["lng"] as? Number)?.toDouble() ?: return@mapNotNull null
            LatLngPoint(lat, lng)
        }.orEmpty()
        val rawPhotos = (get("photoUris") as? List<*>)?.mapNotNull { it as? String }.orEmpty()
        return FieldPlot(
            id = getString("id") ?: id,
            name = getString("name") ?: "未命名農地",
            landownerId = getString("landownerId")?.ifBlank { null },
            ownerName = getString("ownerName") ?: "",
            ownerPhone = getString("ownerPhone") ?: "",
            entryLat = getDouble("entryLat") ?: 23.7975,
            entryLng = getDouble("entryLng") ?: 120.4640,
            polygon = polygon,
            areaFen = getDouble("areaFen") ?: 0.0,
            isAreaAutoCalculated = getBoolean("isAreaAutoCalculated") ?: false,
            notes = getString("notes") ?: "",
            photoUris = rawPhotos,
            updatedAt = getLong("updatedAt") ?: System.currentTimeMillis()
        )
    }

    private fun DocumentSnapshot.toScheduleTask(): ScheduleTask? {
        val fid = getString("fieldId") ?: return null
        return ScheduleTask(
            id = getString("id") ?: id,
            fieldId = fid,
            groupId = getString("groupId")?.ifBlank { null },
            scheduledDate = getString("scheduledDate") ?: LocalDate.now().toString(),
            cropSeason = getString("cropSeason") ?: "",
            workType = WorkType.fromName(getString("workType") ?: "HARVEST"),
            sortOrder = (getLong("sortOrder") ?: 0L).toInt(),
            status = TaskStatus.fromName(getString("status") ?: "PENDING"),
            assignedVehicleId = getString("assignedVehicleId")?.ifBlank { null },
            assignedVehicleName = getString("assignedVehicleName")?.ifBlank { null },
            completedAt = getLong("completedAt"),
            completedByName = getString("completedByName")?.ifBlank { null },
            updatedAt = getLong("updatedAt") ?: System.currentTimeMillis()
        )
    }

    private fun DocumentSnapshot.toPickupRequest(): GrainPickupRequest? {
        val fid = getString("fieldId") ?: return null
        return GrainPickupRequest(
            id = getString("id") ?: id,
            taskId = getString("taskId")?.ifBlank { null },
            fieldId = fid,
            groupId = getString("groupId")?.ifBlank { null },
            urgency = PickupUrgency.fromName(getString("urgency") ?: "FULL"),
            requesterVehicleName = getString("requesterVehicleName") ?: "",
            carrierVehicleName = getString("carrierVehicleName")?.ifBlank { null },
            status = PickupStatus.fromName(getString("status") ?: "WAITING"),
            note = getString("note") ?: "",
            createdAt = getLong("createdAt") ?: System.currentTimeMillis(),
            updatedAt = getLong("updatedAt") ?: System.currentTimeMillis()
        )
    }

    private fun DocumentSnapshot.toTeamVehicle(selfVehId: String): TeamVehicle? {
        val vid = getString("id") ?: id
        return TeamVehicle(
            id = vid,
            groupId = getString("groupId")?.ifBlank { null },
            displayName = getString("displayName") ?: "農機車輛",
            role = VehicleRole.fromName(getString("role") ?: "NONE"),
            lat = getDouble("lat") ?: 23.7975,
            lng = getDouble("lng") ?: 120.4640,
            isSharingLocation = getBoolean("isSharingLocation") ?: true,
            isOnline = getBoolean("isOnline") ?: false,
            isLocalSelf = (vid == selfVehId),
            lastSeenAt = getLong("lastSeenAt") ?: System.currentTimeMillis()
        )
    }
}
