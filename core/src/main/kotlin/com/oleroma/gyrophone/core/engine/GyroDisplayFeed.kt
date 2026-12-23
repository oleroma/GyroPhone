package com.oleroma.gyrophone.core.engine

import com.oleroma.gyrophone.core.model.GyroDisplay
import com.oleroma.gyrophone.core.model.GyroDisplayKind
import com.oleroma.gyrophone.core.model.GyroSettings
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.MotionAxis
import com.oleroma.gyrophone.core.model.MouseMotion
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.trackballLocks
import com.oleroma.gyrophone.core.model.TRACKBALL_STOP
import com.oleroma.gyrophone.core.model.easeOf
import com.oleroma.gyrophone.core.model.TurnsWith
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The data one gyro display ([com.oleroma.gyrophone.core.model.TouchKind.DISPLAY], control [id])
 * draws, gathered from gyro samples ([feed], the gyro thread), accelerometer readings ([up]) and
 * magnetometer readings ([north]); the UI reads it once per frame. Only what its [display] kind
 * needs is kept up to date.
 */
class GyroDisplayFeed(val id: String, display: GyroDisplay) {
    /** Replaced from the UI when its settings change; read once per sample. */
    @Volatile var display: GyroDisplay = display

    /** The pose the pose kinds show ([GyroDisplayKind.pose]): turned by the gyro, or against the world with gravity. */
    val pose = GyroPose()

    /** The graph's speeds (GRAPH only). */
    val trace: GyroTrace? = if (display.kind == GyroDisplayKind.GRAPH) GyroTrace() else null

    /** The laser pointer's trail and paint (LASER only), kept and drawn by the UI. */
    val laser: LaserTrace? = if (display.kind == GyroDisplayKind.LASER) LaserTrace() else null

    /** A ratchet was held at the last sample (the laser pointer dims its beam and stops trailing). */
    @Volatile var ratchetHeld = false
        private set

    /** Ratchet presses so far: one shorter than a screen frame still clears the paint ([LaserTrace.press]). */
    @Volatile var ratchetPresses = 0
        private set

    /** A laser pointer's fire output ([GyroDisplay.laserFire]) is being sent; set by the runtime. */
    @Volatile var firing = false

    /** A laser pointer's Aim display output is sent now (as [firing]). */
    @Volatile var aiming = false

    /**
     * Which gyro axis moves the mouse sideways and which up and down, and which way ([cameraMapOf]):
     * a display turning with the camera turns as the game's camera, by those. Set by the runtime.
     */
    @Volatile var cameraMap: Int = DEFAULT_CAMERA_MAP

    /** Seconds since the phone stopped turning, or since the ratchet press while easing on it. */
    private var calm = 0f

    /** Easing back after a ratchet press ([GyroDisplay.easeOnRatchet]), until straight or let go. */
    private var easing = false

    /** [GyroDisplay.restNow] of [restOf], kept so a sample does not make it again. */
    @Volatile private var restOf: GyroDisplay? = null

    /**
     * The World or Player gyro space is on: the pose is the phone's real one, fed about the
     * screen's own axes whatever the base orientation, level from gravity alone (no saved grip,
     * [GyroDisplay.rest]). Switching starts the pose again.
     */
    @Volatile var realWorld = false
        set(v) {
            if (field == v) return
            field = v
            restOf = null
            pose.reset()
        }

    /** [d]'s resting grip as shown now: none in the real world ([realWorld]). */
    private fun restIn(d: GyroDisplay): FloatArray? = if (realWorld) null else d.restNow

    /** Its mode at the last sample (gravity, what turns it): switching starts it straight. */
    private var wasGravity = display.needsGravity
    private var wasTurns = display.turnsWith
    private var wasCompass = display.needsCompass

    /**
     * One sample: rates in deg/s ([GyroMouse.motion]) over [dtSeconds]; [axes] the gyro axes that
     * move the mouse ([MappingEngine.gyroAxes]); a ratchet was just [pressed]; one is [held];
     * [gyro] the gyro settings in use (a trackball may turn by their real world sensitivity).
     */
    fun feed(
        yaw: Float, pitch: Float, roll: Float, dtSeconds: Float, axes: Int, pressed: Boolean, held: Boolean,
        gyro: GyroSettings? = null,
    ) {
        feedPose(yaw, pitch, roll, dtSeconds, axes, pressed, held, gyro)
        if (laser != null) record()
    }

    private fun feedPose(
        yaw: Float, pitch: Float, roll: Float, dtSeconds: Float, axes: Int, pressed: Boolean, held: Boolean,
        gyro: GyroSettings?,
    ) {
        val d = display
        if (pressed) ratchetPresses++ // one writer (the sample's thread); before [ratchetHeld], so a frame never takes one press for two
        ratchetHeld = held
        if (d.kind == GyroDisplayKind.GRAPH) {
            // Shown names: the turn through the screen (stored as roll) is yaw.
            if (dtSeconds > 0f) trace?.add(roll, pitch, yaw, dtSeconds, held)
            return
        }
        if (!d.kind.pose) return
        if (d.needsGravity != wasGravity || d.turnsWith != wasTurns) {
            wasGravity = d.needsGravity
            wasTurns = d.turnsWith
            pose.reset()
        }
        // The camera's turn: the live gyro axes' share (other camera moves come through [camera]).
        fun cameraTurn() {
            // Turning by the mouse counts, the live gyro's come through [camera] as every other move's.
            if (dtSeconds == 0f || axes == 0 || d.turnsByCounts) return
            if (d.turnsWith == TurnsWith.CAMERA) {
                // As the game's camera: the axis on mouse X turns it right, the one on mouse Y up; no roll.
                fun deg(code: Int): Float {
                    val a = code and 0x7F
                    if (a == 0) return 0f
                    val axis = CAMERA_AXES[a - 1]
                    if (axes and MappingEngine.gyroBit(axis) == 0) return 0f
                    val rate = when (a) { 1 -> yaw; 2 -> pitch; else -> roll }
                    return rate * dtSeconds * cameraSpeed(d, gyro, axis) * (if (code and 0x80 != 0) -1f else 1f)
                }
                val map = cameraMap
                pose.cameraTurn(deg(map and 0xFF), deg(map shr 8 and 0xFF))
                return
            }
            fun k(a: MotionAxis) = if (axes and MappingEngine.gyroBit(a) == 0) 0f else cameraSpeed(d, gyro, a)
            trackballTurn(d, yaw * k(MotionAxis.YAW), pitch * k(MotionAxis.PITCH), roll * k(MotionAxis.ROLL), dtSeconds)
        }
        // A trackball eases back only on the axes picked to.
        if (d.isTrackball) {
            cameraTurn()
            trackballEase(d, dtSeconds, pressed, held, yaw, pitch, roll)
            return
        }
        val compass = d.needsCompass
        if (restOf !== d) {
            restOf = d
            pose.rest = restIn(d)
        }
        // Turning the compass on takes the way the phone faces as heading 0.
        if (compass && !wasCompass) pose.aimHere()
        wasCompass = compass
        // With the compass the heading is the compass's: a ratchet press aims it again.
        if (pressed && compass) pose.aimHere()
        val onRatchet = d.ease && d.easeOnRatchet && !compass
        if (!onRatchet) easing = false
        else if (pressed) {
            easing = true
            calm = 0f
        }
        // Letting the ratchet go stops it at once: the phone's turn takes over, never fought.
        else if (!held) easing = false
        // While a ratchet is held it eases back until straight (the gyro is paused then).
        if (easing) easeAfterPress(d, dtSeconds)
        if (dtSeconds == 0f) return
        if (d.followsCamera) {
            cameraTurn()
        } else if (d.needsGravity) {
            pose.fuse(yaw, pitch, roll, dtSeconds, 0f, compass)
        } else if (axes != 0) {
            pose.rotate(
                if (axes and MappingEngine.gyroBit(MotionAxis.YAW) != 0) yaw else 0f,
                if (axes and MappingEngine.gyroBit(MotionAxis.PITCH) != 0) pitch else 0f,
                if (axes and MappingEngine.gyroBit(MotionAxis.ROLL) != 0) roll else 0f,
                dtSeconds,
            )
        }
        if (!d.ease || compass || d.easeOnRatchet) return
        val busy = sqrt(yaw * yaw + pitch * pitch + roll * roll) > STILL_DPS
        calm = if (busy) 0f else calm + dtSeconds
        if (busy || calm < d.easeDelayMs / 1000f) return
        easeBack(d, dtSeconds)
    }

    /** One step of easing back over [dt] seconds: the heading (always with gravity) or the whole pose. */
    private fun easeBack(d: GyroDisplay, dt: Float) {
        // By time: an exponential, 95% of the way back after easeSeconds.
        val amount = if (d.easeBySpeed) d.easeSpeed * DEG_TO_RAD * dt else 3f * dt / d.easeSeconds.coerceAtLeast(0.05f)
        if (d.needsGravity || d.easeHeadingOnly) pose.easeHeading(d.easeBySpeed, amount) else pose.easeAll(d.easeBySpeed, amount)
    }

    /** Easing after a ratchet press: after the delay, until it is (nearly) straight, then exactly straight. */
    private fun easeAfterPress(d: GyroDisplay, dt: Float) {
        calm += dt
        if (calm < d.easeDelayMs / 1000f) return
        easeBack(d, dt)
        val heading = d.needsGravity || d.easeHeadingOnly
        val h = if (heading) pose.headingFrom(pose.rest) else 0f
        val left = if (heading) abs(h) else pose.angle()
        if (left > STRAIGHT_RAD) return
        easing = false
        if (heading) pose.turnHeading(-h) else pose.straighten()
    }

    private val q = FloatArray(4)

    /**
     * The pose shown, as a row-major 3×3 matrix into [out] (UI thread): seen from the resting grip
     * ([GyroDisplay.rest], with gravity), so held that way it shows face-on and the phone's own yaw,
     * pitch and roll show as the same turns on screen; its turn times [GyroDisplay.motionScale]. As
     * the PC overlays show it.
     */
    fun shown(out: FloatArray) {
        pose.quaternion(q)
        shownFrom(q, out)
    }

    /** [shown] for the pose quaternion [pq] (w, x, y, z), such as one from [history]. */
    fun shownFrom(pq: FloatArray, out: FloatArray) {
        val d = display
        // Following the camera it turns by Spin (or as far as the game's camera): no turn amount on top.
        shownMatrix(pq, shownRest(d), if (d.followsCamera) 1f else d.motionScale, out)
    }

    /** [restIn] of a display and [realWorld], kept whole so a reader on any thread sees one set. */
    private class ShownRest(val display: GyroDisplay, val realWorld: Boolean, val rest: FloatArray?)

    @Volatile private var shownRestCache: ShownRest? = null

    /** [restIn] for [shownFrom], made again only when the display or [realWorld] changed (it runs for every pose). */
    private fun shownRest(d: GyroDisplay): FloatArray? {
        val real = realWorld
        val c = shownRestCache
        if (c != null && c.display === d && c.realWorld == real) return c.rest
        val rest = if (real) null else d.restNow
        shownRestCache = ShownRest(d, real, rest)
        return rest
    }

    /**
     * The pose after each sample that turned it (pointer only): the UI draws the beam's path
     * through every one, not just the pose at each screen frame, so a fast turn paints a smooth
     * curve instead of straight pieces from frame to frame.
     */
    val history: PoseHistory? = if (display.kind == GyroDisplayKind.LASER) PoseHistory() else null
    private var recordedVersion = Long.MIN_VALUE
    private val recordQ = FloatArray(4)

    /** Writes the pose to [history] if it turned since the last sample (the sample's thread). */
    private fun record() {
        val h = history ?: return
        val v = pose.version
        if (v == recordedVersion) return
        recordedVersion = v
        pose.quaternion(recordQ)
        h.add(recordQ, System.nanoTime())
    }

    /**
     * Its samples start again after a pause (the pad was covered by the black screen or the
     * latency markers): one held to gravity settles onto it again at once ([GyroPose.resettle]).
     */
    fun resume() {
        if (display.needsGravity) pose.resettle()
    }

    /**
     * Level without gravity: the pose starts again from straight (with gravity, Level saves the
     * tilt now as [GyroDisplay.rest], from [GyroPose.tiltFromUp]).
     */
    fun restart() = pose.straighten()

    /** Set orientation: the pose starts again, from gravity where it has it, facing ahead. */
    fun startOver() {
        restOf = null
        if (display.needsGravity) pose.reset() else pose.straighten()
    }

    /**
     * Mouse counts [dx], [dy] sent by anything but the live gyro ([MappingEngine.cameraSink]), on
     * the thread that [feed]s it (never the pump's: the history and the turn's scratch have one writer). One that follows the camera ([GyroDisplay.followsCamera]) turns as the gyro turn that would send them would turn it:
     * about the gyro axis [routes] map to that mouse axis (roll for X, pitch for Y when none does),
     * at [gyro]'s sensitivity of that axis.
     */
    fun camera(dx: Int, dy: Int, routes: List<Mapping>, gyro: GyroSettings) {
        cameraPose(dx, dy, routes, gyro)
        if (laser != null) record()
    }

    private val cameraDeg = FloatArray(3)

    private fun cameraPose(dx: Int, dy: Int, routes: List<Mapping>, gyro: GyroSettings) {
        val d = display
        if (!d.followsCamera) return
        if (d.turnsByCounts) {
            // As far as the game's camera turns for these counts: slower while aiming, as the game does.
            val g = degPerCount(gyro) * (if (aiming) d.aimSens.coerceIn(AIM_SENS_MIN, 1f) else 1f)
            if (d.turnsWith == TurnsWith.CAMERA) {
                // Sideways counts turn it right, up and down ones up (the counts' Y is down +); no roll.
                pose.cameraTurn(dx * g, -dy * g)
            } else {
                val deg = cameraCounts(dx, dy, routes, gyro, g, cameraDeg)
                trackballTurn(d, deg[0], deg[1], deg[2], 1f)
            }
            return
        }
        val deg = cameraDegrees(dx, dy, routes, gyro, cameraDeg)
        if (d.turnsWith == TurnsWith.CAMERA) {
            // As the game's camera: sideways counts turn it right, up and down ones up; no roll.
            fun turn(code: Int): Float {
                val a = code and 0x7F
                if (a == 0) return 0f
                return deg[a - 1] * cameraSpeed(d, gyro, CAMERA_AXES[a - 1]) * (if (code and 0x80 != 0) -1f else 1f)
            }
            val map = cameraMapOf(routes, gyro)
            cameraMap = map
            pose.cameraTurn(turn(map and 0xFF), turn(map shr 8 and 0xFF))
            return
        }
        trackballTurn(
            d, deg[0] * cameraSpeed(d, gyro, MotionAxis.YAW), deg[1] * cameraSpeed(d, gyro, MotionAxis.PITCH),
            deg[2] * cameraSpeed(d, gyro, MotionAxis.ROLL), 1f,
        )
    }

    /**
     * A trackball's turn by gyro turns [yaw], [pitch], [roll] (deg/s over [dt], or degrees with
     * [dt] 1): about each of its fixed axes by the turn [GyroDisplay.trackballAxes] picks for it.
     */
    private fun trackballTurn(d: GyroDisplay, yaw: Float, pitch: Float, roll: Float, dt: Float) {
        val m = d.trackballAxes
        // None (or a lock saved before None meant it) holds an axis: no gyro turn drives it.
        val locks = trackballLocks(m)
        val stops = trackballBits(m, TRACKBALL_STOP)
        val k = DEG_TO_RAD * dt
        val now = System.nanoTime()
        val turn = turnStep
        for (i in 0..2) {
            turn[i] = if (locks and (1 shl i) != 0) 0f else about(m, i, yaw, pitch, roll) * k
            if (abs(turn[i]) > ACTIVE_RAD) activeAt[i] = now
        }
        if (d.trackballOwnAxes) {
            // About its own axes as it now points: up and down, left and right always square to where it aims
            // (no stops: there are no poles).
            pose.turnOwn(turn[1], -turn[0], -turn[2])
            return
        }
        // About the sphere's axes, as a game camera turns (a gimbal), so each axis has its own angle.
        pose.gimbalTurn(-turn[0], turn[1], -turn[2], locks, stops)
    }

    private val turnStep = FloatArray(3)

    /** When each trackball axis (yaw, pitch, roll) last turned by the gyro (System.nanoTime). */
    private val activeAt = LongArray(3) { Long.MIN_VALUE / 2 }

    /** The trackball axes (bit 0 yaw, 1 pitch, 2 roll) the gyro turned in the last [ACTIVE_NS], to light them up. */
    fun trackballActive(nowNs: Long = System.nanoTime()): Int {
        var acc = 0
        for (i in 0..2) if (nowNs - activeAt[i] < ACTIVE_NS) acc = acc or (1 shl i)
        return acc
    }

    /** Per trackball axis: seconds since the phone stopped (or since the ratchet press), easing on a held ratchet. */
    private val axisCalm = FloatArray(3)
    private val axisEasing = BooleanArray(3)
    private val angles = FloatArray(3)
    private val easeStep = FloatArray(3)

    /**
     * Eases the trackball's axes picked to ([GyroDisplay.trackballEase]) back toward straight over
     * [dt] seconds: on a ratchet [pressed] while it is [held], or once the phone (turning at [yaw],
     * [pitch], [roll] deg/s) stopped; each by its own delay and speed.
     */
    private fun trackballEase(d: GyroDisplay, dt: Float, pressed: Boolean, held: Boolean, yaw: Float, pitch: Float, roll: Float) {
        val ease = d.trackballEase
        var anyOn = false
        for (i in ease.indices) if (ease[i].on) anyOn = true
        if (!anyOn) {
            axisEasing.fill(false)
            return
        }
        val busy = sqrt(yaw * yaw + pitch * pitch + roll * roll) > STILL_DPS
        pose.gimbalAngles(angles)
        // A None axis never eases back, whatever its (hidden) ease setting says.
        val locked = trackballLocks(d.trackballAxes)
        var any = false
        for (i in 0..2) {
            easeStep[i] = 0f
            val e = d.easeOf(i)
            if (!e.on || locked and (1 shl i) != 0) {
                axisEasing[i] = false
                continue
            }
            if (e.onRatchet) {
                if (pressed) {
                    axisEasing[i] = true
                    axisCalm[i] = 0f
                } else if (!held) axisEasing[i] = false
                if (!axisEasing[i]) continue
                axisCalm[i] += dt
            } else {
                axisCalm[i] = if (busy) 0f else axisCalm[i] + dt
                if (busy) continue
            }
            if (dt == 0f || axisCalm[i] < e.delayMs / 1000f) continue
            val a = angles[i]
            if (a == 0f) continue
            // By time: an exponential, 95% of the way back after its seconds; then exactly straight.
            var next = if (e.bySpeed) a - a.coerceIn(-e.speed * DEG_TO_RAD * dt, e.speed * DEG_TO_RAD * dt)
            else a * (1f - (3f * dt / e.seconds.coerceAtLeast(0.05f)).coerceAtMost(1f))
            if (abs(next) < STRAIGHT_RAD) next = 0f
            easeStep[i] = next - a
            any = true
        }
        val m = d.trackballAxes
        // About its own axes a locked one can still have turned (a loop's twist): ease it too, held by nothing.
        if (any) {
            if (d.trackballOwnAxes) pose.gimbalTurn(easeStep[0], easeStep[1], easeStep[2], 0, 0, asSeen = false)
            else pose.gimbalTurn(easeStep[0], easeStep[1], easeStep[2], trackballLocks(m), trackballBits(m, TRACKBALL_STOP), asSeen = false)
        }
    }

    /** Bits 0, 1, 2: which trackball axes (up, right, through the screen) [m] ([GyroDisplay.trackballAxes]) has [flag] on. */
    private fun trackballBits(m: Int, flag: Int): Int {
        // A plain loop: it runs every gyro sample and must not allocate.
        var acc = 0
        for (i in 0..2) if (m shr (8 * i) and flag != 0) acc = acc or (1 shl i)
        return acc
    }

    /** Axis [i]'s turn (0 up, 1 right, 2 through the screen) by axis mapping [m] ([GyroDisplay.trackballAxes]) of gyro turns [yaw], [pitch], [roll]. */
    private fun about(m: Int, i: Int, yaw: Float, pitch: Float, roll: Float): Float {
        val code = m shr (8 * i) and 0xFF
        val v = when (code and 0x1F) { 1 -> yaw; 2 -> pitch; 3 -> roll; else -> 0f }
        return if (code and 0x80 != 0) -v else v
    }

    /** How far it turns per degree the phone turns on [a] when not turning by the counts ([GyroDisplay.turnsByCounts]): Spin times. */
    @Suppress("UNUSED_PARAMETER")
    private fun cameraSpeed(d: GyroDisplay, gyro: GyroSettings?, a: MotionAxis): Float = d.trackballSpin

    /**
     * The compass ([GyroDisplay.needsCompass]) takes the way the phone faces now as heading 0 (the
     * app opened, edit mode closed, the workspace changed).
     */
    fun aimHere() = pose.aimHere()

    /** An accelerometer reading in the phone's frame (right, up, toward the player) and gravity [g] in its units. */
    fun up(x: Float, y: Float, z: Float, g: Float) {
        if (display.needsGravity) pose.setUp(x, y, z, g)
    }

    /** A magnetometer reading in the phone's frame, as [up]. */
    fun north(x: Float, y: Float, z: Float) {
        if (display.needsCompass) pose.setNorth(x, y, z)
    }

    companion object {
        /** [q] (w, x, y, z; changed) seen from [rest] and its turn scaled by [scale], as a matrix into [out]. */
        fun shownMatrix(q: FloatArray, rest: FloatArray?, scale: Float, out: FloatArray) {
            var w = q[0]
            var x = q[1]
            var y = q[2]
            var z = q[3]
            if (rest != null) {
                // conj(rest) * q
                val rw = rest[0]
                val rx = -rest[1]
                val ry = -rest[2]
                val rz = -rest[3]
                val nw = rw * w - rx * x - ry * y - rz * z
                val nx = rw * x + rx * w + ry * z - rz * y
                val ny = rw * y - rx * z + ry * w + rz * x
                val nz = rw * z + rx * y - ry * x + rz * w
                w = nw; x = nx; y = ny; z = nz
            }
            val k = scale.coerceIn(0.25f, 4f)
            if (abs(k - 1f) >= 0.001f) {
                if (w < 0f) {
                    w = -w; x = -x; y = -y; z = -z // the short way round
                }
                val cw = w.coerceIn(-1f, 1f)
                val sn = sqrt((1f - cw * cw).coerceAtLeast(0f))
                if (sn < 1e-5f) {
                    w = 1f; x = 0f; y = 0f; z = 0f
                } else {
                    val a = (2f * acos(cw) * k).coerceAtMost(PI_F) / 2f
                    val r = sin(a) / sn
                    w = cos(a); x *= r; y *= r; z *= r
                }
            }
            out[0] = 1 - 2 * (y * y + z * z); out[1] = 2 * (x * y - w * z); out[2] = 2 * (x * z + w * y)
            out[3] = 2 * (x * y + w * z); out[4] = 1 - 2 * (x * x + z * z); out[5] = 2 * (y * z - w * x)
            out[6] = 2 * (x * z - w * y); out[7] = 2 * (y * z + w * x); out[8] = 1 - 2 * (x * x + y * y)
        }

        private const val PI_F = Math.PI.toFloat()

        /**
         * The phone turn (degrees on yaw, pitch, roll) that would send mouse counts [dx], [dy]: about
         * the gyro axis [routes] map to that mouse axis (roll for X, pitch for Y when none does), at
         * [gyro]'s sensitivity of that axis.
         */
        fun cameraDegrees(dx: Int, dy: Int, routes: List<Mapping>, gyro: GyroSettings): FloatArray =
            cameraDegrees(dx, dy, routes, gyro, FloatArray(3))

        /** [cameraDegrees] into [deg] (3 long, overwritten), so nothing is made per call. */
        fun cameraDegrees(dx: Int, dy: Int, routes: List<Mapping>, gyro: GyroSettings, deg: FloatArray): FloatArray {
            deg[0] = 0f; deg[1] = 0f; deg[2] = 0f
            fun add(n: Int, motion: MouseMotion, fallback: MotionAxis) {
                if (n == 0) return
                val m = routes.firstOrNull { it.source is InputSource.Gyro && (it.target as? OutputTarget.MouseAxis)?.motion == motion }
                val a = (m?.source as? InputSource.Gyro)?.axis ?: fallback
                val i = when (a) {
                    MotionAxis.YAW -> 0
                    MotionAxis.PITCH -> 1
                    MotionAxis.ROLL -> 2
                    else -> return
                }
                val perDeg = gyro.sensitivityOf(a) * ((m?.target as? OutputTarget.MouseAxis)?.scale ?: 1f)
                if (perDeg != 0f) deg[i] += n / perDeg
            }
            add(dx, MouseMotion.MOVE_X, MotionAxis.ROLL)
            // The gyro's Y is up +, the counts' down +.
            add(-dy, MouseMotion.MOVE_Y, MotionAxis.PITCH)
            return deg
        }

        /**
         * The game camera's turn (degrees, into [deg]: yaw, pitch, roll) for mouse counts [dx], [dy] at
         * [degPerCount] game degrees per count, about the gyro axis [routes] map to that mouse axis (roll
         * for X, pitch for Y when none does), the way that axis turns to send them.
         */
        fun cameraCounts(dx: Int, dy: Int, routes: List<Mapping>, gyro: GyroSettings, degPerCount: Float, deg: FloatArray): FloatArray {
            deg[0] = 0f; deg[1] = 0f; deg[2] = 0f
            fun add(n: Int, motion: MouseMotion, fallback: MotionAxis) {
                if (n == 0) return
                val m = routes.firstOrNull { it.source is InputSource.Gyro && (it.target as? OutputTarget.MouseAxis)?.motion == motion }
                val a = (m?.source as? InputSource.Gyro)?.axis ?: fallback
                val i = when (a) {
                    MotionAxis.YAW -> 0
                    MotionAxis.PITCH -> 1
                    MotionAxis.ROLL -> 2
                    else -> return
                }
                val perDeg = gyro.sensitivityOf(a) * ((m?.target as? OutputTarget.MouseAxis)?.scale ?: 1f)
                if (perDeg != 0f) deg[i] += n * degPerCount * (if (perDeg < 0f) -1f else 1f)
            }
            add(dx, MouseMotion.MOVE_X, MotionAxis.ROLL)
            // The gyro's Y is up +, the counts' down +.
            add(-dy, MouseMotion.MOVE_Y, MotionAxis.PITCH)
            return deg
        }

        /**
         * Game camera degrees per mouse count: from the game's turn ([GyroSettings.gameCountsPer360])
         * of [gyro] when known, else as far as the phone at its shared sensitivity (an axis with its
         * own higher sensitivity turns further, as the game's camera would).
         */
        fun degPerCount(gyro: GyroSettings): Float {
            if (gyro.gameCountsPer360 > 0f) return 360f / gyro.gameCountsPer360
            val s = abs(gyro.sensitivity)
            return if (s > 0f) 1f / s else 1f / GyroSettings.DEFAULT_SENSITIVITY
        }

        /** The lowest Aim sens ([GyroDisplay.aimSens]). */
        const val AIM_SENS_MIN = 0.1f

        private val CAMERA_AXES = arrayOf(MotionAxis.YAW, MotionAxis.PITCH, MotionAxis.ROLL)

        /** No routes known: roll moves the mouse sideways, pitch up and down (as [cameraDegrees] falls back to). */
        const val DEFAULT_CAMERA_MAP = 3 or (2 shl 8)

        /**
         * Which gyro axis [routes] put on mouse X (low byte) and on mouse Y (next byte), each 1 yaw,
         * 2 pitch, 3 roll, + 0x80 when it moves the mouse the other way (a negative scale or
         * sensitivity): the way the camera turns for that axis's turn. Roll for X and pitch for Y when
         * none does. Also in OVERLAY (bytes 149, 150) for the PC's overlays.
         */
        fun cameraMapOf(routes: List<Mapping>, gyro: GyroSettings): Int {
            fun code(motion: MouseMotion, fallback: MotionAxis): Int {
                val m = routes.firstOrNull { it.source is InputSource.Gyro && (it.target as? OutputTarget.MouseAxis)?.motion == motion }
                val a = (m?.source as? InputSource.Gyro)?.axis ?: fallback
                val i = when (a) {
                    MotionAxis.YAW -> 1
                    MotionAxis.PITCH -> 2
                    MotionAxis.ROLL -> 3
                    else -> return 0
                }
                val perDeg = gyro.sensitivityOf(a) * ((m?.target as? OutputTarget.MouseAxis)?.scale ?: 1f)
                return i or (if (perDeg < 0f) 0x80 else 0)
            }
            return code(MouseMotion.MOVE_X, MotionAxis.ROLL) or (code(MouseMotion.MOVE_Y, MotionAxis.PITCH) shl 8)
        }

        /**
         * The gyro axis that turns the camera sideways ([cameraMapOf]'s mouse X), and its
         * sensitivity in [gyro] (counts per degree, its size): what RWS speaks of, so what an
         * all-axes acceleration graph labels with (a slider on that axis or on all of them shows).
         */
        fun sideSensOf(routes: List<Mapping>, gyro: GyroSettings): Float {
            val a = when (cameraMapOf(routes, gyro) and 0x7F) {
                1 -> MotionAxis.YAW
                2 -> MotionAxis.PITCH
                3 -> MotionAxis.ROLL
                else -> return gyro.sensitivity
            }
            return kotlin.math.abs(gyro.sensitivityOf(a))
        }

        /** How fast the world pose's heading eases back to facing the player. */
        const val HEADING_EASE_S = 0.5f

        /** Slower than this (deg/s, all axes) counts as the phone being still. */
        const val STILL_DPS = 5f

        /** Eased this close (radians), it is straight. */
        private const val STRAIGHT_RAD = 0.2f * (Math.PI / 180).toFloat()

        /** A trackball axis turned more than this in one step lights up ([trackballActive]), for this long. */
        private const val ACTIVE_RAD = 0.002f
        private const val ACTIVE_NS = 150_000_000L

        private const val DEG_TO_RAD = (Math.PI / 180).toFloat()
    }
}

/**
 * The latest [SIZE] poses (quaternions) with their times, written by one thread (the gyro's) and
 * read by another (the displays'): the writer fills a slot, then moves [count] on; the reader takes
 * the slots after the count it last saw. No lock, nothing made per sample.
 */
class PoseHistory {
    private val q = FloatArray(SIZE * 4)
    private val t = LongArray(SIZE)

    /** Poses written so far (the newest is slot (count − 1) % SIZE). */
    @Volatile var count = 0L
        private set

    fun add(pq: FloatArray, nowNs: Long) {
        val c = count
        val i = (c % SIZE).toInt()
        pq.copyInto(q, i * 4, 0, 4)
        t[i] = nowNs
        count = c + 1
    }

    /**
     * Calls [each] with every pose written after the first [seen] (at most the newest [SIZE] − 8,
     * so the writer never fills a slot being read) and its time (ns), oldest first; returns the
     * count to pass next time.
     */
    inline fun since(seen: Long, out: FloatArray, each: (FloatArray, Long) -> Unit): Long {
        val c = count
        var from = if (seen < c - (SIZE - 8)) c - (SIZE - 8) else seen
        if (from < 0) from = 0
        while (from < c) {
            val i = (from % SIZE).toInt()
            copy(i, out)
            each(out, time(i))
            from++
        }
        return c
    }

    fun copy(slot: Int, out: FloatArray) { q.copyInto(out, 0, slot * 4, slot * 4 + 4) }
    fun time(slot: Int): Long = t[slot]

    companion object {
        /** About 135 ms of samples at the phone's ~950 Hz: plenty for the slowest frame. */
        const val SIZE = 128
    }
}
