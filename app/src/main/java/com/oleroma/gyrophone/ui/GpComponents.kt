package com.oleroma.gyrophone.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.indication
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * The app's basic parts in GP's look (GpTheme.kt). The buttons, chips, switch and menu have the names
 * and parameters of Material's, so the screens of this package pick them up by leaving out the import
 * (as with the dialogs in AppDialogs.kt).
 */

/** [text] in small spaced capitals: section names, tags, units. */
@Composable
internal fun GpTag(text: String, modifier: Modifier = Modifier, color: Color = GpColor.textDim) =
    Text(text.uppercase(), modifier, color = color, style = GpText.tag, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** A page's name in its title row. */
@Composable
internal fun GpPageTitle(text: String, modifier: Modifier = Modifier) =
    Text(text.uppercase(), modifier, color = GpColor.text, style = GpText.page, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** A heading inside a panel: a tick, [text] in small capitals and a hairline to the end. */
@Composable
internal fun GpHeading(text: String, modifier: Modifier = Modifier, color: Color = GpColor.accent) = Row(
    modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    GpTick(color)
    GpTag(text, color = GpColor.text)
    Box(Modifier.weight(1f).size(GpDim.hairline).background(Brush.horizontalGradient(listOf(color.copy(alpha = 0.4f), Color.Transparent))))
}

/** The short upright mark before a heading. */
@Composable
internal fun GpTick(color: Color = GpColor.accent, height: Dp = 10.dp) = Box(Modifier.size(2.dp, height).background(color))

/** A panel: glass above the page. */
internal fun Modifier.gpPanel(line: Color? = null): Modifier = gpPanelGlass(line = line)

/** [content] in a [gpPanel]. */
@Composable
internal fun GpPanel(modifier: Modifier = Modifier, spacing: Dp = 6.dp, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().gpPanel().padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(spacing), content = content,
)

/** Fades the end of a sideways scrolling row that goes on past the edge. */
internal fun Modifier.moreFade(scroll: ScrollState): Modifier = graphicsLayer {
    // Only a row that scrolls pays for its own layer.
    compositingStrategy = if (scroll.maxValue > 0) CompositingStrategy.Offscreen else CompositingStrategy.Auto
}.drawWithContent {
    drawContent()
    val w = 28.dp.toPx()
    if (scroll.canScrollForward) drawRect(
        Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - w, size.width), Offset(size.width - w, 0f), Size(w, size.height), blendMode = BlendMode.DstIn,
    )
    if (scroll.canScrollBackward) drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, w), Offset.Zero, Size(w, size.height), blendMode = BlendMode.DstIn)
}

// Buttons

private val BUTTON_PADDING = PaddingValues(horizontal = 16.dp, vertical = 6.dp)

/** The buttons' shared body. [edge] gets the content colour, and null for a disabled one. */
@Composable
private fun GpButton(
    onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape, colors: ButtonColors, padding: PaddingValues,
    /** Drawn as glass, lit for the one to press next; null = text alone. */
    lit: Boolean?, content: @Composable RowScope.() -> Unit,
) = androidx.compose.material3.Button(
    onClick,
    // Material keeps a touch's room round a low button: the glass is drawn inside that, on its own box.
    modifier.heightIn(min = 40.dp).then(
        if (lit == null) Modifier
        else Modifier.gpGlass(shape, lit, enabled, colors.contentColor.takeIf { it != GpColor.text && it != GpColor.accentText }, touchBox = 48.dp)
    ),
    enabled, shape, colors.copy(containerColor = Color.Transparent, disabledContainerColor = Color.Transparent), elevation = null,
    contentPadding = padding, content = content,
)

/** The one thing to do next on a page or in a dialog. */
@Composable
internal fun Button(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = GpShape.button,
    colors: ButtonColors = ButtonDefaults.buttonColors(GpColor.accentFill, GpColor.accentText, GpColor.surface2, GpColor.textOff),
    contentPadding: PaddingValues = BUTTON_PADDING, content: @Composable RowScope.() -> Unit,
) = GpButton(onClick, modifier, enabled, shape, colors, contentPadding, true, content)

/** A second action beside a [Button], or a page's own. */
@Composable
internal fun OutlinedButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = GpShape.button,
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(contentColor = GpColor.text, disabledContentColor = GpColor.textOff),
    contentPadding: PaddingValues = BUTTON_PADDING, content: @Composable RowScope.() -> Unit,
) = GpButton(
    onClick, modifier, enabled, shape, colors, contentPadding,
    false, content,
)

/** A filled but quiet button, such as an editor's Done. */
@Composable
internal fun FilledTonalButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = GpShape.button,
    colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(GpColor.surface3, GpColor.text, GpColor.surface2, GpColor.textOff),
    contentPadding: PaddingValues = BUTTON_PADDING, content: @Composable RowScope.() -> Unit,
) = GpButton(onClick, modifier, enabled, shape, colors, contentPadding, false, content)

/** Text to tap: the least prominent button. */
@Composable
internal fun TextButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = GpShape.chip,
    colors: ButtonColors = ButtonDefaults.textButtonColors(contentColor = GpColor.accent, disabledContentColor = GpColor.textOff),
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 6.dp), content: @Composable RowScope.() -> Unit,
) = GpButton(onClick, modifier, enabled, shape, colors, contentPadding, null, content)

// Choices

/** One choice of a few: a hairline box, lit with an accent edge when [selected]. */
@Composable
internal fun FilterChip(
    selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null, trailingIcon: (@Composable () -> Unit)? = null, shape: Shape = GpShape.chip,
) {
    val text = when {
        !enabled -> GpColor.textOff
        selected -> GpColor.accentText
        else -> GpColor.textDim
    }
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.heightIn(min = GpDim.touch).selectable(selected, source, null, enabled, Role.Checkbox, onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.heightIn(min = 32.dp).gpGlass(shape, selected, enabled).clip(shape).indication(source, ripple()).padding(horizontal = 12.dp, vertical = 5.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
        ) {
            WithContent(text) {
                leadingIcon?.invoke()
                label()
                trailingIcon?.invoke()
            }
        }
    }
}

@Composable
private fun WithContent(color: Color, content: @Composable () -> Unit) =
    androidx.compose.material3.ProvideTextStyle(MaterialTheme.typography.labelLarge) {
        CompositionLocalProvider(LocalContentColor provides color, content = content)
    }

/** One of [labels] always picked, side by side over the whole width. */
@Composable
internal fun GpSegments(labels: List<String>, picked: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier) = Row(
    modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.spacedBy(4.dp),
) {
    labels.forEachIndexed { i, label ->
        val on = i == picked
        Box(
            Modifier.weight(1f).heightIn(min = 42.dp).selectable(on, role = Role.RadioButton) { onPick(i) }
                .gpGlass(GpShape.button, on),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, color = if (on) GpColor.accentText else GpColor.textDim, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A page's tab: its name over the row's hairline, underlined in the accent when [selected]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun GpTab(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null) = Box(
    modifier.heightIn(min = GpDim.touch)
        .combinedClickable(role = Role.Tab, onLongClick = onLongClick, onClick = onClick)
        .semantics { this.selected = selected }
        .drawWithCache {
            val c = GpColor.accent
            // Light rises from the line under the tab in use.
            val glow = Brush.verticalGradient(0f to Color.Transparent, 1f to c.copy(alpha = 0.30f), endY = size.height)
            onDrawBehind {
                if (!selected) return@onDrawBehind
                drawRect(glow)
                underline(lerp(c, Color.White, 0.25f))
            }
        }
        .padding(horizontal = 14.dp),
    contentAlignment = Alignment.Center,
) {
    Text(text, color = if (selected) GpColor.text else GpColor.textDim, style = MaterialTheme.typography.labelLarge, maxLines = 1)
}

private fun DrawScope.underline(color: Color) = drawRect(color, Offset(0f, size.height - 2.dp.toPx()), Size(size.width, 2.dp.toPx()))

/** A slim switch; 52 x 44 dp to the finger. */
@Composable
internal fun Switch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val at by animateFloatAsState(if (checked) 1f else 0f, tween(GP_MOTION_MS), label = "switch")
    val source = remember { MutableInteractionSource() }
    val toggle = if (onCheckedChange == null) Modifier else
        Modifier.toggleable(checked, source, ripple(bounded = false, radius = 24.dp), enabled, Role.Switch, onCheckedChange)
    Canvas(modifier.then(toggle).size(52.dp, GpDim.touch)) {
        val w = 38.dp.toPx()
        val h = 18.dp.toPx()
        val line = GpDim.hairline.toPx()
        val o = Offset(size.width - w - 2.dp.toPx(), (size.height - h) / 2)
        val edge = if (!enabled) GpColor.hairline else if (checked) GpColor.accent else GpColor.edge
        val body = Path().apply {
            val k = h * 0.4f
            moveTo(o.x + k, o.y); lineTo(o.x + w, o.y); lineTo(o.x + w, o.y + h - k); lineTo(o.x + w - k, o.y + h); lineTo(o.x, o.y + h); lineTo(o.x, o.y + k); close()
        }
        drawPath(body, GpColor.glass)
        if (enabled && at > 0f) drawPath(body, Brush.horizontalGradient(0f to edge.copy(alpha = 0.08f), 1f to edge.copy(alpha = 0.75f), startX = o.x, endX = o.x + w), alpha = at)
        drawPath(body, if (checked && enabled) edge else edge.copy(alpha = 0.7f), style = androidx.compose.ui.graphics.drawscope.Stroke(line))
        val r = h / 2 - 3.dp.toPx()
        val c = if (!enabled) GpColor.edge else if (checked) lerp(GpColor.accent, Color.White, 0.35f) else GpColor.textDim
        hub(Offset(o.x + h / 2 + (w - h) * at, o.y + h / 2), r, c, lit = checked && enabled)
    }
}

/** A menu that opens under what was tapped. */
@Composable
internal fun DropdownMenu(expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    androidx.compose.material3.DropdownMenu(
        expanded, onDismissRequest, modifier, shape = GpShape.panel, containerColor = GpColor.surface2,
        border = BorderStroke(GpDim.hairline, GpColor.edge), content = content,
    )

/** One line of a list to pick from (a dialog's choices): the whole row taps. */
@Composable
internal fun GpPickRow(text: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = GpDim.touch).padding(horizontal = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(text, Modifier.weight(1f))
    GpChevron(-90f)
}

/** The mark that says there is more: down when open ([turn] 0), pointing at the title when shut (-90). */
@Composable
internal fun GpChevron(turn: Float, color: Color = GpColor.textDim) = Canvas(Modifier.size(20.dp)) {
    val r = 4.dp.toPx()
    androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()).let { s ->
        val p = androidx.compose.ui.graphics.Path().apply { moveTo(center.x - r, center.y - r / 2); lineTo(center.x, center.y + r / 2); lineTo(center.x + r, center.y - r / 2) }
        drawContext.transform.rotate(turn, center)
        drawPath(p, color, style = s)
    }
}
