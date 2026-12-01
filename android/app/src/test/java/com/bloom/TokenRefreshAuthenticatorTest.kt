package com.bloom

import com.bloom.core.network.AuthTokenProvider
import com.bloom.core.network.TokenRefreshAuthenticator
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 401 응답 시 새 토큰으로 1회만 다시 요청 */
class TokenRefreshAuthenticatorTest {

    private fun unauthorized(authorization: String?, prior: Response? = null, code: Int = 401): Response {
        val request = Request.Builder().url("http://localhost/gmp/v1/places/search?query=a")
            .apply { if (authorization != null) header("Authorization", authorization) }
            .build()
        return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("status")
            .priorResponse(prior).build()
    }

    /** forceRefresh 로 불린 횟수를 세고 [fresh] 를 새 토큰으로 돌려줌 */
    private class Tokens(private val fresh: String?) : AuthTokenProvider {
        var refreshCalls = 0
        override suspend fun token(forceRefresh: Boolean): String? {
            if (forceRefresh) refreshCalls++
            return fresh
        }
    }

    @Test
    fun `만료된 토큰으로 401 이 오면 새 토큰을 받아 다시 요청한다`() {
        val tokens = Tokens(fresh = "new")
        val retry = TokenRefreshAuthenticator(tokens).authenticate(null, unauthorized("Bearer old"))

        assertEquals("Bearer new", retry?.header("Authorization"))
        assertEquals(1, tokens.refreshCalls)
    }

    @Test
    fun `다시 보낸 요청도 401 이면 더 시도하지 않는다`() {
        val tokens = Tokens(fresh = "newer")
        val second = unauthorized("Bearer new", prior = unauthorized("Bearer old"))
        assertNull(TokenRefreshAuthenticator(tokens).authenticate(null, second))
        assertEquals(0, tokens.refreshCalls)
    }

    @Test
    fun `토큰 없이 보낸 요청이나 새 토큰이 같거나 없으면 다시 요청하지 않는다`() {
        assertNull(TokenRefreshAuthenticator(Tokens("new")).authenticate(null, unauthorized(null)))
        assertNull(TokenRefreshAuthenticator(Tokens("same")).authenticate(null, unauthorized("Bearer same")))
        // 로그아웃 등으로 새 토큰을 못 받음
        assertNull(TokenRefreshAuthenticator(Tokens(null)).authenticate(null, unauthorized("Bearer old")))
    }

    @Test
    fun `리다이렉트 뒤에 처음 받은 401 이면 새 토큰으로 다시 요청한다`() {
        val tokens = Tokens(fresh = "new")
        val afterRedirect = unauthorized("Bearer old", prior = unauthorized("Bearer old", code = 302))

        assertEquals("Bearer new", TokenRefreshAuthenticator(tokens).authenticate(null, afterRedirect)?.header("Authorization"))
        assertEquals(1, tokens.refreshCalls)
    }
}
