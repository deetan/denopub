package dev.dt.kinopub.system

import android.content.Context
import android.graphics.PixelFormat
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.dt.kinopub.KinopubApp
import dev.dt.kinopub.ui.art.ArtCommand
import dev.dt.kinopub.ui.art.ArtShow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * The paintings drawn as an app overlay on top of a playing app (YouTube): it stays the resumed
 * activity and keeps playing underneath (probe 2026-12-18). Needs `SYSTEM_ALERT_WINDOW`, granted with
 * adb (`scripts/tv.sh youtube`). Keys as in [ArtDream]: ← → ↑ ↓ act, any other key closes on its
 * key-up, and both halves are swallowed so YouTube never sees that press.
 */
class ArtOverlay(private val context: Context, private val onClosedByKey: (String) -> Unit) :
    LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {

    private var registry = LifecycleRegistry(this)
    private var saved = SavedStateRegistryController.create(this)
    private var store = ViewModelStore()
    private var root: FrameLayout? = null

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store

    val isShown get() = root != null

    /** Returns false if the window could not be added (no overlay permission). */
    fun show(): Boolean {
        if (root != null) return true
        registry = LifecycleRegistry(this)
        saved = SavedStateRegistryController.create(this)
        store = ViewModelStore()
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.CREATED

        val container = (context.applicationContext as KinopubApp).container
        val commands = MutableSharedFlow<ArtCommand>(extraBufferCapacity = 4)
        val compose = ComposeView(context).apply { setContent { ArtShow(container.art, container.weather, commands) } }
        val frame = object : FrameLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                val cmd = artCommandFor(event.keyCode)
                when {
                    cmd != null -> if (event.action == KeyEvent.ACTION_DOWN) commands.tryEmit(cmd)
                    event.action == KeyEvent.ACTION_UP -> {
                        val name = KeyEvent.keyCodeToString(event.keyCode)
                        hide()
                        onClosedByKey(name)
                    }
                }
                return true
            }
        }
        frame.addView(compose)
        frame.isFocusable = true
        frame.isFocusableInTouchMode = true
        // No decor view here: the owners go on the root itself.
        frame.setViewTreeLifecycleOwner(this)
        frame.setViewTreeSavedStateRegistryOwner(this)
        frame.setViewTreeViewModelStoreOwner(this)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.OPAQUE,
        )
        return try {
            context.getSystemService(WindowManager::class.java).addView(frame, lp)
            frame.requestFocus()
            root = frame
            registry.currentState = Lifecycle.State.RESUMED
            true
        } catch (e: Exception) {
            registry.currentState = Lifecycle.State.DESTROYED
            false
        }
    }

    fun hide() {
        val r = root ?: return
        root = null
        registry.currentState = Lifecycle.State.DESTROYED
        runCatching { context.getSystemService(WindowManager::class.java).removeView(r) }
        store.clear()
    }
}
