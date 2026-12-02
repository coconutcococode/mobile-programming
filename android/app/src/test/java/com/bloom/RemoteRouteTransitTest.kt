package com.bloom

import com.bloom.core.model.ArrivalSource
import com.bloom.core.model.ArrivalStatus
import com.bloom.core.model.ArrivalTarget
import com.bloom.core.model.LatLng
import com.bloom.core.model.Place
import com.bloom.core.model.RouteArrival
import com.bloom.core.model.RouteArrivalTarget
import com.bloom.core.model.Segment
import com.bloom.core.model.SubwayTarget
import com.bloom.core.model.TransitDetail
import com.bloom.core.model.TransitMatchStatus
import com.bloom.core.model.TransitMode
import com.bloom.core.network.NetworkModule
import com.bloom.core.network.RouteTransitApi
import com.bloom.core.network.dto.ApiResponse
import com.bloom.core.network.dto.ArrivalDto
import com.bloom.core.network.dto.ArrivalTargetDto
import com.bloom.core.network.dto.RouteSearchDto
import com.bloom.core.network.dto.RouteSearchRequestDto
import com.bloom.core.network.dto.TimetableListDto
import com.bloom.core.network.dto.TimetableRequestDto
import com.bloom.core.network.dto.TransitDetailDto
import com.bloom.data.remote.RemoteRouteRepository
import com.bloom.data.remote.RemoteTransitRepository
import com.bloom.data.remote.toDetail
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Clock
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId

/** 서버 경로(N01) · 도착(T01) · 시간표(T02) 저장소: 요청 본문, 응답 변환, 분 계산, 운행일(#69) */
class RemoteRouteTransitTest {

    private val json = NetworkModule.provideJson()

    /** 받은 요청을 기록하고 정해 둔 JSON 을 서버 응답처럼 돌려주는 API */
    private class RecordingApi(private val json: Json) : RouteTransitApi {
        var routeBody = ""
        var arrivalBody = ""
        val timetableBodies = mutableMapOf<String, String>()
        val routeRequests = mutableListOf<RouteSearchRequestDto>()
        val arrivalRequests = mutableListOf<ArrivalTargetDto>()
        val timetableRequests = mutableListOf<TimetableRequestDto>()

        override suspend fun searchRoutes(body: RouteSearchRequestDto): ApiResponse<RouteSearchDto> {
            routeRequests += body
            return json.decodeFromString(routeBody)
        }

        /** 버스별 응답(노선 ID → 본문). FAIL 이면 연결 실패처럼 예외 */
        val arrivalBodiesByRoute = mutableMapOf<String, String>()

        override suspend fun arrivals(body: ArrivalTargetDto): ApiResponse<ArrivalDto> {
            arrivalRequests += body
            val text = arrivalBodiesByRoute[body.routeId] ?: arrivalBody
            if (text == "FAIL") throw IOException("연결 실패")
            return json.decodeFromString(text)
        }

        override suspend fun subwayTimetables(body: TimetableRequestDto): ApiResponse<TimetableListDto> {
            timetableRequests += body
            return json.decodeFromString(timetableBodies.getValue(body.serviceDate))
        }
    }

    private val api = RecordingApi(json)
    private val destination = Place("8001", "홍대 카페", "서울 마포구", LatLng(37.5565, 126.9239))
    private val origin = LatLng(37.5567, 126.9460)

    private val routeResponse = """
        {"success":true,"data":{"mode":"TRANSIT","searchedAt":"2026-12-01T05:00:00.000Z","landingUrl":null,"candidates":[
          {"id":"r1","totalMinutes":18,"arrivalAt":"2026-12-01T05:18:40.000Z","transferCount":0,"walkMeters":780,"segments":[
            {"mode":"WALK","label":"도보","durationMinutes":6,"distanceMeters":380,"stopCount":0,"startName":"출발지","endName":"이대역",
             "path":[{"latitude":37.5567,"longitude":126.946},{"latitude":37.5568,"longitude":126.9463}],
             "startLocation":null,"endLocation":null},
            {"mode":"SUBWAY","label":"2호선","durationMinutes":6,"distanceMeters":2100,"stopCount":2,"startName":"이대","endName":"홍대입구",
             "directionLabel":"신촌","path":[{"latitude":37.5568,"longitude":126.9463},{"latitude":37.5572,"longitude":126.9245}],
             "startLocation":{"latitude":37.5568,"longitude":126.9463},"endLocation":{"latitude":37.5572,"longitude":126.9245},
             "transit":{"matchStatus":"MATCHED",
               "arrivalTarget":{"mode":"SUBWAY","lineId":"1002","stationId":"0241","patternId":"line2-outer"},
               "timetableTarget":{"lineId":"1002","stationId":"0241","patternId":"line2-outer","stopSequence":26},
               "stops":[{"name":"이대","location":{"latitude":37.5568,"longitude":126.9463}},{"name":"신촌","location":null},{"name":"홍대입구","location":null}]}},
            {"mode":"BUS","label":"7016","durationMinutes":4,"distanceMeters":900,"stopCount":2,"startName":"홍대입구역","endName":"서교동",
             "directionLabel":"","path":[],"startLocation":null,"endLocation":null,
             "transit":{"matchStatus":"MATCHED","arrivalTarget":null,"timetableTarget":null,"stops":null}},
            {"mode":"BUS","label":"마을","durationMinutes":2,"distanceMeters":300,"stopCount":1,"startName":"서교동","endName":"카페 앞",
             "path":[],"startLocation":null,"endLocation":null,
             "transit":{"matchStatus":"UNSUPPORTED_AREA","arrivalTarget":null,"timetableTarget":null,"stops":null}}
          ]}
        ]},"meta":{"requestId":"x","timestamp":"2026-12-01T05:00:00.000Z"}}
    """.trimIndent()

    @Test
    fun routeSearchSendsOriginAndDestinationAndMapsCandidate() = runTest {
        api.routeBody = routeResponse
        val repo = RemoteRouteRepository(api)

        val candidate = repo.searchRoutes(origin, destination).getOrThrow().single()

        val request = api.routeRequests.single()
        assertEquals(37.5567, request.origin.latitude, 0.0)
        assertEquals("KAKAO", request.destination.source)
        assertEquals("8001", request.destination.placeId)
        // 요청 본문에는 명세의 필드만(서버가 다른 필드는 400)
        val sent = json.encodeToJsonElement(RouteSearchRequestDto.serializer(), request).jsonObject
        assertEquals(setOf("origin", "destination"), sent.keys)
        assertEquals(setOf("source", "placeId", "location"), sent.getValue("destination").jsonObject.keys)

        assertEquals(destination, candidate.destination)
        // UTC 05:18:40 → 서울 14:18
        assertEquals(LocalTime.of(14, 18), candidate.arrivalTime)
        assertEquals(listOf(TransitMode.WALK, TransitMode.SUBWAY, TransitMode.BUS, TransitMode.BUS), candidate.segments.map { it.mode })

        val subway = candidate.segments[1]
        assertEquals("신촌 방면", subway.directionText)
        assertEquals(LatLng(37.5568, 126.9463), subway.boardingPoint)
        val line2 = SubwayTarget("1002", "0241", "line2-outer")
        assertEquals(ArrivalTarget.Subway(line2), subway.transit?.arrivalTarget)
        assertEquals(line2.copy(stopSequence = 26), subway.transit?.timetableTarget)
        assertEquals(listOf("이대", "신촌", "홍대입구"), subway.transit?.stops?.map { it.name })

        // MATCHED 인데 조회 대상이 없으면 대조 실패로 낮춤, 빈 방면은 없음으로
        val bus = candidate.segments[2]
        assertEquals(TransitMatchStatus.MATCH_FAILED, bus.transit?.matchStatus)
        assertNull(bus.directionLabel)
        assertEquals("서교동 방면", bus.directionText)
        assertEquals(TransitMatchStatus.UNSUPPORTED_AREA, candidate.segments[3].transit?.matchStatus)
    }

    @Test
    fun candidateIdsAreNewForEachSearchAndClearedOnEnd() = runTest {
        api.routeBody = routeResponse
        val repo = RemoteRouteRepository(api)

        val first = repo.searchRoutes(origin, destination).getOrThrow().single()
        assertEquals(first, repo.findCandidate(first.id))
        val second = repo.searchRoutes(origin, destination).getOrThrow().single()

        // 서버 ID(r1)는 검색마다 같지만, 지난 검색의 후보 ID 로 새 검색의 다른 경로를 꺼내지 않음
        assertNotEquals(first.id, second.id)
        assertNull(repo.findCandidate(first.id))
        repo.clearCandidates()
        assertNull(repo.findCandidate(second.id))
    }

    @Test
    fun emptyCandidatesIsSuccessWithEmptyList() = runTest {
        api.routeBody = """{"success":true,"data":{"mode":"WALK_ONLY","searchedAt":"2026-12-01T05:00:00Z","candidates":[],"landingUrl":"https://map.kakao.com"}}"""
        assertTrue(RemoteRouteRepository(api).searchRoutes(origin, destination).getOrThrow().isEmpty())
    }

    private fun transit(now: String) = RemoteTransitRepository(api, Clock.fixed(OffsetDateTime.parse(now).toInstant(), ZoneId.of("Asia/Seoul")))

    private val busSegment = Segment(
        TransitMode.BUS, 8, "7016", "합정역", "서교동",
        transit = TransitDetail(TransitMatchStatus.MATCHED, ArrivalTarget.Bus("100100578", "124000414", 29)),
    )
    private val line2 = SubwayTarget("1002", "0241", "line2-outer", stopSequence = 26)
    private val subwaySegment = Segment(
        TransitMode.SUBWAY, 6, "2호선", "이대", "홍대입구",
        transit = TransitDetail(TransitMatchStatus.MATCHED, ArrivalTarget.Subway(line2), timetableTarget = line2),
    )

    @Test
    fun busArrivalTurnsTimesIntoMinutesFromNow() = runTest {
        api.arrivalBody = """{"success":true,"data":{"status":"REALTIME","source":"SEOUL_BUS","baseTime":"2026-12-01T05:00:10.000Z",
            "arrivals":["2026-12-01T05:07:10.000Z","2026-12-01T05:00:50.000Z"],"retryAfterSeconds":30}}"""

        val info = transit("2026-12-01T14:00:20+09:00").arrivals(busSegment).getOrThrow()

        assertEquals(ArrivalTargetDto("BUS", routeId = "100100578", stopId = "124000414", stopSequence = 29), api.arrivalRequests.single())
        // 이른 순으로 정렬, 버림: 30초 뒤 → 0분(곧 도착), 6분 50초 뒤 → 6분
        assertEquals(0, info.firstMinutes)
        assertEquals(6, info.secondMinutes)
        assertEquals(LocalTime.of(14, 0), info.baseTime)
        assertEquals(ArrivalStatus.REALTIME, info.status)
        assertEquals(ArrivalSource.SEOUL_BUS, info.source)
        assertEquals("7016", info.routeLabel)
    }

    @Test
    fun subwayArrivalRequestOmitsStopSequence() = runTest {
        api.arrivalBody = """{"success":true,"data":{"status":"REALTIME","source":"SEOUL_SUBWAY","baseTime":null,
            "arrivals":["2026-12-01T05:03:00Z"],"retryAfterSeconds":30}}"""

        val info = transit("2026-12-01T14:00:00+09:00").arrivals(subwaySegment).getOrThrow()

        val sent = json.encodeToJsonElement(ArrivalTargetDto.serializer(), api.arrivalRequests.single()).jsonObject
        assertEquals(setOf("mode", "lineId", "stationId", "patternId"), sent.keys)
        assertEquals(3, info.firstMinutes)
        assertNull(info.secondMinutes)
        // 기준 시각이 없으면 지금
        assertEquals(LocalTime.of(14, 0), info.baseTime)
    }

    @Test
    fun noMatchAndNoArrivalsKeepStatusAndSource() = runTest {
        api.arrivalBody = """{"success":true,"data":{"status":"UNSUPPORTED_AREA","source":null,"baseTime":null,"arrivals":[],"retryAfterSeconds":null}}"""
        val unsupported = transit("2026-12-01T14:00:00+09:00").arrivals(subwaySegment).getOrThrow()
        assertEquals(ArrivalStatus.UNSUPPORTED_AREA, unsupported.status)
        assertEquals(ArrivalSource.SEOUL_SUBWAY, unsupported.source)
        assertNull(unsupported.firstMinutes)

        api.arrivalBody = """{"success":true,"data":{"status":"NO_ARRIVALS","source":"SEOUL_BUS","baseTime":null,"arrivals":[],"retryAfterSeconds":30}}"""
        assertEquals(ArrivalStatus.NO_ARRIVALS, transit("2026-12-01T14:00:00+09:00").arrivals(busSegment).getOrThrow().status)
    }

    @Test
    fun unknownArrivalStatusIsFailure() = runTest {
        api.arrivalBody = """{"success":true,"data":{"status":"TIMETABLE","source":null,"arrivals":[]}}"""
        assertTrue(transit("2026-12-01T14:00:00+09:00").arrivals(busSegment).isFailure)
    }

    private fun timetable(date: String, status: String, vararg departures: String) = """
        {"success":true,"data":{"items":[{"target":{"lineId":"1002","stationId":"0241","patternId":"line2-outer","stopSequence":26},
          "status":"$status","departures":[${departures.joinToString(",") { "\"$it\"" }}],"source":"PUBLIC_SUBWAY_TIMETABLE","updatedAt":null}]}}
    """.trimIndent().also { api.timetableBodies[date] = it }

    @Test
    fun daytimeTimetableAsksTodayOnly() = runTest {
        timetable("2026-12-01", "AVAILABLE", "2026-12-01T14:05:00+09:00", "2026-12-01T14:01:00+09:00")

        val item = transit("2026-12-01T14:00:00+09:00").timetable(line2).getOrThrow()

        val request = api.timetableRequests.single()
        assertEquals("2026-12-01", request.serviceDate)
        assertEquals(26, request.targets.single().stopSequence)
        assertTrue(item.available)
        assertEquals(listOf("2026-12-01T14:01+09:00", "2026-12-01T14:05+09:00"), item.departures.map { it.toString() })
    }

    @Test
    fun afterMidnightTimetableAlsoAsksPreviousServiceDay() = runTest {
        // 전날 운행일의 막차(00:40)와 오늘 첫차(05:30)
        timetable("2026-11-30", "AVAILABLE", "2026-12-01T00:20:00+09:00", "2026-12-01T00:40:00+09:00")
        timetable("2026-12-01", "AVAILABLE", "2026-12-01T05:30:00+09:00")

        val item = transit("2026-12-01T00:30:00+09:00").timetable(line2).getOrThrow()

        assertEquals(listOf("2026-11-30", "2026-12-01"), api.timetableRequests.map { it.serviceDate })
        assertEquals(3, item.departures.size)
        assertEquals(OffsetDateTime.parse("2026-12-01T00:20:00+09:00"), item.departures.first())
    }

    @Test
    fun unavailableTimetableHasNoDepartures() = runTest {
        timetable("2026-12-01", "UNAVAILABLE")
        val item = transit("2026-12-01T14:00:00+09:00").timetable(line2).getOrThrow()
        assertFalse(item.available)
        assertTrue(item.departures.isEmpty())
    }

    // ---- 버스 여러 대가 묶인 구간(#75) ----

    @Test
    fun multiBusTargetsMakeSegmentMatchedAndSkipBrokenOnes() {
        val dto = json.decodeFromString(
            TransitDetailDto.serializer(),
            """{"matchStatus":"MATCH_FAILED","arrivalTarget":null,"timetableTarget":null,"stops":null,"arrivalTargets":[
                {"label":"272","arrivalTarget":{"mode":"BUS","routeId":"100100049","stopId":"107000071","stopSequence":12}},
                {"label":"171","arrivalTarget":{"mode":"BUS","routeId":"100100032","stopId":"107000071","stopSequence":20}},
                {"label":"710","arrivalTarget":{"mode":"BUS","routeId":"100100110","stopId":"107000071"}}]}""",
        )

        val detail = dto.toDetail()

        // 버스별 대상이 하나라도 맞으면 조회할 수 있으므로 MATCHED, 모양이 맞지 않는 710 은 뺌
        assertEquals(TransitMatchStatus.MATCHED, detail.matchStatus)
        assertNull(detail.arrivalTarget)
        assertEquals(listOf("272", "171"), detail.arrivalTargets.map { it.label })
        assertEquals(ArrivalTarget.Bus("100100049", "107000071", 12), detail.arrivalTargets.first().target)
    }

    private val multiBusSegment = Segment(
        TransitMode.BUS, 15, "272 · 171 · 710", "삼선교.한성대학교", "덕성여중고",
        transit = TransitDetail(
            TransitMatchStatus.MATCHED,
            arrivalTargets = listOf(
                RouteArrivalTarget("272", ArrivalTarget.Bus("272", "stop", 12)),
                RouteArrivalTarget("171", ArrivalTarget.Bus("171", "stop", 20)),
                RouteArrivalTarget("710", ArrivalTarget.Bus("710", "stop", 7)),
            ),
        ),
    )

    private fun busBody(baseTime: String, vararg arrivals: String) =
        """{"success":true,"data":{"status":"${if (arrivals.isEmpty()) "NO_ARRIVALS" else "REALTIME"}","source":"SEOUL_BUS",""" +
            """"baseTime":"$baseTime","arrivals":[${arrivals.joinToString(",") { "\"$it\"" }}],"retryAfterSeconds":30}}"""

    @Test
    fun multiBusArrivalsAreQueriedPerBusAndSortedBySoonest() = runTest {
        api.arrivalBodiesByRoute["272"] = busBody("2026-12-01T05:00:10Z", "2026-12-01T05:07:30Z", "2026-12-01T05:15:30Z")
        api.arrivalBodiesByRoute["171"] = busBody("2026-12-01T04:59:40Z", "2026-12-01T05:03:30Z")
        api.arrivalBodiesByRoute["710"] = busBody("2026-12-01T05:00:10Z")

        val info = transit("2026-12-01T14:00:20+09:00").arrivals(multiBusSegment).getOrThrow()

        assertEquals(listOf("272", "171", "710"), api.arrivalRequests.map { it.routeId })
        // 먼저 오는 순, 도착 예정 없는 버스는 뒤
        assertEquals(listOf(RouteArrival("171", 3, null), RouteArrival("272", 7, 15), RouteArrival("710", null, null)), info.routes)
        // 큰 값은 가장 먼저 오는 버스, 기준 시각은 가장 이른 것
        assertEquals("171", info.routeLabel)
        assertEquals(3, info.firstMinutes)
        assertEquals(ArrivalStatus.REALTIME, info.status)
        assertEquals(LocalTime.of(13, 59), info.baseTime)
    }

    @Test
    fun multiBusSkipsFailedBusesAndFailsOnlyWhenAllFail() = runTest {
        api.arrivalBodiesByRoute["272"] = "FAIL"
        api.arrivalBodiesByRoute["171"] = busBody("2026-12-01T05:00:10Z", "2026-12-01T05:03:30Z")
        api.arrivalBodiesByRoute["710"] = """{"success":true,"data":{"status":"MATCH_FAILED","source":null,"baseTime":null,"arrivals":[]}}"""
        val partial = transit("2026-12-01T14:00:20+09:00").arrivals(multiBusSegment).getOrThrow()
        assertEquals(listOf(RouteArrival("171", 3, null)), partial.routes)
        assertEquals(ArrivalStatus.REALTIME, partial.status)

        api.arrivalBodiesByRoute["171"] = "FAIL"
        api.arrivalBodiesByRoute["710"] = "FAIL"
        assertTrue(transit("2026-12-01T14:00:20+09:00").arrivals(multiBusSegment).isFailure)

        // 일시적 실패와 대조 실패만 섞이면 미제공으로 끝내지 않고 실패로 돌려 30초 뒤 다시 조회하게 한다
        api.arrivalBodiesByRoute["710"] = """{"success":true,"data":{"status":"MATCH_FAILED","source":null,"baseTime":null,"arrivals":[]}}"""
        assertTrue(transit("2026-12-01T14:00:20+09:00").arrivals(multiBusSegment).isFailure)

        // 모든 버스가 답했는데 전부 미제공이면 그 상태로 끝낸다
        api.arrivalBody = """{"success":true,"data":{"status":"MATCH_FAILED","source":null,"baseTime":null,"arrivals":[]}}"""
        api.arrivalBodiesByRoute.clear()
        assertEquals(ArrivalStatus.MATCH_FAILED, transit("2026-12-01T14:00:20+09:00").arrivals(multiBusSegment).getOrThrow().status)
    }

    @Test
    fun multiBusWithNoArrivalsAnywhereIsNoArrivals() = runTest {
        api.arrivalBody = busBody("2026-12-01T05:00:10Z")
        val info = transit("2026-12-01T14:00:20+09:00").arrivals(multiBusSegment).getOrThrow()
        assertEquals(ArrivalStatus.NO_ARRIVALS, info.status)
        assertEquals(listOf("272", "171", "710"), info.routes.map { it.label })
    }

    @Test
    fun multiBusSegmentWithOneMatchedBusStillShowsItsNumber() = runTest {
        api.arrivalBody = busBody("2026-12-01T05:00:10Z", "2026-12-01T05:03:30Z")
        // 272 · 171 · 710 중 272 만 대조됨: 서버는 arrivalTarget 을 비우고 목록에 272 하나만 줌
        val oneOfMany = multiBusSegment.copy(
            transit = multiBusSegment.transit!!.copy(arrivalTargets = multiBusSegment.transit!!.arrivalTargets.take(1)),
        )
        assertEquals(listOf(RouteArrival("272", 3, null)), transit("2026-12-01T14:00:20+09:00").arrivals(oneOfMany).getOrThrow().routes)

        // 버스 하나인 구간(목록의 이름이 구간 이름과 같음)은 지금처럼 버스별 줄 없이
        val bus = ArrivalTarget.Bus("107900003", "107900256", 1)
        val singleBus = Segment(
            TransitMode.BUS, 5, "성북02", "한성대정문", "성북세무서앞",
            transit = TransitDetail(TransitMatchStatus.MATCHED, bus, arrivalTargets = listOf(RouteArrivalTarget("성북02", bus))),
        )
        val single = transit("2026-12-01T14:00:20+09:00").arrivals(singleBus).getOrThrow()
        assertTrue(single.routes.isEmpty())
        assertEquals("성북02", single.routeLabel)
    }
}
