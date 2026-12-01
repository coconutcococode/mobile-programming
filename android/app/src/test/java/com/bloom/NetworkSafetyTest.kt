package com.bloom

import com.bloom.core.network.AuthTokenProvider
import com.bloom.core.network.redactQuery
import com.bloom.core.network.tokenWithin
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 네트워크 안전장치: 토큰 대기 시간 제한, 디버그 로그에서 검색어 · 좌표 제거 */
class NetworkSafetyTest {

    @Test
    fun `토큰이 제한 시간 안에 오지 않으면 기다리지 않고 토큰 없음으로 진행한다`() {
        val never = AuthTokenProvider { awaitCancellation() }
        val started = System.nanoTime()

        assertNull(never.tokenWithin(forceRefresh = false, timeoutMillis = 100))
        assertTrue((System.nanoTime() - started) / 1_000_000 < 2_000)
    }

    @Test
    fun `토큰이 제한 시간 안에 오면 그대로 쓴다`() {
        val fast = AuthTokenProvider { force -> if (force) "new" else "cached" }
        assertEquals("cached", fast.tokenWithin(forceRefresh = false, timeoutMillis = 1_000))
        assertEquals("new", fast.tokenWithin(forceRefresh = true, timeoutMillis = 1_000))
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
}
