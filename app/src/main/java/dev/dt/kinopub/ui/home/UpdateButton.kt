package dev.dt.kinopub.ui.home

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.dt.kinopub.system.Updater
import dev.dt.kinopub.ui.theme.K
import kotlinx.coroutines.launch

/** What the one update button shows: an optional ⟳ icon (spinning when [spin]) and a text. */
data class UpdateLabel(val icon: Boolean, val text: String?, val spin: Boolean = false)

/** What OK on the update button does in a given state. */
enum class UpdateAction { Check, Install, None }

/**
 * The button's face for [state]. Idle = the round ⟳ (its label only while focused); as soon as a
 * newer release is known it is the text «Обновить до X.Y.Z», always visible. Pure, unit-tested.
 */
fun updateLabel(state: Updater.State, busy: Boolean, focused: Boolean): UpdateLabel = when (state) {
    is Updater.State.Idle ->
        if (busy) UpdateLabel(icon = true, text = if (focused) "Проверяю…" else null, spin = true)
        else UpdateLabel(icon = true, text = if (focused) "Проверить обновление" else null)
    is Updater.State.Ready -> UpdateLabel(false, "Обновить до ${state.update.versionName}")
    is Updater.State.NeedsPermission -> UpdateLabel(false, "Разрешите установку и нажмите ещё раз")
    is Updater.State.Downloading -> UpdateLabel(false, "Загрузка ${state.percent} %")
    is Updater.State.Installing -> UpdateLabel(false, "Установка…")
    is Updater.State.Failed -> UpdateLabel(
        false,
        if (focused) "Не удалось: ${state.message.take(60)} — ещё раз" else "Обновить до ${state.update.versionName}",
    )
}

fun updateAction(state: Updater.State, busy: Boolean): UpdateAction = when (state) {
    is Updater.State.Idle -> if (busy) UpdateAction.None else UpdateAction.Check
    is Updater.State.Ready, is Updater.State.NeedsPermission, is Updater.State.Failed -> UpdateAction.Install
    is Updater.State.Downloading, is Updater.State.Installing -> UpdateAction.None
}

/**
 * The one update button in Home's top bar, left of «Поиск». Normally a round ⟳: OK checks GitHub
 * now ([Updater.checkNow], ignores the throttle) and spins while busy; nothing new → [onResult]
 * gets «Обновлений нет · версия X» for the toast. Once an update is known — from that check, from
 * the background check (Home start + every return to the foreground, throttled by the updater) or
 * still waiting after a restart — the same button reads «Обновить до X.Y.Z» and OK runs
 * [Updater.install]. One Surface whatever the state, so focus stays on it when it changes form.
 * Lives on Home only, so nothing is checked, downloaded or installed during playback.
 */
@Composable
fun UpdateButton(updater: Updater, onResult: (String) -> Unit, modifier: Modifier = Modifier) {
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { updater.checkForUpdate() }
    }
    val state by updater.state.collectAsState()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val spin = rememberInfiniteTransition(label = "spin")
    val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "angle")
    val label = updateLabel(state, busy, focused)
    Surface(
        onClick = {
            when (updateAction(updater.state.value, busy)) {
                UpdateAction.Check -> {
                    busy = true
                    scope.launch {
                        val r = updater.checkNow()
                        busy = false
                        r.fold(
                            { found -> if (found == null) onResult("Обновлений нет · версия ${dev.dt.kinopub.BuildConfig.VERSION_NAME}") },
                            { e -> onResult("Не удалось проверить: ${(e.message ?: e.javaClass.simpleName).take(80)}") },
                        )
                    }
                }
                UpdateAction.Install -> scope.launch { updater.install() }
                UpdateAction.None -> Unit
            }
        },
        colors = ClickableSurfaceDefaults.colors(
            containerColor = K.surfaceHi, contentColor = if (label.icon) K.text else K.accent,
            focusedContainerColor = K.accent, focusedContentColor = K.bg,
        ),
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        modifier = modifier.height(40.dp).widthIn(min = 40.dp).onFocusChanged { focused = it.isFocused },
    ) {
        val padH = if (label.text != null) 16.dp else 8.dp
        Box(Modifier.fillMaxHeight().padding(horizontal = padH), contentAlignment = Alignment.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (label.icon) Text(
                    "⟳", maxLines = 1, style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.graphicsLayer { rotationZ = if (label.spin) angle else 0f },
                )
                if (label.text != null) Text(
                    if (label.icon) "  ${label.text}" else label.text, maxLines = 1,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}
