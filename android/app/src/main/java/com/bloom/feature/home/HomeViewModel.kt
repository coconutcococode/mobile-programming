package com.bloom.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bloom.core.datastore.SettingsDataStore
import com.bloom.core.designsystem.UiState
import com.bloom.core.location.LocationTracker
import com.bloom.core.model.Favorite
import com.bloom.core.model.GuideSession
import com.bloom.core.model.LatLng
import com.bloom.core.model.Place
import com.bloom.core.model.PlaceSearchCondition
import com.bloom.core.model.RecentDestination
import com.bloom.core.network.NetworkMonitor
import com.bloom.core.network.toAppError
import com.bloom.data.repository.AuthRepository
import com.bloom.data.repository.FavoriteRepository
import com.bloom.data.repository.GuideSessionRepository
import com.bloom.data.repository.PlaceRepository
import com.bloom.data.repository.RecentDestinationRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val placeRepository: PlaceRepository,
    private val favoriteRepository: FavoriteRepository,
    private val locationTracker: LocationTracker,
    private val recentDestinationRepository: RecentDestinationRepository,
    authRepository: AuthRepository,
    guideSessionRepository: GuideSessionRepository,
    networkMonitor: NetworkMonitor,
    private val settingsDataStore: SettingsDataStore,
) : ViewModel() {

    /** S-01-B1 '안내 중' 배너 */
    val guideSession: StateFlow<GuideSession?> = guideSessionRepository.session

    val isLoggedIn: StateFlow<Boolean> = authRepository.currentUser
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val favorites: StateFlow<List<Favorite>> = favoriteRepository.observeFavorites()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 즐겨찾기에 있는 장소 ID. 최근 목적지 줄의 별을 채워 표시 */
    val favoritePlaceIds: StateFlow<Set<String>> = favoriteRepository.observeFavorites()
        .map { list -> list.mapTo(HashSet()) { it.placeId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** 시트의 최근 목적지(최신순, 최대 20개). 장소 ID와 사용자가 입력한 검색어만 있다 */
    val recents: StateFlow<List<RecentDestination>> = recentDestinationRepository.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * S-01-B2 이전 안내 중단: 기록이 있고 진행 중인 안내가 없을 때만 [다시 안내] 목적지. 앱 실행 직후 기기에서 읽어 1초 안에 표시.
     * 최근 목적지, 즐겨찾기를 처음 읽은 뒤에 계산해서 목록을 읽기 전에 눌러도 검색어가 빠지지 않음
     */
    val interruptedTarget: StateFlow<ResumeTarget?> = combine(
        settingsDataStore.interruptedGuidePlaceId,
        guideSession,
        recentDestinationRepository.observe(),
        favoriteRepository.observeFavorites(),
    ) { placeId, session, recents, favorites ->
        placeId?.takeIf { session == null }?.let { resumeTargetOf(it, recents, favorites) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 배너 닫기: 기록 삭제. [다시 안내]는 기록을 지우지 않음(경로 후보에서 돌아와도 배너 유지, 새 안내가 끝나면 삭제) */
    fun dismissInterrupted() {
        viewModelScope.launch { settingsDataStore.setInterruptedGuide(null) }
    }

    /** S-01-5 오프라인: 지도 대신 안내, 즐겨찾기 목록은 그대로 */
    val isOnline: StateFlow<Boolean> = networkMonitor.isOnline
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    /** 내 위치. 권한 전이거나 아직 못 받았으면 null → 지도는 서울시청 주변(S-01-0) */
    private val _myLocation = MutableStateFlow<LatLng?>(null)
    val myLocation: StateFlow<LatLng?> = _myLocation.asStateFlow()

    /** '현재 위치를 찾는 중…' 표시 */
    private val _locating = MutableStateFlow(false)
    val locating: StateFlow<Boolean> = _locating.asStateFlow()

    /** [내 위치 보기]를 누를 때마다 1씩 오른다. 위치 값이 그대로여도 지도가 내 위치로 돌아오게 하는 신호 */
    private val _recenterRequest = MutableStateFlow(0)
    val recenterRequest: StateFlow<Int> = _recenterRequest.asStateFlow()

    /** 지도 핀으로 연 장소 상세(S-09). null 이면 시트 닫힘, 여는 순간 불러오는 중(S-09-2) → 정상 또는 오류(S-09-4) */
    private val _selectedPlace = MutableStateFlow<UiState<Place>?>(null)
    val selectedPlace: StateFlow<UiState<Place>?> = _selectedPlace.asStateFlow()

    /** 시트를 연 핀의 장소 ID. 불러오는 동안에도 핀을 선택 상태로 표시하고 [다시 시도]에 사용 */
    private val _selectedPlaceId = MutableStateFlow<String?>(null)
    val selectedPlaceId: StateFlow<String?> = _selectedPlaceId.asStateFlow()

    private var placeLookupJob: Job? = null

    init {
        // 첫 실행에는 권한을 묻지 않는다(권한 요청 0건). 이미 허용된 경우에만 바로 내 위치로 이동.
        if (locationTracker.hasPreciseLocationPermission()) locate()
    }

    /** [내 위치 보기] — 권한 허용 후 호출. 위치를 못 받으면 서울시청 그대로 */
    fun locate() {
        viewModelScope.launch {
            _locating.value = true
            _myLocation.value = locationTracker.currentLocation() ?: _myLocation.value
            _recenterRequest.value++
            _locating.value = false
        }
    }

    fun hasLocationPermission(): Boolean = locationTracker.hasPreciseLocationPermission()

    /** 최근 목적지를 다시 고르면 목록 맨 위로 올린다(검색 화면과 같은 규칙) */
    fun reuseRecent(recent: RecentDestination) {
        viewModelScope.launch { recentDestinationRepository.save(recent.placeId, recent.query) }
    }

    /**
     * 최근 목적지로 연 장소 상세(S-09). null 이면 지도 핀으로 열었거나 닫힘.
     * 시트의 [길찾기]는 최근 목적지 흐름(목록 맨 위로 → 위치 권한 → S-02), [☆ 저장]은 그 검색어를 처음 이름 · 재검색 조건으로 쓴다
     */
    private val _sheetRecent = MutableStateFlow<RecentDestination?>(null)
    val sheetRecent: StateFlow<RecentDestination?> = _sheetRecent.asStateFlow()

    /** 지도 핀 탭 → S-09 시트. 이전 조회가 남아 있으면 취소해서 늦게 온 결과가 시트를 덮지 않게 한다. */
    fun onMapPlaceClick(placeId: String) {
        _sheetRecent.value = null
        _selectedPlaceId.value = placeId
        loadPlace(placeId, PlaceSearchCondition.None)
    }

    /** 최근 목적지 탭 → S-09 시트. 최근 목적지는 장소 ID 와 검색어만 있으므로 그 검색어로 장소를 다시 찾는다(#14) */
    fun onRecentClick(recent: RecentDestination) {
        _sheetRecent.value = recent
        _selectedPlaceId.value = null
        loadPlace(recent.placeId, recent.condition)
    }

    /** S-09-4 [다시 시도] */
    fun retryPlace() {
        val recent = _sheetRecent.value
        if (recent != null) {
            loadPlace(recent.placeId, recent.condition)
        } else {
            _selectedPlaceId.value?.let { loadPlace(it, PlaceSearchCondition.None) }
        }
    }

    private fun loadPlace(placeId: String, condition: PlaceSearchCondition) {
        placeLookupJob?.cancel()
        placeLookupJob = viewModelScope.launch {
            _selectedPlace.value = UiState.Loading
            _selectedPlace.value = placeRepository.findPlace(placeId, condition).fold(
                onSuccess = { UiState.Success(it) },
                onFailure = { UiState.Error(it.toAppError()) },
            )
        }
    }

    fun dismissPlace() {
        placeLookupJob?.cancel()
        placeLookupJob = null
        _selectedPlace.value = null
        _selectedPlaceId.value = null
        _sheetRecent.value = null
    }

    /** 즐겨찾기 저장 결과 안내(성공·실패). null 이면 배너 없음 */
    private val _saveMessage = MutableStateFlow<String?>(null)
    val saveMessage: StateFlow<String?> = _saveMessage.asStateFlow()

    /**
     * ☆를 누른 장소. 값이 있으면 이름 입력 창을 띄운다.
     * 화면 회전 때 화면(Composable)의 remember 값은 사라지지만 ViewModel 은 남으므로 여기에 둔다.
     */
    private val _savingPlace = MutableStateFlow<SavingPlace?>(null)
    val savingPlace: StateFlow<SavingPlace?> = _savingPlace.asStateFlow()

    /** 시트에서 [☆ 저장]. 최근 목적지로 연 시트면 그 검색어를 처음 이름 · 재검색 조건으로 쓴다(시트를 닫기 전에 부른다) */
    fun startSaving(place: Place) {
        val recent = _sheetRecent.value?.takeIf { it.placeId == place.id }
        _savingPlace.value = SavingPlace(
            place = place,
            condition = recent?.condition ?: PlaceSearchCondition.None,
            initialAlias = recent?.query.orEmpty(),
        )
    }

    fun cancelSaving() {
        _savingPlace.value = null
    }

    /**
     * [alias] 는 사용자가 저장 창에 직접 입력한 이름. 카카오 장소 이름은 저장하지 않는다(NFR-11).
     * 재검색 조건: 지도 예시 핀으로 연 시트는 없음(PlaceSearchCondition.None), 최근 목적지로 연 시트는 그 검색어
     */
    fun save(saving: SavingPlace, alias: String) {
        _savingPlace.value = null
        viewModelScope.launch {
            _saveMessage.value = favoriteRepository.add(saving.place, alias = alias, condition = saving.condition)
                .fold(onSuccess = { "즐겨찾기에 저장했어요" }, onFailure = { "저장하지 못했어요. 다시 시도해 주세요" })
        }
    }

    /** 최근 목적지 ☆를 누른 항목. 값이 있으면 이름 입력 창(처음 값은 그 검색어). ViewModel 에 둬서 화면 회전에도 유지 */
    private val _savingRecent = MutableStateFlow<RecentDestination?>(null)
    val savingRecent: StateFlow<RecentDestination?> = _savingRecent.asStateFlow()

    fun startSavingRecent(recent: RecentDestination) {
        if (recent.placeId in favoritePlaceIds.value) {
            _saveMessage.value = "이미 즐겨찾기에 있어요"
        } else {
            _savingRecent.value = recent
        }
    }

    fun cancelSavingRecent() {
        _savingRecent.value = null
    }

    /**
     * 최근 목적지는 장소 ID 와 사용자가 친 검색어만 있으므로(NFR-11) 그 검색어로 장소를 다시 찾아 저장한다(#14).
     * 재검색 조건도 같은 검색어 → 즐겨찾기에서 경로를 찾을 때도 같은 방법으로 다시 찾음
     */
    fun saveRecent(recent: RecentDestination, alias: String) {
        _savingRecent.value = null
        viewModelScope.launch {
            val condition = recent.condition
            _saveMessage.value = placeRepository.findPlace(recent.placeId, condition)
                .fold(
                    onSuccess = { place -> favoriteRepository.add(place, alias = alias, condition = condition) },
                    onFailure = { Result.failure(it) },
                )
                .fold(onSuccess = { "즐겨찾기에 저장했어요" }, onFailure = { "저장하지 못했어요. 다시 시도해 주세요" })
        }
    }

    fun dismissSaveMessage() {
        _saveMessage.value = null
    }
}

/** 즐겨찾기 이름 입력 창을 띄울 장소와 저장할 재검색 조건, 입력 칸의 처음 이름 */
data class SavingPlace(
    val place: Place,
    val condition: PlaceSearchCondition,
    val initialAlias: String,
)

/** 최근 목적지의 재검색 조건: 사용자가 친 검색어 */
private val RecentDestination.condition: PlaceSearchCondition get() = PlaceSearchCondition(query = query)
