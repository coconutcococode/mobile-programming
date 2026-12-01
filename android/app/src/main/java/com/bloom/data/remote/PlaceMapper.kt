package com.bloom.data.remote

import com.bloom.core.model.LatLng
import com.bloom.core.model.Place
import com.bloom.core.model.PlaceCategory
import com.bloom.core.model.PlaceSource
import com.bloom.core.network.dto.PlaceDto

/** 서버 장소 응답 → 앱 장소 모델. 모르는 카테고리 코드는 카테고리 없음, 모르는 제공처는 카카오로 처리 */
fun PlaceDto.toPlace(): Place = Place(
    id = placeId,
    name = name,
    address = address.orEmpty(),
    location = LatLng(location.latitude, location.longitude),
    category = PlaceCategory.entries.find { it.name == category },
    phone = phone,
    placeUrl = placeUrl,
    distanceMeters = distanceMeters,
    walkMinutes = walkMinutes,
    source = PlaceSource.entries.find { it.name == source } ?: PlaceSource.KAKAO,
)
