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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
    Box(Modifier.weight(1f).size(GpDim.hairline).background(GpColor.hairline))
}

/** The short upright mark before a heading. */
@Composable
internal fun GpTick(color: Color = GpColor.accent, height: Dp = 10.dp) = Box(Modifier.size(2.dp, height).background(color))

/** A panel: one step above the page, a hairline round it and a bracket at each corner. */
internal fun Modifier.gpPanel(fill: Color = GpColor.surface1, line: Color = GpColor.hairline, bracket: Color = GpColor.edge): Modifier = drawBehind {
    val w = GpDim.hairline.toPx()
    drawRect(fill)
    frame(line, w)
    brackets(bracket, w, 7.dp.toPx())
}

private fun DrawScope.frame(color: Color, w: Float) {
    drawRect(color, Offset.Zero, Size(size.width, w))
    drawRect(color, Offset(0f, size.height - w), Size(size.width, w))
    drawRect(color, Offset.Zero, Size(w, size.height))
    drawRect(color, Offset(size.width - w, 0f), Size(w, size.height))
}

/** An L of [len] at each corner. */
private fun DrawScope.brackets(color: Color, w: Float, len: Float) {
    for (right in 0..1) for (bottom in 0..1) {
        drawRect(color, Offset(right * (size.width - len), bottom * (size.height - w)), Size(len, w))
        drawRect(color, Offset(right * (size.width - w), bottom * (size.height - len)), Size(w, len))
    }
}

/** [content] in a [gpPanel]. */
@Composable
internal fun GpPanel(modifier: Modifier = Modifier, spacing: Dp = 6.dp, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().gpPanel().padding(horizontal = GpDim.gapL, vertical = 10.dp), Arrangement.spacedBy(spacing), content = content,
)

/** Fades the end of a sideways scrolling row that goes on past the edge. */
internal fun Modifier.moreFade(scroll: ScrollState, color: Color = GpColor.bg): Modifier = drawWithContent {
    drawContent()
    val w = 28.dp.toPx()
    if (scroll.canScrollForward) drawRect(Brush.horizontalGradient(listOf(Color.Transparent, color), size.width - w, size.width), Offset(size.width - w, 0f), Size(w, size.height))
    if (scroll.canScrollBackward) drawRect(Brush.horizontalGradient(listOf(color, Color.Transparent), 0f, w), Offset.Zero, Size(w, size.height))
}

// Buttons

private val BUTTON_PADDING = PaddingValues(horizontal = 16.dp, vertical = 6.dp)

/** The buttons' shared body. [edge] gets the content colour, and null for a disabled one. */
@Composable
private fun GpButton(
    onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape, colors: ButtonColors, padding: PaddingValues,
    edge: (Color?) -> Color?, content: @Composable RowScope.() -> Unit,
) = androidx.compose.material3.Button(
    onClick, modifier.heightIn(min = 36.dp), enabled, shape, colors, elevation = null,
    border = edge(if (enabled) colors.contentColor else null)?.let { BorderStroke(GpDim.hairline, it) },
    contentPadding = padding, content = content,
)

/** The one thing to do next on a page or in a dialog. */
@Composable
internal fun Button(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = GpShape.button,
    colors: ButtonColors = ButtonDefaults.buttonColors(GpColor.accentFill, GpColor.accentText, GpColor.surface2, GpColor.textOff),
    contentPadding: PaddingValues = BUTTON_PADDING, content: @Composable RowScope.() -> Unit,
) = GpButton(onClick, modifier, enabled, shape, colors, contentPadding, { if (it == null) GpColor.hairline else GpColor.accent }, content)

/** A second action beside a [Button], or a page's own. */
@Composable
internal fun OutlinedButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = GpShape.button,
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(contentColor = GpColor.text, disabledContentColor = GpColor.textOff),
    contentPadding: PaddingValues = BUTTON_PADDING, content: @Composable RowScope.() -> Unit,
) = GpButton(
    onClick, modifier, enabled, shape, colors, contentPadding,
    { if (it == null) GpColor.hairline else if (it == GpColor.text) GpColor.edge else it.copy(alpha = 0.6f) }, content,
)

/** A filled but quiet button, such as an editor's Done. */
@Composable
internal fun FilledTonalButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = GpShape.button,
    colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(GpColor.surface3, GpColor.text, GpColor.surface2, GpColor.textOff),
    contentPadding: PaddingValues = BUTTON_PADDING, content: @Composable RowScope.() -> Unit,
) = GpButton(onClick, modifier, enabled, shape, colors, contentPadding, { if (it == null) GpColor.hairline else GpColor.edge }, content)

/** Text to tap: the least prominent button. */
@Composable
internal fun TextButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = GpShape.chip,
    colors: ButtonColors = ButtonDefaults.textButtonColors(contentColor = GpColor.accent, disabledContentColor = GpColor.textOff),
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 6.dp), content: @Composable RowScope.() -> Unit,
) = GpButton(onClick, modifier, enabled, shape, colors, contentPadding, { null }, content)

// Choices

/** One choice of a few: a hairline box, lit with an accent edge when [selected]. */
@Composable
internal fun FilterChip(
    selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null, trailingIcon: (@Composable () -> Unit)? = null, shape: Shape = GpShape.chip,
) {
    val fill by animateColorAsState(if (selected && enabled) GpColor.accentFill else Color.Transparent, tween(GP_MOTION_MS), label = "chip")
    val edge = when {
        !enabled -> GpColor.hairline
        selected -> GpColor.accent
        else -> GpColor.edge
    }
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
            Modifier.heightIn(min = 32.dp).clip(shape).background(fill).indication(source, ripple()).border(GpDim.hairline, edge, shape).padding(horizontal = 12.dp, vertical = 5.dp),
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
    modifier.fillMaxWidth().padding(vertical = 2.dp).border(GpDim.hairline, GpColor.edge, GpShape.chip).padding(GpDim.hairline),
) {
    labels.forEachIndexed { i, label ->
        val on = i == picked
        Box(
            Modifier.weight(1f).heightIn(min = 42.dp).selectable(on, role = Role.RadioButton) { onPick(i) }
                .background(if (on) GpColor.accentFill else Color.Transparent)
                .drawBehind { if (on) underline(GpColor.accent) },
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
        .drawBehind { if (selected) underline(GpColor.accent) }
        .padding(horizontal = 12.dp),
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
        if (checked && enabled) drawRect(GpColor.accentFill, o, Size(w, h))
        drawRect(edge, o, Size(w, h), style = androidx.compose.ui.graphics.drawscope.Stroke(line))
        val pad = 4.dp.toPx()
        val tw = 13.dp.toPx()
        val thumb = if (!enabled) GpColor.edge else if (checked) GpColor.accent else GpColor.textDim
        drawRect(thumb, Offset(o.x + pad + (w - 2 * pad - tw) * at, o.y + pad), Size(tw, h - 2 * pad))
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
