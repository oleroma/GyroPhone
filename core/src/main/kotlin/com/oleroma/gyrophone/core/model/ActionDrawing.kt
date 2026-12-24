package com.oleroma.gyrophone.core.model

import com.oleroma.gyrophone.core.hid.HidUsage

/**
 * One action's place in a drawing of a keyboard, controller or mouse ([ActionDrawing]): the output it stands
 * for and its box in the drawing's own units. [label]: what it says there ([ActionDrawing.keyLabel] for a key).
 */
data class DrawnAction(val target: OutputTarget, val label: String, val x: Float, val y: Float, val w: Float, val h: Float = 1f)

/** One page of a drawing, [cols] by [rows] units large; [label] names it in the page switch. */
class ActionPage(val label: String, val cols: Float, val rows: Float, val spots: List<DrawnAction>)

/**
 * The mapping editor's drawings to pick an action from, as plain geometry: where each output is. Every key of
 * the picker's Keyboard and Media groups is on each keyboard, so nothing needs the list instead.
 */
object ActionDrawing {
    /** The wide keyboard's width in keys: a real board's main block. */
    const val WIDE_KEYS = 15f

    /** The narrow keyboard's width in keys: a phone keyboard's. */
    const val NARROW_KEYS = 10f

    private const val SPACE = 0x2C
    private const val ENTER = 0x28
    private const val ESC = 0x29
    private const val BACKSPACE = 0x2A
    private const val TAB = 0x2B
    private const val CAPS = 0x39
    private const val MENU = 0x65
    private const val NON_US = 0x64
    private const val F13 = 0x68

    /** Names too long for a key's box; a key of the PC's layout ([HidUsage.pcLabels]) shows what it types. */
    private val SHORT: Map<Int, String> = mapOf(
        BACKSPACE to "⌫", CAPS to "Caps", SPACE to "Space", ENTER to "Enter", MENU to "Menu", NON_US to "Intl \\",
        0x46 to "PrtSc", 0x47 to "ScrLk", 0x48 to "Pause", 0x49 to "Ins", 0x4A to "Home", 0x4B to "PgUp",
        0x4C to "Del", 0x4D to "End", 0x4E to "PgDn", 0x4F to "→", 0x50 to "←", 0x51 to "↓", 0x52 to "↑",
        0x53 to "Num", 0x54 to "/", 0x55 to "*", 0x56 to "−", 0x57 to "+", 0x58 to "Enter", 0x62 to "0", 0x63 to ".",
        HidUsage.LEFT_CTRL to "Ctrl", HidUsage.LEFT_SHIFT to "Shift", HidUsage.LEFT_ALT to "Alt", HidUsage.LEFT_GUI to "Win",
        HidUsage.RIGHT_CTRL to "R Ctrl", HidUsage.RIGHT_SHIFT to "R Shift", HidUsage.RIGHT_ALT to "R Alt", HidUsage.RIGHT_GUI to "R Win",
        HidUsage.VOLUME_UP to "Vol +", HidUsage.VOLUME_DOWN to "Vol −", HidUsage.MUTE to "Mute",
        HidUsage.PLAY_PAUSE to "Play", HidUsage.NEXT_TRACK to "Next", HidUsage.PREVIOUS_TRACK to "Prev",
    ) + (1..9).associate { 0x59 + it - 1 to it.toString() }

    /** What a drawn key says. */
    fun keyLabel(usage: Int): String = SHORT[usage] ?: HidUsage.labelOrHex(usage)

    /** A modifier key: in the drawing a tap holds it for the next key (a combo). */
    fun isModifier(t: OutputTarget): Boolean = t is OutputTarget.Key && HidUsage.isModifier(t.usage)

    private class Board {
        val spots = ArrayList<DrawnAction>()

        fun key(usage: Int, x: Float, y: Float, w: Float = 1f, h: Float = 1f) {
            spots.add(DrawnAction(OutputTarget.Key(usage), keyLabel(usage), x, y, w, h))
        }

        /** Keys side by side from [x], each one unit wide. */
        fun run(usages: Iterable<Int>, x: Float, y: Float, w: Float = 1f) =
            usages.forEachIndexed { i, u -> key(u, x + i * w, y, w) }

        fun letters(s: String, x: Float, y: Float) = run(s.map { 0x04 + (it - 'A') }, x, y)

        /** Ins, Home, PgUp over Del, End, PgDn. */
        fun navigation(x: Float, y: Float) {
            run(listOf(0x49, 0x4A, 0x4B), x, y)
            run(listOf(0x4C, 0x4D, 0x4E), x, y + 1)
        }

        /** The arrows, their left end at [x], ↑ in row [y]. */
        fun arrows(x: Float, y: Float) {
            key(0x52, x + 1, y)
            run(listOf(0x50, 0x51, 0x4F), x, y + 1)
        }

        /** A numeric keypad, four keys by five. */
        fun numpad(x: Float, y: Float) {
            run(listOf(0x53, 0x54, 0x55, 0x56), x, y)
            run(listOf(0x5F, 0x60, 0x61), x, y + 1)
            run(listOf(0x5C, 0x5D, 0x5E), x, y + 2)
            run(listOf(0x59, 0x5A, 0x5B), x, y + 3)
            key(0x57, x + 3, y + 1, h = 2f)
            key(0x58, x + 3, y + 3, h = 2f)
            key(0x62, x, y + 4, w = 2f)
            key(0x63, x + 2, y + 4)
        }

        /** F13 to F24, [w] wide each, four a row. */
        fun moreF(x: Float, y: Float, w: Float) {
            for (r in 0..2) run((0..3).map { F13 + r * 4 + it }, x, y + r, w)
        }

        fun media(x: Float, y: Float, w: Float) {
            run(listOf(HidUsage.VOLUME_DOWN, HidUsage.VOLUME_UP, HidUsage.MUTE), x, y, w)
            run(listOf(HidUsage.PREVIOUS_TRACK, HidUsage.PLAY_PAUSE, HidUsage.NEXT_TRACK), x, y + 1, w)
        }
    }

    private fun page(label: String, cols: Float, rows: Float, fill: Board.() -> Unit) =
        ActionPage(label, cols, rows, Board().apply(fill).spots)

    /** The keyboard as a real one is laid out: its main block, then everything right of it. */
    fun wideKeyboard(): List<ActionPage> = listOf(
        page("Main", WIDE_KEYS, 6f) {
            key(ESC, 0f, 0f, 1.5f)
            run((0..3).map { 0x3A + it }, 1.875f, 0f)
            run((4..7).map { 0x3A + it }, 6.4375f, 0f)
            run((8..11).map { 0x3A + it }, 11f, 0f)
            key(0x35, 0f, 1f); run(0x1E..0x27, 1f, 1f); key(0x2D, 11f, 1f); key(0x2E, 12f, 1f); key(BACKSPACE, 13f, 1f, 2f)
            key(TAB, 0f, 2f, 1.5f); letters("QWERTYUIOP", 1.5f, 2f); key(0x2F, 11.5f, 2f); key(0x30, 12.5f, 2f); key(0x31, 13.5f, 2f, 1.5f)
            key(CAPS, 0f, 3f, 1.75f); letters("ASDFGHJKL", 1.75f, 3f); key(0x33, 10.75f, 3f); key(0x34, 11.75f, 3f); key(ENTER, 12.75f, 3f, 2.25f)
            key(HidUsage.LEFT_SHIFT, 0f, 4f, 2.25f); letters("ZXCVBNM", 2.25f, 4f); run(0x36..0x38, 9.25f, 4f); key(HidUsage.RIGHT_SHIFT, 12.25f, 4f, 2.75f)
            run(listOf(HidUsage.LEFT_CTRL, HidUsage.LEFT_GUI, HidUsage.LEFT_ALT), 0f, 5f, 1.25f)
            key(SPACE, 3.75f, 5f, 6.25f)
            run(listOf(HidUsage.RIGHT_ALT, HidUsage.RIGHT_GUI, MENU, HidUsage.RIGHT_CTRL), 10f, 5f, 1.25f)
        },
        page("Nav, numpad, media", WIDE_KEYS, 6f) {
            run(listOf(0x46, 0x47, 0x48), 0f, 0f)
            navigation(0f, 1f)
            key(NON_US, 0f, 3f)
            arrows(0f, 4f)
            numpad(3.75f, 0f)
            moreF(8.5f, 0f, 1.625f)
            media(8.5f, 3.5f, 6.5f / 3f)
        },
    )

    /** The same keys for a narrow pane, as a phone's keyboard has them. */
    fun narrowKeyboard(): List<ActionPage> = listOf(
        page("Letters", NARROW_KEYS, 5f) {
            run(0x1E..0x27, 0f, 0f)
            letters("QWERTYUIOP", 0f, 1f)
            letters("ASDFGHJKL", 0f, 2f); key(BACKSPACE, 9f, 2f)
            key(HidUsage.LEFT_SHIFT, 0f, 3f, 1.5f); letters("ZXCVBNM", 1.5f, 3f); key(ENTER, 8.5f, 3f, 1.5f)
            run(listOf(HidUsage.LEFT_CTRL, HidUsage.LEFT_ALT), 0f, 4f, 1.25f); key(HidUsage.LEFT_GUI, 2.5f, 4f)
            key(SPACE, 3.5f, 4f, 4f); key(TAB, 7.5f, 4f, 1.25f); key(ESC, 8.75f, 4f, 1.25f)
        },
        page("F-keys, arrows", NARROW_KEYS, 5f) {
            run((0..9).map { 0x3A + it }, 0f, 0f)
            run(listOf(0x44, 0x45, CAPS, 0x46, 0x47, 0x48, MENU), 0f, 1f)
            navigation(7f, 1f)
            run(listOf(0x35, 0x2D, 0x2E, 0x2F, 0x30, 0x31, NON_US), 0f, 2f)
            run(listOf(0x33, 0x34, 0x36, 0x37, 0x38), 0f, 3f)
            run(listOf(HidUsage.RIGHT_SHIFT, HidUsage.RIGHT_CTRL, HidUsage.RIGHT_ALT, HidUsage.RIGHT_GUI), 0f, 4f, 1.625f)
            arrows(7f, 3f)
        },
        page("Numpad, media", NARROW_KEYS, 5f) {
            numpad(0f, 0f)
            moreF(4.4f, 0f, 1.4f)
            media(4.4f, 3f, 5.6f / 3f)
        },
    )

    /** A controller's drawing, in dp-like units: the smallest thing on it is [PAD_KEY] across. */
    const val PAD_WIDTH = 430f
    const val PAD_HEIGHT = 252f
    const val PAD_KEY = 42f

    /** A controller's left stick, right stick and D-pad centres (and the face buttons'), where their arrows sit round. */
    val LEFT_STICK = 75f to 105f
    val RIGHT_STICK = 278f to 189f
    val DPAD = 152f to 189f
    val FACE = 355f to 105f

    /** A cross of four round ([cx], [cy]): right, left, down, up. */
    private fun cross(at: Pair<Float, Float>, right: Pair<OutputTarget, String>, left: Pair<OutputTarget, String>, down: Pair<OutputTarget, String>, up: Pair<OutputTarget, String>): List<DrawnAction> {
        fun spot(p: Pair<OutputTarget, String>, dx: Int, dy: Int) =
            DrawnAction(p.first, p.second, at.first + (dx - 0.5f) * PAD_KEY, at.second + (dy - 0.5f) * PAD_KEY, PAD_KEY, PAD_KEY)
        return listOf(spot(right, 1, 0), spot(left, -1, 0), spot(down, 0, 1), spot(up, 0, -1))
    }

    /**
     * The controller's page. [axes]: the action follows a stick (an analog card), so the sticks' arrows are its
     * whole axes, X and Y and their inverted ones, instead of a push that way.
     */
    fun controller(axes: Boolean): ActionPage {
        fun pad(b: GamepadButton, x: Float, y: Float, w: Float = PAD_KEY, h: Float = PAD_KEY) =
            DrawnAction(OutputTarget.Pad(b), b.label, x, y, w, h)
        fun at(b: GamepadButton, cx: Float, cy: Float) = pad(b, cx - PAD_KEY / 2, cy - PAD_KEY / 2)
        fun face(b: GamepadButton) = OutputTarget.Pad(b) to b.label
        fun way(a: GamepadAxis, sign: Float, arrow: String): Pair<OutputTarget, String> {
            val name = if (a == GamepadAxis.LX || a == GamepadAxis.RX) "X" else "Y"
            return OutputTarget.PadAxis(a, sign) to if (!axes) arrow else if (sign > 0) name else "$name inv"
        }
        val shoulder = 70f
        return ActionPage("Controller", PAD_WIDTH, PAD_HEIGHT, buildList {
            add(DrawnAction(OutputTarget.PadAxis(GamepadAxis.LT), "LT", 4f, 0f, shoulder, PAD_KEY))
            add(pad(GamepadButton.LB, 78f, 0f, shoulder))
            add(pad(GamepadButton.RB, PAD_WIDTH - 78f - shoulder, 0f, shoulder))
            add(DrawnAction(OutputTarget.PadAxis(GamepadAxis.RT), "RT", PAD_WIDTH - 4f - shoulder, 0f, shoulder, PAD_KEY))
            addAll(cross(LEFT_STICK, way(GamepadAxis.LX, 1f, "→"), way(GamepadAxis.LX, -1f, "←"), way(GamepadAxis.LY, 1f, "↓"), way(GamepadAxis.LY, -1f, "↑")))
            add(at(GamepadButton.LS, LEFT_STICK.first, LEFT_STICK.second))
            addAll(cross(RIGHT_STICK, way(GamepadAxis.RX, 1f, "→"), way(GamepadAxis.RX, -1f, "←"), way(GamepadAxis.RY, 1f, "↓"), way(GamepadAxis.RY, -1f, "↑")))
            add(at(GamepadButton.RS, RIGHT_STICK.first, RIGHT_STICK.second))
            addAll(cross(
                DPAD, OutputTarget.Pad(GamepadButton.DPAD_RIGHT) to "→", OutputTarget.Pad(GamepadButton.DPAD_LEFT) to "←",
                OutputTarget.Pad(GamepadButton.DPAD_DOWN) to "↓", OutputTarget.Pad(GamepadButton.DPAD_UP) to "↑",
            ))
            addAll(cross(FACE, face(GamepadButton.B), face(GamepadButton.X), face(GamepadButton.A), face(GamepadButton.Y)))
            add(at(GamepadButton.BACK, 168f, 78f))
            add(at(GamepadButton.GUIDE, PAD_WIDTH / 2, 78f))
            add(at(GamepadButton.START, 262f, 78f))
            add(at(GamepadButton.SHARE, PAD_WIDTH / 2, 123f))
            add(at(GamepadButton.M1, 25f, 228f))
            add(at(GamepadButton.M2, 68f, 228f))
            add(at(GamepadButton.M3, PAD_WIDTH - 68f, 228f))
            add(at(GamepadButton.M4, PAD_WIDTH - 25f, 228f))
        })
    }

    /** The mouse's body in its drawing: left, top, right, bottom. */
    val MOUSE_BODY = floatArrayOf(60f, 4f, 232f, 248f)

    /** Where the mouse drawing's motion part starts (what a Move, a gyro axis or a stick can drive). */
    const val MOUSE_MOTION_X = 262f

    /** The mouse's page: its buttons and wheel on the left, what follows a motion on the right. */
    val mouse: ActionPage = ActionPage("Mouse", PAD_WIDTH, PAD_HEIGHT, buildList {
        fun button(b: MouseButton, label: String, x: Float, y: Float, w: Float, h: Float) = add(DrawnAction(OutputTarget.Mouse(b), label, x, y, w, h))
        button(MouseButton.LEFT, "Left", 66f, 10f, 56f, 128f)
        button(MouseButton.RIGHT, "Right", 170f, 10f, 56f, 128f)
        add(DrawnAction(OutputTarget.Wheel(1), "↑", 125f, 10f, PAD_KEY, PAD_KEY))
        button(MouseButton.MIDDLE, "Mid", 125f, 53f, PAD_KEY, PAD_KEY)
        add(DrawnAction(OutputTarget.Wheel(-1), "↓", 125f, 96f, PAD_KEY, PAD_KEY))
        add(DrawnAction(OutputTarget.SideWheel(-1), "←", 104f, 164f, PAD_KEY, PAD_KEY))
        add(DrawnAction(OutputTarget.SideWheel(1), "→", 148f, 164f, PAD_KEY, PAD_KEY))
        button(MouseButton.FORWARD, "Fwd", 6f, 98f, 50f, PAD_KEY)
        button(MouseButton.BACK, "Back", 6f, 144f, 50f, PAD_KEY)
        val w = 80f
        val names = mapOf(MouseMotion.MOVE_X to "Move X", MouseMotion.MOVE_Y to "Move Y", MouseMotion.WHEEL to "Scroll", MouseMotion.HWHEEL to "Scroll ↔")
        MouseMotion.entries.forEachIndexed { i, m ->
            val y = 52f + i * 46f
            add(DrawnAction(OutputTarget.MouseAxis(m), names[m] ?: m.label, MOUSE_MOTION_X, y, w, PAD_KEY))
            add(DrawnAction(OutputTarget.MouseAxis(m, -1f), "reversed", MOUSE_MOTION_X + w + 4f, y, w, PAD_KEY))
        }
    })
}
