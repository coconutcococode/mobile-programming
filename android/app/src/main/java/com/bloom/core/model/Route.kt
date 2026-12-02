package com.bloom.core.model

import java.time.LocalTime

enum class TransitMode { WALK, BUS, SUBWAY }

/**
 * 경로의 한 구간.
 * @param label 막대 안 글자 — 도보는 "도보", 버스는 노선 번호("7016"), 지하철은 호선("2호선")
 * @param path 이 구간의 경로선 좌표(카카오 응답의 구간 경로 좌표). 순서대로 이으면 구간의 선이 되고,
 *  앞 구간의 마지막 점과 다음 구간의 첫 점이 이어진다. 지도에서는 구간마다 [mode] 별 색으로 칠한다.
 *  경로 데이터라 안내 종료 시 함께 폐기한다(NFR-11). 경로선이 없으면 빈 목록.
 * @param startLocation 구간 시작점(버스·지하철은 승차 지점). 길안내의 승차 판단과 도착 조회 시작(500m)에 쓴다.
 * @param endLocation 구간 끝점(버스·지하철은 하차 지점). 하차 판단에 쓴다.
 *  두 값이 없으면 [path] 의 첫·끝 점을 대신 쓰고, 그것도 없으면 길안내가 그 구간을 위치로 넘기지 못하고
 *  '다음 단계' 버튼으로만 넘긴다(분석서 표 2-1).
 * @param directionLabel 승차 대기 단계의 "○○ 방면". 서버가 방면을 확보하지 못하면 null 이고, 그때는 [endName] 을 쓴다.
 * @param transit 버스·지하철 구간의 도착 조회 대상. 도보는 null.
 */
data class Segment(
    val mode: TransitMode,
    val durationMinutes: Int,
    val label: String,
    val startName: String,
    val endName: String,
    val stopCount: Int = 0,
    val distanceMeters: Int = 0,
    val path: List<LatLng> = emptyList(),
    val startLocation: LatLng? = null,
    val endLocation: LatLng? = null,
    val directionLabel: String? = null,
    val transit: TransitDetail? = null,
) {
    /** 승차 지점(도보는 출발 지점). 승하차 좌표가 없으면 경로선 첫 점 */
    val boardingPoint: LatLng? get() = startLocation ?: path.firstOrNull()

    /** 하차 지점(도보는 도착 지점). 승하차 좌표가 없으면 경로선 끝 점 */
    val alightingPoint: LatLng? get() = endLocation ?: path.lastOrNull()

    /**
     * 버스 여러 대가 묶인 구간("272 · 171 · 710")에서 고를 수 있는 버스 번호(구간 이름 순서).
     * 버스 하나인 구간이나 지하철 · 도보는 빈 목록
     */
    val routeChoices: List<String>
        get() = if (mode != TransitMode.BUS) {
            emptyList()
        } else {
            label.split('·').map { it.trim() }.filter { it.isNotEmpty() }.distinct().takeIf { it.size > 1 }.orEmpty()
        }

    /** "홍대입구 방면". 방면을 모르면 도착 정류장·역 이름으로 대신한다 */
    val directionText: String get() = (directionLabel ?: endName).let { if (it.endsWith("방면")) it else "$it 방면" }
}

/** 공공 대중교통 식별자 대조 결과. [MATCHED] 일 때만 실시간 도착 대상이 있다. */
enum class TransitMatchStatus { MATCHED, MATCH_FAILED, UNSUPPORTED_AREA }

/**
 * 지하철 도착·시간표 대상. 운행 방향·지선·행선·급행은 [patternId] 로 구분한다.
 * @param stopSequence 한 운행 패턴이 같은 역에 두 번 서는 경우(순환선 등)의 승차 순번. 시간표 조회에만 쓰고, 보통은 null
 */
data class SubwayTarget(val lineId: String, val stationId: String, val patternId: String, val stopSequence: Int? = null)

/** 실시간 도착 조회 대상. 같은 정류소를 지나는 순환 노선도 [Bus.stopSequence] 로 구분한다. */
sealed interface ArrivalTarget {
    data class Bus(val routeId: String, val stopId: String, val stopSequence: Int) : ArrivalTarget
    data class Subway(val target: SubwayTarget) : ArrivalTarget
}

/** 버스 여러 대가 묶인 구간("272 · 171 · 710")의 버스 하나. [label] 은 버스 번호 */
data class RouteArrivalTarget(val label: String, val target: ArrivalTarget)

/** 승차부터 하차까지의 정류소·역. 좌표는 서버가 확보한 경우에만 있다. */
data class TransitStop(val name: String, val location: LatLng? = null)

/**
 * 버스·지하철 구간의 대조 결과와 조회 대상.
 * @param arrivalTarget [matchStatus] 가 [TransitMatchStatus.MATCHED] 일 때만 있다.
 * @param arrivalTargets 버스 여러 대가 묶인 구간의 버스별 조회 대상. 있으면 [arrivalTarget] 대신 버스마다 조회한다.
 * @param timetableTarget 지하철 시간표 대상. 실시간 미제공 지역에서도 있을 수 있다.
 * @param stops 승차부터 하차까지 확보한 정류소·역. 모르면 null.
 */
data class TransitDetail(
    val matchStatus: TransitMatchStatus,
    val arrivalTarget: ArrivalTarget? = null,
    val arrivalTargets: List<RouteArrivalTarget> = emptyList(),
    val timetableTarget: SubwayTarget? = null,
    val stops: List<TransitStop>? = null,
)

/** 경로 후보(S-02 카드 한 장). 안내 중에는 메모리에만 보관한다(NFR-11). */
data class RouteCandidate(
    val id: String,
    val destination: Place,
    val totalMinutes: Int,
    val arrivalTime: LocalTime,
    val transferCount: Int,
    val walkMeters: Int,
    val segments: List<Segment>,
)

enum class RouteSortType(val label: String) {
    FASTEST("최소 시간"),
    FEWEST_TRANSFERS("최소 환승"),
    LEAST_WALK("최소 도보"),
}

/** 정렬 3종. 기준값이 같으면 나머지 두 값(시간 → 환승 → 도보 순)으로 이어서 비교한다(동점 규칙은 팀 확정 전 잠정). */
fun List<RouteCandidate>.sortedFor(type: RouteSortType): List<RouteCandidate> = when (type) {
    RouteSortType.FASTEST -> sortedWith(compareBy({ it.totalMinutes }, { it.transferCount }, { it.walkMeters }))
    RouteSortType.FEWEST_TRANSFERS -> sortedWith(compareBy({ it.transferCount }, { it.totalMinutes }, { it.walkMeters }))
    RouteSortType.LEAST_WALK -> sortedWith(compareBy({ it.walkMeters }, { it.totalMinutes }, { it.transferCount }))
}

object RouteLimits {
    const val MAX_CANDIDATES = 5
    const val MAX_TRANSFERS = 4
    const val MAX_GUIDE_STEPS = 27
    const val WALK_ONLY_DISTANCE_METERS = 700
}
