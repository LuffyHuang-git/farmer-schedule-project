import Foundation

enum PickupStatus: String {
    case WAITING, EN_ROUTE, DONE
    var label: String {
        switch self {
        case .WAITING: return "呼叫載穀中"
        case .EN_ROUTE: return "載稻車前往中"
        case .DONE: return "已載畢"
        }
    }
    static func from(_ s: String?) -> PickupStatus { PickupStatus(rawValue: s ?? "") ?? .WAITING }
}

enum PickupUrgency: String, CaseIterable {
    case ALMOST_FULL, FULL
    var label: String { self == .FULL ? "滿了！馬上來" : "快滿了（先準備）" }
    static func from(_ s: String?) -> PickupUrgency { PickupUrgency(rawValue: s ?? "") ?? .FULL }
}

struct GrainPickupRequest: Identifiable, Hashable {
    var id: String
    var taskId: String?
    var fieldId: String
    var groupId: String?
    var urgency: PickupUrgency
    var requesterVehicleName: String
    var carrierVehicleName: String?
    var status: PickupStatus
    var note: String
    var createdAt: Int64
    var updatedAt: Int64
}

struct TeamVehicle: Identifiable, Hashable {
    var id: String
    var groupId: String?
    var displayName: String
    var role: VehicleRole
    var lat: Double
    var lng: Double
    var isSharingLocation: Bool
    var isOnline: Bool
    var lastSeenAt: Int64
}
