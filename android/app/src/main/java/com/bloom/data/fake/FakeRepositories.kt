package com.bloom.data.fake

import android.content.Context
import com.bloom.core.model.ArrivalInfo
import com.bloom.core.model.ArrivalSource
import com.bloom.core.model.ArrivalStatus
import com.bloom.core.model.ArrivalTarget
import com.bloom.core.model.Favorite
import com.bloom.core.model.LatLng
import com.bloom.core.model.Place
import com.bloom.core.model.PlaceCategory
import com.bloom.core.model.PlaceLimits
import com.bloom.core.model.PlaceNotFoundException
import com.bloom.core.model.PlaceSearchCondition
import com.bloom.core.model.RouteCandidate
import com.bloom.core.model.Segment
import com.bloom.core.model.SubwayTarget
import com.bloom.core.model.TimetableItem
import com.bloom.core.model.TransitDetail
import com.bloom.core.model.TransitMatchStatus
import com.bloom.core.model.TransitMode
import com.bloom.core.model.TransitStop
import com.bloom.core.model.UserAccount
import com.bloom.data.repository.AuthRepository
import com.bloom.data.repository.FavoriteRepository
import com.bloom.data.repository.PlaceRepository
import com.bloom.data.repository.RouteRepository
import com.bloom.data.repository.TransitRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import java.time.LocalTime
import java.time.OffsetDateTime
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** 로딩 스켈레톤이 보이도록 살짝 기다린다. */
private const val FAKE_LATENCY_MILLIS = 600L

@Singleton
class FakePlaceRepository @Inject constructor() : PlaceRepository {
    override suspend fun search(query: String, near: LatLng?): Result<List<Place>> {
        delay(FAKE_LATENCY_MILLIS)
        return Result.success(
            SamplePlaces.all.filter { it.name.contains(query.trim()) }.take(PlaceLimits.MAX_AUTOCOMPLETE),
        )
    }

    /** 예시 데이터는 항상 같은 목록이라 조건 없이 ID 로 찾음 */
    override suspend fun findPlace(placeId: String, condition: PlaceSearchCondition): Result<Place> {
        delay(FAKE_LATENCY_MILLIS)
        return SamplePlaces.all.firstOrNull { it.id == placeId }
            ?.let { Result.success(it) }
            ?: Result.failure(PlaceNotFoundException())
    }

    override suspend fun nearby(center: LatLng, category: PlaceCategory): Result<List<Place>> {
        delay(FAKE_LATENCY_MILLIS)
        return Result.success(SamplePlaces.all.filter { it.category == category }.sortedBy { it.distanceMeters })
    }
}

/** 가짜 경로선 좌표용 지점(신촌·홍대 일대 대략 위치). 실제 정류장 좌표가 아님. */
private object FakeStops {
    val EwhaStation = LatLng(37.5567, 126.9460)
    val SinchonStation = LatLng(37.5552, 126.9369)
    val HongikStation = LatLng(37.5572, 126.9245)
    val HapjeongStation = LatLng(37.5495, 126.9139)
    val SinchonOgeori = LatLng(37.5551, 126.9368)
    val SeogyoDong = LatLng(37.5530, 126.9215)
    val NearbyStop = LatLng(37.5585, 126.9405)
}

@Singleton
class FakeRouteRepository @Inject constructor() : RouteRepository {
    private var lastCandidates: List<RouteCandidate> = emptyList()

    override suspend fun searchRoutes(origin: LatLng, destination: Place): Result<List<RouteCandidate>> {
        delay(FAKE_LATENCY_MILLIS)
        val now = LocalTime.now().withSecond(0).withNano(0)
        val end = destination.location

        // 구간 좌표는 앞 구간의 마지막 점과 다음 구간의 첫 점이 이어지게 만든다.
        fun walk(min: Int, to: String, meters: Int, from: LatLng, toPos: LatLng) =
            Segment(TransitMode.WALK, min, "도보", "", to, distanceMeters = meters, path = listOf(from, toPos))

        // 2호선 이대 → 신촌 방면. 대상 ID는 가짜 값
        val line2Outer = SubwayTarget(lineId = "1002", stationId = "0241", patternId = "1002-OUTER")

        fun subway(min: Int, from: String, to: String, stops: List<Pair<String, LatLng>>, direction: String?) = Segment(
            TransitMode.SUBWAY, min, "2호선", from, to, stopCount = stops.size - 1,
            path = stops.map { it.second },
            startLocation = stops.first().second,
            endLocation = stops.last().second,
            directionLabel = direction,
            transit = TransitDetail(
                matchStatus = TransitMatchStatus.MATCHED,
                arrivalTarget = ArrivalTarget.Subway(line2Outer),
                timetableTarget = line2Outer,
                stops = stops.map { (name, pos) -> TransitStop(name, pos) },
            ),
        )

        fun bus(min: Int, label: String, from: String, to: String, stopCount: Int, path: List<LatLng>, direction: String?) = Segment(
            TransitMode.BUS, min, label, from, to, stopCount = stopCount,
            path = path,
            startLocation = path.first(),
            endLocation = path.last(),
            directionLabel = direction,
            transit = TransitDetail(
                matchStatus = TransitMatchStatus.MATCHED,
                arrivalTarget = ArrivalTarget.Bus(routeId = "fake-$label", stopId = "fake-$from", stopSequence = 1),
            ),
        )

        fun candidate(total: Int, transfers: Int, walkMeters: Int, segments: List<Segment>) = RouteCandidate(
            id = UUID.randomUUID().toString(),
            destination = destination,
            totalMinutes = total,
            arrivalTime = now.plusMinutes(total.toLong()),
            transferCount = transfers,
            walkMeters = walkMeters,
            segments = segments,
        )
        with(FakeStops) {
            lastCandidates = listOf(
                candidate(
                    18, 0, 780,
                    listOf(
                        walk(6, "이대역", 380, origin, EwhaStation),
                        subway(
                            6, "이대역", "홍대입구역",
                            listOf("이대역" to EwhaStation, "신촌역" to SinchonStation, "홍대입구역" to HongikStation),
                            direction = "신촌",
                        ),
                        walk(6, destination.name, 400, HongikStation, end),
                    ),
                ),
                candidate(
                    21, 0, 560,
                    listOf(
                        walk(3, "신촌오거리", 200, origin, SinchonOgeori),
                        bus(
                            12, "7612", "신촌오거리", "서교동", 5,
                            listOf(SinchonOgeori, LatLng(37.5545, 126.9300), SeogyoDong),
                            direction = "합정역",
                        ),
                        walk(6, destination.name, 360, SeogyoDong, end),
                    ),
                ),
                candidate(
                    24, 1, 470,
                    listOf(
                        walk(4, "이대역", 250, origin, EwhaStation),
                        subway(
                            9, "이대역", "합정역",
                            listOf(
                                "이대역" to EwhaStation, "신촌역" to SinchonStation,
                                "홍대입구역" to HongikStation, "합정역" to HapjeongStation,
                            ),
                            direction = "신촌",
                        ),
                        // 방면을 모르는 구간: 안내는 도착 정류장 이름으로 "서교동 방면"
                        bus(
                            8, "7016", "합정역", "서교동", 3,
                            listOf(HapjeongStation, LatLng(37.5510, 126.9175), SeogyoDong),
                            direction = null,
                        ),
                        walk(3, destination.name, 220, SeogyoDong, end),
                    ),
                ),
                candidate(
                    27, 0, 690,
                    listOf(
                        walk(5, "정류장", 300, origin, NearbyStop),
                        bus(
                            17, "7016", "정류장", "서교동", 9,
                            listOf(NearbyStop, LatLng(37.5560, 126.9330), LatLng(37.5545, 126.9260), SeogyoDong),
                            direction = null,
                        ),
                        walk(5, destination.name, 390, SeogyoDong, end),
                    ),
                ),
            )
        }
        return Result.success(lastCandidates)
    }

    override fun findCandidate(candidateId: String): RouteCandidate? =
        lastCandidates.firstOrNull { it.id == candidateId }

    override fun clearCandidates() {
        lastCandidates = emptyList()
    }
}

@Singleton
class FakeTransitRepository @Inject constructor() : TransitRepository {
    override suspend fun arrivals(segment: Segment): Result<ArrivalInfo> {
        delay(FAKE_LATENCY_MILLIS)
        return Result.success(
            ArrivalInfo(
                routeLabel = segment.label,
                firstMinutes = 2,
                secondMinutes = 7,
                baseTime = LocalTime.now().withSecond(0).withNano(0),
                status = ArrivalStatus.REALTIME,
                source = if (segment.mode == TransitMode.BUS) ArrivalSource.SEOUL_BUS else ArrivalSource.SEOUL_SUBWAY,
            ),
        )
    }

    /** 지금부터 3분 뒤 첫차, 5분 간격으로 2시간 */
    override suspend fun timetable(target: SubwayTarget): Result<TimetableItem> {
        delay(FAKE_LATENCY_MILLIS)
        val first = OffsetDateTime.now().withSecond(0).withNano(0).plusMinutes(3)
        return Result.success(
            TimetableItem(target = target, available = true, departures = List(24) { first.plusMinutes(5L * it) }),
        )
    }
}

@Singleton
class FakeAuthRepository @Inject constructor() : AuthRepository {
    private val _currentUser = MutableStateFlow<UserAccount?>(null)
    override val currentUser: StateFlow<UserAccount?> = _currentUser.asStateFlow()

    override suspend fun signInWithGoogle(activityContext: Context): Result<UserAccount> {
        delay(FAKE_LATENCY_MILLIS)
        val user = UserAccount(uid = "fake-uid", email = "test@example.com", displayName = "테스트 사용자")
        _currentUser.value = user
        return Result.success(user)
    }

    override suspend fun signOut() {
        _currentUser.value = null
    }

    override suspend fun idToken(uid: String, forceRefresh: Boolean): String? =
        if (_currentUser.value?.uid == uid) "fake-firebase-id-token" else null
}

@Singleton
class FakeFavoriteRepository @Inject constructor(
    private val authRepository: AuthRepository,
) : FavoriteRepository {
    private val favorites = MutableStateFlow(
        listOf(
            Favorite("fav-1", SamplePlaces.School.id, "학교", "홍익대학교", SamplePlaces.School.address),
            Favorite("fav-2", SamplePlaces.HongdaeStreet.id, "알바", "홍대 걷고싶은거리", SamplePlaces.HongdaeStreet.address),
            Favorite("fav-3", SamplePlaces.Culture.id, "동아리방", "연남 소극장", SamplePlaces.Culture.address),
        ),
    )

    override fun observeFavorites(): Flow<List<Favorite>> =
        combine(authRepository.currentUser, favorites) { user, list -> if (user == null) emptyList() else list }

    override suspend fun add(place: Place, alias: String, condition: PlaceSearchCondition): Result<Favorite> {
        if (authRepository.currentUser.value == null) return Result.failure(IllegalStateException("로그인이 필요해요"))
        // 검색어 자리에 카카오 장소 이름을 넣지 않는다(FR-05, NFR-11). 사용자가 직접 친 검색어가 없으면 비워 둔다.
        val stored = condition.forStorage()
        val favorite = Favorite(
            UUID.randomUUID().toString(), place.id, alias, searchKeyword = stored.query.orEmpty(), address = place.address,
            category = stored.category, center = stored.center,
        )
        favorites.update { it + favorite }
        return Result.success(favorite)
    }

    override suspend fun rename(favoriteId: String, alias: String): Result<Unit> {
        favorites.update { list -> list.map { if (it.id == favoriteId) it.copy(alias = alias) else it } }
        return Result.success(Unit)
    }

    override suspend fun delete(favoriteId: String): Result<Unit> {
        favorites.update { list -> list.filterNot { it.id == favoriteId } }
        return Result.success(Unit)
    }

    override suspend fun sync(): Result<Unit> = Result.success(Unit)

    override suspend fun syncAfterSignIn(): Result<Unit> = Result.success(Unit)

    override suspend fun replacePlace(favoriteId: String, place: Place, condition: PlaceSearchCondition): Result<Unit> {
        val stored = condition.forStorage()
        favorites.update { list ->
            list.map {
                if (it.id != favoriteId) it
                else it.copy(placeId = place.id, searchKeyword = stored.query.orEmpty(), category = stored.category, center = stored.center)
            }
        }
        return Result.success(Unit)
    }
}
