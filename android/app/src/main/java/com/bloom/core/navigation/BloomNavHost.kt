package com.bloom.core.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import com.bloom.core.model.Favorite
import com.bloom.core.model.Place
import com.bloom.core.model.PlaceSearchCondition
import com.bloom.feature.favorites.FavoritesScreen
import com.bloom.feature.guide.GuideScreen
import com.bloom.feature.home.HomeScreen
import com.bloom.feature.nearby.NearbyScreen
import com.bloom.feature.route.RouteCandidatesScreen
import com.bloom.feature.route.RouteDetailScreen
import com.bloom.feature.search.SearchScreen
import com.bloom.feature.settings.DataSourceScreen
import com.bloom.feature.settings.LocationPermissionScreen
import com.bloom.feature.settings.SettingsScreen

/** 화면 연결은 이 파일 한 곳에서만 한다. 각 화면은 navController 를 모르고 콜백만 받는다. */
@Composable
fun BloomNavHost(
    navController: NavHostController,
    onNavigateToTab: (TopLevelTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 지도 핀, 주변 목록(S-09 길찾기)에서 올 때는 사용자가 입력한 검색어가 없다. 주변은 카테고리 + 중심을 재검색 조건으로 넘김
    val toRouteCandidates: (Place, PlaceSearchCondition) -> Unit = { place, condition ->
        navController.navigate(RouteCandidatesRoute(place.id, place.name, condition))
    }
    // 즐겨찾기는 저장된 placeId 로 바로 넘긴다(장소 조회는 경로 후보 화면이 맡음).
    // 검색어로 저장한 즐겨찾기는 검색어, 주변에서 저장한 즐겨찾기는 카테고리 + 중심을 재검색 조건으로 넘긴다
    val toFavoriteRouteCandidates: (Favorite) -> Unit = { favorite ->
        navController.navigate(RouteCandidatesRoute(favorite.placeId, favorite.alias, favorite.searchCondition))
    }
    // '안내 시작' 시 S-02·S-03 은 스택에서 제거 → 스택은 항상 [홈, 안내]. S-04 뒤로가기 = 홈(안내는 계속).
    val toGuide: () -> Unit = {
        navController.navigate(GuideRoute) { popUpTo<HomeRoute>() }
    }

    NavHost(
        navController = navController,
        startDestination = HomeRoute,
        modifier = modifier,
    ) {
        composable<HomeRoute> {
            HomeScreen(
                onSearchClick = { navController.navigate(SearchRoute) },
                // 홈 장소 시트는 지도 예시 핀에서만 열려 재검색 조건이 없음
                onPlaceSelected = { place -> toRouteCandidates(place, PlaceSearchCondition.None) },
                onFavoriteClick = toFavoriteRouteCandidates,
                // 최근 목적지는 장소 이름을 저장하지 않으므로 표시 이름도 검색어를 쓴다
                onRecentClick = { recent ->
                    navController.navigate(RouteCandidatesRoute(recent.placeId, recent.query, PlaceSearchCondition(query = recent.query)))
                },
                onGuideBannerClick = toGuide,
                onResumeInterrupted = { target ->
                    navController.navigate(RouteCandidatesRoute(target.placeId, target.name, target.condition))
                },
                onLocationPermissionDenied = { navController.navigate(LocationPermissionRoute()) },
                onLoginRequired = { onNavigateToTab(TopLevelTab.SETTINGS) },
            )
        }
        composable<SearchRoute> {
            SearchScreen(
                onBack = { navController.popBackStack() },
                // 검색 화면은 스택에서 빼고 S-02 로 간다 → S-02 에서 뒤로가기 = 홈
                onDestinationChosen = { placeId, displayName, typedQuery ->
                    navController.navigate(RouteCandidatesRoute(placeId, displayName, PlaceSearchCondition(query = typedQuery))) {
                        popUpTo<SearchRoute> { inclusive = true }
                    }
                },
                onLocationPermissionDenied = { navController.navigate(LocationPermissionRoute()) },
            )
        }
        composable<NearbyRoute> {
            NearbyScreen(
                onDirections = toRouteCandidates,
                onLoginClick = { onNavigateToTab(TopLevelTab.SETTINGS) },
            )
        }
        composable<FavoritesRoute> {
            FavoritesScreen(
                onFavoriteClick = toFavoriteRouteCandidates,
                onLoginClick = { onNavigateToTab(TopLevelTab.SETTINGS) },
                onSearchClick = { onNavigateToTab(TopLevelTab.HOME) },
            )
        }
        composable<SettingsRoute> {
            SettingsScreen(
                onDataSourceClick = { navController.navigate(DataSourceRoute) },
            )
        }
        composable<RouteCandidatesRoute> { entry ->
            val route = entry.toRoute<RouteCandidatesRoute>()
            RouteCandidatesScreen(
                onBack = { navController.popBackStack() },
                onCandidateClick = { candidate -> navController.navigate(RouteDetailRoute(candidate.id, route.condition)) },
                // S-02 대신 S-08-P1 을 띄움 → S-08-P1 에서 뒤로가기 = S-02 로 들어오기 전 화면
                onLocationPermissionDenied = {
                    navController.navigate(
                        LocationPermissionRoute(
                            route.destinationPlaceId, route.destinationName,
                            route.searchQuery, route.category, route.centerLatitude, route.centerLongitude,
                        ),
                    ) {
                        popUpTo<RouteCandidatesRoute> { inclusive = true }
                    }
                },
            )
        }
        composable<RouteDetailRoute> {
            RouteDetailScreen(
                onBack = { navController.popBackStack() },
                onGuideStarted = toGuide,
                onOpenActiveGuide = toGuide,
                onLoginRequired = { onNavigateToTab(TopLevelTab.SETTINGS) },
            )
        }
        composable<GuideRoute> {
            GuideScreen(
                onBack = { navController.popBackStack() },
            )
        }
        composable<LocationPermissionRoute> { entry ->
            val route = entry.toRoute<LocationPermissionRoute>()
            val placeId = route.destinationPlaceId
            LocationPermissionScreen(
                onBack = { navController.popBackStack() },
                onFavoritesOnly = { onNavigateToTab(TopLevelTab.FAVORITES) },
                // 경로 후보에서 온 경우만: 권한을 켜고 돌아오면 S-08-P1 을 같은 목적지의 S-02 로 바꿈
                onPermissionGranted = placeId?.let {
                    {
                        navController.navigate(RouteCandidatesRoute(it, route.destinationName.orEmpty(), route.condition)) {
                            popUpTo<LocationPermissionRoute> { inclusive = true }
                        }
                    }
                },
            )
        }
        composable<DataSourceRoute> {
            DataSourceScreen(onBack = { navController.popBackStack() })
        }
    }
}
