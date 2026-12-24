package com.oleroma.gyrophone.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The app's thin line icons, on a 24 dp grid: used instead of emoji and font symbols, which every phone draws its own way. */
internal object GpIcons {
    val Gear get() = EditIcons.Gear
    val Keyboard = line("Keyboard", "M3,6H21V18H3ZM7,10H7.01M10.3,10H10.31M13.7,10H13.71M17,10H17.01M8,14H16")
    val Bin = line("Bin", "M4,7H20M9,7V4H15V7M6,7L7,20H17L18,7M10,11V16M14,11V16")
    val Pencil = line("Pencil", "M4,20L5,16L16,5L19,8L8,19ZM13.5,7.5L16.5,10.5")
    val Star = line("Star", "M12,3.5L14.6,9.2L20.8,9.9L16.2,14.1L17.5,20.2L12,17.1L6.5,20.2L7.8,14.1L3.2,9.9L9.4,9.2Z")
    val Globe = line("Globe", "M3,12a9,9 0 1,0 18,0a9,9 0 1,0 -18,0M3,12H21M12,3C7,8 7,16 12,21M12,3C17,8 17,16 12,21")
    val Undo = line("Undo", "M8,5L4,9L8,13M4,9H14.5A5,5 0 0,1 14.5,19H9")
    val Redo = line("Redo", "M16,5L20,9L16,13M20,9H9.5A5,5 0 0,0 9.5,19H15")
    val Sort = line("Sort", "M4,7H20M4,12H15M4,17H10")
    val Plus = line("Plus", "M12,5V19M5,12H19")
    val Close = line("Close", "M6,6L18,18M18,6L6,18")
    val Check = line("Check", "M5,12.5L10,17.5L19,7")

    // Marks on a mapping's chip.
    /** Stays on until pressed again: a small switch. */
    val Toggle = line("Toggle", "M8,7H16A5,5 0 0,1 16,17H8A5,5 0 0,1 8,7ZM14,12a2,2 0 1,0 4,0a2,2 0 1,0 -4,0", 1.8f)
    /** Takes turns with the others. */
    val Cycle = line("Cycle", "M5,10A7.5,7.5 0 0,1 18.5,8M18.5,4V8H14.5M19,14A7.5,7.5 0 0,1 5.5,16M5.5,20V16H9.5", 1.8f)
    /** Starts, lasts or ends later. */
    val Clock = line("Clock", "M4,12a8,8 0 1,0 16,0a8,8 0 1,0 -16,0M12,7.5V12L15,14", 1.8f)

    /** Back to what the level above does. */
    val Reset = line("Reset", "M5,4.5V9.5H10M5.6,9.5A7.5,7.5 0 1,1 4.6,14")
    val Buzz = line("Buzz", "M9,5H15V19H9ZM5.5,9V15M18.5,9V15M2.5,11V13M21.5,11V13")
    val Smile = line("Smile", "M3,12a9,9 0 1,0 18,0a9,9 0 1,0 -18,0M9,10H9.01M15,10H15.01M8,14.5C10,17 14,17 16,14.5")

    /** Six dots: a handle to drag. */
    val Grip = line("Grip", "M9,6H9.01M15,6H15.01M9,12H9.01M15,12H15.01M9,18H9.01M15,18H15.01", 2.6f)

    // What a mapping sends ([actionIcon]).
    val Key = line("Key", "M4,4H20V20H4ZM8,6.5H16V14.5H8ZM4,20L8,14.5M20,20L16,14.5")
    val Mouse = line("Mouse", "M7,9A5,5 0 0,1 17,9V15A5,5 0 0,1 7,15ZM12,4V10")
    val Pad = line(
        "Pad",
        "M7,6.5H17C20,6.5 21.5,12 21.5,15.5C21.5,18.5 18.5,18.5 17,16L16,14.5H8L7,16C5.5,18.5 2.5,18.5 2.5,15.5" +
            "C2.5,12 4,6.5 7,6.5ZM8.5,8.7V12.3M6.7,10.5H10.3M16,10.5H16.01",
    )
    val Aim = line("Aim", "M6,12a6,6 0 1,0 12,0a6,6 0 1,0 -12,0M12,2.5V8M12,16V21.5M2.5,12H8M16,12H21.5")
    val Layers = line("Layers", "M12,4L21,9L12,14L3,9ZM3,14L12,19L21,14")
    val Phone = line("Phone", "M7,3H17V21H7ZM11,18H13")

    private const val LINE = 1.6f

    private fun line(name: String, path: String, width: Float = LINE) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            .addPath(
                addPathNodes(path), fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            )
            .build()
}

/** One of [GpIcons]; [label] says what it does when no text beside it does. */
@Composable
internal fun GpIcon(icon: ImageVector, modifier: Modifier = Modifier, size: Dp = 18.dp, tint: Color = LocalContentColor.current, label: String? = null) =
    Icon(icon, label, modifier.size(size), tint)
