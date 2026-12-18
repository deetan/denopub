package dev.dt.kinopub.system

import dev.dt.kinopub.system.YoutubeIdle.Action
import dev.dt.kinopub.system.YoutubeIdle.Kind
import dev.dt.kinopub.system.YoutubeIdle.Snap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Paintings over YouTube (owner 2026-12-18): when the timer fires and when it must not. */
class YoutubeIdleTest {
    private val timeout = 5 * 60_000L
    private val idle = YoutubeIdle({ timeout })
    private var now = 1_000_000L

    /** Plays [title] (length [dur], 0 = live) from [from] for [ms], one snapshot every 5 s. */
    private fun play(title: String, dur: Long, from: Long, ms: Long): List<Action> {
        val out = mutableListOf<Action>()
        var t = 0L
        while (t <= ms) {
            out += idle.update(now + t, Snap(Kind.PLAYING, from + t, dur, title))
            t += 5_000
        }
        now += ms
        return out
    }

    private fun at(snap: Snap?, after: Long = 5_000): Action { now += after; return idle.update(now, snap) }

    @Test fun shows_after_timeout_of_plain_playback() {
        val a = play("lofi", 0, 46_800_000, timeout - 5_000)
        assertFalse(Action.SHOW in a)
        assertEquals(Action.SHOW, at(Snap(Kind.PLAYING, 46_800_000 + timeout, 0, "lofi")))
        assertTrue(idle.showing)
    }

    @Test fun autoplay_of_short_music_videos_does_not_restart_the_timer() {
        // Three 2-minute videos rolling on by themselves, a 3 s untitled start of each.
        val a = play("song 1", 120_000, 0, 120_000) +
            play("", 0, 0, 0) + play("song 2", 120_000, 5_000, 115_000) +
            play("", 0, 0, 0) + play("song 3", 120_000, 5_000, 115_000)
        assertTrue(Action.SHOW in a)
    }

    @Test fun switching_video_midway_restarts_the_timer() {
        play("song 1", 600_000, 0, 200_000)
        play("song 2", 600_000, 0, 200_000) // picked by hand 200 s into a 10-minute video
        assertFalse(idle.showing)
        play("song 2", 600_000, 200_000, 95_000) // 295 s since the switch
        assertFalse(idle.showing)
        assertEquals(Action.SHOW, at(Snap(Kind.PLAYING, 305_000, 600_000, "song 2"), 10_000))
    }

    @Test fun seek_restarts_the_timer() {
        play("talk", 3_600_000, 0, 200_000)
        assertEquals(Action.NONE, at(Snap(Kind.PLAYING, 900_000, 3_600_000, "talk"))) // jumped ahead
        assertEquals("seek", idle.reason)
        val a = play("talk", 3_600_000, 905_000, timeout - 10_000)
        assertFalse(Action.SHOW in a)
    }

    @Test fun pause_and_resume_restart_the_timer() {
        play("talk", 3_600_000, 0, 200_000)
        at(Snap(Kind.PAUSED, 200_000, 3_600_000, "talk"))
        at(Snap(Kind.PLAYING, 200_000, 3_600_000, "talk"), 10_000)
        assertEquals("resumed", idle.reason)
        val a = play("talk", 3_600_000, 200_000, timeout - 10_000)
        assertFalse(Action.SHOW in a)
    }

    @Test fun short_session_gap_neither_restarts_nor_hides() {
        play("lofi", 0, 0, timeout)
        assertTrue(idle.showing)
        assertEquals(Action.NONE, at(null, 17_000)) // session vanished for 17 s
        assertEquals(Action.NONE, at(Snap(Kind.PLAYING, timeout + 22_000, 0, "lofi")))
        assertTrue(idle.showing)
    }

    @Test fun youtube_pausing_hides_at_once_and_resume_restarts() {
        play("lofi", 0, 0, timeout)
        assertTrue(idle.showing)
        assertEquals(Action.HIDE, at(Snap(Kind.PAUSED, timeout, 0, "lofi"))) // "Are you still watching?"
        assertFalse(idle.showing)
        val a = play("lofi", 0, timeout, timeout - 5_000) // resumed: a full timeout again
        assertFalse(Action.SHOW in a)
    }

    @Test fun youtube_session_gone_hides_after_grace() {
        play("lofi", 0, 0, timeout)
        assertEquals(Action.NONE, at(null, 10_000))
        assertEquals(Action.HIDE, at(null, 35_000)) // 35 s since it was first missing
        assertFalse(idle.showing)
    }

    @Test fun closing_by_key_gives_a_full_timeout_again() {
        play("lofi", 0, 0, timeout)
        idle.closed(now, "key")
        val a = play("lofi", 0, timeout, timeout - 5_000)
        assertFalse(Action.SHOW in a)
        assertEquals(Action.SHOW, at(Snap(Kind.PLAYING, 2 * timeout + 5_000, 0, "lofi"), 10_000))
    }

    @Test fun buffering_stall_is_not_a_seek() {
        play("song", 600_000, 0, 100_000)
        at(Snap(Kind.PLAYING, 100_000, 600_000, "song", buffering = true), 8_000)
        at(Snap(Kind.PLAYING, 102_000, 600_000, "song"))
        assertFalse(idle.reason == "seek")
    }
}
