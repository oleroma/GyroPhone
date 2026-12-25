package com.oleroma.gyrophone.core.model

/**
 * What a control does, in one or two plain sentences, for the top of its mapping editor:
 * "Touch: A while held. Long press: Left Ctrl + C. Swipe up: 1 ×2."
 */
object ControlSummary {
    /**
     * The sentences for [ms]: the mappings of one control in one layer, its button's How already on them
     * ([ButtonHow.touch]). [sets] names the layers. [nameOf] names an input this knows no word for (a physical
     * stick's direction); null from it falls back to [Describe.source]. Empty when nothing is mapped.
     */
    fun of(ms: List<Mapping>, sets: List<MappingSet> = emptyList(), nameOf: (InputSource) -> String? = { null }): String {
        val doing = ms.filter { !it.target.nothing }
        if (doing.isEmpty()) return ""
        // A trigger's axis and its key, or a brake and a trigger axis, are one input: the same words, once.
        val lines = doing.groupBy { it.source }.map { (s, list) -> Line(s, whenText(s, nameOf), list.joined(sets)) }
            .distinctBy { it.at to it.does }
            .sortedWith(compareBy({ order(it.source) }, { Triggers.of(it.source).order }))
        return merged(lines).joinToString(" ") { it.at + ": " + it.does + "." }
    }

    private class Line(val source: InputSource, val at: String, val does: String)

    /**
     * Directions that each do one plain thing read as one sentence ("Up, down, left, right: W, S, A, D"), and a
     * Move's or stick's X and Y as the one thing they are ("Move: Mouse").
     */
    private fun merged(lines: List<Line>): List<Line> {
        val out = ArrayList<Line>()
        for (l in lines) {
            val prev = out.lastOrNull()
            val family = familyOf(l.source)
            if (prev == null || family == null || familyOf(prev.source) != family || prev.does.length > MAX_MERGED) {
                out.add(l); continue
            }
            val whole = pair(prev.does, l.does)
            out[out.lastIndex] = when {
                whole != null -> Line(l.source, axisPairName(l.source) ?: (prev.at + ", " + low(l.at, prev.at)), whole)
                else -> Line(l.source, prev.at + ", " + low(l.at, prev.at), prev.does + ", " + l.does)
            }
        }
        return out
    }

    /** Longer than this, sentences stay apart: a merged one would be a riddle. */
    private const val MAX_MERGED = 24

    /** [at] after [before] in one list: without the words they share ("Swipe up, down"), and without a capital. */
    private fun low(at: String, before: String): String {
        val shared = at.substringBeforeLast(' ', "")
        val rest = if (shared.isNotEmpty() && before.startsWith(shared)) at.substringAfterLast(' ') else at
        return rest.replaceFirstChar { it.lowercase() }
    }

    /** "Mouse X" and "Mouse Y" are the mouse; "LS X" and "LS Y" the left stick. */
    private fun pair(x: String, y: String): String? = when (x to y) {
        "Mouse X" to "Mouse Y" -> "moves the mouse"
        "LS X" to "LS Y" -> "the left stick"
        "RS X" to "RS Y" -> "the right stick"
        "Scroll ↔" to "Scroll" -> "scrolls"
        else -> null
    }

    private fun axisPairName(s: InputSource): String? = when (s) {
        is InputSource.TouchStick, is InputSource.Axis -> "Stick"
        is InputSource.Surface -> fingers(s) + "slide"
        else -> null
    }?.replaceFirstChar { it.uppercase() }

    /** Inputs of one family may share a sentence: a stick's axes or directions, a surface's moves, held directions or quick swipes. */
    private fun familyOf(s: InputSource): Any? = when (s) {
        is InputSource.TouchStick -> listOf("stick", s.half == AxisHalf.FULL, s.outer)
        is InputSource.Axis -> if (s.stage == AxisStage.NONE) listOf("axis", s.half == AxisHalf.FULL) else null
        is InputSource.Surface -> when {
            s.input == SurfaceInput.MOTION_X || s.input == SurfaceInput.MOTION_Y -> listOf("move", s.fingers)
            s.zone != 0 || s.on != Trigger.HOLD -> null
            s.input.holdDirection != null -> listOf("hold", s.fingers)
            s.input.swipeDirection != null -> listOf("quick", s.fingers)
            else -> null
        }
        else -> null
    }

    private val Trigger.order: Int get() = when (this) {
        Trigger.HOLD, Trigger.PRESS -> 0
        Trigger.TAP -> 1
        Trigger.LONG_PRESS -> 2
        Trigger.DOUBLE_TAP -> 3
        Trigger.RELEASE -> 4
    }

    /** Presses first, then swipes and moves, more fingers later, gyro and tilt last. */
    private fun order(s: InputSource): Int = when (s) {
        is InputSource.TouchStick -> if (s.half == AxisHalf.FULL) 0 else if (s.outer) 6 else 4
        is InputSource.TouchStickDiagonal -> 5
        is InputSource.TouchArea -> 8
        is InputSource.Surface -> s.fingers * 10 + when {
            s.input.motion -> 5
            s.input.holdSlot >= 0 -> 3 + s.zone
            s.input.quickSlot >= 0 -> 2
            else -> -8
        }
        is InputSource.Finger -> 9
        is InputSource.Gyro -> 60
        is InputSource.Tilt -> 61
        is InputSource.Shake -> 62
        else -> 1
    }

    private fun fingers(s: InputSource.Surface): String = if (s.fingers == 1) "" else "${s.fingers}-finger "

    private fun way(d: Direction): String = when (d) {
        Direction.UP -> "up"
        Direction.RIGHT -> "right"
        Direction.DOWN -> "down"
        Direction.LEFT -> "left"
    }

    /** When [s] fires, starting a sentence. */
    private fun whenText(s: InputSource, nameOf: (InputSource) -> String?): String {
        val t = Triggers.of(s)
        val base = Triggers.base(s)
        val gesture = when (t) {
            Trigger.HOLD, Trigger.PRESS -> "touch"
            Trigger.TAP -> "tap"
            Trigger.LONG_PRESS -> "long press"
            Trigger.DOUBLE_TAP -> "double tap"
            Trigger.RELEASE -> "release"
        }
        val text = when (base) {
            is InputSource.Touch -> gesture
            is InputSource.Key -> if (t == Trigger.HOLD) "press" else gesture
            is InputSource.Surface -> fingers(base) + surface(base, t, gesture)
            is InputSource.TouchArea -> base.kind.label.lowercase() + if (t == Trigger.HOLD) "" else " $gesture"
            is InputSource.TouchStick -> (if (base.half == AxisHalf.FULL) "stick ${base.axis}" else stickWay(base.axis, base.half)) +
                if (base.outer) " all the way" else ""
            is InputSource.TouchStickDiagonal -> base.diagonal.label.lowercase()
            is InputSource.Shake -> "shake"
            is InputSource.Finger -> base.axis.label.lowercase()
            else -> nameOf(base) ?: Describe.source(s)
        }
        return text.replaceFirstChar { it.uppercase() }
    }

    private fun stickWay(axis: StickAxis, half: AxisHalf): String = when (axis) {
        StickAxis.X -> if (half == AxisHalf.NEGATIVE) "left" else "right"
        StickAxis.Y -> if (half == AxisHalf.NEGATIVE) "up" else "down"
    }

    private fun surface(s: InputSource.Surface, t: Trigger, gesture: String): String {
        if (!s.input.heldSwipe) return when (s.input) {
            SurfaceInput.HOLD -> gesture
            SurfaceInput.MOTION_X -> "slide X"
            SurfaceInput.MOTION_Y -> "slide Y"
            else -> s.input.label.lowercase()
        }
        val dir = s.input.holdDirection?.let { " " + way(it) }.orEmpty()
        val zone = if (s.zone > 0) ", further" + if (s.zone > 1) " (${s.zone + 1})" else "" else ""
        return when (t) {
            Trigger.HOLD, Trigger.PRESS -> "swipe$dir$zone"
            Trigger.TAP -> "quick swipe$dir"
            Trigger.LONG_PRESS -> "swipe$dir and hold$zone"
            Trigger.DOUBLE_TAP -> "double swipe$dir"
            Trigger.RELEASE -> "swipe$dir, let go$zone"
        }
    }

    /** What one input's mappings send: chips of the same How together ("Left Ctrl + C"), those taking turns as turns. */
    private fun List<Mapping>.joined(sets: List<MappingSet>): String {
        val (turns, rest) = partition { it.options?.cycle == true }
        val parts = rest.groupBy { (it.options ?: MapOptions()).let { o -> o.copy(minHoldMs = MapOptions.DEFAULT_MIN_HOLD_MS) } }
            .map { (o, list) -> list.joinToString(" + ") { name(it, sets) } + how(o, list) }
        val cycle = if (turns.isEmpty()) emptyList() else listOf("in turn " + turns.joinToString(", ") { name(it, sets) })
        return (parts + cycle).joinToString(", and ")
    }

    /** How chips of options [o] last, after their names; nothing for a plain press at a lift. */
    private fun how(o: MapOptions, list: List<Mapping>): String {
        val steady = list.all { it.target is OutputTarget.PadAxis && Triggers.of(it.source) == Trigger.HOLD && analog(it.source) || continuous(it.target) }
        val lasts = Triggers.of(list.first().source).holds
        val base = when (o.mode) {
            How.HELD -> if (steady || !lasts || directional(list.first().source)) "" else " while held"
            How.ONCE -> if (lasts) " once" else ""
            How.TOGGLE -> " on, again for off" + ends(o)
            How.REPEAT -> " ×" + o.repeat.coerceIn(MapOptions.MIN_REPEAT, MapOptions.MAX_REPEAT)
        }
        return base + if (o.startDelayMs > 0) " after ${o.startDelayMs} ms" else ""
    }

    /** A direction is held as long as it is pushed, which goes without saying. */
    private fun directional(s: InputSource): Boolean = when (s) {
        is InputSource.TouchStick, is InputSource.TouchStickDiagonal, is InputSource.Axis, is InputSource.Tilt -> true
        is InputSource.Surface -> s.input.heldSwipe && s.on == Trigger.HOLD
        else -> false
    }

    private fun ends(o: MapOptions): String = when {
        o.endsAfterMs > 0 -> " or after %s s".format(java.util.Locale.ROOT, if (o.endsAfterMs % 1000 == 0) "${o.endsAfterMs / 1000}" else "%.1f".format(java.util.Locale.ROOT, o.endsAfterMs / 1000f))
        o.endsOnNextInput -> " or your next key"
        else -> ""
    }

    private fun analog(s: InputSource): Boolean = when (s) {
        is InputSource.TouchStick -> s.half == AxisHalf.FULL
        is InputSource.Axis, is InputSource.Tilt, is InputSource.Gyro, is InputSource.Finger -> true
        is InputSource.Surface -> s.input.motion
        else -> false
    }

    /** It follows a value or a motion, so "while held" would say nothing. */
    private fun continuous(t: OutputTarget): Boolean =
        t is OutputTarget.MouseAxis || t.settingTarget || Describe.isHaptic(t) || (t is OutputTarget.Layer) ||
            t == OutputTarget.LayerBack || t is OutputTarget.Wheel || t == OutputTarget.SwitchApps || t == OutputTarget.Zoom

    /** [m]'s output by its plain name: "R", "Left Shift", "layer Aim while held". */
    private fun name(m: Mapping, sets: List<MappingSet>): String = when (val t = m.target) {
        is OutputTarget.Layer -> {
            val n = if (t.set == MappingSet.BASE) "Base" else sets.firstOrNull { it.id == t.set }?.label ?: Describe.setName(t.set)
            "layer $n" + if (t.whileHeld) " while held" else if (t.override) " on top" else ""
        }
        OutputTarget.LayerBack -> "back to the last layer"
        else -> Describe.shortTarget(t).removePrefix("Key ")
    }
}
