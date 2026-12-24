package com.oleroma.gyrophone.core.model

/** What a [MappingCheck] is about. */
enum class CheckKind {
    /** The control maps nothing anywhere. */
    NOTHING_MAPPED,

    /** A tap fires late, because a double tap does something else. */
    TAP_WAITS,

    /** What is mapped here can't fire. */
    CANT_FIRE,

    /** A layer this control switches on that nothing in it leaves. */
    NO_WAY_BACK,

    /** Another control sends the same (only worth knowing). */
    ALSO_ELSEWHERE,
    ;

    /** Something doesn't work as mapped; the others only say how it behaves. */
    val problem: Boolean get() = this == CANT_FIRE || this == NO_WAY_BACK
}

/**
 * One hint in the mapping editor: [text] in plain words, about [source] (its card, when it has one) and layer
 * [set] (null: none in particular). [fix]: mappings that would settle it, added with one tap ([fixLabel]).
 */
data class MappingCheck(
    val kind: CheckKind,
    val text: String,
    val source: InputSource? = null,
    val set: Int? = null,
    val fix: List<Mapping> = emptyList(),
    val fixLabel: String? = null,
)

/**
 * Looks one control's mappings over for what will surprise: only what is certain from the mappings themselves,
 * so a hint is never a guess. Worked out while the editor is open, once per edit.
 */
object MappingChecks {
    /** How many outputs [CheckKind.ALSO_ELSEWHERE] names before "+2". */
    private const val MAX_NAMED = 2

    /**
     * The checks of a control: [own] is what it does in layer [set] (its own mappings and what it takes from the
     * level above, its button's How on them), [all] its own in every layer. [w]: its workspace with the edit in
     * it. [control]: the touch control; null for the touchpad or a physical one. [uses]: [ActionUses.of] [w].
     * [tapMs]: the Tap time of an input.
     */
    fun of(
        w: Workspace,
        control: TouchControl?,
        set: Int,
        own: List<Mapping>,
        all: List<Mapping>,
        uses: ActionUses,
        tapMs: (InputSource) -> Int,
    ): List<MappingCheck> = listOfNotNull(
        nothingMapped(control, own, all),
        flickStick(w, control, own),
        neverOn(w, set, all),
        missingLayer(w, own),
    ) + noWayBack(w, set, own) + tapWaits(own, tapMs) + listOfNotNull(alsoElsewhere(control, set, own, uses))

    private fun nothingMapped(control: TouchControl?, own: List<Mapping>, all: List<Mapping>): MappingCheck? {
        if (control == null || control.flick || control.gyro.any { it.anyGyro }) return null
        if ((own + all).any { !it.target.nothing }) return null
        val what = if (control.kind == TouchKind.STICK) "stick" else "button"
        return MappingCheck(CheckKind.NOTHING_MAPPED, "This $what does nothing yet. Pick an action, or drag one onto a card.")
    }

    /** A flick stick turns the camera itself: its mappings see it at rest. */
    private fun flickStick(w: Workspace, control: TouchControl?, own: List<Mapping>): MappingCheck? {
        if (control == null || control.kind != TouchKind.STICK || !control.flick) return null
        val s = own.firstOrNull { !it.target.nothing && (it.source is InputSource.TouchStick || it.source is InputSource.TouchStickDiagonal) }?.source
        return when {
            w.gyro.gameCountsPer360 <= 0f ->
                MappingCheck(CheckKind.CANT_FIRE, "Flick stick needs the workspace's game set first (Settings, Gyro, Game). Until then this stick does nothing.")
            s != null -> MappingCheck(CheckKind.CANT_FIRE, "Flick stick is on, so this stick's directions send nothing.", s)
            else -> null
        }
    }

    /** Everything in [w] that can change the layer: its own mappings and its devices'. */
    private fun everything(w: Workspace): List<Mapping> = w.mappings + w.pads.flatMap { it.mappings } + w.keyboard + w.mouse + w.phone

    private fun layerName(w: Workspace, set: Int): String =
        if (set == MappingSet.BASE) "Base" else w.sets.firstOrNull { it.id == set }?.label ?: Describe.setName(set)

    /** The layer edited has mappings of this control, but nothing in the workspace switches it on. */
    private fun neverOn(w: Workspace, set: Int, all: List<Mapping>): MappingCheck? {
        if (set == MappingSet.BASE || w.sets.none { it.id == set } || all.none { it.set == set && !it.target.nothing }) return null
        if (everything(w).any { (it.target as? OutputTarget.Layer)?.set == set }) return null
        return MappingCheck(CheckKind.CANT_FIRE, "Nothing switches ${layerName(w, set)} on yet. Map a Layer action to it, from Layers.", set = set)
    }

    private fun missingLayer(w: Workspace, own: List<Mapping>): MappingCheck? {
        val m = own.firstOrNull { m -> (m.target as? OutputTarget.Layer)?.let { t -> t.set != MappingSet.BASE && w.sets.none { it.id == t.set } } == true } ?: return null
        return MappingCheck(CheckKind.CANT_FIRE, Describe.shortTarget(m.target) + " goes to a layer that no longer exists.", m.source)
    }

    /** [t] leaves layer [set]: to another layer, back, or to another workspace (which starts in Base). */
    private fun leaves(t: OutputTarget, set: Int): Boolean = when (t) {
        is OutputTarget.Layer -> t.set != set
        OutputTarget.LayerBack, OutputTarget.PreviousWorkspace, OutputTarget.NextWorkspace -> true
        else -> false
    }

    /**
     * Each layer [own] switches on for good (not while held) that maps nothing leading out of it. An override goes
     * when its own input is pressed again, so it only counts once the layer maps that input to something else.
     */
    private fun noWayBack(w: Workspace, set: Int, own: List<Mapping>): List<MappingCheck> {
        val everything = everything(w)
        return own.filter { m -> (m.target as? OutputTarget.Layer)?.let { !it.whileHeld && it.set != MappingSet.BASE && it.set != set } == true }
            .distinctBy { it.target }
            .mapNotNull { m ->
                val t = m.target as OutputTarget.Layer
                if (w.sets.none { it.id == t.set }) return@mapNotNull null
                // An override keeps everything it does not map itself, from any layer below.
                val inUse = if (!t.override) everything.filter { it.set == t.set } else {
                    val covered = everything.filter { it.set == t.set }.mapTo(HashSet()) { it.source }
                    everything.filter { it.set == t.set || it.source !in covered }
                }
                if (inUse.any { leaves(it.target, t.set) || (t.override && it.target is OutputTarget.Layer) }) return@mapNotNull null
                val free = everything.none { it.set == t.set && it.source == m.source }
                MappingCheck(
                    CheckKind.NO_WAY_BACK, "${layerName(w, t.set)} has no way back: nothing in it leaves the layer.",
                    m.source, t.set,
                    fix = if (free) listOf(Mapping(m.source, OutputTarget.LayerBack, t.set)) else emptyList(),
                    fixLabel = if (free) "Add Layer back" else null,
                )
            }
    }

    /** What [s] sends in [own], with each chip's How: a tap waits when its double tap's differs (as the engine tells them apart). */
    private fun shapes(own: List<Mapping>, s: InputSource?): Set<Pair<OutputTarget, Pair<How, Int>>> =
        own.filter { it.source == s && !it.target.nothing }.mapTo(HashSet()) { it.target to (it.options ?: MapOptions()).shape }

    /** Each input whose tap waits out the Tap time for a double tap. */
    private fun tapWaits(own: List<Mapping>, tapMs: (InputSource) -> Int): List<MappingCheck> =
        own.filter { Triggers.of(it.source) == Trigger.TAP }.map { Triggers.base(it.source) }.distinct()
            // A quick swipe fires at once.
            .filter { Triggers.supports(it) && !Triggers.isSwipe(it) }
            .mapNotNull { base ->
                val tap = shapes(own, Triggers.with(base, Trigger.TAP))
                val double = shapes(own, Triggers.with(base, Trigger.DOUBLE_TAP))
                if (tap.isEmpty() || double.isEmpty() || tap == double) return@mapNotNull null
                MappingCheck(
                    CheckKind.TAP_WAITS,
                    "Tap waits ${tapMs(base)} ms after the lift, in case a Double tap comes. A shorter Tap time makes it faster.", base,
                )
            }

    /** An output worth telling about when two controls send it: a key, a button or a wheel step. */
    private fun shared(t: OutputTarget): Boolean =
        t is OutputTarget.Key || t is OutputTarget.Pad || t is OutputTarget.Mouse || t is OutputTarget.Wheel ||
            (t is OutputTarget.PadAxis && t.axis.isTrigger)

    private fun alsoElsewhere(control: TouchControl?, set: Int, own: List<Mapping>, uses: ActionUses): MappingCheck? {
        if (control == null) return null
        val found = own.map { it.target }.filter(::shared).distinctBy { ActionUses.keyOf(it) }.mapNotNull { t ->
            val on = uses.of(t).filter { it.control != null && it.control != control.id && it.set == set }.map { it.name }.distinct()
            if (on.isEmpty()) null else Describe.shortTarget(t).removePrefix("Key ") + " on " + on.take(MAX_NAMED).joinToString(", ") + if (on.size > MAX_NAMED) " +${on.size - MAX_NAMED}" else ""
        }
        if (found.isEmpty()) return null
        return MappingCheck(
            CheckKind.ALSO_ELSEWHERE,
            "Also mapped elsewhere: " + found.take(MAX_NAMED).joinToString("; ") + if (found.size > MAX_NAMED) "; +${found.size - MAX_NAMED} more" else "",
        )
    }
}
