package com.oleroma.gyrophone.core.model

/** One chip's When and How given to the other chips of its action: a combo's keys then change together. */
object ChipSpread {
    /** [e] on [input] can take another chip's When and How as they are: a plain press, no value or motion of its own. */
    private fun takes(e: Bindings.Entry, input: BindableInput): Boolean =
        !e.target.nothing && !e.target.valueTarget && e.target !is OutputTarget.PadAxis && e.range == null &&
            input.sources.all { ButtonHow.takes(e.target, it, How.HELD) }

    /** How many chips [input] has besides the [n]th of [target] that can take that one's When and How; 0 when it can't share them. */
    fun others(mappings: List<Mapping>, input: BindableInput, target: OutputTarget, n: Int = 0): Int {
        val e = Bindings.entry(mappings, input, target, n) ?: return 0
        if (!takes(e, input)) return 0
        return Bindings.entries(mappings, input).count { it != e && takes(it, input) }
    }

    /** [mappings] with every such chip of [from] moved to [to] (its place kept when that is the same) with [options]. */
    fun spread(mappings: List<Mapping>, from: BindableInput, to: BindableInput, options: MapOptions?): List<Mapping> {
        val all = Bindings.entries(mappings, from)
        if (from.sources == to.sources) return Bindings.setEntries(mappings, from, all.map { if (takes(it, from)) it.copy(options = options) else it })
        val (moved, stay) = all.partition { takes(it, from) }
        val base = Bindings.setEntries(mappings, from, stay)
        return Bindings.setEntries(base, to, Bindings.entries(base, to) + moved.map { it.copy(options = options) })
    }
}
