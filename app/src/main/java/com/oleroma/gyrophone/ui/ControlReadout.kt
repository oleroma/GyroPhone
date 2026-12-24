package com.oleroma.gyrophone.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oleroma.gyrophone.core.model.ActionUses
import com.oleroma.gyrophone.core.model.AttachedPad
import com.oleroma.gyrophone.core.model.BindableInput
import com.oleroma.gyrophone.core.model.Bindings
import com.oleroma.gyrophone.core.model.ButtonHow
import com.oleroma.gyrophone.core.model.CheckKind
import com.oleroma.gyrophone.core.model.ControlSummary
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.KeyTiming
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.MappingCheck
import com.oleroma.gyrophone.core.model.MappingChecks
import com.oleroma.gyrophone.core.model.MappingProfiles
import com.oleroma.gyrophone.core.model.MappingSet
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.PhysicalDevice
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.Trigger
import com.oleroma.gyrophone.core.model.Triggers
import com.oleroma.gyrophone.core.model.Workspace
import com.oleroma.gyrophone.core.model.WorkspaceDefaults
import com.oleroma.gyrophone.core.model.WorkspaceMappings
import com.oleroma.gyrophone.core.model.nothing

/** What the mapping editor knows of the edited control as a whole, worked out once per edit ([rememberControlFacts]). */
internal class ControlFacts(
    /** The control's workspace with the edit in it (a physical control's: with its device's mappings). */
    val workspace: Workspace,
    /** The control's own mappings, in every layer, and what it takes from the level above. */
    val watched: List<Mapping>,
    val uses: ActionUses,
    val summary: String,
    val checks: List<MappingCheck>,
    /** Its Tap time (ms) in the edited layer. */
    val tapMs: Int,
)

/**
 * The [ControlFacts] of [control] in layer [set] of [level]. [mappings]: the edited list (the workspace's, or the
 * [device]'s for a physical control, whose [inputs] are its cards and [timings] its keys' own settings).
 * [parent]: what the level above maps its actions to, where it takes that.
 */
@Composable
internal fun rememberControlFacts(
    level: Workspace,
    control: TouchControl,
    set: Int,
    mappings: List<Mapping>,
    parent: List<Mapping>,
    device: PhysicalDevice?,
    inputs: List<BindableInput>,
    timings: List<KeyTiming>?,
): ControlFacts = remember(level, control, set, mappings, parent, device, inputs, timings) {
    val touchpad = control.isTouchpadStandIn
    val physical = device != null
    val w = when (device) {
        null -> level
        PhysicalDevice.CONTROLLER -> level.copy(pads = listOf(AttachedPad(WorkspaceMappings.PRESET_PAD, mappings = mappings)), keyTimings = timings.orEmpty())
        PhysicalDevice.KEYBOARD -> level.copy(keyboard = mappings, keyTimings = timings.orEmpty())
        PhysicalDevice.MOUSE -> level.copy(mouse = mappings, keyTimings = timings.orEmpty())
        PhysicalDevice.PHONE -> level.copy(phone = mappings, keyTimings = timings.orEmpty())
    }
    val all = mappings.filter { m ->
        when {
            physical -> Triggers.base(m.source).let { b -> inputs.any { i -> i.sources.any { Bindings.sameSource(it, m.source) || Bindings.sameSource(it, b) } } }
            touchpad -> MappingProfiles.touchId(m.source) == null
            else -> MappingProfiles.touchId(m.source) == control.id
        }
    }
    val here = all.filter { it.set == set }
    // The level above's, chip by chip as the cards show them; its gyro only plays along, so it isn't named.
    val taken = if (set != MappingSet.BASE) emptyList() else parent.filter { p ->
        !p.target.nothing && p.source !is InputSource.Gyro && here.none { o ->
            (o.source == p.source && (o.target == p.target || o.target == OutputTarget.Off(p.target))) ||
                (o.target == OutputTarget.NoOutput && o.source == Triggers.base(p.source))
        }
    }
    val own = here + taken
    val withHow = if (physical) ButtonHow.keys(w, own) else ButtonHow.touch(w, own)
    val uses = ActionUses.of(w)
    val layer = if (set == MappingSet.BASE) w else WorkspaceDefaults.layered(w, MappingSet.BASE, listOf(set))
    fun tapMs(s: InputSource): Int = when {
        physical -> ButtonHow.keyOf(s)?.let { ButtonHow.timingOf(w.keyTimings, it)?.longPressMs } ?: layer.longPressMs
        touchpad -> layer.longPressMs
        else -> control.longPress(layer)
    }
    ControlFacts(
        w, all + taken, uses,
        ControlSummary.of(withHow, w.sets) { s -> inputs.firstOrNull { s in it.sources }?.label.takeIf { physical } },
        MappingChecks.of(w, control.takeUnless { touchpad || physical }, set, withHow, all, uses, ::tapMs),
        tapMs(inputs.firstOrNull()?.sources?.firstOrNull() ?: InputSource.Touch(control.id)),
    )
}

/** Lines of the summary shown until it is tapped. */
private const val SUMMARY_LINES = 2

/**
 * The head of the mapping editor's cards: what the control does now in plain words ([summary], two lines until
 * tapped) and what is worth knowing about it ([checks]). A tap on a check goes to what it is about ([onCheck]);
 * one with a fix has a button that applies it ([onFix]).
 */
@Composable
internal fun ControlReadout(
    summary: String,
    checks: List<MappingCheck>,
    onCheck: (MappingCheck) -> Unit,
    onFix: (MappingCheck) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (summary.isEmpty() && checks.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Column(
        modifier.fillMaxWidth().drawBehind {
            // A line down its left with a short foot: a readout, not another card.
            val w = 1.5.dp.toPx()
            drawLine(colors.primary.copy(alpha = 0.7f), Offset(w / 2, 0f), Offset(w / 2, size.height), w)
            drawLine(colors.primary.copy(alpha = 0.7f), Offset(0f, w / 2), Offset(8.dp.toPx(), w / 2), w)
            drawLine(colors.primary.copy(alpha = 0.7f), Offset(0f, size.height - w / 2), Offset(8.dp.toPx(), size.height - w / 2), w)
        }.padding(start = 12.dp, top = 5.dp, bottom = 5.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (summary.isNotEmpty()) Text(
            summary,
            color = colors.onSurface,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = if (open) Int.MAX_VALUE else SUMMARY_LINES,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().clickable { open = !open },
        )
        for (c in checks) CheckRow(c, { onCheck(c) }, { onFix(c) })
    }
}

/** One check: a small mark (a problem's is a filled warning triangle, else a hollow diamond), its words, its fix. */
@Composable
private fun CheckRow(check: MappingCheck, onClick: () -> Unit, onFix: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tint = if (check.kind.problem) colors.error else colors.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().heightIn(min = 40.dp)
            .then(if (check.source != null || check.set != null) Modifier.clickable(onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(9.dp).drawBehind {
            val w = size.width
            val p = Path().apply {
                if (check.kind.problem) { moveTo(w / 2, 0f); lineTo(w, w); lineTo(0f, w) }
                else { moveTo(w / 2, 0f); lineTo(w, w / 2); lineTo(w / 2, w); lineTo(0f, w / 2) }
                close()
            }
            if (check.kind.problem) drawPath(p, tint) else drawPath(p, tint, style = Stroke(1.dp.toPx()))
        })
        Text(check.text, color = tint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        val action = check.fixLabel?.takeIf { check.fix.isNotEmpty() } ?: "Tap time".takeIf { check.kind == CheckKind.TAP_WAITS }
        // Drawn lower than the finger gets.
        if (action != null) Box(
            Modifier.heightIn(min = 40.dp).clickable { if (check.fix.isNotEmpty()) onFix() else onClick() }, contentAlignment = Alignment.Center,
        ) {
            Text(
                action,
                color = colors.primary,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .drawBehind { cutBox(colors.primary.copy(alpha = 0.10f), colors.primary.copy(alpha = 0.6f), 5.dp) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

/**
 * When what is tapped in the library fires on the selected card: one of the [triggers] it offers, On touch first.
 * [nameOf] names each as the card's chips do.
 */
@Composable
internal fun WhenStrip(triggers: List<Trigger>, chosen: Trigger, nameOf: (Trigger) -> String, onChoose: (Trigger) -> Unit, modifier: Modifier = Modifier) {
    // Scrolls rather than cuts a name short.
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        EditorTag("Adds as", Modifier.padding(end = 6.dp))
        for (t in triggers) EditorSegment(nameOf(t), t == chosen, { onChoose(t) }, Modifier.widthIn(min = 44.dp))
    }
}
