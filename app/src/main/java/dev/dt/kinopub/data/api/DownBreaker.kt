package dev.dt.kinopub.data.api

/**
 * Back-off for a kino.pub outage (owner, 2026-12-12; seen 2026-12-12: 502 to 37 of 38 /watching
 * checks). Each call first gets [retrying]: a "down" answer (HTTP 5xx, an HTML page instead of JSON,
 * a timeout) is retried after 1 s, then 3 s; only a call still down after that counts. kino.watch is
 * often flaky-but-alive (about 1 in 3 calls 502s, 2026-12-12): counting raw 502s tripped the
 * breaker mid-Continue (~40 calls) and Home lost Continue for an hour. After [THRESHOLD] calls in a
 * row that failed after their retries no request is sent for [pauseMs] (60 s, doubling up to 5 min): calls fail at once with
 * «kino.watch не отвечает…», so Home keeps its cached rows (R6) and nothing hammers the server. After
 * the pause the next call is a probe; a failure pauses again (longer), any success resets.
 * 429 is not counted here (it has its own cooldown in [KinopubApi]). Pure apart from [log].
 */
class DownBreaker(
    private val now: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = { android.util.Log.w("denopub", it) },
) {
    private var fails = 0
    private var pausedUntil = 0L
    private var nextPauseMs = FIRST_PAUSE_MS
    private var lastCountedAt = Long.MIN_VALUE

    /** Throws during a pause, without touching the network. */
    @Synchronized fun check() {
        val left = pausedUntil - now()
        if (left > 0) throw ApiException(503, "kino.watch не отвечает, повтор через ${(left + 999) / 1000} с — попробуйте позже")
    }

    @Synchronized fun onSuccess() {
        if (fails >= THRESHOLD) log("kinopub: back")
        fails = 0
        pausedUntil = 0
        nextPauseMs = FIRST_PAUSE_MS
    }

    /**
     * [startedAt]: when the failed call began. Calls that were already running when the last failure
     * was counted are the same incident (the parallel lanes all fail in one burst at launch, seen
     * 2026-12-12), so only calls started after it count — 3 counts take 3 separate rounds.
     */
    @Synchronized fun onDown(what: String, startedAt: Long = now()) {
        if (now() < pausedUntil) return // a call that started before the pause
        if (startedAt < lastCountedAt) return
        lastCountedAt = now()
        fails++
        if (fails < THRESHOLD) return
        val pause = nextPauseMs
        pausedUntil = now() + pause
        nextPauseMs = minOf(pause * 2, MAX_PAUSE_MS)
        log("kinopub: down ($fails× $what after retries), pausing ${pause / 1000}s")
    }

    /**
     * Runs [attempt] (one HTTP call → code to body) with retries on "down" answers. [retry] = false
     * (non-idempotent POSTs: a 502 may hide an applied toggle) makes a single attempt. Only the
     * final outcome reaches [onDown]/[onSuccess]; a 429 touches neither (it has its own cooldown).
     * [check] runs before every attempt, so a pause that started meanwhile stops the retries.
     */
    suspend fun retrying(
        retry: Boolean = true,
        what: String = "",
        sleep: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
        attempt: suspend () -> Pair<Int, String>,
    ): Pair<Int, String> {
        val waits = if (retry) RETRY_WAITS_MS else emptyList()
        val startedAt = now()
        for (i in 0..waits.size) {
            check()
            val last = i == waits.size
            val r = try {
                attempt()
            } catch (e: java.io.InterruptedIOException) { // timeouts (SocketTimeoutException is one)
                if (last) { onDown("timeout", startedAt); throw e }
                log("kinopub: timeout on $what, retry in ${waits[i] / 1000}s")
                sleep(waits[i]); continue
            }
            if (isDown(r.first, r.second)) {
                if (last) { onDown("HTTP ${r.first}", startedAt); return r }
                log("kinopub: HTTP ${r.first} on $what, retry in ${waits[i] / 1000}s")
                sleep(waits[i]); continue
            }
            if (r.first != 429) onSuccess()
            return r
        }
        error("unreachable")
    }

    companion object {
        val RETRY_WAITS_MS = listOf(1_000L, 3_000L) // 3 attempts in all
        const val THRESHOLD = 3
        const val FIRST_PAUSE_MS = 60_000L
        const val MAX_PAUSE_MS = 300_000L

        /** A "kino.pub is down" answer: 5xx or an HTML page where JSON was expected. */
        fun isDown(code: Int, body: String): Boolean = code in 500..599 || body.trimStart().startsWith("<")
    }
}
