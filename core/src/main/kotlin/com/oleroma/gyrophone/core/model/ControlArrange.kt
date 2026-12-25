package com.oleroma.gyrophone.core.model

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** What edit mode's bar does to the picked controls' places; [least] = how many things it takes. */
enum class ArrangeOp(val label: String, val least: Int = 2) {
    LEFT("Left"), CENTER("Centre"), RIGHT("Right"),
    TOP("Top"), MIDDLE("Middle"), BOTTOM("Bottom"),
    SPREAD_ACROSS("Space H", least = 3), SPREAD_DOWN("Space V", least = 3),
    SAME_SIZE("Size"),
    CIRCLE("Circle"), ARC("Arc"),
    MIRROR("Mirror", least = 1),
}

/**
 * Arranges several controls in one orientation. A group moves as one thing and keeps its inside as
 * it is; when one group is all that is picked, its members are arranged instead. Everything ends up
 * wholly on the pad.
 */
object ControlArrange {
    /** A gap between neighbours on a circle or arc: this share of the smaller one. */
    private const val GAP = 0.08f

    /** Controls (or groups) moved as one, and the box around them. */
    private class Item(val members: List<TouchControl>, val box: PadBox) {
        val round = members.size == 1 && members[0].heightRatio == 1f && !members[0].shape.rect
    }

    /** Whether [op] does anything for [ids]. */
    fun can(controls: List<TouchControl>, ids: Collection<String>, op: ArrangeOp): Boolean {
        val picked = controls.filter { it.id in ids }
        return when {
            op == ArrangeOp.SAME_SIZE || op == ArrangeOp.MIRROR -> picked.size >= op.least
            else -> itemCount(controls, picked) >= op.least
        }
    }

    /** What is lined up: the groups and lone controls, or one lone group's members. */
    private fun itemCount(controls: List<TouchControl>, picked: List<TouchControl>): Int {
        val units = ControlGroups.units(controls, picked.map { it.id })
        return if (units == 1) picked.size else units
    }

    /** [controls] with those in [ids] arranged by [op]; [reach] gives an arc its thumb. The first of [ids] is the size to take. */
    fun arrange(controls: List<TouchControl>, ids: Collection<String>, op: ArrangeOp, reach: ThumbReach): List<TouchControl> {
        if (!can(controls, ids, op)) return controls
        val area = reach.area
        if (op == ArrangeOp.SAME_SIZE) return sameSize(controls, ids, area)
        val items = items(controls, ids, area, membersOfOne = op != ArrangeOp.MIRROR)
        val all = PadBox.around(items.map { it.box })
        val boxes: List<PadBox> = when (op) {
            ArrangeOp.LEFT -> items.map { it.box.moved(all.left - it.box.left, 0f) }
            ArrangeOp.CENTER -> items.map { it.box.moved(all.centerX - it.box.centerX, 0f) }
            ArrangeOp.RIGHT -> items.map { it.box.moved(all.right - it.box.right, 0f) }
            ArrangeOp.TOP -> items.map { it.box.moved(0f, all.top - it.box.top) }
            ArrangeOp.MIDDLE -> items.map { it.box.moved(0f, all.centerY - it.box.centerY) }
            ArrangeOp.BOTTOM -> items.map { it.box.moved(0f, all.bottom - it.box.bottom) }
            ArrangeOp.SPREAD_ACROSS -> spread(items, { it.left }, { it.right }) { box, d -> box.moved(d, 0f) }
            ArrangeOp.SPREAD_DOWN -> spread(items, { it.top }, { it.bottom }) { box, d -> box.moved(0f, d) }
            ArrangeOp.CIRCLE -> circle(items, area)
            ArrangeOp.ARC -> arc(items, reach, all)
            ArrangeOp.MIRROR -> items.map { it.box.moved(area.width - 2f * it.box.centerX, 0f) }
            ArrangeOp.SAME_SIZE -> return controls
        }
        return moved(controls, items, boxes.map(area::inside), area)
    }

    private fun items(controls: List<TouchControl>, ids: Collection<String>, area: PadArea, membersOfOne: Boolean): List<Item> {
        val picked = controls.filter { it.id in ids }
        val apart = membersOfOne && ControlGroups.units(controls, ids) == 1
        val units = if (apart) picked.map { listOf(it) } else picked.groupBy { it.group ?: ("\u0000" + it.id) }.values
        return units.map { m -> Item(m, PadBox.around(m.map(area::box))) }
    }

    private fun moved(controls: List<TouchControl>, items: List<Item>, boxes: List<PadBox>, area: PadArea): List<TouchControl> {
        val to = HashMap<String, TouchControl>()
        items.forEachIndexed { i, item ->
            val dx = boxes[i].left - item.box.left
            val dy = boxes[i].top - item.box.top
            for (c in item.members) area.box(c).let { to[c.id] = area.centered(c, it.centerX + dx, it.centerY + dy) }
        }
        return controls.map { to[it.id] ?: it }
    }

    /** Equal gaps between neighbours, the first and the last staying where they are. */
    private fun spread(items: List<Item>, start: (PadBox) -> Float, end: (PadBox) -> Float, move: (PadBox, Float) -> PadBox): List<PadBox> {
        val order = items.indices.sortedBy { start(items[it].box) + end(items[it].box) }
        val from = start(items[order.first()].box)
        val to = end(items[order.last()].box)
        val gap = (to - from - items.sumOf { (end(it.box) - start(it.box)).toDouble() }.toFloat()) / (items.size - 1)
        val out = items.map { it.box }.toMutableList()
        var at = from
        for (i in order) {
            val box = items[i].box
            out[i] = move(box, at - start(box))
            at += end(box) - start(box) + gap
        }
        return out
    }

    /**
     * Everyone on a circle around their middle, evenly, in the order they lie around it. It turns the
     * little it takes to stand straight (four: a diamond or a square), and is no smaller than keeps them apart.
     */
    private fun circle(items: List<Item>, area: PadArea): List<PadBox> {
        val n = items.size
        val cx = items.map { it.box.centerX }.average().toFloat()
        val cy = items.map { it.box.centerY }.average().toFloat()
        fun angle(it: Item) = atan2(it.box.centerY - cy, it.box.centerX - cx)
        val order = items.indices.sortedBy { angle(items[it]) }
        val step = 2f * PI.toFloat() / n
        // The turn that fits where they are best (the mean of what each one asks for), then straightened.
        var sx = 0f
        var sy = 0f
        order.forEachIndexed { k, i ->
            val a = angle(items[i]) - k * step
            sx += cos(a)
            sy += sin(a)
        }
        val top = -PI.toFloat() / 2f
        val turn = top + ((atan2(sy, sx) - top) / (step / 2f)).roundToInt() * (step / 2f)
        val largest = max(0f, min(area.width - items.maxOf { it.box.width }, area.height - items.maxOf { it.box.height }) / 2f)
        val wanted = items.map { hypot(it.box.centerX - cx, it.box.centerY - cy) }.average().toFloat()

        fun at(r: Float): List<PadBox> {
            val out = items.map { it.box }.toMutableList()
            order.forEachIndexed { k, i ->
                val a = turn + k * step
                out[i] = centered(items[i].box, cx + r * cos(a), cy + r * sin(a))
            }
            return out
        }
        var r = min(max(wanted, 1f), largest)
        while (r < largest && overlap(items, at(r))) r = min(r * GROW, largest)
        val boxes = at(r)
        // The circle as a whole goes back on the pad, so it stays a circle.
        val all = PadBox.around(boxes)
        val on = area.inside(all)
        return boxes.map { it.moved(on.left - all.left, on.top - all.top) }
    }

    /**
     * Everyone at the same distance from the thumb of the half they are in, evenly along its sweep, in
     * the order they lie along it: as far out as they are now, further only when they would not fit side by side.
     */
    private fun arc(items: List<Item>, reach: ThumbReach, all: PadBox): List<PadBox> {
        val area = reach.area
        val px = reach.pivotX(all.centerX)
        val py = reach.pivotY
        fun angle(it: Item) = reach.angle(it.box.centerX, it.box.centerY, px)
        val order = items.indices.sortedBy { angle(items[it]) }
        val low = angle(items[order.first()])
        val high = angle(items[order.last()])
        val halfW = items.maxOf { it.box.width } / 2f
        val halfH = items.maxOf { it.box.height } / 2f
        fun fits(r: Float, a: Float): Boolean {
            val x = px + r * cos(a)
            val y = py + r * sin(a)
            return x - halfW >= 0f && x + halfW <= area.width && y - halfH >= 0f && y + halfH <= area.height
        }

        fun at(r: Float, from: Float, to: Float): List<PadBox> {
            val out = items.map { it.box }.toMutableList()
            order.forEachIndexed { k, i ->
                val a = from + (to - from) * k / (items.size - 1)
                out[i] = centered(items[i].box, px + r * cos(a), py + r * sin(a))
            }
            return out
        }
        var r = max(items.map { hypot(it.box.centerX - px, it.box.centerY - py) }.average().toFloat(), 1f)
        val farthest = hypot(area.width, area.height)
        var best = items.map { it.box }
        while (r < farthest) {
            // The longest stretch of this arc a control fits on, in one-degree steps from the lowest angle.
            val run = longestRun { fits(r, arcAngle(it)) }
            if (run != null) {
                val first = arcAngle(run.first)
                val last = arcAngle(run.last)
                val mid = ((low + high) / 2f).coerceIn(first, last)
                var half = max((high - low) / 2f, ONE_DEGREE)
                while (true) {
                    val span = min(2f * half, last - first)
                    val from = (mid - span / 2f).coerceIn(first, max(first, last - span))
                    best = at(r, from, from + span)
                    if (!overlap(items, best)) return best
                    if (span >= last - first) break
                    half *= GROW
                }
            }
            r *= GROW
        }
        return best
    }

    /** Angles run from half a turn past up, so either thumb's arc is one piece. */
    private fun arcAngle(degree: Int): Float = (degree - ARC_FROM_DEGREES) * ONE_DEGREE

    private inline fun longestRun(ok: (Int) -> Boolean): IntRange? {
        var best: IntRange? = null
        var from = -1
        for (d in 0..ARC_DEGREES) {
            if (d < ARC_DEGREES && ok(d)) {
                if (from < 0) from = d
            } else if (from >= 0) {
                val b = best
                if (b == null || d - from > b.last - b.first + 1) best = from until d
                from = -1
            }
        }
        return best
    }

    private const val ONE_DEGREE = (PI / 180).toFloat()
    private const val ARC_FROM_DEGREES = 270
    private const val ARC_DEGREES = 360

    /** How much wider each try is. */
    private const val GROW = 1.04f

    private fun centered(box: PadBox, x: Float, y: Float) = box.moved(x - box.centerX, y - box.centerY)

    /** Whether any two of [boxes] are closer than the gap: round ones by their edge, others by their box. */
    private fun overlap(items: List<Item>, boxes: List<PadBox>): Boolean {
        for (i in boxes.indices) for (j in 0 until i) {
            val a = boxes[i]
            val b = boxes[j]
            val gap = GAP * min(min(a.width, a.height), min(b.width, b.height))
            val dx = abs(a.centerX - b.centerX)
            val dy = abs(a.centerY - b.centerY)
            val meet = if (items[i].round && items[j].round) hypot(dx, dy) < (a.width + b.width) / 2f + gap
            else dx < (a.width + b.width) / 2f + gap && dy < (a.height + b.height) / 2f + gap
            if (meet) return true
        }
        return false
    }

    /** Everyone as large as the first of [ids], about its own middle: rectangles its width and height, round ones as large as fits in it. */
    private fun sameSize(controls: List<TouchControl>, ids: Collection<String>, area: PadArea): List<TouchControl> {
        val like = ids.firstNotNullOfOrNull { id -> controls.firstOrNull { it.id == id } } ?: return controls
        val portrait = area.portrait
        val width = like.placeSize(portrait)
        val height = width * like.heightRatio
        return controls.map { c ->
            if (c.id !in ids || c.id == like.id) return@map c
            val rect = c.shape.rect && c.kind != TouchKind.STICK
            val sized = c.withPlacement(portrait, c.placeX(portrait), c.placeY(portrait), if (rect) width else min(width, height))
                .let { if (rect) it.copy(aspect = height / width) else it }
            val box = area.inside(area.box(sized))
            area.centered(sized, box.centerX, box.centerY)
        }
    }
}
