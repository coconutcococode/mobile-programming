package com.bloom

import com.bloom.core.model.AppError
import com.bloom.core.model.LatLng
import com.bloom.core.model.PlaceCategory
import com.bloom.core.network.BloomApi
import com.bloom.core.network.NetworkModule
import com.bloom.core.network.dto.ApiResponse
import com.bloom.core.network.dto.NearbyRequestDto
import com.bloom.core.network.dto.PlaceListDto
import com.bloom.core.network.toAppError
import com.bloom.data.fake.FakePlaceRepository
import com.bloom.data.fake.SamplePlaces
import com.bloom.data.remote.RemotePlaceRepository
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 서버 장소 저장소: 검색 · 주변 요청 값, 응답 변환, 결과에서 장소 다시 찾기, 실패 전달 */
class RemotePlaceRepositoryTest {

    private val json = NetworkModule.provideJson()

    /** 받은 요청을 기록하고 [body] JSON 을 서버 응답처럼 돌려주는 API */
    private class RecordingApi(private val json: Json, var body: String) : BloomApi {
        val requests = mutableListOf<Triple<String, Double?, Double?>>()
        val nearbyBodies = mutableListOf<NearbyRequestDto>()
        override suspend fun searchPlaces(query: String, latitude: Double?, longitude: Double?): ApiResponse<PlaceListDto> {
            requests += Triple(query, latitude, longitude)
            return json.decodeFromString(body)
        }
        override suspend fun nearbyPlaces(body: NearbyRequestDto): ApiResponse<PlaceListDto> {
            nearbyBodies += body
            return json.decodeFromString(this.body)
        }
    }

    private val nearbyCafe = """
        {"success":true,"data":{"items":[
          {"source":"KAKAO","placeId":"5001","name":"동네 카페","location":{"latitude":37.5665,"longitude":126.978},
           "category":"CAFE","distanceMeters":261,"walkMinutes":4}
        ],"source":"KAKAO","status":"OK","effectiveSort":"DISTANCE","sortReason":"REQUESTED"},
         "meta":{"requestId":"n1","timestamp":"2026-12-01T10:00:00.000Z"}}
    """.trimIndent()

    private val seoulStation = """
        {"success":true,"data":{"items":[
          {"source":"KAKAO","placeId":"8121","name":"서울역","address":"서울 용산구 한강대로 405",
           "location":{"latitude":37.5547,"longitude":126.9707},"distanceMeters":300,
           "placeUrl":"https://place.map.kakao.com/8121"}
        ]},"meta":{"requestId":"r1","timestamp":"2026-12-01T10:00:00.000Z"}}
    """.trimIndent()

    @Test
    fun `검색어 앞뒤 공백을 빼고 검색 중심 좌표와 함께 보내고 장소 모델로 바꾼다`() = runTest {
        val api = RecordingApi(json, seoulStation)
        val repo = RemotePlaceRepository(api, FakePlaceRepository())

        val places = repo.search("  서울역 ", LatLng(37.55, 126.97)).getOrThrow()

        assertEquals(listOf(Triple("서울역", 37.55, 126.97)), api.requests)
        assertEquals("8121", places.single().id)
        assertEquals("서울 용산구 한강대로 405", places.single().address)
        assertEquals(300, places.single().distanceMeters)
    }

    @Test
    fun `검색 중심이 없으면 좌표 없이 보낸다`() = runTest {
        val api = RecordingApi(json, seoulStation)
        RemotePlaceRepository(api, FakePlaceRepository()).search("서울역", null)
        assertEquals(Triple("서울역", null, null), api.requests.single())
    }

    @Test
    fun `검색 결과에서 고른 장소는 장소 ID 로 다시 찾고 예시 장소는 가짜 데이터에서 찾는다`() = runTest {
        val repo = RemotePlaceRepository(RecordingApi(json, seoulStation), FakePlaceRepository())
        repo.search("서울역", null)

        assertEquals("서울역", repo.getPlace("8121").getOrThrow().name)
        assertEquals(SamplePlaces.HongdaeStreet, repo.getPlace(SamplePlaces.HongdaeStreet.id).getOrThrow())
    }

    @Test
    fun `새 검색을 하면 이전 검색 결과의 장소는 남기지 않는다`() = runTest {
        val api = RecordingApi(json, seoulStation)
        val repo = RemotePlaceRepository(api, FakePlaceRepository())
        repo.search("서울역", null)

        api.body = """{"success":true,"data":{"items":[]},"meta":{"requestId":"r2","timestamp":"2026-12-01T10:00:01.000Z"}}"""
        repo.search("없는 곳", null)

        assertTrue(repo.getPlace("8121").isFailure)
    }

    @Test
    fun `서버가 실패로 답하면 실패를 그대로 전달한다`() = runTest {
        val api = RecordingApi(json, """{"success":false,"error":{"code":"SERVICE_UNAVAILABLE","message":"x","fieldErrors":[]},"meta":{"requestId":"r3","timestamp":"t"}}""")
        val result = RemotePlaceRepository(api, FakePlaceRepository()).search("서울역", null)

        assertTrue(result.isFailure)
        assertEquals(AppError.Server(null), result.exceptionOrNull()!!.toAppError())
        assertNull(result.getOrNull())
    }

    @Test
    fun `주변 장소는 중심 좌표, 카테고리, 거리순을 본문에 담아 보내고 거리와 도보 시간을 받는다`() = runTest {
        val api = RecordingApi(json, nearbyCafe)
        val places = RemotePlaceRepository(api, FakePlaceRepository())
            .nearby(LatLng(37.5662952, 126.9779451), PlaceCategory.CAFE).getOrThrow()

        // 기본값이 있는 필드는 JSON 에서 빠지므로 sort 가 실제로 담기는지 확인(서버는 sort 가 없으면 400)
        assertEquals(
            """{"center":{"latitude":37.5662952,"longitude":126.9779451},"category":"CAFE","sort":"DISTANCE"}""",
            json.encodeToString(NearbyRequestDto.serializer(), api.nearbyBodies.single()),
        )
        assertEquals(PlaceCategory.CAFE, places.single().category)
        assertEquals(261, places.single().distanceMeters)
        assertEquals(4, places.single().walkMinutes)
    }

    @Test
    fun `검색을 새로 해도 주변 결과에서 고른 장소는 계속 찾는다`() = runTest {
        val api = RecordingApi(json, nearbyCafe)
        val repo = RemotePlaceRepository(api, FakePlaceRepository())
        repo.nearby(LatLng(37.56, 126.97), PlaceCategory.CAFE)

        api.body = seoulStation
        repo.search("서울역", null)

        assertEquals("동네 카페", repo.getPlace("5001").getOrThrow().name)
        assertEquals("서울역", repo.getPlace("8121").getOrThrow().name)
    }
}
