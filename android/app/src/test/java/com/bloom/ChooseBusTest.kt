package com.bloom

import com.bloom.core.guide.GuideClock
import com.bloom.core.model.ArrivalInfo
import com.bloom.core.model.ArrivalSource
import com.bloom.core.model.ArrivalState
import com.bloom.core.model.ArrivalStatus
import com.bloom.core.model.GuideStepType
import com.bloom.core.model.LatLng
import com.bloom.core.model.Place
import com.bloom.core.model.RouteArrival
import com.bloom.core.model.RouteCandidate
import com.bloom.core.model.Segment
import com.bloom.core.model.TransitMode
import com.bloom.data.repository.RouteRepository
import com.bloom.data.session.InMemoryGuideSessionRepository
import com.bloom.feature.guide.GuideNotification
import com.bloom.feature.guide.GuideService
import com.bloom.feature.guide.RouteChoiceText
import com.bloom.feature.guide.primaryHint
import com.bloom.feature.guide.routeChoiceSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

/** 버스 여러 대 구간(#82): 버스별 카드로 탈 버스를 고르고 승차하면 이후 단계에 그 버스만 보인다. */
class ChooseBusTest {

    private val a = LatLng(37.58, 127.01)
    private val b = LatLng(37.59, 127.02)
    private val multiBus = Segment(TransitMode.BUS, 15, "272 · 171 · 710", "삼선교.한성대학교", "덕성여중고", stopCount = 4, path = listOf(a, b))
    private val route = RouteCandidate("r", Place("p", "경복궁", "주소", b), 20, LocalTime.NOON, 0, 300, listOf(multiBus))

    private object NoRoutes : RouteRepository {
        override suspend fun searchRoutes(origin: LatLng, destination: Place) = Result.success(emptyList<RouteCandidate>())
        override fun findCandidate(candidateId: String): RouteCandidate? = null
        override fun clearCandidates() = Unit
    }

    private val repo = InMemoryGuideSessionRepository(NoRoutes, GuideClock { 0L })

    private fun waitBoarding() {
        repo.start(route)
        val index = repo.session.value!!.steps.indexOfFirst { it.type == GuideStepType.WAIT_BOARDING }
        repo.moveToStep(index)
    }

    @Test
    fun `구간 이름에서 고를 버스를 나눈다`() {
        assertEquals(listOf("272", "171", "710"), multiBus.routeChoices)
        assertEquals(emptyList<String>(), multiBus.copy(label = "성북02").routeChoices)
        assertEquals(emptyList<String>(), multiBus.copy(mode = TransitMode.SUBWAY, label = "2호선 · 급행").routeChoices)
    }

    @Test
    fun `버스를 고르기 전에는 승차할 수 없고 알림에는 버스 고르기 버튼이 나온다`() {
        waitBoarding()
        val s = repo.session.value!!
        assertTrue(s.needsRouteChoice)
        assertEquals("탈 버스를 먼저 골라 주세요", primaryHint(s))
        assertEquals("버스 고르기" to GuideNotification.ACTION_CHOOSE_ROUTE, GuideNotification.stepActions(s).first())

        repo.selectRoute("999") // 이 구간에 없는 버스는 무시
        assertNull(repo.session.value!!.selectedRoute)

        repo.selectRoute("171")
        val chosen = repo.session.value!!
        assertFalse(chosen.needsRouteChoice)
        assertEquals("171", chosen.selectedRoute)
        assertEquals("171 버스에 탔다면 눌러 주세요", primaryHint(chosen))
        assertEquals("승차" to GuideService.ACTION_BOARD, GuideNotification.stepActions(chosen).first())
    }

    @Test
    fun `고른 버스로 승차하면 이후 단계 이름에 그 버스만 보인다`() {
        waitBoarding()
        repo.selectRoute("710")
        repo.board()

        val s = repo.session.value!!
        assertEquals(GuideStepType.RIDING, s.currentStep.type)
        assertEquals("710 이동 중", s.currentStep.title)
        assertEquals("삼선교.한성대학교에서 710 승차", s.steps.first { it.type == GuideStepType.WAIT_BOARDING }.title)
        assertNull(s.selectedRoute) // 승차 대기가 아니면 고를 것이 없음
    }

    @Test
    fun `고르지 않고 다음 단계로 넘기면 구간 이름을 그대로 둔다`() {
        waitBoarding()
        repo.next()
        assertEquals("272 · 171 · 710 이동 중", repo.session.value!!.currentStep.title)
    }

    @Test
    fun `버스별 카드는 먼저 오는 순이고 정보 없는 버스는 뒤에 둔다`() {
        waitBoarding()
        val info = ArrivalInfo(
            routeLabel = "171", firstMinutes = 3, secondMinutes = 15, baseTime = LocalTime.of(14, 2),
            status = ArrivalStatus.REALTIME, source = ArrivalSource.SEOUL_BUS,
            routes = listOf(RouteArrival("171", 3, 15), RouteArrival("272", null, null)),
        )
        repo.updateArrival(ArrivalState.Live(info))
        val section = routeChoiceSection(repo.session.value!!)!!
        assertEquals("14:02 기준", section.baseTime)
        assertEquals(
            listOf(
                RouteChoiceText("171", "3분 후 · 다음 15분 후"),
                RouteChoiceText("272", "도착 예정 없음"),
                RouteChoiceText("710", "실시간 정보 없음"),
            ),
            section.choices,
        )
        assertEquals("서울특별시", section.source)
    }

    @Test
    fun `도착 정보를 못 받는 구간도 버스 카드는 보여 준다`() {
        waitBoarding()
        repo.updateArrival(ArrivalState.Unavailable(ArrivalStatus.MATCH_FAILED))
        val section = routeChoiceSection(repo.session.value!!)!!
        assertNull(section.baseTime)
        assertEquals(listOf("272", "171", "710"), section.choices.map { it.label })
        assertTrue(section.choices.all { it.arrival == "실시간 정보 없음" })

        repo.updateArrival(null) // 승차 지점에서 멀면 도착 줄 없이 버스만
        assertTrue(routeChoiceSection(repo.session.value!!)!!.choices.all { it.arrival == null })
    }
}
