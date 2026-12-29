package com.vizvag.shieldvideo.ui.components

import android.os.SystemClock
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/**
 * After a Hold OK opens a menu while the key is still down, the eventual KeyUp must not
 * activate the focused menu item. Arm when firing long-press; menus consume select until release.
 */
object TvSelectReleaseGate {
    @Volatile
    private var armedUntilRelease = false

    @Volatile
    private var armedAtElapsedMs = 0L

    private const val FALLBACK_CLEAR_MS = 2_500L

    fun armFromLongPress() {
        armedUntilRelease = true
        armedAtElapsedMs = SystemClock.elapsedRealtime()
    }

    fun isArmed(): Boolean {
        if (!armedUntilRelease) return false
        if (SystemClock.elapsedRealtime() - armedAtElapsedMs > FALLBACK_CLEAR_MS) {
            armedUntilRelease = false
            return false
        }
        return true
    }

    /** Suppress select KeyDown/KeyUp while armed; clears on KeyUp. */
    fun consumeSelect(event: KeyEvent): Boolean {
        if (!isTvSelectKey(event.key)) return false
        if (!isArmed()) return false
        if (event.type == KeyEventType.KeyUp) {
            armedUntilRelease = false
        }
        return true
    }
}

fun isTvSelectKey(key: Key): Boolean =
    key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter || key == Key.ButtonA

/** Put on Dialog / overlay roots opened from Hold OK. */
fun Modifier.tvConsumeHeldSelectRelease(): Modifier =
    onPreviewKeyEvent { event -> TvSelectReleaseGate.consumeSelect(event) }

/** Fire a long-press action and arm the release gate. */
inline fun fireTvLongPress(action: () -> Unit) {
    TvSelectReleaseGate.armFromLongPress()
    action()
}
