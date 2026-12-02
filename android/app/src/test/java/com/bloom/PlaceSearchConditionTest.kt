package com.bloom

import android.content.Context
import com.bloom.core.model.LatLng
import com.bloom.core.model.Place
import com.bloom.core.model.PlaceCategory
import com.bloom.core.model.PlaceSearchCondition
import com.bloom.core.model.UserAccount
import com.bloom.core.navigation.RouteCandidatesRoute
import com.bloom.data.fake.FakeFavoriteRepository
import com.bloom.data.repository.AuthRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** 재검색 조건(#14): 저장 시 중심 좌표 반올림, 즐겨찾기 저장, 화면 이동 인자로 주고받기 */
class PlaceSearchConditionTest {

    private object SignedIn : AuthRepository {
        override val currentUser: StateFlow<UserAccount?> = MutableStateFlow(UserAccount("u1", "test@example.com", null))
        override suspend fun signInWithGoogle(activityContext: Context) = Result.success(currentUser.value!!)
        override suspend fun signOut() = Unit
        override suspend fun idToken(uid: String, forceRefresh: Boolean): String? = null
    }

    private val gps = LatLng(37.5662952, 126.9779451)

    @Test
    fun `저장할 때 중심 좌표는 약 100m 단위로 반올림한다`() {
        val stored = PlaceSearchCondition(category = PlaceCategory.CAFE, center = gps).forStorage()
        assertEquals(LatLng(37.566, 126.978), stored.center)
        assertEquals(PlaceCategory.CAFE, stored.category)
    }

    @Test
    fun `주변에서 저장한 즐겨찾기는 카테고리와 반올림한 중심을 재검색 조건으로 가진다`() = runTest {
        val place = Place("5001", "동네 카페", "", LatLng(37.5665, 126.978))
        val saved = FakeFavoriteRepository(SignedIn)
            .add(place, alias = "카페", PlaceSearchCondition(category = PlaceCategory.CAFE, center = gps)).getOrThrow()

        assertEquals("", saved.searchKeyword)
        assertEquals(PlaceSearchCondition(category = PlaceCategory.CAFE, center = LatLng(37.566, 126.978)), saved.searchCondition)
    }

    @Test
    fun `검색으로 저장한 즐겨찾기는 사용자가 친 검색어를 재검색 조건으로 가진다`() = runTest {
        val place = Place("8121", "서울역", "", LatLng(37.5547, 126.9707))
        val saved = FakeFavoriteRepository(SignedIn).add(place, alias = "역", PlaceSearchCondition(query = "서울")).getOrThrow()
        assertEquals("서울", saved.searchKeyword)
        assertEquals(PlaceSearchCondition(query = "서울"), saved.searchCondition)
    }

    @Test
    fun `경로 후보 화면 이동 인자는 재검색 조건을 그대로 주고받는다`() {
        val nearby = PlaceSearchCondition(category = PlaceCategory.RESTAURANT, center = gps)
        assertEquals(nearby, RouteCandidatesRoute("5001", "식당", nearby).condition)
        assertEquals(PlaceSearchCondition.None, RouteCandidatesRoute("sample", "예시").condition)
    }
}
