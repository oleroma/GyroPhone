package com.oleroma.gyrophone.core.model

/**
 * Global controls ([TouchControl.global]): one control in every workspace, with the same id,
 * place, size, look and mappings (its touch mappings in every set). A change to it in one
 * workspace is made in all of them, a new workspace gets it, and deleting it in one deletes it
 * everywhere. Make local turns every copy into a workspace's own control again.
 *
 * What names something of one workspace is fitted to each: its groups and syncs ([SharedLinks]) and
 * the named sensitivities it uses ([NamedSensCarry]). A layer or named sensitivity deleted in one
 * workspace stays on the control while another workspace with it still has that layer or sensitivity.
 */
object GlobalControls {
    /** [w]'s mappings of control [id]. */
    private fun mappingsOf(w: Workspace, id: String): List<Mapping> =
        w.mappings.filter { MappingProfiles.touchId(it.source) == id }

    /** Control [id] of [w] with its mappings, or null; without its groups and syncs, which are [w]'s own. */
    private fun copyIn(w: Workspace, id: String): Pair<TouchControl, List<Mapping>>? =
        w.touchControls.firstOrNull { it.id == id }?.let { SharedLinks.without(it) to mappingsOf(w, id) }

    /** The ids of the global controls of [p]. */
    fun ids(p: Profile): Set<String> =
        p.workspaces.flatMapTo(LinkedHashSet()) { w -> w.touchControls.filter { it.global }.map { it.id } }

    /**
     * [new] with its global controls made the same in every workspace, after a change from [old]
     * (null: no earlier version). A copy that changed is copied to the others; one deleted, or
     * made local, in a workspace is deleted, or made local, in all.
     */
    fun sync(old: Profile?, new: Profile): Profile {
        val oldIds = old?.let(::ids) ?: emptySet()
        val ids = oldIds + ids(new)
        if (ids.isEmpty()) return new
        var p = new
        for (id in ids) {
            val oldById = old?.workspaces?.associate { it.id to copyIn(it, id) } ?: emptyMap()
            if (old != null && id in oldIds) p = keepDeleted(old, p, id)
            val copies = p.workspaces.map { copyIn(it, id) }
            if (id in oldIds) {
                // Deleted in a workspace that had it: deleted everywhere.
                val deleted = p.workspaces.indices.any { i -> copies[i] == null && oldById[p.workspaces[i].id]?.first?.global == true }
                if (deleted) {
                    p = p.copy(workspaces = p.workspaces.map { w ->
                        if (copyIn(w, id)?.first?.global == true) Bindings.removeTouchControl(w, id) else w
                    })
                    continue
                }
                // Made local in one: local in all (each workspace keeps its own copy).
                val madeLocal = p.workspaces.indices.any { i ->
                    copies[i]?.first?.global == false && oldById[p.workspaces[i].id]?.first?.global == true
                }
                if (madeLocal) {
                    p = p.copy(workspaces = p.workspaces.map { w ->
                        w.copy(touchControls = w.touchControls.map { if (it.id == id && it.global) it.copy(global = false) else it })
                    })
                    continue
                }
            }
            // The copy that changed (else the first one) goes to every workspace.
            val from = p.workspaces.indices.firstOrNull { i ->
                copies[i]?.first?.global == true && copies[i] != oldById[p.workspaces[i].id]
            } ?: copies.indexOfFirst { it?.first?.global == true }
            if (from < 0) continue
            val source = p.workspaces[from]
            val before = oldById[source.id]
            // A workspace with a control of its own under that id keeps it and gets no copy.
            p = p.copy(workspaces = p.workspaces.map { w ->
                if (w.touchControls.any { it.id == id && !it.global }) w else put(w, source, copies[from]!!, before)
            })
        }
        return if (old == null) p else SharedLinks.sync(old, p)
    }

    /**
     * [p] with control [id] as [old] had it in a workspace that lost a layer or named sensitivity it
     * uses, while another workspace still has that one: the delete then takes nothing from the control.
     */
    private fun keepDeleted(old: Profile, p: Profile, id: String): Profile = p.copy(workspaces = p.workspaces.map { w ->
        val ow = old.workspaces.firstOrNull { it.id == w.id } ?: return@map w
        val sets = ow.sets.mapTo(HashSet()) { it.id } - w.sets.mapTo(HashSet()) { it.id }
        val sens = ow.namedSens.mapTo(HashSet()) { it.id } - w.namedSens.mapTo(HashSet()) { it.id }
        if (sets.isEmpty() && sens.isEmpty()) return@map w
        val was = copyIn(ow, id)?.takeIf { it.first.global } ?: return@map w
        if (copyIn(w, id)?.first?.global != true) return@map w
        val others = p.workspaces.filter { x -> x.id != w.id && x.touchControls.any { it.id == id && it.global } }
        val usedSets = setsOf(was).filterTo(HashSet()) { it in sets }
        val kept = others.any { x ->
            x.sets.any { it.id in usedSets } ||
                pairs(was, copyIn(x, id)!!, x).any { (mine, theirs) -> mine in sens && x.namedSens.any { it.id == theirs } }
        }
        if (kept) replace(w, was) else w
    })

    /** The layers [c]'s mappings and gyro settings are in or switch to. */
    private fun setsOf(c: Pair<TouchControl, List<Mapping>>): Set<Int> =
        c.second.flatMapTo(HashSet()) { m -> listOfNotNull(m.set, (m.target as? OutputTarget.Layer)?.set) } + c.first.gyro.map { it.set }

    /** Copy [c] is the same as [w]'s own copy [have], each naming its workspace's sensitivities. */
    private fun same(c: Pair<TouchControl, List<Mapping>>, have: Pair<TouchControl, List<Mapping>>, w: Workspace): Boolean =
        c == have || pairs(c, have, w).isNotEmpty()

    /**
     * What each named sensitivity of copy [c] is in [w], whose own copy [have] is the same but for
     * those ids; empty when the copies differ in more. An id [w] never gave out (a copy from before
     * the ids were fitted) counts for nothing.
     */
    private fun pairs(c: Pair<TouchControl, List<Mapping>>, have: Pair<TouchControl, List<Mapping>>, w: Workspace): Map<Int, Int> {
        val a = NamedSensCarry.used(c.first, c.second)
        val b = NamedSensCarry.used(have.first, have.second)
        if (a.size != b.size) return emptyMap()
        val ids = a.zip(b).toMap()
        if (NamedSensCarry.control(c.first, ids) != have.first || NamedSensCarry.mappings(c.second, ids) != have.second) return emptyMap()
        return ids.filterValues { it <= NamedSensCarry.lastId(w) }
    }

    /**
     * [w] with [copy], workspace [from]'s (in place of its own copy, else added last), its named
     * sensitivities as [w] has them: those [w]'s copy already uses (told by [copy], or by [before],
     * what it was before the change), else by name.
     */
    private fun put(
        w: Workspace,
        from: Workspace,
        copy: Pair<TouchControl, List<Mapping>>,
        before: Pair<TouchControl, List<Mapping>>?,
    ): Workspace {
        if (w.id == from.id) return w
        val have = copyIn(w, copy.first.id)
        val known = if (have == null) emptyMap() else pairs(copy, have, w).ifEmpty { before?.let { pairs(it, have, w) }.orEmpty() }
        val used = NamedSensCarry.used(copy.first, copy.second)
        val (to, added) = NamedSensCarry.into(w, used.filter { it !in known }, from.namedSens, NamedSensCarry.values(from, used))
        val ids = known + added
        return replace(to, NamedSensCarry.control(copy.first, ids) to NamedSensCarry.mappings(copy.second, ids))
    }

    /** [w] with [copy] in place of its own copy (keeping that one's groups and syncs), else added last. */
    private fun replace(w: Workspace, copy: Pair<TouchControl, List<Mapping>>): Workspace {
        val (c, mappings) = copy
        if (copyIn(w, c.id) == copy) return w
        val have = w.touchControls.any { it.id == c.id }
        return w.copy(
            touchControls = if (have) w.touchControls.map { if (it.id == c.id) SharedLinks.keep(c, it) else it } else w.touchControls + c,
            mappings = w.mappings.filterNot { MappingProfiles.touchId(it.source) == c.id } + mappings,
        )
    }

    /**
     * Make global: control [id] of workspace [index] goes to every workspace, out of its group; its
     * syncs stay in this one, and go along only where they are with other global controls. A
     * workspace whose control with that id is the same (its copy from before a Make local) shares it
     * again; one that has another control with that id keeps it and gets none.
     */
    fun makeGlobal(p: Profile, index: Int, id: String): Profile {
        val w = p.workspace(index)
        if (w.touchControls.none { it.id == id }) return p
        val from = ControlGroups.tidy(w.copy(touchControls = w.touchControls.map { if (it.id == id) it.copy(global = true, group = null) else it }))
        val copy = copyIn(from, id)!!
        val next = p.copy(workspaces = p.workspaces.map { x ->
            when {
                x.id == w.id -> from
                x.touchControls.any { it.id == id } -> {
                    val shared = x.copy(touchControls = x.touchControls.map { if (it.id == id) it.copy(global = true) else it })
                    if (same(copy, copyIn(shared, id)!!, x)) ControlGroups.tidy(shared.copy(touchControls = shared.touchControls.map { if (it.id == id) it.copy(group = null) else it })) else x
                }
                else -> put(x, from, copy, null)
            }
        })
        return SharedLinks.sync(p, next)
    }

    /** Make local: every copy of control [id] becomes its workspace's own control. */
    fun makeLocal(p: Profile, id: String): Profile = p.copy(workspaces = p.workspaces.map { w ->
        if (w.touchControls.none { it.id == id && it.global }) w
        else w.copy(touchControls = w.touchControls.map { if (it.id == id) it.copy(global = false) else it })
    })
}
