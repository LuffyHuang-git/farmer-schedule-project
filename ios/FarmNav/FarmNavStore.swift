import Foundation
import FirebaseCore
import FirebaseAuth
import FirebaseFirestore

/// 與 Android 版共用同一個 Firebase 專案（farmer-teams）。
/// 資料集合與欄位名稱需與 Android / Web 完全一致。
@MainActor
final class FarmNavStore: ObservableObject {
    @Published var session: AuthSession?
    @Published var isLoading = true
    @Published var groups: [TeamGroup] = []
    @Published var landowners: [Landowner] = []
    @Published var fields: [FieldPlot] = []
    @Published var tasks: [ScheduleTask] = []
    @Published var pickups: [GrainPickupRequest] = []
    @Published var vehicles: [TeamVehicle] = []

    let db = Firestore.firestore()
    private var authHandle: AuthStateDidChangeListenerHandle?
    private var listeners: [ListenerRegistration] = []

    init() {
        let settings = FirestoreSettings()
        settings.cacheSettings = PersistentCacheSettings()
        db.settings = settings

        authHandle = Auth.auth().addStateDidChangeListener { [weak self] _, user in
            Task { @MainActor in
                guard let self else { return }
                self.stopListening()
                if let user {
                    await self.loadSession(user)
                    self.startListening()
                    self.startListeningExtra()
                } else {
                    self.session = nil
                    self.groups = []; self.landowners = []; self.fields = []; self.tasks = []
                    self.pickups = []; self.vehicles = []
                }
                self.isLoading = false
            }
        }
    }

    // MARK: - Auth

    func login(username: String, password: String) async throws {
        let clean = username.trimmingCharacters(in: .whitespaces).lowercased()
        guard !clean.isEmpty else { throw NSError(domain: "FarmNav", code: 1, userInfo: [NSLocalizedDescriptionKey: "請輸入登入帳號"]) }
        let email = clean.contains("@") ? clean : "\(clean)@farmnav.app"
        do {
            _ = try await Auth.auth().signIn(withEmail: email, password: password)
        } catch {
            throw NSError(domain: "FarmNav", code: 2, userInfo: [NSLocalizedDescriptionKey: "帳號或密碼錯誤，請重新確認"])
        }
    }

    func logout() {
        try? Auth.auth().signOut()
    }

    private func loadSession(_ user: User) async {
        let fallback = (user.email ?? "user").components(separatedBy: "@").first ?? "user"
        if let snap = try? await db.collection("users").document(user.uid).getDocument(), snap.exists, let d = snap.data() {
            session = AuthSession(
                userId: user.uid,
                username: d["username"] as? String ?? fallback,
                displayName: (d["displayName"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? fallback,
                role: UserRole.from(d["role"] as? String),
                vehicleRole: VehicleRole.from(d["vehicleRole"] as? String),
                groupId: (d["groupId"] as? String).flatMap { $0.isEmpty ? nil : $0 }
            )
        } else {
            session = AuthSession(userId: user.uid, username: fallback, displayName: fallback,
                                  role: .USER, vehicleRole: .HARVESTER, groupId: nil)
        }
    }

    // MARK: - Realtime listeners

    private func startListening() {
        listeners.append(db.collection("team_groups").addSnapshotListener { [weak self] snap, _ in
            guard let docs = snap?.documents else { return }
            let list = docs.map { d -> TeamGroup in
                let x = d.data()
                return TeamGroup(id: x["id"] as? String ?? d.documentID,
                                 name: x["name"] as? String ?? "未命名群組",
                                 colorHex: x["colorHex"] as? String ?? "#EA580C")
            }.sorted { $0.id < $1.id }
            Task { @MainActor in self?.groups = list }
        })
        listeners.append(db.collection("landowners").addSnapshotListener { [weak self] snap, _ in
            guard let docs = snap?.documents else { return }
            let list = docs.map { d -> Landowner in
                let x = d.data()
                return Landowner(id: x["id"] as? String ?? d.documentID,
                                 name: x["name"] as? String ?? "未命名地主",
                                 phone: x["phone"] as? String ?? "",
                                 updatedAt: (x["updatedAt"] as? NSNumber)?.int64Value ?? 0)
            }.sorted { $0.updatedAt > $1.updatedAt }
            Task { @MainActor in self?.landowners = list }
        })
        listeners.append(db.collection("field_plots").addSnapshotListener { [weak self] snap, _ in
            guard let docs = snap?.documents else { return }
            let list = docs.map { Self.parseField($0) }.sorted { $0.updatedAt > $1.updatedAt }
            Task { @MainActor in self?.fields = list }
        })
        listeners.append(db.collection("schedule_tasks").addSnapshotListener { [weak self] snap, _ in
            guard let docs = snap?.documents else { return }
            let list = docs.compactMap { Self.parseTask($0) }
                .sorted { ($0.scheduledDate, $0.sortOrder) < ($1.scheduledDate, $1.sortOrder) }
            Task { @MainActor in self?.tasks = list }
        })
    }

    private func startListeningExtra() {
        listeners.append(db.collection("grain_pickup_requests").addSnapshotListener { [weak self] snap, _ in
            guard let docs = snap?.documents else { return }
            let list = docs.compactMap { d -> GrainPickupRequest? in
                let x = d.data()
                guard let fid = x["fieldId"] as? String else { return nil }
                func opt(_ k: String) -> String? { (x[k] as? String).flatMap { $0.isEmpty ? nil : $0 } }
                return GrainPickupRequest(
                    id: x["id"] as? String ?? d.documentID, taskId: opt("taskId"), fieldId: fid,
                    groupId: opt("groupId"), urgency: PickupUrgency.from(x["urgency"] as? String),
                    requesterVehicleName: x["requesterVehicleName"] as? String ?? "",
                    carrierVehicleName: opt("carrierVehicleName"),
                    status: PickupStatus.from(x["status"] as? String),
                    note: x["note"] as? String ?? "",
                    createdAt: (x["createdAt"] as? NSNumber)?.int64Value ?? 0,
                    updatedAt: (x["updatedAt"] as? NSNumber)?.int64Value ?? 0)
            }.sorted { $0.createdAt > $1.createdAt }
            Task { @MainActor in self?.pickups = list }
        })
        listeners.append(db.collection("team_vehicles").addSnapshotListener { [weak self] snap, _ in
            guard let docs = snap?.documents else { return }
            let list = docs.map { d -> TeamVehicle in
                let x = d.data()
                return TeamVehicle(
                    id: x["id"] as? String ?? d.documentID,
                    groupId: (x["groupId"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                    displayName: x["displayName"] as? String ?? "農機車輛",
                    role: VehicleRole.from(x["role"] as? String),
                    lat: (x["lat"] as? NSNumber)?.doubleValue ?? 23.7975,
                    lng: (x["lng"] as? NSNumber)?.doubleValue ?? 120.4640,
                    isSharingLocation: x["isSharingLocation"] as? Bool ?? true,
                    isOnline: x["isOnline"] as? Bool ?? false,
                    lastSeenAt: (x["lastSeenAt"] as? NSNumber)?.int64Value ?? 0)
            }.sorted { $0.displayName < $1.displayName }
            Task { @MainActor in self?.vehicles = list }
        })
    }

    private func stopListening() {
        listeners.forEach { $0.remove() }
        listeners = []
    }

    nonisolated private static func parseField(_ d: QueryDocumentSnapshot) -> FieldPlot {
        let x = d.data()
        let poly = (x["polygon"] as? [[String: Any]] ?? []).compactMap { p -> LatLngPoint? in
            guard let lat = (p["lat"] as? NSNumber)?.doubleValue, let lng = (p["lng"] as? NSNumber)?.doubleValue else { return nil }
            return LatLngPoint(lat: lat, lng: lng)
        }
        let ownerId = (x["landownerId"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        return FieldPlot(
            id: x["id"] as? String ?? d.documentID,
            name: x["name"] as? String ?? "未命名農地",
            landownerId: ownerId,
            ownerName: x["ownerName"] as? String ?? "",
            ownerPhone: x["ownerPhone"] as? String ?? "",
            entryLat: (x["entryLat"] as? NSNumber)?.doubleValue ?? 23.7975,
            entryLng: (x["entryLng"] as? NSNumber)?.doubleValue ?? 120.4640,
            polygon: poly,
            areaFen: (x["areaFen"] as? NSNumber)?.doubleValue ?? 0,
            notes: x["notes"] as? String ?? "",
            photoUris: x["photoUris"] as? [String] ?? [],
            updatedAt: (x["updatedAt"] as? NSNumber)?.int64Value ?? 0
        )
    }

    nonisolated private static func parseTask(_ d: QueryDocumentSnapshot) -> ScheduleTask? {
        let x = d.data()
        guard let fid = x["fieldId"] as? String else { return nil }
        func opt(_ k: String) -> String? { (x[k] as? String).flatMap { $0.isEmpty ? nil : $0 } }
        return ScheduleTask(
            id: x["id"] as? String ?? d.documentID,
            fieldId: fid,
            groupId: opt("groupId"),
            scheduledDate: x["scheduledDate"] as? String ?? "",
            cropSeason: x["cropSeason"] as? String ?? "",
            workType: WorkType.from(x["workType"] as? String),
            sortOrder: (x["sortOrder"] as? NSNumber)?.intValue ?? 0,
            status: TaskStatus.from(x["status"] as? String),
            assignedVehicleName: opt("assignedVehicleName"),
            completedAt: (x["completedAt"] as? NSNumber)?.int64Value,
            completedByName: opt("completedByName"),
            updatedAt: (x["updatedAt"] as? NSNumber)?.int64Value ?? 0
        )
    }

    // MARK: - Actions

    func completeTask(_ task: ScheduleTask) async {
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        let name = session?.displayName ?? ""
        try? await db.collection("schedule_tasks").document(task.id).updateData([
            "status": TaskStatus.COMPLETED.rawValue,
            "assignedVehicleName": name,
            "completedAt": now,
            "completedByName": name,
            "updatedAt": now
        ])
    }

    func field(for id: String) -> FieldPlot? { fields.first { $0.id == id } }
}
