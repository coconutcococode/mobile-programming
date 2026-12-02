package com.bloom.core.network

import android.util.Log
import com.bloom.BuildConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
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
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

/** 회원 API 에 붙일 Bloom 토큰 제공 */
fun interface AuthTokenProvider {
    /**
     * [accountUid] 계정의 토큰. 지금 로그인한 계정이 다르거나 로그인 전이면 null(다른 계정 토큰을 돌려주지 않음).
     * [forceRefresh] 가 참이면 저장된 토큰 대신 새로 교환(만료 대응)
     */
    suspend fun token(accountUid: String, forceRefresh: Boolean): String?
}

/**
 * 회원 API 요청이 어느 계정 것인지(Firebase uid). BloomApi 의 @Tag 로 요청에 붙임.
 * 토큰은 요청이 실제로 나갈 때 이 계정 기준으로만 고름: 보내기 직전에 계정이 바뀌어도 다른 계정 토큰이 붙지 않게
 */
class AccountTag(val uid: String)

/** 요청 1회의 마감 시각(System.nanoTime 기준). 요청에 붙여 두고, 401 뒤 토큰 갱신도 같은 마감 안에서만 기다림 */
internal class CallDeadline(val nanoTime: Long)

/**
 * 마감 시각까지 남은 시간만 토큰을 기다림. OkHttp 의 요청 제한 시간(callTimeout)은 이 대기를 멈추지 못해서,
 * 따로 제한하지 않으면 Firebase 응답이 늦을 때 요청 전체가 3초를 넘김(NFR-06).
 * 시간이 다 되면 InterruptedIOException(OkHttp 의 시간 초과와 같은 종류) → 화면에는 AppError.Timeout.
 * runBlocking: 일반 함수(OkHttp 의 Interceptor)에서 suspend 함수를 끝날 때까지 기다리는 연결 부분
 */
internal fun AuthTokenProvider.tokenBefore(account: AccountTag, forceRefresh: Boolean, deadline: CallDeadline): String? {
    val remainingMillis = (deadline.nanoTime - System.nanoTime()) / 1_000_000
    if (remainingMillis <= 0) throw InterruptedIOException("timeout")
    return try {
        runBlocking { withTimeout(remainingMillis) { token(account.uid, forceRefresh) } }
    } catch (e: TimeoutCancellationException) {
        throw InterruptedIOException("timeout")
    }
}

/**
 * 디버그 로그용. URL 의 ? 뒤(검색어, 위도, 경도)를 지워 사용자 위치와 검색 내용이 로그에 남지 않게 함(NFR-10).
 * 서버로 보내는 요청은 그대로
 */
internal fun redactQuery(logLine: String): String = logLine.replace(Regex("\\?[^\\s]*"), "")

/** 회원 API(gmp/v1/me/...)만 Bloom 토큰이 필요. 공개 API(장소, 경로, 교통)는 토큰을 기다리지 않고 바로 보냄 */
internal fun Request.isMemberApi(): Boolean = url.encodedPath.startsWith("/gmp/v1/me/")

/**
 * 요청에 붙은 계정([AccountTag])의 토큰이 있으면 `Authorization: Bearer <Bloom 토큰>` 헤더를 붙인다.
 * 계정 표시가 없거나 토큰이 없으면 헤더 없이 보냄(서버가 401 → 로그인 필요 안내).
 * 요청 시작 시각 + [timeoutMillis] 를 마감으로 요청에 붙여 둠(앱 인터셉터는 요청마다 한 번, 401 재요청보다 먼저 실행)
 */
class AuthInterceptor(
    private val tokenProvider: AuthTokenProvider,
    private val timeoutMillis: Long = NetworkModule.SERVER_TIMEOUT_SECONDS * 1_000,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        if (!chain.request().isMemberApi()) return chain.proceed(chain.request())
        val deadline = CallDeadline(System.nanoTime() + timeoutMillis * 1_000_000)
        val token = chain.request().tag(AccountTag::class.java)?.let { tokenProvider.tokenBefore(it, forceRefresh = false, deadline) }
        val request = chain.request().newBuilder()
            .tag(CallDeadline::class.java, deadline)
            .apply { if (token != null) header("Authorization", "Bearer $token") }
            .build()
        return chain.proceed(request)
    }
}

/**
 * 토큰을 붙인 요청이 401(토큰 만료 등)이면 Firebase 에서 새 토큰을 받아 1회만 다시 요청.
 * Authenticator: OkHttp 가 401 응답을 받으면 자동으로 불러 주는 부품. null 을 돌려주면 다시 요청하지 않고 401 을 그대로 전달.
 * 다시 보낸 요청도 401 이면 화면에는 로그인 필요 안내(AppError.Unauthorized)
 */
class TokenRefreshAuthenticator(
    private val tokenProvider: AuthTokenProvider,
    private val timeoutMillis: Long = NetworkModule.SERVER_TIMEOUT_SECONDS * 1_000,
) : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        // A01(토큰 교환) 자체의 401 은 다시 교환하지 않음(무한 반복 방지)
        if (!response.request.isMemberApi()) return null
        val sent = response.request.header("Authorization") ?: return null
        val account = response.request.tag(AccountTag::class.java) ?: return null
        // 이미 401 로 한 번 다시 보낸 요청이면 반복하지 않음. priorResponse 에는 리다이렉트(3xx)도 들어 있어 401 만 셈
        if (generateSequence(response.priorResponse) { it.priorResponse }.any { it.code == 401 }) return null
        // 처음 요청의 마감 안에서만 갱신(마감이 없는 요청은 지금부터 제한 시간)
        val deadline = response.request.tag(CallDeadline::class.java)
            ?: CallDeadline(System.nanoTime() + timeoutMillis * 1_000_000)
        val fresh = tokenProvider.tokenBefore(account, forceRefresh = true, deadline) ?: return null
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
        bloomOkHttpClient(tokenProvider, SERVER_TIMEOUT_SECONDS * 1_000, debugLog = BuildConfig.DEBUG)

    /** 단위 테스트가 짧은 제한 시간, 로그 없이(android.util.Log 는 JVM 테스트에서 못 씀) 같은 설정을 쓰도록 분리 */
    internal fun bloomOkHttpClient(tokenProvider: AuthTokenProvider, timeoutMillis: Long, debugLog: Boolean): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(AuthInterceptor(tokenProvider, timeoutMillis))
            .authenticator(TokenRefreshAuthenticator(tokenProvider, timeoutMillis))
            .apply {
                if (debugLog) {
                    // BODY 로 올리지 말 것: 요청·응답에 위치 좌표가 들어간다(NFR-10).
                    // BASIC 도 URL 전체(검색어, 좌표 쿼리)를 찍어서 ? 뒤를 지운 뒤 기록
                    val logger = HttpLoggingInterceptor { line -> Log.i("BloomHttp", redactQuery(line)) }
                    addInterceptor(logger.apply { level = HttpLoggingInterceptor.Level.BASIC })
                }
            }
            // NFR-06: 서버 응답이 3초를 넘으면 실패로 보고 화면의 대체 동작(다시 시도, 카카오맵 연결 등)으로 전환.
            // callTimeout 은 연결부터 응답 본문을 다 받을 때까지 전체 시간 제한
            .callTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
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

    @Provides
    @Singleton
    fun provideRouteTransitApi(retrofit: Retrofit): RouteTransitApi = retrofit.create(RouteTransitApi::class.java)
}
