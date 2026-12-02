package com.bloom

import android.content.Context
import com.bloom.core.location.LocationTracker
import com.bloom.core.model.Favorite
import com.bloom.core.model.LatLng
import com.bloom.core.model.LocationFix
import com.bloom.core.model.Place
import com.bloom.core.model.PlaceCategory
import com.bloom.core.model.PlaceSearchCondition
import com.bloom.core.model.UserAccount
import com.bloom.data.fake.FakePlaceRepository
import com.bloom.data.fake.SamplePlaces
import com.bloom.data.repository.AuthRepository
import com.bloom.data.repository.FavoriteRepository
import com.bloom.feature.nearby.NearbyViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** 주변(S-06) 즐겨찾기 저장: 저장 창을 연 뒤 위치가 도착해도 그 장소가 나온 목록의 재검색 조건으로 저장 */
@OptIn(ExperimentalCoroutinesApi::class)
class NearbyViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val here = LatLng(37.556, 126.923)

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private object SignedIn : AuthRepository {
        override val currentUser: StateFlow<UserAccount?> = MutableStateFlow(UserAccount("u1", "test@example.com", null))
        override suspend fun signInWithGoogle(activityContext: Context) = Result.success(currentUser.value!!)
        override suspend fun signOut() = Unit
        override suspend fun idToken(uid: String, forceRefresh: Boolean): String? = null
    }

    /** [location] 이 완료될 때 현재 위치가 도착 */
    private class SlowLocation(val location: CompletableDeferred<LatLng?>) : LocationTracker {
        override fun hasPreciseLocationPermission() = true
        override suspend fun currentLocation(): LatLng? = location.await()
        override fun locationUpdates(intervalMillis: Long): Flow<LocationFix> = emptyFlow()
    }

    /** 저장할 때 받은 재검색 조건 기록 */
    private class RecordingFavorites : FavoriteRepository {
        val conditions = mutableListOf<PlaceSearchCondition>()
        override fun observeFavorites(): Flow<List<Favorite>> = flowOf(emptyList())
        override suspend fun add(place: Place, alias: String, condition: PlaceSearchCondition): Result<Favorite> {
            conditions += condition
            return Result.success(Favorite("f1", place.id, alias, searchKeyword = "", address = ""))
        }
        override suspend fun rename(favoriteId: String, alias: String) = Result.success(Unit)
        override suspend fun delete(favoriteId: String) = Result.success(Unit)
        override suspend fun sync() = Result.success(Unit)
        override suspend fun syncAfterSignIn() = Result.success(Unit)
        override suspend fun replacePlace(favoriteId: String, place: Place, condition: PlaceSearchCondition) = Result.success(Unit)
    }

    @Test
    fun `저장 창을 연 뒤 위치가 도착해 목록을 다시 받아도 창을 연 때의 조건으로 저장한다`() = runTest(dispatcher) {
        val location = CompletableDeferred<LatLng?>()
        val favorites = RecordingFavorites()
        val vm = NearbyViewModel(SignedIn, flowOf(true), FakePlaceRepository(), favorites, SlowLocation(location))
        advanceUntilIdle()

        // 위치를 받기 전: 기본 위치(서울시청) 목록에서 장소를 골라 저장 창을 엶
        vm.startSaving(SamplePlaces.HongdaeStreet)
        location.complete(here)
        advanceUntilIdle()
        assertEquals(here, vm.center.value)

        vm.save(SamplePlaces.HongdaeStreet, "약속 장소")
        advanceUntilIdle()

        assertEquals(
            listOf(PlaceSearchCondition(category = PlaceCategory.CAFE, center = LatLng.SeoulCityHall)),
            favorites.conditions,
        )
    }

    @Test
    fun `저장 창을 닫고 다시 열면 지금 목록의 조건으로 저장한다`() = runTest(dispatcher) {
        val location = CompletableDeferred<LatLng?>()
        val favorites = RecordingFavorites()
        val vm = NearbyViewModel(SignedIn, flowOf(true), FakePlaceRepository(), favorites, SlowLocation(location))
        vm.startSaving(SamplePlaces.HongdaeStreet)
        vm.cancelSaving()
        location.complete(here)
        advanceUntilIdle()

        vm.startSaving(SamplePlaces.HongdaeStreet)
        vm.save(SamplePlaces.HongdaeStreet, "약속 장소")
        advanceUntilIdle()

        assertEquals(listOf(PlaceSearchCondition(category = PlaceCategory.CAFE, center = here)), favorites.conditions)
    }
}
