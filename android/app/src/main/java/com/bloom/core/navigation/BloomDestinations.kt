package com.bloom.core.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.ui.graphics.vector.ImageVector
import com.bloom.core.model.LatLng
import com.bloom.core.model.PlaceCategory
import com.bloom.core.model.PlaceSearchCondition
import kotlinx.serialization.Serializable

// 화면 번호는 UI 설계서 1.2 전체 화면 목록 기준.

// ── 하단 탭 루트(깊이 0) ──
@Serializable data object HomeRoute          // S-01 홈(지도)
@Serializable data object NearbyRoute        // S-06 주변(지도 + 추천 시트)
@Serializable data object FavoritesRoute     // S-07 즐겨찾기
@Serializable data object SettingsRoute      // S-08 설정

// ── 스택 화면 ──
/** S-01 검색 상태(하단 탭 숨김). 결과를 고르면 S-02 로 */
@Serializable data object SearchRoute

/**
 * S-02 경로 후보 목록. 목적지는 장소 ID 와 재검색 조건(#14)으로 넘기고 화면에서 다시 찾는다.
 * 재검색 조건은 화면 이동 인자로 넘길 수 있는 기본 타입으로 나눠 둠([condition] 으로 합쳐 읽음).
 * @param searchQuery 사용자가 직접 입력한 검색어(검색 · 최근 목적지 · 검색으로 저장한 즐겨찾기에서 올 때).
 *  즐겨찾기 '검색어' 칸에는 장소 이름이 아니라 이 값만 저장한다(NFR-11).
 * @param category, centerLatitude, centerLongitude 주변(카테고리)에서 고른 장소의 카테고리와 검색 중심. 지도 예시 핀은 모두 null
 */
@Serializable data class RouteCandidatesRoute(
    val destinationPlaceId: String,
    val destinationName: String,
    val searchQuery: String? = null,
    val category: PlaceCategory? = null,
    val centerLatitude: Double? = null,
    val centerLongitude: Double? = null,
) {
    constructor(destinationPlaceId: String, destinationName: String, condition: PlaceSearchCondition) : this(
        destinationPlaceId, destinationName, condition.query, condition.category,
        condition.center?.latitude, condition.center?.longitude,
    )

    val condition: PlaceSearchCondition
        get() = searchCondition(searchQuery, category, centerLatitude, centerLongitude)
}

/**
 * S-03 경로 상세. 후보는 메모리(RouteRepository)에 있으므로 ID 만 넘긴다.
 * 재검색 조건은 경로 후보(S-02)가 받은 그대로 넘겨 ☆ 저장 때 목적지와 함께 저장한다([RouteCandidatesRoute] 와 같은 규칙).
 */
@Serializable data class RouteDetailRoute(
    val candidateId: String,
    val searchQuery: String? = null,
    val category: PlaceCategory? = null,
    val centerLatitude: Double? = null,
    val centerLongitude: Double? = null,
) {
    constructor(candidateId: String, condition: PlaceSearchCondition) : this(
        candidateId, condition.query, condition.category, condition.center?.latitude, condition.center?.longitude,
    )

    val condition: PlaceSearchCondition
        get() = searchCondition(searchQuery, category, centerLatitude, centerLongitude)
}

@Serializable data object GuideRoute              // S-04 안내 진행(앱 내) — 하단 탭 숨김
/** S-08-P1 위치 권한 안내. 경로 후보에서 왔으면 목적지를 받아 권한을 켜고 돌아왔을 때 바로 같은 목적지로 검색 */
@Serializable data class LocationPermissionRoute(
    val destinationPlaceId: String? = null,
    val destinationName: String? = null,
    val searchQuery: String? = null,
    val category: PlaceCategory? = null,
    val centerLatitude: Double? = null,
    val centerLongitude: Double? = null,
) {
    val condition: PlaceSearchCondition
        get() = searchCondition(searchQuery, category, centerLatitude, centerLongitude)
}

private fun searchCondition(query: String?, category: PlaceCategory?, latitude: Double?, longitude: Double?) =
    PlaceSearchCondition(
        query = query,
        category = category,
        center = if (latitude != null && longitude != null) LatLng(latitude, longitude) else null,
    )
@Serializable data object DataSourceRoute         // S-08-I1 데이터 출처

enum class TopLevelTab(
    val route: Any,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    HOME(HomeRoute, "홈", Icons.Filled.Home, Icons.Outlined.Home),
    NEARBY(NearbyRoute, "주변", Icons.Filled.Place, Icons.Outlined.Place),
    FAVORITES(FavoritesRoute, "즐겨찾기", Icons.Filled.Star, Icons.Outlined.StarOutline),
    SETTINGS(SettingsRoute, "설정", Icons.Filled.Settings, Icons.Outlined.Settings),
}
