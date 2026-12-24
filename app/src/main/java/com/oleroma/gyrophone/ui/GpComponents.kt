package com.oleroma.gyrophone.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.indication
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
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

/** [text] small and quiet: section names, tags, units. */
@Composable
internal fun GpTag(text: String, modifier: Modifier = Modifier, color: Color = GpColor.textDim) =
    Text(text, modifier, color = color, style = GpText.tag, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** A page's name in its title row. */
@Composable
internal fun GpPageTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = GpColor.text, style = GpText.page, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** A heading inside a panel: [text] in [color]. */
@Composable
internal fun GpHeading(text: String, modifier: Modifier = Modifier, color: Color = GpColor.accent) =
    GpTag(text, modifier.fillMaxWidth().padding(top = 4.dp), color)

/** A short upright mark in the [color] of what it stands beside: a curve, a layer, a direction, a step. */
@Composable
internal fun GpTick(color: Color = GpColor.accent, height: Dp = 10.dp) = Box(Modifier.size(2.dp, height).background(color))

/** A panel on a page. */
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

/** One choice of a few: a quiet pane, lit with an accent edge when [selected]. */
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
        val source = remember { MutableInteractionSource() }
        Box(
            Modifier.weight(1f).heightIn(min = GpDim.touch).selectable(on, source, null, role = Role.RadioButton) { onPick(i) }
                .gpGlass(GpShape.button, on, touchBox = GpDim.touch).padding(vertical = 4.dp).clip(GpShape.button).indication(source, ripple()),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, color = if (on) GpColor.accentText else GpColor.textDim, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A page's tab: its name, underlined in the accent when [selected]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun GpTab(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null) = Box(
    modifier.heightIn(min = GpDim.touch)
        .combinedClickable(role = Role.Tab, onLongClick = onLongClick, onClick = onClick)
        .semantics { this.selected = selected }
        .drawWithCache {
            val c = GpColor.accent
            onDrawBehind {
                if (!selected) return@onDrawBehind
                underline(c)
            }
        }
        .padding(horizontal = 14.dp),
    contentAlignment = Alignment.Center,
) {
    Text(text, color = if (selected) GpColor.text else GpColor.textDim, style = MaterialTheme.typography.labelLarge, maxLines = 1)
}

/** A short round line under the tab's name. */
private fun DrawScope.underline(color: Color) {
    val side = 14.dp.toPx()
    val y = size.height - 4.dp.toPx()
    drawLine(color, Offset(side, y), Offset(size.width - side, y), 2.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
}

/** A slim switch; 52 x 44 dp to the finger. */
@Composable
internal fun Switch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val at by animateFloatAsState(if (checked) 1f else 0f, tween(GP_MOTION_MS), label = "switch")
    val source = remember { MutableInteractionSource() }
    val toggle = if (onCheckedChange == null) Modifier else
        Modifier.toggleable(checked, source, ripple(bounded = false, radius = 24.dp), enabled, Role.Switch, onCheckedChange)
    Canvas(modifier.then(toggle).size(52.dp, GpDim.touch)) {
        val w = 40.dp.toPx()
        val h = 22.dp.toPx()
        val o = Offset(size.width - w - 2.dp.toPx(), (size.height - h) / 2)
        val body = CornerRadius(h / 2)
        val off = if (enabled) GpColor.surface3 else GpColor.surface2
        drawRoundRect(lerp(off, if (enabled) lerp(GpColor.surface1, GpColor.accent, 0.62f) else GpColor.surface3, at), o, Size(w, h), body)
        val knob = if (!enabled) GpColor.edge else lerp(GpColor.textDim, Color(0xFFF4F6F8), at)
        drawCircle(knob, h / 2 - 3.dp.toPx(), Offset(o.x + h / 2 + (w - h) * at, o.y + h / 2))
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
