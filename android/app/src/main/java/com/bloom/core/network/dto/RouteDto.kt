package com.bloom.core.network.dto

import kotlinx.serialization.Serializable

/** 경로 후보 조회(N01) 요청 본문. 명세 밖 필드가 있으면 서버가 400 이라 이 두 가지만 보냄 */
@Serializable
data class RouteSearchRequestDto(
    val origin: LocationDto,
    val destination: RouteDestinationDto,
)

/** 목적지. 서버는 source 로 KAKAO 만 받음 */
@Serializable
data class RouteDestinationDto(
    val source: String,
    val placeId: String,
    val location: LocationDto,
)

/**
 * 경로 후보 응답의 data. mode(WALK_ONLY, TRANSIT), searchedAt, landingUrl 은 화면에서 쓰지 않아 받지 않음.
 * 경로를 못 찾으면 candidates 가 빈 목록(화면은 '경로 없음' + 카카오맵 연결)
 */
@Serializable
data class RouteSearchDto(
    val candidates: List<RouteCandidateDto>,
)

/** 경로 후보 한 개. arrivalAt 은 ISO 8601 날짜·시각 문자열 */
@Serializable
data class RouteCandidateDto(
    val id: String,
    val totalMinutes: Int,
    val arrivalAt: String,
    val transferCount: Int,
    val walkMeters: Int,
    val segments: List<RouteSegmentDto>,
)

/** 구간. mode 는 WALK, BUS, SUBWAY 중 하나이고, 모르는 값이 와도 해석이 실패하지 않게 문자열로 받음 */
@Serializable
data class RouteSegmentDto(
    val mode: String,
    val label: String,
    val durationMinutes: Int,
    val distanceMeters: Int,
    val stopCount: Int,
    val startName: String,
    val endName: String,
    val directionLabel: String? = null,
    val path: List<LocationDto> = emptyList(),
    val startLocation: LocationDto? = null,
    val endLocation: LocationDto? = null,
    val transit: TransitDetailDto? = null,
)

/**
 * 버스·지하철 구간의 대조 결과. matchStatus 는 MATCHED, MATCH_FAILED, UNSUPPORTED_AREA.
 * arrivalTargets: 버스 여러 대가 묶인 구간("272 · 171 · 710")의 버스별 조회 대상(#75, 서버에 요청한 형식)
 */
@Serializable
data class TransitDetailDto(
    val matchStatus: String,
    val arrivalTarget: ArrivalTargetDto? = null,
    val arrivalTargets: List<RouteArrivalTargetDto> = emptyList(),
    val timetableTarget: TimetableTargetDto? = null,
    val stops: List<RouteStopDto>? = null,
)

/** 묶인 버스 하나. label 은 버스 번호("272") */
@Serializable
data class RouteArrivalTargetDto(
    val label: String,
    val arrivalTarget: ArrivalTargetDto,
)

@Serializable
data class RouteStopDto(
    val name: String,
    val location: LocationDto? = null,
)
