package com.bloom

import android.app.Application
import android.util.Log
import com.bloom.core.network.NetworkMonitor
import com.bloom.data.repository.FavoriteRepository
import com.bloom.feature.guide.GuideNotification
import com.bloom.feature.home.InterruptedGuideTracker
import com.kakao.vectormap.KakaoMapSdk
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class BloomApplication : Application() {

    // @Inject lateinit: Hilt 가 super.onCreate() 안에서 값을 채워 넣는 필드
    @Inject lateinit var interruptedGuideTracker: InterruptedGuideTracker
    @Inject lateinit var networkMonitor: NetworkMonitor
    @Inject lateinit var favoriteRepository: FavoriteRepository

    /** 앱이 살아 있는 동안 계속 도는 작업용(화면이 닫혀도 멈추지 않음) */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        interruptedGuideTracker.start() // S-01-B2 안내 시작, 종료 기록
        // 인터넷이 다시 연결되면 어느 화면에 있든 동기화 대기 즐겨찾기를 서버로 보냄(NFR-05: 연결되면 10초 안에 전송)
        appScope.launch {
            networkMonitor.isOnline.distinctUntilChanged().filter { it }.collect { favoriteRepository.sync() }
        }
        GuideNotification.createChannel(this)
        // 키가 없으면(local.properties 미설정) 지도만 안 뜨고 나머지는 동작한다.
        if (BuildConfig.KAKAO_NATIVE_APP_KEY.isNotBlank()) {
            KakaoMapSdk.init(this, BuildConfig.KAKAO_NATIVE_APP_KEY)
            // 개발 중에만: 카카오 콘솔(플랫폼 키 → Android 앱 정보)에 등록할 키 해시를 Logcat 에 출력(검색어 KeyHash)
            if (BuildConfig.DEBUG) Log.d("KeyHash", KakaoMapSdk.INSTANCE.hashKey)
        }
    }
}
