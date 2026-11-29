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

@Serializable
data class LocationDto(
    val latitude: Double,
    val longitude: Double,
)
