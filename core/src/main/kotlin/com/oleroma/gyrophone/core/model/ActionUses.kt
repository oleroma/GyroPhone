package com.oleroma.gyrophone.core.model

/**
 * Which outputs a workspace already sends and what sends each, for the mapping editor's drawings and hints.
 * Built once per edit while the editor is open; the engine never reads it.
 */
class ActionUses private constructor(private val byKey: Map<OutputTarget, List<Use>>) {
    /**
     * One input that sends an output: the [name] of what it is on ("Reload", "Touchpad", "Controller A"), the
     * touch control it belongs to ([control]; "" = the workspace itself, null = a physical device's key or
     * stick), when it fires ([trigger]) and its layer ([set]).
     */
    data class Use(val name: String, val control: String?, val trigger: String, val set: Int) {
        /** "Reload · Long press", or its name alone when it fires on touch. */
        val label: String get() = if (trigger.isEmpty()) name else "$name · $trigger"
    }

    /** What sends [t] (a stick's direction also where the whole axis is sent). */
    fun of(t: OutputTarget): List<Use> = keyOf(t)?.let(byKey::get).orEmpty()

    /** The names of what sends [t] besides touch control [but] (null: nothing left out), each once. */
    fun others(t: OutputTarget, but: String?): List<String> =
        of(t).filter { but == null || it.control != but }.map { it.name }.distinct()

    companion object {
        val NONE = ActionUses(emptyMap())

        /** What [t] is told apart by: its key, button, or an axis and its way, whatever its scale; null for one that does nothing. */
        fun keyOf(t: OutputTarget): OutputTarget? = when (t) {
            is OutputTarget.Key -> OutputTarget.Key(t.usage)
            is OutputTarget.PadAxis -> OutputTarget.PadAxis(t.axis, if (t.scale < 0 && !t.axis.isTrigger) -1f else 1f)
            is OutputTarget.MouseAxis -> OutputTarget.MouseAxis(t.motion, if (t.scale < 0) -1f else 1f)
            OutputTarget.NoOutput, is OutputTarget.Off -> null
            else -> t
        }

        /** [s] sends both ways of an axis (a whole stick or tilt axis, a gyro axis, a Move). */
        private fun wholeAxis(s: InputSource): Boolean = when (s) {
            is InputSource.TouchStick -> s.half == AxisHalf.FULL
            is InputSource.Axis -> s.half == AxisHalf.FULL && s.stage == AxisStage.NONE
            is InputSource.Tilt -> s.half == AxisHalf.FULL
            is InputSource.Gyro -> true
            is InputSource.Surface -> s.input.motion
            else -> false
        }

        /**
         * What [w] sends: its touch controls', touchpad's and gyro's mappings, and those of the devices it has,
         * without what a device sends as itself (a controller's A as A): only a remapped key is news.
         */
        fun of(w: Workspace): ActionUses {
            val names = w.touchControls.associate { c -> c.id to WorkspaceMappings.buttonName(w, c).ifBlank { c.id } }
            val out = LinkedHashMap<OutputTarget, MutableList<Use>>()
            fun add(m: Mapping, use: Use) {
                val key = keyOf(m.target) ?: return
                out.getOrPut(key) { ArrayList() }.let { if (use !in it) it.add(use) }
                if (key is OutputTarget.PadAxis && !key.axis.isTrigger && wholeAxis(m.source)) {
                    out.getOrPut(key.copy(scale = -key.scale)) { ArrayList() }.let { if (use !in it) it.add(use) }
                }
            }
            for (m in w.mappings) {
                val id = MappingProfiles.touchId(m.source)
                val t = Triggers.of(m.source)
                val trigger = if (t == Trigger.HOLD) "" else Triggers.label(Triggers.base(m.source), t)
                if (id != null) add(m, Use(names[id] ?: continue, id, trigger, m.set))
                else add(m, Use(if (m.source is InputSource.Gyro || m.source is InputSource.Tilt) "Gyro" else "Touchpad", "", trigger, m.set))
            }
            fun remapped(ms: List<Mapping>, d: PhysicalDevice): List<Mapping> {
                val plain = DevicePresets.standardOf(d).mapTo(HashSet()) { it.source to it.target }
                return ms.filter { it.set != MappingSet.BASE || (it.source to it.target) !in plain }
            }
            for (m in remapped(w.pads.flatMap { it.mappings }, PhysicalDevice.CONTROLLER)) add(m, Use(Describe.source(Triggers.base(m.source)), null, "", m.set))
            for (m in remapped(w.keyboard, PhysicalDevice.KEYBOARD) + remapped(w.mouse, PhysicalDevice.MOUSE) + w.phone) {
                val name = Describe.source(Triggers.base(m.source)).removePrefix("Controller ")
                add(m, Use(name, null, "", m.set))
            }
            return ActionUses(out)
        }
    }
}
