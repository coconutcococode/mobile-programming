package com.bloom.data.remote

import com.bloom.core.model.ArrivalInfo
import com.bloom.core.model.ArrivalSource
import com.bloom.core.model.ArrivalStatus
import com.bloom.core.model.ArrivalTarget
import com.bloom.core.model.RouteArrival
import com.bloom.core.model.RouteArrivalTarget
import com.bloom.core.model.Segment
import com.bloom.core.model.SubwayTarget
import com.bloom.core.model.TimetableItem
import com.bloom.core.network.ApiException
import com.bloom.core.network.RouteTransitApi
import com.bloom.core.network.dto.TimetableRequestDto
import com.bloom.core.network.requireData
import com.bloom.data.repository.TransitRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 서버 도착 정보 저장소. 실시간 도착(T01)과 지하철 시간표(T02).
 * 서버는 도착 예정 '시각'을 주고, 앱이 지금 시각과의 차이로 'n분 후'를 만듦. [clock] 은 테스트에서 시각을 고정하려고 받음
 */
@Singleton
class RemoteTransitRepository internal constructor(
    private val api: RouteTransitApi,
    private val clock: Clock,
) : TransitRepository {

    @Inject
    constructor(api: RouteTransitApi) : this(api, Clock.system(SEOUL))

    override suspend fun arrivals(segment: Segment): Result<ArrivalInfo> = runApi {
        val transit = segment.transit
        val routes = transit?.arrivalTargets.orEmpty()
        val single = routes.singleOrNull()
        when {
            // 여러 대 중 한 대만 대조된 구간도 어느 버스 값인지 보이게 버스별 줄로 만든다
            routes.size > 1 || (single != null && single.label != segment.label) -> arrivalsOfRoutes(routes)
            single != null -> arrivalOf(single.label, single.target)
            else -> arrivalOf(segment.label, requireNotNull(transit?.arrivalTarget) { "도착 조회 대상이 없는 구간" })
        }
    }

    /**
     * 버스 여러 대가 묶인 구간(#75): 대조된 버스마다 동시에 조회해서 합친다. 일부 버스가 실패하거나 실시간 미제공이면 빼고
     * 나머지로 보여 준다. 쓸 값이 없을 때 실패가 하나라도 있으면 실패, 모두 답했는데 전부 미제공이면 그 상태로 답한다.
     * 기준 시각은 가장 이른 것(가장 오래된 값 기준으로 보이게)
     */
    private suspend fun arrivalsOfRoutes(routes: List<RouteArrivalTarget>): ArrivalInfo = coroutineScope {
        val results = routes.map { async { runApi { arrivalOf(it.label, it.target) } } }.awaitAll()
        val infos = results.mapNotNull { it.getOrNull() }
        if (infos.isEmpty()) throw results.first().exceptionOrNull()!!
        val usable = infos.filter { it.status == ArrivalStatus.REALTIME || it.status == ArrivalStatus.NO_ARRIVALS }
        if (usable.isEmpty()) {
            // 일시적 실패가 섞여 있으면 실패로 돌려 30초 뒤 다시 조회한다(대조 실패 하나 때문에 조회가 멈추지 않게).
            // 모든 버스가 답했는데 전부 미제공일 때만 그 상태로 끝낸다
            results.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { throw it }
            return@coroutineScope infos.first()
        }
        val bySoonest = usable.sortedWith(compareBy(nullsLast()) { it.firstMinutes })
        bySoonest.first().copy(
            baseTime = usable.minOf { it.baseTime },
            status = if (usable.any { it.status == ArrivalStatus.REALTIME }) ArrivalStatus.REALTIME else ArrivalStatus.NO_ARRIVALS,
            routes = bySoonest.map { RouteArrival(it.routeLabel, it.firstMinutes, it.secondMinutes) },
        )
    }

    /** 노선 하나의 실시간 도착(T01) */
    private suspend fun arrivalOf(label: String, target: ArrivalTarget): ArrivalInfo {
        val data = api.arrivals(target.toDto()).requireData()
        val now = ZonedDateTime.now(clock)
        // TIMETABLE 은 앱이 시간표로 만드는 상태라 서버 응답으로는 오지 않음. 모르는 값은 실패로 보고 30초 뒤 다시 조회
        val status = ArrivalStatus.entries.find { it.name == data.status && it != ArrivalStatus.TIMETABLE }
            ?: throw ApiException(data.status)
        val times = data.arrivals.map { OffsetDateTime.parse(it) }.sorted()
        return ArrivalInfo(
            routeLabel = label,
            firstMinutes = times.getOrNull(0)?.let { minutesUntil(now, it) },
            secondMinutes = times.getOrNull(1)?.let { minutesUntil(now, it) },
            // NFR-03 기준 시각: 서버가 도착 정보를 받은 시각. 없으면(대조 실패 등) 지금
            baseTime = (data.baseTime?.let { OffsetDateTime.parse(it).atZoneSameInstant(SEOUL) } ?: now)
                .toLocalTime().truncatedTo(ChronoUnit.MINUTES),
            status = if (status == ArrivalStatus.REALTIME && times.isEmpty()) ArrivalStatus.NO_ARRIVALS else status,
            source = ArrivalSource.entries.find { it.name == data.source }
                ?: if (target is ArrivalTarget.Bus) ArrivalSource.SEOUL_BUS else ArrivalSource.SEOUL_SUBWAY,
        )
    }

    /**
     * 오늘 운행일의 시간표. 자정을 넘겨 다니는 열차(막차 등)는 전날 운행일에 들어 있어서,
     * 새벽([SERVICE_DAY_START_HOUR] 시 전)에는 전날 운행일도 함께 받아 합침
     */
    override suspend fun timetable(target: SubwayTarget): Result<TimetableItem> = runApi {
        val now = ZonedDateTime.now(clock)
        val today = now.toLocalDate()
        val serviceDates = if (now.hour < SERVICE_DAY_START_HOUR) listOf(today.minusDays(1), today) else listOf(today)
        val items = serviceDates.map { date ->
            api.subwayTimetables(TimetableRequestDto(listOf(target.toDto()), date.toString()))
                .requireData().items.firstOrNull() ?: throw ApiException(null)
        }
        val available = items.filter { it.status == AVAILABLE }
        TimetableItem(
            target = target,
            available = available.isNotEmpty(),
            departures = available.flatMap { it.departures }.map { OffsetDateTime.parse(it) }
                .distinctBy { it.toInstant() }.sorted(),
        )
    }

    /** 남은 분(버림). 1분 안에 오면 0 → 화면은 '곧 도착' */
    private fun minutesUntil(now: ZonedDateTime, time: OffsetDateTime): Int =
        Duration.between(now.toOffsetDateTime(), time).toMinutes().toInt().coerceAtLeast(0)

    private companion object {
        const val AVAILABLE = "AVAILABLE"

        /** 서울 지하철 운행일이 바뀌는 시각(막차는 대략 1시 전, 첫차는 5시 넘어서) */
        const val SERVICE_DAY_START_HOUR = 4
    }
}
