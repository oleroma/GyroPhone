package com.oleroma.gyrophone.core.model

/**
 * The groups and syncs ([ControlGroups]) of global controls. A group's or sync's id means something
 * only in its own workspace, so a global control keeps its own in each. What two or more global
 * controls share in one workspace they share in every one, under an id free there; a tie to a
 * workspace's own control stays in that workspace.
 */
internal object SharedLinks {
    private enum class Link(val prefix: String) {
        GROUP("g"), SIZE("s"), TOGGLE("t");

        fun of(c: TouchControl): String? = when (this) {
            GROUP -> c.group
            SIZE -> c.sizeSync
            TOGGLE -> c.toggleSync
        }

        /** [c] in link [id] (null: in none). A control is grouped or size-synced, never both. */
        fun set(c: TouchControl, id: String?, rule: ToggleRule): TouchControl = when (this) {
            GROUP -> c.copy(group = id, sizeSync = if (id == null) c.sizeSync else null)
            SIZE -> c.copy(sizeSync = id, group = if (id == null) c.group else null)
            TOGGLE -> c.copy(toggleSync = id, toggleRule = if (id == null) ToggleRule.FLIP else rule)
        }
    }

    /** [c] in no group and no sync. */
    fun without(c: TouchControl): TouchControl =
        if (Link.entries.all { it.of(c) == null } && c.toggleRule == ToggleRule.FLIP) c
        else c.copy(group = null, sizeSync = null, toggleSync = null, toggleRule = ToggleRule.FLIP)

    /** [c] with [own]'s groups and syncs. */
    fun keep(c: TouchControl, own: TouchControl): TouchControl =
        c.copy(group = own.group, sizeSync = own.sizeSync, toggleSync = own.toggleSync, toggleRule = own.toggleRule)

    /** The global controls each [link] of [w] ties together, two or more, with its toggle rule. */
    private fun shared(w: Workspace, link: Link): Map<Set<String>, ToggleRule> =
        w.touchControls.filter { it.global && link.of(it) != null }.groupBy { link.of(it) }.values
            .filter { it.size >= 2 }.associate { l -> l.mapTo(HashSet()) { it.id } to l.first().toggleRule }

    /** [new] with what a workspace changed since [old] in how its global controls are tied made in every one. */
    fun sync(old: Profile, new: Profile): Profile {
        val before = old.workspaces.associateBy { it.id }
        var workspaces = new.workspaces
        for (link in Link.entries) {
            val known = workspaces.filter { it.id in before }
            val from = known.firstOrNull { shared(it, link) != shared(before.getValue(it.id), link) } ?: known.firstOrNull() ?: continue
            val now = shared(from, link)
            val gone = shared(before.getValue(from.id), link).keys - now.keys
            workspaces = workspaces.map { w ->
                // Nothing changed: only a new workspace takes the ties there are.
                if (w.id == from.id || (gone.isEmpty() && now == shared(before.getValue(from.id), link) && w.id in before)) w
                else tie(w, link, gone, now)
            }
        }
        return if (workspaces == new.workspaces) new else new.copy(workspaces = workspaces)
    }

    /** [w] with its global controls [gone] no longer tied by [link] and those of [now] tied, each set by its rule. */
    private fun tie(w: Workspace, link: Link, gone: Set<Set<String>>, now: Map<Set<String>, ToggleRule>): Workspace {
        var controls = w.touchControls
        val have = shared(w, link)
        val loose = gone.filter { it in have }.flatten().toSet()
        controls = controls.map { if (it.id in loose) link.set(it, null, ToggleRule.FLIP) else it }
        for ((ids, rule) in now) {
            if (have[ids] == rule) continue
            val members = controls.filter { it.global && it.id in ids }.mapTo(HashSet()) { it.id }
            if (members.size < 2) continue
            val taken = controls.mapNotNullTo(HashSet()) { link.of(it) }
            val id = generateSequence(1) { it + 1 }.map { link.prefix + it }.first { it !in taken }
            controls = controls.map { if (it.id in members) link.set(it, id, rule) else it }
        }
        return if (controls == w.touchControls) w else ControlGroups.tidy(w.copy(touchControls = controls))
    }
}
