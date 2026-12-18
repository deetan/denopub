package dev.dt.kinopub.system

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.util.Log

/**
 * Paintings over YouTube (owner 2026-12-18). Google TV never starts a screensaver while YouTube keeps
 * the screen on, so this watches YouTube's media session and, when [YoutubeIdle] says nobody has
 * touched it for the screensaver timeout (`system screen_off_timeout`), covers it with [ArtOverlay].
 *
 * A notification listener only because that is what lets an app read other apps' media sessions; it
 * ignores notifications. Granted with adb (`scripts/tv.sh youtube`), as is the overlay permission.
 * Log: `ytart:` lines. `adb shell am broadcast -p dev.dt.kinopub -a dev.dt.kinopub.ART_OVER_YOUTUBE`
 * shows the paintings at once (testing).
 */
class YoutubeWatch : NotificationListenerService() {
    private val main = Handler(Looper.getMainLooper())
    private val idle = YoutubeIdle({ timeoutMs() })
    private var overlay: ArtOverlay? = null
    private var controller: MediaController? = null
    private var connected = false
    private var lastLogged = ""

    private val tick = object : Runnable {
        override fun run() {
            check("tick")
            main.postDelayed(this, TICK_MS)
        }
    }

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { check("sessions") }

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = check("state")
        override fun onMetadataChanged(metadata: MediaMetadata?) = check("metadata")
        override fun onSessionDestroyed() = check("destroyed")
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> if (overlay?.isShown == true) {
                    overlay?.hide()
                    idle.closed(now(), "screen off")
                    log("closed (screen off)")
                }
                ACTION_SHOW_NOW -> show("test broadcast")
            }
        }
    }

    override fun onListenerConnected() {
        connected = true
        val msm = getSystemService(MediaSessionManager::class.java)
        runCatching { msm.addOnActiveSessionsChangedListener(sessionsChanged, ComponentName(this, YoutubeWatch::class.java), main) }
            .onFailure { log("cannot read media sessions: $it") }
        val filter = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(ACTION_SHOW_NOW) }
        registerReceiver(receiver, filter, RECEIVER_EXPORTED)
        main.post(tick)
        log("watching (timeout ${timeoutMs() / 1000}s)")
    }

    override fun onListenerDisconnected() {
        if (!connected) return
        connected = false
        main.removeCallbacks(tick)
        runCatching { getSystemService(MediaSessionManager::class.java).removeOnActiveSessionsChangedListener(sessionsChanged) }
        runCatching { unregisterReceiver(receiver) }
        controller?.unregisterCallback(callback)
        controller = null
        overlay?.hide()
        idle.closed(now(), "listener gone")
        log("stopped")
    }

    override fun onDestroy() {
        onListenerDisconnected()
        super.onDestroy()
    }

    private fun check(why: String) {
        if (!connected) return
        val c = youtube()
        if (c?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(callback)
            controller = c
            c?.registerCallback(callback, main)
        }
        val interactive = getSystemService(PowerManager::class.java).isInteractive
        val snap = if (interactive) c?.let(::snapOf) else null
        val action = idle.update(now(), snap)
        val line = "${snap?.kind ?: "none"} ${snap?.title?.take(40) ?: ""}"
        if (idle.reason.isNotEmpty() || line != lastLogged) {
            log("$why: $line pos=${(snap?.positionMs ?: 0) / 1000}s" + (if (idle.reason.isNotEmpty()) " → ${idle.reason}" else ""))
            lastLogged = line
        }
        when (action) {
            YoutubeIdle.Action.SHOW -> show(idle.reason)
            YoutubeIdle.Action.HIDE -> { overlay?.hide(); log("closed (${idle.reason})") }
            YoutubeIdle.Action.NONE -> {}
        }
    }

    private fun show(why: String) {
        val o = overlay ?: ArtOverlay(this) { key ->
            idle.closed(now(), "key $key")
            log("closed (key $key)")
        }.also { overlay = it }
        if (o.show()) log("paintings shown ($why)")
        else { idle.closed(now(), "no overlay permission"); log("cannot draw over apps — run scripts/tv.sh youtube") }
    }

    private fun youtube(): MediaController? = runCatching {
        getSystemService(MediaSessionManager::class.java)
            .getActiveSessions(ComponentName(this, YoutubeWatch::class.java))
            .firstOrNull { it.packageName in YOUTUBE }
    }.getOrNull()

    private fun snapOf(c: MediaController): YoutubeIdle.Snap? {
        val s = c.playbackState ?: return null
        val kind = when (s.state) {
            PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING,
            PlaybackState.STATE_FAST_FORWARDING, PlaybackState.STATE_REWINDING,
            PlaybackState.STATE_SKIPPING_TO_NEXT, PlaybackState.STATE_SKIPPING_TO_PREVIOUS,
            PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM -> YoutubeIdle.Kind.PLAYING
            PlaybackState.STATE_PAUSED -> YoutubeIdle.Kind.PAUSED
            else -> YoutubeIdle.Kind.OTHER
        }
        var pos = s.position
        if (s.state == PlaybackState.STATE_PLAYING && s.lastPositionUpdateTime > 0) {
            pos += ((SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed).toLong()
        }
        val md = c.metadata
        return YoutubeIdle.Snap(
            kind = kind,
            positionMs = pos.coerceAtLeast(0),
            durationMs = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0,
            title = md?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
            buffering = s.state != PlaybackState.STATE_PLAYING,
        )
    }

    /** The screensaver delay the owner set on the TV (10 min on 2026-12-18), at least a minute. */
    private fun timeoutMs(): Long =
        runCatching { Settings.System.getLong(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT) }
            .getOrDefault(5 * 60_000L).coerceAtLeast(60_000L)

    private fun now() = SystemClock.elapsedRealtime()

    private fun log(msg: String) = Log.i("denopub", "ytart: $msg")

    companion object {
        const val ACTION_SHOW_NOW = "dev.dt.kinopub.ART_OVER_YOUTUBE"
        private const val TICK_MS = 5_000L
        private val YOUTUBE = setOf("com.google.android.youtube.tv", "com.google.android.youtube.googletv")
    }
}
