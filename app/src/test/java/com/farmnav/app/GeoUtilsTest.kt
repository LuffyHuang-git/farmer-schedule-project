package com.farmnav.app

import com.farmnav.app.data.model.FieldPlot
import com.farmnav.app.data.model.LatLngPoint
import com.farmnav.app.data.model.ScheduleItemWithField
import com.farmnav.app.data.model.ScheduleTask
import com.farmnav.app.data.model.WorkType
import com.farmnav.app.domain.GeoUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoUtilsTest {

    @Test
    fun `rectangle around 100m x 97m equals roughly 10 fen or 1 jia`() {
        // 約 100m x 97m = 9700 平方公尺 ≈ 10 分（1 甲）
        // 在北緯 23.8 度：1 度緯度 ≈ 111,195m，1 度經度 ≈ 101,740m
        val dLat = 100.0 / 111_195.0
        val dLng = 97.0 / 101_740.0
        val lat0 = 23.8000
        val lng0 = 120.4600

        val poly = listOf(
            LatLngPoint(lat0, lng0),
            LatLngPoint(lat0, lng0 + dLng),
            LatLngPoint(lat0 + dLat, lng0 + dLng),
            LatLngPoint(lat0 + dLat, lng0)
        )

        val sqMeters = GeoUtils.calculatePolygonAreaSqMeters(poly)
        val fen = GeoUtils.calculatePolygonAreaFen(poly)

        assertTrue("面積應接近 9700 平方公尺，實測=$sqMeters", sqMeters in 9400.0..10000.0)
        assertEquals(10.0, fen, 0.4)
        assertEquals(1.0, GeoUtils.fenToJia(fen), 0.05)
    }

    @Test
    fun `polygon with fewer than 3 points has zero area`() {
        val pts = listOf(LatLngPoint(23.8, 120.4), LatLngPoint(23.81, 120.41))
        assertEquals(0.0, GeoUtils.calculatePolygonAreaSqMeters(pts), 0.0001)
        assertEquals(0.0, GeoUtils.calculatePolygonAreaFen(pts), 0.0001)
    }

    @Test
    fun `sortScheduleByDistance orders nearest field first`() {
        val originLat = 23.7960
        val originLng = 120.4640

        val farField = FieldPlot(
            id = "far",
            name = "遠田",
            ownerName = "甲",
            ownerPhone = "",
            entryLat = 23.8200,
            entryLng = 120.4900
        )
        val nearField = FieldPlot(
            id = "near",
            name = "近田",
            ownerName = "乙",
            ownerPhone = "",
            entryLat = 23.7965,
            entryLng = 120.4642
        )
        val midField = FieldPlot(
            id = "mid",
            name = "中田",
            ownerName = "丙",
            ownerPhone = "",
            entryLat = 23.8020,
            entryLng = 120.4700
        )

        val items = listOf(farField, midField, nearField).mapIndexed { i, f ->
            ScheduleItemWithField(
                task = ScheduleTask(
                    id = "t-$i",
                    fieldId = f.id,
                    scheduledDate = "2026-11-29",
                    cropSeason = "2026 二期稻",
                    workType = WorkType.HARVEST,
                    sortOrder = i
                ),
                field = f
            )
        }

        val sorted = GeoUtils.sortScheduleByDistance(items, originLat, originLng)
        assertEquals(listOf("near", "mid", "far"), sorted.map { it.field.id })
        assertTrue((sorted[0].distanceKm ?: 99.0) < (sorted[1].distanceKm ?: 0.0))
        assertTrue((sorted[1].distanceKm ?: 99.0) < (sorted[2].distanceKm ?: 0.0))
    }

    @Test
    fun `formatAreaFenJia formats fen and jia clearly`() {
        assertEquals("未填面積", GeoUtils.formatAreaFenJia(0.0))
        assertTrue(GeoUtils.formatAreaFenJia(3.5).contains("3.5 分"))
        assertTrue(GeoUtils.formatAreaFenJia(12.5).contains("1.25 甲"))
    }

    @Test
    fun `simplifyStrokeToFourCorners reduces noisy finger loop to 4 accurate corners`() {
        // 模擬手指繞一塊斜向農地畫出 40 個點
        val corners = listOf(
            LatLngPoint(23.7980, 120.4620),
            LatLngPoint(23.7984, 120.4630),
            LatLngPoint(23.7991, 120.4627),
            LatLngPoint(23.7987, 120.4617)
        )
        val stroke = mutableListOf<LatLngPoint>()
        for (i in corners.indices) {
            val a = corners[i]
            val b = corners[(i + 1) % corners.size]
            for (step in 0 until 10) {
                val t = step / 10.0
                stroke.add(
                    LatLngPoint(
                        lat = a.lat + (b.lat - a.lat) * t,
                        lng = a.lng + (b.lng - a.lng) * t
                    )
                )
            }
        }
        val simplified = GeoUtils.simplifyStrokeToFourCorners(stroke)
        assertEquals(4, simplified.size)
        val origArea = GeoUtils.calculatePolygonAreaFen(corners)
        val newArea = GeoUtils.calculatePolygonAreaFen(simplified)
        assertEquals(origArea, newArea, 0.25)
    }
}
