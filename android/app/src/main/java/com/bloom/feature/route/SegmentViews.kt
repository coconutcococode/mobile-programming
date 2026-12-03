package com.bloom.feature.route

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Train
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.bloom.core.designsystem.theme.BloomTheme
import com.bloom.core.model.Segment
import com.bloom.core.model.TransitMode

/**
 * 구간 막대. 색으로 수단(도보 · 버스 · 지하철)을 나누고 칸에는 시간만 '15분'으로 쓴다(6.4, #86).
 * 도보 칸은 걷는 아이콘을 붙이고, 칸이 좁으면 아이콘 → 글자 순으로 빼서 글자가 잘려 보이지 않게 한다.
 * 짧은 구간도 최소 폭(전체의 8%)을 줘서 너무 얇아지지 않게 한다. 탈것 이름은 막대 밖(카드 아래 줄, 상세 목록)에 쓴다.
 */
@Composable
internal fun SegmentBar(segments: List<Segment>, modifier: Modifier = Modifier) {
    val total = segments.sumOf { it.durationMinutes.coerceAtLeast(1) }
    val minWeight = total * MIN_SEGMENT_SHARE
    val description = segmentBarDescription(segments)
    Row(
        modifier
            .fillMaxWidth()
            .height(SegmentBarHeight)
            .clip(RoundedCornerShape(6.dp))
            .clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        segments.forEach { seg ->
            val (bg, fg) = segmentColors(seg.mode)
            Box(
                Modifier.weight(maxOf(seg.durationMinutes.coerceAtLeast(1).toFloat(), minWeight)).fillMaxSize().background(bg),
                contentAlignment = Alignment.Center,
            ) {
                SegmentBarLabel(seg, fg)
            }
        }
    }
}

/** 칸 폭에 맞춰 '아이콘 + 시간' → '시간' → 비움 중 들어가는 것을 고른다 */
@Composable
private fun SegmentBarLabel(seg: Segment, color: Color) {
    val text = minutesText(seg.durationMinutes)
    val style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val textWidth = with(density) { measurer.measure(text, style).size.width.toDp() }
        val room = maxWidth - SegmentLabelPadding * 2
        val withIcon = seg.mode == TransitMode.WALK && textWidth + SegmentIconSize + 2.dp <= room
        when {
            withIcon -> Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.DirectionsWalk, contentDescription = null, tint = color, modifier = Modifier.size(SegmentIconSize))
                Spacer(Modifier.width(2.dp))
                Text(text, style = style, color = color, maxLines = 1, softWrap = false)
            }
            textWidth <= room -> Text(text, style = style, color = color, maxLines = 1, softWrap = false)
            else -> Unit // 글자가 잘려 '1', '1분'의 일부만 보이는 것보다 비워 두는 편이 낫다(화면 읽기는 막대 전체 설명으로)
        }
    }
}

/**
 * 경로 상세 구간 목록. 왼쪽에 수단 색 아이콘과 세로 선(순서), 오른쪽에 굵은 제목(무엇을 몇 분) + 보조 설명(어디서 어디까지).
 */
@Composable
internal fun SegmentStepList(segments: List<Segment>, modifier: Modifier = Modifier) {
    val steps = segmentSteps(segments)
    Column(modifier) {
        segments.forEachIndexed { index, seg ->
            val step = steps[index]
            val (bg, fg) = segmentColors(seg.mode)
            val isLast = index == segments.lastIndex
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                Column(Modifier.width(StepIconSize).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(StepIconSize).clip(CircleShape).background(bg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(seg.mode.icon(), contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
                    }
                    if (!isLast) {
                        Box(Modifier.width(2.dp).weight(1f).background(MaterialTheme.colorScheme.outlineVariant))
                    }
                }
                Column(
                    Modifier.weight(1f).padding(start = 12.dp, bottom = if (isLast) 0.dp else 16.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(step.title, style = MaterialTheme.typography.titleMedium)
                    Text(step.detail, style = MaterialTheme.typography.bodyMedium, color = BloomTheme.colors.textSecondary)
                }
            }
        }
    }
}

@Composable
private fun segmentColors(mode: TransitMode): Pair<Color, Color> = when (mode) {
    TransitMode.WALK -> BloomTheme.colors.segmentWalk to BloomTheme.colors.onSegmentWalk
    TransitMode.BUS -> BloomTheme.colors.segmentBus to BloomTheme.colors.onSegmentBus
    TransitMode.SUBWAY -> BloomTheme.colors.segmentSubway to BloomTheme.colors.onSegmentSubway
}

private fun TransitMode.icon(): ImageVector = when (this) {
    TransitMode.WALK -> Icons.AutoMirrored.Filled.DirectionsWalk
    TransitMode.BUS -> Icons.Filled.DirectionsBus
    TransitMode.SUBWAY -> Icons.Filled.Train
}

/** 짧은 구간의 최소 폭(전체 시간 대비) */
private const val MIN_SEGMENT_SHARE = 0.08f
private val SegmentBarHeight = 28.dp
private val SegmentLabelPadding = 4.dp
private val SegmentIconSize = 14.dp
private val StepIconSize = 32.dp
