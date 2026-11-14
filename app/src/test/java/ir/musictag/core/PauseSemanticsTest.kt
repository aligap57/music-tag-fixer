package ir.musictag.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.coroutineContext

/**
 * The coroutine pattern BatchManager uses for Pause: each song runs in a child `async`; Pause cancels only that
 * child (the batch goes on and redoes the song after Resume), a NonCancellable write-back always completes, and
 * Stop (cancelling the batch) still ends everything.
 */
class PauseSemanticsTest {
    private class Run {
        @Volatile var current: Job? = null
        @Volatile var paused = false
        @Volatile var writing = false
        private val lock = Any()
        /** Same as BatchManager.pause(): a writing song is not cancelled. */
        fun pause() = synchronized(lock) { paused = true; if (!writing) current?.cancel() }
        val log = mutableListOf<String>()
        suspend fun batch(songs: List<String>, writeMs: Long = 0) {
            var i = 0
            while (i < songs.size) {
                while (paused) delay(10)
                val s = songs[i]
                val r: String? = try {
                    coroutineScope {
                        val d = async {
                            delay(100)                                     // recognition (cancellable)
                            synchronized(lock) { coroutineContext.ensureActive(); writing = true }
                            try { withContext(NonCancellable) { delay(writeMs); log.add("wrote $s") } } finally { writing = false }
                            "done $s"
                        }
                        current = d
                        d.await()
                    }
                } catch (e: CancellationException) {
                    if (paused && coroutineContext.isActive) null else throw e
                } finally { current = null }
                if (r == null) { log.add("redo $s"); continue }
                log.add(r); i++
            }
        }
    }

    @Test
    fun pauseRedoesInterruptedSongAndResumeContinues() = runBlocking {
        val run = Run()
        val job = launch { run.batch(listOf("a", "b", "c")) }
        delay(150); run.pause()   // during b's recognition
        delay(200)
        assertEquals(listOf("wrote a", "done a", "redo b"), run.log.toList())
        run.paused = false
        job.join()
        assertEquals(listOf("wrote a", "done a", "redo b", "wrote b", "done b", "wrote c", "done c"), run.log)
    }

    @Test
    fun plainCancelDuringWriteWouldRedoTheSong() = runBlocking {
        // Why BatchManager does not cancel a writing song: the write completes, but the cancelled Deferred's
        // result is discarded (await throws), so the already-written song would be treated as interrupted.
        val log = mutableListOf<String>()
        val d = async { withContext(NonCancellable) { delay(100); log.add("wrote") }; log.add("after") }
        delay(30); d.cancel()
        val thrown = runCatching { d.await() }.exceptionOrNull()
        assertTrue(thrown is CancellationException); assertEquals("wrote", log.first())
    }

    @Test
    fun pauseDuringWriteFinishesTheWrite() = runBlocking {
        val run = Run()
        val job = launch { run.batch(listOf("a", "b"), writeMs = 200) }
        delay(150); run.pause()   // a is writing
        delay(300)
        assertTrue(run.log.contains("wrote a"))
        assertEquals("a was written exactly once", 1, run.log.count { it == "wrote a" })
        run.paused = false; job.join()
        assertEquals(1, run.log.count { it == "wrote a" })
        assertTrue(run.log.contains("done b"))
    }

    @Test
    fun stopWhilePausedEndsTheBatch() = runBlocking {
        val run = Run()
        val job = launch { run.batch(listOf("a", "b")) }
        delay(50); run.pause()
        delay(50); job.cancel(); job.join()
        assertTrue(job.isCancelled)
        assertEquals(listOf("redo a"), run.log)
    }
}
