package com.bloom

import com.bloom.core.model.ArrivalInfo
import com.bloom.core.model.ArrivalSource
import com.bloom.core.model.ArrivalState
import com.bloom.core.model.ArrivalStatus
import com.bloom.core.model.ArrivalTarget
import com.bloom.core.model.GuideSession
import com.bloom.core.model.GuideStepType
import com.bloom.core.model.LatLng
import com.bloom.core.model.NextDeparture
import com.bloom.core.model.Place
import com.bloom.core.model.RouteArrival
import com.bloom.core.model.RouteCandidate
import com.bloom.core.model.Segment
import com.bloom.core.model.SubwayTarget
import com.bloom.core.model.TimetableItem
import com.bloom.core.model.TransitDetail
import com.bloom.core.model.TransitMatchStatus
import com.bloom.core.model.TransitMode
import com.bloom.core.model.toGuideSteps
import com.bloom.feature.guide.ArrivalPolling
import com.bloom.feature.guide.ArrivalQuery
import com.bloom.feature.guide.GuideBanner
import com.bloom.feature.guide.arrivalCardText
import com.bloom.feature.guide.arrivalNotificationBaseTime
import com.bloom.feature.guide.arrivalNotificationLine
import com.bloom.feature.guide.arrivalNotificationMain
import com.bloom.feature.guide.arrivalTarget
import com.bloom.feature.guide.arrivalTargets
import com.bloom.feature.guide.guideBanners
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** 실시간 도착 정보 조회(FR-03, NFR-03)와 카드 상태(UI 설계서 4.2 S-04-1~5). */
@OptIn(ExperimentalCoroutinesApi::class)
class ArrivalUpdatesTest {

    private val station = LatLng(37.5567, 126.9237)
    private val alight = LatLng(37.5600, 126.9300)
    private val subway = Segment(TransitMode.SUBWAY, 6, "2호선", "이대역", "홍대입구역", stopCount = 3, path = listOf(station, alight))
    private val bus = Segment(TransitMode.BUS, 10, "7016", "A정류장", "B정류장", stopCount = 5, path = listOf(station, alight))
    private val walk = Segment(TransitMode.WALK, 8, "도보", "", "이대역", distanceMeters = 600, path = listOf(LatLng(37.55, 126.92), station))
    private val info = ArrivalInfo("2호선", 2, 7, LocalTime.of(14, 2), ArrivalStatus.REALTIME, ArrivalSource.SEOUL_SUBWAY)

    private fun session(vararg segments: Segment, at: GuideStepType, nth: Int = 0): GuideSession {
        val route = RouteCandidate("r", Place("p", "목적지", "주소", alight), 20, LocalTime.NOON, 0, 600, segments.toList())
        val steps = route.toGuideSteps()
        val index = steps.withIndex().filter { it.value.type == at }[nth].index
        return GuideSession(route, steps, index)
    }

    /** 승차 지점에서 북쪽으로 [meters] 떨어진 곳 */
    private fun north(meters: Double) = LatLng(station.latitude + meters / 111_000.0, station.longitude)

    // ── 조회 대상 ─────────────────────────────

    @Test
    fun `도보 이동 중에는 승차 지점 500m 안에 들어와야 조회하고, 승차 대기는 항상 조회한다`() {
        val walking = session(walk, subway, at = GuideStepType.WALK)
        assertNull(arrivalTarget(walking, north(600.0), active = null))
        assertNull(arrivalTarget(walking, here = null, active = null))
        assertEquals(ArrivalQuery(subway, 0), arrivalTarget(walking, north(450.0), active = null))
        assertEquals(ArrivalQuery(subway, 0), arrivalTarget(session(walk, subway, at = GuideStepType.WAIT_BOARDING), here = null, active = null))
    }

    @Test
    fun `한 번 시작하면 500m 언저리에서 위치가 흔들려도 승차 전까지 계속 조회한다`() {
        val walking = session(walk, subway, at = GuideStepType.WALK)
        assertEquals(ArrivalQuery(subway, 0), arrivalTarget(walking, north(520.0), active = ArrivalQuery(subway, 0)))
    }

    @Test
    fun `차량 이동부터, 그리고 승차가 없는 마지막 도보에서는 조회하지 않는다`() {
        assertNull(arrivalTarget(session(walk, subway, at = GuideStepType.RIDING), station, active = ArrivalQuery(subway, 0)))
        assertNull(arrivalTarget(session(walk, subway, at = GuideStepType.WAIT_ALIGHTING), station, active = null))
        assertNull(arrivalTarget(session(subway, walk, at = GuideStepType.WALK), station, active = null))
    }

    // ── 조회 순서와 카드 상태 ─────────────────────

    private class Harness(
        scope: TestScope,
        private val responses: MutableList<suspend () -> Result<ArrivalInfo>>,
        private val timetable: suspend (SubwayTarget) -> Result<TimetableItem> = { Result.failure(IllegalStateException("시간표 없음")) },
    ) {
        val targets = MutableStateFlow<ArrivalQuery?>(null)
        val online = MutableStateFlow(true)
        val retries = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val published = mutableListOf<ArrivalState?>()
        val callTimes = mutableListOf<Long>()
        var timetableCalls = 0
        val current get() = published.lastOrNull()

        init {
            val polling = ArrivalPolling(
                fetch = {
                    callTimes += scope.testScheduler.currentTime
                    val next = responses.removeFirstOrNull() ?: return@ArrivalPolling Result.failure(IllegalStateException("응답 없음"))
                    next()
                },
                fetchTimetable = { timetableCalls++; timetable(it) },
                publish = { published += it },
                now = { scope.testScheduler.currentTime },
                wallClock = { WALL_START.plusNanos(scope.testScheduler.currentTime * 1_000_000) },
            )
            scope.backgroundScope.launch { polling.run(targets, online, retries) }
        }
    }

    private fun ok(minutes: Int = 2): suspend () -> Result<ArrivalInfo> = { Result.success(info.copy(firstMinutes = minutes)) }
    private val fail: suspend () -> Result<ArrivalInfo> = { Result.failure(IllegalStateException("서버 오류")) }

    @Test
    fun `대상이 생기면 확인 중을 거쳐 값을 보여 주고 30초마다 조회하며, 차량 이동이 되면 카드를 지우고 멈춘다`() = runTest {
        val h = Harness(this, mutableListOf(ok(2), ok(1), ok(0)))
        runCurrent()
        h.targets.value = ArrivalQuery(subway, 1)
        runCurrent()
        assertEquals(listOf(null, ArrivalState.Loading, ArrivalState.Live(info.copy(firstMinutes = 2))), h.published)

        advanceTimeBy(60_001)
        assertEquals(listOf(0L, 30_000L, 60_000L), h.callTimes)
        assertEquals(ArrivalState.Live(info.copy(firstMinutes = 0)), h.current)

        h.targets.value = null
        runCurrent()
        assertNull(h.current)
        advanceTimeBy(120_000)
        assertEquals(3, h.callTimes.size)
    }

    @Test
    fun `3초 넘는 응답과 실패는 2번까지 확인 중을 유지하고 3번째에 오류 카드, 이후 성공하면 다시 값을 보여 준다`() = runTest {
        val slow: suspend () -> Result<ArrivalInfo> = { delay(3_500); Result.success(info) }
        val h = Harness(this, mutableListOf(slow, fail, fail, ok()))
        h.targets.value = ArrivalQuery(subway, 1)
        advanceTimeBy(30_001)
        assertEquals(ArrivalState.Loading, h.current)
        advanceTimeBy(30_000)
        assertEquals(3, h.callTimes.size)
        assertEquals(ArrivalState.Failed(3), h.current)
        advanceTimeBy(30_000)
        assertEquals(ArrivalState.Live(info), h.current)
    }

    @Test
    fun `오류 카드에서 다시 시도를 누르면 30초를 기다리지 않고 바로 조회한다`() = runTest {
        val h = Harness(this, mutableListOf(fail, fail, fail, ok()))
        h.targets.value = ArrivalQuery(subway, 1)
        advanceTimeBy(60_001)
        assertEquals(ArrivalState.Failed(3), h.current)
        advanceTimeBy(5_000)
        h.retries.tryEmit(Unit)
        runCurrent()
        assertEquals(65_001L, h.callTimes.last())
        assertEquals(ArrivalState.Live(info), h.current)
    }

    @Test
    fun `미제공 지역이면 카드를 바꾸고 조회를 멈춘다`() = runTest {
        val h = Harness(this, mutableListOf({ Result.success(info.copy(status = ArrivalStatus.UNSUPPORTED_AREA)) }))
        h.targets.value = ArrivalQuery(bus, 1)
        advanceTimeBy(120_000)
        assertEquals(ArrivalState.Unavailable(ArrivalStatus.UNSUPPORTED_AREA), h.current)
        assertEquals(1, h.callTimes.size)
    }

    @Test
    fun `연결이 끊기면 마지막 값을 흐리게 두고 받은 지 2분 뒤 숨기며, 연결되면 바로 다시 조회한다`() = runTest {
        val h = Harness(this, mutableListOf(ok(), ok(5)))
        h.targets.value = ArrivalQuery(subway, 1)
        runCurrent()
        advanceTimeBy(10_000)
        h.online.value = false
        runCurrent()
        assertEquals(ArrivalState.Offline(info), h.current)

        advanceTimeBy(110_001) // 받은 지 2분
        assertEquals(ArrivalState.Offline(null), h.current)
        assertEquals(1, h.callTimes.size)

        h.online.value = true
        runCurrent()
        assertEquals(2, h.callTimes.size)
        assertEquals(ArrivalState.Live(info.copy(firstMinutes = 5)), h.current)
    }

    @Test
    fun `재탐색으로 안내가 새로 시작되면 승차 구간이 같아도 조회를 처음부터 다시 한다`() = runTest {
        val h = Harness(this, mutableListOf({ Result.success(info.copy(status = ArrivalStatus.MATCH_FAILED)) }, ok()))
        h.targets.value = ArrivalQuery(subway, 1)
        advanceTimeBy(60_000)
        assertEquals(ArrivalState.Unavailable(ArrivalStatus.MATCH_FAILED), h.current)
        assertEquals(1, h.callTimes.size)

        // 새 안내는 도착 카드가 비어 있는 채로 시작하므로, 같은 구간이어도 다시 확인 중 → 값을 보여 줘야 한다
        h.targets.value = ArrivalQuery(subway, 2)
        runCurrent()
        assertEquals(2, h.callTimes.size)
        assertEquals(listOf(ArrivalState.Loading, ArrivalState.Live(info)), h.published.takeLast(2))
    }

    @Test
    fun `위치·시간 갱신으로 세션이 바뀌어도 대상은 그대로고, 안내 번호가 바뀌면 새 대상이 된다`() = runTest {
        val start = session(walk, subway, at = GuideStepType.WAIT_BOARDING).copy(guideId = 1)
        val sessions = MutableStateFlow<GuideSession?>(start)
        val targets = mutableListOf<ArrivalQuery?>()
        backgroundScope.launch { arrivalTargets(sessions, MutableStateFlow(null)).toList(targets) }
        runCurrent()
        sessions.value = start.copy(remainingStops = 3, arrival = ArrivalState.Loading) // 평소 갱신
        runCurrent()
        sessions.value = start.copy(guideId = 2) // 재탐색
        runCurrent()
        assertEquals(listOf(null, ArrivalQuery(subway, 1), ArrivalQuery(subway, 2)), targets)
    }

    // ── 화면·알림 글자 ─────────────────────────

    @Test
    fun `펼친 알림의 도착 정보 칸은 본문과 기준 시각을 나눠 보여 준다`() {
        assertEquals("2호선 2분 후 · 다음 7분 후", arrivalNotificationMain(ArrivalState.Live(info)))
        assertEquals("14:02 기준", arrivalNotificationBaseTime(ArrivalState.Live(info)))
        assertEquals("연결 끊김", arrivalNotificationMain(ArrivalState.Offline(info)))
        assertEquals("14:02 기준", arrivalNotificationBaseTime(ArrivalState.Offline(info)))
        assertNull(arrivalNotificationBaseTime(ArrivalState.Unavailable(ArrivalStatus.UNSUPPORTED_AREA)))
    }

    @Test
    fun `잠금화면 알림 한 줄은 FR-03 형식이고, 연결이 끊기면 기준 시각만 남긴다`() {
        assertEquals("2호선 2분 후 · 다음 7분 후 (14:02 기준)", arrivalNotificationLine(ArrivalState.Live(info)))
        assertEquals("2호선 곧 도착 (14:02 기준)", arrivalNotificationLine(ArrivalState.Live(info.copy(firstMinutes = 0, secondMinutes = null))))
        assertEquals("연결 끊김 · 14:02 기준", arrivalNotificationLine(ArrivalState.Offline(info)))
        assertEquals("실시간 미제공 지역", arrivalNotificationLine(ArrivalState.Unavailable(ArrivalStatus.UNSUPPORTED_AREA)))
    }

    @Test
    fun `카드는 버스면 다음 버스, 연결 끊김이면 흐리게, 오류면 다시 시도를 보여 준다`() {
        val live = arrivalCardText(ArrivalState.Live(info), TransitMode.BUS)
        assertEquals("14:02 기준", live.baseTime)
        assertEquals("2분 후", live.main)
        assertEquals(listOf("다음 버스 7분 후"), live.body)
        assertEquals("서울특별시", live.source)

        val offline = arrivalCardText(ArrivalState.Offline(info), TransitMode.SUBWAY)
        assertEquals("연결 끊김 · 14:02 기준", offline.baseTime)
        assertTrue(offline.dimmed)

        assertTrue(arrivalCardText(ArrivalState.Failed(3), TransitMode.SUBWAY).showRetry)
    }

    @Test
    fun `버스 여러 대 구간은 카드와 알림에 버스별로 한 줄씩 보여 준다`() {
        // routes 는 먼저 오는 순(도착 예정 없는 버스는 뒤), 큰 값은 가장 먼저 오는 버스
        val multi = ArrivalInfo(
            "272", 0, 15, LocalTime.of(14, 2), ArrivalStatus.REALTIME, ArrivalSource.SEOUL_BUS,
            routes = listOf(RouteArrival("272", 0, 15), RouteArrival("171", 3, null), RouteArrival("710", null, null)),
        )
        val card = arrivalCardText(ArrivalState.Live(multi), TransitMode.BUS)
        assertEquals("272 곧 도착", card.main)
        assertEquals(listOf("171 3분 후", "710 도착 예정 없음"), card.body)
        assertEquals("272 곧 도착 · 171 3분 후 · 710 도착 예정 없음 (14:02 기준)", arrivalNotificationLine(ArrivalState.Live(multi)))
        assertEquals("272 곧 도착", arrivalCardText(ArrivalState.Offline(multi), TransitMode.BUS).main)

        val none = multi.copy(firstMinutes = null, secondMinutes = null, status = ArrivalStatus.NO_ARRIVALS, routes = multi.routes.map { it.copy(firstMinutes = null, secondMinutes = null) })
        assertEquals("도착 예정 버스 없음", arrivalCardText(ArrivalState.Live(none), TransitMode.BUS).main)
        assertEquals("272 · 171 · 710 도착 예정 없음 (14:02 기준)", arrivalNotificationLine(ArrivalState.Live(none)))
    }

    @Test
    fun `여러 대 중 한 대만 남으면 버스 번호와 그 버스의 다음 도착을 보여 준다`() {
        val one = ArrivalInfo(
            "171", 3, 15, LocalTime.of(14, 2), ArrivalStatus.REALTIME, ArrivalSource.SEOUL_BUS,
            routes = listOf(RouteArrival("171", 3, 15)),
        )
        val card = arrivalCardText(ArrivalState.Live(one), TransitMode.BUS)
        assertEquals("171 3분 후", card.main)
        assertEquals(listOf("다음 버스 15분 후"), card.body)
        assertEquals("171 3분 후 · 다음 15분 후 (14:02 기준)", arrivalNotificationLine(ArrivalState.Live(one)))
    }

    @Test
    fun `묶인 버스가 많으면 먼저 오는 3대만 보이고 나머지는 외 N대로 줄인다`() {
        val many = ArrivalInfo(
            "272", 1, null, LocalTime.of(14, 2), ArrivalStatus.REALTIME, ArrivalSource.SEOUL_BUS,
            routes = listOf(
                RouteArrival("272", 1, null), RouteArrival("171", 3, null), RouteArrival("710", 5, null),
                RouteArrival("162", 9, null), RouteArrival("151", null, null),
            ),
        )
        val card = arrivalCardText(ArrivalState.Live(many), TransitMode.BUS)
        assertEquals("272 1분 후", card.main)
        assertEquals(listOf("171 3분 후", "710 5분 후", "외 2대"), card.body)
        assertEquals("272 1분 후 · 171 3분 후 · 710 5분 후 외 2대 (14:02 기준)", arrivalNotificationLine(ArrivalState.Live(many)))

        val none = many.copy(firstMinutes = null, status = ArrivalStatus.NO_ARRIVALS, routes = many.routes.map { it.copy(firstMinutes = null) })
        assertEquals("272 · 171 · 710 외 2대 도착 예정 없음 (14:02 기준)", arrivalNotificationLine(ArrivalState.Live(none)))
    }

    @Test
    fun `연결 끊김 배너는 위치 부정확 다음, 알림 꺼짐 앞에 쌓는다`() {
        val s = session(walk, subway, at = GuideStepType.WALK).copy(isLocationInaccurate = true)
        assertEquals(
            listOf(GuideBanner.LOCATION_INACCURATE, GuideBanner.OFFLINE, GuideBanner.NOTIFICATIONS_OFF),
            guideBanners(s, notificationsEnabled = false, online = false),
        )
    }

    // ── API 상태값 · 시간표 ─────────────────────────────

    private val line2 = SubwayTarget("1002", "0241", "1002-OUTER")

    /** 14:02 기준 3분 · 8분 · 13분 뒤 출발 */
    private val timetable = TimetableItem(line2, available = true, departures = listOf(3L, 8L, 13L).map { WALL_START.plusMinutes(it).toOffsetDateTime() })

    private fun subwayWith(matchStatus: TransitMatchStatus, timetableTarget: SubwayTarget? = line2) = subway.copy(
        transit = TransitDetail(
            matchStatus = matchStatus,
            arrivalTarget = ArrivalTarget.Subway(line2).takeIf { matchStatus == TransitMatchStatus.MATCHED },
            timetableTarget = timetableTarget,
        ),
    )

    @Test
    fun `서버가 시간표 기준이나 도착 예정 없음으로 답하면 정상 값으로 보여 주고 30초마다 계속 조회한다`() = runTest {
        val noArrivals = info.copy(firstMinutes = null, secondMinutes = null, status = ArrivalStatus.NO_ARRIVALS)
        val h = Harness(this, mutableListOf({ Result.success(info.copy(status = ArrivalStatus.TIMETABLE, source = ArrivalSource.PUBLIC_SUBWAY_TIMETABLE)) }, { Result.success(noArrivals) }, ok()))
        h.targets.value = ArrivalQuery(subway, 1)
        runCurrent()
        assertEquals(ArrivalState.Live(info.copy(status = ArrivalStatus.TIMETABLE, source = ArrivalSource.PUBLIC_SUBWAY_TIMETABLE)), h.current)
        advanceTimeBy(30_001)
        assertEquals(ArrivalState.Live(noArrivals), h.current)
        advanceTimeBy(30_000)
        assertEquals(ArrivalState.Live(info), h.current)
    }

    @Test
    fun `지하철 조회가 3번 연달아 실패하면 오류 카드에 시간표 기준 다음 열차를 함께 넣는다`() = runTest {
        val h = Harness(this, mutableListOf(fail, fail, fail), timetable = { Result.success(timetable) })
        h.targets.value = ArrivalQuery(subwayWith(TransitMatchStatus.MATCHED), 1)
        advanceTimeBy(60_001)
        // 14:03 기준 다음 열차는 14:05(2분 뒤)
        assertEquals(ArrivalState.Failed(3, NextDeparture(LocalTime.of(14, 5), 2)), h.current)
        advanceTimeBy(30_000)
        assertEquals(ArrivalState.Failed(4, NextDeparture(LocalTime.of(14, 5), 1)), h.current)
        assertEquals("시간표는 한 번만 받는다", 1, h.timetableCalls)
    }

    @Test
    fun `버스나 시간표를 못 받은 지하철은 오류 카드에 시간표 없이 다시 시도만 보여 준다`() = runTest {
        val h = Harness(this, mutableListOf(fail, fail, fail))
        h.targets.value = ArrivalQuery(subwayWith(TransitMatchStatus.MATCHED), 1)
        advanceTimeBy(60_001)
        assertEquals(ArrivalState.Failed(3), h.current)

        val b = Harness(this, mutableListOf(fail, fail, fail), timetable = { Result.success(timetable) })
        b.targets.value = ArrivalQuery(bus, 1)
        advanceTimeBy(60_001)
        assertEquals(ArrivalState.Failed(3), b.current)
        assertEquals(0, b.timetableCalls)
    }

    @Test
    fun `대조에 실패한 지하철도 시간표 대상이 있으면 실시간을 묻지 않고 시간표로 보여 준다`() = runTest {
        val h = Harness(this, mutableListOf(ok()), timetable = { Result.success(timetable) })
        h.targets.value = ArrivalQuery(subwayWith(TransitMatchStatus.UNSUPPORTED_AREA), 1)
        runCurrent()
        assertEquals(
            ArrivalState.Live(ArrivalInfo("2호선", 3, 8, LocalTime.of(14, 2), ArrivalStatus.TIMETABLE, ArrivalSource.PUBLIC_SUBWAY_TIMETABLE)),
            h.current,
        )
        assertTrue("실시간은 묻지 않는다", h.callTimes.isEmpty())
        advanceTimeBy(5 * 60_000 + 1)
        // 14:07 조회: 14:05 열차는 지나갔으므로 14:10, 14:15
        assertEquals(ArrivalState.Live(ArrivalInfo("2호선", 3, 8, LocalTime.of(14, 7), ArrivalStatus.TIMETABLE, ArrivalSource.PUBLIC_SUBWAY_TIMETABLE)), h.current)
    }

    @Test
    fun `대조에 실패하고 시간표도 없으면 조회 없이 바로 미제공 카드를 보여 준다`() = runTest {
        val h = Harness(this, mutableListOf(ok()))
        h.targets.value = ArrivalQuery(subwayWith(TransitMatchStatus.MATCH_FAILED, timetableTarget = null), 1)
        runCurrent()
        assertEquals(ArrivalState.Unavailable(ArrivalStatus.MATCH_FAILED), h.current)
        advanceTimeBy(60_000)
        assertTrue(h.callTimes.isEmpty())
    }

    @Test
    fun `실시간이 미제공 지역이라고 답해도 시간표 대상이 있으면 시간표로 이어서 보여 준다`() = runTest {
        val h = Harness(
            this,
            mutableListOf({ Result.success(info.copy(status = ArrivalStatus.UNSUPPORTED_AREA)) }),
            timetable = { Result.success(timetable) },
        )
        h.targets.value = ArrivalQuery(subwayWith(TransitMatchStatus.MATCHED), 1)
        runCurrent()
        assertEquals(ArrivalStatus.TIMETABLE, ((h.current as ArrivalState.Live).info.status))
        assertEquals(1, h.callTimes.size)
    }

    @Test
    fun `시간표 기준 값과 도착 예정 없음, 시간표가 있는 오류의 카드와 알림 문구`() {
        val byTimetable = info.copy(status = ArrivalStatus.TIMETABLE, source = ArrivalSource.PUBLIC_SUBWAY_TIMETABLE)
        val card = arrivalCardText(ArrivalState.Live(byTimetable), TransitMode.SUBWAY)
        assertEquals("시간표 기준 도착 정보", card.title)
        assertEquals("약 2분 후", card.main)
        assertEquals(listOf("다음 열차 약 7분 후"), card.body)
        assertEquals("공공데이터포털", card.source)
        assertEquals("2호선 시간표 기준 약 2분 후 · 다음 약 7분 후 (14:02 기준)", arrivalNotificationLine(ArrivalState.Live(byTimetable)))

        val none = info.copy(routeLabel = "7016", firstMinutes = null, secondMinutes = null, status = ArrivalStatus.NO_ARRIVALS, source = ArrivalSource.SEOUL_BUS)
        assertEquals("도착 예정 버스 없음", arrivalCardText(ArrivalState.Live(none), TransitMode.BUS).main)
        assertEquals("7016 도착 예정 없음 (14:02 기준)", arrivalNotificationLine(ArrivalState.Live(none)))

        val failed = ArrivalState.Failed(3, NextDeparture(LocalTime.of(14, 5), 7))
        assertEquals(
            listOf("원인: 도착 정보 조회 3회 연속 실패", "시간표 기준 다음 열차 14:05 · 30초 후 재시도"),
            arrivalCardText(failed, TransitMode.SUBWAY).body,
        )
        assertEquals("시간표 기준 약 7분 후", arrivalNotificationLine(failed))
        assertEquals("실시간 도착 정보를 불러올 수 없어요", arrivalNotificationLine(ArrivalState.Failed(3)))
    }

    @Test
    fun `경로선이 없어도 승차 좌표가 있으면 500m 안에서 도착 조회를 시작한다`() {
        val noPath = subway.copy(path = emptyList(), startLocation = station, endLocation = alight)
        val walking = session(walk, noPath, at = GuideStepType.WALK)
        assertEquals(ArrivalQuery(noPath, 0), arrivalTarget(walking, north(450.0), active = null))
        assertNull(arrivalTarget(walking, north(600.0), active = null))
    }

    // ── 리뷰 반영: 시간표 제공 안 함, 시간표 소진, 출처별 제목 ─────────────────────────────

    private val notProvided = TimetableItem(line2, available = false, departures = emptyList())

    @Test
    fun `대조에 실패한 지하철의 시간표를 서버가 제공하지 않으면 미제공 카드를 보여 주고 다시 묻지 않는다`() = runTest {
        val h = Harness(this, mutableListOf(), timetable = { Result.success(notProvided) })
        h.targets.value = ArrivalQuery(subwayWith(TransitMatchStatus.UNSUPPORTED_AREA), 1)
        runCurrent()
        assertEquals(ArrivalState.Unavailable(ArrivalStatus.UNSUPPORTED_AREA), h.current)
        advanceTimeBy(120_000)
        assertEquals(1, h.timetableCalls)
        assertTrue(h.callTimes.isEmpty())
    }

    @Test
    fun `시간표 요청 자체가 실패하면 미제공이 아니라 실패로 세고 30초마다 한 번씩 다시 시도한다`() = runTest {
        val h = Harness(this, mutableListOf())
        h.targets.value = ArrivalQuery(subwayWith(TransitMatchStatus.UNSUPPORTED_AREA), 1)
        advanceTimeBy(60_001)
        assertEquals(ArrivalState.Failed(3), h.current)
        assertEquals("방금 실패한 시간표를 같은 주기에 다시 묻지 않는다", 3, h.timetableCalls)
    }

    @Test
    fun `실시간 조회 실패 중 시간표가 제공 안 함이면 오류 카드에 시간표 없이 두고 시간표는 다시 묻지 않는다`() = runTest {
        val h = Harness(this, mutableListOf(fail, fail, fail, fail), timetable = { Result.success(notProvided) })
        h.targets.value = ArrivalQuery(subwayWith(TransitMatchStatus.MATCHED), 1)
        advanceTimeBy(90_001)
        assertEquals(ArrivalState.Failed(4), h.current)
        assertEquals(1, h.timetableCalls)
    }

    @Test
    fun `시간표의 남은 열차가 없으면 시간표 기준 도착 예정 없음을 보여 주고 다음 조회 때 시간표를 새로 받는다`() = runTest {
        // 14:02 기준 3분 뒤 한 대뿐
        val one = TimetableItem(line2, available = true, departures = listOf(WALL_START.plusMinutes(3).toOffsetDateTime()))
        val h = Harness(this, mutableListOf(), timetable = { Result.success(one) })
        h.targets.value = ArrivalQuery(subwayWith(TransitMatchStatus.UNSUPPORTED_AREA), 1)
        runCurrent()
        assertEquals(1, h.timetableCalls)
        advanceTimeBy(4 * 60_000 + 1) // 14:06 조회: 남은 열차 없음
        val info = (h.current as ArrivalState.Live).info
        assertEquals(ArrivalStatus.NO_ARRIVALS, info.status)
        assertEquals(ArrivalSource.PUBLIC_SUBWAY_TIMETABLE, info.source)
        assertEquals("시간표 기준 도착 정보", arrivalCardText(h.current!!, TransitMode.SUBWAY).title)
        val callsAtEmpty = h.timetableCalls
        advanceTimeBy(30_000)
        assertEquals(callsAtEmpty + 1, h.timetableCalls)
    }

    @Test
    fun `연결이 끊겨도 마지막 값이 시간표면 시간표 기준 제목을 유지한다`() {
        val byTimetable = info.copy(status = ArrivalStatus.TIMETABLE, source = ArrivalSource.PUBLIC_SUBWAY_TIMETABLE)
        val offline = arrivalCardText(ArrivalState.Offline(byTimetable), TransitMode.SUBWAY)
        assertEquals("시간표 기준 도착 정보", offline.title)
        assertEquals("연결 끊김 · 14:02 기준", offline.baseTime)
        assertEquals("약 2분 후", offline.main)
        assertEquals("공공데이터포털", offline.source)
        assertTrue(offline.dimmed)
        assertEquals("실시간 도착 정보", arrivalCardText(ArrivalState.Offline(info), TransitMode.SUBWAY).title)
    }

    @Test
    fun `실시간이 미제공이라 시간표로 바꾼 뒤 연결이 끊겼다 돌아와도 실시간을 다시 묻지 않고 시간표로 이어 간다`() = runTest {
        val h = Harness(
            this,
            mutableListOf({ Result.success(info.copy(status = ArrivalStatus.UNSUPPORTED_AREA)) }, fail, fail, fail),
            timetable = { Result.success(timetable) },
        )
        h.targets.value = ArrivalQuery(subwayWith(TransitMatchStatus.MATCHED), 1)
        runCurrent()
        assertEquals(ArrivalSource.PUBLIC_SUBWAY_TIMETABLE, (h.current as ArrivalState.Live).info.source)

        h.online.value = false
        runCurrent()
        assertTrue(h.current is ArrivalState.Offline)
        advanceTimeBy(10_000)
        h.online.value = true
        runCurrent()
        assertEquals(ArrivalSource.PUBLIC_SUBWAY_TIMETABLE, (h.current as ArrivalState.Live).info.source)
        advanceTimeBy(60_000)
        assertEquals("실시간은 처음 한 번만 물었다", 1, h.callTimes.size)
        assertTrue(h.current is ArrivalState.Live)
    }

    @Test
    fun `실시간이 미제공이라 시간표로 바꿨는데 시간표도 제공 안 하면 서버가 답한 이유로 미제공 카드를 보여 준다`() = runTest {
        val h = Harness(
            this,
            mutableListOf({ Result.success(info.copy(status = ArrivalStatus.UNSUPPORTED_AREA)) }),
            timetable = { Result.success(notProvided) },
        )
        h.targets.value = ArrivalQuery(subwayWith(TransitMatchStatus.MATCHED), 1)
        runCurrent()
        assertEquals(ArrivalState.Unavailable(ArrivalStatus.UNSUPPORTED_AREA), h.current)
    }

    @Test
    fun `시간표로 바꿀 때 마지막 실시간 값을 버려서 시간표가 실패해도 실시간 값이 남지 않는다`() = runTest {
        val h = Harness(this, mutableListOf(ok(), { Result.success(info.copy(status = ArrivalStatus.UNSUPPORTED_AREA)) }))
        h.targets.value = ArrivalQuery(subwayWith(TransitMatchStatus.MATCHED), 1)
        runCurrent()
        assertEquals(ArrivalState.Live(info), h.current)
        advanceTimeBy(30_001) // 실시간 미제공 응답 → 시간표 요청 실패(1회)
        assertEquals(ArrivalState.Loading, h.current)

        h.online.value = false
        runCurrent()
        assertEquals("연결이 끊겨도 버린 실시간 값을 되살리지 않는다", ArrivalState.Offline(null), h.current)
    }

    private companion object {
        val WALL_START: ZonedDateTime = ZonedDateTime.of(2026, 12, 1, 14, 2, 0, 0, ZoneId.of("Asia/Seoul"))
    }
}
