import Foundation
import CoreLocation

/// 農地幾何工具（移植自 Android GeoUtils.kt，演算法一致）。
enum GeoUtils {
    static let earthRadius = 6_371_000.0
    static let sqMetersPerFen = 969.917355

    static func polygonAreaSqMeters(_ pts: [LatLngPoint]) -> Double {
        guard pts.count >= 3 else { return 0 }
        let refLat = (pts.map(\.lat).reduce(0, +) / Double(pts.count)) * .pi / 180
        let cosRef = cos(refLat)
        let proj = pts.map { ($0.lng * .pi / 180 * earthRadius * cosRef, $0.lat * .pi / 180 * earthRadius) }
        var sum = 0.0
        for i in proj.indices {
            let (x1, y1) = proj[i]
            let (x2, y2) = proj[(i + 1) % proj.count]
            sum += x1 * y2 - x2 * y1
        }
        return abs(sum) / 2
    }

    static func polygonAreaFen(_ pts: [LatLngPoint]) -> Double {
        let sq = polygonAreaSqMeters(pts)
        return sq <= 0 ? 0 : sq / sqMetersPerFen
    }

    static func distanceKm(_ lat1: Double, _ lng1: Double, _ lat2: Double, _ lng2: Double) -> Double {
        let dLat = (lat2 - lat1) * .pi / 180
        let dLng = (lng2 - lng1) * .pi / 180
        let a = sin(dLat / 2) * sin(dLat / 2)
            + cos(lat1 * .pi / 180) * cos(lat2 * .pi / 180) * sin(dLng / 2) * sin(dLng / 2)
        return earthRadius * 2 * atan2(sqrt(a), sqrt(1 - a)) / 1000
    }

    static func formatDistance(_ km: Double?) -> String {
        guard let km else { return "--" }
        return km < 1 ? String(format: "%.0f 公尺", km * 1000) : String(format: "%.1f 公里", km)
    }

    static func centroid(_ pts: [LatLngPoint]) -> LatLngPoint? {
        guard !pts.isEmpty else { return nil }
        return LatLngPoint(lat: pts.map(\.lat).reduce(0, +) / Double(pts.count),
                           lng: pts.map(\.lng).reduce(0, +) / Double(pts.count))
    }

    /// 手指一筆畫軌跡 → 凸包去雜點 → Visvalingam-Whyatt 簡化成 4 個角點。
    static func simplifyStrokeToFourCorners(_ stroke: [LatLngPoint]) -> [LatLngPoint] {
        if stroke.count <= 4 { return stroke }
        let refLat = (stroke.map(\.lat).reduce(0, +) / Double(stroke.count)) * .pi / 180
        let cosRef = cos(refLat)
        struct P { var x: Double; var y: Double; var orig: LatLngPoint }
        var seen = Set<String>()
        var pts: [P] = []
        for p in stroke {
            let x = p.lng * .pi / 180 * earthRadius * cosRef
            let y = p.lat * .pi / 180 * earthRadius
            let key = "\(Int64(x * 10))_\(Int64(y * 10))"
            if seen.insert(key).inserted { pts.append(P(x: x, y: y, orig: p)) }
        }
        if pts.count <= 4 { return pts.map(\.orig) }

        let sorted = pts.sorted { $0.x != $1.x ? $0.x < $1.x : $0.y < $1.y }
        func cross(_ o: P, _ a: P, _ b: P) -> Double { (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x) }
        var lower: [P] = []
        for p in sorted {
            while lower.count >= 2 && cross(lower[lower.count - 2], lower[lower.count - 1], p) <= 0 { lower.removeLast() }
            lower.append(p)
        }
        var upper: [P] = []
        for p in sorted.reversed() {
            while upper.count >= 2 && cross(upper[upper.count - 2], upper[upper.count - 1], p) <= 0 { upper.removeLast() }
            upper.append(p)
        }
        var hull = Array(lower.dropLast()) + Array(upper.dropLast())
        if hull.count <= 4 { return hull.map(\.orig) }

        func tri(_ a: P, _ b: P, _ c: P) -> Double {
            abs((a.x * (b.y - c.y) + b.x * (c.y - a.y) + c.x * (a.y - b.y)) / 2)
        }
        while hull.count > 4 {
            var minIdx = 0
            var minArea = Double.greatestFiniteMagnitude
            let n = hull.count
            for i in 0..<n {
                let area = tri(hull[(i - 1 + n) % n], hull[i], hull[(i + 1) % n])
                if area < minArea { minArea = area; minIdx = i }
            }
            hull.remove(at: minIdx)
        }
        return hull.map(\.orig)
    }
}
