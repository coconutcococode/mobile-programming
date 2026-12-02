package com.bloom

import com.bloom.core.model.AppError
import com.bloom.core.network.AccountTag
import com.bloom.core.network.AuthTokenProvider
import com.bloom.core.network.BloomApi
import com.bloom.core.network.NetworkModule
import com.bloom.core.network.redactQuery
import com.bloom.core.network.toAppError
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 네트워크 안전장치: 실제 OkHttp 호출에서 요청 전체 제한 시간(토큰 대기, 401 뒤 토큰 갱신 포함)과
 * 시간 초과 안내, 정상 토큰 갱신 후 재요청, 디버그 로그에서 검색어 · 좌표 제거
 */
class NetworkSafetyTest {

    private val timeoutMillis = 1_000L
    private lateinit var server: HttpServer
    private val receivedAuth = CopyOnWriteArrayList<String?>()

    /** 첫 요청은 [firstDelayMillis] 뒤 401, 새 토큰("new")이 오면 200 */
    private var firstDelayMillis = 0L

    @Before
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val auth = exchange.requestHeaders.getFirst("Authorization")
            receivedAuth += auth
            if (auth == "Bearer new") {
                exchange.sendResponseHeaders(200, -1)
            } else {
                Thread.sleep(firstDelayMillis)
                exchange.sendResponseHeaders(401, -1)
            }
            exchange.close()
        }
        server.start()
    }

    @After
    fun stopServer() = server.stop(0)

    private fun call(path: String = "/gmp/v1/me/favorites", account: String? = "u1", tokens: AuthTokenProvider): Pair<Long, Result<Int>> {
        val client = NetworkModule.bloomOkHttpClient(tokens, timeoutMillis, debugLog = false)
        val request = Request.Builder().url("http://127.0.0.1:${server.address.port}$path")
            .apply { if (account != null) tag(AccountTag::class.java, AccountTag(account)) }
            .build()
        val started = System.nanoTime()
        val result = try {
            Result.success(client.newCall(request).execute().use { it.code })
        } catch (e: IOException) {
            Result.failure(e)
        }
        return (System.nanoTime() - started) / 1_000_000 to result
    }

    @Test
    fun `401 을 늦게 받은 뒤 토큰 갱신이 멈춰도 요청 전체는 제한 시간 안에 시간 초과로 끝난다`() {
        firstDelayMillis = 700
        // 처음 토큰은 바로 주고, 401 뒤 새 토큰은 끝없이 기다리게 함
        val tokens = AuthTokenProvider { _, force -> if (force) awaitCancellation() else "old" }

        val (elapsed, result) = call(tokens = tokens)

        assertEquals(AppError.Timeout, result.exceptionOrNull()?.toAppError() ?: fail("시간 초과가 나야 함"))
        assertTrue("걸린 시간 ${elapsed}ms", elapsed < timeoutMillis + 400)
    }

    @Test
    fun `처음 토큰이 늦으면 서버에 보내지 않고 제한 시간 안에 시간 초과로 끝난다`() {
        val (elapsed, result) = call { _, _ -> awaitCancellation() }

        assertEquals(AppError.Timeout, result.exceptionOrNull()?.toAppError())
        assertTrue("걸린 시간 ${elapsed}ms", elapsed < timeoutMillis + 400)
        assertTrue(receivedAuth.isEmpty())
    }

    @Test
    fun `토큰이 만료돼 401 이면 새 토큰으로 한 번 다시 요청해 성공한다`() {
        val (_, result) = call { _, force -> if (force) "new" else "old" }

        assertEquals(200, result.getOrThrow())
        assertEquals(listOf<String?>("Bearer old", "Bearer new"), receivedAuth.toList())
    }

    @Test
    fun `디버그 로그에는 URL 의 검색어와 좌표를 남기지 않는다`() {
        assertEquals(
            "--> GET http://10.0.2.2:3000/gmp/v1/places/search",
            redactQuery("--> GET http://10.0.2.2:3000/gmp/v1/places/search?query=%EC%84%9C%EC%9A%B8&latitude=37.55&longitude=126.97"),
        )
        assertEquals(
            "<-- 200 OK http://10.0.2.2:3000/gmp/v1/places/8121 (152ms, 366-byte body)",
            redactQuery("<-- 200 OK http://10.0.2.2:3000/gmp/v1/places/8121?query=x (152ms, 366-byte body)"),
        )
    }

    @Test
    fun `공개 API 는 토큰을 기다리지 않고 토큰 없이 보낸다`() {
        val (elapsed, _) = call(path = "/gmp/v1/places/search") { _, _ -> awaitCancellation() }

        assertEquals(listOf<String?>(null), receivedAuth.toList())
        assertTrue("걸린 시간 ${elapsed}ms", elapsed < timeoutMillis)
    }

    @Test
    fun `회원 API 는 요청에 붙은 계정의 토큰만 붙이고 계정 표시가 없으면 토큰 없이 보낸다`() {
        val tokens = AuthTokenProvider { uid, _ -> "token-$uid" }

        call(account = "u1", tokens = tokens)
        assertEquals("Bearer token-u1", receivedAuth.first())

        receivedAuth.clear()
        call(account = null, tokens = tokens)
        assertEquals(listOf<String?>(null), receivedAuth.toList())
    }

    @Test
    fun `즐겨찾기 API 에 넘긴 계정이 Retrofit 요청을 거쳐 그 계정 토큰 헤더로 나간다`() = runBlocking {
        // 지금 로그인한 계정(u2)만 토큰을 받는 흉내: 이전 계정(u1) 항목 요청에는 토큰 없음
        val tokens = AuthTokenProvider { uid, _ -> if (uid == "u2") "token-u2" else null }
        val api = Retrofit.Builder()
            .baseUrl("http://127.0.0.1:${server.address.port}/")
            .client(NetworkModule.bloomOkHttpClient(tokens, timeoutMillis, debugLog = false))
            .addConverterFactory(NetworkModule.provideJson().asConverterFactory("application/json".toMediaType()))
            .build()
            .create(BloomApi::class.java)

        // 서버 흉내는 응답 본문이 없어 결과는 실패로 끝남. 보낸 헤더만 확인
        runCatching { api.favorites(AccountTag("u2")) }
        runCatching { api.favorites(AccountTag("u1")) }

        assertEquals(listOf<String?>("Bearer token-u2", null), receivedAuth.toList())
    }
}
