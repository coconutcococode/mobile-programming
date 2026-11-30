package com.bloom.feature.guide

import com.bloom.core.guide.Geo
import com.bloom.core.guide.GuideClock
import com.bloom.core.guide.GuideThresholds
import com.bloom.core.model.ArrivalInfo
import com.bloom.core.model.ArrivalSource
import com.bloom.core.model.ArrivalState
import com.bloom.core.model.ArrivalStatus
import com.bloom.core.model.GuideSession
import com.bloom.core.model.GuideStepType
import com.bloom.core.model.LatLng
import com.bloom.core.model.LocationFix
import com.bloom.core.model.NextDeparture
import com.bloom.core.model.Segment
import com.bloom.core.model.SubwayTarget
import com.bloom.core.model.TimetableItem
import com.bloom.core.model.TransitMatchStatus
import com.bloom.core.network.NetworkMonitor
import com.bloom.data.repository.GuideSessionRepository
import com.bloom.data.repository.TransitRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 실시간 도착 정보 조회(FR-03, NFR-03). 안내 서비스가 [run] 으로 돌리고, 안내 화면의 [다시 시도]가 [retryNow] 를 부른다.
 * 결과는 안내 세션에 넣어 화면(S-04)과 잠금화면 알림(S-05)이 같은 값을 보게 한다.
 */
@Singleton
class ArrivalUpdates @Inject constructor(
    private val transitRepository: TransitRepository,
    private val guideSessionRepository: GuideSessionRepository,
    private val networkMonitor: NetworkMonitor,
    private val clock: GuideClock,
) {
    private val retries = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** S-04-4 [다시 시도]: 30초를 기다리지 않고 바로 조회한다. */
    fun retryNow() {
        retries.tryEmit(Unit)
    }

    /** 안내가 이어지는 동안 계속 돈다. [fixes] 는 안내 서비스가 받은 최신 위치(아직 없으면 null). */
    suspend fun run(fixes: Flow<LocationFix?>) {
        ArrivalPolling(
            fetch = transitRepository::arrivals,
            fetchTimetable = transitRepository::timetable,
            publish = guideSessionRepository::updateArrival,
            now = clock::now,
        ).run(
            targets = arrivalTargets(guideSessionRepository.session, fixes),
            online = networkMonitor.isOnline,
            retries = retries,
        )
    }
}

/**
 * 도착 정보 조회 대상: 승차 구간 + 그 구간이 속한 안내([GuideSession.guideId]).
 * 재탐색으로 안내가 새로 시작되면 승차 구간이 같아도 다른 대상으로 보고 조회를 처음부터 다시 한다
 * (새 안내는 도착 카드가 비어 있는 채로 시작하므로).
 */
internal data class ArrivalQuery(val segment: Segment, val guideId: Long)

/**
 * 지금 도착 정보를 조회할 대상. 없으면 null.
 * - 승차 대기 단계: 그 구간
 * - 도보 이동 단계: 바로 다음이 승차 대기이고 승차 지점까지 500m 이내일 때 그 구간
 * - 차량 이동부터는 조회하지 않는다(NFR-03)
 * [active] 는 지금 조회 중인 대상. 한 번 시작하면 위치가 500m 언저리에서 흔들려도 그 승차 전까지 계속한다
 * (흔들릴 때마다 카드가 사라졌다 나타나고 조회를 새로 하지 않게).
 */
internal fun arrivalTarget(session: GuideSession, here: LatLng?, active: ArrivalQuery?): ArrivalQuery? {
    val step = session.currentStep
    val segment = when (step.type) {
        GuideStepType.WAIT_BOARDING -> step.segment
        GuideStepType.WALK -> {
            val next = upcomingBoarding(session) ?: return null
            val target = ArrivalQuery(next, session.guideId)
            if (target == active) return target
            val boardingPoint = next.boardingPoint ?: return null // 좌표가 없으면 승차 대기 단계에서만 조회
            next.takeIf { here != null && Geo.distanceMeters(here, boardingPoint) <= GuideThresholds.ARRIVAL_INFO_START_METERS }
        }
        else -> null
    }
    return segment?.let { ArrivalQuery(it, session.guideId) }
}

/** 도보 이동 단계라면 바로 다음 승차 대기 구간, 승차 대기 단계라면 그 구간. 카드의 '다음 열차·다음 버스' 글자에도 쓴다. */
internal fun upcomingBoarding(session: GuideSession): Segment? {
    val step = session.currentStep
    return when (step.type) {
        GuideStepType.WAIT_BOARDING -> step.segment
        GuideStepType.WALK -> session.steps.getOrNull(step.index + 1)?.takeIf { it.type == GuideStepType.WAIT_BOARDING }?.segment
        else -> null
    }
}

internal fun arrivalTargets(sessions: Flow<GuideSession?>, fixes: Flow<LocationFix?>): Flow<ArrivalQuery?> =
    combine(sessions, fixes, ::Pair)
        .runningFold(null as ArrivalQuery?) { active, (session, fix) ->
            session?.let { arrivalTarget(it, fix?.position, active) }
        }
        .distinctUntilChanged()

/**
 * 조회 순서와 카드 상태 전환(UI 설계서 4.2 S-04-1~5). 안드로이드와 무관해 가상 시간으로 단위 테스트한다.
 * - 대상이 생기면 '확인 중' → 30초마다 조회. 대상이 바뀌면(재탐색 포함) 처음부터, 없어지면 카드를 지우고 멈춘다
 * - 3초 넘게 걸리거나 실패하면 1회 실패. 3회 연달아 실패하면 오류 카드, 그 뒤에도 30초마다 다시 시도.
 *   지하철이면 오류 카드에 시간표 기준 다음 열차를 함께 보여 준다
 * - 시간표 기준 값([ArrivalStatus.TIMETABLE]), 도착 예정 없음([ArrivalStatus.NO_ARRIVALS])도 정상 응답이라 계속 조회한다
 * - 미제공 지역·대조 실패는 다시 물어도 같으므로 조회를 멈춘다.
 *   단 지하철 시간표 대상이 있으면 실시간 대신 시간표로 보여 준다(분석서: 서울 밖 역은 시간표로 대체)
 * - 연결이 끊기면 마지막 값을 흐리게 두고 받은 지 2분 뒤 숨김. 연결되면 바로 다시 조회
 *
 * [now] 는 간격·시간 초과용 경과 시간, [wallClock] 은 시간표와 비교할 실제 시각(서울).
 */
internal class ArrivalPolling(
    private val fetch: suspend (Segment) -> Result<ArrivalInfo>,
    private val fetchTimetable: suspend (SubwayTarget) -> Result<TimetableItem>,
    private val publish: (ArrivalState?) -> Unit,
    private val now: () -> Long,
    private val wallClock: () -> ZonedDateTime = { ZonedDateTime.now(SEOUL) },
) {
    private var target: ArrivalQuery? = null
    private var state: ArrivalState? = null
    private var last: ArrivalInfo? = null
    private var lastReceivedAt = 0L
    private var failures = 0

    /** 지금 대상의 시간표. 남은 열차가 있는 동안은 다시 묻지 않는다(막차가 지나면 버리고 다음 조회 때 새로 받음) */
    private var departures: List<OffsetDateTime>? = null

    /** 서버가 이 대상의 시간표를 제공하지 않는다고 답함. 다시 물어도 같으므로 묻지 않는다 */
    private var timetableNotProvided = false

    /**
     * 실시간 조회에 서버가 미제공 지역·대조 실패로 답해 시간표로 바꾼 이유. 같은 대상인 동안 유지해서
     * 연결이 끊겼다 돌아와도 실시간을 다시 묻지 않고 시간표로 이어 간다
     */
    private var timetableFallback: ArrivalStatus? = null

    suspend fun run(targets: Flow<ArrivalQuery?>, online: Flow<Boolean>, retries: Flow<Unit>) {
        combine(targets.distinctUntilChanged(), online.distinctUntilChanged(), ::Pair).collectLatest { (newTarget, isOnline) ->
            if (newTarget != target) {
                target = newTarget
                state = null
                last = null
                failures = 0
                departures = null
                timetableNotProvided = false
                timetableFallback = null
            }
            when {
                newTarget == null -> set(null)
                !isOnline -> showOffline()
                else -> poll(newTarget.segment, retries)
            }
        }
    }

    private suspend fun showOffline() {
        if (state is ArrivalState.Unavailable) return // 정류장이 그대로라 연결과 무관
        val info = last?.takeIf { isFresh() }
        set(ArrivalState.Offline(info))
        if (info != null) {
            delay(lastReceivedAt + GuideThresholds.ARRIVAL_STALE_MILLIS - now())
            set(ArrivalState.Offline(null))
        }
    }

    private suspend fun poll(segment: Segment, retries: Flow<Unit>) {
        val transit = segment.transit
        val timetableTarget = transit?.timetableTarget
        // 대조에 실패한 구간은 실시간을 물을 대상이 없다. 시간표도 없으면 미제공으로 끝
        val matched = transit == null || transit.matchStatus == TransitMatchStatus.MATCHED
        if (!matched && timetableTarget == null) {
            set(ArrivalState.Unavailable(transit!!.matchStatus.toArrivalStatus()))
            return
        }
        when (state) {
            is ArrivalState.Unavailable -> return
            null, is ArrivalState.Offline -> set(last?.takeIf { isFresh() }?.let { ArrivalState.Live(it) } ?: ArrivalState.Loading)
            else -> Unit
        }
        while (true) {
            val startedAt = now()
            val realtime = matched && timetableFallback == null
            val info = if (realtime) {
                withTimeoutOrNull(GuideThresholds.ARRIVAL_TIMEOUT_MILLIS) { fetch(segment).getOrNull() }
            } else {
                when (val result = withTimeoutOrNull(GuideThresholds.ARRIVAL_TIMEOUT_MILLIS) { nextDepartures(timetableTarget!!) }) {
                    // 실시간도 시간표도 없는 역: 미제공 카드(S-04-3)로 끝
                    Timetable.NotProvided -> {
                        set(ArrivalState.Unavailable(timetableFallback ?: transit!!.matchStatus.toArrivalStatus()))
                        return
                    }
                    is Timetable.Departures -> timetableInfo(segment, result.upcoming)
                    Timetable.RequestFailed, null -> null
                }
            }
            when (info?.status) {
                null -> {
                    failures++
                    if (failures >= GuideThresholds.ARRIVAL_MAX_FAILURES) {
                        // 실시간이 실패했을 때만 시간표로 다음 열차를 찾는다. 시간표만 쓰는 구간은 방금 시간표가 실패했으므로 다시 묻지 않는다
                        val next = timetableTarget?.takeIf { realtime }?.let {
                            withTimeoutOrNull(GuideThresholds.ARRIVAL_TIMEOUT_MILLIS) { nextDepartures(it) } as? Timetable.Departures
                        }
                        set(ArrivalState.Failed(failures, next?.upcoming?.firstOrNull()?.let(::toNextDeparture)))
                    }
                }
                ArrivalStatus.REALTIME, ArrivalStatus.TIMETABLE, ArrivalStatus.NO_ARRIVALS -> {
                    failures = 0
                    last = info
                    lastReceivedAt = now()
                    set(ArrivalState.Live(info))
                }
                ArrivalStatus.UNSUPPORTED_AREA, ArrivalStatus.MATCH_FAILED -> {
                    if (timetableTarget != null && realtime) {
                        // 실시간 대신 시간표로 이어서 보여 준다. 기다리지 않고 바로 시간표를 조회.
                        // 서버가 실시간 미제공이라고 했으니 마지막 실시간 값은 버린다(시간표가 실패해도 실시간처럼 남지 않게)
                        timetableFallback = info.status
                        last = null
                        set(ArrivalState.Loading)
                        continue
                    }
                    set(ArrivalState.Unavailable(info.status))
                    return
                }
            }
            // 조회 시작 시각 기준으로 30초 간격을 맞춘다. [다시 시도]를 누르면 바로 다음 조회
            withTimeoutOrNull(GuideThresholds.ARRIVAL_POLL_INTERVAL_MILLIS - (now() - startedAt)) { retries.first() }
        }
    }

    /** 시간표로 만든 도착 정보. 남은 열차가 없으면 도착 예정 없음 */
    private fun timetableInfo(segment: Segment, upcoming: List<OffsetDateTime>) = ArrivalInfo(
        routeLabel = segment.label,
        firstMinutes = upcoming.getOrNull(0)?.let { minutesUntil(it) },
        secondMinutes = upcoming.getOrNull(1)?.let { minutesUntil(it) },
        baseTime = wallClock().toLocalTime().withSecond(0).withNano(0),
        status = if (upcoming.isEmpty()) ArrivalStatus.NO_ARRIVALS else ArrivalStatus.TIMETABLE,
        source = ArrivalSource.PUBLIC_SUBWAY_TIMETABLE,
    )

    /** 지금 이후 출발 시각. 제공 안 함과 요청 실패를 구분한다 */
    private suspend fun nextDepartures(target: SubwayTarget): Timetable {
        if (timetableNotProvided) return Timetable.NotProvided
        val all = departures ?: run {
            val item = fetchTimetable(target).getOrNull() ?: return Timetable.RequestFailed
            if (!item.available) {
                timetableNotProvided = true
                return Timetable.NotProvided
            }
            item.departures.also { departures = it }
        }
        val base = wallClock().toOffsetDateTime()
        val upcoming = all.filter { it.isAfter(base) }
        // 막차가 지났거나 날짜가 바뀌었으면 다음 조회 때 시간표를 새로 받는다
        if (upcoming.isEmpty()) departures = null
        return Timetable.Departures(upcoming)
    }

    private fun minutesUntil(time: OffsetDateTime): Int =
        Duration.between(wallClock().toOffsetDateTime(), time).toMinutes().toInt()

    private fun toNextDeparture(time: OffsetDateTime) =
        NextDeparture(time.atZoneSameInstant(SEOUL).toLocalTime().withSecond(0).withNano(0), minutesUntil(time))

    private fun isFresh() = now() - lastReceivedAt < GuideThresholds.ARRIVAL_STALE_MILLIS

    private fun set(value: ArrivalState?) {
        state = value
        publish(value)
    }
}

/** 시간표 조회 결과: 받음(남은 출발 시각), 서버가 제공 안 함, 요청 실패 */
private sealed interface Timetable {
    data class Departures(val upcoming: List<OffsetDateTime>) : Timetable
    data object NotProvided : Timetable
    data object RequestFailed : Timetable
}

private val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")

private fun TransitMatchStatus.toArrivalStatus() =
    if (this == TransitMatchStatus.UNSUPPORTED_AREA) ArrivalStatus.UNSUPPORTED_AREA else ArrivalStatus.MATCH_FAILED
