package com.bloom.core.designsystem.component

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.roundToInt

/** 바텀 시트 높이 3단계(UI 설계서 2장): 접힘(지도 위주) · 중간 · 펼침(목록 위주) */
enum class SheetStep(val label: String) { Collapsed("접힘"), Half("중간"), Expanded("펼침") }

/**
 * 3단 시트의 현재 높이. Compose 의 AnchoredDraggableState(정해 둔 위치들 사이를 끌어서 멈추게 하는 상태)를 감싼다.
 * 탭을 옮겼다 돌아와도 높이가 유지되게 rememberThreeStepSheetState 로 만든다(UI 설계서 2.3).
 */
@Stable
class ThreeStepSheetState(initial: SheetStep) {
    internal val draggable = AnchoredDraggableState(initial)

    val currentStep: SheetStep get() = draggable.currentValue

    suspend fun animateTo(step: SheetStep) = draggable.animateTo(step)

    companion object {
        /** 화면 회전·탭 이동 때 높이를 저장했다 복원하는 규칙(단계 이름만 저장) */
        val Saver = Saver<ThreeStepSheetState, String>(
            save = { it.currentStep.name },
            restore = { ThreeStepSheetState(SheetStep.valueOf(it)) },
        )
    }
}

@Composable
fun rememberThreeStepSheetState(initial: SheetStep = SheetStep.Half): ThreeStepSheetState =
    rememberSaveable(saver = ThreeStepSheetState.Saver) { ThreeStepSheetState(initial) }

/**
 * 시트 내용을 그리는 자리. [ColumnScope] 그대로 쓰고, 접힘에서 어디까지 보일지 [collapsedUntilHere] 로 정한다.
 */
@Stable
class ThreeStepSheetScope internal constructor(
    columnScope: ColumnScope,
    private val onPeekBottom: (LayoutCoordinates) -> Unit,
) : ColumnScope by columnScope {
    /**
     * 접힘일 때 이 부품의 아래 끝까지 보이게 한다(홈 '즐겨찾기' 묶음, 주변 '제목 + 카테고리 칩' 등 첫 묶음).
     * 실제 그려진 높이를 재므로 큰 글자 설정이나 로그인 여부로 높이가 바뀌어도 잘리지 않는다.
     */
    fun Modifier.collapsedUntilHere(): Modifier = onGloballyPositioned(onPeekBottom)
}

/**
 * 지도(content) 위에 3단 시트를 겹친다(S-01 홈, S-06 주변).
 * - 손잡이(맨 위 회색 막대 줄)를 끌면 높이가 바뀌고, 누르면 접힘 → 중간 → 펼침 → 접힘 순으로 바뀐다(TalkBack 사용자도 조작 가능).
 * - 시트 안 목록은 손잡이와 따로 스크롤된다. 목록 스크롤과 시트 끌기가 서로 헷갈리지 않게 끌기는 손잡이에서만 받는다.
 * - 펼침에서 뒤로가기를 누르면 중간으로 내린다(UI 설계서 2.3 뒤로가기 규칙).
 *
 * @param collapsedHeight 접힘일 때 보이는 시트 높이. 내용에 [ThreeStepSheetScope.collapsedUntilHere] 가 있으면
 *   그 부품 아래 끝(+ 8dp)까지로 대신 맞춘다(고정 높이면 다음 제목이 반쯤 걸치거나 칩이 잘림, #88)
 * @param expandedTopMargin 펼침일 때 시트 위쪽에 남겨 둘 공간(검색창이 가리지 않게)
 * @param aboveSheet 시트 바로 위에 붙어 함께 움직이는 부품([내 위치 보기] 버튼 등). 펼침에서는 숨긴다.
 */
@Composable
fun ThreeStepSheetScaffold(
    state: ThreeStepSheetState,
    sheetContent: @Composable ThreeStepSheetScope.() -> Unit,
    modifier: Modifier = Modifier,
    collapsedHeight: Dp = 120.dp,
    expandedTopMargin: Dp = 88.dp,
    aboveSheet: @Composable BoxScope.() -> Unit = {},
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    BackHandler(enabled = state.currentStep == SheetStep.Expanded) {
        scope.launch { state.animateTo(SheetStep.Half) }
    }

    // 접힘에서 보일 내용 높이(px, 손잡이 아래부터). -1 이면 아직 재지 않음 → collapsedHeight 사용
    var peekContentPx by remember { mutableIntStateOf(-1) }
    // 시트 내용 전체(스크롤 안쪽)의 위치. 표시한 부품이 이 안에서 얼마나 아래에 있는지 잰다
    val contentCoordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val fullPx = constraints.maxHeight.toFloat()
        val expandedPx = with(density) { expandedTopMargin.toPx() }
        val peekHeightPx = if (peekContentPx >= 0) {
            with(density) { SheetHandleHeight.toPx() + CollapsedBottomSpace.toPx() } + peekContentPx
        } else {
            with(density) { collapsedHeight.toPx() }
        }
        // 큰 글자 등으로 첫 묶음이 아주 길어도 접힘은 중간(화면 절반)보다 낮게
        val collapsedPx = fullPx - peekHeightPx.coerceAtMost(fullPx * MAX_COLLAPSED_SHARE)
        // 시트 '윗변'이 멈출 세 위치(화면 위에서부터 px). 중간 = 화면 높이의 절반
        val anchors = DraggableAnchors {
            SheetStep.Expanded at expandedPx
            SheetStep.Half at fullPx / 2f
            SheetStep.Collapsed at collapsedPx
        }
        SideEffect { state.draggable.updateAnchors(anchors) }
        // 처음 그릴 때는 아직 위치가 계산되지 않았을 수 있어(NaN) 현재 단계의 위치를 쓴다
        fun sheetTop(): Float = state.draggable.offset.takeUnless { it.isNaN() }
            ?: anchors.positionOf(state.draggable.currentValue)

        content()

        if (state.currentStep != SheetStep.Expanded) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset { IntOffset(0, -(fullPx - sheetTop()).roundToInt()) },
                content = aboveSheet,
            )
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(0, sheetTop().roundToInt()) }
                // 시트 높이 = 지금 화면에 보이는 만큼(화면 높이 - 시트 윗변).
                // 펼침 높이로 고정하면 중간 · 접힘에서 아래쪽이 화면 밖으로 나가 목록 끝까지 스크롤할 수 없다.
                // 끄는 동안 매 프레임 바뀌는 값이라 layout 단계에서 읽는다(화면 전체를 다시 그리지 않고 크기만 다시 잰다).
                .layout { measurable, constraints ->
                    val visibleHeight = (fullPx - sheetTop()).roundToInt().coerceAtLeast(0)
                    val placeable = measurable.measure(constraints.copy(minHeight = visibleHeight, maxHeight = visibleHeight))
                    layout(placeable.width, visibleHeight) { placeable.place(0, 0) }
                },
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
            shadowElevation = 6.dp,
        ) {
            Column {
                SheetHandle(
                    state = state,
                    onClick = {
                        val next = when (state.currentStep) {
                            SheetStep.Collapsed -> SheetStep.Half
                            SheetStep.Half -> SheetStep.Expanded
                            SheetStep.Expanded -> SheetStep.Collapsed
                        }
                        scope.launch { state.animateTo(next) }
                    },
                )
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        // 스크롤 안쪽 내용의 위치. 스크롤해도 표시한 부품과 함께 움직여서 둘 사이 거리는 그대로
                        .onGloballyPositioned { contentCoordinates[0] = it },
                ) {
                    val scope = remember(this) {
                        ThreeStepSheetScope(this) { marked ->
                            val parent = contentCoordinates[0] ?: return@ThreeStepSheetScope
                            if (!parent.isAttached || !marked.isAttached) return@ThreeStepSheetScope
                            val bottom = ceil(parent.localBoundingBoxOf(marked, clipBounds = false).bottom).toInt()
                            if (bottom != peekContentPx) peekContentPx = bottom
                        }
                    }
                    scope.sheetContent()
                }
            }
        }
    }
}

/** 손잡이 줄: 높이 48dp(터치 영역 최소 기준), 가운데 회색 막대. 끌기 · 누르기 모두 여기서 받는다. */
@Composable
private fun SheetHandle(state: ThreeStepSheetState, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(SheetHandleHeight)
            .anchoredDraggable(state.draggable, Orientation.Vertical)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = "시트 높이 바꾸기"
                stateDescription = state.currentStep.label
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(width = 32.dp, height = 4.dp)
                .background(MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp)),
        )
    }
}

/** 손잡이 줄 높이(터치 영역 최소 기준) */
private val SheetHandleHeight = 48.dp

/** 접힘에서 표시한 부품 아래 여백. 다음 내용이 걸쳐 보이지 않게 내용 사이 간격(8dp)과 같게 */
private val CollapsedBottomSpace = 8.dp

/** 접힘 높이 최대(화면 높이 대비). 중간(0.5)보다 작아야 세 단계가 겹치지 않는다 */
private const val MAX_COLLAPSED_SHARE = 0.4f
