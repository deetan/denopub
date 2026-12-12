package dev.dt.kinopub.ui.home

import dev.dt.kinopub.system.Updater
import org.junit.Assert.assertEquals
import org.junit.Test

/** The one update button: ⟳ until an update is known, then «Обновить до X.Y.Z» (owner, 2026-12-12). */
class UpdateLabelTest {
    private val u = Updater.Available("0.3.17", 317, "https://x/denopub-0.3.17-317.apk", 1, null)

    @Test fun idleIsRoundIconWithLabelOnlyWhenFocused() {
        assertEquals(UpdateLabel(icon = true, text = null), updateLabel(Updater.State.Idle, busy = false, focused = false))
        assertEquals(UpdateLabel(true, "Проверить обновление"), updateLabel(Updater.State.Idle, false, true))
        assertEquals(UpdateAction.Check, updateAction(Updater.State.Idle, false))
    }

    @Test fun busySpinsAndIgnoresOk() {
        assertEquals(UpdateLabel(true, null, spin = true), updateLabel(Updater.State.Idle, true, false))
        assertEquals(UpdateLabel(true, "Проверяю…", spin = true), updateLabel(Updater.State.Idle, true, true))
        assertEquals(UpdateAction.None, updateAction(Updater.State.Idle, true))
    }

    @Test fun knownUpdateTurnsIntoTextButtonFocusedOrNot() {
        for (focused in listOf(false, true))
            assertEquals(UpdateLabel(false, "Обновить до 0.3.17"), updateLabel(Updater.State.Ready(u), false, focused))
        assertEquals(UpdateAction.Install, updateAction(Updater.State.Ready(u), false))
    }

    @Test fun installFlowStates() {
        assertEquals("Загрузка 42 %", updateLabel(Updater.State.Downloading(u, 42), false, false).text)
        assertEquals(UpdateAction.None, updateAction(Updater.State.Downloading(u, 42), false))
        assertEquals(UpdateAction.None, updateAction(Updater.State.Installing(u), false))
        assertEquals(UpdateAction.Install, updateAction(Updater.State.NeedsPermission(u), false))
        assertEquals("Обновить до 0.3.17", updateLabel(Updater.State.Failed(u, "HTTP 500"), false, false).text)
        assertEquals("Не удалось: HTTP 500 — ещё раз", updateLabel(Updater.State.Failed(u, "HTTP 500"), false, true).text)
        assertEquals(UpdateAction.Install, updateAction(Updater.State.Failed(u, "HTTP 500"), false))
    }
}
