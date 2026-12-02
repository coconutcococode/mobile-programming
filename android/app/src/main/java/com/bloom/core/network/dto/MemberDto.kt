package com.bloom.core.network.dto

import kotlinx.serialization.Serializable

/** A01 응답의 data. 앱은 액세스 토큰과 유효 시간(초)만 씀 */
@Serializable
data class TokenExchangeDto(
    val accessToken: String,
    val expiresIn: Long,
)

/**
 * F01 즐겨찾기 저장 요청 본문. 검색어로 저장하면 lookupType=SEARCH + searchKeyword, 주변에서 저장하면 NEARBY + category, center.
 * 값이 null 인 칸은 JSON 에서 빠짐(서버는 명세 밖 칸이 있으면 400). lookupType 은 기본값 없이 항상 보냄
 */
@Serializable
data class FavoriteSaveDto(
    val placeId: String,
    val alias: String,
    val lookupType: String,
    val searchKeyword: String? = null,
    val category: String? = null,
    val center: LocationDto? = null,
)

/** 서버 즐겨찾기 항목(F01 응답, F02 목록) */
@Serializable
data class FavoriteDto(
    val id: String,
    val placeId: String,
    val alias: String,
    val lookupType: String,
    val searchKeyword: String? = null,
    val category: String? = null,
    val center: LocationDto? = null,
)

@Serializable
data class SavedFavoriteDto(
    val favorite: FavoriteDto,
)

@Serializable
data class FavoriteListDto(
    val items: List<FavoriteDto>,
)
