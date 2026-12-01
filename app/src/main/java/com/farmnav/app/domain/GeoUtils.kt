package com.farmnav.app.domain

import com.farmnav.app.data.model.LatLngPoint
import com.farmnav.app.data.model.ScheduleItemWithField
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 台灣農地幾何與距離計算工具（純 Kotlin，無 Android 框架依賴，便於單元測試）。
 */
object GeoUtils {
    private const val EARTH_RADIUS_METERS = 6_371_000.0

    // 台灣 1 甲 = 9699.17355 平方公尺，1 分 = 0.1 甲 = 969.917355 平方公尺
    const val SQ_METERS_PER_FEN = 969.917355
    const val FEN_PER_JIA = 10.0

    /**
     * 以球面局部等面積投影（Shoelace 公式）計算多邊形面積（平方公尺）。
     * 適用於農地等級尺度（數十公尺至數公里），精度極高。
     */
    fun calculatePolygonAreaSqMeters(points: List<LatLngPoint>): Double {
        if (points.size < 3) return 0.0

        val refLatRad = Math.toRadians(points.map { it.lat }.average())
        val cosRefLat = cos(refLatRad)

        val projected = points.map { pt ->
            val x = Math.toRadians(pt.lng) * EARTH_RADIUS_METERS * cosRefLat
            val y = Math.toRadians(pt.lat) * EARTH_RADIUS_METERS
            x to y
        }

        var sum = 0.0
        for (i in projected.indices) {
            val (x1, y1) = projected[i]
            val (x2, y2) = projected[(i + 1) % projected.size]
            sum += (x1 * y2) - (x2 * y1)
        }
        return abs(sum) / 2.0
    }

    fun sqMetersToFen(sqMeters: Double): Double {
        if (sqMeters <= 0.0) return 0.0
        return sqMeters / SQ_METERS_PER_FEN
    }

    fun calculatePolygonAreaFen(points: List<LatLngPoint>): Double {
        return sqMetersToFen(calculatePolygonAreaSqMeters(points))
    }

    fun fenToJia(fen: Double): Double = fen / FEN_PER_JIA

    fun formatAreaFenJia(fen: Double): String {
        if (fen <= 0.0) return "未填面積"
        val jia = fenToJia(fen)
        return if (fen >= 10.0) {
            String.format(Locale.TAIWAN, "%.2f 甲（%.1f 分）", jia, fen)
        } else {
            String.format(Locale.TAIWAN, "%.1f 分（%.2f 甲）", fen, jia)
        }
    }

    /**
     * Haversine 公式計算兩點間直線距離（公里）。
     */
    fun distanceKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLng / 2) * sin(dLng / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return (EARTH_RADIUS_METERS * c) / 1000.0
    }

    fun formatDistance(distanceKm: Double?): String {
        if (distanceKm == null) return "--"
        return if (distanceKm < 1.0) {
            String.format(Locale.TAIWAN, "%.0f 公尺", distanceKm * 1000.0)
        } else {
            String.format(Locale.TAIWAN, "%.1f 公里", distanceKm)
        }
    }

    /**
     * 依與起點座標的距離由近到遠排序排程清單。
     */
    fun sortScheduleByDistance(
        items: List<ScheduleItemWithField>,
        originLat: Double,
        originLng: Double
    ): List<ScheduleItemWithField> {
        return items
            .map { item ->
                val dist = distanceKm(originLat, originLng, item.field.entryLat, item.field.entryLng)
                item.copy(distanceKm = dist)
            }
            .sortedBy { it.distanceKm ?: Double.MAX_VALUE }
    }

    fun calculateCentroid(points: List<LatLngPoint>): LatLngPoint? {
        if (points.isEmpty()) return null
        return LatLngPoint(
            lat = points.map { it.lat }.average(),
            lng = points.map { it.lng }.average()
        )
    }

    /**
     * 將手指一筆畫出的農田軌跡自動簡化成最貼合的 4 個角點（支援斜向四邊形與梯形）。
     * 步驟：先以 2D 凸包（Andrew's Monotone Chain）濾除手抖雜點，
     * 再以 Visvalingam-Whyatt 迭代移除最小面積三角形頂點，直到剩下最關鍵的 4 個角點。
     */
    fun simplifyStrokeToFourCorners(stroke: List<LatLngPoint>): List<LatLngPoint> {
        if (stroke.size <= 4) return stroke

        val refLatRad = Math.toRadians(stroke.map { it.lat }.average())
        val cosRef = cos(refLatRad)

        data class Pt2D(val x: Double, val y: Double, val orig: LatLngPoint)

        val pts = stroke.map { p ->
            Pt2D(
                x = Math.toRadians(p.lng) * EARTH_RADIUS_METERS * cosRef,
                y = Math.toRadians(p.lat) * EARTH_RADIUS_METERS,
                orig = p
            )
        }.distinctBy { "${(it.x * 10).toLong()}_${(it.y * 10).toLong()}" }

        if (pts.size <= 4) return pts.map { it.orig }

        val sorted = pts.sortedWith(compareBy<Pt2D> { it.x }.thenBy { it.y })
        fun cross(o: Pt2D, a: Pt2D, b: Pt2D): Double =
            (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)

        val lower = mutableListOf<Pt2D>()
        for (p in sorted) {
            while (lower.size >= 2 && cross(lower[lower.size - 2], lower[lower.size - 1], p) <= 0.0) {
                lower.removeAt(lower.lastIndex)
            }
            lower.add(p)
        }
        val upper = mutableListOf<Pt2D>()
        for (p in sorted.asReversed()) {
            while (upper.size >= 2 && cross(upper[upper.size - 2], upper[upper.size - 1], p) <= 0.0) {
                upper.removeAt(upper.lastIndex)
            }
            upper.add(p)
        }

        val hull = (lower.dropLast(1) + upper.dropLast(1)).toMutableList()
        if (hull.size <= 4) return hull.map { it.orig }

        fun triangleArea(a: Pt2D, b: Pt2D, c: Pt2D): Double =
            abs((a.x * (b.y - c.y) + b.x * (c.y - a.y) + c.x * (a.y - b.y)) / 2.0)

        while (hull.size > 4) {
            var minIdx = 0
            var minArea = Double.MAX_VALUE
            val n = hull.size
            for (i in 0 until n) {
                val prev = hull[(i - 1 + n) % n]
                val curr = hull[i]
                val next = hull[(i + 1) % n]
                val area = triangleArea(prev, curr, next)
                if (area < minArea) {
                    minArea = area
                    minIdx = i
                }
            }
            hull.removeAt(minIdx)
        }

        return hull.map { it.orig }
    }

    fun normalizeAngleDeg(deg: Double): Double {
        val mod = deg % 360.0
        return if (mod < 0) mod + 360.0 else mod
    }

    @Suppress("unused")
    private fun degToRad(deg: Double): Double = deg * PI / 180.0
}
