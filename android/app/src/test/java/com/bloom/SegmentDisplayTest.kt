package com.bloom

import com.bloom.core.model.LatLng
import com.bloom.core.model.Place
import com.bloom.core.model.RouteCandidate
import com.bloom.core.model.Segment
import com.bloom.core.model.TransitMode
import com.bloom.feature.route.SegmentStepText
import com.bloom.feature.route.candidateSummary
import com.bloom.feature.route.minutesText
import com.bloom.feature.route.segmentBarDescription
import com.bloom.feature.route.segmentSteps
import com.bloom.feature.route.shortVehicleName
import com.bloom.feature.route.vehicleNames
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime

/** 경로 후보 막대 · 상세 구간 목록 글자(#86) */
class SegmentDisplayTest {

    private fun walk(min: Int, from: String, to: String, meters: Int = 0) =
        Segment(TransitMode.WALK, min, "도보", from, to, distanceMeters = meters)

    private fun bus(label: String, min: Int, from: String, to: String, stops: Int = 0) =
        Segment(TransitMode.BUS, min, label, from, to, stopCount = stops)

    private fun subway(label: String, min: Int, from: String, to: String, stops: Int = 0) =
        Segment(TransitMode.SUBWAY, min, label, from, to, stopCount = stops)

    private fun candidate(segments: List<Segment>, transfers: Int = 1, walkMeters: Int = 1066) = RouteCandidate(
        "c1", Place("p1", "경복궁", "서울 종로구", LatLng(37.58, 126.98)), 36, LocalTime.NOON, transfers, walkMeters, segments,
    )

    @Test
    fun `괄호 안내 표기는 화면에서 빼고 여러 대 버스는 나눈다`() {
        assertEquals(listOf("8111"), bus("8111(평일)", 15, "a", "b").vehicleNames())
        assertEquals(listOf("272", "171", "710"), bus("272 · 171 · 710", 15, "a", "b").vehicleNames())
        assertEquals(listOf("4호선"), subway("4호선", 9, "a", "b").vehicleNames())
    }

    @Test
    fun `좁은 자리에서는 여러 대 버스를 첫 번호 외 몇 대로 줄인다`() {
        assertEquals("272 외 2", bus("272 · 171 · 710", 15, "a", "b").shortVehicleName())
        assertEquals("8111", bus("8111(평일)", 15, "a", "b").shortVehicleName())
    }

    @Test
    fun `후보 카드 아래 줄은 탈것 순서와 환승 도보 거리`() {
        val segments = listOf(walk(2, "현재 위치", "한성대정문"), bus("성북02", 5, "한성대정문", "성북세무서앞"),
            walk(6, "성북세무서앞", "삼선교"), bus("8111(평일)", 15, "삼선교", "덕성여중고"), walk(10, "덕성여중고", "목적지"))
        assertEquals("성북02 → 8111 · 환승 1회 · 도보 1066m", candidateSummary(candidate(segments)))
        assertEquals("환승 0회 · 도보 300m", candidateSummary(candidate(listOf(walk(5, "현재 위치", "목적지")), 0, 300)))
    }

    @Test
    fun `시간은 분을 붙이고 0분은 1분으로`() {
        assertEquals("15분", minutesText(15))
        assertEquals("1분", minutesText(0))
    }

    @Test
    fun `막대는 화면 읽기로 구간 전체를 읽어 준다`() {
        val segments = listOf(walk(2, "a", "b"), bus("272 · 171", 15, "b", "c"), subway("4호선", 9, "c", "d"))
        assertEquals("구간 도보 2분, 버스 272 · 171 15분, 4호선 9분", segmentBarDescription(segments))
    }

    @Test
    fun `상세 구간 목록은 무엇을 몇 분 타고 어디서 어디까지인지 나눠 보여 준다`() {
        val segments = listOf(
            walk(2, "현재 위치", "한성대정문", meters = 92),
            bus("성북02", 7, "한성대정문", "한성대입구역", stops = 3),
            walk(5, "한성대입구역", "한성대입구(삼선교)"),
            subway("4호선", 9, "한성대입구(삼선교)", "충무로", stops = 5),
            walk(2, "충무로", "충무로"),
            subway("3호선", 7, "충무로", "경복궁(정부서울청사)"),
            walk(8, "경복궁(정부서울청사)", "목적지", meters = 500),
        )
        assertEquals(
            listOf(
                SegmentStepText("도보 2분 · 92m", "한성대정문까지 걷기"),
                SegmentStepText("성북02 버스 · 7분 · 3정거장", "한성대정문 승차 → 한성대입구역 하차"),
                SegmentStepText("도보 5분", "한성대입구(삼선교)까지 걷기"),
                SegmentStepText("4호선 · 9분 · 5개 역", "한성대입구(삼선교) 승차 → 충무로 하차"),
                SegmentStepText("도보 2분", "충무로에서 갈아타기"),
                SegmentStepText("3호선 · 7분", "충무로 승차 → 경복궁(정부서울청사) 하차"),
                SegmentStepText("도보 8분 · 500m", "목적지까지 걷기"),
            ),
            segmentSteps(segments),
        )
    }

    @Test
    fun `여러 대 버스 구간은 상세에서 번호를 모두 보여 준다`() {
        assertEquals(
            "272 · 171 · 710 버스 · 15분",
            segmentSteps(listOf(bus("272 · 171 · 710", 15, "a", "b"))).single().title,
        )
    }
}
