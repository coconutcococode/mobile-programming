package com.bloom.data.remote

import com.bloom.core.network.AuthTokenProvider
import com.bloom.core.network.BloomApi
import com.bloom.core.network.requireData
import com.bloom.data.repository.AuthRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * Bloom 액세스 토큰(A01). Google 로그인 후 Firebase ID 토큰을 서버에 보내 받은 토큰을 메모리에만 보관하고,
 * 만료 30초 전이거나 계정이 바뀌면 다시 교환. 회원 API 요청에만 쓰임(AuthInterceptor).
 * Provider<BloomApi>: OkHttp → 토큰 → BloomApi → OkHttp 로 서로 필요한 고리를 끊으려고 처음 쓸 때 만듦
 */
@Singleton
class BloomSession internal constructor(
    private val auth: AuthRepository,
    private val api: Provider<BloomApi>,
    private val now: () -> Long,
) : AuthTokenProvider {

    @Inject constructor(auth: AuthRepository, api: Provider<BloomApi>) : this(auth, api, System::currentTimeMillis)

    private class Token(val uid: String, val value: String, val expiresAtMillis: Long)

    /** Mutex: 여러 요청이 동시에 와도 교환은 한 번만 */
    private val mutex = Mutex()
    private var cached: Token? = null

    /**
     * [accountUid] 계정이 로그인 중일 때만 그 계정 토큰, 아니면 null. 인터넷 문제(IOException)는 그대로 던져
     * 시간 초과 · 오프라인 안내로, 서버가 교환을 거절하면 null(토큰 없이 보내 401 → 로그인 필요 안내)
     */
    override suspend fun token(accountUid: String, forceRefresh: Boolean): String? = mutex.withLock {
        val uid = auth.currentUser.value?.uid ?: run { cached = null; return null }
        if (uid != accountUid) return null
        cached?.takeIf { !forceRefresh && it.uid == uid && now() < it.expiresAtMillis - EXPIRY_MARGIN_MILLIS }
            ?.let { return it.value }
        // 그 계정이 발급한 Firebase 토큰만 받음: 중간에 계정이 A → B → A 로 바뀌어도 B 토큰이 A 칸에 들어가지 않게.
        // 서버는 Firebase 토큰의 계정으로 Bloom 토큰을 만들어서, 받은 Bloom 토큰도 이 계정 것
        val firebase = auth.idToken(uid, forceRefresh) ?: return null
        try {
            val data = api.get().exchangeGoogleToken("Bearer $firebase").requireData()
            Token(uid, data.accessToken, now() + data.expiresIn * 1_000).also { cached = it }.value
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            cached = null
            null
        }
    }

    private companion object {
        const val EXPIRY_MARGIN_MILLIS = 30_000L
    }
}
