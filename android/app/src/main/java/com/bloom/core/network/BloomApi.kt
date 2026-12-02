package com.bloom.core.network

import com.bloom.core.network.dto.ApiResponse
import com.bloom.core.network.dto.FavoriteListDto
import com.bloom.core.network.dto.FavoriteSaveDto
import com.bloom.core.network.dto.NearbyRequestDto
import com.bloom.core.network.dto.PlaceDetailDto
import com.bloom.core.network.dto.PlaceListDto
import com.bloom.core.network.dto.SavedFavoriteDto
import com.bloom.core.network.dto.TokenExchangeDto
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Tag

/**
 * Bloom 서버(NestJS) API.
 *
 * 엔드포인트는 백엔드와 API 명세를 확정한 뒤 추가한다. 그 전까지 화면은 data/fake 의 Fake 저장소로 개발한다.
 * 요청·응답 DTO 는 이 패키지(core/network/dto)에 두고, data 계층에서 core/model 로 변환한다.
 *
 * 예:
 * ```
 * @GET("v1/places/search")
 * suspend fun searchPlaces(@Query("query") query: String): PlaceSearchResponse
 * ```
 */
interface BloomApi {

    /**
     * P01 장소 검색 · 자동완성(최대 10개). 경로는 서버 공통 접두어 gmp/v1 부터, baseUrl 은 호스트까지.
     * latitude, longitude 는 둘 다 보내거나 둘 다 생략. 명세에 없는 쿼리는 서버가 400 으로 거절해 이 세 가지만 보냄.
     * 값이 null 인 @Query 는 Retrofit 이 요청에서 뺌
     */
    @GET("gmp/v1/places/search")
    suspend fun searchPlaces(
        @Query("query") query: String,
        @Query("latitude") latitude: Double?,
        @Query("longitude") longitude: Double?,
    ): ApiResponse<PlaceListDto>

    /**
     * P02 장소 상세. 서버가 [query](원래 검색어)로 카카오를 다시 검색해 [placeId] 와 같은 장소를 찾아 줌.
     * 없으면 404(PLACE_NOT_FOUND). 중심 좌표는 처음 검색과 같을 때만 보냄(같은 순서의 결과에서 찾도록)
     */
    @GET("gmp/v1/places/{placeId}")
    suspend fun placeDetail(
        @Path("placeId") placeId: String,
        @Query("query") query: String,
        @Query("latitude") latitude: Double?,
        @Query("longitude") longitude: Double?,
    ): ApiResponse<PlaceDetailDto>

    /** P03 주변 장소. 서버가 반경 500m, 거리순, 최대 10개로 조회. 본문에 명세 밖 필드가 있으면 서버가 400 */
    @POST("gmp/v1/places/nearby")
    suspend fun nearbyPlaces(@Body body: NearbyRequestDto): ApiResponse<PlaceListDto>

    /** A01 로그인 토큰 교환. Firebase ID 토큰을 직접 넣어 보냄(회원 API 가 아니라 인터셉터가 Bloom 토큰을 붙이지 않음) */
    @POST("gmp/v1/auth/google")
    suspend fun exchangeGoogleToken(@Header("Authorization") firebaseBearer: String): ApiResponse<TokenExchangeDto>

    /**
     * F02 내 즐겨찾기 목록(회원 API, Bloom 토큰 필요).
     * @Tag: 서버로 보내지 않고 요청에만 붙는 값. AuthInterceptor 가 이 계정의 토큰을 붙임
     */
    @GET("gmp/v1/me/favorites")
    suspend fun favorites(@Tag account: AccountTag): ApiResponse<FavoriteListDto>

    /** F01 즐겨찾기 저장. 같은 계정에 이미 있는 장소면 서버가 기존 항목을 돌려줌. [account] 는 저장할 항목의 주인 계정 */
    @POST("gmp/v1/me/favorites")
    suspend fun saveFavorite(@Body body: FavoriteSaveDto, @Tag account: AccountTag): ApiResponse<SavedFavoriteDto>
}
