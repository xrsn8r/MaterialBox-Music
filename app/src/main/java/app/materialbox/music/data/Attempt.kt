package app.materialbox.music.data

import kotlinx.coroutines.CancellationException

/** runCatching for coroutines: being cancelled isn't a failure. */
inline fun <T> attempt(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    Result.failure(e)
}
