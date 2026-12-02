import Foundation

struct LatLngPoint: Hashable {
    var lat: Double
    var lng: Double
}

enum WorkType: String, CaseIterable {
    case HARVEST, TILLING, OTHER
    var label: String {
        switch self {
        case .HARVEST: return "割稻"
        case .TILLING: return "耕田／打田"
        case .OTHER: return "其他農務"
        }
    }
    static func from(_ s: String?) -> WorkType { WorkType(rawValue: s ?? "") ?? .HARVEST }
}

enum TaskStatus: String {
    case PENDING, IN_PROGRESS, COMPLETED
    var label: String {
        switch self {
        case .PENDING: return "待作業"
        case .IN_PROGRESS: return "作業中"
        case .COMPLETED: return "已完成"
        }
    }
    static func from(_ s: String?) -> TaskStatus { TaskStatus(rawValue: s ?? "") ?? .PENDING }
}

enum UserRole: String {
    case MAINTAINER, USER
    var label: String { self == .MAINTAINER ? "維護者" : "一般使用者" }
    static func from(_ s: String?) -> UserRole { UserRole(rawValue: s ?? "") ?? .USER }
}

enum VehicleRole: String, CaseIterable {
    case NONE, HARVESTER, TRACTOR, GRAIN_TRUCK
    var label: String {
        switch self {
        case .NONE: return "無"
        case .HARVESTER: return "割稻機"
        case .TRACTOR: return "耕耘機"
        case .GRAIN_TRUCK: return "載稻車"
        }
    }
    static func from(_ s: String?) -> VehicleRole { VehicleRole(rawValue: s ?? "") ?? .NONE }
}

struct AuthSession {
    var userId: String
    var username: String
    var displayName: String
    var role: UserRole
    var vehicleRole: VehicleRole
    var groupId: String?
    var isMaintainer: Bool { role == .MAINTAINER }
}

struct TeamGroup: Identifiable, Hashable {
    var id: String
    var name: String
    var colorHex: String
}

struct Landowner: Identifiable, Hashable {
    var id: String
    var name: String
    var phone: String
    var updatedAt: Int64
}

struct FieldPlot: Identifiable, Hashable {
    var id: String
    var name: String
    var landownerId: String?
    var ownerName: String
    var ownerPhone: String
    var entryLat: Double
    var entryLng: Double
    var polygon: [LatLngPoint]
    var areaFen: Double
    var notes: String
    var photoUris: [String]
    var updatedAt: Int64
}

struct ScheduleTask: Identifiable, Hashable {
    var id: String
    var fieldId: String
    var groupId: String?
    var scheduledDate: String
    var cropSeason: String
    var workType: WorkType
    var sortOrder: Int
    var status: TaskStatus
    var assignedVehicleName: String?
    var completedAt: Int64?
    var completedByName: String?
    var updatedAt: Int64
}
