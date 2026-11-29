package com.bloom

import com.bloom.core.model.AppError
import com.bloom.core.model.LatLng
import com.bloom.core.model.PlaceCategory
import com.bloom.core.model.PlaceSource
import com.bloom.core.network.ApiException
import com.bloom.core.network.NetworkModule
import com.bloom.core.network.dto.ApiResponse
import com.bloom.core.network.dto.LocationDto
import com.bloom.core.network.dto.PlaceDto
import com.bloom.core.network.requireData
import com.bloom.core.network.toAppError
import com.bloom.data.remote.toPlace
import kotlinx.serialization.json.Json
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.InterruptedIOException
import java.net.SocketTimeoutException

/** 서버 공통 응답 형식 해석, 오류 변환, 장소 모델 변환 */
class ServerResponseTest {

    private val json: Json = NetworkModule.provideJson()

    private fun httpError(status: Int) =
        HttpException(Response.error<Any>(status, """{"success":false}""".toResponseBody()))

    @Test
    fun `성공 응답에서 data 를 꺼내고 meta 처럼 앱이 쓰지 않는 필드는 무시한다`() {
        val body = """
            {"success":true,
             "data":{"source":"KAKAO","placeId":"123","name":"홍대입구역","location":{"latitude":37.557,"longitude":126.924},
                     "category":"CAFE","distanceMeters":120,"walkMinutes":2,"recommendReason":"NEARBY"},
             "meta":{"requestId":"req-1","timestamp":"2026-11-30T10:00:00+09:00"}}
        """.trimIndent()

        val place = json.decodeFromString<ApiResponse<PlaceDto>>(body).requireData().toPlace()

        assertEquals("123", place.id)
        assertEquals(LatLng(37.557, 126.924), place.location)
        assertEquals(PlaceCategory.CAFE, place.category)
        assertEquals(PlaceSource.KAKAO, place.source)
        assertEquals("", place.address)
        assertEquals(120, place.distanceMeters)
    }

    @Test
    fun `공공 상가정보 장소는 제공처를 유지하고 모르는 카테고리 코드는 카테고리 없음이다`() {
        val dto = PlaceDto(
            source = "PUBLIC_MARKET", placeId = "m-1", name = "동네 카페",
            location = LocationDto(37.5, 127.0), category = "BAKERY",
        )
        val place = dto.toPlace()
        assertEquals(PlaceSource.PUBLIC_MARKET, place.source)
        assertNull(place.category)
    }

    @Test
    fun `success 가 false 이면 오류 코드를 담아 실패하고 서버 오류로 바꾼다`() {
        val body = """{"success":false,"error":{"code":"INVALID_REQUEST","message":"검색어가 비었습니다","fieldErrors":[]}}"""
        val response = json.decodeFromString<ApiResponse<PlaceDto>>(body)

        val e = assertThrows(ApiException::class.java) { response.requireData() }
        assertEquals("INVALID_REQUEST", e.code)
        assertEquals(AppError.Server(null), e.toAppError())
    }

    @Test
    fun `응답 시간 초과는 연결 단계든 전체 호출이든 시간 초과로 바꾼다`() {
        assertEquals(AppError.Timeout, SocketTimeoutException().toAppError())
        // OkHttp callTimeout 초과 시 던지는 예외
        assertEquals(AppError.Timeout, InterruptedIOException("timeout").toAppError())
        // 서버가 외부 API를 기다리다 끊음(UPSTREAM_TIMEOUT)
        assertEquals(AppError.Timeout, httpError(504).toAppError())
    }

    @Test
    fun `HTTP 상태 코드를 화면 오류 종류로 바꾼다`() {
        assertEquals(AppError.Unauthorized, httpError(401).toAppError())
        assertEquals(AppError.Unauthorized, httpError(403).toAppError())
        assertEquals(AppError.NotFound, httpError(404).toAppError())
        assertEquals(AppError.Server(429), httpError(429).toAppError())
        assertEquals(AppError.Server(502), httpError(502).toAppError())
        assertEquals(AppError.Server(503), httpError(503).toAppError())
    }
}
