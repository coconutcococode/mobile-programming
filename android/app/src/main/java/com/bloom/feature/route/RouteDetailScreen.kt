package com.bloom.feature.route

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.bloom.core.designsystem.component.BloomPrimaryButton
import com.bloom.core.designsystem.component.BloomTopBar
import com.bloom.core.designsystem.component.ErrorState
import com.bloom.core.designsystem.component.NoticeBanner
import com.bloom.core.designsystem.theme.BloomDimens
import com.bloom.core.designsystem.theme.BloomTheme
import com.bloom.core.map.KakaoMapView
import com.bloom.core.model.RouteCandidate
import com.bloom.core.navigation.RouteDetailRoute
import com.bloom.data.repository.AuthRepository
import com.bloom.data.repository.FavoriteRepository
import com.bloom.data.repository.GuideSessionRepository
import com.bloom.data.repository.RouteRepository
import com.bloom.feature.place.LoginRequiredDialog
import com.bloom.feature.place.SaveFavoriteDialog
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class RouteDetailViewModel internal constructor(
    route: RouteDetailRoute,
    routeRepository: RouteRepository,
    private val guideSessionRepository: GuideSessionRepository,
    private val favoriteRepository: FavoriteRepository,
    authRepository: AuthRepository,
) : ViewModel() {

    /** Hilt 가 쓰는 생성자. 화면 인자 읽기(toRoute)는 안드로이드 Bundle 이 필요해서, 단위 테스트는 인자를 바로 받는 생성자를 쓴다. */
    @Inject constructor(
        savedStateHandle: SavedStateHandle,
        routeRepository: RouteRepository,
        guideSessionRepository: GuideSessionRepository,
        favoriteRepository: FavoriteRepository,
        authRepository: AuthRepository,
    ) : this(savedStateHandle.toRoute<RouteDetailRoute>(), routeRepository, guideSessionRepository, favoriteRepository, authRepository)

    /** 경로는 메모리에만 있으므로 프로세스가 재시작되면 null 일 수 있다. */
    val candidate: RouteCandidate? = routeRepository.findCandidate(route.candidateId)

    /** 목적지를 고른 화면의 재검색 조건(#14). ☆ 저장 때 목적지와 함께 저장 */
    private val condition = route.condition

    /** ☆ 저장 창의 처음 이름: 사용자가 검색창에 직접 친 검색어만(NFR-11). 주변 · 지도 핀에서 왔으면 빈 칸 */
    val initialAlias: String = condition.query.orEmpty()

    val isLoggedIn: StateFlow<Boolean> = authRepository.currentUser
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, authRepository.currentUser.value != null)

    /** 목적지가 이미 즐겨찾기에 있으면 채운 별 */
    val isSaved: StateFlow<Boolean> = favoriteRepository.observeFavorites()
        .map { list -> candidate != null && list.any { it.placeId == candidate.destination.id } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** 저장 결과 안내(스낵바 한 번). 보여 준 뒤 [messageShown] */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun save(alias: String) {
        val place = candidate?.destination ?: return
        viewModelScope.launch {
            _message.value = favoriteRepository.add(place, alias = alias, condition = condition)
                .fold(onSuccess = { "즐겨찾기에 저장했어요" }, onFailure = { "저장하지 못했어요. 다시 시도해 주세요" })
        }
    }

    fun showAlreadySaved() {
        _message.value = "이미 즐겨찾기에 있어요"
    }

    fun messageShown() {
        _message.value = null
    }

    /** S-03-B1: 다른 안내가 진행 중이면 '안내 시작' 비활성 */
    val hasActiveGuide: StateFlow<Boolean> = guideSessionRepository.session
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, guideSessionRepository.session.value != null)

    fun startGuide(): Boolean {
        val route = candidate ?: return false
        if (guideSessionRepository.session.value != null) return false
        guideSessionRepository.start(route)
        return true
    }
}

/**
 * S-03 경로 상세. '안내 시작' 때 알림 권한이 없으면 먼저 묻는다(S-03-D1).
 * 상단 지도에 구간별 색 경로선. 상단 ☆: 목적지를 즐겨찾기에 저장(비로그인이면 로그인 안내 S-07-D3).
 */
@Composable
fun RouteDetailScreen(
    onBack: () -> Unit,
    onGuideStarted: () -> Unit,
    onOpenActiveGuide: () -> Unit,
    onLoginRequired: () -> Unit,
    viewModel: RouteDetailViewModel = hiltViewModel(),
) {
    val hasActiveGuide by viewModel.hasActiveGuide.collectAsStateWithLifecycle()
    val isLoggedIn by viewModel.isLoggedIn.collectAsStateWithLifecycle()
    val isSaved by viewModel.isSaved.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    // rememberSaveable: 이름 입력 중 화면을 돌려도 창이 남게
    var showSaveDialog by rememberSaveable { mutableStateOf(false) }
    var showLoginDialog by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            viewModel.messageShown()
        }
    }
    val candidate = viewModel.candidate
    val context = LocalContext.current
    val startGuide = { if (viewModel.startGuide()) onGuideStarted() }
    // S-03-D1: 허용·거절과 상관없이 안내는 시작한다. 거절하면 안내 화면 상단에 알림 꺼짐 배너(S-04-B1)
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { startGuide() }

    Scaffold(
        topBar = {
            BloomTopBar(
                title = "경로 상세",
                onBack = onBack,
                actions = {
                    if (candidate != null) {
                        IconButton(
                            onClick = {
                                when {
                                    !isLoggedIn -> showLoginDialog = true
                                    isSaved -> viewModel.showAlreadySaved()
                                    else -> showSaveDialog = true
                                }
                            },
                        ) {
                            Icon(
                                if (isSaved) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                contentDescription = if (isSaved) "즐겨찾기에 저장됨" else "즐겨찾기에 저장",
                                tint = if (isSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (candidate != null) {
                // 하단 고정 주 버튼 56dp (5.1 엄지 영역)
                BloomPrimaryButton(
                    text = "안내 시작",
                    enabled = !hasActiveGuide,
                    large = true,
                    onClick = {
                        if (needsNotificationPermission(context)) {
                            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            startGuide()
                        }
                    },
                    // 넓은 화면에서 최대 폭으로 줄어들 때 왼쪽에 쏠리지 않게 가운데에 둔다
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(BloomDimens.ScreenHorizontal)
                        .wrapContentWidth(Alignment.CenterHorizontally),
                )
            }
        },
    ) { padding ->
        if (candidate == null) {
            ErrorState(
                message = "경로 정보가 만료됐어요",
                description = "경로를 다시 검색해 주세요",
                actionLabel = "돌아가기",
                onAction = onBack,
                modifier = Modifier.padding(padding).padding(horizontal = BloomDimens.ScreenHorizontal),
            )
            return@Scaffold
        }
        // 화면이 낮으면(가로 모드·작은 창) 지도가 높이를 다 차지해 아래 정보가 안 보인다.
        // 지도는 남은 높이의 40%까지만 쓰고(지도 위를 끌면 스크롤이 아니라 지도가 움직이므로), 전체를 세로로 스크롤한다.
        // LazyColumn 은 지도가 화면 밖으로 나가면 지도를 해제했다 다시 만들어서 일반 스크롤을 쓴다(구간 수가 적어 부담 없음)
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val mapHeight = minOf(RouteMapHeight, maxHeight * RouteMapMaxHeightRatio)
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                RouteMap(candidate, Modifier.fillMaxWidth().height(mapHeight))
                RouteSummary(candidate, hasActiveGuide, onOpenActiveGuide)
            }
        }
    }

    if (showSaveDialog) {
        SaveFavoriteDialog(
            onSave = { alias -> showSaveDialog = false; viewModel.save(alias) },
            onDismiss = { showSaveDialog = false },
            initialAlias = viewModel.initialAlias,
        )
    }
    if (showLoginDialog) {
        LoginRequiredDialog(
            onLoginClick = { showLoginDialog = false; onLoginRequired() },
            onDismiss = { showLoginDialog = false },
        )
    }
}

/** 상단 지도: 구간별 색 경로선 + 출발점 + 목적지 핀, 처음 열 때 경로 전체가 보이게 맞춘다(UI 설계서 3.1 S-03). */
@Composable
private fun RouteMap(candidate: RouteCandidate, modifier: Modifier) {
    val segments = remember(candidate) { routeMapSegments(candidate) }
    val fitPoints = remember(candidate) { routeFitPoints(candidate) }
    val markers = remember(candidate) { listOf(routeDestinationMarker(candidate)) }
    KakaoMapView(
        center = remember(candidate) { routeCenter(candidate) },
        routeSegments = segments,
        fitPoints = fitPoints,
        markers = markers,
        myLocation = remember(candidate) { routeOrigin(candidate) }, // 출발 = 현재 위치(S-02 '출발 현재 위치')
        modifier = modifier,
    )
}

@Composable
private fun RouteSummary(candidate: RouteCandidate, hasActiveGuide: Boolean, onOpenActiveGuide: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = BloomDimens.ScreenHorizontal).padding(vertical = BloomDimens.CardGap),
        verticalArrangement = Arrangement.spacedBy(BloomDimens.CardGap),
    ) {
        if (hasActiveGuide) {
            NoticeBanner("이미 진행 중인 안내가 있어요", actionLabel = "진행 중인 안내 보기", onAction = onOpenActiveGuide)
        }
        Text("${candidate.totalMinutes}분 · ${candidate.arrivalTime} 도착", style = MaterialTheme.typography.titleLarge)
        Text(
            "환승 ${candidate.transferCount}회 · 도보 ${candidate.walkMeters}m",
            style = MaterialTheme.typography.bodySmall,
            color = BloomTheme.colors.textSecondary,
        )
        SegmentBar(candidate.segments)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            candidate.segments.forEach { seg ->
                Text("• ${seg.label} ${seg.durationMinutes}분  ${seg.startName} → ${seg.endName}", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** 지도 높이: 360×760dp 기준 화면 위쪽 약 1/3(UI 설계서 S-03) */
private val RouteMapHeight = 240.dp

/** 화면이 낮을 때 지도가 차지할 수 있는 최대 비율 */
private const val RouteMapMaxHeightRatio = 0.4f

/**
 * 안드로이드 13부터는 알림 권한이 있어야 잠금화면 안내(S-05)가 보인다.
 * 한 번 거절한 뒤에도 묻지만, 시스템이 더 묻지 않기로 한 상태면 창 없이 바로 결과가 와서 안내가 그대로 시작된다.
 */
private fun needsNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
