package com.bloom

import android.content.Context
import com.bloom.core.database.FavoriteDao
import com.bloom.core.database.FavoriteEntity
import com.bloom.core.model.LatLng
import com.bloom.core.model.Place
import com.bloom.core.model.PlaceCategory
import com.bloom.core.model.PlaceSearchCondition
import com.bloom.core.model.SyncState
import com.bloom.core.model.UserAccount
import com.bloom.core.network.AccountTag
import com.bloom.core.network.BloomApi
import com.bloom.core.network.dto.ApiResponse
import com.bloom.core.network.dto.FavoriteDto
import com.bloom.core.network.dto.FavoriteListDto
import com.bloom.core.network.dto.FavoriteSaveDto
import com.bloom.core.network.dto.LocationDto
import com.bloom.core.network.dto.NearbyRequestDto
import com.bloom.core.network.dto.PlaceDetailDto
import com.bloom.core.network.dto.PlaceListDto
import com.bloom.core.network.dto.SavedFavoriteDto
import com.bloom.core.network.dto.TokenExchangeDto
import com.bloom.data.local.RoomFavoriteRepository
import com.bloom.data.remote.BloomSession
import com.bloom.data.remote.FavoriteSync
import com.bloom.data.repository.AuthRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import javax.inject.Provider

/** 로그인 토큰 교환(A01)과 즐겨찾기 서버 동기화: 토큰 재사용 · 재교환, 오프라인 저장 후 연결되면 전송, 로그인 직후 복원 */
class LoginFavoriteSyncTest {

    private class Auth : AuthRepository {
        override val currentUser = MutableStateFlow<UserAccount?>(UserAccount("u1", "test@example.com", null))
        override suspend fun signInWithGoogle(activityContext: Context) = Result.success(currentUser.value!!)
        override suspend fun signOut() { currentUser.value = null }
        /** 실제 Firebase 처럼 요청한 계정이 로그인 중일 때만 그 계정 토큰 */
        override suspend fun idToken(uid: String, forceRefresh: Boolean): String? =
            currentUser.value?.takeIf { it.uid == uid }?.let { "firebase-$uid" }
    }

    /** 서버 흉내: 교환, 즐겨찾기 저장 · 목록. [offline] 이면 저장이 IOException */
    private class Server : BloomApi {
        var exchanges = 0
        var offline = false
        /** 이 placeId 저장만 실패 */
        var failPlaceId: String? = null
        var listFails = false
        /** 저장 요청 중에 실행(그 사이 사용자 행동 흉내) */
        var duringSave: suspend () -> Unit = {}
        var rejectExchange = false
        val saved = mutableListOf<FavoriteSaveDto>()
        /** 저장 요청마다 붙은 계정(이 계정 토큰이 붙음) */
        val savedAccounts = mutableListOf<String>()
        val exchangeBearers = mutableListOf<String>()
        val stored = mutableListOf<FavoriteDto>()

        private fun <T> ok(data: T) = ApiResponse(success = true, data = data)
        override suspend fun exchangeGoogleToken(firebaseBearer: String): ApiResponse<TokenExchangeDto> {
            exchanges++
            exchangeBearers += firebaseBearer
            if (rejectExchange) throw HttpException(Response.error<Any>(401, "{}".toResponseBody()))
            return ok(TokenExchangeDto("bloom-$exchanges", expiresIn = 900))
        }
        override suspend fun favorites(account: AccountTag): ApiResponse<FavoriteListDto> {
            if (listFails) throw IOException("offline")
            return ok(FavoriteListDto(stored.toList()))
        }
        override suspend fun saveFavorite(body: FavoriteSaveDto, account: AccountTag): ApiResponse<SavedFavoriteDto> {
            if (offline || body.placeId == failPlaceId) throw IOException("offline")
            duringSave()
            saved += body
            savedAccounts += account.uid
            val dto = FavoriteDto("s-${saved.size}", body.placeId, body.alias, body.lookupType, body.searchKeyword, body.category, body.center)
            stored += dto
            return ok(SavedFavoriteDto(dto))
        }
        override suspend fun searchPlaces(query: String, latitude: Double?, longitude: Double?): ApiResponse<PlaceListDto> = error("사용 안 함")
        override suspend fun placeDetail(placeId: String, query: String, latitude: Double?, longitude: Double?): ApiResponse<PlaceDetailDto> = error("사용 안 함")
        override suspend fun nearbyPlaces(body: NearbyRequestDto): ApiResponse<PlaceListDto> = error("사용 안 함")
    }

    /** Room 대신 메모리에 저장하는 DAO(쿼리 조건은 실제 DAO 와 같게) */
    private class MemoryDao : FavoriteDao {
        val rows = MutableStateFlow<List<FavoriteEntity>>(emptyList())
        override fun observe(accountUid: String): Flow<List<FavoriteEntity>> =
            rows.map { list -> list.filter { it.accountUid == accountUid }.sortedByDescending { it.updatedAtMillis } }
        override suspend fun upsert(entity: FavoriteEntity) { rows.value = rows.value.filterNot { it.id == entity.id } + entity }
        override suspend fun find(accountUid: String, placeId: String) = rows.value.firstOrNull { it.accountUid == accountUid && it.placeId == placeId }
        override suspend fun get(accountUid: String, id: String) = rows.value.firstOrNull { it.accountUid == accountUid && it.id == id }
        override suspend fun count(accountUid: String) = rows.value.count { it.accountUid == accountUid }
        override suspend fun unsent(accountUid: String) = rows.value.filter { it.accountUid == accountUid && it.serverId == null }
        override suspend fun delete(accountUid: String, id: String): Int {
            val before = rows.value.size
            rows.value = rows.value.filterNot { it.accountUid == accountUid && it.id == id }
            return before - rows.value.size
        }
        override suspend fun clearAccount(accountUid: String) { rows.value = rows.value.filterNot { it.accountUid == accountUid } }
        override suspend fun markSent(accountUid: String, id: String, placeId: String, serverId: String): Int {
            val row = rows.value.firstOrNull { it.accountUid == accountUid && it.id == id && it.placeId == placeId } ?: return 0
            rows.value = rows.value.map { if (it === row) it.copy(serverId = serverId) else it }
            return 1
        }
    }

    private val cafe = Place("k-1", "동네 카페", "", LatLng(37.56, 126.97))
    private val nearby = PlaceSearchCondition(category = PlaceCategory.CAFE, center = LatLng(37.5662952, 126.9779451))

    @Test
    fun `Bloom 토큰은 만료 전까지 재사용하고 만료가 가깝거나 계정이 바뀌면 다시 교환한다`() = runTest {
        var clock = 0L
        val auth = Auth()
        val server = Server()
        val session = BloomSession(auth, Provider { server }) { clock }

        assertEquals("bloom-1", session.token("u1", forceRefresh = false))
        clock = 800_000
        assertEquals("bloom-1", session.token("u1", forceRefresh = false))
        // 900초 유효 - 30초 여유를 넘김
        clock = 880_000
        assertEquals("bloom-2", session.token("u1", forceRefresh = false))

        auth.currentUser.value = UserAccount("u2", "other@example.com", null)
        // 로그인 계정이 아닌 계정의 토큰은 교환하지 않고 없음
        assertNull(session.token("u1", forceRefresh = false))
        assertEquals(2, server.exchanges)
        assertEquals("bloom-3", session.token("u2", forceRefresh = false))
        assertEquals("bloom-4", session.token("u2", forceRefresh = true))
    }

    @Test
    fun `로그인 전이거나 서버가 교환을 거절하면 토큰 없음이다`() = runTest {
        val auth = Auth()
        val server = Server().apply { rejectExchange = true }
        val session = BloomSession(auth, Provider { server }) { 0L }
        assertNull(session.token("u1", forceRefresh = false))

        auth.signOut()
        assertNull(session.token("u1", forceRefresh = false))
    }

    @Test
    fun `오프라인에서 저장하면 동기화 대기로 남고 연결된 뒤 동기화하면 서버에 보낸다`() = runTest {
        val server = Server().apply { offline = true }
        val dao = MemoryDao()
        val repo = RoomFavoriteRepository(Auth(), dao, FavoriteSync(server))

        repo.add(cafe, "카페", nearby)
        assertEquals(SyncState.PENDING, repo.observeFavorites().first().single().syncState)

        server.offline = false
        repo.sync()

        assertEquals(SyncState.SYNCED, repo.observeFavorites().first().single().syncState)
        val body = server.saved.single()
        assertEquals("NEARBY", body.lookupType)
        assertEquals("CAFE", body.category)
        // 저장 시 반올림한 중심(약 100m)을 보냄
        assertEquals(LocationDto(37.566, 126.978), body.center)
        assertNull(body.searchKeyword)
    }

    @Test
    fun `로그인 직후 이 기기에 즐겨찾기가 없으면 서버 목록으로 복원한다`() = runTest {
        val server = Server().apply { stored += FavoriteDto("s-9", "k-9", "학교", "SEARCH", searchKeyword = "홍익대학교") }
        val dao = MemoryDao()
        val repo = RoomFavoriteRepository(Auth(), dao, FavoriteSync(server))

        repo.syncAfterSignIn()

        val restored = repo.observeFavorites().first().single()
        assertEquals("학교", restored.alias)
        assertEquals("홍익대학교", restored.searchKeyword)
        assertEquals(SyncState.SYNCED, restored.syncState)
        assertEquals(0, server.saved.size)
    }

    @Test
    fun `서버를 쓰지 않는 설정이면 기기에만 저장하고 동기화 대기로 표시하지 않는다`() = runTest {
        val repo = RoomFavoriteRepository(Auth(), MemoryDao(), FavoriteSync(null))
        repo.add(cafe, "카페", PlaceSearchCondition(query = "카페"))
        assertEquals(SyncState.SYNCED, repo.observeFavorites().first().single().syncState)
    }

    @Test
    fun `한 항목 전송이 실패해도 나머지 대기 항목은 계속 보낸다`() = runTest {
        val server = Server().apply { offline = true }
        val repo = RoomFavoriteRepository(Auth(), MemoryDao(), FavoriteSync(server))
        repo.add(cafe, "카페", nearby)
        repo.add(Place("k-2", "편의점", "", LatLng(37.56, 126.97)), "편의점", PlaceSearchCondition(query = "편의점"))

        server.offline = false
        server.failPlaceId = "k-1"
        repo.sync()

        val states = repo.observeFavorites().first().associate { it.placeId to it.syncState }
        assertEquals(SyncState.PENDING, states["k-1"])
        assertEquals(SyncState.SYNCED, states["k-2"])
    }

    @Test
    fun `보내는 사이 지운 즐겨찾기는 되살아나지 않고 바꾼 별칭은 그대로다`() = runTest {
        val server = Server().apply { offline = true }
        val dao = MemoryDao()
        val repo = RoomFavoriteRepository(Auth(), dao, FavoriteSync(server))
        val kept = repo.add(cafe, "카페", nearby).getOrThrow()
        val removed = repo.add(Place("k-2", "편의점", "", LatLng(37.56, 126.97)), "편의점", PlaceSearchCondition(query = "편의점")).getOrThrow()

        server.offline = false
        server.duringSave = {
            repo.rename(kept.id, "새 이름")
            repo.delete(removed.id)
        }
        repo.sync()

        val list = repo.observeFavorites().first()
        assertEquals(listOf("새 이름"), list.map { it.alias })
    }

    @Test
    fun `로그인 직후 복원이 실패하면 다음 동기화 때 다시 복원한다`() = runTest {
        val server = Server().apply {
            stored += FavoriteDto("s-9", "k-9", "학교", "SEARCH", searchKeyword = "홍익대학교")
            listFails = true
        }
        val repo = RoomFavoriteRepository(Auth(), MemoryDao(), FavoriteSync(server))
        repo.syncAfterSignIn()
        assertEquals(0, repo.observeFavorites().first().size)

        server.listFails = false
        repo.sync()
        assertEquals(listOf("학교"), repo.observeFavorites().first().map { it.alias })
    }

    @Test
    fun `토큰을 받는 사이 계정이 A에서 B로 갔다 A로 돌아와도 A 칸에는 A 토큰만 들어간다`() = runTest {
        val auth = object : AuthRepository {
            override val currentUser = MutableStateFlow<UserAccount?>(UserAccount("u1", "a@example.com", null))
            override suspend fun signInWithGoogle(activityContext: Context) = Result.success(currentUser.value!!)
            override suspend fun signOut() = Unit
            /** 받는 사이 A → B → A. 실제 Firebase 처럼 요청한 계정(같은 사용자 객체)이 발급한 토큰 */
            override suspend fun idToken(uid: String, forceRefresh: Boolean): String {
                currentUser.value = UserAccount("u2", "b@example.com", null)
                currentUser.value = UserAccount("u1", "a@example.com", null)
                return "firebase-$uid"
            }
        }
        val server = Server()
        val session = BloomSession(auth, Provider { server }) { 0L }

        assertEquals("bloom-1", session.token("u1", forceRefresh = false))
        assertEquals(listOf("Bearer firebase-u1"), server.exchangeBearers)
    }

    @Test
    fun `전송 직전에 계정이 바뀌어도 즐겨찾기는 항목 주인 계정 토큰으로만 보낸다`() = runTest {
        val auth = Auth()
        val server = Server().apply { offline = true }
        val repo = RoomFavoriteRepository(auth, MemoryDao(), FavoriteSync(server))
        repo.add(cafe, "카페", nearby)

        server.offline = false
        // 계정 확인을 지난 뒤 요청이 나가는 사이 다른 계정으로 로그인
        server.duringSave = { auth.currentUser.value = UserAccount("u2", "b@example.com", null) }
        repo.sync()

        // 요청은 u1 항목으로 표시되고, u2 가 로그인한 지금은 u1 토큰이 없어(토큰 없이 → 401) u2 계정에 저장되지 않음
        assertEquals(listOf("u1"), server.savedAccounts)
        assertNull(BloomSession(auth, Provider { server }) { 0L }.token("u1", forceRefresh = false))
    }

    @Test
    fun `저장 즉시 보내는 중에 계정이 바뀌어도 항목 주인 계정으로만 보내고 서버 ID 를 기록하지 않는다`() = runTest {
        val auth = Auth()
        val dao = MemoryDao()
        val server = Server().apply { duringSave = { auth.currentUser.value = UserAccount("u2", "b@example.com", null) } }
        val repo = RoomFavoriteRepository(auth, dao, FavoriteSync(server))

        repo.add(cafe, "카페", nearby)

        assertEquals(listOf("u1"), server.savedAccounts)
        // 응답을 받은 때 로그인 계정이 달라 동기화 대기로 남음(u1 로 다시 로그인하면 다시 보냄)
        assertNull(dao.rows.value.single().serverId)
    }
}
