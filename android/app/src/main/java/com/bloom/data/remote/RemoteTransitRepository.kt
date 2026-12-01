package com.bloom.data.remote

import com.bloom.core.model.ArrivalInfo
import com.bloom.core.model.ArrivalSource
import com.bloom.core.model.ArrivalStatus
import com.bloom.core.model.ArrivalTarget
import com.bloom.core.model.Segment
import com.bloom.core.model.SubwayTarget
import com.bloom.core.model.TimetableItem
import com.bloom.core.network.ApiException
import com.bloom.core.network.RouteTransitApi
import com.bloom.core.network.dto.TimetableRequestDto
import com.bloom.core.network.requireData
import com.bloom.data.repository.TransitRepository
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
        val target = requireNotNull(segment.transit?.arrivalTarget) { "도착 조회 대상이 없는 구간" }
        val data = api.arrivals(target.toDto()).requireData()
        val now = ZonedDateTime.now(clock)
        // TIMETABLE 은 앱이 시간표로 만드는 상태라 서버 응답으로는 오지 않음. 모르는 값은 실패로 보고 30초 뒤 다시 조회
        val status = ArrivalStatus.entries.find { it.name == data.status && it != ArrivalStatus.TIMETABLE }
            ?: throw ApiException(data.status)
        val times = data.arrivals.map { OffsetDateTime.parse(it) }.sorted()
        ArrivalInfo(
            routeLabel = segment.label,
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
