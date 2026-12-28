package com.oleroma.gyrophone.core.model

import kotlin.math.abs

/** A control's look put aside to give to others: only what it sets itself, so what it follows they follow too. */
data class CopiedLook(val look: ButtonLook, /** null: from a stick, which has no shape of its own. */ val shape: TouchShape?, val turn: Int) {
    companion object {
        /** Whether [c] has a look (a gyro display and a curve frame draw themselves). */
        fun has(c: TouchControl): Boolean = c.kind == TouchKind.BUTTON || c.kind == TouchKind.STICK

        fun of(c: TouchControl): CopiedLook? =
            if (has(c)) CopiedLook(c.look, c.shape.takeIf { c.kind == TouchKind.BUTTON }, c.turn) else null
    }
}

/** Edit mode's Duplicate, Delete and Paste look for several controls at once. */
object ControlCopies {
    /** How far a copy lies from the original, in shares of the pad's width and height. */
    private const val OFFSET = 0.05f

    /** A copy moved less than this share of the pad in both directions would lie on its original. */
    private const val LEAST_OFFSET = 0.03f

    /**
     * [workspace] with a copy of each of [ids] and its mappings, and the copies' ids. They lie as the
     * originals do, a little towards the pad's middle, in both orientations; groups are copied as new
     * groups, syncs are not. [taken]: ids not to use.
     */
    fun duplicate(workspace: Workspace, ids: Collection<String>, taken: Set<String>, area: PadArea): Pair<Workspace, List<String>> {
        val originals = workspace.touchControls.filter { it.id in ids }
        if (originals.isEmpty()) return workspace to emptyList()
        val used = HashSet(taken)
        workspace.touchControls.mapTo(used) { it.id }
        workspace.mappings.mapNotNullTo(used) { MappingProfiles.touchId(it.source) }
        val newId = originals.associate { it.id to fresh(prefix(it.kind), used) }
        val groups = workspace.touchControls.mapNotNullTo(HashSet()) { it.group }
        val newGroup = originals.mapNotNull { it.group }.distinct().associateWith { fresh("g", groups) }
        val copies = originals.map {
            it.copy(id = newId.getValue(it.id), group = it.group?.let(newGroup::get), sizeSync = null, toggleSync = null, toggleRule = ToggleRule.FLIP)
        }
        val placed = shifted(shifted(copies, area), area.turned)
        val mappings = originals.flatMap { WorkspaceMappings.rekeyAll(workspace.mappings, it.id, newId.getValue(it.id)) }
        val next = workspace.copy(touchControls = workspace.touchControls + placed, mappings = workspace.mappings + mappings)
        return ControlGroups.tidy(next) to placed.map { it.id }
    }

    private fun prefix(kind: TouchKind) = when (kind) {
        TouchKind.STICK -> "stick"
        TouchKind.DISPLAY -> "disp"
        TouchKind.CURVE -> "curve"
        TouchKind.BUTTON, TouchKind.FULLSCREEN -> "btn"
    }

    private fun fresh(prefix: String, used: MutableSet<String>): String =
        generateSequence(1) { it + 1 }.map { "$prefix$it" }.first { used.add(it) }

    /** [copies] moved together towards the middle, or each on its own where they fill the pad and have no room to. */
    private fun shifted(copies: List<TouchControl>, area: PadArea): List<TouchControl> {
        val boxes = copies.map(area::box)
        val all = PadBox.around(boxes)
        val on = area.inside(towardsMiddle(all, area))
        val dx = on.left - all.left
        val dy = on.top - all.top
        val together = abs(dx) >= LEAST_OFFSET * area.width || abs(dy) >= LEAST_OFFSET * area.height
        return copies.mapIndexed { i, c ->
            val box = area.inside(if (together) boxes[i].moved(dx, dy) else towardsMiddle(boxes[i], area))
            area.centered(c, box.centerX, box.centerY)
        }
    }

    private fun towardsMiddle(box: PadBox, area: PadArea) = box.moved(
        if (box.centerX < area.width / 2f) OFFSET * area.width else -OFFSET * area.width,
        if (box.centerY < area.height / 2f) OFFSET * area.height else -OFFSET * area.height,
    )

    fun delete(workspace: Workspace, ids: Collection<String>): Workspace = ids.fold(workspace, Bindings::removeTouchControl)

    /** [copied] on every one of [ids] that has a look; a stick takes the look, not the shape. */
    fun pasteLook(workspace: Workspace, ids: Collection<String>, copied: CopiedLook): Workspace =
        workspace.copy(touchControls = workspace.touchControls.map { c ->
            when {
                c.id !in ids || !CopiedLook.has(c) -> c
                c.kind == TouchKind.BUTTON && copied.shape != null -> c.copy(look = copied.look, shape = copied.shape, turn = copied.turn)
                else -> c.copy(look = copied.look)
            }
        })
}
