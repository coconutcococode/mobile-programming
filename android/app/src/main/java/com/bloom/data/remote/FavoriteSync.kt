package com.bloom.data.remote

import com.bloom.core.network.AccountTag
import com.bloom.core.network.BloomApi
import com.bloom.core.network.dto.FavoriteDto
import com.bloom.core.network.dto.FavoriteSaveDto
import com.bloom.core.network.dto.LocationDto
import com.bloom.core.network.requireData

/**
 * 즐겨찾기 서버 저장(F01 저장, F02 목록). [api] 가 null 이면 서버를 쓰지 않는 설정(USE_SERVER_API 꺼짐)이라 기기에만 저장.
 * 서버에는 별칭 수정 · 삭제 API 가 아직 없어 저장과 목록만 다룸
 */
class FavoriteSync(private val api: BloomApi?) {

    val enabled: Boolean get() = api != null

    /** 검색어나 카테고리 + 중심 중 하나라도 있어야 서버에 저장 가능(홈 예시 핀처럼 조건이 없으면 기기에만) */
    fun canSave(searchKeyword: String, category: String?, centerLatitude: Double?, centerLongitude: Double?): Boolean =
        searchKeyword.isNotBlank() || (category != null && centerLatitude != null && centerLongitude != null)

    /** [accountUid] 계정(항목 주인)의 토큰으로만 보냄 */
    suspend fun save(
        accountUid: String,
        placeId: String,
        alias: String,
        searchKeyword: String,
        category: String?,
        centerLatitude: Double?,
        centerLongitude: Double?,
    ): FavoriteDto {
        val body = if (searchKeyword.isNotBlank()) {
            FavoriteSaveDto(placeId, alias, lookupType = "SEARCH", searchKeyword = searchKeyword)
        } else {
            FavoriteSaveDto(
                placeId, alias, lookupType = "NEARBY", category = category,
                center = LocationDto(requireNotNull(centerLatitude), requireNotNull(centerLongitude)),
            )
        }
        return requireNotNull(api).saveFavorite(body, AccountTag(accountUid)).requireData().favorite
    }

    suspend fun list(accountUid: String): List<FavoriteDto> = requireNotNull(api).favorites(AccountTag(accountUid)).requireData().items
}
