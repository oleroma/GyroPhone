package com.oleroma.gyrophone.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oleroma.gyrophone.core.model.ArrangeOp

/** What the arrange bar's buttons do beside [ArrangeOp]s. */
internal enum class ArrangeAction(val label: String) { DUPLICATE("Duplicate"), COPY_LOOK("Copy look"), PASTE_LOOK("Paste look"), DELETE("Delete") }

/** The bar's stretches, with a hairline between them. */
private val ARRANGE_GROUPS = listOf(
    listOf(ArrangeOp.LEFT, ArrangeOp.CENTER, ArrangeOp.RIGHT),
    listOf(ArrangeOp.TOP, ArrangeOp.MIDDLE, ArrangeOp.BOTTOM),
    listOf(ArrangeOp.SPREAD_ACROSS, ArrangeOp.SPREAD_DOWN, ArrangeOp.SAME_SIZE),
    listOf(ArrangeOp.CIRCLE, ArrangeOp.ARC, ArrangeOp.MIRROR),
)

private val DELETE_COLOR = Color(0xFFFF8A80)

/**
 * Edit mode with several controls picked: one press each to line them up, space them, copy them.
 * Its count at the left end is the handle to drag it by ([onDrag], px). [can] / [canDo] dim what does nothing now.
 */
@Composable
internal fun ArrangeBar(
    count: Int,
    can: (ArrangeOp) -> Boolean,
    canDo: (ArrangeAction) -> Boolean,
    onArrange: (ArrangeOp) -> Unit,
    onAction: (ArrangeAction) -> Unit,
    onDrag: (Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = CutCornerShape(topStart = 10.dp, bottomEnd = 10.dp)
    val drag by rememberUpdatedState(onDrag)
    Row(
        modifier
            .height(IntrinsicSize.Min)
            .clip(shape)
            .background(HUD_PANEL)
            .border(BorderStroke(1.dp, HUD_ACCENT.copy(alpha = 0.45f)), shape)
            // Between the buttons a touch does nothing (else it would reach the pad).
            .pointerInput(Unit) { detectDragGestures { change, _ -> change.consume() } },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier
                .pointerInput(Unit) { detectDragGestures { change, by -> change.consume(); drag(by) } }
                .background(HUD_ACCENT.copy(alpha = 0.14f))
                .width(38.dp)
                .fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(count.toString().padStart(2, '0'), style = TextStyle(HUD_ACCENT, 15.sp, FontWeight.Medium, fontFamily = FontFamily.Monospace))
            Text("PICKED", style = BAR_LABEL.copy(color = HUD_ACCENT, fontSize = 6.5.sp), maxLines = 1, softWrap = false)
        }
        // One row in landscape; wrapped where that is too wide.
        FlowRow {
            for (group in ARRANGE_GROUPS) BarGroup {
                for (op in group) BarButton(ArrangeIcons.of(op), op.label, can(op)) { onArrange(op) }
            }
            BarGroup {
                for (a in ArrangeAction.entries) {
                    BarButton(ArrangeIcons.of(a), a.label, canDo(a), if (a == ArrangeAction.DELETE) DELETE_COLOR else HUD_TEXT) { onAction(a) }
                }
            }
        }
    }
}

private val BAR_CELL_HEIGHT = 44.dp
private val BAR_LABEL = TextStyle(HUD_TEXT, 7.5.sp, FontWeight.Medium, letterSpacing = 0.5.sp)

@Composable
private fun BarGroup(content: @Composable () -> Unit) = Row(
    Modifier.drawBehind {
        val inset = 9.dp.toPx()
        drawLine(HUD_ACCENT.copy(alpha = 0.28f), Offset(0f, inset), Offset(0f, size.height - inset), 1f)
    }.padding(horizontal = 2.dp),
) { content() }

@Composable
private fun BarButton(icon: ImageVector, label: String, enabled: Boolean, color: Color = HUD_TEXT, onClick: () -> Unit) {
    val ink = if (enabled) color else color.copy(alpha = 0.28f)
    Column(
        Modifier.clickable(enabled = enabled, onClick = onClick).height(BAR_CELL_HEIGHT).widthIn(min = BAR_CELL_WIDTH).padding(horizontal = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = label, tint = ink, modifier = Modifier.size(20.dp))
        Box(Modifier.height(2.dp))
        Text(label.uppercase(), style = BAR_LABEL.copy(color = ink.copy(alpha = ink.alpha * 0.8f)), maxLines = 1, softWrap = false)
    }
}

private val BAR_CELL_WIDTH = 44.dp

/** The arrange bar's and the control popup's own line icons: thin, square-cornered, like a drawing program's. */
internal object ArrangeIcons {
    private val ops = mapOf(
        ArrangeOp.LEFT to line("Left", "M4,3V21M7,6.5H20V10.5H7ZM7,13.5H15V17.5H7Z"),
        ArrangeOp.CENTER to line("Centre", "M12,3V6.5M12,10.5V13.5M12,17.5V21M5,6.5H19V10.5H5ZM8,13.5H16V17.5H8Z"),
        ArrangeOp.RIGHT to line("Right", "M20,3V21M17,6.5H4V10.5H17ZM17,13.5H9V17.5H17Z"),
        ArrangeOp.TOP to line("Top", "M3,4H21M6.5,7V20H10.5V7ZM13.5,7V15H17.5V7Z"),
        ArrangeOp.MIDDLE to line("Middle", "M3,12H6.5M10.5,12H13.5M17.5,12H21M6.5,5V19H10.5V5ZM13.5,8V16H17.5V8Z"),
        ArrangeOp.BOTTOM to line("Bottom", "M3,20H21M6.5,17V4H10.5V17ZM13.5,17V9H17.5V17Z"),
        ArrangeOp.SPREAD_ACROSS to line("Space across", "M3,4V20M21,4V20M9.5,7H14.5V17H9.5ZM5,12H7.5M16.5,12H19"),
        ArrangeOp.SPREAD_DOWN to line("Space down", "M4,3H20M4,21H20M7,9.5V14.5H17V9.5ZM12,5V7.5M12,16.5V19"),
        ArrangeOp.SAME_SIZE to line("Same size", "M3,6H10V13H3ZM14,6H21V13H14ZM3,17.5H10M14,17.5H21M3,16V19M10,16V19M14,16V19M21,16V19"),
        ArrangeOp.CIRCLE to line("Circle", dot(12f, 4.6f, 2.4f) + dot(19.4f, 12f, 2.4f) + dot(12f, 19.4f, 2.4f) + dot(4.6f, 12f, 2.4f)
            + "M16,5.8A7.4,7.4 0 0,1 18.2,8M18.2,16A7.4,7.4 0 0,1 16,18.2M8,18.2A7.4,7.4 0 0,1 5.8,16M5.8,8A7.4,7.4 0 0,1 8,5.8"),
        ArrangeOp.ARC to line("Arc", dot(6f, 5.2f, 2.3f) + dot(15.3f, 8.7f, 2.3f) + dot(18.8f, 18f, 2.3f) + "M9,5.6A13,13 0 0,1 12.9,7.4M16.8,11.1A13,13 0 0,1 18.4,15M4,20.5H8M6,18.5V22.5"),
        ArrangeOp.MIRROR to line("Mirror", "M12,3V6M12,8.5V11.5M12,14V17M12,19.5V21M9,7V17H3ZM15,7V17H21Z"),
    )
    private val actions = mapOf(
        ArrangeAction.DUPLICATE to line("Duplicate", "M8.5,8.5H20V20H8.5ZM15.5,8.5V4H4V15.5H8.5M14.25,11.5V17M11.5,14.25H17"),
        ArrangeAction.COPY_LOOK to line("Get look", "M12.5,7.5L16.5,11.5M14.5,9.5L18,6M13.5,8.5L5,17V19H7L15.5,10.5M17,4L20,7"),
        ArrangeAction.PASTE_LOOK to line("Set look", "M4,4H17V9H4ZM17,6.5H20.5V12H11V15M9,15H13V21H9Z"),
        ArrangeAction.DELETE to line("Delete", "M4,7H20M9,7V4H15V7M6,7L7,20.5H17L18,7M10,10.5V17M14,10.5V17"),
    )

    fun of(op: ArrangeOp): ImageVector = ops.getValue(op)
    fun of(action: ArrangeAction): ImageVector = actions.getValue(action)

    /** Mappings: a node wired to another. */
    val Map = line("Mappings", "M3,5H10V11H3ZM14,13H21V19H14ZM10,8H17.5V13M6.5,11V16H14")
    val PickMore = line("Select more", "M3,7V3H7M17,3H21V7M21,17V21H17M7,21H3V17M12,8V16M8,12H16")
    val Preset = line("Save as preset", "M6,3H18V21L12,16.5L6,21Z")
    val Ungroup = line("Ungroup", "M4,4H11V11H4ZM13,13H20V20H13ZM14.5,9.5L18,6M15,6H18V9")
    val Global = line("Global", dot(12f, 12f, 9f) + "M3,12H21M12,3C8,7 8,17 12,21M12,3C16,7 16,17 12,21")

    private fun dot(x: Float, y: Float, r: Float) = "M${x - r},${y}a$r,$r 0 1,0 ${2 * r},0a$r,$r 0 1,0 ${-2 * r},0"

    private fun line(name: String, path: String): ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(
            addPathNodes(path), fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.3f,
            strokeLineCap = StrokeCap.Butt, strokeLineJoin = StrokeJoin.Miter,
        )
        .build()
}
