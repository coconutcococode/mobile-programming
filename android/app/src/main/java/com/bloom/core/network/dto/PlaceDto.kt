package com.bloom.core.network.dto

import kotlinx.serialization.Serializable

/**
 * 서버 장소 응답. 장소는 (source, placeId) 쌍으로 구분.
 * category 는 CAFE, CONVENIENCE_STORE, RESTAURANT, CULTURE 중 하나이고, 모르는 값이 와도 해석이 실패하지 않게 문자열로 받음.
 */
@Serializable
data class PlaceDto(
    val source: String,
    val placeId: String,
    val name: String,
    val location: LocationDto,
    val address: String? = null,
    val category: String? = null,
    val distanceMeters: Int? = null,
    val walkMinutes: Int? = null,
    val phone: String? = null,
    val placeUrl: String? = null,
)

/**
 * 주변 장소(P03) 요청 본문. 정렬은 거리순(DISTANCE)만 사용.
 * sort 에 기본값을 두지 않은 이유: kotlinx.serialization 은 기본값과 같은 값을 JSON 에서 빼고 보내는데, 서버는 sort 가 없으면 400
 */
@Serializable
data class NearbyRequestDto(
    val center: LocationDto,
    val category: String,
    val sort: String,
)

/** 장소 목록 응답의 data(`{ items: [...] }`). 주변 응답의 source, status 등 나머지 필드는 쓰지 않아 받지 않음 */
@Serializable
data class PlaceListDto(
    val items: List<PlaceDto>,
)

/** 장소 상세 응답의 data(`{ place: {...} }`) */
@Serializable
data class PlaceDetailDto(
    val place: PlaceDto,
)

@Serializable
data class LocationDto(
    val latitude: Double,
    val longitude: Double,
)
