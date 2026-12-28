package com.oleroma.gyrophone.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.PhysicalSticks
import com.oleroma.gyrophone.runtime.GamepadRuntime
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * What the real device is doing, for its drawing: how far each control is pressed and where the
 * sticks are. Read while drawing only, so a press redraws its own control and lays out nothing.
 */
internal class LiveDevice {
    private val levels = mutableStateMapOf<String, Float>()
    var left by mutableStateOf(Offset.Zero)
    var right by mutableStateOf(Offset.Zero)

    /** How far control [id] is pressed, 0..1 (a button: 0 or 1). */
    fun level(id: String): Float = levels[id] ?: 0f

    fun set(id: String, v: Float) {
        if (v <= 0f) levels.remove(id) else if (levels[id] != v) levels[id] = v
    }

    /** Where stick [id] is; the middle for anything else. */
    fun stick(id: String): Offset = when (id) {
        "ls" -> left
        "rs" -> right
        else -> Offset.Zero
    }

    fun clear() {
        levels.clear()
        left = Offset.Zero
        right = Offset.Zero
    }
}

/**
 * Keeps [board]'s [ControlBoard.live] up to date while [on] and this is shown: the sticks from
 * [GamepadRuntime.stickWatch], the rest from the engine's own state. Polled from here, at most once
 * in [LIVE_LOOK_MS]: the input path does nothing for it, and nothing runs once this is gone or the app
 * is out of sight (no frames).
 */
@Composable
internal fun FollowDevice(runtime: GamepadRuntime, board: ControlBoard, on: Boolean) {
    if (!on) return
    DisposableEffect(runtime, board) {
        runtime.stickWatch.watch()
        onDispose {
            runtime.stickWatch.stop()
            board.live.clear()
        }
    }
    LaunchedEffect(runtime, board) {
        while (true) {
            withFrameNanos { }
            val watch = runtime.stickWatch
            board.live.left = Offset(watch.x(false), watch.y(false))
            board.live.right = Offset(watch.x(true), watch.y(true))
            for (e in board.elements.values) board.live.set(e.id, e.pressedBy.maxOfOrNull { abs(runtime.sourceValue(it)) } ?: 0f)
            delay(LIVE_LOOK_MS)
        }
    }
}

/** How far real trigger [id] ("lt", "rt") is pulled, 0..1. */
internal fun GamepadRuntime.triggerPull(id: String): Float {
    val (a, b) = PhysicalSticks.triggers[id] ?: return 0f
    return maxOf(sourceValue(InputSource.Axis(a)), sourceValue(InputSource.Axis(b))).coerceIn(0f, 1f)
}

/** About 60 looks a second, whatever the screen's rate. */
internal const val LIVE_LOOK_MS = 14L
