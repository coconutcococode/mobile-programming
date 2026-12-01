package com.bloom.core.network

import com.bloom.core.model.AppError
import com.bloom.core.model.PlaceNotFoundException
import com.bloom.core.network.dto.ApiResponse
import retrofit2.HttpException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException

/**
 * 서버가 HTTP 200 으로 답했지만 success 가 false 이거나 data 가 빈 경우.
 * 4xx, 5xx 응답은 Retrofit 이 먼저 HttpException 을 던지므로 여기로 오지 않음.
 */
class ApiException(val code: String?) : RuntimeException("서버 응답 실패: $code")

/** 공통 응답 형식에서 data 만 꺼냄. 실패 응답이면 [ApiException] */
fun <T> ApiResponse<T>.requireData(): T =
    if (success && data != null) data else throw ApiException(error?.code)

fun Throwable.toAppError(): AppError = when (this) {
    is UnknownHostException -> AppError.Offline
    // 응답 제한 시간 초과. 연결 단계(SocketTimeoutException)와 전체 호출 시간(callTimeout) 초과 모두 InterruptedIOException
    is InterruptedIOException -> AppError.Timeout
    is HttpException -> when (code()) {
        401, 403 -> AppError.Unauthorized
        404 -> AppError.NotFound
        // 서버가 외부 API(카카오, 서울시) 응답을 기다리다 끊은 경우(UPSTREAM_TIMEOUT)
        504 -> AppError.Timeout
        else -> AppError.Server(code())
    }
    is ApiException -> AppError.Server(null)
    is PlaceNotFoundException -> AppError.NotFound
    is IOException -> AppError.Offline
    else -> AppError.Unknown(this)
}
