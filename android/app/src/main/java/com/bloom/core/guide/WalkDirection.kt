package com.bloom.core.guide

import com.bloom.core.model.GuideStep
import com.bloom.core.model.GuideStepType
import com.bloom.core.model.LocationFix
import kotlin.math.abs

/**
 * 잠금화면(S-05) '도보 이동' 단계의 방향 화살표 계산.
 * 화살표 각도 = (내 위치 → 도보 경로선 조금 앞 지점의 방위) − (휴대폰 윗변이 가리키는 방위).
 * 0 이면 휴대폰 윗변 방향(앞)으로, 90 이면 오른쪽으로 걸으면 된다.
 */
object WalkDirection {
    /** 경로선을 따라 이만큼 앞 지점을 가리킨다(바로 앞 작은 꺾임에 화살표가 흔들리지 않게) */
    const val LOOK_AHEAD_METERS = 25.0

    /** 위치 정확도가 이보다 나쁘면 방향을 믿을 수 없어 화살표를 숨긴다(S-04-B2 부정확 기준과 같은 50m) */
    const val MAX_ACCURACY_METERS = 50f

    /** 도보 구간 끝(승차 지점·목적지)까지 이보다 가까우면 다 온 것이라 화살표를 숨긴다 */
    const val NEAR_END_METERS = 10.0

    /** 지금 걸어갈 방위(도, 북 = 0). 도보 단계가 아니거나, 좌표가 없거나, 위치가 부정확하거나, 거의 다 왔으면 null */
    fun walkBearing(step: GuideStep, fix: LocationFix?): Double? {
        if (step.type != GuideStepType.WALK || fix == null) return null
        if (fix.accuracyMeters != null && fix.accuracyMeters > MAX_ACCURACY_METERS) return null
        val segment = step.segment ?: return null
        val end = segment.endLocation ?: segment.path.lastOrNull() ?: return null
        val here = fix.position
        if (Geo.distanceMeters(here, end) < NEAR_END_METERS) return null
        val target = Geo.pointAheadOnPath(here, segment.path, LOOK_AHEAD_METERS)
            ?.takeIf { Geo.distanceMeters(here, it) >= 1.0 } // 경로선 끝에 서 있으면 방위가 정해지지 않음
            ?: end
        return Geo.bearingDegrees(here, target)
    }

    /** 휴대폰 윗변 기준 화살표 각도. -180 초과 ~ 180 이하(음수 = 왼쪽, 양수 = 오른쪽) */
    fun relativeDegrees(bearing: Double, heading: Float): Float {
        val d = ((bearing - heading) % 360 + 360) % 360
        return (if (d > 180) d - 360 else d).toFloat()
    }

    /** 화살표 옆 글자와 화면 읽기용 설명. 8방향으로 나눈다 */
    fun describe(relative: Float): String {
        val a = abs(relative)
        val side = if (relative < 0) "왼쪽" else "오른쪽"
        return when {
            a <= 22.5f -> "앞으로"
            a <= 67.5f -> "$side 앞으로"
            a <= 112.5f -> "${side}으로"
            a <= 157.5f -> "$side 뒤로"
            else -> "뒤로"
        }
    }
}
