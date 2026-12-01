package com.bloom.core.network.dto

import kotlinx.serialization.Serializable

/**
 * 실시간 도착 조회 대상(T01 요청 본문, N01 응답의 arrivalTarget).
 * mode 가 BUS 면 routeId, stopId, stopSequence, SUBWAY 면 lineId, stationId, patternId 만 채움.
 * 서버는 수단에 맞지 않는 필드가 있으면 400 이라, 값이 null 인 필드는 JSON 에서 빠지게 둠(Json 의 explicitNulls = false)
 */
@Serializable
data class ArrivalTargetDto(
    val mode: String,
    val routeId: String? = null,
    val stopId: String? = null,
    val stopSequence: Int? = null,
    val lineId: String? = null,
    val stationId: String? = null,
    val patternId: String? = null,
)

/**
 * 실시간 도착 응답의 data.
 * status: REALTIME, NO_ARRIVALS, UNSUPPORTED_AREA, MATCH_FAILED. source: SEOUL_BUS, SEOUL_SUBWAY(대조 실패면 null).
 * arrivals: 도착 예정 시각(ISO 8601) 최대 2개, 이른 순. retryAfterSeconds 는 앱이 30초 간격을 이미 지켜서 받지 않음
 */
@Serializable
data class ArrivalDto(
    val status: String,
    val source: String? = null,
    val baseTime: String? = null,
    val arrivals: List<String> = emptyList(),
)

/** 지하철 시간표 대상. stopSequence 는 같은 역에 두 번 서는 운행 패턴에서만 있음 */
@Serializable
data class TimetableTargetDto(
    val lineId: String,
    val stationId: String,
    val patternId: String,
    val stopSequence: Int? = null,
)

/** 지하철 시간표(T02) 요청 본문. serviceDate 는 운행일(YYYY-MM-DD), 대상은 1~5개 */
@Serializable
data class TimetableRequestDto(
    val targets: List<TimetableTargetDto>,
    val serviceDate: String,
)

/** 시간표 응답의 data(`{ items: [...] }`) */
@Serializable
data class TimetableListDto(
    val items: List<TimetableItemDto>,
)

/** status: AVAILABLE, UNAVAILABLE. departures: 출발 시각(ISO 8601). 자정을 넘긴 열차는 다음 날짜로 옴 */
@Serializable
data class TimetableItemDto(
    val target: TimetableTargetDto,
    val status: String,
    val departures: List<String> = emptyList(),
)
