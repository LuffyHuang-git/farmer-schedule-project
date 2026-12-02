import Foundation
import UIKit
import FirebaseFirestore

/// 寫入動作（對應 Android FirebaseFarmNavRepository 的寫入函式）。
extension FarmNavStore {
    var isMaintainer: Bool { session?.isMaintainer == true }
    private var nowMs: Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

    // MARK: 地主

    @discardableResult
    func upsertLandowner(id: String?, name: String, phone: String) async -> String? {
        guard isMaintainer else { return nil }
        let oid = (id?.isEmpty == false) ? id! : UUID().uuidString
        let cleanName = name.trimmingCharacters(in: .whitespaces).isEmpty ? "未命名地主" : name.trimmingCharacters(in: .whitespaces)
        let cleanPhone = phone.trimmingCharacters(in: .whitespaces)
        let now = nowMs
        do {
            try await db.collection("landowners").document(oid).setData([
                "id": oid, "name": cleanName, "phone": cleanPhone, "createdAt": now, "updatedAt": now])
            let related = try await db.collection("field_plots").whereField("landownerId", isEqualTo: oid).getDocuments()
            if !related.isEmpty {
                let batch = db.batch()
                related.documents.forEach {
                    batch.updateData(["ownerName": cleanName, "ownerPhone": cleanPhone, "updatedAt": now], forDocument: $0.reference)
                }
                try await batch.commit()
            }
            return oid
        } catch { return nil }
    }

    func deleteLandowner(_ id: String) async {
        guard isMaintainer else { return }
        let related = try? await db.collection("field_plots").whereField("landownerId", isEqualTo: id).getDocuments()
        let batch = db.batch()
        related?.documents.forEach { batch.updateData(["landownerId": NSNull(), "updatedAt": nowMs], forDocument: $0.reference) }
        batch.deleteDocument(db.collection("landowners").document(id))
        try? await batch.commit()
    }

    // MARK: 農地

    /// 儲存農地；`newPhotos` 為本次新選的照片，會壓縮後存入 field_photos（與 Android 相同機制）。
    func upsertField(_ field: FieldPlot, newPhotos: [UIImage]) async -> Bool {
        guard isMaintainer else { return false }
        let now = nowMs
        let id = field.id.isEmpty ? UUID().uuidString : field.id

        var ownerId = field.landownerId
        var ownerName = field.ownerName.trimmingCharacters(in: .whitespaces)
        var ownerPhone = field.ownerPhone.trimmingCharacters(in: .whitespaces)

        if let oid = ownerId {
            if let o = landowners.first(where: { $0.id == oid }) {
                ownerName = o.name.isEmpty ? ownerName : o.name
                ownerPhone = o.phone.isEmpty ? ownerPhone : o.phone
            } else { ownerId = nil }
        }
        if ownerId == nil && !ownerName.isEmpty {
            if let m = landowners.first(where: { $0.name.lowercased() == ownerName.lowercased() }) {
                ownerId = m.id
                if ownerPhone.isEmpty { ownerPhone = m.phone }
            } else {
                ownerId = await upsertLandowner(id: nil, name: ownerName, phone: ownerPhone)
            }
        }

        var photoUris = field.photoUris
        for img in newPhotos {
            if let uri = await uploadPhoto(img) { photoUris.append(uri) }
        }

        let poly = field.polygon.map { ["lat": $0.lat, "lng": $0.lng] }
        do {
            try await db.collection("field_plots").document(id).setData([
                "id": id,
                "landownerId": ownerId as Any? ?? NSNull(),
                "name": field.name.trimmingCharacters(in: .whitespaces).isEmpty ? "未命名農地" : field.name.trimmingCharacters(in: .whitespaces),
                "ownerName": ownerName,
                "ownerPhone": ownerPhone,
                "entryLat": field.entryLat,
                "entryLng": field.entryLng,
                "polygon": poly,
                "areaFen": field.areaFen,
                "isAreaAutoCalculated": field.polygon.count >= 3,
                "notes": field.notes.trimmingCharacters(in: .whitespacesAndNewlines),
                "photoUris": photoUris,
                "updatedAt": now
            ])
            return true
        } catch { return false }
    }

    func deleteField(_ id: String) async {
        guard isMaintainer else { return }
        let tasks = try? await db.collection("schedule_tasks").whereField("fieldId", isEqualTo: id).getDocuments()
        let picks = try? await db.collection("grain_pickup_requests").whereField("fieldId", isEqualTo: id).getDocuments()
        let batch = db.batch()
        tasks?.documents.forEach { batch.deleteDocument($0.reference) }
        picks?.documents.forEach { batch.deleteDocument($0.reference) }
        batch.deleteDocument(db.collection("field_plots").document(id))
        try? await batch.commit()
    }

    /// 與 Android 相同：壓縮成 JPEG 後 Base64 存進 field_photos，欄位只記 `fsphoto://<id>`。
    private func uploadPhoto(_ image: UIImage) async -> String? {
        guard var data = image.resized(maxDimension: 1280).jpegData(compressionQuality: 0.72) else { return nil }
        if data.count > 650_000, let d2 = image.resized(maxDimension: 960).jpegData(compressionQuality: 0.6) { data = d2 }
        let photoId = "p_\(nowMs)_\(UUID().uuidString.prefix(6))"
        do {
            try await db.collection("field_photos").document(photoId).setData([
                "id": photoId, "mimeType": "image/jpeg",
                "dataBase64": data.base64EncodedString(), "createdAt": nowMs])
            PhotoCache.shared.store(data, id: photoId)
            return "fsphoto://\(photoId)"
        } catch { return nil }
    }

    // MARK: 排程

    func addTasks(fieldIds: [String], date: String, cropSeason: String, workType: WorkType, groupId: String?) async {
        guard isMaintainer, !fieldIds.isEmpty else { return }
        var next = (tasks.filter { $0.scheduledDate == date }.map(\.sortOrder).max() ?? -1) + 1
        let batch = db.batch()
        let now = nowMs
        for fid in fieldIds {
            let id = UUID().uuidString
            batch.setData([
                "id": id, "fieldId": fid, "groupId": groupId as Any? ?? NSNull(),
                "scheduledDate": date, "cropSeason": cropSeason, "workType": workType.rawValue,
                "sortOrder": next, "status": TaskStatus.PENDING.rawValue,
                "assignedVehicleId": NSNull(), "assignedVehicleName": NSNull(),
                "completedAt": NSNull(), "completedByName": NSNull(), "updatedAt": now
            ], forDocument: db.collection("schedule_tasks").document(id))
            next += 1
        }
        try? await batch.commit()
    }

    func setTaskStatus(_ task: ScheduleTask, _ status: TaskStatus) async {
        let name = session?.displayName ?? ""
        let now = nowMs
        try? await db.collection("schedule_tasks").document(task.id).updateData([
            "status": status.rawValue,
            "assignedVehicleId": status == .PENDING ? NSNull() : "veh_\(session?.userId ?? "")",
            "assignedVehicleName": status == .PENDING ? NSNull() : name,
            "completedAt": status == .COMPLETED ? now : NSNull(),
            "completedByName": status == .COMPLETED ? name : NSNull(),
            "updatedAt": now
        ])
    }

    func reorderTasks(_ orderedIds: [String]) async {
        guard isMaintainer, !orderedIds.isEmpty else { return }
        let batch = db.batch()
        let now = nowMs
        for (i, id) in orderedIds.enumerated() {
            batch.updateData(["sortOrder": i, "updatedAt": now], forDocument: db.collection("schedule_tasks").document(id))
        }
        try? await batch.commit()
    }

    func deleteTask(_ id: String) async {
        guard isMaintainer else { return }
        try? await db.collection("schedule_tasks").document(id).delete()
    }

    // MARK: 載穀

    func requestPickup(task: ScheduleTask?, fieldId: String, urgency: PickupUrgency, note: String) async {
        let id = UUID().uuidString
        let now = nowMs
        try? await db.collection("grain_pickup_requests").document(id).setData([
            "id": id, "taskId": task?.id as Any? ?? NSNull(), "fieldId": fieldId,
            "groupId": session?.groupId as Any? ?? NSNull(), "urgency": urgency.rawValue,
            "requesterVehicleName": session?.displayName ?? "", "carrierVehicleName": NSNull(),
            "status": PickupStatus.WAITING.rawValue, "note": note, "createdAt": now, "updatedAt": now])
    }

    func updatePickup(_ req: GrainPickupRequest, status: PickupStatus) async {
        var patch: [String: Any] = ["status": status.rawValue, "updatedAt": nowMs]
        if status != .WAITING, let n = session?.displayName { patch["carrierVehicleName"] = n }
        try? await db.collection("grain_pickup_requests").document(req.id).updateData(patch)
    }

    // MARK: 車輛

    func upsertSelfVehicle(name: String, role: VehicleRole, sharing: Bool) async {
        guard let s = session else { return }
        let vid = "veh_\(s.userId)"
        let existing = try? await db.collection("team_vehicles").document(vid).getDocument()
        let d = existing?.data()
        try? await db.collection("team_vehicles").document(vid).setData([
            "id": vid, "userId": s.userId, "groupId": s.groupId as Any? ?? NSNull(),
            "displayName": name, "role": role.rawValue,
            "lat": (d?["lat"] as? NSNumber)?.doubleValue ?? 23.7975,
            "lng": (d?["lng"] as? NSNumber)?.doubleValue ?? 120.4640,
            "isSharingLocation": sharing, "isOnline": true, "lastSeenAt": nowMs])
        try? await db.collection("users").document(s.userId).updateData(["vehicleRole": role.rawValue, "updatedAt": nowMs])
        session?.vehicleRole = role
    }

    func updateSelfLocation(lat: Double, lng: Double) async {
        guard let s = session, s.vehicleRole != .NONE else { return }
        let vid = "veh_\(s.userId)"
        let ref = db.collection("team_vehicles").document(vid)
        do {
            try await ref.updateData(["lat": lat, "lng": lng, "isOnline": true, "lastSeenAt": nowMs])
        } catch {
            try? await ref.setData([
                "id": vid, "userId": s.userId, "groupId": s.groupId as Any? ?? NSNull(),
                "displayName": s.displayName, "role": s.vehicleRole.rawValue, "lat": lat, "lng": lng,
                "isSharingLocation": true, "isOnline": true, "lastSeenAt": nowMs])
        }
    }
}

extension UIImage {
    func resized(maxDimension: CGFloat) -> UIImage {
        let longest = max(size.width, size.height)
        guard longest > maxDimension else { return self }
        let scale = maxDimension / longest
        let newSize = CGSize(width: size.width * scale, height: size.height * scale)
        return UIGraphicsImageRenderer(size: newSize).image { _ in draw(in: CGRect(origin: .zero, size: newSize)) }
    }
}
