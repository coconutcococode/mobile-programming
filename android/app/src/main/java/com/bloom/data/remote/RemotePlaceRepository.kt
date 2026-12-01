package com.bloom.data.remote

import com.bloom.core.model.LatLng
import com.bloom.core.model.Place
import com.bloom.core.model.PlaceCategory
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
 * 서버 장소 저장소. 검색(P01)과 주변(P03)은 서버, 장소 ID 로 다시 찾기는 마지막 검색 · 주변 결과에서.
 * shortcut: 결과에 없는 장소 ID(최근 목적지, 즐겨찾기, 홈 예시 핀)는 가짜 저장소에서 찾음,
 * #14(장소 ID + 재검색 조건)로 조회 함수가 바뀌면 상세 API(P02)로 교체
 */
@Singleton
class RemotePlaceRepository @Inject constructor(
    private val api: BloomApi,
    private val fake: FakePlaceRepository,
) : PlaceRepository {

    /**
     * 마지막 검색 결과와 주변 결과(메모리만, NFR-11). 결과를 고르면 경로 후보 화면이 장소 ID 로 다시 찾으므로 여기서 꺼냄.
     * 검색과 주변을 따로 두어 한쪽을 새로 불러도 다른 화면에 보이는 결과는 계속 찾을 수 있음. 새로 부를 때마다 통째로 바꿈
     */
    @Volatile
    private var lastSearch: Map<String, Place> = emptyMap()

    @Volatile
    private var lastNearby: Map<String, Place> = emptyMap()

    override suspend fun search(query: String, near: LatLng?): Result<List<Place>> =
        load { api.searchPlaces(query.trim(), near?.latitude, near?.longitude) }
            .onSuccess { places -> lastSearch = places.associateBy { it.id } }

    override suspend fun getPlace(placeId: String): Result<Place> =
        (lastSearch[placeId] ?: lastNearby[placeId])?.let { Result.success(it) } ?: fake.getPlace(placeId)

    override suspend fun nearby(center: LatLng, category: PlaceCategory): Result<List<Place>> =
        load { api.nearbyPlaces(NearbyRequestDto(LocationDto(center.latitude, center.longitude), category.name, sort = "DISTANCE")) }
            .onSuccess { places -> lastNearby = places.associateBy { it.id } }

    /** 서버 응답의 장소 목록을 앱 모델로. 취소(CancellationException)는 실패로 바꾸지 않고 그대로 전달 */
    private suspend fun load(call: suspend () -> ApiResponse<PlaceListDto>): Result<List<Place>> = try {
        Result.success(call().requireData().items.map { it.toPlace() })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
}
