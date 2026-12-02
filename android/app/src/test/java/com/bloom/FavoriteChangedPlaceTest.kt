package com.bloom

import android.content.Context
import com.bloom.core.designsystem.UiState
import com.bloom.core.model.Favorite
import com.bloom.core.model.LatLng
import com.bloom.core.model.Place
import com.bloom.core.model.PlaceCategory
import com.bloom.core.model.PlaceNotFoundException
import com.bloom.core.model.PlaceSearchCondition
import com.bloom.core.model.UserAccount
import com.bloom.data.fake.SamplePlaces
import com.bloom.data.repository.AuthRepository
import com.bloom.data.repository.FavoriteRepository
import com.bloom.data.repository.PlaceRepository
import com.bloom.feature.favorites.FavoritesViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.IOException

/** 즐겨찾기를 누르면 재검색 조건으로 다시 찾고, 같은 장소가 없으면 장소 정보 변경(S-07-4)에서 다시 고름 */
@OptIn(ExperimentalCoroutinesApi::class)
class FavoriteChangedPlaceTest {

    private val dispatcher = StandardTestDispatcher()
    private val newStore = Place("kakao-2", "새로 옮긴 가게", "서울 마포구", LatLng(37.55, 126.92))
    private val byQuery = Favorite("f1", "kakao-1", "알바", searchKeyword = "신촌 스타벅스", address = "")
    private val byNearby = Favorite(
        "f2", "kakao-9", "카페", searchKeyword = "", address = "",
        category = PlaceCategory.CAFE, center = LatLng(37.566, 126.978),
    )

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

    /** [found] 에 있는 장소 ID 만 다시 찾아지고, 검색 · 주변은 [newStore] 를 돌려주며 요청을 기록 */
    private inner class Places(private val found: Set<String>, private val gate: CompletableDeferred<Unit>? = null) : PlaceRepository {
        val searches = mutableListOf<String>()
        val nearbys = mutableListOf<Pair<LatLng, PlaceCategory>>()
        override suspend fun search(query: String, near: LatLng?): Result<List<Place>> {
            searches += query
            gate?.await()
            return Result.success(listOf(newStore))
        }
        override suspend fun findPlace(placeId: String, condition: PlaceSearchCondition): Result<Place> =
            if (placeId in found) Result.success(SamplePlaces.School) else Result.failure(PlaceNotFoundException())
        override suspend fun nearby(center: LatLng, category: PlaceCategory) =
            Result.success(listOf(newStore)).also { nearbys += center to category }
    }

    private class Favorites(var fail: Boolean = false) : FavoriteRepository {
        val replaced = mutableListOf<Pair<String, String>>()
        override fun observeFavorites(): Flow<List<Favorite>> = flowOf(emptyList())
        override suspend fun add(place: Place, alias: String, condition: PlaceSearchCondition): Result<Favorite> = error("사용 안 함")
        override suspend fun rename(favoriteId: String, alias: String) = Result.success(Unit)
        override suspend fun delete(favoriteId: String) = Result.success(Unit)
        override suspend fun sync() = Result.success(Unit)
        override suspend fun syncAfterSignIn() = Result.success(Unit)
        override suspend fun replacePlace(favoriteId: String, place: Place, condition: PlaceSearchCondition): Result<Unit> {
            replaced += favoriteId to place.id
            return if (fail) Result.failure(IOException("offline")) else Result.success(Unit)
        }
    }

    @Test
    fun `다시 찾으면 바로 경로 후보로 이동한다`() = runTest(dispatcher) {
        val vm = FavoritesViewModel(SignedIn, Favorites(), Places(found = setOf("kakao-1")), flowOf(true))
        vm.open(byQuery)
        advanceUntilIdle()

        assertEquals(byQuery, vm.openRoute.first())
        assertNull(vm.changed.value)
        assertNull(vm.opening.value)
    }

    @Test
    fun `같은 장소가 없으면 저장한 검색어로 다시 검색한 결과를 보여 주고 고르면 바꿔 저장한 뒤 이동한다`() = runTest(dispatcher) {
        val places = Places(found = emptySet())
        val favorites = Favorites()
        val vm = FavoritesViewModel(SignedIn, favorites, places, flowOf(true))
        vm.open(byQuery)
        advanceUntilIdle()

        assertEquals(listOf("신촌 스타벅스"), places.searches)
        assertEquals(UiState.Success(listOf(newStore)), vm.changed.value?.candidates)

        vm.pickChanged(newStore)
        advanceUntilIdle()
        assertEquals(listOf("f1" to "kakao-2"), favorites.replaced)
        assertEquals("kakao-2", vm.openRoute.first().placeId)
        assertNull(vm.changed.value)
    }

    @Test
    fun `주변에서 저장한 즐겨찾기는 같은 카테고리와 중심으로 다시 조회한 결과를 보여 준다`() = runTest(dispatcher) {
        val places = Places(found = emptySet())
        val vm = FavoritesViewModel(SignedIn, Favorites(), places, flowOf(true))
        vm.open(byNearby)
        advanceUntilIdle()

        assertEquals(listOf(LatLng(37.566, 126.978) to PlaceCategory.CAFE), places.nearbys)
        assertEquals(UiState.Success(listOf(newStore)), vm.changed.value?.candidates)
    }

    @Test
    fun `다시 검색하는 동안 창을 닫으면 검색이 끝나도 창이 다시 열리지 않는다`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val vm = FavoritesViewModel(SignedIn, Favorites(), Places(found = emptySet(), gate = gate), flowOf(true))
        vm.open(byQuery)
        advanceUntilIdle()
        assertEquals(UiState.Loading, vm.changed.value?.candidates)

        vm.dismissChanged()
        gate.complete(Unit)
        advanceUntilIdle()

        assertNull(vm.changed.value)
    }

    @Test
    fun `다시 고른 장소 저장에 실패해도 이동하고 다시 시도하면 같은 장소로 다시 저장한다`() = runTest(dispatcher) {
        val favorites = Favorites(fail = true)
        val vm = FavoritesViewModel(SignedIn, favorites, Places(found = emptySet()), flowOf(true))
        vm.open(byQuery)
        advanceUntilIdle()
        vm.pickChanged(newStore)
        advanceUntilIdle()
        assertEquals("kakao-2", vm.openRoute.first().placeId)

        favorites.fail = false
        vm.actionError.value!!.retry()
        advanceUntilIdle()

        assertEquals(listOf("f1" to "kakao-2", "f1" to "kakao-2"), favorites.replaced)
        assertNull(vm.actionError.value)
    }
}
