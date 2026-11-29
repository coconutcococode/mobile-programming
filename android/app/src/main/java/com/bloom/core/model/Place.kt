package com.bloom.core.model

data class LatLng(val latitude: Double, val longitude: Double) {
    companion object {
        /** 위치 권한 전 기본 지역(S-01-0): 서울시청 주변 */
        val SeoulCityHall = LatLng(37.5662952, 126.9779451)
    }
}

/** 주변 장소 카테고리 4종 (FR-04) */
enum class PlaceCategory(val label: String) {
    CAFE("카페"),
    CONVENIENCE_STORE("편의점"),
    RESTAURANT("음식점"),
    CULTURE("문화시설"),
}

/** 장소 정보 제공처. 카카오 장애 때 주변 장소는 공공 상가정보로 대체되며 출처 표시 필요(NFR-06, NFR-12) */
enum class PlaceSource { KAKAO, PUBLIC_MARKET }

/**
 * 장소. 카카오 응답 중 저장 가능한 값은 장소 ID 하나뿐이다(NFR-11).
 * 나머지 필드는 화면 표시용으로만 메모리에 들고 있는다.
 */
data class Place(
    val id: String,
    val name: String,
    val address: String,
    val location: LatLng,
    val category: PlaceCategory? = null,
    val phone: String? = null,
    val placeUrl: String? = null,
    val distanceMeters: Int? = null,
    val walkMinutes: Int? = null,
    /** [id] 는 제공처 안에서만 고유(서버 식별자는 source + placeId 쌍) */
    val source: PlaceSource = PlaceSource.KAKAO,
)

object PlaceLimits {
    const val MAX_AUTOCOMPLETE = 10
    const val SEARCH_DEBOUNCE_MILLIS = 300L
    const val MAX_RECENT_DESTINATIONS = 20
    const val NEARBY_RADIUS_METERS = 500
    const val MAX_NEARBY = 10
}
