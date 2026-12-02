package com.bloom.data.remote

import com.bloom.core.model.LatLng
import com.bloom.core.model.Place
import com.bloom.core.model.PlaceCategory
import com.bloom.core.model.PlaceNotFoundException
import com.bloom.core.model.PlaceSearchCondition
import com.bloom.core.network.BloomApi
import com.bloom.core.network.dto.ApiResponse
import com.bloom.core.network.dto.LocationDto
import com.bloom.core.network.dto.NearbyRequestDto
import com.bloom.core.network.dto.PlaceListDto
import com.bloom.core.network.requireData
import com.bloom.data.fake.FakePlaceRepository
import com.bloom.data.repository.PlaceRepository
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 서버 장소 저장소. 검색(P01), 주변(P03), 장소 다시 찾기(#14)는 서버, 조건 없는 홈 예시 핀만 가짜 데이터.
 * 장소 다시 찾기: 방금 보여 준 검색 · 주변 결과 → 검색어가 있으면 상세(P02) → 카테고리 + 중심이 있으면 같은 주변 조회에서 같은 ID
 */
@Singleton
class RemotePlaceRepository internal constructor(
    private val api: BloomApi,
    private val fake: FakePlaceRepository,
    private val now: () -> Long,
) : PlaceRepository {

    /** Hilt 가 쓰는 생성자. 단위 테스트는 시간을 직접 정하는 생성자를 씀 */
    @Inject constructor(api: BloomApi, fake: FakePlaceRepository) : this(api, fake, System::currentTimeMillis)

    /**
     * 마지막 검색 결과와 주변 결과(메모리만, NFR-11). 결과를 고르면 경로 후보 화면이 장소 ID 로 다시 찾으므로 여기서 꺼냄.
     * 검색과 주변을 따로 두어 한쪽을 새로 불러도 다른 화면에 보이는 결과는 계속 찾을 수 있음. 새로 부를 때마다 통째로 바꿈
     */
    @Volatile
    private var lastSearch: Shown = Shown()

    @Volatile
    private var lastNearby: Shown = Shown()

    /** 화면에 보여 준 결과와 받은 시각 */
    private class Shown(val places: Map<String, Place> = emptyMap(), val atMillis: Long = 0)

    /** 방금 보여 준 결과에서 고른 장소만 재사용(이 시간이 지나면 즐겨찾기 등은 서버에 다시 확인) */
    private fun Shown.recent(placeId: String): Place? =
        places[placeId]?.takeIf { now() - atMillis <= SHOWN_REUSE_MILLIS }

    override suspend fun search(query: String, near: LatLng?): Result<List<Place>> =
        load { api.searchPlaces(query.trim(), near?.latitude, near?.longitude) }
            .onSuccess { places -> lastSearch = Shown(places.associateBy { it.id }, now()) }

    override suspend fun findPlace(placeId: String, condition: PlaceSearchCondition): Result<Place> {
        // 방금(SHOWN_REUSE_MILLIS 안) 보여 준 검색 · 주변 결과에서 고른 장소는 서버에 다시 묻지 않음(결과를 고르고 경로 후보로 가는 흐름).
        // 그보다 오래됐거나 결과에 없던 장소(즐겨찾기, 최근 목적지)는 서버에 확인해야 장소 변경(S-07-4)을 알 수 있음
        (lastSearch.recent(placeId) ?: lastNearby.recent(placeId))?.let { return Result.success(it) }
        val query = condition.query
        val category = condition.category
        val center = condition.center
        return when {
            query != null -> call {
                api.placeDetail(placeId, query, center?.latitude, center?.longitude).requireData().place.toPlace()
            }
            // P02 는 검색어가 필수라 주변에서 고른 장소는 같은 주변 조회 결과에서 찾음. 화면의 주변 결과(lastNearby)는 바꾸지 않음
            category != null && center != null -> load { nearbyRequest(center, category) }
                .mapCatching { places -> places.firstOrNull { it.id == placeId } ?: throw PlaceNotFoundException() }
            // shortcut: 조건 없는 장소는 홈 예시 핀뿐이라 가짜 데이터에서 찾음, 홈 핀을 실제 데이터로 바꾸면 제거
            else -> fake.findPlace(placeId, condition)
        }
    }

    override suspend fun nearby(center: LatLng, category: PlaceCategory): Result<List<Place>> =
        load { nearbyRequest(center, category) }
            .onSuccess { places -> lastNearby = Shown(places.associateBy { it.id }, now()) }

    private suspend fun nearbyRequest(center: LatLng, category: PlaceCategory) =
        api.nearbyPlaces(NearbyRequestDto(LocationDto(center.latitude, center.longitude), category.name, sort = "DISTANCE"))

    /** 서버 응답의 장소 목록을 앱 모델로 */
    private suspend fun load(request: suspend () -> ApiResponse<PlaceListDto>): Result<List<Place>> =
        call { request().requireData().items.map { it.toPlace() } }

    /** 실패를 Result 로 감쌈. 취소(CancellationException)는 실패로 바꾸지 않고 그대로 전달 */
    private suspend fun <T> call(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
}

/** 검색 · 주변 결과를 다시 묻지 않고 쓰는 시간. 결과를 보고 고른 뒤 경로 후보 화면을 여는 데 충분한 1분 */
private const val SHOWN_REUSE_MILLIS = 60_000L
