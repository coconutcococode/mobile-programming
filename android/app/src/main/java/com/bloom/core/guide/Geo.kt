package com.bloom.core.guide

import com.bloom.core.model.LatLng
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** 길안내용 거리 계산. 도시 안 짧은 거리(수 km 이내)를 전제로 한다. */
object Geo {
    private const val EARTH_RADIUS_METERS = 6_371_000.0

    /** 두 지점 사이 거리(m). */
    fun distanceMeters(a: LatLng, b: LatLng): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLat = lat2 - lat1
        val dLng = Math.toRadians(b.longitude - a.longitude)
        val h = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLng / 2) * sin(dLng / 2)
        return 2 * EARTH_RADIUS_METERS * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** 점에서 경로선(점을 순서대로 이은 선)까지 가장 가까운 거리(m). 경로선이 비어 있으면 null. */
    fun distanceToPathMeters(point: LatLng, path: List<LatLng>): Double? = when (path.size) {
        0 -> null
        1 -> distanceMeters(point, path[0])
        else -> path.zipWithNext().minOf { (a, b) -> distanceToSegmentMeters(point, a, b) }
    }

    /** [from] 에서 [to] 를 바라보는 방위(도). 북 = 0, 시계 방향으로 동 = 90 · 남 = 180 · 서 = 270 */
    fun bearingDegrees(from: LatLng, to: LatLng): Double {
        val lat1 = Math.toRadians(from.latitude)
        val lat2 = Math.toRadians(to.latitude)
        val dLng = Math.toRadians(to.longitude - from.longitude)
        val y = sin(dLng) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLng)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    /**
     * 경로선 위에서 [point] 와 가장 가까운 곳부터 선을 따라 [aheadMeters] 만큼 더 간 지점.
     * 경로선 끝을 넘으면 마지막 점. 경로선이 비어 있으면 null.
     * 도보 방향 화살표가 바로 앞 꺾임에 휘둘리지 않고 조금 앞을 가리키게 쓴다.
     */
    fun pointAheadOnPath(point: LatLng, path: List<LatLng>, aheadMeters: Double): LatLng? {
        if (path.size < 2) return path.firstOrNull()
        val segments = path.zipWithNext()
        val nearest = segments.indices.minBy { distanceToSegmentMeters(point, segments[it].first, segments[it].second) }
        val (a, b) = segments[nearest]
        var from = interpolate(a, b, projectionRatio(point, a, b))
        var left = aheadMeters
        for (i in nearest until segments.size) {
            val to = segments[i].second
            val length = distanceMeters(from, to)
            if (length >= left) return if (length == 0.0) to else interpolate(from, to, left / length)
            left -= length
            from = to
        }
        return path.last()
    }

    /** 두 점 사이를 [t](0~1) 비율로 나눈 점. 짧은 거리라 위경도를 그대로 나눠도 오차가 작다 */
    private fun interpolate(a: LatLng, b: LatLng, t: Double) =
        LatLng(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t)

    /** 선분 a→b 위에서 [p] 와 가장 가까운 곳의 비율(0 = a, 1 = b) */
    private fun projectionRatio(p: LatLng, a: LatLng, b: LatLng): Double {
        val cosLat = cos(Math.toRadians(p.latitude))
        fun x(q: LatLng) = Math.toRadians(q.longitude - p.longitude) * cosLat * EARTH_RADIUS_METERS
        fun y(q: LatLng) = Math.toRadians(q.latitude - p.latitude) * EARTH_RADIUS_METERS
        val dx = x(b) - x(a)
        val dy = y(b) - y(a)
        val lengthSquared = dx * dx + dy * dy
        return if (lengthSquared == 0.0) 0.0 else ((-x(a) * dx - y(a) * dy) / lengthSquared).coerceIn(0.0, 1.0)
    }

    /** 점을 원점으로 하는 평면에 펼쳐(짧은 거리에서 오차 작음) 선분까지의 거리를 구한다. */
    private fun distanceToSegmentMeters(p: LatLng, a: LatLng, b: LatLng): Double {
        val cosLat = cos(Math.toRadians(p.latitude))
        fun x(q: LatLng) = Math.toRadians(q.longitude - p.longitude) * cosLat * EARTH_RADIUS_METERS
        fun y(q: LatLng) = Math.toRadians(q.latitude - p.latitude) * EARTH_RADIUS_METERS
        val ax = x(a)
        val ay = y(a)
        val dx = x(b) - ax
        val dy = y(b) - ay
        val lengthSquared = dx * dx + dy * dy
        val t = if (lengthSquared == 0.0) 0.0 else ((-ax * dx - ay * dy) / lengthSquared).coerceIn(0.0, 1.0)
        return hypot(ax + t * dx, ay + t * dy)
    }
}
