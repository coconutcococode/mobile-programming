package com.bloom.data.remote

import com.bloom.core.model.LatLng
import com.bloom.core.model.Place
import com.bloom.core.model.RouteCandidate
import com.bloom.core.network.RouteTransitApi
import com.bloom.core.network.dto.RouteDestinationDto
import com.bloom.core.network.dto.RouteSearchRequestDto
import com.bloom.core.network.requireData
import com.bloom.data.repository.RouteRepository
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 서버 경로 저장소(N01). 마지막 검색 결과는 메모리에만 보관하고 안내 종료 시 지움(NFR-11).
 * 재탐색(FR-06)도 같은 요청을 현재 위치로 다시 보냄
 */
@Singleton
class RemoteRouteRepository @Inject constructor(
    private val api: RouteTransitApi,
) : RouteRepository {

    @Volatile
    private var lastCandidates: List<RouteCandidate> = emptyList()

    override suspend fun searchRoutes(origin: LatLng, destination: Place): Result<List<RouteCandidate>> = runApi {
        val request = RouteSearchRequestDto(
            origin = origin.toDto(),
            destination = RouteDestinationDto(destination.source.name, destination.id, destination.location.toDto()),
        )
        val search = UUID.randomUUID().toString()
        api.searchRoutes(request).requireData().candidates.map { it.toCandidate("$search-${it.id}", destination) }
    }.onSuccess { lastCandidates = it }

    override fun findCandidate(candidateId: String): RouteCandidate? =
        lastCandidates.firstOrNull { it.id == candidateId }

    override fun clearCandidates() {
        lastCandidates = emptyList()
    }
}
