package com.bloom

import android.content.Context
import com.bloom.core.model.ArrivalState
import com.bloom.core.model.Favorite
import com.bloom.core.model.GuideSession
import com.bloom.core.model.LatLng
import com.bloom.core.model.LocationFix
import com.bloom.core.model.Place
import com.bloom.core.model.PlaceCategory
import com.bloom.core.model.PlaceSearchCondition
import com.bloom.core.model.RouteCandidate
import com.bloom.core.model.UserAccount
import com.bloom.core.navigation.RouteDetailRoute
import com.bloom.data.repository.AuthRepository
import com.bloom.data.repository.FavoriteRepository
import com.bloom.data.repository.GuideSessionRepository
import com.bloom.data.repository.RouteRepository
import com.bloom.feature.route.RouteDetailViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalTime

/** S-03 경로 상세 ☆: 목적지를 경로 후보가 받은 재검색 조건과 함께 저장한다. */
@OptIn(ExperimentalCoroutinesApi::class)
class RouteDetailFavoriteTest {

    private val dispatcher = StandardTestDispatcher()
    private val destination = Place("place-1", "한성대학교", "서울 성북구", LatLng(37.5826, 127.0106))
    private val candidate = RouteCandidate("c1", destination, 20, LocalTime.NOON, 0, 300, emptyList())

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class Auth(user: UserAccount?) : AuthRepository {
        override val currentUser: StateFlow<UserAccount?> = MutableStateFlow(user)
        override suspend fun signInWithGoogle(activityContext: Context) = Result.success(currentUser.value!!)
        override suspend fun signOut() = Unit
        override suspend fun idToken(uid: String, forceRefresh: Boolean): String? = null
    }

    private inner class OneCandidate : RouteRepository {
        override suspend fun searchRoutes(origin: LatLng, destination: Place) = Result.success(listOf(candidate))
        override fun findCandidate(candidateId: String): RouteCandidate? = candidate.takeIf { it.id == candidateId }
        override fun clearCandidates() = Unit
    }

    private object NoGuide : GuideSessionRepository {
        override val session: StateFlow<GuideSession?> = MutableStateFlow(null)
        override fun start(route: RouteCandidate) = Unit
        override fun onLocation(fix: LocationFix) = Unit
        override fun onTick() = Unit
        override fun board() = Unit
        override fun selectRoute(label: String) = Unit
        override fun alight() = Unit
        override fun next() = Unit
        override fun moveToStep(index: Int) = Unit
        override fun correctStation(passedStops: Int) = Unit
        override fun updateArrival(arrival: ArrivalState?) = Unit
        override suspend fun reroute(from: LatLng) = false
        override fun end() = Unit
    }

    /** 저장한 장소 · 이름 · 조건 기록. 저장하면 목록에도 들어간다 */
    private class RecordingFavorites : FavoriteRepository {
        val list = MutableStateFlow<List<Favorite>>(emptyList())
        val saved = mutableListOf<Triple<String, String, PlaceSearchCondition>>()
        override fun observeFavorites(): Flow<List<Favorite>> = list
        override suspend fun add(place: Place, alias: String, condition: PlaceSearchCondition): Result<Favorite> {
            saved += Triple(place.id, alias, condition)
            val favorite = Favorite("f${saved.size}", place.id, alias, searchKeyword = condition.query.orEmpty(), address = place.address)
            list.value += favorite
            return Result.success(favorite)
        }
        override suspend fun rename(favoriteId: String, alias: String) = Result.success(Unit)
        override suspend fun delete(favoriteId: String) = Result.success(Unit)
        override suspend fun sync() = Result.success(Unit)
        override suspend fun syncAfterSignIn() = Result.success(Unit)
        override suspend fun replacePlace(favoriteId: String, place: Place, condition: PlaceSearchCondition) = Result.success(Unit)
    }

    private val signedIn = UserAccount("u1", "test@example.com", null)

    private fun viewModel(condition: PlaceSearchCondition, favorites: FavoriteRepository, user: UserAccount? = signedIn) =
        RouteDetailViewModel(RouteDetailRoute("c1", condition), OneCandidate(), NoGuide, favorites, Auth(user))

    @Test
    fun `검색으로 고른 목적지는 검색어를 처음 이름으로 보여 주고 검색어 조건으로 저장한다`() = runTest(dispatcher) {
        val favorites = RecordingFavorites()
        val vm = viewModel(PlaceSearchCondition(query = "한성대"), favorites)
        backgroundScope.launch { vm.isSaved.collect {} }
        advanceUntilIdle()
        assertEquals("한성대", vm.initialAlias)
        assertFalse(vm.isSaved.value)

        vm.save("학교")
        advanceUntilIdle()

        assertEquals(listOf(Triple("place-1", "학교", PlaceSearchCondition(query = "한성대"))), favorites.saved)
        assertTrue(vm.isSaved.value)
        assertEquals("즐겨찾기에 저장했어요", vm.message.value)
    }

    @Test
    fun `주변에서 고른 목적지는 처음 이름을 비우고 카테고리와 중심을 조건으로 저장한다`() = runTest(dispatcher) {
        val favorites = RecordingFavorites()
        val condition = PlaceSearchCondition(category = PlaceCategory.CAFE, center = LatLng(37.58, 127.01))
        val vm = viewModel(condition, favorites)
        assertEquals("", vm.initialAlias)

        vm.save("카페")
        advanceUntilIdle()

        assertEquals(listOf(Triple("place-1", "카페", condition)), favorites.saved)
    }

    @Test
    fun `이미 즐겨찾기에 있는 목적지는 채운 별로 표시한다`() = runTest(dispatcher) {
        val favorites = RecordingFavorites()
        favorites.list.value = listOf(Favorite("f0", "place-1", "학교", searchKeyword = "", address = ""))
        val vm = viewModel(PlaceSearchCondition.None, favorites)
        backgroundScope.launch { vm.isSaved.collect {} }
        advanceUntilIdle()

        assertTrue(vm.isSaved.value)
    }

    @Test
    fun `로그인 상태를 바로 알 수 있다`() = runTest(dispatcher) {
        assertTrue(viewModel(PlaceSearchCondition.None, RecordingFavorites()).isLoggedIn.value)
        assertFalse(viewModel(PlaceSearchCondition.None, RecordingFavorites(), user = null).isLoggedIn.value)
    }
}
