package com.bloom.core.network

import android.util.Log
import com.bloom.BuildConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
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

/**
 * 토큰을 최대 [timeoutMillis] 동안만 기다림. OkHttp 의 요청 제한 시간(callTimeout)은 이 대기를 멈추지 못해서,
 * Firebase 응답이 늦으면 요청 전체가 3초를 넘겨 멈출 수 있음(NFR-06). 시간이 지나면 null(토큰 없음).
 * runBlocking: 일반 함수(OkHttp 의 Interceptor)에서 suspend 함수를 끝날 때까지 기다리는 연결 부분
 */
internal fun AuthTokenProvider.tokenWithin(
    forceRefresh: Boolean,
    timeoutMillis: Long = NetworkModule.SERVER_TIMEOUT_SECONDS * 1_000,
): String? = runBlocking { withTimeoutOrNull(timeoutMillis) { token(forceRefresh) } }

/**
 * 디버그 로그용. URL 의 ? 뒤(검색어, 위도, 경도)를 지워 사용자 위치와 검색 내용이 로그에 남지 않게 함(NFR-10).
 * 서버로 보내는 요청은 그대로
 */
internal fun redactQuery(logLine: String): String = logLine.replace(Regex("\\?[^\\s]*"), "")

/** 토큰이 있으면 `Authorization: Bearer <Firebase ID Token>` 헤더를 붙인다. */
class AuthInterceptor(private val tokenProvider: AuthTokenProvider) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val token = tokenProvider.tokenWithin(forceRefresh = false)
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
        // 이미 401 로 한 번 다시 보낸 요청이면 반복하지 않음. priorResponse 에는 리다이렉트(3xx)도 들어 있어 401 만 셈
        if (generateSequence(response.priorResponse) { it.priorResponse }.any { it.code == 401 }) return null
        val fresh = tokenProvider.tokenWithin(forceRefresh = true) ?: return null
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
                    // BASIC 도 URL 전체(검색어, 좌표 쿼리)를 찍어서 ? 뒤를 지운 뒤 기록
                    val logger = HttpLoggingInterceptor { line -> Log.i("BloomHttp", redactQuery(line)) }
                    addInterceptor(logger.apply { level = HttpLoggingInterceptor.Level.BASIC })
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
