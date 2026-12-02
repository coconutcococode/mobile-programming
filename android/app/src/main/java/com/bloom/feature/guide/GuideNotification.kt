package com.bloom.feature.guide

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import com.bloom.R
import com.bloom.core.model.GuideSession
import com.bloom.core.model.GuideStepType
import com.bloom.core.model.TransitMode

/**
 * S-05 잠금화면 진행 중 알림. 잠금 해제 없이 단계 버튼(승차·하차 완료·다음 단계·재탐색·종료)을 누를 수 있다.
 * 알림을 누르면 잠금화면 위에 안내 화면([GuideLockScreenActivity])이 뜨고, 위로 밀면 잠금을 풀고 안내 진행 화면(S-04)으로 간다.
 * 모양은 UI 설계서 시안대로 직접 그린다(펼침: 제목, 안내, 도착 정보 칸, 단계 버튼 / 접힘: 제목 + 한 줄).
 * 머리글(앱 이름, 도착 예정 · 단계)은 시스템이 그린다. 제목 · 본문도 같이 넣어 화면 읽기 · 기본 모양으로 보이는 곳에서 쓰인다.
 */
object GuideNotification {
    /**
     * 처음에는 IMPORTANCE_LOW 채널(guide_progress)이었는데, 낮은 중요도는 '무음' 칸에 접힌 채로 들어가 버튼이 안 보이고
     * 많은 기기에서 잠금화면에 무음 알림을 숨긴다. 채널 중요도는 만든 뒤 바꿀 수 없어 새 ID로 다시 만든다.
     */
    const val CHANNEL_ID = "guide_navigation"
    private const val OLD_CHANNEL_ID = "guide_progress"
    const val NOTIFICATION_ID = 1001

    /** 알림에 보이는 버튼은 최대 3개라 단계 버튼 2개 + 종료로 맞춘다. */
    private const val MAX_STEP_ACTIONS = 2

    fun createChannel(context: Context) {
        // 기본 중요도: 잠금화면·알림 칸에 펼쳐진 채로 보인다. 소리·진동은 끄고(하차 진동은 앱이 직접, FR-07) 단계마다 울리지 않게 한다.
        val channel = NotificationChannel(CHANNEL_ID, "길안내 진행", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "진행 중인 길안내를 잠금화면에 표시합니다"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.deleteNotificationChannel(OLD_CHANNEL_ID)
        manager.createNotificationChannel(channel)
    }

    fun build(context: Context, session: GuideSession?): Notification {
        // 알림을 누르면 잠금을 풀지 않고 잠금화면 위에 안내 화면(S-05)이 뜬다. 거기서 위로 밀면 잠금 해제 후 S-04
        val openLockScreen = lockScreenIntent(context)
        val content = session?.let(::content)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_guide)
            .setContentTitle(content?.title ?: "길안내 준비 중")
            .setContentText(session?.let(::contentText).orEmpty())
            .setSubText(content?.header)
            .setContentIntent(openLockScreen)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

        if (content != null) {
            // 단계 버튼은 펼친 알림 안에 있으므로 시스템 버튼(addAction)은 붙이지 않는다(같은 버튼이 두 줄로 보이지 않게)
            builder.setStyle(NotificationCompat.DecoratedCustomViewStyle())
                .setCustomContentView(smallView(context, content))
                .setCustomBigContentView(bigView(context, content))
        }
        return builder.build()
    }

    /** 알림에 그릴 값. 화면(RemoteViews)과 나눠 단위 테스트한다 */
    internal data class Content(
        val title: String,
        /** 방면 · 하차 안내 또는 지금 알려야 할 상황(경로 이탈 등) */
        val detail: String,
        /** 도착 정보 칸 본문. 승차 전 단계가 아니면 null(칸을 숨김) */
        val arrivalMain: String?,
        /** 도착 정보 칸 오른쪽 "14:02 기준" */
        val arrivalBaseTime: String?,
        /** 접힌 알림 둘째 줄: 도착 정보(기준 시각 포함), 없으면 안내 */
        val collapsedLine: String,
        val header: String,
        /** 채운 버튼(첫 단계 버튼), 테두리 버튼(둘째 단계 버튼). 없으면 null. '종료'는 항상 */
        val primaryAction: Pair<String, String>?,
        val secondaryAction: Pair<String, String>?,
        /** 버스 여러 대 구간의 승차 대기면 버스별 카드(잠금화면 안내 화면에서 고름). 아니면 null */
        val routeChoices: RouteChoiceSection? = null,
        val selectedRoute: String? = null,
    )

    internal fun content(session: GuideSession): Content {
        val actions = stepActions(session).take(MAX_STEP_ACTIONS)
        val detail = statusText(session)
        return Content(
            title = session.currentStep.title,
            detail = detail,
            arrivalMain = session.arrival?.let(::arrivalNotificationMain),
            arrivalBaseTime = session.arrival?.let(::arrivalNotificationBaseTime),
            collapsedLine = session.arrival?.let(::arrivalNotificationLine) ?: detail,
            header = "도착 예정 ${session.route.arrivalTime} · ${session.currentStepIndex + 1} / ${session.steps.size}단계",
            primaryAction = actions.getOrNull(0),
            secondaryAction = actions.getOrNull(1),
            routeChoices = routeChoiceSection(session),
            selectedRoute = session.selectedRoute,
        )
    }

    private fun smallView(context: Context, content: Content) =
        RemoteViews(context.packageName, R.layout.notification_guide_small).apply {
            setTextViewText(R.id.notif_title, content.title)
            setTextViewText(R.id.notif_line, content.collapsedLine)
        }

    private fun bigView(context: Context, content: Content) =
        RemoteViews(context.packageName, R.layout.notification_guide_big).apply {
            setTextViewText(R.id.notif_title, content.title)
            setTextViewText(R.id.notif_detail, content.detail)
            setViewVisibility(R.id.notif_detail, if (content.detail.isEmpty()) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.notif_arrival, if (content.arrivalMain == null) View.GONE else View.VISIBLE)
            setTextViewText(R.id.notif_arrival_main, content.arrivalMain.orEmpty())
            setTextViewText(R.id.notif_arrival_base, content.arrivalBaseTime.orEmpty())
            setViewVisibility(R.id.notif_arrival_base, if (content.arrivalBaseTime == null) View.GONE else View.VISIBLE)
            bindButton(context, R.id.notif_button_primary, content.primaryAction)
            bindButton(context, R.id.notif_button_secondary, content.secondaryAction)
            bindButton(context, R.id.notif_button_end, "종료" to GuideService.ACTION_END)
        }

    private fun RemoteViews.bindButton(context: Context, viewId: Int, action: Pair<String, String>?) {
        if (action == null) {
            setViewVisibility(viewId, View.GONE)
            return
        }
        setViewVisibility(viewId, View.VISIBLE)
        setTextViewText(viewId, action.first)
        setOnClickPendingIntent(viewId, if (action.second == ACTION_CHOOSE_ROUTE) lockScreenIntent(context) else serviceIntent(context, action.second))
    }

    /** 잠금화면 안내 화면(S-05) 열기: 알림을 누를 때, 알림에서 '버스 고르기'를 누를 때 */
    private fun lockScreenIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, GuideLockScreenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** 알림의 '버스 고르기': 서비스가 아니라 잠금화면 안내 화면을 연다 */
    internal const val ACTION_CHOOSE_ROUTE = "com.bloom.guide.CHOOSE_ROUTE"

    /** 알림 본문: 단계 안내 + 실시간 도착 정보(FR-03, 승차 전 단계에서만). */
    internal fun contentText(session: GuideSession): String =
        listOfNotNull(statusText(session), session.arrival?.let(::arrivalNotificationLine))
            .filter { it.isNotEmpty() }
            .joinToString(" · ")

    /** 지금 상황에서 가장 먼저 알려야 할 한 줄 (S-05). */
    internal fun statusText(session: GuideSession): String {
        val step = session.currentStep
        val segment = step.segment
        val unit = if (segment?.mode == TransitMode.SUBWAY) "개 역" else "정거장"
        return when {
            session.isOffRoute -> "경로를 벗어났습니다"
            session.isLocationInaccurate -> "위치가 부정확합니다 · '다음 단계'로 넘길 수 있어요"
            session.isAtAlightingStation && segment != null -> "${segment.endName}에서 내리세요"
            step.type == GuideStepType.RIDING && session.remainingStops != null -> "남은 ${session.remainingStops}$unit"
            else -> step.detail
        }
    }

    /** 단계 버튼. 앞에 있을수록 먼저 보인다. */
    internal fun stepActions(session: GuideSession): List<Pair<String, String>> = buildList {
        if (session.isOffRoute) add("재탐색" to GuideService.ACTION_REROUTE)
        when (session.currentStep.type) {
            // 버스 여러 대 구간은 탈 버스를 골라야 승차할 수 있다. 알림에서는 고를 수 없어 잠금화면 안내 화면을 연다(#82)
            GuideStepType.WAIT_BOARDING ->
                add(if (session.needsRouteChoice) "버스 고르기" to ACTION_CHOOSE_ROUTE else "승차" to GuideService.ACTION_BOARD)
            GuideStepType.WAIT_ALIGHTING -> add("하차 완료" to GuideService.ACTION_ALIGHT)
            else -> Unit
        }
        if (session.showNextButton && !session.isLastStep) add("다음 단계" to GuideService.ACTION_NEXT)
    }

    private fun serviceIntent(context: Context, action: String): PendingIntent = PendingIntent.getService(
        context,
        action.hashCode(),
        Intent(context, GuideService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
