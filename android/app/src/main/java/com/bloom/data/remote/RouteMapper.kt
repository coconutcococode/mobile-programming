package com.bloom.data.remote

import com.bloom.core.model.ArrivalTarget
import com.bloom.core.model.LatLng
import com.bloom.core.model.Place
import com.bloom.core.model.RouteArrivalTarget
import com.bloom.core.model.RouteCandidate
import com.bloom.core.model.Segment
import com.bloom.core.model.SubwayTarget
import com.bloom.core.model.TransitDetail
import com.bloom.core.model.TransitMatchStatus
import com.bloom.core.model.TransitMode
import com.bloom.core.model.TransitStop
import com.bloom.core.network.dto.ArrivalTargetDto
import com.bloom.core.network.dto.LocationDto
import com.bloom.core.network.dto.RouteCandidateDto
import com.bloom.core.network.dto.RouteSegmentDto
import com.bloom.core.network.dto.TimetableTargetDto
import com.bloom.core.network.dto.TransitDetailDto
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** 서버 시각은 UTC(Z) 또는 +09:00 으로 옴. 화면 표시는 서울 시각 */
internal val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")

internal fun LocationDto.toLatLng() = LatLng(latitude, longitude)

internal fun LatLng.toDto() = LocationDto(latitude, longitude)

/** 서버 경로 후보 → 앱 모델. [id] 는 검색마다 새로 만든 값(서버 ID 는 r1, r2 처럼 검색마다 같아서 지난 검색의 후보와 섞이지 않게) */
internal fun RouteCandidateDto.toCandidate(id: String, destination: Place) = RouteCandidate(
    id = id,
    destination = destination,
    totalMinutes = totalMinutes,
    arrivalTime = OffsetDateTime.parse(arrivalAt).atZoneSameInstant(SEOUL).toLocalTime().truncatedTo(ChronoUnit.MINUTES),
    transferCount = transferCount,
    walkMeters = walkMeters,
    segments = segments.map { it.toSegment() },
)

/** 모르는 수단은 도보로 처리(경로선과 이름은 그대로 보여 주고, 도착 조회만 하지 않음) */
internal fun RouteSegmentDto.toSegment() = Segment(
    mode = TransitMode.entries.find { it.name == mode } ?: TransitMode.WALK,
    durationMinutes = durationMinutes,
    label = label,
    startName = startName,
    endName = endName,
    stopCount = stopCount,
    distanceMeters = distanceMeters,
    path = path.map { it.toLatLng() },
    startLocation = startLocation?.toLatLng(),
    endLocation = endLocation?.toLatLng(),
    directionLabel = directionLabel?.takeIf { it.isNotBlank() },
    transit = transit?.toDetail(),
)

/**
 * 대조 결과. 모르는 상태값이나, MATCHED 인데 조회 대상이 빠졌거나 모양이 맞지 않으면 MATCH_FAILED 로 낮춤
 * (안내 화면은 도착 카드에 '도착 정보 미제공'을 보이고 안내는 계속).
 * 버스별 조회 대상([TransitDetailDto.arrivalTargets])이 하나라도 맞으면 그 버스들로 조회할 수 있으므로 MATCHED 로 봄
 */
internal fun TransitDetailDto.toDetail(): TransitDetail {
    val targets = arrivalTargets.mapNotNull { dto ->
        val label = dto.label.trim()
        dto.arrivalTarget.toTarget()?.takeIf { label.isNotEmpty() }?.let { RouteArrivalTarget(label, it) }
    }.distinctBy { it.target }
    val known = TransitMatchStatus.entries.find { it.name == matchStatus } ?: TransitMatchStatus.MATCH_FAILED
    val status = if (targets.isNotEmpty()) TransitMatchStatus.MATCHED else known
    val target = arrivalTarget?.toTarget()?.takeIf { status == TransitMatchStatus.MATCHED }
    return TransitDetail(
        matchStatus = if (status == TransitMatchStatus.MATCHED && target == null && targets.isEmpty()) {
            TransitMatchStatus.MATCH_FAILED
        } else {
            status
        },
        arrivalTarget = target,
        arrivalTargets = targets,
        timetableTarget = timetableTarget?.toTarget(),
        stops = stops?.map { TransitStop(it.name, it.location?.toLatLng()) },
    )
}

internal fun ArrivalTargetDto.toTarget(): ArrivalTarget? = when (mode) {
    "BUS" -> if (routeId != null && stopId != null && stopSequence != null) ArrivalTarget.Bus(routeId, stopId, stopSequence) else null
    "SUBWAY" -> if (lineId != null && stationId != null && patternId != null) {
        ArrivalTarget.Subway(SubwayTarget(lineId, stationId, patternId))
    } else {
        null
    }
    else -> null
}

/** 도착 조회 요청 본문. 지하철은 정차 순번을 보내지 않음(서버가 지하철 도착에서는 받지 않는 필드) */
internal fun ArrivalTarget.toDto() = when (this) {
    is ArrivalTarget.Bus -> ArrivalTargetDto(mode = "BUS", routeId = routeId, stopId = stopId, stopSequence = stopSequence)
    is ArrivalTarget.Subway -> ArrivalTargetDto(
        mode = "SUBWAY", lineId = target.lineId, stationId = target.stationId, patternId = target.patternId,
    )
}

internal fun TimetableTargetDto.toTarget() = SubwayTarget(lineId, stationId, patternId, stopSequence)

internal fun SubwayTarget.toDto() = TimetableTargetDto(lineId, stationId, patternId, stopSequence)
