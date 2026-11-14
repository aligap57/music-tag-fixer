package ir.musictag.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CancellationException

class OperationCancelledException : CancellationException("cancelled")

/**
 * Cooperative cancellation for the blocking pipeline. Loops call [checkCurrent]; blocking
 * network calls register a hook (HttpURLConnection.disconnect) that [cancel] runs from another thread.
 */
class CancelToken {
    @Volatile var cancelled = false
        private set
    private val hooks = CopyOnWriteArrayList<() -> Unit>()

    fun cancel() {
        cancelled = true
        for (h in hooks) runCatching { h() }
    }

    fun check() { if (cancelled || Thread.currentThread().isInterrupted) throw OperationCancelledException() }

    fun <T> withHook(hook: () -> Unit, block: () -> T): T {
        hooks.add(hook)
        if (cancelled) runCatching { hook() }
        try { return block() } finally { hooks.remove(hook) }
    }

    companion object {
        private val current = ThreadLocal<CancelToken?>()
        fun current(): CancelToken? = current.get()
        fun checkCurrent() { current.get()?.check() }

        fun <T> runWith(token: CancelToken, block: () -> T): T {
            val prev = current.get()
            current.set(token)
            try { return block() } finally { current.set(prev) }
        }

        /** Thread.sleep that wakes up within ~100 ms of cancellation. */
        fun sleep(ms: Long) {
            val end = System.currentTimeMillis() + ms
            while (true) {
                checkCurrent()
                val left = end - System.currentTimeMillis()
                if (left <= 0) return
                try { Thread.sleep(minOf(left, 100L)) } catch (e: InterruptedException) { throw OperationCancelledException() }
            }
        }
    }
}

/**
 * Runs blocking pipeline work on the IO dispatcher so that cancelling the calling coroutine
 * stops it within a moment: the token is cancelled immediately, which aborts open HTTP
 * connections and makes decode / fingerprint loops throw at their next check.
 */
suspend fun <T> blockingCancellable(block: (CancelToken) -> T): T = coroutineScope {
    val token = CancelToken()
    val watcher = launch { try { awaitCancellation() } finally { token.cancel() } }
    try {
        withContext(Dispatchers.IO) { CancelToken.runWith(token) { block(token) } }
    } finally {
        watcher.cancel()
    }
}
