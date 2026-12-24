package com.oleroma.gyrophone.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oleroma.gyrophone.core.model.BuiltinProfiles
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.Workspace
import com.oleroma.gyrophone.core.model.heightRatio
import com.oleroma.gyrophone.core.model.isTouchpad
import com.oleroma.gyrophone.core.model.placeSize
import com.oleroma.gyrophone.core.model.placeX
import com.oleroma.gyrophone.core.model.placeY
import kotlin.math.min

/** A phone's screen, long side over short. */
private const val SCREEN_RATIO = 19.5f / 9f
/** The touchpad's grid in an empty pad, in columns of the long side. */
private const val GRID_COLUMNS = 13

/**
 * [workspace]'s pad small, in thin lines of [color]: every control in its real shape, place and size
 * ([portrait]: as it lies in portrait); a pad without controls shows as a touchpad. Give it a width.
 */
@Composable
internal fun PadMiniature(workspace: Workspace, modifier: Modifier = Modifier, color: Color = GpColor.accent, portrait: Boolean = false) {
    val controls = remember(workspace.touchControls) { workspace.touchControls.filter { it.kind != TouchKind.FULLSCREEN } }
    Canvas(modifier.aspectRatio(if (portrait) 1 / SCREEN_RATIO else SCREEN_RATIO)) {
        drawRect(PAD_BACKGROUND)
        val line = Stroke(1.dp.toPx())
        if (controls.isEmpty()) touchpad(color, moves = workspace.mappings.any { it.source.isTouchpad })
        for (c in controls) control(c, portrait, color, line)
        drawRect(GpColor.hairline, style = line)
    }
}

private fun DrawScope.control(c: TouchControl, portrait: Boolean, color: Color, line: Stroke) {
    val w = c.placeSize(portrait) * min(size.width, size.height)
    val h = w * c.heightRatio
    val mid = Offset(c.placeX(portrait) * size.width, c.placeY(portrait) * size.height)
    val box = Rect(mid - Offset(w / 2, h / 2), Size(w, h)).deflate(line.width / 2)
    when (c.kind) {
        TouchKind.STICK -> {
            drawCircle(color.copy(alpha = 0.08f), box.width / 2, mid)
            drawCircle(color.copy(alpha = 0.8f), box.width / 2, mid, style = line)
            drawCircle(color.copy(alpha = 0.22f), box.width * 0.2f, mid)
            drawCircle(color.copy(alpha = 0.8f), box.width * 0.2f, mid, style = line)
        }
        TouchKind.BUTTON -> {
            val path = controlPath(c.shape, c.turn, 0.1f, box)
            drawPath(path, color.copy(alpha = 0.12f))
            drawPath(path, color.copy(alpha = 0.8f), style = line)
        }
        // What only shows something: its frame, fainter than what takes a touch.
        TouchKind.DISPLAY, TouchKind.CURVE -> {
            drawRect(color.copy(alpha = 0.3f), box.topLeft, box.size, style = line)
            drawLine(color.copy(alpha = 0.3f), box.centerLeft, box.centerRight, line.width)
        }
        TouchKind.FULLSCREEN -> Unit
    }
}

/** An empty pad is one big touchpad: a grid of points, and where it [moves] something itself a finger's ring with the way it went. */
private fun DrawScope.touchpad(color: Color, moves: Boolean) {
    val step = size.width / GRID_COLUMNS
    val r = 0.6f.dp.toPx()
    var y = (size.height % step + step) / 2
    while (y < size.height) {
        for (i in 0 until GRID_COLUMNS) drawCircle(GpColor.edge.copy(alpha = 0.7f), r, Offset((i + 0.5f) * step, y))
        y += step
    }
    if (!moves) return
    val finger = Offset(size.width * 0.6f, size.height * 0.42f)
    val from = Offset(size.width * 0.36f, size.height * 0.68f)
    drawLine(color.copy(alpha = 0.35f), from, finger, 1.dp.toPx())
    drawCircle(color.copy(alpha = 0.16f), size.height * 0.1f, finger)
    drawCircle(color, size.height * 0.1f, finger, style = Stroke(1.dp.toPx()))
}

/** What "+" offers: a name, one line on it and the workspace it adds. */
internal class NewWorkspace(val name: String, val note: String, val workspace: Workspace)

/** The workspaces "+" offers with [count] there already, on a pad [wide] times as wide as high. */
internal fun newWorkspaces(count: Int, wide: Float = SCREEN_RATIO): List<NewWorkspace> = listOf(
    NewWorkspace("Blank", "Nothing on it yet", BuiltinProfiles.blankWorkspace("Workspace ${count + 1}")),
    NewWorkspace("Windows touchpad", "The whole screen", BuiltinProfiles.touchpadWorkspace()),
) + BuiltinProfiles.addable(wide).map { w -> NewWorkspace(w.name, "${w.touchControls.count { it.kind != TouchKind.FULLSCREEN }} controls", w) }

private val TILE_WIDTH = 156.dp

/** The Add workspace dialog's body: each of [choices] as a tile with its pad in small, then a file's. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddWorkspaceChoices(choices: List<NewWorkspace>, onPick: (Workspace) -> Unit, onFile: () -> Unit) = Column {
    FlowRow(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GpDim.gap), verticalArrangement = Arrangement.spacedBy(GpDim.gap),
    ) {
        for (c in choices) Column(
            Modifier.width(TILE_WIDTH).gpGlass(GpShape.button).clip(GpShape.button)
                .clickable(role = Role.Button) { onPick(c.workspace) }.padding(10.dp),
        ) {
            PadMiniature(c.workspace, Modifier.fillMaxWidth().padding(bottom = 6.dp))
            Text(c.name, style = MaterialTheme.typography.labelLarge, color = GpColor.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(c.note, style = MaterialTheme.typography.bodySmall, color = GpColor.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    // A workspace someone exported (Export in its settings): added last, never replacing one.
    GpPickRow("From a file…", onClick = onFile)
}
