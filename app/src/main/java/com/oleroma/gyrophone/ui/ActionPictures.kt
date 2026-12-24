package com.oleroma.gyrophone.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oleroma.gyrophone.core.model.ActionDrawing
import com.oleroma.gyrophone.core.model.ActionPage
import com.oleroma.gyrophone.core.model.ActionUses
import com.oleroma.gyrophone.core.model.Describe
import com.oleroma.gyrophone.core.model.DrawnAction
import com.oleroma.gyrophone.core.model.MouseButton
import com.oleroma.gyrophone.core.model.OutputTarget
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** How the mapping editor's library shows itself: the list with its search, a drawing to pick from, or Try it. */
internal enum class LibraryView(val label: String, /** Its share of the switch's width. */ val weight: Float) {
    LIST("List", 0.65f), KEYBOARD("Keyboard", 1.1f), CONTROLLER("Controller", 1.2f), MOUSE("Mouse", 0.85f), TRY("Try it", 0.95f);

    val picture: Boolean get() = this == KEYBOARD || this == CONTROLLER || this == MOUSE
}

/** The smallest a key may be drawn, for a thumb; a drawing that would be smaller scrolls instead. */
private const val MIN_KEY_DP = 36f

/** The tallest a key gets for its width, so few rows in a tall pane don't stretch into bars. */
private const val MAX_KEY_ASPECT = 1.2f

/** What the drawings need to know of the action a tap adds to; its lambdas read the newest state. */
internal class PictureCard(
    /** It follows a stick or motion: the controller's sticks show whole axes. */
    val analog: Boolean,
    /** What it can take; everything else is dim. */
    val takes: (OutputTarget) -> Boolean,
    /** Mapped on it already, on the When picked: lit, and a tap takes it off again. */
    val has: (OutputTarget) -> Boolean,
    /** The touch control being edited, left out of what a key is used by. */
    val control: String?,
)

/** Modifiers held for the next key in the keyboard drawing (tap Ctrl, then C), in the order tapped. */
internal class PictureCombo {
    var held by mutableStateOf<List<OutputTarget>>(emptyList())
        private set

    fun hold(t: OutputTarget) { held = held + t }
    fun clear() { held = emptyList() }
}

/**
 * The view switch beside the library: List, the three drawings, Try it. [onView] remembers the choice.
 */
@Composable
internal fun LibraryViewBar(view: LibraryView, onView: (LibraryView) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (v in LibraryView.entries) EditorSegment(
            v.label, v == view, { onView(v) }, Modifier.weight(v.weight),
            icon = if (v == LibraryView.TRY) ({ c -> PlayMark(c) }) else null,
        )
    }
}

@Composable
private fun PlayMark(color: Color) {
    Box(Modifier.height(9.dp).padding(end = 7.dp).drawBehind {
        drawPath(Path().apply { moveTo(0f, 0f); lineTo(7.dp.toPx(), size.height / 2); lineTo(0f, size.height); close() }, color)
    })
}

/**
 * A drawing to pick an action from ([view]: KEYBOARD, CONTROLLER or MOUSE). A tap adds what it is on to [card]
 * ([onAdd]), or takes a lit one off again ([onRemove]); a long press drags it ([onDrag], the finger's root
 * position), as the library's chips do. On the keyboard a modifier waits in [combo] for the key tapped next, and
 * both are added in one step; tapped again it is added alone. A key something in the workspace sends already
 * ([uses]) carries a corner mark and that control's name.
 */
@Composable
internal fun ActionPicture(
    view: LibraryView,
    card: PictureCard?,
    uses: ActionUses,
    combo: PictureCombo,
    onAdd: (List<OutputTarget>) -> Unit,
    onRemove: (OutputTarget) -> Unit,
    onDrag: (OutputTarget, Offset) -> Unit,
    modifier: Modifier = Modifier,
    /** The output being dragged now, lit up. */
    dragging: OutputTarget? = null,
    /** The page first shown (a preview's). */
    firstPage: Int = 0,
) {
    // The last thing tapped, for the line that says what already sends it.
    var last by remember(view) { mutableStateOf<OutputTarget?>(null) }
    var page by remember(view) { mutableIntStateOf(firstPage) }
    val now by rememberUpdatedState(card)
    val add by rememberUpdatedState(onAdd)
    val remove by rememberUpdatedState(onRemove)

    /** A tap on [t]: see [ActionPicture]. */
    fun tap(t: OutputTarget) {
        val c = now ?: return
        last = t
        if (!c.takes(t)) return
        when {
            t in combo.held -> { combo.clear(); add(listOf(t)) }
            combo.held.isEmpty() && c.has(t) -> remove(t)
            ActionDrawing.isModifier(t) -> combo.hold(t)
            else -> { val all = combo.held + t; combo.clear(); add(all) }
        }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth.value >= ActionDrawing.WIDE_KEYS * MIN_KEY_DP
        // The names on the keys follow the PC's layout: made anew each time the drawing opens.
        val pages = remember(view, wide, card?.analog) {
            when (view) {
                LibraryView.CONTROLLER -> listOf(ActionDrawing.controller(axes = card?.analog == true))
                LibraryView.MOUSE -> listOf(ActionDrawing.mouse)
                LibraryView.KEYBOARD, LibraryView.LIST, LibraryView.TRY -> if (wide) ActionDrawing.wideKeyboard() else ActionDrawing.narrowKeyboard()
            }
        }
        val at = page.coerceIn(0, pages.lastIndex)
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PictureStatus(card, uses, combo, last)
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val p = pages[at]
                val keys = view == LibraryView.KEYBOARD
                val perUnit = maxWidth.value / p.cols
                // A key is one unit wide; on the other two the smallest part is PAD_KEY units.
                val least = if (keys) MIN_KEY_DP else MIN_KEY_DP / ActionDrawing.PAD_KEY
                val ux = when {
                    keys -> maxOf(perUnit, least)
                    else -> maxOf(minOf(perUnit, maxHeight.value / p.rows), least)
                }
                val uy = if (keys) maxOf(minOf(maxHeight.value / p.rows, ux * MAX_KEY_ASPECT), least) else ux
                // Scrolls only when it doesn't fit at a thumb's size.
                val sideways = ux * p.cols > maxWidth.value + 0.5f
                val down = uy * p.rows > maxHeight.value + 0.5f
                Box(
                    Modifier.fillMaxSize()
                        .then(if (down) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                        .then(if (sideways) Modifier.horizontalScroll(rememberScrollState()) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    PicturePage(p, ux, uy, view, card, uses, combo.held, dragging, ::tap, onDrag)
                }
            }
            if (pages.size > 1) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for ((i, p) in pages.withIndex()) EditorSegment(p.label, i == at, { page = i }, Modifier.weight(1f))
            }
        }
    }
}

/** The line over a drawing: the combo being made, what already sends the last thing tapped, or how it works. */
@Composable
private fun PictureStatus(card: PictureCard?, uses: ActionUses, combo: PictureCombo, last: OutputTarget?) {
    val colors = MaterialTheme.colorScheme
    val held = combo.held
    val by = last?.let { uses.others(it, card?.control) }.orEmpty()
    val name = last?.let { Describe.shortTarget(it).removePrefix("Key ") }
    Row(Modifier.fillMaxWidth().height(if (held.isEmpty()) 22.dp else 40.dp).padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            when {
                card == null -> "Select an action first."
                held.isNotEmpty() -> held.joinToString(" + ") { Describe.shortTarget(it).removePrefix("Key ") } + " + …  tap a key, or it again to add it alone"
                last != null && !card.takes(last) -> "$name can't go on this action."
                by.isNotEmpty() -> "$name is also on " + by.joinToString(", ")
                else -> "Tap to add, a lit one to remove. Hold to drag."
            },
            color = if (held.isNotEmpty()) colors.primary else colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (held.isNotEmpty()) Text(
            "Cancel",
            color = colors.primary,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.clickable { combo.clear() }.padding(horizontal = 12.dp, vertical = 12.dp),
        )
    }
}

/** [page]'s parts, [ux] by [uy] dp per unit, over the drawing's own lines. */
@Composable
private fun PicturePage(
    page: ActionPage,
    ux: Float,
    uy: Float,
    view: LibraryView,
    card: PictureCard?,
    uses: ActionUses,
    held: List<OutputTarget>,
    dragging: OutputTarget?,
    onTap: (OutputTarget) -> Unit,
    onDrag: (OutputTarget, Offset) -> Unit,
) {
    val line = MaterialTheme.colorScheme.outlineVariant
    // What sends each part, worked out once per edit and page.
    val names = remember(page, uses, card?.control) { page.spots.map { uses.others(it.target, card?.control) } }
    Layout(
        content = {
            page.spots.forEachIndexed { i, s ->
                PictureKey(
                    s, names[i],
                    enabled = card?.takes?.invoke(s.target) == true,
                    lit = card?.has?.invoke(s.target) == true || s.target == dragging,
                    held = s.target in held,
                    onTap = onTap, onDrag = onDrag,
                )
            }
        },
        modifier = Modifier.drawBehind {
            val u = ux.dp.toPx()
            when (view) {
                LibraryView.CONTROLLER -> with(ControllerDrawing) { drawController(u, line) }
                LibraryView.MOUSE -> with(MouseDrawing) { drawMouse(u, line, GpColor.accent) }
                LibraryView.KEYBOARD, LibraryView.LIST, LibraryView.TRY -> Unit
            }
        },
    ) { parts, _ ->
        val px = ux.dp.toPx()
        val py = uy.dp.toPx()
        // On the keyboard the gap is the board's; the other two are drawn with theirs.
        val gap = if (view == LibraryView.KEYBOARD) 3.dp.toPx() else 1.5.dp.toPx()
        val placed = parts.mapIndexed { i, m ->
            val s = page.spots[i]
            m.measure(Constraints.fixed((s.w * px - gap).roundToInt().coerceAtLeast(1), (s.h * py - gap).roundToInt().coerceAtLeast(1)))
        }
        layout((page.cols * px).roundToInt(), (page.rows * py).roundToInt()) {
            placed.forEachIndexed { i, p ->
                val s = page.spots[i]
                p.place((s.x * px + gap / 2).roundToInt(), (s.y * py + gap / 2).roundToInt())
            }
        }
    }
}

/** One key or button of a drawing: dim where the action can't take it, lit when it has it, bracketed while [held] for a combo. */
@Composable
private fun PictureKey(
    spot: DrawnAction,
    usedBy: List<String>,
    enabled: Boolean,
    lit: Boolean,
    held: Boolean,
    onTap: (OutputTarget) -> Unit,
    onDrag: (OutputTarget, Offset) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val drag by rememberUpdatedState(onDrag)
    val used = usedBy.isNotEmpty()
    val accent = colors.primary
    val ink = when {
        lit -> GpColor.accentText
        held -> accent
        enabled -> colors.onSurface
        else -> colors.onSurface.copy(alpha = 0.3f)
    }
    // The two blades on the mouse's flank show less of their left side.
    val thumb = (spot.target as? OutputTarget.Mouse)?.button.let { it == MouseButton.FORWARD || it == MouseButton.BACK }
    val says = Describe.target(spot.target) + if (used) ", also on " + usedBy.joinToString(", ") else ""
    Box(
        Modifier
            .dragSource(spot.target, coords) { drag(spot.target, it) }
            .clickable(enabled = enabled) { onTap(spot.target) }
            .semantics(mergeDescendants = true) { contentDescription = says }
            .drawWithCache {
                val own = MouseDrawing.outline(spot, size.width, size.height) ?: ControllerDrawing.outline(spot, size.width, size.height)
                val glass = if (lit) litGlass(size, accent) else restGlass(size, accent, if (held) 2.4f else 1f)
                val box = cutPath(Offset.Zero, size, KEY_CUT.toPx())
                onDrawBehind {
                val line = when {
                    lit || held -> accent
                    !enabled -> colors.outlineVariant.copy(alpha = 0.35f)
                    else -> colors.outlineVariant
                }
                if (own == null) {
                    if (enabled || lit) drawPath(box, glass)
                    cutBox(Color.Transparent, line, KEY_CUT)
                } else {
                    if (enabled || lit) drawPath(own, glass)
                    drawPath(own, line, style = Stroke(EDITOR_LINE.toPx()))
                }
                if (used && own == null) usedMark(if (enabled) accent.copy(alpha = 0.85f) else accent.copy(alpha = 0.35f))
                if (used && own != null) drawPath(own, accent.copy(alpha = if (enabled) 0.7f else 0.25f), style = Stroke(EDITOR_LINE.toPx()))
                if (held) brackets(accent, 7.dp, 2.dp)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.offset(x = if (thumb) 5.dp else 0.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (ControllerDrawing.hasSymbol(spot.target)) Canvas(Modifier.size(24.dp)) { with(ControllerDrawing) { symbol(spot.target, ink) } }
            else Text(
                spot.label,
                color = ink,
                fontSize = when {
                    spot.label.length == 1 -> 15.sp
                    spot.label.length <= 3 -> 12.sp
                    else -> 10.sp
                },
                lineHeight = 15.sp,
                fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1, softWrap = false, textAlign = TextAlign.Center,
            )
            // A symbol has no room for a name under it, and "A" under A says nothing: the lit outline marks both.
            if (used && !ControllerDrawing.hasSymbol(spot.target) && usedBy.first().removePrefix("Controller ") != spot.label) Text(
                usedBy.first().removePrefix("Controller ") + if (usedBy.size > 1) " +" + (usedBy.size - 1) else "",
                color = accent.copy(alpha = if (enabled) 0.8f else 0.35f),
                fontSize = 7.5.sp, lineHeight = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 3.dp),
            )
        }
    }
}

private val KEY_CUT = 5.dp

/** The mark of something sent already: the top right corner filled. */
private fun DrawScope.usedMark(color: Color) {
    val s = 6.dp.toPx()
    val o = EDITOR_LINE.toPx()
    drawPath(Path().apply { moveTo(size.width - s - o, o); lineTo(size.width - o, o); lineTo(size.width - o, s + o); close() }, color)
}
