package dev.dt.kinopub.data.api

import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * kino.pub answers 429 "Rate limit exceeded" to bursts, and waking the TV fires one (a /watching per
 * Continue candidate and per «Лучшее за 2 года» film, kids flags, recommendations), so the owner's
 * next OK or search failed. So:
 * - at most [MAX_CALLS] calls at once; background ones share [MAX_BACKGROUND] of those;
 * - a 429 starts a cooldown and the call is retried (a 429 was not applied, so even toggles are safe
 *   to resend). The cooldown is checked again once a call holds its permit: 50 queued checks used to
 *   run straight through it at 15 × 429 a second (2026-12-26);
 * - background calls wait longer: 1 s more than the owner's, doubling while 429s go on. A background
 *   429 holds the owner's calls for [PAUSE_MS] at most, and the owner's go first after it.
 */
class RateGate(
    private val now: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    private val log: (String) -> Unit = {},
) {
    private val gate = Semaphore(MAX_CALLS)
    private val bgGate = Semaphore(MAX_BACKGROUND)
    private var userUntil = 0L
    private var bgUntil = 0L
    private var streak = 0      // 429 rounds in a row, no accepted call in between
    private var limitedAt = -1L // when the last 429 round was counted

    suspend fun send(bg: Boolean, what: String, call: suspend () -> Pair<Int, String>): Pair<Int, String> {
        var attempt = 0
        while (true) {
            val wait = left(bg)
            if (wait > 0) { sleep(wait); continue }
            var startedAt = 0L
            // null: a cooldown began while this call queued for its permit; wait it out, not an attempt.
            val r = permitted(bg) { if (left(bg) > 0) null else { startedAt = now(); call() } } ?: continue
            if (r.first != 429) { accepted(); return r }
            val pause = limited(bg, attempt, startedAt)
            if (attempt++ == RETRIES) return r
            log("kino.pub 429 on $what (bg=$bg), retry in ${pause / 1000} s")
        }
    }

    @Synchronized private fun left(bg: Boolean): Long = (if (bg) maxOf(bgUntil, userUntil) else userUntil) - now()

    @Synchronized private fun accepted() { streak = 0 }

    /** Starts the cooldowns after a 429; returns how long this call has to wait. */
    @Synchronized private fun limited(bg: Boolean, attempt: Int, startedAt: Long): Long {
        val t = now()
        // Parallel calls refused together are one round.
        if (startedAt > limitedAt) { streak++; limitedAt = t }
        userUntil = maxOf(userUntil, t + if (bg) PAUSE_MS else PAUSE_MS shl minOf(attempt, 2))
        bgUntil = maxOf(bgUntil, t + (PAUSE_MS shl (streak - 1).coerceIn(0, 3)) + BG_EXTRA_MS)
        return left(bg)
    }

    private suspend fun <T> permitted(bg: Boolean, block: suspend () -> T): T =
        if (bg) bgGate.withPermit { gate.withPermit { block() } } else gate.withPermit { block() }

    companion object {
        const val MAX_CALLS = 4
        const val MAX_BACKGROUND = 2
        const val RETRIES = 3
        const val PAUSE_MS = 3_000L     // 3, 6, 12 s for the owner's call
        const val BG_EXTRA_MS = 1_000L  // 4, 7, 13, 25 s for background
    }
}
