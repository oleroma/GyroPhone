package com.oleroma.gyrophone.core.model

/**
 * The mapping editor's Undo and Redo: the whole profile as it was before each change, so a step takes
 * back exactly what it did, wherever that was (chips, the control's settings, a layer, a named
 * sensitivity). [now] is the profile as last recorded: every change is [record]ed from it, so none can
 * end up inside another one's step.
 */
data class EditHistory(
    val now: Profile,
    val undo: List<Profile> = emptyList(),
    val redo: List<Profile> = emptyList(),
) {
    /** With [profile], what the editor shows now, as a step of its own; this when nothing changed. */
    fun record(profile: Profile): EditHistory =
        if (same(now, profile)) this else EditHistory(profile, (undo + now).takeLast(MAX_STEPS))

    /** One step back: [now] is what to show; null = nothing to undo. */
    fun back(): EditHistory? = undo.lastOrNull()?.let { EditHistory(it, undo.dropLast(1), redo + now) }

    /** The last step undone, done again; null = nothing to redo. */
    fun forward(): EditHistory? = redo.lastOrNull()?.let { EditHistory(it, undo + now, redo.dropLast(1)) }

    companion object {
        private const val MAX_STEPS = 50

        /** [a] and [b] differ in nothing Undo brings back ([restored]). */
        fun same(a: Profile, b: Profile): Boolean = a === b || a == restored(b, a)

        /**
         * [step] put back over [now]. Two things stay as they are now: how each control's cards are
         * arranged (the editor's own layout), and the game presets (saved as they change).
         */
        fun restored(step: Profile, now: Profile): Profile {
            val current = now.workspaces.flatMap { w -> w.touchControls.map { (w.id to it.id) to it } }.toMap()
            return step.copy(
                gamePresets = now.gamePresets,
                workspaces = step.workspaces.map { w ->
                    w.copy(touchControls = w.touchControls.map { c ->
                        current[w.id to c.id]?.let { c.copy(cardOrder = it.cardOrder, customOrder = it.customOrder) } ?: c
                    })
                },
            )
        }
    }
}
