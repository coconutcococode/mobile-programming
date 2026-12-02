package com.bloom.data.local

import com.bloom.core.database.FavoriteDao
import com.bloom.core.database.FavoriteEntity
import com.bloom.core.model.Favorite
import com.bloom.core.model.FavoriteLimits
import com.bloom.core.model.LatLng
import com.bloom.core.model.Place
import com.bloom.core.model.PlaceCategory
import com.bloom.core.model.PlaceSearchCondition
import com.bloom.core.model.SyncState
import com.bloom.data.remote.FavoriteSync
import com.bloom.data.repository.AuthRepository
import com.bloom.data.repository.FavoriteRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 즐겨찾기의 기기 DB(Room) 저장. 로그인 계정별로 나눠 저장하고, 앱을 다시 켜도 남음(FR-05, 오프라인 열람 NFR-05).
 * 저장 값은 장소 ID, 사용자가 쓴 별칭, 재검색 조건(검색어 또는 카테고리 + 약 100m 반올림 중심)뿐(NFR-11)
 */
@Singleton
class RoomFavoriteRepository @Inject constructor(
    private val authRepository: AuthRepository,
    private val dao: FavoriteDao,
    private val server: FavoriteSync,
) : FavoriteRepository {

    /** Mutex: 화면 여러 곳에서 동시에 동기화해도 같은 항목을 두 번 보내지 않게 */
    private val syncMutex = Mutex()

    /** 로그인 직후 서버 목록 복원을 아직 못 끝낸 계정(메모리만). 앱을 다시 켜면 다음 로그인 때 다시 시도 */
    @Volatile
    private var restorePendingUid: String? = null

    /** flatMapLatest: 로그인 계정이 바뀌면 이전 계정 목록 구독을 끊고 새 계정 목록으로 바꿈. 비로그인이면 빈 목록 */
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeFavorites(): Flow<List<Favorite>> = authRepository.currentUser.flatMapLatest { user ->
        if (user == null) flowOf(emptyList()) else dao.observe(user.uid).map { list -> list.map { it.toFavorite(pendingOf(it)) } }
    }

    override suspend fun add(place: Place, alias: String, condition: PlaceSearchCondition): Result<Favorite> = call {
        val uid = signedInUid()
        // 같은 장소를 다시 저장하면 새로 만들지 않고 기존 항목(서버 즐겨찾기 저장과 같은 규칙)
        dao.find(uid, place.id)?.let { return@call it.toFavorite(pendingOf(it)) }
        check(dao.count(uid) < FavoriteLimits.MAX_COUNT) { "즐겨찾기는 ${FavoriteLimits.MAX_COUNT}개까지 저장할 수 있어요" }
        val stored = condition.forStorage()
        val entity = FavoriteEntity(
            id = UUID.randomUUID().toString(),
            accountUid = uid,
            placeId = place.id,
            alias = alias,
            searchKeyword = stored.query.orEmpty(),
            category = stored.category?.name,
            centerLatitude = stored.center?.latitude,
            centerLongitude = stored.center?.longitude,
            updatedAtMillis = System.currentTimeMillis(),
        )
        dao.upsert(entity)
        // 먼저 기기에 저장한 뒤 서버에 보냄. 실패(오프라인 등)하면 동기화 대기로 남고 다음 동기화 때 보냄
        val sent = pushOrNull(entity) ?: entity
        sent.toFavorite(pendingOf(sent))
    }

    override suspend fun sync(): Result<Unit> = call {
        if (!server.enabled) return@call
        val uid = currentUid() ?: return@call
        if (restorePendingUid == uid) restore(uid)
        syncMutex.withLock { upload(uid) }
    }

    override suspend fun syncAfterSignIn(): Result<Unit> = call {
        if (!server.enabled) return@call
        val uid = currentUid() ?: return@call
        // 복원이 끝날 때까지 표시해 두고, 실패(오프라인 등)하면 다음 동기화(다시 연결, 화면 열기) 때 다시 시도
        restorePendingUid = uid
        restore(uid)
        syncMutex.withLock { upload(uid) }
    }

    /**
     * 서버 목록을 먼저 받은 뒤 기기 목록이 비어 있을 때만 한 번에 채움.
     * shortcut: 서버에 별칭 수정 · 삭제 API 가 없어 로그인 직후 빈 기기만 복원(지운 항목이 되살아나지 않게), API 가 생기면 서버 목록과 맞추기
     */
    private suspend fun restore(uid: String) = syncMutex.withLock {
        val items = server.list(uid)
        if (currentUid() != uid) return@withLock
        dao.restoreIfEmpty(
            uid,
            items.map { dto ->
                FavoriteEntity(
                    id = UUID.randomUUID().toString(),
                    accountUid = uid,
                    placeId = dto.placeId,
                    alias = dto.alias,
                    searchKeyword = dto.searchKeyword.orEmpty(),
                    category = dto.category,
                    centerLatitude = dto.center?.latitude,
                    centerLongitude = dto.center?.longitude,
                    updatedAtMillis = System.currentTimeMillis(),
                    serverId = dto.id,
                )
            },
        )
        restorePendingUid = null
    }

    /** 동기화 대기 항목을 하나씩 보냄. 한 항목이 실패해도 나머지는 계속 보내고, 실패한 항목은 대기로 남김 */
    private suspend fun upload(uid: String) {
        var firstFailure: Exception? = null
        for (entity in dao.unsent(uid).filter { canSave(it) }) {
            // 보내는 중에 계정이 바뀌면 멈춤(요청은 항목 주인 계정 토큰으로만 나가서 다른 계정에 저장되지는 않음)
            if (currentUid() != uid) return
            try {
                send(uid, entity)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                firstFailure = firstFailure ?: e
            }
        }
        firstFailure?.let { throw it }
    }

    /** 서버에 보내고, 같은 계정이 로그인 중이며 그 항목이 그대로일 때만 서버 ID 를 기록(기록했으면 true) */
    private suspend fun send(uid: String, entity: FavoriteEntity): Boolean {
        val saved = server.save(uid, entity.placeId, entity.alias, entity.searchKeyword, entity.category, entity.centerLatitude, entity.centerLongitude)
        if (currentUid() != uid) return false
        return dao.markSent(uid, entity.id, entity.placeId, saved.id) > 0
    }

    /** 새로 저장한 항목을 바로 보냄. 서버를 안 쓰거나 실패하면 null(동기화 대기로 남음) */
    private suspend fun pushOrNull(entity: FavoriteEntity): FavoriteEntity? {
        if (!server.enabled || !canSave(entity)) return null
        return try {
            if (send(entity.accountUid, entity)) dao.get(entity.accountUid, entity.id) else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private fun currentUid(): String? = authRepository.currentUser.value?.uid

    private fun canSave(entity: FavoriteEntity) =
        server.canSave(entity.searchKeyword, entity.category, entity.centerLatitude, entity.centerLongitude)

    /** 서버를 쓰는 설정에서 서버에 보낼 수 있는데 아직 못 보낸 항목만 동기화 대기 */
    private fun pendingOf(entity: FavoriteEntity) = server.enabled && entity.serverId == null && canSave(entity)

    override suspend fun rename(favoriteId: String, alias: String): Result<Unit> = update(favoriteId) { it.copy(alias = alias) }

    override suspend fun delete(favoriteId: String): Result<Unit> = call {
        if (dao.delete(signedInUid(), favoriteId) == 0) throw NoSuchElementException("즐겨찾기가 없음")
    }

    override suspend fun replacePlace(favoriteId: String, place: Place, condition: PlaceSearchCondition): Result<Unit> {
        val stored = condition.forStorage()
        return update(favoriteId) {
            it.copy(
                placeId = place.id,
                searchKeyword = stored.query.orEmpty(),
                category = stored.category?.name,
                centerLatitude = stored.center?.latitude,
                centerLongitude = stored.center?.longitude,
            )
        }
    }

    /** 지금 로그인한 계정의 항목만 바꿈. 계정을 바꾼 뒤 남은 '다시 시도'가 다른 계정 항목을 건드리지 않게 */
    private suspend fun update(favoriteId: String, change: (FavoriteEntity) -> FavoriteEntity): Result<Unit> = call {
        val entity = dao.get(signedInUid(), favoriteId) ?: throw NoSuchElementException("즐겨찾기가 없음")
        dao.upsert(change(entity).copy(updatedAtMillis = System.currentTimeMillis()))
    }

    private fun signedInUid(): String = authRepository.currentUser.value?.uid ?: throw IllegalStateException("로그인이 필요해요")

    /** DB 오류를 Result 로 감쌈. 취소(CancellationException)는 실패로 바꾸지 않고 그대로 전달 */
    private suspend fun <T> call(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
}

/** 주소는 저장하지 않아(카카오 응답 저장 금지) 빈 값. 목록 화면은 별칭과 검색어만 표시 */
internal fun FavoriteEntity.toFavorite(pending: Boolean = false): Favorite {
    val latitude = centerLatitude
    val longitude = centerLongitude
    return Favorite(
        id = id,
        placeId = placeId,
        alias = alias,
        searchKeyword = searchKeyword,
        address = "",
        category = PlaceCategory.entries.find { it.name == category },
        center = if (latitude != null && longitude != null) LatLng(latitude, longitude) else null,
        syncState = if (pending) SyncState.PENDING else SyncState.SYNCED,
    )
}
