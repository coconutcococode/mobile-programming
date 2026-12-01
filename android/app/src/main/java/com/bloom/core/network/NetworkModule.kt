package com.bloom.core.network

import com.bloom.BuildConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

/** 인증이 필요한 API 에 붙일 Firebase ID Token 을 꺼내 준다. 로그인 전이면 null. */
fun interface AuthTokenProvider {
    /** [forceRefresh] 가 참이면 저장된 토큰 대신 Firebase 에서 새 토큰을 받음(만료 대응) */
    suspend fun token(forceRefresh: Boolean): String?
}

/** 토큰이 있으면 `Authorization: Bearer <Firebase ID Token>` 헤더를 붙인다. */
class AuthInterceptor(private val tokenProvider: AuthTokenProvider) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val token = runBlocking { tokenProvider.token(forceRefresh = false) }
        val request = if (token != null) {
            chain.request().newBuilder().header("Authorization", "Bearer $token").build()
        } else {
            chain.request()
        }
        return chain.proceed(request)
    }
}

/**
 * 토큰을 붙인 요청이 401(토큰 만료 등)이면 Firebase 에서 새 토큰을 받아 1회만 다시 요청.
 * Authenticator: OkHttp 가 401 응답을 받으면 자동으로 불러 주는 부품. null 을 돌려주면 다시 요청하지 않고 401 을 그대로 전달.
 * 다시 보낸 요청도 401 이면 화면에는 로그인 필요 안내(AppError.Unauthorized)
 */
class TokenRefreshAuthenticator(private val tokenProvider: AuthTokenProvider) : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        val sent = response.request.header("Authorization") ?: return null
        // 이미 한 번 다시 보낸 요청이면 반복하지 않음
        if (response.priorResponse != null) return null
        val fresh = runBlocking { tokenProvider.token(forceRefresh = true) } ?: return null
        if (sent == "Bearer $fresh") return null
        return response.request.newBuilder().header("Authorization", "Bearer $fresh").build()
    }
}

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    /** 서버 요청 1회의 최대 대기 시간(초, NFR-06) */
    const val SERVER_TIMEOUT_SECONDS = 3L

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(tokenProvider: AuthTokenProvider): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(AuthInterceptor(tokenProvider))
            .authenticator(TokenRefreshAuthenticator(tokenProvider))
            .apply {
                if (BuildConfig.DEBUG) {
                    // BODY 로 올리지 말 것: 요청·응답에 위치 좌표가 들어간다(NFR-10).
                    addInterceptor(HttpLoggingInterceptor().apply { level = HttpLoggingInterceptor.Level.BASIC })
                }
            }
            // NFR-06: 서버 응답이 3초를 넘으면 실패로 보고 화면의 대체 동작(다시 시도, 카카오맵 연결 등)으로 전환.
            // callTimeout 은 연결부터 응답 본문을 다 받을 때까지 전체 시간 제한
            .callTimeout(SERVER_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()

    @Provides
    @Singleton
    fun provideRetrofit(client: OkHttpClient, json: Json): Retrofit =
        Retrofit.Builder()
            .baseUrl(BuildConfig.API_BASE_URL)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()

    @Provides
    @Singleton
    fun provideBloomApi(retrofit: Retrofit): BloomApi = retrofit.create(BloomApi::class.java)
}
