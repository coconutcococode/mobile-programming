package com.bloom.data.repository

import android.content.Context
import com.bloom.core.model.ArrivalInfo
import com.bloom.core.model.ArrivalState
import com.bloom.core.model.Favorite
import com.bloom.core.model.GuideSession
import com.bloom.core.model.LatLng
import com.bloom.core.model.LocationFix
import com.bloom.core.model.Place
import com.bloom.core.model.PlaceCategory
import com.bloom.core.model.PlaceSearchCondition
import com.bloom.core.model.RouteCandidate
import com.bloom.core.model.Segment
import com.bloom.core.model.SubwayTarget
import com.bloom.core.model.TimetableItem
import com.bloom.core.model.UserAccount
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/*
 * 화면(ViewModel)은 이 인터페이스에만 의존한다.
 * 지금은 data/fake 의 가짜 구현이 연결되어 있고, 서버 API 가 확정되면 data/remote 구현으로 바꾼다(DataModule 한 곳만 수정).
 */

interface PlaceRepository {
    /** 자동완성 검색. 최대 10개(PlaceLimits.MAX_AUTOCOMPLETE). */
    suspend fun search(query: String, near: LatLng?): Result<List<Place>>

    /**
     * 장소 ID 로 장소 다시 찾기(S-09 재조회, 경로 후보의 목적지). 카카오에는 ID 단건 조회가 없어
     * [condition] 으로 다시 검색해 같은 ID 를 찾음(#14). 없으면 PlaceNotFoundException
     */
    suspend fun findPlace(placeId: String, condition: PlaceSearchCondition): Result<Place>

    /** 주변 장소(S-06). 반경 500m, 최대 10개. */
    suspend fun nearby(center: LatLng, category: PlaceCategory): Result<List<Place>>
}

interface RouteRepository {
    /** 경로 후보 검색(S-02). 재탐색도 이 함수를 현재 위치로 다시 부른다. */
    suspend fun searchRoutes(origin: LatLng, destination: Place): Result<List<RouteCandidate>>

    /** 마지막 검색 결과에서 후보 하나를 꺼낸다(메모리 보관만, NFR-11). 프로세스가 죽었으면 null. */
    fun findCandidate(candidateId: String): RouteCandidate?

    /** 보관 중인 경로 후보(출발지·경로선 좌표 포함)를 메모리에서 지운다. 안내 종료 시 호출(NFR-11). */
    fun clearCandidates()
}

interface TransitRepository {
    /** 승차 전 실시간 도착 정보(FR-03). 구간의 [Segment.transit] 이 대조에 성공한 경우에만 부른다. */
    suspend fun arrivals(segment: Segment): Result<ArrivalInfo>

    /** 지하철 시간표. 실시간이 없는 역(서울 밖)과 실시간 조회 연속 실패(S-04-4) 때 쓴다. */
    suspend fun timetable(target: SubwayTarget): Result<TimetableItem>
}

interface FavoriteRepository {
    /** 로그인 계정의 즐겨찾기. 비로그인이면 빈 목록. */
    fun observeFavorites(): Flow<List<Favorite>>
    /** [condition]: 장소를 고른 화면의 재검색 조건(#14). 장소 ID 와 함께 저장해 나중에 다시 찾을 때 사용 */
    suspend fun add(place: Place, alias: String, condition: PlaceSearchCondition): Result<Favorite>
    suspend fun rename(favoriteId: String, alias: String): Result<Unit>
    suspend fun delete(favoriteId: String): Result<Unit>

    /** 장소 정보 변경(S-07-4)에서 다시 고른 장소로 바꿈. 별칭은 그대로, 재검색 조건은 다시 고른 화면의 조건 */
    suspend fun replacePlace(favoriteId: String, place: Place, condition: PlaceSearchCondition): Result<Unit>

    /** 아직 서버에 보내지 못한 즐겨찾기(동기화 대기)를 서버에 보냄. 서버를 쓰지 않으면 할 일 없음 */
    suspend fun sync(): Result<Unit>

    /** 로그인 직후: 이 기기에 즐겨찾기가 없으면 서버 목록으로 복원(새 기기, 재설치, FR-08) 후 [sync] */
    suspend fun syncAfterSignIn(): Result<Unit>
}

interface AuthRepository {
    val currentUser: StateFlow<UserAccount?>

    /** Credential Manager 가 Activity Context 를 요구하므로 화면에서 context 를 넘긴다. */
    suspend fun signInWithGoogle(activityContext: Context): Result<UserAccount>
    suspend fun signOut()

    /** [uid] 계정의 Firebase ID Token. 그 계정이 로그인 중이 아니면 null(다른 계정 토큰을 돌려주지 않음) */
    suspend fun idToken(uid: String, forceRefresh: Boolean = false): String?
}

/**
 * 진행 중인 안내 상태 — 트랙 A(홈 배너 S-01-B1, 안내 시작 제한 S-03-B1)와
 * 트랙 B(S-04 화면, S-05 알림, GuideService)가 함께 쓰는 공용 계약.
 */
interface GuideSessionRepository {
    val session: StateFlow<GuideSession?>

    /** 안내 시작. 진행 중인 안내가 있으면 새 경로로 바꾼다(재탐색). */
    fun start(route: RouteCandidate)

    /** 위치 서비스가 받은 위치 → 단계 자동 전환 (분석서 표 2-1) */
    fun onLocation(fix: LocationFix)

    /** 시간으로 바뀌는 전환(지하철 추정·하차 완료 표시). 위치 서비스가 1초마다 부른다 */
    fun onTick()

    /** 버스 여러 대 구간의 승차 대기에서 탈 버스 고르기. 고를 수 없는 버스면 무시 */
    fun selectRoute(label: String)

    /** '승차' 버튼. 버스를 골랐으면 이후 단계 이름에 그 버스만 표시("272 이동 중") */
    fun board()

    /** '하차 완료' 버튼 */
    fun alight()

    /** '다음 단계' 버튼 */
    fun next()

    /** 단계 목록에서 특정 단계를 골라 이동 */
    fun moveToStep(index: Int)

    /** 지하철 현재 역 보정 — 승차역에서 지나온 역 수 (UC-01 A9) */
    fun correctStation(passedStops: Int)

    /** 실시간 도착 카드 상태를 바꾼다. 조회 대상이 아니면 null */
    fun updateArrival(arrival: ArrivalState?)

    /** '재탐색' — [from]에서 같은 목적지로 다시 검색해 가장 빠른 경로로 안내를 바꾼다(FR-06). 실패하면 false */
    suspend fun reroute(from: LatLng): Boolean

    /** 안내 종료 — 경로 데이터를 메모리에서 폐기한다(NFR-11). */
    fun end()
}
