package com.oleroma.gyrophone.ui

import android.app.Activity
import android.view.View
import android.view.Window
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/*
 * The app never shows the status or navigation bar, dialogs included: every dialog window hides
 * them as the activity does (a swipe from the edge still shows them for a moment). The app's
 * dialogs use these instead of Compose's Dialog and Material's AlertDialog (same names and
 * parameters, so the screens of this package pick them up without an import).
 */

/** Hides [window]'s system bars; a swipe from the edge shows them for a moment. */
internal fun hideSystemBars(window: Window) {
    WindowCompat.getInsetsController(window, window.decorView).apply {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        hide(WindowInsetsCompat.Type.systemBars())
    }
}

/** The window this composition is in: its dialog's, else the activity's. */
private fun windowOf(view: View): Window? {
    var v: Any? = view
    while (v is View) {
        if (v is DialogWindowProvider) return v.window
        v = v.parent
    }
    return (view.context as? Activity)?.window
}

/** Keeps the system bars hidden in the window this is composed in. */
@Composable
internal fun HideSystemBars() {
    val view = LocalView.current
    SideEffect { windowOf(view)?.let(::hideSystemBars) }
}

/** Compose's Dialog, with the system bars hidden. */
@Composable
internal fun Dialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit,
) = androidx.compose.ui.window.Dialog(onDismissRequest, properties) {
    HideSystemBars()
    content()
}

/**
 * The app's dialog, with Material's parameters: [title], [text] (which scrolls itself when it is long)
 * and the buttons on a raised panel, the system bars hidden.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) = Dialog(onDismissRequest, properties) {
    Column(
        modifier
            .padding(vertical = GpDim.gap)
            .widthIn(min = DIALOG_MIN, max = DIALOG_MAX)
            .dialogPanel()
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides GpColor.text) {
            icon?.invoke()
            if (title != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GpTick(height = 14.dp)
                ProvideTextStyle(MaterialTheme.typography.titleMedium, title)
            }
            if (text != null) Box(Modifier.weight(1f, fill = false).padding(top = GpDim.gapL)) {
                ProvideTextStyle(MaterialTheme.typography.bodyMedium, text)
            }
            FlowRow(
                Modifier.align(Alignment.End).padding(top = GpDim.gap),
                horizontalArrangement = Arrangement.spacedBy(GpDim.gap, Alignment.End),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                dismissButton?.invoke()
                confirmButton()
            }
        }
    }
}

private val DIALOG_MIN = 280.dp
private val DIALOG_MAX = 560.dp

/** What floats over a page: raised, with a stronger edge, two corners cut. */
internal fun Modifier.dialogPanel(): Modifier =
    clip(GpShape.dialog).background(GpColor.surface2).border(GpDim.hairline, GpColor.edge, GpShape.dialog)
