package com.bloom.core.network.dto

import kotlinx.serialization.Serializable

/**
 * 서버 공통 응답 형식 `{ success, data, error, meta }`.
 * meta(requestId, timestamp)와 error 의 fieldErrors, details 는 화면에서 쓰지 않아 받지 않음(Json 의 ignoreUnknownKeys 로 무시).
 *
 * @Serializable: kotlinx.serialization 이 이 클래스와 JSON 사이의 변환 코드를 컴파일 때 만들어 주는 표시.
 * Retrofit 은 `suspend fun 이름(): ApiResponse<PlaceDto>`처럼 선언하면 data 안의 타입까지 알아서 해석.
 */
@Serializable
data class ApiResponse<T>(
    val success: Boolean,
    val data: T? = null,
    val error: ApiErrorBody? = null,
)

/** 서버 오류 내용. code 는 명세의 오류 코드(PLACE_NOT_FOUND, RATE_LIMITED 등) */
@Serializable
data class ApiErrorBody(
    val code: String,
    val message: String? = null,
)
