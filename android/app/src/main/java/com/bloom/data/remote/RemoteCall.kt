package com.bloom.data.remote

import kotlinx.coroutines.CancellationException

/** 서버 호출 실패를 Result 로 감쌈. 취소(CancellationException)는 실패로 바꾸지 않고 그대로 전달 */
internal suspend fun <T> runApi(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}
