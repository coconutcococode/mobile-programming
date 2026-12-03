package com.bloom

import com.bloom.core.guide.Geo
import com.bloom.core.guide.WalkDirection
import com.bloom.core.location.HeadingMath
import com.bloom.core.location.HeadingSmoother
import com.bloom.core.model.GuideStep
import com.bloom.core.model.GuideStepType
import com.bloom.core.model.LatLng
import com.bloom.core.model.LocationFix
import com.bloom.core.model.Segment
import com.bloom.core.model.TransitMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** 잠금화면 도보 방향 화살표 계산 · 지도 전방 표시용 방향 다듬기 */
class WalkDirectionTest {

    private val origin = LatLng(37.5826, 127.0106)

    /** 기준점에서 북쪽으로 [north] m, 동쪽으로 [east] m 떨어진 점(짧은 거리 근사) */
    private fun offset(north: Double, east: Double) = LatLng(
        origin.latitude + north / 111_320.0,
        origin.longitude + east / (111_320.0 * Math.cos(Math.toRadians(origin.latitude))),
    )

    private fun walkStep(path: List<LatLng>, type: GuideStepType = GuideStepType.WALK) = GuideStep(
        index = 0,
        type = type,
        title = "정류장까지 걷기",
        detail = "",
        segment = Segment(TransitMode.WALK, 3, "도보", "출발", "정류장", path = path, endLocation = path.lastOrNull()),
    )

    private fun fix(at: LatLng, accuracy: Float? = 5f) = LocationFix(at, accuracy, 0L)

    @Test
    fun `방위는 북 0 동 90 남 180 서 270`() {
        assertEquals(0.0, Geo.bearingDegrees(origin, offset(100.0, 0.0)), 0.5)
        assertEquals(90.0, Geo.bearingDegrees(origin, offset(0.0, 100.0)), 0.5)
        assertEquals(180.0, Geo.bearingDegrees(origin, offset(-100.0, 0.0)), 0.5)
        assertEquals(270.0, Geo.bearingDegrees(origin, offset(0.0, -100.0)), 0.5)
    }

    @Test
    fun `경로선을 따라 꺾인 뒤의 앞 지점을 찾는다`() {
        // 북으로 10m 간 뒤 동으로 꺾이는 경로. 출발점에서 25m 앞은 꺾인 뒤 동쪽 15m 지점
        val path = listOf(origin, offset(10.0, 0.0), offset(10.0, 100.0))
        val ahead = Geo.pointAheadOnPath(origin, path, 25.0)!!
        assertEquals(0.0, Geo.distanceMeters(ahead, offset(10.0, 15.0)), 0.5)
    }

    @Test
    fun `경로선 끝을 넘으면 마지막 점`() {
        val path = listOf(origin, offset(10.0, 0.0))
        assertEquals(path.last(), Geo.pointAheadOnPath(origin, path, 25.0))
    }

    @Test
    fun `경로에서 옆으로 비켜 서 있어도 경로선 앞쪽을 가리킨다`() {
        // 동쪽으로 뻗은 길에서 남쪽으로 10m 떨어져 서 있으면 북동쪽을 가리킨다
        val path = listOf(origin, offset(0.0, 200.0))
        val bearing = WalkDirection.walkBearing(walkStep(path), fix(offset(-10.0, 50.0)))!!
        assertEquals(68.2, bearing, 1.0) // atan(25/10)
    }

    @Test
    fun `도보 단계가 아니거나 위치가 부정확하거나 거의 다 왔으면 화살표 없음`() {
        val path = listOf(origin, offset(0.0, 200.0))
        assertNull(WalkDirection.walkBearing(walkStep(path, GuideStepType.WAIT_BOARDING), fix(origin)))
        assertNull(WalkDirection.walkBearing(walkStep(path), fix(origin, accuracy = 80f)))
        assertNull(WalkDirection.walkBearing(walkStep(path), fix(offset(0.0, 195.0))))
        assertNull(WalkDirection.walkBearing(walkStep(path), null))
        assertNotNull(WalkDirection.walkBearing(walkStep(path), fix(origin, accuracy = null)))
    }

    @Test
    fun `화살표 각도는 휴대폰 방향을 뺀 값이고 왼쪽은 음수`() {
        assertEquals(0f, WalkDirection.relativeDegrees(90.0, 90f), 0.01f)
        assertEquals(90f, WalkDirection.relativeDegrees(90.0, 0f), 0.01f)
        assertEquals(-90f, WalkDirection.relativeDegrees(0.0, 90f), 0.01f)
        assertEquals(20f, WalkDirection.relativeDegrees(10.0, 350f), 0.01f)
        assertEquals(180f, WalkDirection.relativeDegrees(180.0, 0f), 0.01f)
    }

    @Test
    fun `방향 글자는 8방향`() {
        assertEquals("앞으로", WalkDirection.describe(10f))
        assertEquals("오른쪽 앞으로", WalkDirection.describe(45f))
        assertEquals("왼쪽 앞으로", WalkDirection.describe(-45f))
        assertEquals("오른쪽으로", WalkDirection.describe(90f))
        assertEquals("왼쪽으로", WalkDirection.describe(-100f))
        assertEquals("왼쪽 뒤로", WalkDirection.describe(-135f))
        assertEquals("뒤로", WalkDirection.describe(180f))
    }

    @Test
    fun `방향 다듬기는 359도와 1도 사이에서 180도로 튀지 않고 작은 변화는 무시한다`() {
        val smoother = HeadingSmoother(alpha = 0.5, minChange = 2f)
        assertEquals(359f, smoother.update(359f)!!, 0.01f)
        val next = smoother.update(3f)!! // 359와 3의 중간 = 1도
        assertEquals(1f, next, 0.1f)
        assertNull(smoother.update(1.5f)) // 1도 근처 그대로 → 다시 그리지 않음
    }

    // 회전 행렬 = 기기 축(열: 오른쪽 변, 윗변, 화면 바깥) → 세계 축(행: 동, 북, 위)
    private fun matrix(right: FloatArray, top: FloatArray, out: FloatArray) = floatArrayOf(
        right[0], top[0], out[0],
        right[1], top[1], out[1],
        right[2], top[2], out[2],
    )

    @Test
    fun `눕혀 들든 세워 들든 바라보는 방위가 같다`() {
        val up = floatArrayOf(0f, 0f, 1f)
        val east = floatArrayOf(1f, 0f, 0f)
        val north = floatArrayOf(0f, 1f, 0f)
        val south = floatArrayOf(0f, -1f, 0f)
        // 눕혀서 윗변이 북쪽
        assertEquals(0f, HeadingMath.forwardAzimuth(matrix(east, north, up)), 0.1f)
        // 눕혀서 윗변이 동쪽(오른쪽 변은 남쪽)
        assertEquals(90f, HeadingMath.forwardAzimuth(matrix(south, east, up)), 0.1f)
        // 세워서 북쪽을 봄(윗변은 하늘, 화면은 남쪽 = 나를 봄)
        assertEquals(0f, HeadingMath.forwardAzimuth(matrix(east, up, south)), 0.1f)
    }

    @Test
    fun `윗변을 축으로 옆으로 기울여도 방위가 틀어지지 않는다`() {
        val c = Math.cos(Math.PI / 4).toFloat()
        val s = Math.sin(Math.PI / 4).toFloat()
        // 눕혀서 북쪽, 오른쪽으로 45도 기울임
        val heading = HeadingMath.forwardAzimuth(matrix(floatArrayOf(c, 0f, -s), floatArrayOf(0f, 1f, 0f), floatArrayOf(s, 0f, c)))
        assertEquals(0f, HeadingMath.normalize(heading + 180f) - 180f, 0.1f)
    }

    @Test
    fun `화면 회전 잠금 상태로 가로로 세워 들면 뒷면 방향이 앞`() {
        // 오른쪽 변이 하늘, 윗변이 서쪽, 화면은 남쪽(나를 봄) → 북쪽을 봄
        val heading = HeadingMath.forwardAzimuth(
            matrix(floatArrayOf(0f, 0f, 1f), floatArrayOf(-1f, 0f, 0f), floatArrayOf(0f, -1f, 0f)),
        )
        assertEquals(0f, HeadingMath.normalize(heading + 180f) - 180f, 0.1f)
    }

    @Test
    fun `편각 보정 후에도 0 이상 360 미만`() {
        assertEquals(351.5f, HeadingMath.normalize(0f - 8.5f), 0.01f)
        assertEquals(1.5f, HeadingMath.normalize(370f - 8.5f), 0.01f)
        assertEquals(0f, HeadingMath.normalize(-0.000001f), 0.01f)
    }
}
