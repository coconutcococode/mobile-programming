package com.bloom.feature.route

import com.bloom.core.model.RouteCandidate
import com.bloom.core.model.Segment
import com.bloom.core.model.TransitMode

/*
 * 경로 후보 · 경로 상세에서 구간을 보여 줄 글자 규칙.
 * 막대 칸에는 시간만, 탈것 이름은 막대 아래 줄과 상세 목록에 쓴다(#86).
 */

/** 이름 끝 괄호 안내 표기("8111(평일)"의 "(평일)"). 화면에만 빼고 서버로 보내는 값은 그대로 */
private val TrailingNote = Regex("""\s*\([^)]*\)$""")

/** 화면에 보일 탈것 이름 목록. 여러 대 버스("272 · 171 · 710")는 순서 그대로 나누고 괄호 표기를 뺀다 */
internal fun Segment.vehicleNames(): List<String> =
    label.split('·')
        .map { it.trim().replace(TrailingNote, "").trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .ifEmpty { listOf(label) }

/** 좁은 자리(후보 카드 아래 줄)용 이름. 여러 대면 '272 외 2' */
internal fun Segment.shortVehicleName(): String {
    val names = vehicleNames()
    return if (names.size == 1) names.first() else "${names.first()} 외 ${names.size - 1}"
}

/** 구간 시간. 0분 구간도 '1분'으로(막대 칸 폭과 같은 기준) */
internal fun minutesText(minutes: Int): String = "${minutes.coerceAtLeast(1)}분"

/** 후보 카드 아래 줄: '성북02 → 8111 · 환승 1회 · 도보 1066m'. 걷기만 하는 경로는 탈것 부분을 뺀다 */
internal fun candidateSummary(candidate: RouteCandidate): String = listOfNotNull(
    candidate.segments.filter { it.mode != TransitMode.WALK }
        .joinToString(" → ") { it.shortVehicleName() }
        .takeIf { it.isNotEmpty() },
    "환승 ${candidate.transferCount}회",
    "도보 ${candidate.walkMeters}m",
).joinToString(" · ")

/** 막대를 화면 읽기(TalkBack)로 읽을 문장. 막대 칸 글자는 좁으면 숨으므로 전체를 한 번에 읽어 준다 */
internal fun segmentBarDescription(segments: List<Segment>): String =
    "구간 " + segments.joinToString(", ") { seg ->
        when (seg.mode) {
            TransitMode.WALK -> "도보 ${minutesText(seg.durationMinutes)}"
            TransitMode.BUS -> "버스 ${seg.vehicleNames().joinToString(" · ")} ${minutesText(seg.durationMinutes)}"
            TransitMode.SUBWAY -> "${seg.vehicleNames().joinToString(" · ")} ${minutesText(seg.durationMinutes)}"
        }
    }

/** 경로 상세 구간 목록 한 줄: 굵은 제목(무엇을 몇 분) + 보조 설명(어디서 어디까지) */
data class SegmentStepText(val title: String, val detail: String)

/** 경로 상세 구간 목록. 갈아타려고 같은 역 안에서 걷는 구간은 '○○에서 갈아타기' */
internal fun segmentSteps(segments: List<Segment>): List<SegmentStepText> =
    segments.mapIndexed { index, seg ->
        val time = minutesText(seg.durationMinutes)
        when (seg.mode) {
            TransitMode.WALK -> {
                val distance = seg.distanceMeters.takeIf { it > 0 }?.let { " · ${it}m" }.orEmpty()
                val isTransfer = seg.startName == seg.endName &&
                    segments.getOrNull(index - 1)?.mode.isTransit() &&
                    segments.getOrNull(index + 1)?.mode.isTransit()
                SegmentStepText(
                    title = "도보 $time$distance",
                    detail = if (isTransfer) "${seg.startName}에서 갈아타기" else "${seg.endName}까지 걷기",
                )
            }
            TransitMode.BUS -> SegmentStepText(
                title = "${seg.vehicleNames().joinToString(" · ")} 버스 · $time${stopsText(seg, "정거장")}",
                detail = rideDetail(seg),
            )
            TransitMode.SUBWAY -> SegmentStepText(
                title = "${seg.vehicleNames().joinToString(" · ")} · $time${stopsText(seg, "개 역")}",
                detail = rideDetail(seg),
            )
        }
    }

/** 제목 끝 ' · 3정거장'. 긴 역 이름 줄에 두면 숫자와 단위가 줄바꿈으로 갈라져 제목에 둔다. 모르면 뺀다 */
private fun stopsText(seg: Segment, unit: String): String = seg.stopCount.takeIf { it > 0 }?.let { " · $it$unit" }.orEmpty()

/** '한성대정문 승차 → 성북세무서앞 하차' */
private fun rideDetail(seg: Segment): String = "${seg.startName} 승차 → ${seg.endName} 하차"

private fun TransitMode?.isTransit(): Boolean = this == TransitMode.BUS || this == TransitMode.SUBWAY
