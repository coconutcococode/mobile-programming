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

/**
 * 장소를 다시 찾는 재검색 조건(#14). 카카오 장소 정보는 저장할 수 없어(NFR-11) 장소 ID 와 이 조건만 들고 다니다가,
 * 같은 조건으로 다시 검색해 같은 ID 를 찾음.
 * - [query]: 사용자가 검색창에 직접 친 글자(검색, 최근 목적지, 검색으로 저장한 즐겨찾기)
 * - [category] + [center]: 사용자가 고른 주변 카테고리와 그때의 검색 중심(기기 위치나 지도 중심)
 * 카카오 응답의 장소 이름, 좌표, 분류는 조건에 넣지 않음. 지도 예시 핀처럼 조건이 없으면 [None]
 */
data class PlaceSearchCondition(
    val query: String? = null,
    val category: PlaceCategory? = null,
    val center: LatLng? = null,
) {
    /** 기기 · 서버 저장용. 중심 좌표를 소수 셋째 자리(약 100m)로 반올림해 정확한 위치가 남지 않게 함 */
    fun forStorage(): PlaceSearchCondition =
        copy(center = center?.let { LatLng(roundTo100m(it.latitude), roundTo100m(it.longitude)) })

    companion object {
        val None = PlaceSearchCondition()

        private fun roundTo100m(degree: Double) = Math.round(degree * 1_000) / 1_000.0
    }
}

/** 재검색 조건으로 다시 검색했는데 같은 장소 ID 가 없음(장소 정보 변경, FR-05). 화면에는 AppError.NotFound 로 안내 */
class PlaceNotFoundException : RuntimeException("재검색 결과에 같은 장소 ID 가 없음")

object PlaceLimits {
    const val MAX_AUTOCOMPLETE = 10
    const val SEARCH_DEBOUNCE_MILLIS = 300L
    const val MAX_RECENT_DESTINATIONS = 20
    const val NEARBY_RADIUS_METERS = 500
    const val MAX_NEARBY = 10
}
