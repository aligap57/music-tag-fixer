package ir.musictag.core

import java.util.ArrayDeque

/**
 * One limiter for every Shazam request (batch, single song, full scan).
 *
 * Live measurements (Nov 11 2026, from one IP):
 *  - 5 requests go through and the 6th gets HTTP 429, whether they are 1.2, 3 or 4 s apart (a burst limit of 5);
 *  - bursts of 5 every 20 s were accepted 25 times in a row, but runs at 5 per 21 s and 5 per 31.5 s still got
 *    occasional 429s after 10–17 requests, while 5 per 34 s ran 35 requests (10/min) without a single 429.
 *  Spacing requests evenly does not help; what matters is how many fall inside any window.
 *
 * The limiter allows at most [burst] requests per sliding window (plus a 1.2 s minimum gap), learned and persisted.
 * 1.8 recovery rules (1.7 could get stuck near 1 song/min after a bad session):
 *  - only a real HTTP 429 teaches anything; 403/503 (often VPN / network trouble) just wait 5, 10, 20 s and retry,
 *    without touching window, burst or floor;
 *  - only the first 429 of a run adjusts (window ×1.5, capped at [MAX_WINDOW_MS] = 60 s); further 429s in the same
 *    run only extend the temporary block (window, 2×, 4× … capped at [MAX_BLOCK_MS] = 3 min);
 *  - recovery: while the window is above the default (34 s), every [FAST_STEPS] successes multiply it by 0.75
 *    (back to 34 s after ~5–15 successes); at or below the default, −1 s per [SUCCESSES_TO_SPEED_UP] successes
 *    down to the floor;
 *  - the floor (shortest window that got a 429) is never above the default and is forgotten after [FLOOR_MEMORY_MS];
 *  - a smaller burst is only learned when the same pattern is refused twice within an hour, and is restored after
 *    [BURST_MEMORY_MS];
 *  - on app start a persisted state slower than the default (window > 34 s or burst < 5) is clamped back to the
 *    default: stale learning from a bad session is not carried over.
 *
 * 1.10 Manual mode ([manual] != null, Settings → Shazam speed → Manual): exactly the user's requests per window,
 * window length and minimum gap; nothing is learned or adjusted. A real 429 still blocks (window, 2×, 4× …, capped
 * at [MAX_BLOCK_MS]) and then the user's values continue.
 */
object ShazamRateLimiter {
    const val DEFAULT_BURST = 5
    const val DEFAULT_WINDOW_MS = 34_000L
    const val MEASURED_FLOOR_MS = 30_000L
    const val MIN_WINDOW_MS = 10_000L
    /** Longest learned window (normal pacing never gets slower than 5 per 60 s = 5/min). */
    const val MAX_WINDOW_MS = 60_000L
    /** Longest temporary block after repeated 429s. */
    const val MAX_BLOCK_MS = 3 * 60_000L
    const val MIN_GAP_MS = 1_200L
    const val FLOOR_MEMORY_MS = 90 * 60_000L
    const val BURST_MEMORY_MS = 60 * 60_000L
    /** 403 / 503 retry delays (no learning). */
    val TRANSIENT_DELAYS_MS = longArrayOf(5_000L, 10_000L, 20_000L)
    const val FAST_STEPS = 5
    @Volatile var SUCCESSES_TO_SPEED_UP = 15

    data class State(val burst: Int, val windowMs: Long, val floorWindowMs: Long, val floorAtMs: Long, val burstAtMs: Long = 0L) {
        val perMinute: Double get() = burst * 60_000.0 / windowMs
    }

    /** User-set pacing (Manual mode). */
    data class Manual(val burst: Int = DEFAULT_BURST, val windowMs: Long = DEFAULT_WINDOW_MS, val minGapMs: Long = MIN_GAP_MS) {
        fun clamped() = Manual(burst.coerceIn(MANUAL_BURST_MIN, MANUAL_BURST_MAX),
            windowMs.coerceIn(MANUAL_WINDOW_MIN_MS, MANUAL_WINDOW_MAX_MS), minGapMs.coerceIn(0L, MANUAL_GAP_MAX_MS))
        /** Sustained rate: limited by the window and by the gap. */
        val perMinute: Double get() = perMinute(burst, windowMs, minGapMs)
    }
    const val MANUAL_BURST_MIN = 1
    const val MANUAL_BURST_MAX = 10
    const val MANUAL_WINDOW_MIN_MS = 10_000L
    const val MANUAL_WINDOW_MAX_MS = 120_000L
    const val MANUAL_GAP_MAX_MS = 30_000L

    /** About how many requests per minute [burst] per [windowMs] with [gapMs] spacing allows. */
    fun perMinute(burst: Int, windowMs: Long, gapMs: Long): Double {
        val byWindow = burst * 60_000.0 / windowMs
        return if (gapMs > 0) minOf(byWindow, 60_000.0 / gapMs) else byWindow
    }

    /** Why a request is waiting: the planned pacing (speed setting / adaptive), a real HTTP 429, or 403/503. */
    enum class WaitKind { PACING, RATE_LIMITED, TRANSIENT }
    @Volatile private var blockKind = WaitKind.RATE_LIMITED

    /** What the current wait is caused by (UI wording: only a real 429 is "Shazam limit"). */
    fun currentWaitKind(now: Long = clock()): WaitKind = synchronized(lock) { if (now < blockedUntil) blockKind else WaitKind.PACING }

    /** Debug counters (Settings): requests actually sent and 429 refusals, with times. */
    private val sentLog = ArrayDeque<Long>()
    private val refusedLog = ArrayDeque<Long>()
    const val STATS_WINDOW_MS = 10 * 60_000L

    /** (requests sent, refused with 429) in the last [windowMs]. */
    fun stats(windowMs: Long = STATS_WINDOW_MS, now: Long = clock()): Pair<Int, Int> = synchronized(lock) {
        while (sentLog.isNotEmpty() && now - sentLog.peekFirst() > STATS_WINDOW_MS) sentLog.pollFirst()
        while (refusedLog.isNotEmpty() && now - refusedLog.peekFirst() > STATS_WINDOW_MS) refusedLog.pollFirst()
        sentLog.count { now - it <= windowMs } to refusedLog.count { now - it <= windowMs }
    }

    /** null = Automatic (adaptive); set = Manual. */
    @Volatile var manual: Manual? = null
        private set

    /** Switches mode; clears the current run's counters so the new pacing applies right away. */
    fun setManual(m: Manual?) = synchronized(lock) {
        manual = m?.clamped()
        consecutive429 = 0; successes = 0
        while (sent.size > 0 && sent.size > (manual?.burst ?: burst)) sent.pollFirst()
    }

    private fun effBurst() = manual?.burst ?: burst
    private fun effWindow() = manual?.windowMs ?: windowMs
    private fun effGap() = manual?.minGapMs ?: MIN_GAP_MS

    interface Store { fun load(): State?; fun save(s: State); fun clear() {} }

    @Volatile var store: Store? = null
    /** Clock and sleeper (tests). The sleeper must be cancellable. */
    @Volatile var clock: () -> Long = { System.currentTimeMillis() }
    @Volatile var sleeper: (Long) -> Unit = { CancelToken.sleep(it) }

    private val lock = Object()
    private val sent = ArrayDeque<Long>()
    /** Longer history (2 windows) to tell "window too short" from "burst too big" after a 429. */
    private val history = ArrayDeque<Long>()
    private var loaded = false
    private var burst = DEFAULT_BURST
    private var windowMs = DEFAULT_WINDOW_MS
    private var floorWindowMs = MEASURED_FLOOR_MS
    private var floorAt = 0L
    private var burstAt = 0L
    private var successes = 0
    private var consecutive429 = 0
    private var transientErrors = 0
    private var blockedUntil = 0L
    private var lastSent = 0L
    /** When the previous request or song finished; the min-gap clock starts here. */
    private var lastFinished = 0L
    /** A "fewer per burst" pattern seen once (needs a second 429 with the same count to be learned). */
    private var suspectBurst = 0
    private var suspectAt = 0L

    private fun apply(s: State) {
        burst = s.burst.coerceIn(1, 50); windowMs = s.windowMs.coerceIn(MIN_WINDOW_MS, MAX_WINDOW_MS)
        floorWindowMs = s.floorWindowMs.coerceIn(MIN_WINDOW_MS, DEFAULT_WINDOW_MS); floorAt = s.floorAtMs; burstAt = s.burstAtMs
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        store?.load()?.let { apply(it) }
        val now = clock()
        // App start: never resume slower than the default (a bad session's learning is stale).
        if (windowMs > DEFAULT_WINDOW_MS) windowMs = DEFAULT_WINDOW_MS
        if (burst < DEFAULT_BURST) burst = DEFAULT_BURST
        if (floorAt == 0L || now - floorAt > FLOOR_MEMORY_MS) { floorWindowMs = MEASURED_FLOOR_MS; floorAt = now }
    }

    private fun snapshot() = State(burst, windowMs, floorWindowMs, floorAt, burstAt)
    private fun persist() { val s = snapshot(); runCatching { store?.save(s) } }

    /** Pacing in effect (Manual: the user's values; Automatic: the learned ones). */
    fun state(): State = synchronized(lock) {
        ensureLoaded(); expire(clock())
        manual?.let { State(it.burst, it.windowMs, floorWindowMs, floorAt, burstAt) } ?: snapshot()
    }
    /** Requests/min in effect, including the minimum gap. */
    fun effectivePerMinute(): Double = synchronized(lock) { state().let { perMinute(it.burst, it.windowMs, effGap()) } }

    private fun clearRun() {
        sent.clear(); history.clear(); successes = 0; consecutive429 = 0; transientErrors = 0; blockedUntil = 0; lastSent = 0; lastFinished = 0
        suspectBurst = 0; suspectAt = 0
    }

    /** Resets in-memory state; null = defaults / reload from [store] (tests, app start). */
    fun reset(state: State? = null) = synchronized(lock) {
        clearRun(); manual = null; sentLog.clear(); refusedLog.clear()
        if (state != null) { apply(state); loaded = true }
        else { burst = DEFAULT_BURST; windowMs = DEFAULT_WINDOW_MS; floorWindowMs = MEASURED_FLOOR_MS; floorAt = 0; burstAt = 0; loaded = false }
    }

    /** Settings → "Reset Shazam speed": defaults now, and the persisted state is cleared. */
    fun resetToDefaults() = synchronized(lock) {
        clearRun()
        burst = DEFAULT_BURST; windowMs = DEFAULT_WINDOW_MS; floorWindowMs = MEASURED_FLOOR_MS; floorAt = clock(); burstAt = 0
        loaded = true
        runCatching { store?.clear() }
    }

    /** Learned values that are too old go back to the defaults. */
    private fun expire(now: Long) {
        if (burst < DEFAULT_BURST && now - burstAt > BURST_MEMORY_MS) { burst = DEFAULT_BURST; persist() }
        if (floorWindowMs != MEASURED_FLOOR_MS && now - floorAt > FLOOR_MEMORY_MS) { floorWindowMs = MEASURED_FLOOR_MS; floorAt = now }
    }

    private fun prune(now: Long) { val w = effWindow(); while (sent.isNotEmpty() && now - sent.peekFirst() >= w) sent.pollFirst() }

    /** Time to wait before the next request may go out (0 = now). */
    fun waitMs(now: Long = clock()): Long = synchronized(lock) {
        ensureLoaded()
        expire(now)
        prune(now)
        val b = effBurst()
        val gapFrom = maxOf(lastSent, lastFinished)
        var at = maxOf(now, blockedUntil, gapFrom + effGap())
        if (sent.size >= b) at = maxOf(at, sent.elementAt(sent.size - b)!! + effWindow())
        at - now
    }

    /**
     * Marks the previous request or song as finished so the minimum-gap clock starts now.
     * The gap is idle time after processing, not time since the request started.
     */
    fun release() = synchronized(lock) { lastFinished = maxOf(lastFinished, clock()) }

    private fun markFinishedLocked() { lastFinished = maxOf(lastFinished, clock()) }

    /**
     * Blocks (cancellably) until the min-gap after [release] / the last request, and any 429 or
     * 403/503 backoff, have elapsed. Does not reserve a send slot. [onWait] hears about waits
     * longer than 3 s (same UI as [acquire]) and gets 0 when the wait is over.
     */
    fun awaitGap(onWait: (Long) -> Unit = {}) = waitUntilReady(onWait, reserve = false)

    /**
     * Blocks (cancellably) until a request may be sent and reserves the slot. [onWait] hears about waits longer
     * than 3 s (UI: "Shazam limit: next request in …"), and gets 0 when the wait is over.
     */
    fun acquire(onWait: (Long) -> Unit = {}) = waitUntilReady(onWait, reserve = true)

    private fun waitUntilReady(onWait: (Long) -> Unit, reserve: Boolean) {
        var announced = false
        while (true) {
            CancelToken.checkCurrent()
            val w = waitMs()
            if (w <= 0) {
                if (!reserve) { if (announced) onWait(0); return }
                var got = false
                synchronized(lock) {
                    val now = clock()
                    if (waitMs(now) <= 0) {
                        sent.addLast(now); history.addLast(now); lastSent = now; got = true
                        sentLog.addLast(now); while (sentLog.size > 2000) sentLog.pollFirst()
                        while (history.isNotEmpty() && now - history.peekFirst() >= 2 * effWindow()) history.pollFirst()
                    }
                }
                if (got) { if (announced) onWait(0); return }
                continue
            }
            if (w > 3_000) { announced = true; onWait(w) }
            sleeper(minOf(w, 1_000L))
        }
    }

    fun onSuccess() = synchronized(lock) {
        ensureLoaded()
        consecutive429 = 0; transientErrors = 0
        markFinishedLocked()
        if (manual != null) return@synchronized // Manual: nothing is learned
        successes++
        val now = clock()
        if (windowMs > DEFAULT_WINDOW_MS) {
            // Recovering from a slow-down: big steps back to the default.
            if (successes >= FAST_STEPS) {
                successes = 0
                windowMs = maxOf(DEFAULT_WINDOW_MS, windowMs * 3 / 4); persist()
            }
        } else if (successes >= SUCCESSES_TO_SPEED_UP) {
            successes = 0
            val floor = if (now - floorAt < FLOOR_MEMORY_MS) floorWindowMs else MIN_WINDOW_MS
            val w = maxOf(floor, windowMs - 1_000L)
            if (w != windowMs) { windowMs = w; persist() }
        }
    }

    /** HTTP 429: slow down (first of a run only) and wait. Returns the wait in ms. */
    fun onRateLimited(): Long = synchronized(lock) {
        ensureLoaded()
        markFinishedLocked()
        val now = clock()
        successes = 0; transientErrors = 0
        prune(now)
        consecutive429++
        refusedLog.addLast(now); while (refusedLog.size > 2000) refusedLog.pollFirst()
        blockKind = WaitKind.RATE_LIMITED
        manual?.let { m ->
            // Manual: pause (capped), learn nothing, then continue with the user's values.
            val wait = minOf(m.windowMs shl minOf(consecutive429 - 1, 5), MAX_BLOCK_MS)
            blockedUntil = now + wait
            return@synchronized wait
        }
        if (consecutive429 == 1) {
            // Accepted requests shortly before the refused one. Our own window already let the oldest drop out,
            // so look back 1.5 windows: a full burst there means Shazam's window is longer than ours.
            val before = history.count { now - it < windowMs * 3 / 2 } - 1
            if (before in 1 until burst) {
                // Fewer per burst? Only after the same pattern is refused twice within an hour.
                if (suspectBurst == before && now - suspectAt < BURST_MEMORY_MS) {
                    burst = before; burstAt = now; suspectBurst = 0
                } else { suspectBurst = before; suspectAt = now }
            } else if (before >= burst) {
                floorWindowMs = minOf(DEFAULT_WINDOW_MS, windowMs + 1_000L); floorAt = now   // window was too short
                windowMs = minOf(MAX_WINDOW_MS, maxOf(floorWindowMs, windowMs * 3 / 2))
            } // before == 0: refused right away (window still full from earlier / another app) -> just wait
        }
        val wait = minOf(windowMs shl minOf(consecutive429 - 1, 5), MAX_BLOCK_MS)
        blockedUntil = now + wait
        persist()
        wait
    }

    /** HTTP 403 / 503: usually VPN or network trouble, not the rate limit. Short fixed wait, nothing learned. */
    fun onTransientError(): Long = synchronized(lock) {
        ensureLoaded()
        markFinishedLocked()
        val wait = TRANSIENT_DELAYS_MS[minOf(transientErrors, TRANSIENT_DELAYS_MS.size - 1)]
        transientErrors++
        if (clock() + wait > blockedUntil) blockKind = WaitKind.TRANSIENT
        blockedUntil = maxOf(blockedUntil, clock() + wait)
        wait
    }

    /** Sends one request through the limiter; 429 (learned) and 403/503 (short wait) are retried up to [maxRetries]. */
    fun <T> call(maxRetries: Int, onWait: (Long) -> Unit, request: () -> T): T {
        var retries = 0
        while (true) {
            acquire(onWait)
            try {
                val r = request()
                onSuccess()
                return r
            } catch (e: ShazamException) {
                val w = when (e.code) {
                    429 -> onRateLimited()
                    403, 503 -> onTransientError()
                    else -> throw e
                }
                if (retries++ >= maxRetries) throw e
                onWait(w)
            }
        }
    }
}
