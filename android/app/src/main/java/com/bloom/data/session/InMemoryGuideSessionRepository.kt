package com.bloom.data.session

import com.bloom.core.guide.GuideClock
import com.bloom.core.guide.GuideEngine
import com.bloom.core.guide.GuideProgress
import com.bloom.core.model.ArrivalState
import com.bloom.core.model.GuideSession
import com.bloom.core.model.GuideStep
import com.bloom.core.model.GuideStepType
import com.bloom.core.model.LatLng
import com.bloom.core.model.LocationFix
import com.bloom.core.model.RouteCandidate
import com.bloom.core.model.RouteSortType
import com.bloom.core.model.sortedFor
import com.bloom.core.model.toGuideSteps
import com.bloom.data.repository.GuideSessionRepository
import com.bloom.data.repository.RouteRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 진행 중인 안내 1건. 단계 전환 규칙은 [GuideEngine]에 맡기고, 결과를 화면·알림이 바로 쓰는 [GuideSession]으로 펼쳐 낸다.
 * 경로 데이터는 디스크에 쓰지 않고 메모리에만 둔다(NFR-07·NFR-11).
 * 위치 서비스(백그라운드)와 화면·알림 버튼(메인)이 동시에 부를 수 있어 상태 변경은 한 번에 하나씩 한다.
 */
@Singleton
class InMemoryGuideSessionRepository @Inject constructor(
    private val routeRepository: RouteRepository,
    private val clock: GuideClock,
) : GuideSessionRepository {

    private val _session = MutableStateFlow<GuideSession?>(null)
    override val session: StateFlow<GuideSession?> = _session.asStateFlow()

    private var engine: GuideEngine? = null
    private var progress: GuideProgress? = null
    private val lock = Any()

    /** 안내를 시작·종료할 때마다 1씩 올린다. 재탐색 검색 중에 안내가 바뀌었는지 알아보는 데 쓴다. */
    private var generation = 0L

    /** 승차 대기 단계 번호 → 그 단계에서 '승차'를 누를 때 고른 버스. 단계 이름을 고른 버스로 바꿔 보여 준다 */
    private val boardedRoutes = mutableMapOf<Int, String>()

    /** 지금 승차 대기 단계에서 고른 버스(단계 번호와 함께). 다른 단계로 가면 쓰지 않는다 */
    private var selection: Pair<Int, String>? = null

    override fun start(route: RouteCandidate) = synchronized(lock) {
        // 새 경로로 재탐색하면 기존 안내 데이터를 교체한다.
        generation++
        boardedRoutes.clear()
        selection = null
        val newEngine = GuideEngine(route.toGuideSteps(), route.destination.location)
        engine = newEngine
        publish(route, newEngine, newEngine.start(clock.now()), arrival = null)
    }

    override fun onLocation(fix: LocationFix) = update { e, p -> e.onLocation(p, fix) }

    override fun onTick() = update { e, p -> e.onTick(p, clock.now()) }

    override fun selectRoute(label: String) = synchronized(lock) {
        val current = _session.value ?: return@synchronized
        if (label !in current.routeChoices) return@synchronized
        selection = current.currentStepIndex to label
        update { _, p -> p }
    }

    override fun board() = synchronized(lock) {
        val current = _session.value
        val chosen = selection?.takeIf { (index, _) -> index == current?.currentStepIndex }?.second
        if (current != null && chosen != null && current.routeChoices.isNotEmpty()) boardedRoutes[current.currentStepIndex] = chosen
        update { e, p -> e.onBoardPressed(p, clock.now()) }
    }

    override fun alight() = update { e, p -> e.onAlightPressed(p, clock.now()) }

    override fun next() = update { e, p -> e.onNextPressed(p, clock.now()) }

    override fun moveToStep(index: Int) = update { e, p -> e.moveTo(p, index, clock.now()) }

    override fun correctStation(passedStops: Int) = update { e, p -> e.onStationCorrected(p, passedStops, clock.now()) }

    override fun updateArrival(arrival: ArrivalState?) = synchronized(lock) {
        _session.value = _session.value?.copy(arrival = arrival)
    }

    override suspend fun reroute(from: LatLng): Boolean {
        val (destination, startedGeneration) = synchronized(lock) {
            val destination = _session.value?.route?.destination ?: return false
            destination to generation
        }
        val best = routeRepository.searchRoutes(from, destination).getOrNull()
            ?.sortedFor(RouteSortType.FASTEST)
            ?.firstOrNull()
        synchronized(lock) {
            // 검색하는 사이 안내가 끝났거나 다른 안내가 시작됐으면 이 결과는 버린다(새 안내를 옛 목적지로 덮어쓰지 않음).
            if (generation != startedGeneration) {
                // 안내가 끝난 뒤 검색이 후보를 다시 채웠을 수 있으므로 지운다(NFR-07). 새 안내가 있으면 그 안내가 후보를 관리한다.
                if (_session.value == null) routeRepository.clearCandidates()
                return false
            }
            if (best == null) return false
            start(best)
        }
        return true
    }

    /** 안내 화면·알림·도착 처리 모두 여기를 거치므로, 경로 후보도 이 한 곳에서 함께 지운다. */
    override fun end() = synchronized(lock) {
        generation++
        engine = null
        progress = null
        boardedRoutes.clear()
        selection = null
        _session.value = null
        routeRepository.clearCandidates()
    }

    private inline fun update(block: (GuideEngine, GuideProgress) -> GuideProgress) = synchronized(lock) {
        val e = engine ?: return@synchronized
        val p = progress ?: return@synchronized
        val current = _session.value ?: return@synchronized
        // 남은 정거장 등은 시간만 지나도 바뀌므로 매번 다시 펼친다. 값이 같으면 StateFlow 가 알아서 무시한다.
        publish(current.route, e, block(e, p), current.arrival)
    }

    private fun publish(route: RouteCandidate, e: GuideEngine, p: GuideProgress, arrival: ArrivalState?) {
        progress = p
        val now = clock.now()
        val steps = e.steps.withBoardedRoutes()
        _session.value = GuideSession(
            route = route,
            steps = steps,
            currentStepIndex = p.stepIndex,
            arrival = arrival,
            isOffRoute = p.isOffRoute,
            isLocationInaccurate = p.isLocationInaccurate,
            needsManualAdvance = e.needsManualAdvance(p),
            remainingStops = e.remainingStops(p, now),
            isAtAlightingStation = e.isAtAlightingStation(p, now),
            locationIntervalMillis = e.locationIntervalMillis(p),
            guideId = generation,
            selectedRoute = selectedRoute(steps, p.stepIndex),
        )
    }

    /** 승차 대기 화면에 보여 줄 고른 버스: 이번에 고른 버스, 없으면 전에 이 단계에서 타고 간 버스(뒤로 돌아온 경우) */
    private fun selectedRoute(steps: List<GuideStep>, stepIndex: Int): String? {
        val step = steps[stepIndex]
        if (step.type != GuideStepType.WAIT_BOARDING || step.segment?.routeChoices.isNullOrEmpty()) return null
        return selection?.takeIf { it.first == stepIndex }?.second ?: boardedRoutes[stepIndex]
    }

    /** 버스 여러 대 구간에서 탄 버스를 골랐으면 그 구간 단계 이름의 "272 · 171 · 710"을 고른 버스로 바꾼다 */
    private fun List<GuideStep>.withBoardedRoutes(): List<GuideStep> {
        if (boardedRoutes.isEmpty()) return this
        val boardedSegments = boardedRoutes.mapNotNull { (index, label) -> getOrNull(index)?.segment?.let { it to label } }
        return map { step ->
            val label = boardedSegments.firstOrNull { (segment, _) -> segment === step.segment }?.second ?: return@map step
            step.copy(title = step.title.replace(step.segment!!.label, label))
        }
    }
}
