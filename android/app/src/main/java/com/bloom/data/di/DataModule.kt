package com.bloom.data.di

import android.content.Context
import com.bloom.BuildConfig
import com.bloom.core.network.AuthTokenProvider
import com.bloom.data.fake.FakeAuthRepository
import com.bloom.data.fake.FakePlaceRepository
import com.bloom.data.fake.FakeRouteRepository
import com.bloom.data.fake.FakeTransitRepository
import com.bloom.data.local.RoomFavoriteRepository
import com.bloom.data.local.RoomRecentDestinationRepository
import com.bloom.core.network.BloomApi
import com.bloom.data.remote.BloomSession
import com.bloom.data.remote.FavoriteSync
import com.bloom.data.remote.FirebaseAuthRepository
import com.bloom.data.remote.RemotePlaceRepository
import com.bloom.data.remote.RemoteRouteRepository
import com.bloom.data.remote.RemoteTransitRepository
import com.bloom.data.repository.AuthRepository
import com.bloom.data.repository.FavoriteRepository
import com.bloom.data.repository.GuideSessionRepository
import com.bloom.data.repository.PlaceRepository
import com.bloom.data.repository.RecentDestinationRepository
import com.bloom.data.repository.RouteRepository
import com.bloom.data.repository.TransitRepository
import com.bloom.data.session.InMemoryGuideSessionRepository
import com.google.firebase.FirebaseApp
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Provider
import javax.inject.Singleton

/**
 * 저장소 구현 연결. 서버 API 가 준비되면 Fake* 를 실제 구현(data/remote)으로 하나씩 바꾼다.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class DataModule {

    @Binds
    abstract fun bindFavoriteRepository(impl: RoomFavoriteRepository): FavoriteRepository

    @Binds
    abstract fun bindRecentDestinationRepository(impl: RoomRecentDestinationRepository): RecentDestinationRepository

    @Binds
    abstract fun bindGuideSessionRepository(impl: InMemoryGuideSessionRepository): GuideSessionRepository

    companion object {
        /**
         * google-services.json 이 있으면 Firebase 가 앱 시작 때 자동 초기화되어 실제 Google 로그인,
         * 없으면(CI, 설정 파일을 아직 받지 않은 컴퓨터) 가짜 로그인. Provider: 고른 쪽 하나만 생성
         */
        @Provides
        @Singleton
        fun provideAuthRepository(
            @ApplicationContext context: Context,
            firebase: Provider<FirebaseAuthRepository>,
            fake: Provider<FakeAuthRepository>,
        ): AuthRepository = if (FirebaseApp.getApps(context).isNotEmpty()) firebase.get() else fake.get()

        /**
         * BuildConfig.USE_SERVER_API(local.properties 의 USE_SERVER_API)가 참이면 서버, 아니면 가짜 데이터.
         * 서버가 배포되기 전에도 가짜 데이터로 모든 화면을 시연할 수 있게 기본값은 가짜
         */
        @Provides
        @Singleton
        fun providePlaceRepository(
            remote: Provider<RemotePlaceRepository>,
            fake: Provider<FakePlaceRepository>,
        ): PlaceRepository = if (BuildConfig.USE_SERVER_API) remote.get() else fake.get()

        /** 경로 후보(N01). 장소와 같이 USE_SERVER_API 로 서버와 가짜 데이터를 고름 */
        @Provides
        @Singleton
        fun provideRouteRepository(
            remote: Provider<RemoteRouteRepository>,
            fake: Provider<FakeRouteRepository>,
        ): RouteRepository = if (BuildConfig.USE_SERVER_API) remote.get() else fake.get()

        /** 실시간 도착(T01) · 지하철 시간표(T02) */
        @Provides
        @Singleton
        fun provideTransitRepository(
            remote: Provider<RemoteTransitRepository>,
            fake: Provider<FakeTransitRepository>,
        ): TransitRepository = if (BuildConfig.USE_SERVER_API) remote.get() else fake.get()

        /** 회원 API 에 붙일 Bloom 액세스 토큰(A01 로 교환) */
        @Provides
        fun provideAuthTokenProvider(session: BloomSession): AuthTokenProvider = session

        /** 즐겨찾기 서버 저장(F01, F02). 서버를 쓰지 않으면(null) 기기에만 저장 */
        @Provides
        @Singleton
        fun provideFavoriteSync(api: Provider<BloomApi>): FavoriteSync =
            FavoriteSync(if (BuildConfig.USE_SERVER_API) api.get() else null)
    }
}
