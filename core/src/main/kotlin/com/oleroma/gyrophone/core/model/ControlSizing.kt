package com.oleroma.gyrophone.core.model

/** A control sized by its settings' sliders, with what sizes along with it ([ControlGroups]). */
object ControlSizing {
    /** Width and height apart: a square button or curve frame. A round control has one size. */
    val TouchControl.isRect: Boolean
        get() = (kind == TouchKind.BUTTON || kind == TouchKind.CURVE) && shape == TouchShape.SQUARE

    /**
     * [controls] with [id] made [width] by [height] (a round one [width]) in one orientation, as the pinch does it:
     * a group scales as one around its middle, as far as its smallest and largest member allow, and
     * size-synced partners grow by the same width and height, each about its own centre.
     * [padWidth] and [padHeight] are the pad's, in the unit of the sizes.
     */
    fun resize(
        controls: List<TouchControl>, id: String, width: Float, height: Float, portrait: Boolean, padWidth: Float, padHeight: Float,
    ): List<TouchControl> {
        val c = controls.firstOrNull { it.id == id } ?: return controls
        val oldW = c.placeSize(portrait)
        val oldH = c.height(portrait)
        val group = ControlGroups.unitOf(controls, id)
        if (group.size > 1) {
            val scaleY = if (c.isRect) height / oldH else width / oldW
            return scaleGroup(controls, group, width / oldW, scaleY, portrait, padWidth, padHeight)
        }
        val dw = within(width) - oldW
        val dh = within(height) - oldH
        val synced = ControlGroups.syncedOf(controls, id)
        return controls.map { if (it.id in synced) it.sized(it.placeSize(portrait) + dw, it.height(portrait) + dh, portrait) else it }
    }

    private fun scaleGroup(
        controls: List<TouchControl>, group: Set<String>, x: Float, y: Float, portrait: Boolean, padWidth: Float, padHeight: Float,
    ): List<TouchControl> {
        val members = controls.filter { it.id in group }
        val widths = members.map { it.placeSize(portrait) }
        val heights = members.filter { it.isRect }.map { it.height(portrait) }
        val zoom = x == y
        val sx = limit(x, if (zoom) widths + heights else widths)
        val sy = if (zoom) sx else limit(y, heights)
        val midX = middle(members) { it.placeX(portrait) to it.placeSize(portrait) / padWidth }
        val midY = middle(members) { it.placeY(portrait) to it.height(portrait) / padHeight }
        return controls.map { c ->
            if (c.id !in group) return@map c
            val sized = c.sized(c.placeSize(portrait) * sx, c.height(portrait) * sy, portrait)
            sized.withPlacement(
                portrait, midX + (c.placeX(portrait) - midX) * sx, midY + (c.placeY(portrait) - midY) * sy, sized.placeSize(portrait),
            )
        }
    }

    /** The middle of the box around [members], from each one's centre and full extent along one axis. */
    private fun middle(members: List<TouchControl>, span: (TouchControl) -> Pair<Float, Float>): Float {
        val spans = members.map(span)
        return (spans.minOf { (at, size) -> at - size / 2f } + spans.maxOf { (at, size) -> at + size / 2f }) / 2f
    }

    /** [scale] as far as every one of [sizes] stays within the size limits. */
    private fun limit(scale: Float, sizes: List<Float>): Float {
        val low = sizes.maxOfOrNull { TouchControl.MIN_SIZE / it } ?: return scale
        val high = sizes.minOf { TouchControl.MAX_SIZE / it }
        return if (low <= high) scale.coerceIn(low, high) else 1f
    }

    private fun within(size: Float) = size.coerceIn(TouchControl.MIN_SIZE, TouchControl.MAX_SIZE)

    private fun TouchControl.height(portrait: Boolean): Float = placeSize(portrait) * heightRatio

    private fun TouchControl.sized(width: Float, height: Float, portrait: Boolean): TouchControl {
        val w = within(width)
        val c = withPlacement(portrait, placeX(portrait), placeY(portrait), w)
        return if (isRect) c.copy(aspect = within(height) / w) else c
    }
}
