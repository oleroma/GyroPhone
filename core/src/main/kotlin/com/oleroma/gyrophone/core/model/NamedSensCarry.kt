package com.oleroma.gyrophone.core.model

/**
 * Named sensitivities ([NamedSens]) going from one workspace to another with the button or mappings
 * that use them. An id means something only in its own workspace, so each used one becomes the other
 * workspace's of the same name and kind, added there (with its value) when there is none.
 */
object NamedSensCarry {
    /** The ids [control]'s settings and [mappings] use, each once, in a fixed order. */
    fun used(control: TouchControl?, mappings: List<Mapping>): List<Int> {
        val out = LinkedHashSet<Int>()
        mappings.forEach { idOf(it.target)?.let(out::add) }
        if (control != null) links(control, out)
        return out.toList()
    }

    /** The ids workspace settings [w] (a layer's too) follow. */
    fun usedBySettings(w: Workspace): List<Int> {
        val out = LinkedHashSet<Int>()
        settings(w) { l -> l.also { if (it.named > 0) out += it.named } }
        return out.toList()
    }

    /** The definitions of [ids] in [w], for saving beside what uses them. */
    fun definitions(w: Workspace, ids: Collection<Int>): List<NamedSens> = w.namedSens.filter { it.id in ids }

    /** The kept values of [ids] in [w], kept by no button of it ([SliderOverride.by]). */
    fun values(w: Workspace, ids: Collection<Int>): List<SliderOverride> =
        w.sliders.filter { o -> idOf(o.target) in ids }.map { it.copy(by = "") }

    /**
     * [to] with [ids] of the workspace that names them [from] (with kept [values]) and what each id
     * is there. One [from] doesn't name (deleted) gets an id nothing in [to] has: it stays unset.
     */
    fun into(
        to: Workspace,
        ids: Collection<Int>,
        from: List<NamedSens>,
        values: List<SliderOverride>,
    ): Pair<Workspace, Map<Int, Int>> {
        var w = to
        val map = LinkedHashMap<Int, Int>()
        for (id in ids) {
            val ns = from.firstOrNull { it.id == id }
            val there = ns?.let { n -> w.namedSens.firstOrNull { it.name == n.name && it.touch == n.touch } }
            if (there != null) {
                map[id] = there.id
                continue
            }
            val fresh = lastId(w) + 1
            map[id] = fresh
            w = w.copy(namedSensLastId = fresh)
            if (ns == null) continue
            val target = if (ns.touch) OutputTarget.TouchSens(named = fresh) else OutputTarget.GyroSens(named = fresh)
            val value = SliderOverrides.named(values, ns.touch, id)
            w = w.copy(
                namedSens = w.namedSens + ns.copy(id = fresh),
                sliders = if (value == null) w.sliders else w.sliders + SliderOverride(target, value),
            )
        }
        return w to map
    }

    /** The highest id [w] has given out. */
    fun lastId(w: Workspace): Int = maxOf(w.namedSens.maxOfOrNull { it.id } ?: 0, w.namedSensLastId)

    /** [mappings] with each named sensitivity's id as [ids] has it. */
    fun mappings(mappings: List<Mapping>, ids: Map<Int, Int>): List<Mapping> =
        if (unchanged(ids)) mappings else mappings.map { it.copy(target = target(it.target, ids)) }

    /** [c] with each named sensitivity's id as [ids] has it. */
    fun control(c: TouchControl, ids: Map<Int, Int>): TouchControl = if (unchanged(ids)) c else c.copy(
        gyro = c.gyro.map { button(it) { l -> link(l, ids) } },
        surface = c.surface?.let { s -> s.copy(moves = s.moves?.map { m -> m.copy(link = m.link?.let { link(it, ids) }) }) },
    )

    /** Workspace settings [w] (a layer's too) with each named sensitivity's id as [ids] has it. */
    fun settings(w: Workspace, ids: Map<Int, Int>): Workspace =
        if (unchanged(ids)) w else settings(w) { l -> link(l, ids) }

    /** [t] with its named sensitivity's id as [ids] has it. */
    fun target(t: OutputTarget, ids: Map<Int, Int>): OutputTarget = when (t) {
        is OutputTarget.GyroSens -> ids[t.named]?.let { t.copy(named = it) } ?: t
        is OutputTarget.TouchSens -> ids[t.named]?.let { t.copy(named = it) } ?: t
        is OutputTarget.Off -> t.copy(of = target(t.of, ids))
        else -> t
    }

    private fun unchanged(ids: Map<Int, Int>) = ids.all { (a, b) -> a == b }

    private fun link(l: SensLink, ids: Map<Int, Int>): SensLink = ids[l.named]?.let { l.copy(from = SensLink.named(it)) } ?: l

    private fun idOf(t: OutputTarget): Int? = when (t) {
        is OutputTarget.GyroSens -> t.named.takeIf { it > 0 }
        is OutputTarget.TouchSens -> t.named.takeIf { it > 0 }
        is OutputTarget.Off -> idOf(t.of)
        else -> null
    }

    private fun links(c: TouchControl, out: MutableSet<Int>) {
        fun see(l: SensLink): SensLink = l.also { if (it.named > 0) out += it.named }
        c.gyro.forEach { button(it, ::see) }
        c.surface?.moves?.forEach { m -> m.link?.let(::see) }
    }

    private fun button(b: ButtonGyro, change: (SensLink) -> SensLink): ButtonGyro = b.copy(
        yawLink = b.yawLink?.let(change), pitchLink = b.pitchLink?.let(change), rollLink = b.rollLink?.let(change),
        touchLink = b.touchLink?.let(change),
    )

    private fun settings(w: Workspace, change: (SensLink) -> SensLink): Workspace = w.copy(
        gyro = w.gyro.copy(
            yawLink = w.gyro.yawLink?.let(change), pitchLink = w.gyro.pitchLink?.let(change), rollLink = w.gyro.rollLink?.let(change),
        ),
        touchpad = w.touchpad.copy(moves = w.touchpad.moves?.map { m -> m.copy(link = m.link?.let(change)) }),
    )
}
