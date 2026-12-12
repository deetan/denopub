package dev.dt.kinopub.data.api

/**
 * Back-off for a kino.pub outage (owner, 2026-12-12; seen 2026-12-12: 502 to 37 of 38 /watching
 * checks). After [THRESHOLD] "down" answers in a row (HTTP 5xx, an HTML page instead of JSON, a
 * timeout) no request is sent for [pauseMs] (60 s, doubling up to 5 min): calls fail at once with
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

    @Synchronized fun onDown(what: String) {
        if (now() < pausedUntil) return // a call that started before the pause
        fails++
        if (fails < THRESHOLD) return
        val pause = nextPauseMs
        pausedUntil = now() + pause
        nextPauseMs = minOf(pause * 2, MAX_PAUSE_MS)
        log("kinopub: down ($fails× $what), pausing ${pause / 1000}s")
    }

    companion object {
        const val THRESHOLD = 3
        const val FIRST_PAUSE_MS = 60_000L
        const val MAX_PAUSE_MS = 300_000L

        /** A "kino.pub is down" answer: 5xx or an HTML page where JSON was expected. */
        fun isDown(code: Int, body: String): Boolean = code in 500..599 || body.trimStart().startsWith("<")
    }
}
