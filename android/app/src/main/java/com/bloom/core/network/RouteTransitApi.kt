package com.bloom.core.network

import com.bloom.core.network.dto.ApiResponse
import com.bloom.core.network.dto.ArrivalDto
import com.bloom.core.network.dto.ArrivalTargetDto
import com.bloom.core.network.dto.RouteSearchDto
import com.bloom.core.network.dto.RouteSearchRequestDto
import com.bloom.core.network.dto.TimetableListDto
import com.bloom.core.network.dto.TimetableRequestDto
import retrofit2.http.Body
import retrofit2.http.POST

/**
 * 길찾기 · 대중교통 서버 API(공개 API, 로그인 불필요). 장소 API([BloomApi])와 같은 서버, 같은 공통 응답 형식.
 * 인터페이스를 나눈 이유: 장소 저장소 테스트의 가짜 API 가 이 함수들까지 구현하지 않아도 되게
 */
interface RouteTransitApi {

    /** N01 경로 후보 조회 · 재탐색. 직선 700m 이하면 도보 경로 1개, 멀면 대중교통 후보 최대 5개 */
    @POST("gmp/v1/routes/search")
    suspend fun searchRoutes(@Body body: RouteSearchRequestDto): ApiResponse<RouteSearchDto>

    /** T01 실시간 도착. 버스는 서버가 30초 동안 같은 결과를 돌려줌 */
    @POST("gmp/v1/transit/arrivals")
    suspend fun arrivals(@Body body: ArrivalTargetDto): ApiResponse<ArrivalDto>

    /** T02 지하철 시간표. 운행일 하나에 대상 1~5개 */
    @POST("gmp/v1/transit/subway/timetables")
    suspend fun subwayTimetables(@Body body: TimetableRequestDto): ApiResponse<TimetableListDto>
}
