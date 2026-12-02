package com.bloom.feature.guide

import com.bloom.core.model.ArrivalInfo
import com.bloom.core.model.ArrivalState
import com.bloom.core.model.ArrivalStatus
import com.bloom.core.model.GuideSession
import com.bloom.core.model.GuideStepType
import com.bloom.core.model.RouteArrival
import com.bloom.core.model.Segment
import com.bloom.core.model.TransitMode
import java.time.format.DateTimeFormatter

/*
 * 안내 진행 화면(S-04)에서 무엇을 보여 줄지 정하는 규칙. 화면 그리기와 분리해 단위 테스트로 확인한다.
 */

/** S-04 상단 배너. 여러 개면 급한 것부터 이 순서로 위에서 쌓는다. */
enum class GuideBanner(val message: String, val actionLabel: String?) {
    /** S-04-B3 경로 이탈(FR-06) */
    OFF_ROUTE("경로를 벗어났습니다", "재탐색"),

    /** S-04-B2 위치 부정확(UC-01 A5): 자동 전환이 멈추므로 손으로 넘기게 한다 */
    LOCATION_INACCURATE("위치가 정확하지 않아요 · 단계를 직접 넘겨 주세요", "다음 단계"),

    /** S-04-5 연결 끊김(NFR-05): 메모리의 경로와 GPS로 안내는 계속된다 */
    OFFLINE("연결 끊김 · 위치와 경과 시간으로 안내 중", null),

    /** S-04-B1 알림 권한 거절(UC-01 A1): 앱 화면으로는 계속 안내하지만 잠금화면에는 안 보인다 */
    NOTIFICATIONS_OFF("알림이 꺼져 있어 잠금화면에 안내가 보이지 않아요", "설정 열기"),
}

fun guideBanners(session: GuideSession, notificationsEnabled: Boolean, online: Boolean = true): List<GuideBanner> = buildList {
    if (session.isOffRoute) add(GuideBanner.OFF_ROUTE)
    if (session.isLocationInaccurate) add(GuideBanner.LOCATION_INACCURATE)
    if (!online) add(GuideBanner.OFFLINE)
    if (!notificationsEnabled) add(GuideBanner.NOTIFICATIONS_OFF)
}

/** 하단 큰 버튼 하나가 할 일. 경로 이탈이면 주 버튼을 재탐색으로 바꾼다(UI 설계 3.2). */
enum class GuidePrimaryAction(val label: String) {
    REROUTE("새 경로로 재탐색"),
    BOARD("승차"),
    ALIGHT("하차 완료"),
    NEXT("다음 단계"),
    END("안내 종료"),
}

fun primaryAction(session: GuideSession): GuidePrimaryAction = when {
    session.isLastStep -> GuidePrimaryAction.END
    session.isOffRoute -> GuidePrimaryAction.REROUTE
    session.currentStep.type == GuideStepType.WAIT_BOARDING -> GuidePrimaryAction.BOARD
    session.currentStep.type == GuideStepType.WAIT_ALIGHTING -> GuidePrimaryAction.ALIGHT
    else -> GuidePrimaryAction.NEXT
}

/** 주 버튼 위 한 줄 설명. */
fun primaryHint(session: GuideSession): String? = when (primaryAction(session)) {
    GuidePrimaryAction.REROUTE -> "지금 위치에서 경로를 다시 찾아요"
    GuidePrimaryAction.BOARD -> when {
        session.needsRouteChoice -> "탈 버스를 먼저 골라 주세요"
        session.selectedRoute != null -> "${session.selectedRoute} 버스에 탔다면 눌러 주세요"
        session.currentStep.segment?.mode == TransitMode.BUS -> "버스에 탔다면 눌러 주세요"
        else -> "열차에 탔다면 눌러 주세요"
    }
    GuidePrimaryAction.ALIGHT -> "내렸다면 눌러 주세요"
    else -> null
}

/** 단계 카드 위 작은 글씨("현재 단계 · 승차 대기"). */
fun stepTypeLabel(type: GuideStepType): String = when (type) {
    GuideStepType.WALK -> "도보 이동"
    GuideStepType.WAIT_BOARDING -> "승차 대기"
    GuideStepType.RIDING -> "차량 이동"
    GuideStepType.WAIT_ALIGHTING -> "하차 대기"
    GuideStepType.ALIGHTED -> "하차 완료"
    GuideStepType.ARRIVED -> "도착"
}

/**
 * '현재 역 고치기'(UC-01 A9)를 보여 줄지. 지하철은 지하에서 위치를 못 받아 시간으로 현재 역을 추정하므로,
 * 차량 이동·하차 대기 단계에서만 사용자가 실제 역으로 바로잡을 수 있게 한다.
 */
fun canCorrectStation(session: GuideSession): Boolean {
    val segment = session.currentStep.segment ?: return false
    // 소요 시간을 모르면 시간 추정 자체를 하지 않으므로(다음 단계 버튼으로 진행) 고칠 것도 없다
    return segment.mode == TransitMode.SUBWAY && segment.durationMinutes > 0 &&
        session.currentStep.type in setOf(GuideStepType.RIDING, GuideStepType.WAIT_ALIGHTING)
}

/**
 * 현재 역 고치기에서 고를 수 있는 역. 목록 순번 = 승차역에서 지나온 역 수(0 = 승차역, 마지막 = 하차역).
 * 경로 데이터에 중간 역 이름이 없어 중간 역은 순번으로 보여 준다.
 */
fun stationChoices(segment: Segment): List<String> {
    val stops = segment.stopCount.coerceAtLeast(1)
    return (0..stops).map { passed ->
        when (passed) {
            0 -> "${segment.startName} (승차역)"
            stops -> "${segment.endName} (하차역)"
            else -> "승차역에서 ${passed}번째 역"
        }
    }
}

/** 지금 추정하고 있는 역(지나온 역 수). 목록에서 '지금 표시 중'으로 강조한다. 추정할 수 없으면 null. */
fun estimatedPassedStops(session: GuideSession): Int? {
    val segment = session.currentStep.segment ?: return null
    val stops = segment.stopCount.coerceAtLeast(1)
    if (session.isAtAlightingStation) return stops
    val remaining = session.remainingStops ?: return null
    return (stops - remaining).coerceIn(0, stops)
}

/**
 * 실시간 도착 카드(S-04-1~5)에 들어갈 글자. 화면은 이 값을 그대로 그린다.
 * @param baseTime 제목 오른쪽 작은 글씨("14:02 기준", "연결 끊김 · 14:02 기준")
 * @param main 큰 글씨("2분 후"). 없으면 [body] 만
 * @param body 큰 글씨 아래 줄들
 * @param dimmed 연결이 끊겨 마지막 값을 흐리게 보여 줄 때
 * @param source 공공데이터 값을 보여 줄 때 출처 기관(NFR-12). 실시간은 "서울특별시", 시간표는 "공공데이터포털"
 */
data class ArrivalCardText(
    val title: String,
    val baseTime: String? = null,
    val main: String? = null,
    val body: List<String> = emptyList(),
    val loading: Boolean = false,
    val dimmed: Boolean = false,
    val showRetry: Boolean = false,
    val source: String? = null,
)

private val BASE_TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm")

private fun ArrivalInfo.baseTimeText() = baseTime.format(BASE_TIME_FORMAT)

private fun minutesText(minutes: Int?): String = when {
    minutes == null -> "도착 정보 없음"
    minutes <= 0 -> "곧 도착"
    else -> "${minutes}분 후"
}

/** 시간표 값은 실제 도착이 아니라 예정 출발이라 "약"을 붙인다 */
private fun timetableMinutesText(minutes: Int?): String = when {
    minutes == null -> "도착 정보 없음"
    minutes <= 0 -> "곧 출발"
    else -> "약 ${minutes}분 후"
}

private fun ArrivalInfo.minutesFor(minutes: Int?) =
    if (source.isTimetable) timetableMinutesText(minutes) else minutesText(minutes)

/** 시간표에서 만든 값이면 "도착 예정 없음"이어도 시간표 기준이라고 밝힌다 */
private fun ArrivalInfo.title() = if (source.isTimetable) "시간표 기준 도착 정보" else "실시간 도착 정보"

private fun ArrivalInfo.sourceLabel() = if (source.isTimetable) "공공데이터포털" else "서울특별시"

/** 버스 여러 대가 묶인 구간이라 버스 번호를 붙여 버스별 줄로 보여 줄지(#75). 대조된 버스가 하나뿐이어도 번호를 붙인다 */
private val ArrivalInfo.isMultiRoute: Boolean get() = routes.isNotEmpty()

/** 버스별 한 줄: "272 3분 후", "710 도착 예정 없음" */
private fun RouteArrival.text() = if (firstMinutes == null) "$label 도착 예정 없음" else "$label ${minutesText(firstMinutes)}"

/** 카드와 알림에 보여 줄 버스 수. 중앙차로처럼 많이 묶인 구간은 먼저 오는 버스만 보이고 나머지는 "외 N대" */
private const val MAX_ROUTE_LINES = 3

private fun ArrivalInfo.hiddenRoutesText(): String? = (routes.size - MAX_ROUTE_LINES).takeIf { it > 0 }?.let { "외 ${it}대" }

/** 카드 아래 줄. 버스 한 대만 남으면 그 버스의 다음 도착, 여러 대면 나머지 버스(최대 [MAX_ROUTE_LINES] 대까지) */
private fun ArrivalInfo.routeBody(mode: TransitMode?): List<String> =
    routes.singleOrNull()?.let { only -> listOfNotNull(only.secondMinutes?.let { "${nextVehicle(mode)} ${minutesText(it)}" }) }
        ?: (routes.drop(1).take(MAX_ROUTE_LINES - 1).map { it.text() } + listOfNotNull(hiddenRoutesText()))

/** 카드 큰 글씨. 버스 여러 대면 가장 먼저 오는 버스 줄 */
private fun ArrivalInfo.mainText(mode: TransitMode?) = when {
    status == ArrivalStatus.NO_ARRIVALS -> "도착 예정 ${vehicle(mode)} 없음"
    isMultiRoute -> routes.first().text()
    else -> minutesFor(firstMinutes)
}

private fun nextVehicle(mode: TransitMode?) = if (mode == TransitMode.BUS) "다음 버스" else "다음 열차"

private fun vehicle(mode: TransitMode?) = if (mode == TransitMode.BUS) "버스" else "열차"

fun arrivalCardText(state: ArrivalState, mode: TransitMode?): ArrivalCardText = when (state) {
    ArrivalState.Loading -> ArrivalCardText(title = "실시간 도착 정보 확인 중…", loading = true)
    is ArrivalState.Live -> when (state.info.status) {
        ArrivalStatus.NO_ARRIVALS -> ArrivalCardText(
            title = state.info.title(),
            baseTime = "${state.info.baseTimeText()} 기준",
            main = "도착 예정 ${vehicle(mode)} 없음",
            body = listOf("30초마다 다시 확인해요"),
            source = state.info.sourceLabel(),
        )
        else -> ArrivalCardText(
            title = state.info.title(),
            baseTime = "${state.info.baseTimeText()} 기준",
            main = state.info.mainText(mode),
            body = if (state.info.isMultiRoute) {
                state.info.routeBody(mode)
            } else {
                listOfNotNull(state.info.secondMinutes?.let { "${nextVehicle(mode)} ${state.info.minutesFor(it)}" })
            },
            source = state.info.sourceLabel(),
        )
    }
    is ArrivalState.Unavailable -> if (state.status == ArrivalStatus.UNSUPPORTED_AREA) {
        ArrivalCardText(
            title = "실시간 정보 미제공 지역",
            body = listOf("서울 밖 정류장은 실시간 도착 정보를 제공하지 않아요. 안내는 그대로 계속돼요."),
        )
    } else {
        ArrivalCardText(
            title = "실시간 정보 미제공",
            body = listOf("이 정류장의 실시간 도착 정보를 확인할 수 없어요. 안내는 그대로 계속돼요."),
        )
    }
    is ArrivalState.Failed -> ArrivalCardText(
        title = "실시간 정보를 불러올 수 없습니다",
        body = listOf(
            "원인: 도착 정보 조회 ${state.failures}회 연속 실패",
            state.timetable?.let { "시간표 기준 다음 열차 ${it.time.format(BASE_TIME_FORMAT)} · 30초 후 재시도" } ?: "30초마다 다시 시도해요",
        ),
        showRetry = true,
        source = state.timetable?.let { "공공데이터포털" },
    )
    is ArrivalState.Offline -> ArrivalCardText(
        title = state.last?.title() ?: "실시간 도착 정보",
        baseTime = state.last?.let { "연결 끊김 · ${it.baseTimeText()} 기준" } ?: "연결 끊김",
        main = state.last?.mainText(mode),
        body = listOf("연결되면 5초 안에 다시 조회해요"),
        dimmed = true,
        source = state.last?.sourceLabel(),
    )
}

/**
 * 잠금화면 알림(S-05)의 도착 정보 한 줄. FR-03 형식: "150번 3분 후 · 다음 11분 후 (14:02 기준)".
 * 시간표 기준이면 "2호선 시간표 기준 약 3분 후 · 다음 약 8분 후 (14:02 기준)", 오류 중 시간표가 있으면 "시간표 기준 약 7분 후"
 */
fun arrivalNotificationLine(state: ArrivalState): String {
    val main = arrivalNotificationMain(state)
    val baseTime = arrivalNotificationBaseTime(state) ?: return main
    return if (state is ArrivalState.Offline) "$main · $baseTime" else "$main ($baseTime)"
}

/** 알림 도착 줄에서 기준 시각을 뺀 본문. 펼친 알림은 기준 시각을 오른쪽에 따로 둔다 */
fun arrivalNotificationMain(state: ArrivalState): String = when (state) {
    ArrivalState.Loading -> "도착 정보 확인 중…"
    is ArrivalState.Live -> buildString {
        val info = state.info
        when {
            // 버스 여러 대: "272 3분 후 · 171 7분 후 · 710 도착 예정 없음 외 2대"
            info.isMultiRoute && info.status == ArrivalStatus.NO_ARRIVALS ->
                append(
                    (listOf(info.routes.take(MAX_ROUTE_LINES).joinToString(" · ") { it.label }) + listOfNotNull(info.hiddenRoutesText()))
                        .joinToString(" ") + " 도착 예정 없음",
                )
            info.isMultiRoute -> {
                append(info.routes.take(MAX_ROUTE_LINES).joinToString(" · ") { it.text() })
                // 한 대만 남으면 그 버스의 다음 도착
                info.routes.singleOrNull()?.secondMinutes?.let { append(" · 다음 ${minutesText(it)}") }
                info.hiddenRoutesText()?.let { append(" $it") }
            }
            else -> appendSingle(info)
        }
    }
    is ArrivalState.Unavailable -> if (state.status == ArrivalStatus.UNSUPPORTED_AREA) "실시간 미제공 지역" else "실시간 정보 미제공"
    is ArrivalState.Failed -> state.timetable?.let { "시간표 기준 ${timetableMinutesText(it.minutes)}" } ?: "실시간 도착 정보를 불러올 수 없어요"
    is ArrivalState.Offline -> "연결 끊김"
}

/** 알림 도착 줄의 기준 시각("14:02 기준"). 실시간 값이 있을 때와 연결이 끊겨 마지막 값을 보여 줄 때만 */
fun arrivalNotificationBaseTime(state: ArrivalState): String? = when (state) {
    is ArrivalState.Live -> "${state.info.baseTimeText()} 기준"
    is ArrivalState.Offline -> state.last?.let { "${it.baseTimeText()} 기준" }
    else -> null
}

/** 노선 하나: "150번 3분 후 · 다음 11분 후" */
private fun StringBuilder.appendSingle(info: ArrivalInfo) {
    when (info.status) {
        ArrivalStatus.NO_ARRIVALS -> append("${info.routeLabel} 도착 예정 없음")
        else -> {
            append(info.routeLabel)
            if (info.source.isTimetable) append(" 시간표 기준")
            append(" ${info.minutesFor(info.firstMinutes)}")
        }
    }
    info.secondMinutes?.let { append(" · 다음 ${info.minutesFor(it)}") }
}

/**
 * 버스 여러 대 구간의 승차 대기: 탈 버스를 고르는 카드들(#82).
 * @param baseTime 제목 오른쪽 작은 글씨("14:02 기준", "연결 끊김 · 14:02 기준"). 도착 정보가 없으면 null
 * @param choices 버스별 카드. 도착 정보가 있으면 먼저 오는 순, 도착 예정 없는 버스와 정보 없는 버스는 뒤(구간 이름 순서)
 * @param showRetry 도착 정보 조회가 연달아 실패했을 때 [다시 시도]
 * @param source 도착 정보 출처(NFR-12)
 */
data class RouteChoiceSection(
    val baseTime: String?,
    val choices: List<RouteChoiceText>,
    val showRetry: Boolean = false,
    val dimmed: Boolean = false,
    val source: String? = null,
)

/** 버스 카드 하나: 버스 번호와 그 버스의 도착 정보 한 줄. [arrival] 이 null 이면 아직 승차 지점에서 멀어 조회 전 */
data class RouteChoiceText(val label: String, val arrival: String?)

fun routeChoiceSection(session: GuideSession): RouteChoiceSection? {
    val labels = session.routeChoices.takeIf { it.isNotEmpty() } ?: return null
    val state = session.arrival
    val info = when (state) {
        is ArrivalState.Live -> state.info
        is ArrivalState.Offline -> state.last
        else -> null
    }
    // 도착 정보가 있는 버스는 받은 순서(먼저 오는 순), 나머지는 구간 이름 순서
    val ordered = info?.routes?.map { it.label }?.filter { it in labels }.orEmpty().let { known -> known + (labels - known.toSet()) }
    val choices = ordered.map { label ->
        val text = when (state) {
            null -> null
            ArrivalState.Loading -> "도착 정보 확인 중…"
            is ArrivalState.Live, is ArrivalState.Offline -> info?.routeArrivalText(label) ?: "실시간 정보 없음"
            is ArrivalState.Unavailable, is ArrivalState.Failed -> "실시간 정보 없음"
        }
        RouteChoiceText(label, text)
    }
    return RouteChoiceSection(
        baseTime = when (state) {
            is ArrivalState.Live -> "${state.info.baseTimeText()} 기준"
            is ArrivalState.Offline -> state.last?.let { "연결 끊김 · ${it.baseTimeText()} 기준" } ?: "연결 끊김"
            else -> null
        },
        choices = choices,
        showRetry = state is ArrivalState.Failed,
        dimmed = state is ArrivalState.Offline,
        source = info?.sourceLabel(),
    )
}

/** 버스 하나의 도착: "3분 후 · 다음 15분 후", "도착 예정 없음". 이 버스 값이 없으면 null */
private fun ArrivalInfo.routeArrivalText(label: String): String? {
    val route = routes.firstOrNull { it.label == label }
        ?: RouteArrival(routeLabel, firstMinutes, secondMinutes).takeIf { routes.isEmpty() && routeLabel == label }
        ?: return null
    val first = route.firstMinutes ?: return "도착 예정 없음"
    return minutesText(first) + (route.secondMinutes?.let { " · 다음 ${minutesText(it)}" } ?: "")
}
