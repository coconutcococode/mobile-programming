package com.bloom.feature.guide

import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bloom.MainActivity
import com.bloom.core.designsystem.theme.BloomTheme
import com.bloom.core.guide.GuideThresholds
import com.bloom.core.guide.WalkDirection
import com.bloom.core.location.LocationTracker
import com.bloom.core.location.rememberDeviceHeading
import com.bloom.core.model.GuideSession
import com.bloom.core.model.GuideStepType
import com.bloom.core.model.LocationFix
import com.bloom.data.repository.GuideSessionRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.retryWhen
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

/**
 * S-05 잠금화면 안내. 진행 중 알림을 누르면 잠금을 풀지 않고 잠금화면 위에 뜬다(시계, 날짜, 안내 카드).
 * 카드의 단계 버튼은 알림 버튼과 같이 [GuideService] 로 보낸다. 화면을 위로 밀면 잠금을 풀고 안내 진행 화면(S-04)으로 간다.
 * 안내가 끝나면(종료 · 도착 후 정리) 닫힌다.
 * '도보 이동' 단계에서는 걸어갈 방향 화살표를 보여 준다. 화살표용 위치(2초)·방향 센서는 이 화면이 켜져 있을 때만 받는다.
 */
@AndroidEntryPoint
class GuideLockScreenActivity : ComponentActivity() {

    @Inject lateinit var guideSessionRepository: GuideSessionRepository

    @Inject lateinit var locationTracker: LocationTracker

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreen()
        // 배경이 어두워서 상태 표시줄 아이콘은 밝게
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            val session by guideSessionRepository.session.collectAsStateWithLifecycle()
            // 안내가 없으면(종료됨) 보여 줄 것이 없으므로 닫는다
            LaunchedEffect(session == null) { if (session == null) finish() }
            val isWalking = session?.currentStep?.type == GuideStepType.WALK
            // 도보 단계에서만, 화면이 켜져 있는 동안만 받는다(collectAsStateWithLifecycle 이 화면이 꺼지면 멈춤)
            val fix by remember(isWalking) {
                if (isWalking) walkArrowFixes() else flowOf(null)
            }.collectAsStateWithLifecycle(initialValue = null)
            val heading = rememberDeviceHeading(enabled = isWalking, declinationAt = fix?.position)
            BloomTheme(darkTheme = false) {
                session?.let {
                    val bearing = remember(it.currentStep, fix) { WalkDirection.walkBearing(it.currentStep, fix) }
                    GuideLockScreen(
                        session = it,
                        onAction = ::sendToGuideService,
                        onSelectRoute = guideSessionRepository::selectRoute,
                        onUnlock = ::unlockAndOpenGuide,
                        walkArrowDegrees = if (bearing != null && heading != null) WalkDirection.relativeDegrees(bearing, heading) else null,
                    )
                }
            }
        }
    }

    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
    }

    /** 알림 버튼과 같은 경로: 서비스가 받아 단계를 바꾸고 알림도 다시 그린다 */
    /**
     * 도보 화살표용 위치. 수집을 (다시) 시작할 때마다 먼저 null 을 내보내, 이전 도보 단계나 화면이 꺼지기 전의 옛 위치로
     * 화살표를 그리지 않는다. 위치 등록이 실패하면 앱을 끝내지 않고 화살표를 숨긴 채 안내 서비스와 같은 간격으로 다시 등록한다.
     */
    private fun walkArrowFixes(): Flow<LocationFix?> = flow<LocationFix?> {
        emit(null)
        emitAll(locationTracker.locationUpdates(WALK_ARROW_LOCATION_INTERVAL_MILLIS))
    }.retryWhen { _, _ ->
        emit(null)
        delay(GuideThresholds.LOCATION_RETRY_DELAY_MILLIS)
        true
    }

    private fun sendToGuideService(action: String) {
        startService(Intent(this, GuideService::class.java).setAction(action))
    }

    /** 잠금을 풀면(잠금이 없으면 바로) 안내 진행 화면으로. 잠금 해제를 취소하면 이 화면에 그대로 남는다 */
    private fun unlockAndOpenGuide() {
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard == null || !keyguard.isKeyguardLocked) {
            openGuide()
            return
        }
        keyguard.requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() = openGuide()
            },
        )
    }

    private fun openGuide() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .setAction(MainActivity.ACTION_OPEN_GUIDE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
        finish()
    }
}

/** 화살표용 위치 갱신 간격. 화면이 켜진 짧은 동안만 받으므로 안내 위치(5초)보다 촘촘히 */
private const val WALK_ARROW_LOCATION_INTERVAL_MILLIS = 2_000L

/** 잠금화면 배경(UI 설계서 S-05 시안의 어두운 남색) */
private val LockScreenBackground = ComposeColor(0xFF28374D)

/** 위로 이만큼 밀면 잠금 해제 */
private val UnlockSwipeDistance = 120.dp

@Composable
internal fun GuideLockScreen(
    session: GuideSession,
    onAction: (String) -> Unit,
    onSelectRoute: (String) -> Unit,
    onUnlock: () -> Unit,
    // 휴대폰 윗변 기준 걸어갈 방향(도, 오른쪽 +). 도보 단계가 아니거나 위치·방향을 모르면 null → 화살표 없음
    walkArrowDegrees: Float? = null,
) {
    val now = currentMinute()
    val unlockDistancePx = with(LocalDensity.current) { UnlockSwipeDistance.toPx() }
    val content = remember(session) { GuideNotification.content(session) }

    Box(
        Modifier
            .fillMaxSize()
            .background(LockScreenBackground)
            .pointerInput(Unit) {
                var dragged = 0f
                detectVerticalDragGestures(
                    onDragStart = { dragged = 0f },
                    onDragEnd = { if (-dragged >= unlockDistancePx) onUnlock() },
                ) { _, dragAmount -> dragged += dragAmount }
            }
            // 화면 읽기 사용자는 밀기 대신 동작 메뉴로 잠금 해제
            .semantics { customActions = listOf(CustomAccessibilityAction("잠금 해제하고 안내 화면 열기") { onUnlock(); true }) }
            .safeDrawingPadding(),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                lockScreenTimeText(now, DateFormat.is24HourFormat(LocalContext.current)),
                color = ComposeColor.White,
                fontSize = 72.sp,
                fontWeight = FontWeight.Light,
            )
            Text(lockScreenDateText(now.toLocalDate()), color = ComposeColor.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyLarge)
            GuideCard(
                content = content,
                arrivalTime = session.route.arrivalTime.toString(),
                walkArrowDegrees = walkArrowDegrees,
                onAction = onAction,
                onSelectRoute = onSelectRoute,
                modifier = Modifier.padding(top = 40.dp).widthIn(max = 480.dp),
            )
        }
        Column(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = null, tint = ComposeColor.White.copy(alpha = 0.8f))
            Text("위로 밀어서 잠금 해제", color = ComposeColor.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** 시안의 안내 카드: 머리글(Bloom · 도착 예정), 단계 제목, 안내, 도착 정보 칸, 단계 버튼 */
@Composable
private fun GuideCard(
    content: GuideNotification.Content,
    arrivalTime: String,
    walkArrowDegrees: Float?,
    onAction: (String) -> Unit,
    onSelectRoute: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val secondary = BloomTheme.colors.textSecondary
    Surface(shape = RoundedCornerShape(20.dp), color = ComposeColor.White, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Place, contentDescription = null, tint = secondary, modifier = Modifier.size(20.dp))
                Text("Bloom", color = secondary, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 6.dp))
                Spacer(Modifier.weight(1f))
                Text("도착 예정 $arrivalTime", color = secondary, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                content.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp).semantics { heading() },
            )
            if (content.detail.isNotEmpty()) Text(content.detail, style = MaterialTheme.typography.bodyMedium)
            walkArrowDegrees?.let { WalkArrow(it, Modifier.padding(top = 6.dp)) }
            val routeChoices = content.routeChoices
            if (routeChoices != null) {
                LockScreenRouteChoices(routeChoices, content.selectedRoute, onSelectRoute)
            } else content.arrivalMain?.let { main ->
                Row(
                    Modifier
                        .padding(top = 6.dp)
                        .fillMaxWidth()
                        .background(BloomTheme.colors.selectedBackground, RoundedCornerShape(10.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(main, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    content.arrivalBaseTime?.let { Text(it, color = secondary, style = MaterialTheme.typography.bodySmall) }
                }
            }
            Row(Modifier.padding(top = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                content.primaryAction?.let { (label, action) ->
                    // 버스를 고르기 전에는 카드에서 고르게 하고 '승차'는 막아 둔다(알림의 '버스 고르기'는 이 화면을 여는 버튼)
                    val choosing = action == GuideNotification.ACTION_CHOOSE_ROUTE
                    Button(
                        onClick = { onAction(action) },
                        enabled = !choosing,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                    ) { Text(if (choosing) "승차" else label, fontWeight = FontWeight.Bold, maxLines = 1) }
                }
                content.secondaryAction?.let { (label, action) ->
                    LockScreenOutlinedButton(label, onClick = { onAction(action) }, modifier = Modifier.weight(1f))
                }
                LockScreenOutlinedButton("종료", onClick = { onAction(GuideService.ACTION_END) }, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** 잠금화면 카드 안의 탈 버스 고르기(#82): 버스 한 줄 = 버스 번호 + 그 버스의 도착 정보 */
@Composable
private fun LockScreenRouteChoices(section: RouteChoiceSection, selected: String?, onSelect: (String) -> Unit) {
    val secondary = BloomTheme.colors.textSecondary
    Column(Modifier.padding(top = 6.dp).fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("탈 버스를 골라 주세요", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            section.baseTime?.let { Text(it, color = secondary, style = MaterialTheme.typography.bodySmall) }
        }
        section.choices.forEach { choice ->
            val isSelected = choice.label == selected
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .background(
                        if (isSelected) BloomTheme.colors.selectedBackground else ComposeColor.Transparent,
                        RoundedCornerShape(10.dp),
                    )
                    .border(
                        if (isSelected) 2.dp else 1.dp,
                        if (isSelected) MaterialTheme.colorScheme.primary else BloomTheme.colors.selectedBackground,
                        RoundedCornerShape(10.dp),
                    )
                    .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(choice.label) })
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(choice.label, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                Text(
                    choice.arrival.orEmpty(),
                    color = secondary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 12.dp),
                )
                if (isSelected) Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/** 걸어갈 방향 화살표 + "오른쪽 앞으로". 휴대폰 윗변이 앞이다 */
@Composable
private fun WalkArrow(degrees: Float, modifier: Modifier = Modifier) {
    val rotation = rememberShortestRotation(degrees)
    val direction = WalkDirection.describe(degrees)
    Row(
        modifier
            .fillMaxWidth()
            .background(BloomTheme.colors.selectedBackground, RoundedCornerShape(10.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .clearAndSetSemantics { contentDescription = "걸어갈 방향: 휴대폰 윗부분 기준 $direction" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
            Icon(
                Icons.Filled.ArrowUpward,
                contentDescription = null,
                tint = ComposeColor.White,
                modifier = Modifier.size(28.dp).rotate(rotation),
            )
        }
        Column(Modifier.padding(start = 12.dp)) {
            Text(direction, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge)
            Text("휴대폰 윗부분 기준", color = BloomTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** 각도를 부드럽게 돌린다. 170도 → -170도처럼 경계를 넘을 때 한 바퀴 돌지 않고 짧은 쪽(20도)으로 돈다 */
@Composable
private fun rememberShortestRotation(target: Float): Float {
    val angle = remember { Animatable(target) }
    LaunchedEffect(target) {
        val delta = ((target - angle.value) % 360 + 540) % 360 - 180
        angle.animateTo(angle.value + delta, tween(durationMillis = 250))
    }
    return angle.value
}

@Composable
private fun LockScreenOutlinedButton(label: String, onClick: () -> Unit, modifier: Modifier) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
        modifier = modifier.heightIn(min = 56.dp),
    ) { Text(label, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, maxLines = 1) }
}

/** 분이 바뀔 때마다 다시 그리는 지금 시각 */
@Composable
private fun currentMinute(): LocalDateTime {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay((60 - now.second) * 1_000L)
            now = LocalDateTime.now()
        }
    }
    return now
}

/** 잠금화면 큰 시계: 24시간제 "14:02", 12시간제 "2:02" */
internal fun lockScreenTimeText(now: LocalDateTime, is24Hour: Boolean): String =
    now.format(DateTimeFormatter.ofPattern(if (is24Hour) "H:mm" else "h:mm"))

/** 잠금화면 날짜: "11월 6일 금요일" */
internal fun lockScreenDateText(date: LocalDate): String =
    date.format(DateTimeFormatter.ofPattern("M월 d일 EEEE", Locale.KOREAN))
