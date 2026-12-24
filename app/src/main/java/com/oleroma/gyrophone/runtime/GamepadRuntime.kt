package com.oleroma.gyrophone.runtime

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import com.oleroma.gyrophone.core.engine.CountStream
import com.oleroma.gyrophone.core.engine.GyroCalibration
import com.oleroma.gyrophone.core.engine.RestDrift
import com.oleroma.gyrophone.core.engine.GravityPose
import com.oleroma.gyrophone.core.engine.RestDetector
import com.oleroma.gyrophone.core.engine.GyroMouse
import com.oleroma.gyrophone.core.engine.GyroDisplayFeed
import com.oleroma.gyrophone.core.model.GyroCurve
import com.oleroma.gyrophone.core.model.MotionAxis
import com.oleroma.gyrophone.core.engine.GyroPose
import com.oleroma.gyrophone.core.engine.GyroSway
import com.oleroma.gyrophone.core.engine.MappingEngine
import com.oleroma.gyrophone.core.engine.RatchetTiming
import com.oleroma.gyrophone.core.engine.PadGyro
import com.oleroma.gyrophone.core.engine.TiltShake
import com.oleroma.gyrophone.core.engine.Touchpad
import com.oleroma.gyrophone.core.hid.HidDescriptor
import com.oleroma.gyrophone.core.model.GamepadAxis
import com.oleroma.gyrophone.core.model.BuiltinProfiles
import com.oleroma.gyrophone.core.model.ButtonActivators
import com.oleroma.gyrophone.core.model.DevicePresets
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.KnownController
import com.oleroma.gyrophone.core.model.MappingProfile
import com.oleroma.gyrophone.core.model.MappingProfiles
import com.oleroma.gyrophone.core.model.LibraryButton
import com.oleroma.gyrophone.core.model.ButtonLibrary
import com.oleroma.gyrophone.core.model.MappingPresets
import com.oleroma.gyrophone.core.model.ProfileExport
import com.oleroma.gyrophone.core.model.MappingPreset
import com.oleroma.gyrophone.core.model.WorkspaceDefaults
import com.oleroma.gyrophone.core.model.SliderOverrides
import com.oleroma.gyrophone.core.model.YawAxis
import com.oleroma.gyrophone.core.model.WorkspaceMappings
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TriggerReset
import com.oleroma.gyrophone.core.model.GyroMode
import com.oleroma.gyrophone.core.engine.GyroMath
import com.oleroma.gyrophone.core.model.GyroSettings
import com.oleroma.gyrophone.core.model.GyroSpace
import com.oleroma.gyrophone.core.model.HapticFeel
import com.oleroma.gyrophone.core.model.GlobalControls
import com.oleroma.gyrophone.core.model.NavCorners
import com.oleroma.gyrophone.core.model.Orientation
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.Profile
import com.oleroma.gyrophone.core.model.WorkspaceSet
import com.oleroma.gyrophone.core.model.Workspace
import com.oleroma.gyrophone.ui.PREF_CUSTOM
import com.oleroma.gyrophone.ui.PREF_ORDER
import com.oleroma.gyrophone.ui.TouchVisuals
import com.oleroma.gyrophone.ui.kindKey
import com.oleroma.gyrophone.data.ProfileStore
import com.oleroma.gyrophone.data.SettingsBackups
import com.oleroma.gyrophone.core.net.ByeReason
import com.oleroma.gyrophone.core.net.PcGyroFeed
import com.oleroma.gyrophone.core.net.Rumble
import com.oleroma.gyrophone.core.net.Wire
import com.oleroma.gyrophone.core.sensor.GyroRateWindow
import com.oleroma.gyrophone.hid.HidDeviceManager
import com.oleroma.gyrophone.hid.ReportPump
import com.oleroma.gyrophone.link.BluetoothLink
import com.oleroma.gyrophone.link.LinkState
import com.oleroma.gyrophone.link.LinkStats
import com.oleroma.gyrophone.link.OutputLink
import com.oleroma.gyrophone.link.TransportKind
import com.oleroma.gyrophone.sensor.AccelSource
import com.oleroma.gyrophone.sensor.DirectChannelGyroSource
import com.oleroma.gyrophone.sensor.GyroSource
import com.oleroma.gyrophone.wifi.WifiLink
import com.oleroma.gyrophone.wifi.WifiPump
import kotlinx.coroutines.CoroutineScope
import com.oleroma.gyrophone.core.model.MappingSet
import com.oleroma.gyrophone.core.model.layered
import com.oleroma.gyrophone.core.net.OverlayKeys
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sqrt

/** A game controller attached to the phone (e.g. a clip-on controller). */
data class AttachedController(
    val deviceId: Int,
    val name: String,
    val vendorId: Int,
    val productId: Int,
    val known: KnownController?,
    /** Android keycodes the device reports having (empty = unknown). */
    val keys: Set<Int> = emptySet(),
    /** Android motion axes the device reports (empty = unknown). */
    val axes: Set<Int> = emptySet(),
)

/**
 * Process-wide wiring: profiles -> mapping engine -> the active output link (Bluetooth HID via
 * the report pump, or Wi-Fi to the PC companion), plus the gyro. Started and stopped by
 * GamepadService; the UI reads its state flows.
 */
class GamepadRuntime(context: Context) {
    // Acceleration graphs on screen ([watchAccel]); first, as the gyro's start check reads it.
    private val accelWatchers = java.util.concurrent.atomic.AtomicInteger()
    private val appContext = context.applicationContext

    init {
        // Before any input loop starts: they ask for performance hints for their threads.
        WorkHint.install(appContext)
    }

    val store = ProfileStore(appContext)
    val hid = HidDeviceManager(appContext)

    /** The mapping profiles of a set saved before workspaces owned their mappings; only read by [loadOwnMappings]. */
    private var legacyProfiles: List<MappingProfile> = emptyList()

    /**
     * All workspaces live in one profile ([WorkspaceSet]), each with its own mappings, stored as
     * [WorkspaceMappings.store] keeps them. See [loadWorkspaceSet] and [loadOwnMappings].
     */
    private var stored: Profile = run {
        // Only the one-time trigger reset needs to know; every later start skips reading every profile.
        val existing = !store.triggerReset && store.userProfiles().isNotEmpty()
        moveCardOrders(resetForTriggers(loadOwnMappings(loadWorkspaceSet()), existing))
    }

    /** The last stored set resolved and what it resolved to: the next resolve reuses each workspace it didn't change ([resolveStored]). */
    @Volatile private var lastResolve: Pair<Profile, Profile>? = null

    /** [set] resolved ([WorkspaceMappings.resolve]), working out again only the workspaces changed since the last time. */
    private fun resolveStored(set: Profile): Profile {
        val last = lastResolve
        val r = WorkspaceMappings.resolve(set, last?.first, last?.second)
        lastResolve = set to r
        return r
    }

    private val _activeProfile = MutableStateFlow(resolveStored(stored))

    /** The workspace set as the engine and editors see it ([WorkspaceMappings.resolve]). */
    val activeProfile: StateFlow<Profile> = _activeProfile

    private val _buttonLibrary = MutableStateFlow(store.buttonLibrary())

    /** Buttons saved to reuse in any workspace, with their look and mappings. */
    val buttonLibrary: StateFlow<List<LibraryButton>> = _buttonLibrary

    private val _workspaceIndex = MutableStateFlow(rememberedWorkspace(_activeProfile.value))

    /** Index of the active workspace in [activeProfile] (always in range). */
    val workspaceIndex: StateFlow<Int> = _workspaceIndex

    val engine = MappingEngine(_activeProfile.value).also { it.workspaceIndex = _workspaceIndex.value }
    private val pump = ReportPump(engine, hid)
    private val gyroMouse = GyroMouse(_activeProfile.value.workspace(_workspaceIndex.value).gyro)
    private val prefs = appContext.getSharedPreferences("gyrophone", Context.MODE_PRIVATE)

    /** The Stats page: what it collects for the workspace in use. */
    val stats = AimStats(appContext, engine) {
        val p = _activeProfile.value
        p.workspaces.getOrNull(_workspaceIndex.value)?.id
    }

    private val _reportRateHz = MutableStateFlow(
        prefs.getInt(KEY_RATE, ReportPump.DEFAULT_RATE_HZ).takeIf { it in ReportPump.RATES_HZ }
            ?: ReportPump.DEFAULT_RATE_HZ,
    )
    val reportRateHz: StateFlow<Int> = _reportRateHz

    val bluetooth = BluetoothLink(appContext, hid, pump)
    val wifi = WifiLink(appContext, engine)

    /** The controller's sticks for a stick's settings picture, only while one is open. */
    val stickWatch = StickWatch()

    /** This is the app's first install (not an update of one from before): what a new user gets differs. */
    private val freshInstall: Boolean = runCatching {
        appContext.packageManager.getPackageInfo(appContext.packageName, 0).let { it.firstInstallTime == it.lastUpdateTime }
    }.getOrDefault(false)

    private val _transport = MutableStateFlow(
        prefs.getString(KEY_TRANSPORT, null)?.let { name -> TransportKind.entries.firstOrNull { it.name == name } }
            ?: run {
                // A new install starts on Wi-Fi (the companion: a few ms); Bluetooth HID's 30-90 Hz is too slow to aim with.
                // An install from before keeps Bluetooth, which it had without choosing, so its link doesn't change under it.
                val k = if (freshInstall) TransportKind.WIFI else TransportKind.BLUETOOTH
                prefs.edit().putString(KEY_TRANSPORT, k.name).apply()
                k
            },
    )

    private val _firstStart = MutableStateFlow(freshInstall && !prefs.getBoolean(KEY_FIRST_START_DONE, false))

    /** The first-start card shows on the pad: a new install, until the person closes it. */
    val firstStart: StateFlow<Boolean> = _firstStart

    /** The first-start card was closed: it never shows again. */
    fun firstStartDone() {
        _firstStart.value = false
        prefs.edit().putBoolean(KEY_FIRST_START_DONE, true).apply()
    }

    /** Which link carries input to the PC. Only one link runs at a time. */
    val transport: StateFlow<TransportKind> = _transport

    private val _wifiRateHz = MutableStateFlow(
        prefs.getInt(KEY_WIFI_RATE, Wire.DEFAULT_RATE_HZ).takeIf { it in Wire.RATES_HZ } ?: Wire.DEFAULT_RATE_HZ,
    )
    val wifiRateHz: StateFlow<Int> = _wifiRateHz

    private val _gyroPollHz = MutableStateFlow(
        prefs.getInt(KEY_GYRO_POLL, DirectChannelGyroSource.DEFAULT_POLL_HZ)
            .takeIf { it in DirectChannelGyroSource.POLL_RATES_HZ } ?: DirectChannelGyroSource.DEFAULT_POLL_HZ,
    )

    /** How often the gyro direct channel is checked for new samples. */
    val gyroPollHz: StateFlow<Int> = _gyroPollHz

    private val _pcControllerGyro = MutableStateFlow(prefs.getBoolean(KEY_PC_CONTROLLER_GYRO, false))
        .also { wifi.pcGyro.enabled = it.value }

    /** "Use PC controller for gyro ratchet": a controller plugged into the PC ratchets and toggles the gyro ([com.oleroma.gyrophone.core.net.PcGyroFeed]). */
    val pcControllerGyro: StateFlow<Boolean> = _pcControllerGyro

    // The first start with these: the open workspace's own values (the workspace and layer ones are no longer used).
    private val _gyroTightening = MutableStateFlow(
        globalGyroFilter(KEY_GYRO_TIGHTENING) { it.tighteningThreshold },
    ).also { gyroMouse.tightening = it.value }

    /** The app's gyro jitter cutoff (deg/s, 0 = off): below it slow turns move less. Every workspace, and the PC in PC gyro mode. */
    val gyroTightening: StateFlow<Float> = _gyroTightening

    private val _gyroSmoothing = MutableStateFlow(
        globalGyroFilter(KEY_GYRO_SMOOTHING) { it.smoothingThreshold },
    ).also { gyroMouse.smoothing = it.value }

    /** The app's gyro smoothing (deg/s, 0 = off): below it motion is averaged over a short window. */
    val gyroSmoothing: StateFlow<Float> = _gyroSmoothing

    /** The stored value of [key], or the first time the open workspace's [of], stored from then on. */
    private fun globalGyroFilter(key: String, of: (GyroSettings) -> Float): Float {
        if (prefs.contains(key)) return prefs.getFloat(key, 0f).takeIf { it.isFinite() && it >= 0f } ?: 0f
        val v = of(_activeProfile.value.workspace(_workspaceIndex.value).gyro).takeIf { it.isFinite() && it >= 0f } ?: 0f
        prefs.edit().putFloat(key, v).apply()
        return v
    }

    /** Sets [gyroTightening] (deg/s; below 0.05 is off). */
    fun setGyroTightening(degPerSec: Float) {
        val v = if (degPerSec < 0.05f || !degPerSec.isFinite()) 0f else degPerSec
        prefs.edit().putFloat(KEY_GYRO_TIGHTENING, v).apply()
        _gyroTightening.value = v
        gyroMouse.tightening = v
    }

    /** Sets [gyroSmoothing] (deg/s; below 0.05 is off). */
    fun setGyroSmoothing(degPerSec: Float) {
        val v = if (degPerSec < 0.05f || !degPerSec.isFinite()) 0f else degPerSec
        prefs.edit().putFloat(KEY_GYRO_SMOOTHING, v).apply()
        _gyroSmoothing.value = v
        gyroMouse.smoothing = v
    }

    private val _sensCapRws = MutableStateFlow(prefs.getFloat(KEY_SENS_CAP_RWS, DEFAULT_SENS_CAP_RWS))

    /** "Slider cap" with the game known: the top of every gyro sensitivity slider shown in RWS. Typing may go above it. */
    val sensCapRws: StateFlow<Float> = _sensCapRws

    private val _sensCapCounts = MutableStateFlow(prefs.getFloat(KEY_SENS_CAP_COUNTS, DEFAULT_SENS_CAP_COUNTS))

    /** "Slider cap" without a game: the top of every gyro sensitivity slider in counts per degree. */
    val sensCapCounts: StateFlow<Float> = _sensCapCounts

    fun setSensCapRws(v: Float) {
        val c = v.coerceIn(MIN_SENS_CAP_RWS, MAX_SENS_CAP_RWS)
        prefs.edit().putFloat(KEY_SENS_CAP_RWS, c).apply()
        _sensCapRws.value = c
    }

    fun setSensCapCounts(v: Float) {
        val c = v.coerceIn(MIN_SENS_CAP_COUNTS, MAX_SENS_CAP_COUNTS)
        prefs.edit().putFloat(KEY_SENS_CAP_COUNTS, c).apply()
        _sensCapCounts.value = c
    }

    private val _gyroPollUsed = MutableStateFlow(true)

    /** False while the gyro runs on the listener, where [gyroPollHz] has no effect. Kept while paused. */
    val gyroPollUsed: StateFlow<Boolean> = _gyroPollUsed

    private val _screenOrientation = MutableStateFlow(
        prefs.getString(KEY_ORIENTATION, null)
            ?.let { name -> ScreenOrientation.entries.firstOrNull { it.name == name } }
            ?: ScreenOrientation.AUTO,
    )

    /** How the activity may rotate; MainActivity applies it. */
    val screenOrientation: StateFlow<ScreenOrientation> = _screenOrientation

    private val _padOnlyInput = MutableStateFlow(prefs.getBoolean(KEY_PAD_ONLY_INPUT, true))

    /** When on (the default), controller, keyboard and gyro input reach the PC only while the pad is on screen. */
    val padOnlyInput: StateFlow<Boolean> = _padOnlyInput

    private val _padOnlyHardware = MutableStateFlow(prefs.getBoolean(KEY_PAD_ONLY_HARDWARE, false))

    /**
     * Whether [padOnlyInput] holds back hardware devices too (controllers, keyboards and the volume
     * buttons). Off (the default): they reach the PC with the pad closed as well, while the app is in front.
     */
    val padOnlyHardware: StateFlow<Boolean> = _padOnlyHardware

    private val _idleStopMinutes = MutableStateFlow(prefs.getInt(KEY_IDLE_STOP_MINUTES, DEFAULT_IDLE_STOP_MINUTES))

    /**
     * Minutes the app may stay off screen before GamepadService stops the link and itself; 0 = never.
     * Opening the app again starts it.
     */
    val idleStopMinutes: StateFlow<Int> = _idleStopMinutes

    private val _onScreen = MutableStateFlow(false)

    /** The activity is resumed ([setForeground]); GamepadService times its idle stop from this. */
    val onScreen: StateFlow<Boolean> = _onScreen

    private val _startFullscreen = MutableStateFlow(prefs.getBoolean(KEY_START_FULLSCREEN, false))

    /** Open the pad in fullscreen when the app starts. */
    val startFullscreen: StateFlow<Boolean> = _startFullscreen

    private val _doubleBackPanel = MutableStateFlow(prefs.getBoolean(KEY_DOUBLE_BACK_PANEL, false))

    /** Mistouch guard: in fullscreen a lone Back does nothing; two within [doubleBackMs] bring the top row back. */
    val doubleBackPanel: StateFlow<Boolean> = _doubleBackPanel

    private val _doubleBackMs = MutableStateFlow(prefs.getInt(KEY_DOUBLE_BACK_MS, DEFAULT_DOUBLE_BACK_MS))

    /** Most time between the two Backs of [doubleBackPanel]. */
    val doubleBackMs: StateFlow<Int> = _doubleBackMs

    private val _keepScreenOn = MutableStateFlow(prefs.getBoolean(KEY_KEEP_SCREEN_ON, true))

    /** When on (the default), the screen stays on, so the phone doesn't lock, while the pad is shown. */
    val keepScreenOn: StateFlow<Boolean> = _keepScreenOn

    private val _blackScreenIdle = MutableStateFlow(prefs.getBoolean(KEY_BLACK_SCREEN_IDLE, false))

    /** In play, the pad goes black (touch buttons off) after [blackScreenSeconds] without a touch; a tap brings it back. */
    val blackScreenIdle: StateFlow<Boolean> = _blackScreenIdle

    private val _blackScreenSeconds = MutableStateFlow(prefs.getInt(KEY_BLACK_SCREEN_SECONDS, DEFAULT_BLACK_SCREEN_SECONDS))

    /** How long the pad waits without a touch before going black ([blackScreenIdle]). */
    val blackScreenSeconds: StateFlow<Int> = _blackScreenSeconds

    private val _blackScreenRequests = MutableStateFlow(0)

    /** Goes up each time a Black screen mapping fires ([OutputTarget.BlackScreen]): the pad goes black at once. */
    val blackScreenRequests: StateFlow<Int> = _blackScreenRequests

    private val _fullscreenRequests = MutableStateFlow(0)

    /** Goes up each time a Fullscreen mapping fires ([OutputTarget.Fullscreen]): the pad goes fullscreen, or back. */
    val fullscreenRequests: StateFlow<Int> = _fullscreenRequests

    private val _cornerAutoHide = MutableStateFlow(prefs.getBoolean(KEY_CORNER_AUTO_HIDE, false))

    /** The ← / → corners fade out after a few seconds in play; four quick taps show them again. */
    val cornerAutoHide: StateFlow<Boolean> = _cornerAutoHide

    private val _editLayoutLocked = MutableStateFlow(prefs.getBoolean(KEY_EDIT_LAYOUT_LOCKED, false))

    /** Edit mode's lock: drags and pinches on the pad don't move or resize controls. */
    val editLayoutLocked: StateFlow<Boolean> = _editLayoutLocked

    private val _touchVisuals = MutableStateFlow(
        prefs.getString(KEY_TOUCH_VISUALS, null)
            ?.let { runCatching { visualsJson.decodeFromString(TouchVisuals.serializer(), it) }.getOrNull() }
            ?: TouchVisuals(),
    )

    /** How the pad shows touches, trails and live mappings. */
    val touchVisuals: StateFlow<TouchVisuals> = _touchVisuals

    fun setTouchVisuals(v: TouchVisuals) {
        prefs.edit().putString(KEY_TOUCH_VISUALS, visualsJson.encodeToString(TouchVisuals.serializer(), v)).apply()
        val old = vis
        if (v.gyroNeedsGravity && !old.gyroNeedsGravity) worldPose.reset()
        if (v.gyroEdge && !old.gyroEdge) gyroSway.reset()
        vis = v
        _touchVisuals.value = v
        restDetector.settings = v.restFade
        // updateGyro starts and stops the accelerometer under this lock too.
        synchronized(this) { updateMotion() }
    }

    /** The parallax edge's settings ([TouchVisuals]): its data is fed by gyro samples only while it is on. */
    @Volatile private var vis = _touchVisuals.value

    /** The pose against the world ([GyroPose.fuse]) for the parallax edge in tilt mode. */
    val worldPose = GyroPose()

    /** The parallax edge's swing. */
    val gyroSway = GyroSway()

    /** The data of the gyro displays on the pad now ([setGyroDisplays]). */
    @Volatile private var gyroFeeds: Array<GyroDisplayFeed> = emptyArray()

    /**
     * The pad's black screen or the latency markers cover the gyro displays and the parallax edge
     * ([setVisualsCovered]): they are neither fed nor drawn, and the sensors only they need stop.
     */
    @Volatile private var visualsCovered = false

    /** The black screen or the latency markers cover the pad ([setVisualsCovered]); main thread. */
    private var padCovered = false

    /**
     * The black screen or the latency markers [covered] the pad (main thread). Uncovered, the
     * displays held to gravity settle onto it again at once ([GyroDisplayFeed.resume]).
     */
    fun setVisualsCovered(covered: Boolean) {
        padCovered = covered
        updateVisualsCovered()
    }

    /**
     * The displays and the edge are unseen while the pad is covered or the app is not in front
     * (the screen off, another app): they are not fed then, as when covered (main thread).
     */
    private fun updateVisualsCovered() {
        val covered = padCovered || !foreground
        if (covered == visualsCovered) return
        visualsCovered = covered
        if (!covered) {
            for (f in gyroFeeds) f.resume()
            worldPose.resettle()
        }
        synchronized(this) { updateMotion() }
    }

    /** Gyro display [id]'s data, or null when it is not on the pad. */
    fun gyroFeed(id: String): GyroDisplayFeed? = gyroFeeds.firstOrNull { it.id == id }

    /**
     * The gyro displays ([TouchKind.DISPLAY] controls) on the pad now, or none when it is not shown:
     * only theirs is gathered. One that stays keeps its data.
     */
    fun setGyroDisplays(controls: List<TouchControl>) {
        val old = gyroFeeds
        val sensors = needsGravity to needsCompass
        val next = controls.mapNotNull { c ->
            val d = c.display ?: return@mapNotNull null
            old.firstOrNull { it.id == c.id && it.display.kind == d.kind }?.also { it.display = d }
                ?: GyroDisplayFeed(c.id, d)
        }
        val same = next.size == old.size && next.indices.all { next[it] === old[it] }
        if (!same) gyroFeeds = next.toTypedArray()
        // A changed setting may need the accelerometer or the magnetometer (or no longer).
        if (!same || sensors != (needsGravity to needsCompass)) synchronized(this) { updateMotion() }
    }

    /**
     * Gravity now, for a gyro display's Level (the sensors may be off, as in edit mode): a few
     * accelerometer readings averaged, as "up" in the phone's frame (right, up, toward the player,
     * turned by the workspace's yaw axis; with [screen], the screen's own), given to [onUp] on the
     * main thread; null when there is none within a second.
     */
    fun readUp(screen: Boolean = false, onUp: (FloatArray?) -> Unit) {
        val source = appContext.getSystemService(SensorManager::class.java)?.let { AccelSource(it) }
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val sum = FloatArray(3)
        var n = 0
        fun finish(up: FloatArray?) {
            source?.stop()
            onUp(up)
        }
        val started = source?.start { x, y, z, _ ->
            if (done.get()) return@start
            syncYawAxis()
            val m = if (screen) gyroMouse.screenMotion(x, y, z) else gyroMouse.motion(x, y, z)
            sum[0] += m.pitch; sum[1] += -m.yaw; sum[2] += -m.roll
            // About 0.16 s of readings at the accelerometer's 200 Hz.
            if (++n >= 32 && done.compareAndSet(false, true)) {
                val up = sum.copyOf()
                main.post { finish(up) }
            }
        } ?: false
        if (!started) {
            onUp(null)
            return
        }
        main.postDelayed({ if (done.compareAndSet(false, true)) finish(null) }, 1000)
    }

    /**
     * Set orientation (main thread; its mapping or the Yaw axis setting's button): the way the phone
     * is held now becomes the workspace's base orientation ([YawAxis], saved as its own): the screen
     * axis, either way up, pointing most nearly up, or with [granular] the exact tilt back
     * ([YawAxis.CUSTOM], side tilt left out). Every 3D gyro display on the pad starts again from it,
     * level and facing ahead (its saved grip cleared), and every PC overlay shown levels. Nothing
     * held is let go.
     */
    fun setOrientation(granular: Boolean) = withScreenUp { up -> applyOrientation(up, granular) }

    /**
     * Set orientation for edit mode's draft (main thread): [edit] gets the change to make to the draft and
     * its workspace, saved or discarded with the rest of it. The workspace in play stays as it is till then.
     */
    fun orientDraft(edit: ((Profile, Int) -> Profile) -> Unit) = withScreenUp { up ->
        val axis = YawAxis.nearest(up)
        edit { p, index ->
            val g = p.workspace(index).gyro
            Orientation.set(p, index, axis, g.gripPitch, levelUp(up, g.gyroSpace, axis, g.gripPitch))
        }
    }

    /** The world's up in the screen's frame now (right, up, toward the player), given to [use] on the main thread. */
    private fun withScreenUp(use: (FloatArray) -> Unit) {
        val fresh = screenUpNs != 0L && System.nanoTime() - screenUpNs < UP_FRESH_NS
        if (fresh) use(screenUp.copyOf())
        else readUp(screen = true) { up -> if (up != null) use(up) }
    }

    /** A display's level for "Fade when phone rests": [up] in the frame it is fed in. */
    private fun levelUp(up: FloatArray, space: GyroSpace, axis: YawAxis, pitch: Float): List<Float> =
        (if (space == GyroSpace.LOCAL) gyroMouse.upInFrame(up, axis, pitch) else up).toList()

    /** [setOrientation] with [up], the world's up in the screen's frame (right, up, toward the player). */
    private fun applyOrientation(up: FloatArray, granular: Boolean) {
        // Lying flat, sideways tilt (a steering wheel) takes the way the phone points now as straight.
        tiltShake.straighten()
        val axis = if (granular) YawAxis.CUSTOM else YawAxis.nearest(up)
        val before = _activeProfile.value
        val index = _workspaceIndex.value
        val g0 = before.workspace(index).gyro
        val pitch = if (granular) YawAxis.pitchOf(up) else g0.gripPitch
        val levelUp = levelUp(up, gyroSpace(), axis, pitch)
        gyroMouse.yawAxis = axis
        gyroMouse.gripPitch = pitch
        // The PC overlays: the frame they now get, with its up, then the press that starts them over.
        val overlay = wifi.overlay
        val n = sqrt(levelUp[0] * levelUp[0] + levelUp[1] * levelUp[1] + levelUp[2] * levelUp[2])
        if (n > 0f) overlay.up(levelUp[0], levelUp[1], levelUp[2], n)
        overlay.levelDisplays()
        for (f in gyroFeeds) {
            val d = f.display
            if (!d.kind.pose) continue
            f.display = d.copy(rest = null, levelUp = levelUp)
            f.startOver()
        }
        val changed = Orientation.set(before, index, axis, pitch, levelUp)
        if (changed == before) return
        // Saved like editActiveProfile, but the engine keeps its profile: neither is a mapping.
        val set = WorkspaceMappings.store(WorkspaceMappings.settle(before, changed))
        if (set != stored) {
            stored = set
            store.saveLater(set)
        }
        _activeProfile.value = resolveStored(stored)
    }

    /** The world's up in the screen's own frame (right, up, toward the player), from the last accelerometer sample, and when. */
    private val screenUp = FloatArray(3)
    @Volatile private var screenUpNs = 0L

    /** A Clear displays mapping fired (main thread): every laser pointer on the pad and the PC loses its paint and trail. */
    private fun clearDisplays() {
        wifi.overlay.clearDisplays()
        // Done by the displays' thread, which feeds the traces, before its next frame.
        for (f in gyroFeeds) f.laser?.requestClear()
    }

    /** Clears laser pointer [id]'s paint and trail (its settings' Clear button; main thread). */
    fun clearLaser(id: String) {
        gyroFeed(id)?.laser?.requestClear()
    }

    /**
     * "Fade when phone rests" for the gyro displays ([TouchVisuals.restFade]): fed by the gyro and
     * accelerometer while a display is on the pad, and by every touch, key and stick (MainActivity).
     */
    val restDetector = RestDetector()

    /** The phone's turning speed now (deg/s) as "Fade when phone rests" measures it, or null while it isn't measured. */
    fun restStillnessDps(): Float? = restDetector.liveDps(System.nanoTime())

    /** Some gyro display holds its pose to gravity, or may fade when the phone rests (and so needs the accelerometer). */
    private val needsGravity: Boolean get() = wifi.overlay.wanted ||
        (!visualsCovered && (vis.gyroNeedsGravity || gyroFeeds.any { it.display.needsGravity } || (vis.restFade.on && gyroFeeds.isNotEmpty()))) ||
        cardsSpaced()

    // [cardsSpaced]'s answer and the workspace it is for (made again only when that changes).
    @Volatile private var spacedFor: Pair<Workspace, Boolean>? = null

    /**
     * Some gyro card of the workspace may be measured against gravity ([Workspace.gyroSpaced]):
     * the pose follows gravity all along, so a layer or held button switching it on finds it ready.
     */
    private fun cardsSpaced(): Boolean {
        val w = _activeProfile.value.workspace(_workspaceIndex.value)
        spacedFor?.let { (f, v) -> if (f === w) return v }
        return w.gyroSpaced.also { spacedFor = w to it }
    }

    /** The phone's pose against gravity, for the World and Player gyro spaces ([GyroSpace]). */
    private val gravityPose = GravityPose()

    /** [gravityPose] followed the gyro last sample (World or Player space). Gyro thread only. */
    private var gravityPoseUsed = false

    /** The phone's frame follows the workspace's yaw axis ([YawAxis]), checked on every sensor sample. */
    private fun syncYawAxis(g: GyroSettings = workspaceGyro()) {
        gyroMouse.yawAxis = g.yawAxis
        gyroMouse.gripPitch = g.gripPitch
    }

    /** The workspace's own gyro settings (not a layer's): its yaw axis, gyro space and PC pad axes. */
    private fun workspaceGyro(): GyroSettings = _activeProfile.value.workspace(_workspaceIndex.value).gyro

    /**
     * A sample for the gyro displays and the parallax edge: in Local space turned by the base
     * orientation as the gyro mouse is ([GyroMouse.motion]); in World and Player space about the
     * screen's own axes, so they show the phone's real pose against gravity whatever the base orientation.
     */
    private fun displayMotion(x: Float, y: Float, z: Float, space: GyroSpace = gyroSpace()): GyroMouse.Motion =
        if (space == GyroSpace.LOCAL) gyroMouse.motion(x, y, z) else gyroMouse.screenMotion(x, y, z)

    /** The gyro space ([GyroSpace]) yaw, pitch and roll are measured in now: the workspace's. */
    private fun gyroSpace(): GyroSpace = workspaceGyro().gyroSpace

    // The PC DualShock 4's gyro (gyro thread) and accelerometer (accelerometer thread) after the workspace's pad axes.
    private val padGyro = FloatArray(3)
    private val padAccel = FloatArray(3)

    /** The world's up for [GyroMouse.route], in the workspace's base orientation (gyro thread). */
    private val upNow = FloatArray(3)

    /** Some gyro display holds its heading to north (and so needs the magnetometer). */
    private val needsCompass: Boolean get() = (!visualsCovered && gyroFeeds.any { it.display.needsCompass }) || wifi.overlay.compassWanted ||
        (engine.motionMapped && tiltCompassOn())

    /** Sideways tilt may use the compass lying flat: the workspace or one of its layers turns it on. */
    private fun tiltCompassOn(): Boolean {
        val ws = _activeProfile.value.workspace(_workspaceIndex.value)
        return ws.gyro.tiltCompass || ws.sets.any { it.settings?.gyro?.tiltCompass == true }
    }

    /** The gyro axes moving the mouse now ([MappingEngine.gyroAxes]), for the ratchet ring and the edge's tint. */
    @Volatile var gyroLiveAxes = 0
        private set

    /** Ratchets held at the last gyro sample: a new one is a ratchet press. */
    private var poseRatchets = 0

    private val _capsuleOrder = MutableStateFlow(prefs.getString(KEY_CAPSULE_ORDER, "") ?: "")

    /** Order of the pad's top capsules: 'W' per workspace slot, 'S' Settings, 'C' Connection (see ui.capsules). */
    val capsuleOrder: StateFlow<String> = _capsuleOrder

    /** The pad is shown in play mode (not the menu, the editor or the Connect tab); set by PadScreen. */
    private var padShown = false

    /** The activity is resumed; set by MainActivity. */
    private var foreground = false

    /**
     * Whether controller, keyboard and gyro input go to the engine. False while [padOnlyInput] is on
     * and the pad is not on screen; the link stays up and sends nothing held.
     */
    @Volatile
    var inputAllowed = !_padOnlyInput.value
        private set

    /** Whether hardware devices' input goes to the engine: as [inputAllowed], or always while [padOnlyHardware] is off. */
    @Volatile
    var hardwareAllowed = !_padOnlyInput.value || !_padOnlyHardware.value
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _linkState = MutableStateFlow<LinkState>(LinkState.Off)

    /** State of the active link. */
    val linkState: StateFlow<LinkState> = _linkState

    /** Diagnostics: the Performance switch, the event ring, saves ([PhoneDebug]). */
    val debug = PhoneDebug(appContext, this, scope)

    /** Plays the engine's haptic mappings while a PC is connected. */
    private val haptics = PhoneHaptics(appContext) { _linkState.value is LinkState.Connected }.also { h ->
        h.log = { line -> debug.trace?.queue(com.oleroma.gyrophone.core.debug.DebugTrace.Kind.OUT) { line } }
    }

    /**
     * Ratchet timing, part of Diagnostics: each ratchet press during a swing is measured against the swing's
     * turn-around ([RatchetTiming]); on only while Diagnostics is ([PhoneDebug]), each result a line in its log.
     */
    val ratchetTiming = RatchetTiming().also { rt ->
        // On the gyro thread: only queued; the diagnostics thread makes the line.
        rt.onResult = { r ->
            debug.trace?.queue(com.oleroma.gyrophone.core.debug.DebugTrace.Kind.NOTE) {
                fun f(v: Float?) = v?.let { "%.1f".format(java.util.Locale.ROOT, it) } ?: "-"
                "ratchet: swing ${r.swing} · you ${f(r.playerMs)} ms · app ${f(r.appMs)} ms · back ${r.backCounts ?: "-"} counts, ${f(r.backDeg)}°"
            }
        }
    }

    /**
     * Settings › "Read USB controllers directly" (on by default): a game pad on the phone's USB port
     * is read by GP itself on its own thread, not through Android's input ([UsbPads]).
     */
    private val _usbDirectOn = MutableStateFlow(prefs.getBoolean(KEY_USB_DIRECT, true))
    val usbDirectOn: StateFlow<Boolean> = _usbDirectOn

    fun setUsbDirect(on: Boolean) {
        prefs.edit().putBoolean(KEY_USB_DIRECT, on).apply()
        _usbDirectOn.value = on
        usbPads.update()
    }

    private val usbPadsLazy = lazy { com.oleroma.gyrophone.input.UsbPads(appContext, this) }

    /** USB game pads GP reads itself ([usbDirectOn]). */
    val usbPads by usbPadsLazy

    private val _gameRumble = MutableStateFlow(prefs.getBoolean(KEY_GAME_RUMBLE, true))

    /** When on (the default), the game's rumble on the PC's virtual controller vibrates the phone. */
    val gameRumble: StateFlow<Boolean> = _gameRumble

    fun setGameRumble(on: Boolean) {
        prefs.edit().putBoolean(KEY_GAME_RUMBLE, on).apply()
        _gameRumble.value = on
        if (!on) haptics.rumble(0, 0)
    }

    init {
        wifi.onRumble = { p ->
            when {
                p.pattern == Rumble.Pattern.BUZZ -> haptics.buzz()
                p.pattern == Rumble.Pattern.MOTORS && _gameRumble.value -> haptics.rumble(p.large, p.small)
            }
        }
    }

    /** For the debug tools' header: the vibrator. */
    val hapticsInfo: String get() = haptics.describe

    @Volatile
    private var running = false

    /** Whether the runtime runs (the service is up). */
    val isRunning: Boolean get() = running

    private val active: OutputLink get() = link(_transport.value)

    private fun link(kind: TransportKind): OutputLink = when (kind) {
        TransportKind.BLUETOOTH -> bluetooth
        TransportKind.WIFI -> wifi
    }

    fun linkStats(): LinkStats = active.stats()

    private val _controllers = MutableStateFlow<List<AttachedController>>(emptyList())
    val controllers: StateFlow<List<AttachedController>> = _controllers

    /** The set in use and its overrides as the pad shows them ([com.oleroma.gyrophone.ui.PadScreen] sets it), for the PC's Keys overlay. */
    val padLayers = MutableStateFlow(MappingEngine.Layers(MappingSet.BASE, emptyList()))

    init {
        // The PC's Keys overlay: the attached pad's table, made again only when the workspace, the set in use or
        // the controller changes, off the input threads. Nothing is read from the engine: the PC works out what is
        // pressed from the OVERLAY it already gets.
        scope.launch(Dispatchers.Default) {
            combine(wifi.keysOverlay, _activeProfile, _workspaceIndex, _controllers, padLayers) { on, p, i, cs, l ->
                if (on) keysTable(p.workspace(i), cs, l) else null
            }.distinctUntilChanged().collect { wifi.overlay.setKeys(it) }
        }
    }

    private fun keysTable(ws: Workspace, cs: List<AttachedController>, l: MappingEngine.Layers): OverlayKeys {
        val touch = OverlayKeys.touchOf(layered(ws.mappings, l.set, l.overrides))
        for (c in cs) {
            val pad = ws.pads.firstOrNull { it.matches(c.vendorId, c.productId, c.name) } ?: continue
            // The mappings name a pad's axes as the engine reads them: a right stick on RX / RY is Z / RZ there too.
            return OverlayKeys.of(layered(pad.mappings, l.set, l.overrides), false, ws.stickTunings, ws.triggerTunings, ws.longPressMs)
                .copy(touch = touch)
        }
        return OverlayKeys.NONE.copy(tapMs = ws.longPressMs, touch = touch)
    }

    private val _mouseAttached = MutableStateFlow(false)

    /** A mouse is attached to the phone: the pad captures it while the workspace maps a mouse. */
    val mouseAttached: StateFlow<Boolean> = _mouseAttached

    /** Closes the app's screen and removes it from recents; MainActivity sets it, the notification's Stop calls it. */
    var closeApp: (() -> Unit)? = null

    /** Gets the captured mouse's events (MainActivity's controller input); the pad's view passes them on. */
    @Volatile
    var capturedPointer: ((android.view.MotionEvent) -> Boolean)? = null

    /** The pad holds pointer capture: a mouse's events are its own, not the phone's. */
    @Volatile
    var mouseCaptured = false

    private val _gyroInfo = MutableStateFlow(GyroInfo())
    val gyroInfo: StateFlow<GyroInfo> = _gyroInfo

    /** What the Connect tab shows: the running source (or why none runs), its measured rate, and whether it moves the mouse. */
    data class GyroInfo(val source: String = "Not started", val rateHz: Int = 0, val active: Boolean = false)

    /** Rest-calibration state shown in the pad Menu. */
    sealed interface CalibrationState {
        data object None : CalibrationState
        data object Running : CalibrationState
        data object Moved : CalibrationState

        /** Bias in deg/s, largest axis, for display. */
        data class Calibrated(val degPerSec: Float) : CalibrationState
    }

    /** The phone has an uncalibrated gyro, so GP can correct the drift itself ([gpDrift]). */
    val gpDriftOffered: Boolean by lazy {
        appContext.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_GYROSCOPE_UNCALIBRATED) != null
    }

    private val _gpDrift = MutableStateFlow(prefs.getBoolean(KEY_GP_DRIFT, false) && gpDriftOffered)

    /**
     * Drift correction. Off (the default): Android's own, the calibrated gyro as it comes, GP adds
     * no offset. On: GP's own, the uncalibrated gyro minus what Calibrate (or [restRemeasure]) measured.
     */
    val gpDrift: StateFlow<Boolean> = _gpDrift

    private val _restRemeasure = MutableStateFlow(prefs.getBoolean(KEY_REST_REMEASURE, false))

    /** With [gpDrift]: measure the drift again whenever the phone lies perfectly still for 3 s. Off by default. */
    val restRemeasure: StateFlow<Boolean> = _restRemeasure

    @Volatile
    private var restDrift: RestDrift? = if (_gpDrift.value && _restRemeasure.value) RestDrift() else null

    // Constant bias (rad/s) subtracted from every gyro sample: GP's drift correction only, kept per phone.
    @Volatile
    private var biasX = if (_gpDrift.value) prefs.getFloat(KEY_BIAS_X, 0f) else 0f

    @Volatile
    private var biasY = if (_gpDrift.value) prefs.getFloat(KEY_BIAS_Y, 0f) else 0f

    @Volatile
    private var biasZ = if (_gpDrift.value) prefs.getFloat(KEY_BIAS_Z, 0f) else 0f

    @Volatile
    private var calibration: GyroCalibration? = null
    private val _calibration = MutableStateFlow(storedCalibration())
    val calibrationState: StateFlow<CalibrationState> = _calibration

    /** Measuring a game's full turn ([measureStart]): steady counts out, the gyro moves nothing meanwhile. */
    private val turn = CountStream()

    @Volatile
    private var measuring = false
    private var turnJob: Job? = null
    private val _turnSent = MutableStateFlow(0L)

    /** Counts sent since the measure began ([measureBegin]). */
    val turnSent: StateFlow<Long> = _turnSent
    private val _turnRunning = MutableStateFlow(false)

    /** The measure is streaming counts now. */
    val turnRunning: StateFlow<Boolean> = _turnRunning

    /** Opens a measure: from 0 counts, the gyro paused until [measureEnd]. */
    @Synchronized
    fun measureBegin() {
        synchronized(turn) { turn.reset() }
        measuring = true
        _turnSent.value = 0
    }

    /** Streams [countsPerSecond] to the right until [measureStop]. */
    fun measureStart(countsPerSecond: Float) {
        synchronized(turn) { turn.run(countsPerSecond) }
        streamTurn()
    }

    /** From 0, streams exactly [total] counts at [countsPerSecond] and stops: one full turn when [total] is right. */
    fun measureVerify(total: Long, countsPerSecond: Float) {
        synchronized(turn) { turn.reset(); turn.runTo(total, countsPerSecond) }
        _turnSent.value = 0
        streamTurn()
    }

    fun measureStop() {
        synchronized(turn) { turn.stop() }
    }

    /** Sends [n] counts at once (negative: left) to line the camera up. */
    fun measureNudge(n: Int) {
        val sent = synchronized(turn) { turn.nudge(n); turn.sent }
        engine.addMouseMotion(n, 0)
        _turnSent.value = sent
    }

    /** Closes the measure: the stream stops and the gyro works again. */
    fun measureEnd() {
        measureStop()
        measuring = false
    }

    private fun streamTurn() {
        turnJob?.cancel()
        _turnRunning.value = true
        turnJob = scope.launch {
            var last = System.nanoTime()
            while (isActive) {
                delay(TURN_TICK_MS)
                val now = System.nanoTime()
                val (n, sent, more) = synchronized(turn) { Triple(turn.tick((now - last) / 1e9f), turn.sent, turn.running) }
                last = now
                if (n != 0) engine.addMouseMotion(n, 0)
                _turnSent.value = sent
                if (!more) {
                    _turnRunning.value = false
                    break
                }
            }
        }
    }

    /**
     * Started, switched and stopped on [gyroControl]'s thread only: opening a direct channel (a
     * shared memory buffer and binder calls) and stopping one (waiting for its last sample) take
     * milliseconds the main thread then doesn't spend, as when the pad comes back from a menu page.
     */
    @Volatile private var gyro: GyroSource? = null
    private val main = Handler(Looper.getMainLooper())

    init {
        // A Toggle sensitivity slider let go: saved as the workspace's slider override on the main thread, like any edit.
        engine.onSetValue = { c -> main.post { saveSetValue(c) } }
    }
    private val gyroControl = Handler(HandlerThread("GyroControl").apply { start() }.looper)

    /** What [updateGyro] and [stop] ask of the gyro source; [syncGyro] does it. */
    private enum class GyroWant { RUN, PAUSE, OFF }

    /**
     * The direct channel ran capped (the microphone privacy toggle caps it to ~50 Hz, a listener
     * to ~200 Hz): the listener runs instead until the next [start], or a return to the foreground
     * at least [DIRECT_RETRY_MS] after it was found capped.
     * One that gave no samples at all stays avoided for the life of the process ([directSilent]).
     */
    @Volatile private var avoidDirect = false

    /**
     * The direct channel opened but gave no samples (seen with gralloc buffers): that is the phone,
     * not a toggle, so it is not tried again until the app process restarts. Saves the 1.5 s of
     * dead gyro the check costs on every start and return to the app. Set on the gyro thread, read on the main one.
     */
    @Volatile private var directSilent = false

    /** The rate the capped direct channel measured, shown while [avoidDirect]. */
    @Volatile private var cappedHz = 0

    /** When the direct channel was last found capped ([SystemClock.elapsedRealtime]): retried after [DIRECT_RETRY_MS]. */
    @Volatile private var cappedAtMs = 0L

    // Owned by the thread of the running source; reset before each source starts.
    private var lastGyroTs = 0L

    /** Set by the sampling thread on each sample; the gyro thread checks a fresh direct channel delivers at all. */
    @Volatile private var gyroSamples = 0L
    private val rateWindow = GyroRateWindow()

    /**
     * When set, the next press on a controller, keyboard or mouse attached to the phone goes here
     * (which kind of device, and the input) instead of the engine: "Press a button" in the device
     * presets, which opens that control's editor. Main thread.
     */
    @Volatile
    var learnListener: ((com.oleroma.gyrophone.core.model.PhysicalDevice, InputSource) -> Unit)? = null

    /**
     * "Press a key" in the mapping editor: while set, every press and release on a device attached
     * to the phone, or on the PC's keyboard, mouse and controllers (the PC reads them only
     * meanwhile, never holding them back), goes here instead of the engine: the input (unique per
     * device), what it maps to ([com.oleroma.gyrophone.core.model.PressTargets], null: nothing), and
     * whether it went down. Main thread.
     */
    var pressListener: ((id: String, target: OutputTarget?, down: Boolean) -> Unit)? = null
        set(v) {
            field = v
            wifi.pressCapture = v != null
            if (v == null) pcHeld.clear()
        }

    /** What the PC said is held while [pressListener] listens, by id. */
    private val pcHeld = HashMap<String, OutputTarget?>()

    /** A CAPTURED from the PC (the link's thread): its presses and releases to [pressListener]. */
    private fun onPcPresses(held: List<com.oleroma.gyrophone.core.net.PcPress>) = main.post {
        val listen = pressListener ?: return@post
        val now = held.associate { "pc:${it.kind}:${it.code}:${it.arg}" to com.oleroma.gyrophone.core.model.PressTargets.ofPc(it) }
        for (id in pcHeld.keys.filter { it !in now }) {
            pcHeld.remove(id)
            listen(id, null, false)
        }
        for ((id, t) in now) {
            if (pcHeld.containsKey(id)) continue
            pcHeld[id] = t
            listen(id, t, true)
        }
    }

    /**
     * Keys and motion events of a window other than the activity's (a dialog the editor shows), so
     * they reach the controller input as the activity's do; MainActivity sets them.
     */
    @Volatile
    var forwardKey: ((android.view.KeyEvent) -> Boolean)? = null

    @Volatile
    var forwardMotion: ((android.view.MotionEvent) -> Boolean)? = null

    init {
        engine.hapticSink = haptics
        wifi.onPcPresses = ::onPcPresses
        // Inside the engine lock: only bump the counter the pad watches.
        engine.onBlackScreen = Runnable { _blackScreenRequests.update { it + 1 } }
        engine.onPadAction = { t ->
            if (t == OutputTarget.Fullscreen) _fullscreenRequests.update { it + 1 }
            else main.post { stepWorkspace(t == OutputTarget.NextWorkspace) }
        }
        engine.onSetOrientation = { granular -> main.post { setOrientation(granular) } }
        engine.onClearDisplays = Runnable { main.post { clearDisplays() } }
        engine.onCalibrate = { countdownS, measureS -> main.post { calibrateFromMapping(countdownS, measureS) } }
        // Every other mouse count turns a trackball 3D shape too, as the camera turns. On the pump's
        // thread: only counted here, turned on the gyro's thread ([drainCamera]), never before a send.
        engine.cameraSink = { dx, dy ->
            // Counted only while the PC overlay or a display that follows the camera takes them.
            if (wifi.overlay.wanted || (!visualsCovered && followsCameraAny())) {
                cameraPendingX.addAndGet(dx)
                cameraPendingY.addAndGet(dy)
                // No gyro samples to carry them (the gyro paused or off, or no gyro sensor): the gyro
                // control thread takes them about once a frame.
                if (gyro == null && cameraDrainPosted.compareAndSet(false, true)) {
                    gyroControl.postDelayed(cameraDrainIdle, CAMERA_IDLE_DRAIN_MS)
                }
            }
        }
        hid.reportProvider = { id ->
            when (id) {
                HidDescriptor.REPORT_ID_GAMEPAD -> pump.lastGamepadReport
                HidDescriptor.REPORT_ID_KEYBOARD -> pump.lastKeyboardReport
                HidDescriptor.REPORT_ID_CONSUMER -> pump.lastConsumerReport
                HidDescriptor.REPORT_ID_MOUSE -> ByteArray(HidDescriptor.MOUSE_REPORT_SIZE)
                else -> null
            }
        }
        hid.featureProvider = { id ->
            if (id == HidDescriptor.REPORT_ID_MOUSE_FEATURE) byteArrayOf(pump.mouseFeature.toByte()) else null
        }
        hid.onFeature = { id, value -> if (id == HidDescriptor.REPORT_ID_MOUSE_FEATURE) pump.mouseFeature = value }
        hid.onHostConnected = { pump.invalidate() }
        // The next connection starts in whole notches until the host enables the multipliers again.
        hid.onHostDisconnected = { pump.mouseFeature = 0 }
        pump.intervalNanos = 1_000_000_000L / _reportRateHz.value
        engine.touchpadMinPulseNanos = Touchpad.minPulseFor(pump.intervalNanos)
        wifi.rateHz = _wifiRateHz.value
        scope.launch {
            _transport.collectLatest { kind -> link(kind).state.collect { _linkState.value = it } }
        }
        debug.init()
    }

    fun setReportRate(hz: Int) {
        prefs.edit().putInt(KEY_RATE, hz).apply()
        _reportRateHz.value = hz
        pump.intervalNanos = 1_000_000_000L / hz
        engine.touchpadMinPulseNanos = Touchpad.minPulseFor(pump.intervalNanos)
    }

    fun setScreenOrientation(o: ScreenOrientation) {
        prefs.edit().putString(KEY_ORIENTATION, o.name).apply()
        _screenOrientation.value = o
    }

    fun setWifiRate(hz: Int) {
        prefs.edit().putInt(KEY_WIFI_RATE, hz).apply()
        _wifiRateHz.value = hz
        wifi.rateHz = hz
    }

    fun setPcControllerGyro(on: Boolean) {
        prefs.edit().putBoolean(KEY_PC_CONTROLLER_GYRO, on).apply()
        _pcControllerGyro.value = on
        wifi.pcGyro.enabled = on
    }

    /** Applies at once to a running direct channel, without restarting the sensor. */
    @Synchronized
    fun setGyroPollRate(hz: Int) {
        if (hz !in DirectChannelGyroSource.POLL_RATES_HZ) return
        prefs.edit().putInt(KEY_GYRO_POLL, hz).apply()
        _gyroPollHz.value = hz
        (gyro as? DirectChannelGyroSource)?.pollHz = hz
    }

    fun setIdleStopMinutes(minutes: Int) {
        prefs.edit().putInt(KEY_IDLE_STOP_MINUTES, minutes).apply()
        _idleStopMinutes.value = minutes
    }

    fun setPadOnlyInput(on: Boolean) {
        prefs.edit().putBoolean(KEY_PAD_ONLY_INPUT, on).apply()
        _padOnlyInput.value = on
        updateInputAllowed()
    }

    fun setPadOnlyHardware(on: Boolean) {
        prefs.edit().putBoolean(KEY_PAD_ONLY_HARDWARE, on).apply()
        _padOnlyHardware.value = on
        updateInputAllowed()
    }

    fun setStartFullscreen(on: Boolean) {
        prefs.edit().putBoolean(KEY_START_FULLSCREEN, on).apply()
        _startFullscreen.value = on
    }

    fun setDoubleBackPanel(on: Boolean) {
        prefs.edit().putBoolean(KEY_DOUBLE_BACK_PANEL, on).apply()
        _doubleBackPanel.value = on
    }

    fun setDoubleBackMs(ms: Int) {
        prefs.edit().putInt(KEY_DOUBLE_BACK_MS, ms).apply()
        _doubleBackMs.value = ms
    }

    fun setKeepScreenOn(on: Boolean) {
        prefs.edit().putBoolean(KEY_KEEP_SCREEN_ON, on).apply()
        _keepScreenOn.value = on
    }

    fun setBlackScreenIdle(on: Boolean) {
        prefs.edit().putBoolean(KEY_BLACK_SCREEN_IDLE, on).apply()
        _blackScreenIdle.value = on
    }

    fun setBlackScreenSeconds(seconds: Int) {
        prefs.edit().putInt(KEY_BLACK_SCREEN_SECONDS, seconds).apply()
        _blackScreenSeconds.value = seconds
    }

    fun setCornerAutoHide(on: Boolean) {
        prefs.edit().putBoolean(KEY_CORNER_AUTO_HIDE, on).apply()
        _cornerAutoHide.value = on
    }

    fun setEditLayoutLocked(on: Boolean) {
        prefs.edit().putBoolean(KEY_EDIT_LAYOUT_LOCKED, on).apply()
        _editLayoutLocked.value = on
    }

    fun setCapsuleOrder(order: String) {
        prefs.edit().putString(KEY_CAPSULE_ORDER, order).apply()
        _capsuleOrder.value = order
    }

    /** A small persisted editor UI state (pane split, card order, recent targets, open sections). */
    fun uiPref(key: String): String? = prefs.getString(KEY_UI_PREFIX + key, null)

    /** Stores [uiPref] [key]; null removes it. */
    fun setUiPref(key: String, value: String?) {
        val edit = prefs.edit()
        if (value == null) edit.remove(KEY_UI_PREFIX + key) else edit.putString(KEY_UI_PREFIX + key, value)
        edit.apply()
    }

    /** Plays [feel] once on the phone, connected or not (the "Try" buttons). */
    fun previewHaptic(feel: HapticFeel, held: Boolean) = haptics.preview(feel, held)

    fun setPadShown(shown: Boolean) {
        // The pad back in play (the app opened, edit mode closed): the compass takes the heading here.
        if (shown && !padShown) aimGyroDisplays()
        padShown = shown; updateInputAllowed()
        wifi.overlay.padShown = shown
        if (!shown) wifi.overlay.clearTouches()
    }

    /** The gyro displays with a compass take the way the phone faces now as heading 0 ([GyroDisplayFeed.aimHere]). */
    private fun aimGyroDisplays() {
        for (f in gyroFeeds) f.aimHere()
    }

    @Synchronized
    fun setForeground(resumed: Boolean) {
        val cameToFront = resumed && !foreground
        if (cameToFront) aimGyroDisplays()
        foreground = resumed
        // Out of sight, the displays and the edge are not fed (and the sensors only they need stop).
        updateVisualsCovered()
        // Leaving the app or locking the screen stops a measure's stream: the PC's camera stops turning.
        if (!resumed) measureStop()
        _onScreen.value = resumed
        // Back in front: try the capped direct channel again (the toggle may be off by now), but not
        // on every return: each try costs ~2 s of capped gyro before it is found capped again.
        // One that gave no samples is not retried.
        if (resumed && avoidDirect && !directSilent && SystemClock.elapsedRealtime() - cappedAtMs >= DIRECT_RETRY_MS) {
            avoidDirect = false
            gyroControl.post { stopGyro() }
        }
        // Back in front: a USB pad whose "allow" prompt was missed is asked about again.
        if (cameToFront && usbPadsLazy.isInitialized()) usbPads.cameToFront()
        updateInputAllowed()
    }

    /**
     * Leaving the pad releases everything held, so no key or button sticks on the PC, and pauses
     * the gyro sensor ([updateGyro]).
     */
    @Synchronized
    private fun updateInputAllowed() {
        val allowed = !_padOnlyInput.value || (padShown && foreground)
        val hardware = allowed || !_padOnlyHardware.value
        val was = hardwareAllowed
        hardwareAllowed = hardware
        if (allowed != inputAllowed) {
            inputAllowed = allowed
            // Everything held lets go (a held hardware button is pressed again to send it again).
            if (!allowed) engine.reset()
        } else if (was && !hardware) engine.reset()
        // Nothing at all can be sent: the Wi-Fi link's keepalives slow down until input is allowed again.
        wifi.inputIdle = !hardware
        updateGyro()
        if (usbPadsLazy.isInitialized()) usbPads.update()
    }

    /**
     * Switches the output link: the old one stops (a Wi-Fi session says BYE first), the engine
     * releases everything, then the new one starts if the runtime is running.
     */
    @Synchronized
    fun setTransport(kind: TransportKind) {
        if (kind == _transport.value) return
        prefs.edit().putString(KEY_TRANSPORT, kind.name).apply()
        if (running) {
            val old = active
            if (old is WifiLink) old.stop(ByeReason.TRANSPORT_SWITCH) else old.stop()
        }
        engine.reset()
        _transport.value = kind
        if (running) active.start()
    }

    @Synchronized
    fun start() {
        running = true
        // Nothing polls the engine while no link runs: drop touchpad taps queued meanwhile.
        engine.touchpadCancel()
        active.start()
        usbPads.update()
        avoidDirect = directSilent
        updateGyro()
    }

    @Synchronized
    fun stop() {
        // A measure's stream ends with the runtime.
        measureStop()
        turnJob?.cancel()
        _turnRunning.value = false
        setGyroWant(GyroWant.OFF)
        stopMotion()
        stopCompass()
        // A calibration cut short must not start the sensor at the next start().
        if (calibration != null) {
            calibration = null; _calibration.value = storedCalibration()
        }
        main.removeCallbacks(popupTick)
        popupCountdown = 0
        popupCounting = false
        if (popupCalibration || _calibratePopup.value != null) { popupCalibration = false; _calibratePopup.value = null }
        _gyroInfo.value = GyroInfo()
        active.stop()
        engine.reset()
        running = false
        if (usbPadsLazy.isInitialized()) usbPads.update()
    }

    fun setDisplayRotation(degrees: Int) {
        // Called again on every return to the app: unchanged, nothing held (a tilt) is let go.
        if (degrees == gyroMouse.displayRotation) return
        gyroMouse.displayRotation = degrees
        // On the gyro's thread, before its next sample ([GyroMouse.requestReset]).
        gyroMouse.requestReset()
        tiltShake.displayRotation = degrees
        tiltShake.reset()
        // The pose is kept in the screen's frame, which just turned.
        gravityPose.reset()
    }

    private val tiltShake = TiltShake()
    @Volatile private var accel: AccelSource? = null

    /**
     * Held while a sensor sample sets tilt or the gyro's stick, and while a stop lets them go: a
     * sensor's stop waits only 50 ms for its thread, so a late sample of a stopped source must see
     * it gone ([accel], [gyro]) and set nothing after the stop's reset. Never contended in play.
     */
    private val sensorStopLock = Any()

    /**
     * Reads the accelerometer while input is on and a tilt or shake mapping is in the workspace or a
     * gyro display holds its pose to gravity.
     */
    private fun updateMotion() {
        if (running && inputAllowed && (engine.motionMapped || needsGravity || wifi.motion.wanted)) startMotion() else stopMotion()
        if (running && inputAllowed && needsCompass) startCompass() else stopCompass()
    }

    private var magnet: AccelSource? = null

    private fun startCompass() {
        if (magnet != null) return
        val sm = appContext.getSystemService(SensorManager::class.java) ?: return
        val source = AccelSource(sm, Sensor.TYPE_MAGNETIC_FIELD)
        if (source.start { x, y, z, _ -> onMagnetSample(x, y, z) }) magnet = source
    }

    private fun stopCompass() {
        magnet?.stop()
        magnet = null
    }

    /** A magnetometer reading (µT, Android sensor frame) for the gyro displays with a compass. */
    private fun onMagnetSample(x: Float, y: Float, z: Float) {
        syncYawAxis()
        // The same axes as the gyro's: right, up and toward the player in the phone's frame.
        if (engine.motionMapped) tiltShake.north(x, y, z)
        val d = displayMotion(x, y, z)
        if (!visualsCovered) for (f in gyroFeeds) f.north(d.pitch, -d.yaw, -d.roll)
        if (wifi.overlay.compassWanted) wifi.overlay.north(d.pitch, -d.yaw, -d.roll)
    }

    private fun startMotion() {
        if (accel != null) return
        val sm = appContext.getSystemService(SensorManager::class.java) ?: return
        val source = AccelSource(sm)
        tiltShake.reset()
        gravityPose.resume()
        if (source.start { x, y, z, ts -> onAccelSample(source, x, y, z, ts) }) accel = source
    }

    private fun stopMotion() {
        val a = accel ?: return
        a.stop()
        synchronized(sensorStopLock) {
            accel = null
            tiltShake.reset()
            engine.setTilt(0f, 0f)
        }
        restDetector.clear()
    }

    private fun onAccelSample(source: AccelSource, x: Float, y: Float, z: Float, ts: Long) {
        // The workspace's gyro settings, read once for the whole sample.
        val wsGyro = workspaceGyro()
        syncYawAxis(wsGyro)
        // Covered displays and edge are not fed.
        val feeds = if (visualsCovered) NO_FEEDS else gyroFeeds
        val tilt = vis.gyroNeedsGravity && !visualsCovered
        val spaced = wsGyro.gyroSpace != GyroSpace.LOCAL
        // Some gyro card measured against gravity (its own space, a layer's or a held button's).
        val mapSpaced = spaced || cardsSpaced()
        val overlay = wifi.overlay.wanted
        val visuals = tilt || feeds.isNotEmpty() || mapSpaced || overlay
        // The world's up in the screen's own frame, for Set orientation.
        val s = gyroMouse.screenMotion(x, y, z)
        screenUp[0] = s.pitch; screenUp[1] = -s.yaw; screenUp[2] = -s.roll
        screenUpNs = System.nanoTime()
        // The same axes as the gyro's: right, up and toward the player in the phone's frame, turned once.
        val m = if (visuals || wifi.motion.wanted) gyroMouse.withYawAxis(s, wsGyro.yawAxis, wsGyro.gripPitch) else s
        if (visuals) {
            val d = if (spaced) s else m
            val g = SensorManager.GRAVITY_EARTH * RAD_TO_DEG
            if (tilt) worldPose.setUp(d.pitch, -d.yaw, -d.roll, g)
            if (overlay) wifi.overlay.up(d.pitch, -d.yaw, -d.roll, g)
            for (f in feeds) f.up(d.pitch, -d.yaw, -d.roll, g)
            if (feeds.isNotEmpty() && vis.restFade.on) restDetector.up(d.pitch, -d.yaw, -d.roll, g, System.nanoTime(), feeds)
            if (mapSpaced) gravityPose.setUp(s.pitch, -s.yaw, -s.roll, g, ts)
        }
        if (wifi.motion.wanted) {
            // The PC's DualShock 4 accelerometer: in g, right, up and toward the player.
            val g = SensorManager.GRAVITY_EARTH * RAD_TO_DEG
            val p = padAccel
            PadGyro.map(wsGyro, m.yaw / g, m.pitch / g, m.roll / g, p)
            wifi.motion.accel(p[0], p[1], p[2])
        }
        if (!engine.motionMapped) return
        // A layer or a held button may have tilt and shake settings of its own.
        val gs = engine.gyroSettings
        if (gs !== tiltShake.settings) tiltShake.settings = gs
        // A source being stopped (stopMotion) sets nothing after its reset, and nothing goes out with input off.
        synchronized(sensorStopLock) {
            if (accel !== source || !inputAllowed) return
            if (tiltShake.update(x, y, z, ts)) engine.shake()
            engine.setTilt(tiltShake.x, tiltShake.y)
        }
    }

    /** Makes the resolved [profile] active, in the workspace that was last active in it. */
    private fun activate(profile: Profile) {
        store.activeProfileId = profile.id
        val index = rememberedWorkspace(profile)
        engine.reset()
        engine.profile = profile
        engine.workspaceIndex = index
        _activeProfile.value = profile
        _workspaceIndex.value = index
        applyWorkspaceGyro()
    }

    /**
     * Switches the active profile to its workspace [index] (clamped): everything held is released,
     * gyro follows the workspace, and the index is remembered for the profile.
     */
    fun switchWorkspace(index: Int) {
        val profile = _activeProfile.value
        val i = index.coerceIn(0, profile.workspaces.lastIndex)
        if (i == _workspaceIndex.value && i == engine.workspaceIndex) return
        engine.workspaceIndex = i
        _workspaceIndex.value = i
        store.setWorkspaceIndex(profile.id, i)
        applyWorkspaceGyro()
        aimGyroDisplays()
    }

    /** Previous / Next workspace mappings: the one after ([next]) or before this one; nothing at an end. */
    fun stepWorkspace(next: Boolean) {
        val profile = _activeProfile.value
        val i = _workspaceIndex.value
        val to = if (next) profile.nextWorkspace(i) else profile.previousWorkspace(i)
        if (to != null && to != i) switchWorkspace(to)
    }

    /** The saved workspace index of [profile], clamped into range. */
    private fun rememberedWorkspace(profile: Profile): Int =
        store.workspaceIndex(profile.id).coerceIn(0, profile.workspaces.lastIndex)

    /**
     * Applies [change] to the active (resolved) workspace set and saves it in the background, each
     * workspace with its own mappings ([WorkspaceMappings.settle]: a pad's mapping edit becomes its
     * workspace's controller set; a new blank workspace starts with no mappings of its own). The current workspace stays active (clamped if the edit
     * removed it). Returns the new resolved set.
     */
    fun editActiveProfile(change: (Profile) -> Profile): Profile {
        val before = _activeProfile.value
        // A workspace setting changed by hand stops following the workspace defaults.
        // A global control changed in one workspace changes in all of them.
        return saveEdit(before, GlobalControls.sync(before, WorkspaceDefaults.markOwn(before, change(before))))
    }

    /**
     * Saves [draft], the pad's edit mode's copy of the active profile. Its global controls were made
     * the same at each step ([GlobalControls.sync]): compared with the profile from before the
     * session, a Make local followed by Make global would look like a Make local alone.
     */
    fun saveDraft(draft: Profile) {
        val before = _activeProfile.value
        // Game presets are saved as they change (the Game dialog), so the live ones are kept.
        saveEdit(before, WorkspaceDefaults.markOwn(before, draft.copy(gamePresets = before.gamePresets)))
    }

    /** Puts [profile], the active one as it was before an edit, back exactly (the mapping editor's Undo). */
    fun restoreProfile(profile: Profile) {
        saveEdit(_activeProfile.value, profile)
    }

    /** Saves the active profile [before] as [changed] and shows it; returns the new resolved set. */
    private fun saveEdit(before: Profile, changed: Profile): Profile {
        if (changed == before) return before
        val set = WorkspaceMappings.store(WorkspaceMappings.settle(before, changed))
        if (set != stored) {
            stored = set
            store.saveLater(set)
            store.setWorkspaceIndex(set.id, _workspaceIndex.value.coerceIn(0, set.workspaces.lastIndex))
        }
        activate(resolveStored(stored))
        return _activeProfile.value
    }

    /**
     * Saves a slider's kept sensitivity as the workspace's slider override ([SliderOverrides.put]),
     * like [editActiveProfile], but puts it into effect without releasing anything held
     * ([MappingEngine.updateSettings]): the finger lifted mid-game. No setting changes.
     */
    private fun saveSetValue(c: MappingEngine.SetCommit) {
        val before = _activeProfile.value
        if (c.workspaceIndex != _workspaceIndex.value) return
        val changed = SliderOverrides.put(before, c.workspaceIndex, c.mapping, c.value)
        if (changed == before) return
        val set = WorkspaceMappings.store(WorkspaceMappings.settle(before, changed))
        if (set != stored) {
            stored = set
            store.saveLater(set)
        }
        val resolved = resolveStored(stored)
        engine.updateSettings(resolved)
        _activeProfile.value = resolved
        // The gyro follows without a reset: aiming goes on.
        updateGyro()
    }

    /**
     * Curve frame [id] of the workspace in play now got [curve] (a finger lifted after changing it
     * on the pad): saved with the frame, which wins over any other frame of the same axis from now
     * on. The settings' curve never changes. The gyro follows without a reset.
     */
    fun saveCurveFrame(id: String, curve: GyroCurve) {
        val before = _activeProfile.value
        val wi = _workspaceIndex.value
        val w = before.workspace(wi)
        val c = w.touchControls.firstOrNull { it.id == id } ?: return
        val f = c.curveFrame ?: return
        val now = f.copy(curve = f.inRange(curve), edited = System.currentTimeMillis())
        // A global frame changes in every workspace.
        val changed = GlobalControls.sync(before, before.updateWorkspace(wi) { ws ->
            ws.copy(touchControls = ws.touchControls.map { if (it.id == id) it.copy(curveFrame = now) else it })
        })
        val set = WorkspaceMappings.store(WorkspaceMappings.settle(before, changed))
        if (set != stored) {
            stored = set
            store.saveLater(set)
        }
        val resolved = resolveStored(stored)
        engine.updateSettings(resolved)
        engine.setFrameCurve(id, null)
        _activeProfile.value = resolved
        updateGyro()
    }

    /** Adds [button] to the button library. */
    fun addToLibrary(button: LibraryButton) {
        _buttonLibrary.value = _buttonLibrary.value + button
        store.saveButtonLibrary(_buttonLibrary.value)
    }

    /** Removes library button [id] (buttons already added from it stay). */
    fun removeFromLibrary(id: String) {
        _buttonLibrary.value = _buttonLibrary.value.filterNot { it.id == id }
        store.saveButtonLibrary(_buttonLibrary.value)
    }

    /** Replaces library button [button] (same id): renamed. */
    fun updateLibrary(button: LibraryButton) {
        _buttonLibrary.value = _buttonLibrary.value.map { if (it.id == button.id) button else it }
        store.saveButtonLibrary(_buttonLibrary.value)
    }

    private val _mappingPresets = MutableStateFlow(store.mappingPresets())

    /** The chip and card presets made in the mapping editor, shared by every workspace. */
    val mappingPresets: StateFlow<List<MappingPreset>> = _mappingPresets

    /** Adds [preset], or replaces the one with its id (renamed). */
    fun saveMappingPreset(preset: MappingPreset) {
        val now = _mappingPresets.value
        _mappingPresets.value = if (now.any { it.id == preset.id }) now.map { if (it.id == preset.id) preset else it } else now + preset
        store.saveMappingPresets(_mappingPresets.value)
    }

    fun removeMappingPreset(id: String) {
        _mappingPresets.value = _mappingPresets.value.filterNot { it.id == id }
        store.saveMappingPresets(_mappingPresets.value)
    }

    /** Workspace [id] as saved, as an export file (null when there is no such workspace). */
    fun exportWorkspace(id: String): String? =
        stored.workspaces.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { ProfileExport.workspace(stored, it) }

    /** Everything as an export file: all workspaces, the Defaults, device presets, the button library and the mapping presets. */
    fun exportEverything(): String = ProfileExport.everything(stored, _buttonLibrary.value, _mappingPresets.value)

    /** Adds the workspace of export file [r] last (never replacing one) and switches to it. */
    fun importWorkspace(r: ProfileExport.Read) {
        val set = WorkspaceMappings.store(ProfileExport.addWorkspace(stored, r))
        stored = set
        store.saveLater(set)
        activate(resolveStored(stored))
        switchWorkspace(set.workspaces.lastIndex)
    }

    /**
     * Replaces every workspace, the Defaults and device presets with those of export file [r]; the
     * set as it was is kept beside it first ("<file>.import-<time>.bak"). Its library buttons and
     * presets join the ones here (nothing here is lost).
     */
    fun importEverything(r: ProfileExport.Read, reason: String = SettingsBackups.IMPORT) {
        store.backups.take(reason)
        store.backup(stored, "import-" + System.currentTimeMillis())
        val set = WorkspaceMappings.store(r.profile.copy(id = stored.id, name = stored.name))
        stored = set
        store.saveLater(set)
        store.setWorkspaceIndex(set.id, 0)
        activate(resolveStored(stored))
        _buttonLibrary.value = ProfileExport.merge(_buttonLibrary.value, r.library, { it.id }, { b, id -> b.copy(id = id) }, ButtonLibrary::newId)
        store.saveButtonLibrary(_buttonLibrary.value)
        _mappingPresets.value = ProfileExport.merge(_mappingPresets.value, r.presets, { it.id }, { b, id -> b.copy(id = id) }, MappingPresets::newId)
        store.saveMappingPresets(_mappingPresets.value)
    }

    /** The automatic backups, newest first ([SettingsBackups]). */
    fun backups(): List<SettingsBackups.Entry> = store.backups.list()

    /**
     * Brings back backup [e] like Import everything (a backup of now is taken first, so a restore
     * can be undone by restoring that one). False when it holds no workspace set this app uses.
     */
    fun restoreBackup(e: SettingsBackups.Entry): Boolean {
        val r = store.backups.read(e, stored.id) ?: return false
        importEverything(r, SettingsBackups.RESTORE)
        return true
    }

    /** Live value of a phone-side source (for highlighting pressed controls). */
    fun sourceValue(source: InputSource): Float = engine.sourceValue(source)

    /**
     * Called by the input layer whenever the set of attached controllers changes. Never changes
     * the workspace.
     */
    fun onControllersChanged(list: List<AttachedController>, mouse: Boolean) {
        _controllers.value = list
        _mouseAttached.value = mouse
    }

    /**
     * The saved workspace set, or on the first start after game profiles were removed, a new one
     * merged from the profile that was active (its workspaces first, so the current one stays
     * current) and every other user profile. Old profile files are left on disk untouched.
     */
    /**
     * Once: the mapping editor's card order, kept per kind of control until now, becomes each touch
     * control's own ([TouchControl.cardOrder]), so every button starts from the order it showed.
     * Runs before [prefs] is set up, so it opens the same file itself.
     */
    private fun moveCardOrders(set: Profile): Profile {
        val p = appContext.getSharedPreferences("gyrophone", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY_CARD_ORDERS_MOVED, false)) return set
        fun pref(key: String) = p.getString(KEY_UI_PREFIX + key, null)?.split("\n").orEmpty().filter { it.isNotEmpty() }
        fun own(c: TouchControl): TouchControl {
            if (c.cardOrder.isNotEmpty() || c.customOrder.isNotEmpty()) return c
            val kind = kindKey(c)
            val order = pref(PREF_ORDER + kind)
            val custom = pref(PREF_CUSTOM + kind)
            return if (order.isEmpty() && custom.isEmpty()) c else c.copy(cardOrder = order, customOrder = custom)
        }
        val moved = set.copy(
            workspaces = set.workspaces.map { w -> w.copy(touchControls = w.touchControls.map(::own)) },
            corners = set.corners.map(::own),
        )
        if (moved != set) store.save(moved)
        p.edit().putBoolean(KEY_CARD_ORDERS_MOVED, true).apply()
        return moved
    }

    /**
     * On the first start with mapping triggers, a set from before goes back to a fresh install's
     * config, keeping its workspaces' names and layouts ([TriggerReset]); the set as it was is
     * kept beside it as a backup. A fresh install has nothing to reset.
     */
    private fun resetForTriggers(set: Profile, existing: Boolean): Profile {
        if (store.triggerReset) return set
        if (!existing) {
            store.triggerReset = true
            return set
        }
        store.backup(set, TRIGGER_BACKUP_TAG)
        val fresh = WorkspaceMappings.store(WorkspaceSet.merge(BuiltinProfiles.default, emptyList()))
        val reset = TriggerReset.apply(set, fresh)
        store.save(reset)
        store.triggerReset = true
        return reset
    }

    private fun loadWorkspaceSet(): Profile {
        // Usually the set's own file is all there is to read; the old profiles only matter for the merge.
        store.readOwnFile(WorkspaceSet.ID)?.let {
            store.activeProfileId = it.id
            return it
        }
        val users = store.userProfiles()
        users.firstOrNull { it.id == WorkspaceSet.ID }?.let {
            store.activeProfileId = it.id
            return it
        }
        val activeId = store.activeProfileId
        val active = users.firstOrNull { it.id == activeId }
            ?: BuiltinProfiles.all.firstOrNull { it.id == activeId }
            ?: users.firstOrNull()
            ?: BuiltinProfiles.default
        val set = WorkspaceSet.merge(active, users.filter { it.id != active.id })
        store.save(set)
        store.setWorkspaceIndex(set.id, store.workspaceIndex(active.id))
        store.activeProfileId = set.id
        return set
    }

    /**
     * The stored set, each workspace with its own mappings. On the first start after workspaces
     * got them, each one gets a copy of the mapping profile it used ([WorkspaceMappings.fromProfiles];
     * the profile file is left on disk untouched and a copy of the set as it was is kept beside
     * it). An unreadable mapping file is left alone and the set is used as it is, to try again
     * next start.
     */
    private fun loadOwnMappings(set: Profile): Profile {
        if (store.ownMappings) return upgradeButtons(set)
        if (store.hasMappingFile() && store.mappingProfiles() == null) return set
        val legacy = upgradeLegacyButtons(loadMappings(set))
        store.backup(legacy, OWN_BACKUP_TAG)
        val own = WorkspaceMappings.store(WorkspaceMappings.fromProfiles(legacy, legacyProfiles))
        store.save(own)
        store.ownMappings = true
        return own
    }

    /**
     * The mapping profiles, or on the first start after they were added, profiles made from the
     * mappings [set] still holds ([MappingProfiles.migrate]). Returns the set as it was stored with
     * them; [loadOwnMappings] then moves them into the workspaces.
     */
    private fun loadMappings(set: Profile): Profile {
        store.mappingProfiles()?.takeIf { it.isNotEmpty() }?.let {
            val before = if (store.mappingMigration < MAPPING_MIGRATION) store.readBackup(set.id, BACKUP_TAG) else null
            if (before == null) {
                store.mappingMigration = MAPPING_MIGRATION
                legacyProfiles = it
                return set
            }
            // The first move (build 0.1.61) lost keyboard and extra-pad mappings: redo it once from
            // the copy it kept, keeping its result beside the file.
            store.backupMappings("v1")
            return migrateMappings(before)
        }
        store.backup(set, BACKUP_TAG)
        return migrateMappings(set)
    }

    /** Turns the old touch button switches into tap and long press mappings ([ButtonActivators]), in profile form. */
    private fun upgradeLegacyButtons(set: Profile): Profile {
        val (upgraded, profiles) = ButtonActivators.upgrade(set, legacyProfiles)
        legacyProfiles = profiles
        return upgraded
    }

    /**
     * Turns any old touch button switches into tap and long press mappings ([ButtonActivators]) and
     * old any-direction stick Outer mappings into the directions' outer zones ([DevicePresets.foldOuterAny]),
     * saving the set if anything changed.
     */
    private fun upgradeButtons(set: Profile): Profile {
        val upgraded = DevicePresets.foldOuterAny(ButtonActivators.upgrade(set, emptyList()).first)
        if (upgraded === set) return set
        store.save(upgraded)
        return upgraded
    }

    private fun migrateMappings(set: Profile): Profile {
        val m = MappingProfiles.migrate(set)
        legacyProfiles = m.profiles
        store.mappingMigration = MAPPING_MIGRATION
        return m.set
    }

    /**
     * Measures the gyro's resting bias for 2 seconds; the phone must lie still meanwhile. A paused
     * gyro runs for it (the pad menu, where it is started, pauses the gyro).
     */
    @Synchronized
    fun calibrateGyro(measureS: Int = GyroCalibration.DEFAULT_DURATION_S) {
        if (!running || !_gpDrift.value) return
        calibration = GyroCalibration(durationNs = measureS * 1_000_000_000L, maxBias = GyroCalibration.MAX_RAW_BIAS)
        _calibration.value = CalibrationState.Running
        // The gyro starts on its own thread: one that can't start ends the calibration there ([syncGyro]).
        updateGyro()
    }

    @Synchronized
    fun clearGyroCalibration() {
        dropCalibration()
        setBias(0f, 0f, 0f)
        updateGyro()
    }

    /** Ends a calibration still measuring; a Calibrate mapping's popup says so instead of staying up. */
    private fun dropCalibration() {
        calibration = null
        popupDone("Calibration cancelled")
    }

    private val _calibratePopup = MutableStateFlow<String?>(null)

    /** What the pad's calibrate popup says (a Calibrate mapping fired), or null when none shows. */
    val calibratePopup: StateFlow<String?> = _calibratePopup

    // The Calibrate mapping's countdown (seconds still to show) and measuring time; main thread.
    private var popupCountdown = 0
    private var popupMeasureS = GyroCalibration.DEFAULT_DURATION_S
    private var popupCounting = false

    /** The running calibration came from a Calibrate mapping: its result shows in the popup. */
    @Volatile
    private var popupCalibration = false
    private val popupTick = Runnable { tickCalibrate() }
    private val popupHide = Runnable { _calibratePopup.value = null }

    /**
     * A Calibrate mapping fired (main thread): count [countdownS] down in a popup, then measure for
     * [measureS]. Fired again while counting or measuring, it cancels. With Android's drift
     * correction there is nothing of GP's to calibrate: the popup says where to switch.
     */
    @Synchronized
    private fun calibrateFromMapping(countdownS: Int, measureS: Int) {
        if (!running) return
        main.removeCallbacks(popupHide)
        if (popupCounting || popupCalibration) {
            main.removeCallbacks(popupTick)
            popupCountdown = 0
            popupCounting = false
            if (popupCalibration) {
                popupCalibration = false
                calibration = null; _calibration.value = storedCalibration()
                updateGyro()
            }
            showPopupResult("Calibration cancelled", 1500)
            return
        }
        if (!_gpDrift.value) {
            showPopupResult(
                if (gpDriftOffered) "Android corrects the drift now. Pick GP under Drift correction, at the end of the workspace's Gyro tab, to calibrate."
                else "This phone has only Android's drift correction: there is nothing to calibrate.",
                4000,
            )
            return
        }
        popupMeasureS = measureS
        popupCountdown = countdownS
        popupCounting = true
        tickCalibrate()
    }

    /** Main thread: shows the next second of the countdown, or starts measuring after the last. */
    @Synchronized
    private fun tickCalibrate() {
        if (!running || !popupCounting) return
        if (popupCountdown > 0) {
            _calibratePopup.value = "Lay the phone still\n" + popupCountdown
            popupCountdown--
            main.postDelayed(popupTick, 1000)
            return
        }
        popupCounting = false
        popupCalibration = true
        _calibratePopup.value = "Calibrating: keep the phone still…"
        calibrateGyro(popupMeasureS)
        if (calibration == null) {
            popupCalibration = false
            showPopupResult("Calibration could not start", 2500)
        }
    }

    /** Ends the mapping's calibration in the popup with [text] (any thread). */
    private fun popupDone(text: String) {
        if (!popupCalibration) return
        main.post {
            synchronized(this) {
                if (!popupCalibration) return@post
                popupCalibration = false
                showPopupResult(text, 2500)
            }
        }
    }

    private fun showPopupResult(text: String, ms: Long) {
        _calibratePopup.value = text
        main.removeCallbacks(popupHide)
        main.postDelayed(popupHide, ms)
    }

    /**
     * Picks Android's or GP's drift correction ([gpDrift]). The gyro restarts on the other sensor
     * (calibrated or uncalibrated), so a sample of one never meets the other's offset.
     */
    @Synchronized
    fun setGpDrift(on: Boolean) {
        val v = on && gpDriftOffered
        if (v == _gpDrift.value) return
        prefs.edit().putBoolean(KEY_GP_DRIFT, v).apply()
        _gpDrift.value = v
        dropCalibration()
        biasX = if (v) prefs.getFloat(KEY_BIAS_X, 0f) else 0f
        biasY = if (v) prefs.getFloat(KEY_BIAS_Y, 0f) else 0f
        biasZ = if (v) prefs.getFloat(KEY_BIAS_Z, 0f) else 0f
        _calibration.value = storedCalibration()
        restDrift = if (v && _restRemeasure.value) RestDrift() else null
        gyroControl.post { stopGyro() }
        updateGyro()
    }

    /** Sets [restRemeasure]; it only acts with [gpDrift] on. */
    @Synchronized
    fun setRestRemeasure(on: Boolean) {
        prefs.edit().putBoolean(KEY_REST_REMEASURE, on).apply()
        _restRemeasure.value = on
        restDrift = if (on && _gpDrift.value) RestDrift() else null
    }

    /** On the gyro thread: a still stretch measured [x], [y], [z]; a change too small to matter is not stored. */
    private fun restMeasured(x: Float, y: Float, z: Float) {
        if (maxOf(abs(x - biasX), abs(y - biasY), abs(z - biasZ)) < REST_MIN_CHANGE) return
        biasX = x; biasY = y; biasZ = z
        main.post { synchronized(this) { if (_gpDrift.value && calibration == null) setBias(x, y, z) } }
    }

    private fun setBias(x: Float, y: Float, z: Float) {
        biasX = x; biasY = y; biasZ = z
        prefs.edit().putFloat(KEY_BIAS_X, x).putFloat(KEY_BIAS_Y, y).putFloat(KEY_BIAS_Z, z).apply()
        _calibration.value = storedCalibration()
    }

    private fun storedCalibration(): CalibrationState {
        val m = maxOf(abs(biasX), abs(biasY), abs(biasZ))
        return if (m == 0f) CalibrationState.None else CalibrationState.Calibrated(
            Math.toDegrees(m.toDouble()).toFloat()
        )
    }

    /** Gyro settings follow the active workspace. */
    private fun applyWorkspaceGyro() {
        gyroMouse.settings = _activeProfile.value.workspace(_workspaceIndex.value).gyro
        gyroMouse.requestReset()
        updateGyro()
    }

    /** The active workspace's gyro is off completely ([GyroMode.SENSOR_OFF]): the sensor need not run. */
    private fun gyroOff(): Boolean {
        val ws = _activeProfile.value.workspace(_workspaceIndex.value)
        // A layer that turns gyro on needs the sensor running before it is used.
        return ws.gyro.mode == GyroMode.SENSOR_OFF && ws.sets.none { s ->
            WorkspaceDefaults.gyroKey("mode") in WorkspaceDefaults.layerOwn(s) && s.settings?.gyro?.mode != GyroMode.SENSOR_OFF
        }
    }

    /**
     * Runs the gyro sensor while its samples are used: input is allowed or a calibration runs.
     * Otherwise (only while "send input only while the pad is open" is on and the pad is not on
     * screen, or with the workspace's gyro off completely) it stops, to save CPU and battery. The
     * other gyro modes, toggle and ratchets never stop it, so aiming never waits for the sensor.
     */
    @Synchronized
    private fun updateGyro() {
        // Motion for emulators follows the workspace; the PC's server keeps running when it turns off.
        wifi.motion.emulators = workspaceGyro().emulatorMotion
        wifi.motion.controls = workspaceGyro().emulatorControls
        updateMotion()
        // The PC's phone overlay shows the phone turning even where the gyro moves nothing.
        // An acceleration graph on screen reads the gyro too (its live line), moving nothing while input isn't allowed.
        // The PC's DualShock 4 carries the phone's turn whatever the workspace's gyro does.
        // Input not allowed: its gyro rests (the sender is woken so the stop goes out now).
        if (!(running && inputAllowed) && wifi.motion.still()) engine.onChange?.run()
        if (running && ((inputAllowed && (!gyroOff() || wifi.overlay.wanted || wifi.motion.wanted)) || calibration != null || (foreground && accelWatchers.get() > 0))) {
            setGyroWant(GyroWant.RUN)
        } else if (running) {
            setGyroWant(GyroWant.PAUSE)
        }
    }

    /** Asks the gyro thread to start or stop the source ([syncGyro]), in the order asked; nothing waits for it. */
    private fun setGyroWant(want: GyroWant) {
        gyroControl.post { syncGyro(want) }
    }

    /** On the gyro thread: starts or stops the source as [want] says. */
    private fun syncGyro(want: GyroWant) {
        when (want) {
            GyroWant.RUN -> {
                startGyro()
                // Nothing could start: a calibration waiting for samples ends.
                if (gyro == null) synchronized(this) {
                    if (calibration != null) {
                        calibration = null; _calibration.value = storedCalibration()
                        popupDone("The gyro could not start")
                    }
                }
            }

            GyroWant.PAUSE -> {
                stopGyro()
                if (_gyroInfo.value.source != UNAVAILABLE) {
                    _gyroInfo.value = GyroInfo(source = if (gyroOff()) GYRO_OFF else PAUSED)
                }
            }

            GyroWant.OFF -> {
                stopGyro()
                _gyroInfo.value = GyroInfo()
            }
        }
    }

    private fun startGyro() {
        if (gyro != null) return
        val sm = appContext.getSystemService(SensorManager::class.java) ?: return
        val candidates = GyroSource.candidates(sm, _gyroPollHz.value, uncalibrated = _gpDrift.value)
        // While the direct channel is capped the listener goes first; the direct channel stays a last resort.
        val ordered = if (avoidDirect) candidates.sortedBy { it is DirectChannelGyroSource } else candidates
        for (source in ordered) {
            // A new source is a new time base for dt and the rate; reset before its thread starts.
            lastGyroTs = 0L
            rateWindow.reset()
            gyroMouse.reset() // no sub-count remainder or smoothing left from before a pause
            if (source.start { x, y, z, ts -> onGyroSample(source, x, y, z, ts) }) {
                gyro = source
                // A poll rate set on the main thread while this one started ([setGyroPollRate]) applies too.
                if (source is DirectChannelGyroSource) source.pollHz = _gyroPollHz.value
                _gyroPollUsed.value = source is DirectChannelGyroSource
                if (source is DirectChannelGyroSource) {
                    // A direct channel that opens but never delivers (seen with gralloc buffers) would leave
                    // the gyro dead: the rate check below never closes a window without samples.
                    val before = gyroSamples
                    gyroControl.postDelayed({ if (gyroSamples == before) onDirectCapped(source, 0) }, SILENT_DIRECT_MS)
                }
                val name = if (avoidDirect && source !is DirectChannelGyroSource) {
                    "${source.name}; " + if (cappedHz == 0) "direct channel gave no samples" else "direct channel limited to ~$cappedHz Hz"
                } else source.name
                _gyroInfo.value = GyroInfo(source = name)
                return
            }
        }
        _gyroInfo.value = GyroInfo(source = UNAVAILABLE)
    }

    /** Stops the running source, waiting briefly for its thread to deliver its last sample. */
    private fun stopGyro() {
        gyro?.stop()
        // No sample comes to bring the gyro's stick or trigger back to rest, and a last one may
        // have set it after an engine reset. Clearing axes already at rest changes nothing. Under
        // [sensorStopLock]: stop() waits only 50 ms, so a sample of the stopped source still running
        // sees it gone and sets nothing after this.
        synchronized(sensorStopLock) {
            gyro = null
            clearGyroPad()
        }
    }

    /** The direct channel [source] stayed below the listener's rate: switch to the listener (gyro thread). */
    private fun onDirectCapped(source: GyroSource, hz: Int) {
        // Already avoiding it: the direct channel runs only because the listener failed to start.
        if (gyro !== source || avoidDirect) return
        avoidDirect = true
        cappedHz = hz
        cappedAtMs = SystemClock.elapsedRealtime()
        if (hz == 0) directSilent = true
        stopGyro()
        startGyro()
    }

    init {
        // Profiles from before Toggle gyro buttons: the gyro corner becomes one in every workspace.
        if (stored.corners.any { it.id == NavCorners.GYRO }) editActiveProfile { NavCorners.gyroCornerToButtons(it) }
        // Profiles from before ← / → buttons: the corners become global buttons in every workspace.
        if (!stored.navButtons) editActiveProfile { NavCorners.toButtons(it) }
        // The PC's phone overlay turned on or off: the gyro and accelerometer may be needed (or no longer).
        wifi.overlay.onWantedChange = Runnable { main.post { updateGyro() } }
        // The PC's pad became a DualShock 4 (or no longer is): its gyro and accelerometer need the sensors.
        wifi.motion.onWantedChange = Runnable { main.post { updateGyro() } }
    }

    companion object {
        /** No gyro displays to feed (they are covered). */
        private val NO_FEEDS = emptyArray<GyroDisplayFeed>()

        /** Set orientation takes the accelerometer's last up when it is this fresh, else reads it. */
        private const val UP_FRESH_NS = 200_000_000L

        private const val KEY_RATE = "report_rate_hz"
        private const val KEY_WIFI_RATE = "wifi_rate_hz"
        private const val KEY_GYRO_POLL = "gyro_poll_hz"
        private const val KEY_PC_CONTROLLER_GYRO = "pc_controller_gyro"
        private const val KEY_GYRO_TIGHTENING = "gyro_tightening"
        private const val KEY_SENS_CAP_RWS = "sens_cap_rws"
        private const val KEY_SENS_CAP_COUNTS = "sens_cap_counts"
        const val DEFAULT_SENS_CAP_RWS = 10f
        const val MIN_SENS_CAP_RWS = 1f
        const val MAX_SENS_CAP_RWS = 50f
        const val DEFAULT_SENS_CAP_COUNTS = 64f
        const val MIN_SENS_CAP_COUNTS = 4f
        const val MAX_SENS_CAP_COUNTS = 250f
        private const val KEY_GYRO_SMOOTHING = "gyro_smoothing"

        /** A sensor time further than this from elapsed realtime (us) is on another clock. */
        private const val SENSOR_CLOCK_SLACK_US = 1_000_000L
        private const val SILENT_DIRECT_MS = 1500L

        /** With no gyro samples, other camera moves reach the displays this often at most (about a frame). */
        private const val CAMERA_IDLE_DRAIN_MS = 8L

        /** A capped direct channel is tried again on a return to the app only this long after it was found capped. */
        private const val DIRECT_RETRY_MS = 10 * 60_000L
        private const val KEY_TRANSPORT = "transport"
        private const val KEY_FIRST_START_DONE = "first_start_done"
        private const val KEY_ORIENTATION = "screen_orientation"
        private const val KEY_PAD_ONLY_INPUT = "pad_only_input"
        private const val KEY_PAD_ONLY_HARDWARE = "pad_only_hardware"
        private const val KEY_IDLE_STOP_MINUTES = "idle_stop_minutes"
        const val DEFAULT_IDLE_STOP_MINUTES = 10

        /** The choices for [idleStopMinutes]; 0 = Off. */
        val IDLE_STOP_CHOICES = listOf(0, 5, 10, 30)
        private const val KEY_START_FULLSCREEN = "start_fullscreen"
        private const val KEY_DOUBLE_BACK_PANEL = "double_back_panel"
        private const val KEY_DOUBLE_BACK_MS = "double_back_ms"
        const val DEFAULT_DOUBLE_BACK_MS = 400
        val DOUBLE_BACK_MS = listOf(250, 300, 400, 500, 700, 1000)
        private const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        private const val KEY_GAME_RUMBLE = "game_rumble"
        private const val KEY_USB_DIRECT = "usb_direct"
        private const val KEY_BLACK_SCREEN_IDLE = "black_screen_idle"
        private const val KEY_BLACK_SCREEN_SECONDS = "black_screen_seconds"
        const val DEFAULT_BLACK_SCREEN_SECONDS = 60

        /** The idle times the Black screen setting offers. */
        val BLACK_SCREEN_SECONDS = listOf(30, 60, 120, 300)
        private const val KEY_CORNER_AUTO_HIDE = "corner_auto_hide"
        private const val KEY_EDIT_LAYOUT_LOCKED = "edit_layout_locked"
        private const val KEY_CAPSULE_ORDER = "capsule_order"
        private const val KEY_TOUCH_VISUALS = "touch_visuals"
        private val visualsJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        private const val KEY_UI_PREFIX = "ui."
        /** [moveCardOrders] ran. */
        private const val KEY_CARD_ORDERS_MOVED = "card_orders_moved"
        private const val TURN_TICK_MS = 4L
        // GP's own drift correction: measured on the uncalibrated gyro, so not the old keys (those were
        // measured on top of Android's correction and are no longer used).
        private const val KEY_BIAS_X = "gp_gyro_bias_x"
        private const val KEY_BIAS_Y = "gp_gyro_bias_y"
        private const val KEY_BIAS_Z = "gp_gyro_bias_z"
        private const val KEY_GP_DRIFT = "gp_drift_correction"
        private const val KEY_REST_REMEASURE = "gp_drift_rest_remeasure"
        /** A rest measurement this close to the stored drift (rad/s, ~0.03 deg/s) changes nothing. */
        private const val REST_MIN_CHANGE = 0.0005f

        /** Version of [MappingProfiles.migrate]'s rules; a phone that ran an older one redoes it from [BACKUP_TAG]. */
        private const val MAPPING_MIGRATION = 2
        private const val BACKUP_TAG = "pre-mappings"
        private const val OWN_BACKUP_TAG = "pre-own-mappings"
        private const val TRIGGER_BACKUP_TAG = "pre-trigger-reset"
        private const val PAUSED = "Paused while the pad is not open"
        private const val GYRO_OFF = "Off in this workspace"
        private const val UNAVAILABLE = "Unavailable"

        /** [GyroMouse.motion] scales by this (it takes rad/s): gravity in its units. */
        private const val RAD_TO_DEG = (180.0 / Math.PI).toFloat()
    }

    /** Mouse counts besides the live gyro's ([MappingEngine.cameraSink]) not yet turned into the displays and the overlay. */
    private val cameraPendingX = java.util.concurrent.atomic.AtomicInteger()
    private val cameraPendingY = java.util.concurrent.atomic.AtomicInteger()
    private val cameraDrainPosted = java.util.concurrent.atomic.AtomicBoolean()
    private val cameraDeg = FloatArray(3)

    /** Some display on the pad follows the camera (no allocation: it runs on the pump's thread). */
    private fun followsCameraAny(): Boolean {
        for (f in gyroFeeds) if (f.display.followsCamera) return true
        return false
    }

    /** [drainCamera] while no gyro samples come (on the gyro control thread, which starts and stops them). */
    private val cameraDrainIdle = Runnable {
        cameraDrainPosted.set(false)
        if (gyro == null) drainCamera()
    }

    /**
     * Turns the displays that follow the camera and the PC overlay by the mouse counts sent since
     * the last call besides the live gyro's. Only on the thread that feeds the displays (the gyro's
     * samples, or the gyro control thread while there are none), so each display has one writer.
     */
    private fun drainCamera() {
        if (cameraPendingX.get() == 0 && cameraPendingY.get() == 0) return
        val dx = cameraPendingX.getAndSet(0)
        val dy = cameraPendingY.getAndSet(0)
        if (dx == 0 && dy == 0) return
        val overlay = wifi.overlay
        val feeds = gyroFeeds
        var follows = false
        if (!visualsCovered) for (f in feeds) if (f.display.followsCamera) follows = true
        if (!overlay.wanted && !follows) return
        val routes = engine.gyroRoutes()
        val gs = engine.gyroSettings
        if (overlay.wanted) {
            val deg = GyroDisplayFeed.cameraDegrees(dx, dy, routes, gs, cameraDeg)
            overlay.camera(deg[0], deg[1], deg[2])
        }
        if (follows) for (f in feeds) f.camera(dx, dy, routes, gs)
    }

    /** The routes and gyro settings [cameraMapNow] was made from, and its value (gyro thread). */
    private var cameraMapRoutes: List<Mapping>? = null
    private var cameraMapGyro: GyroSettings? = null
    private var cameraMapValue = GyroDisplayFeed.DEFAULT_CAMERA_MAP

    /** Which gyro axes move the mouse sideways and up and down now ([GyroDisplayFeed.cameraMapOf]), made again only when they change. */
    private fun cameraMapNow(fetched: List<Mapping>? = null): Int {
        val routes = fetched ?: engine.gyroRoutes()
        val gs = engine.gyroSettings
        if (routes !== cameraMapRoutes || gs !== cameraMapGyro) {
            cameraMapRoutes = routes
            cameraMapGyro = gs
            cameraMapValue = GyroDisplayFeed.cameraMapOf(routes, gs)
        }
        return cameraMapValue
    }

    /**
     * Feeds one bias-corrected gyro sample to the gyro displays and the parallax edge: [m] as they
     * show it ([displayMotion]) and [cam] as the gyro mouse measures the turn, for what follows the
     * camera; [real] in World or Player space; [axes] move the mouse now; [routes] the gyro routes
     * this sample already fetched, if any; [sentDx], [sentDy] the mouse counts the live gyro sent
     * with this sample, which turn what follows the camera by the counts ([GyroDisplay.turnsByCounts]).
     */
    private fun feedVisuals(
        v: TouchVisuals, feeds: Array<GyroDisplayFeed>, m: GyroMouse.Motion, cam: GyroMouse.Motion, real: Boolean, dt: Float, axes: Int,
        routes: List<Mapping>? = null, sentDx: Int = 0, sentDy: Int = 0,
    ) {
        val ratchets = if (inputAllowed) engine.ratchetsHeld else 0
        val pressed = ratchets and poseRatchets.inv() != 0
        poseRatchets = ratchets
        gyroLiveAxes = axes
        val gs = if (axes != 0) engine.gyroSettings else null
        val map = if (axes != 0) cameraMapNow(routes) else 0
        val out = engine.lastOutput
        val counts = axes != 0 && (sentDx != 0 || sentDy != 0)
        for (f in feeds) {
            if (map != 0) f.cameraMap = map
            val d = f.display
            f.firing = d.kind == com.oleroma.gyrophone.core.model.GyroDisplayKind.LASER &&
                inputAllowed && com.oleroma.gyrophone.core.engine.LaserFire.held(d.laserFire, out)
            // Every display turning by the counts slows while aiming (Aim sens); the pointer also changes its look.
            f.aiming = (d.kind == com.oleroma.gyrophone.core.model.GyroDisplayKind.LASER || d.turnsByCounts) &&
                inputAllowed && com.oleroma.gyrophone.core.engine.LaserFire.held(d.laserAim, out)
            f.realWorld = real
            val c = if (d.isTrackball || d.followsCamera) cam else m
            f.feed(c.yaw, c.pitch, c.roll, dt, axes, pressed, ratchets != 0, gs)
            // The live gyro's counts, as the game gets them (its glide with every axis off comes through [drainCamera]).
            if (counts && d.turnsByCounts && gs != null) f.camera(sentDx, sentDy, routes ?: engine.gyroRoutes(), gs)
        }
        if (dt == 0f || !v.gyroEdge) return
        if (v.gyroEdgeTilt) worldPose.fuse(m.yaw, m.pitch, m.roll, dt, GyroDisplayFeed.HEADING_EASE_S)
        else gyroSway.update(m.yaw, m.pitch, m.roll, dt, v.gyroEdgeSpringMs / 1000f)
    }

    /**
     * The last sample went to the PC ([com.oleroma.gyrophone.core.net.PcGyroFeed.active]): the PC
     * runs the gyro math, so the phone neither routes it nor shows it. Gyro thread only.
     */
    private var pcGyroRouting = false

    /** The gyro settings the PC overlay's camera gains ([com.oleroma.gyrophone.core.net.OverlayFeed.rws]) were sent for. Gyro thread only. */
    private var overlayRwsFor: GyroSettings? = null

    /** The gyro deflects game pad axes now ([MappingEngine.setGyroAxes]): they go back to rest when it stops. */
    private var gyroPadSet = false

    private fun clearGyroPad() {
        engine.setGyroAxes(FloatArray(GamepadAxis.entries.size))
        gyroPadSet = false
    }

    /**
     * "Use PC controller for gyro ratchet" with a PC that runs the gyro: one bias-corrected sample
     * ([m], in deg/s turned for the screen and the base orientation, about the phone's own axes;
     * sensor time [ts]) with the world's [up] (null: not followed now) goes to [pc], which measures it in each axis's gyro space,
     * with the phone's own gyro axes [axes] and the gyro settings in effect now, while the gyro may
     * move ([allowed] and not "Gyro off"); otherwise [pc] is told it is still. The phone adds no
     * gyro motion itself: entering this, its gyro mouse motion and stick deflection are cleared once.
     */
    private var pcHeldFor: List<Pair<Int, GyroSettings>>? = null
    private var pcHeldRoutes: List<Mapping>? = null

    private fun pcGyroSample(pc: PcGyroFeed, allowed: Boolean, axes: Int, m: GyroMouse.Motion, up: FloatArray?, dt: Float, ts: Long) {
        if (!pcGyroRouting) {
            pcGyroRouting = true
            gyroMouse.reset()
            if (gyroPadSet) clearGyroPad()
        }
        val gs = engine.gyroSettings
        if (!allowed || gs.mode == GyroMode.SENSOR_OFF) {
            // Wake the sender (engine.onChange) so MAY_MOVE going off goes out now, not at the keepalive.
            if (pc.still()) engine.onChange?.run()
            return
        }
        val routes = engine.gyroRoutes()
        val cfg = gyroMouse.config(gs, routes)
        // The PC controller's buttons with their own settings while held: made again only when they or the routes change.
        val held = engine.pcHeldGyro
        if (held !== pcHeldFor || routes !== pcHeldRoutes) {
            pcHeldFor = held; pcHeldRoutes = routes
            pc.held = held.map { (place, s) -> place to GyroMath.Config.of(s, routes) }
            engine.onChange?.run()
        }
        // Sensor time is elapsed realtime on current phones (the clock PING and the clock offset use);
        // a sensor on another clock gets the time it arrived instead.
        val now = WifiPump.phoneUs()
        val sampleUs = (ts / 1000).takeIf { abs(it - now) < SENSOR_CLOCK_SLACK_US } ?: now
        // One lock: the next tail never has this sample with the settings before it.
        synchronized(pc.lock) {
            pc.setConfig(cfg, _gyroTightening.value, _gyroSmoothing.value)
            pc.add(m.yaw, m.pitch, m.roll, dt, axes, sampleUs, up)
        }
        // Nothing else changes in the engine for a sample here, so wake the sender for it: the tail
        // holds only the last few samples, and a sender waiting for the keepalive would skip most.
        engine.onChange?.run()
    }

    // The acceleration graphs' live line: turning speed (deg/s, smoothed over ~40 ms) of the whole
    // phone and of yaw, pitch and roll (by MotionAxis ordinal), in the workspace's gyro space.
    private val liveRates = FloatArray(4)

    /** The highest of [liveRates] since [resetGyroPeak] (each axis, then the whole phone): a curve frame's max line. */
    private val livePeaks = FloatArray(4)
    @Volatile private var liveRatesNs = 0L

    /** An acceleration graph is shown: the gyro thread keeps [liveGyroSpeed] up to date until [unwatchAccel]. */
    fun watchAccel() { accelWatchers.incrementAndGet(); main.post { updateGyro() } }
    fun unwatchAccel() { accelWatchers.decrementAndGet(); main.post { updateGyro() } }

    /**
     * The turning speed now (deg/s): the whole phone's ([axis] null) or one axis's, or null when no
     * gyro sample came lately (the sensor is off, or nothing watches).
     */
    fun liveGyroSpeed(axis: MotionAxis?): Float? {
        if (System.nanoTime() - liveRatesNs > 250_000_000L) return null
        return liveRates[if (axis == null || axis == MotionAxis.NONE) 3 else axis.ordinal]
    }

    /** The highest turning speed (deg/s) since [resetGyroPeak], as [liveGyroSpeed] reads it. */
    fun liveGyroPeak(axis: MotionAxis?): Float = livePeaks[if (axis == null || axis == MotionAxis.NONE) 3 else axis.ordinal]

    /** Starts the highest speeds again (a curve frame shown in play). */
    fun resetGyroPeak() = livePeaks.fill(0f)

    private fun liveSpeed(yaw: Float, pitch: Float, roll: Float, dt: Float, @Suppress("UNUSED_PARAMETER") ts: Long) {
        val k = if (dt <= 0f) 1f else (dt / 0.04f).coerceAtMost(1f)
        val r = liveRates
        r[0] += k * (abs(yaw) - r[0])
        r[1] += k * (abs(pitch) - r[1])
        r[2] += k * (abs(roll) - r[2])
        r[3] += k * (sqrt(yaw * yaw + pitch * pitch + roll * roll) - r[3])
        val p = livePeaks
        for (i in 0 until 4) if (r[i] > p[i]) p[i] = r[i]
        liveRatesNs = System.nanoTime()
    }

    private fun onGyroSample(source: GyroSource, x: Float, y: Float, z: Float, ts: Long) {
        gyroSamples++
        // The workspace's gyro settings, read once for the whole sample.
        val wsGyro = workspaceGyro()
        syncYawAxis(wsGyro)
        val dt = if (lastGyroTs == 0L) 0f else ((ts - lastGyroTs) / 1e9f).coerceIn(0f, 0.05f)
        lastGyroTs = ts
        debug.trace?.let { t ->
            t.gyroSample()
            // Diagnostics only: the sample's age by the sensor's own time (elapsed realtime on current phones).
            t.gyroTiming.sample(android.os.SystemClock.elapsedRealtimeNanos() - ts, System.nanoTime())
        }
        calibration?.let { cal ->
            when (val r = cal.add(x, y, z, ts)) {
                null -> Unit
                is GyroCalibration.Result.Done -> {
                    calibration = null; setBias(r.x, r.y, r.z); main.post { updateGyro() }
                    popupDone("Calibrated: removes %.2f°/s drift".format(Math.toDegrees(maxOf(abs(r.x), abs(r.y), abs(r.z)).toDouble())))
                }

                GyroCalibration.Result.Moved -> {
                    calibration = null; _calibration.value = CalibrationState.Moved; main.post { updateGyro() }
                    popupDone("The phone moved. Lay it still and try again.")
                }
            }
        }
        restDrift?.let { r -> if (calibration == null && r.add(x, y, z, ts)) restMeasured(r.x, r.y, r.z) }
        val bx = x - biasX; val by = y - biasY; val bz = z - biasZ
        val allowed = inputAllowed && !measuring
        val axes = if (allowed) engine.gyroAxes else 0
        val active = axes != 0
        val v = vis
        // Covered displays and edge are not fed.
        val covered = visualsCovered
        val feeds = gyroFeeds
        val pc = wifi.pcGyro
        val pcMode = pc.active
        val overlay = wifi.overlay
        val overlayOn = overlay.wanted && !measuring
        val space = wsGyro.gyroSpace
        val real = space != GyroSpace.LOCAL
        // The settings in effect (a layer's or a held button's included): each gyro card's own space.
        val gsNow = engine.gyroSettings
        val mapReal = real || gsNow.anySpaced
        // The pose follows gravity whenever some card may need it.
        val poseOn = mapReal || cardsSpaced()
        // The sample turned once for everything below: about the screen's own axes, in the
        // workspace's base orientation (as [GyroMouse.motion]), and as the displays show it ([displayMotion]).
        val screen = gyroMouse.screenMotion(bx, by, bz)
        val local = gyroMouse.withYawAxis(screen, wsGyro.yawAxis, wsGyro.gripPitch)
        val shown = if (real) screen else local
        // Stats, while it collects: four numbers into a ready-made ring.
        stats.recorder?.gyro(ts, local.yaw, local.pitch, active)
        val visuals = !pcMode && !covered && (v.gyroEdge || feeds.isNotEmpty())
        // What follows the camera turns as the gyro mouse measures the turn (the pose before this sample).
        val cam = if (real && (visuals || (overlayOn && active && dt > 0f))) gyroMouse.inSpace(local, space, upNow) else local
        // World and player space read the phone's pose against gravity.
        if (poseOn) {
            // Followed about the screen's own axes, so a new base orientation doesn't make it wrong; read in it.
            gravityPose.rotate(screen.yaw, screen.pitch, screen.roll, dt)
            gravityPose.up(upNow)
            gyroMouse.turnUp(upNow, wsGyro.yawAxis, wsGyro.gripPitch)
            gravityPoseUsed = true
        } else if (gravityPoseUsed) {
            // Not followed in local space: switched back, it starts again from gravity.
            gravityPose.reset()
            gravityPoseUsed = false
        }
        // The input first: the gyro's mouse motion and pad axes, tilt and the DS4 motion reach the
        // engine before any display or overlay work, so the sender takes this sample as soon as it can.
        // The turn with each axis in its card's space, against the pose this sample left.
        val spaced = if (mapReal && accelWatchers.get() > 0) gyroMouse.inSpaces(local, gsNow, upNow) else local
        var sentDx = 0; var sentDy = 0
        var routesNow: List<Mapping>? = null
        if (pcMode) {
            // The PC measures each axis in its space itself (a PC controller button's own included), against this up.
            pcGyroSample(pc, allowed, axes, local, if (poseOn) upNow else null, dt, ts)
        } else {
            pcGyroRouting = false
            // An axis a ratchet just turned off may glide on (inertia) while the others are off.
            if (active || (allowed && gyroMouse.coasting)) {
                // A layer in use may set gyro settings of its own.
                val gs = engine.gyroSettings
                if (gs !== gyroMouse.settings) gyroMouse.settings = gs
                val routes = engine.gyroRoutes()
                routesNow = routes
                val r = gyroMouse.route(if (mapReal) gyroMouse.inSpaces(local, gs, upNow) else local, dt, routes, axes)
                if (r.dx != 0 || r.dy != 0 || r.wheel != 0 || r.hwheel != 0) engine.addMouseMotion(r.dx, r.dy, r.wheel, r.hwheel, fromGyro = active)
                // A source being stopped (stopGyro) leaves the stick at rest.
                synchronized(sensorStopLock) { if (gyro === source) { engine.setGyroAxes(r.pad); gyroPadSet = true } }
                sentDx = r.dx; sentDy = r.dy
            } else {
                gyroMouse.reset()
                if (gyroPadSet) clearGyroPad()
            }
        }
        // Tilt turns with the gyro between accelerometer samples: quick, and steady when the screen is tapped.
        if (accel != null && engine.motionMapped) {
            tiltShake.gyro(bx, by, bz, ts)
            synchronized(sensorStopLock) { if (accel != null && inputAllowed) engine.setTilt(tiltShake.x, tiltShake.y) }
        }
        // The PC's DualShock 4 gyro: every sample as measured (bias removed), in deg/s about the
        // screen's right, up and toward-the-player axes, sent at once.
        val motion = wifi.motion
        if (motion.wanted) {
            if (allowed) {
                val p = padGyro
                PadGyro.map(wsGyro, local.yaw, local.pitch, local.roll, p)
                motion.add(p[0], p[1], p[2], ts / 1000)
                engine.onChange?.run()
            } else if (motion.still()) engine.onChange?.run()
        }
        // Then what only shows the sample, starting with the other camera moves since the last.
        drainCamera()
        // With the PC doing the gyro math the phone's gyro displays are off: what moves is the PC's to say.
        if (pcMode) gyroLiveAxes = 0
        else if (visuals) feedVisuals(v, feeds, shown, cam, real, dt, axes, routesNow, sentDx, sentDy)
        if (!pcMode && !covered && feeds.isNotEmpty() && v.restFade.on) {
            restDetector.settings = v.restFade
            restDetector.gyro(shown.yaw, shown.pitch, shown.roll, dt, System.nanoTime())
        }
        if (overlayOn) {
            // The PC's phone overlay turns its pose from these, with its own settings: in World and
            // Player space the phone's real pose, and what follows the camera gets the gyro mouse's turn.
            overlay.realWorld = real
            overlay.gyro(shown.yaw, shown.pitch, shown.roll, dt, axes, inputAllowed && engine.ratchetsHeld != 0)
            if (real && active && dt > 0f) {
                fun on(a: MotionAxis) = axes and MappingEngine.gyroBit(a) != 0
                overlay.camera(
                    if (on(MotionAxis.YAW)) cam.yaw * dt else 0f, if (on(MotionAxis.PITCH)) cam.pitch * dt else 0f,
                    if (on(MotionAxis.ROLL)) cam.roll * dt else 0f,
                )
            }
            overlay.gyroActive = active
            overlay.cameraMap = cameraMapNow(routesNow)
            // The game's camera degrees per phone degree change only with the settings in effect.
            val gs = engine.gyroSettings
            if (gs !== overlayRwsFor) {
                overlayRwsFor = gs
                overlay.rws(
                    gs.rwsOf(gs.sensitivityOf(MotionAxis.YAW)) ?: 0f, gs.rwsOf(gs.sensitivityOf(MotionAxis.PITCH)) ?: 0f,
                    gs.rwsOf(gs.sensitivityOf(MotionAxis.ROLL)) ?: 0f,
                )
            }
        }
        if (accelWatchers.get() > 0) liveSpeed(spaced.yaw, spaced.pitch, spaced.roll, dt, ts)
        if (!pcMode) {
            val timing = ratchetTiming
            if (timing.enabled) {
                // The sensor's clock (boot time) into the input events' (System.nanoTime).
                val sampleNs = ts - (SystemClock.elapsedRealtimeNanos() - System.nanoTime())
                timing.sample(sampleNs, local.yaw, local.pitch, sentDx, sentDy, allowed && engine.ratchetsHeld != 0, gsNow.gameCountsPer360)
            }
        }
        if (rateWindow.add(ts)) {
            _gyroInfo.value = _gyroInfo.value.copy(rateHz = rateWindow.rateHz, active = active)
            // Sources are switched on the gyro thread, never from the sampling thread itself.
            if (rateWindow.capped && source is DirectChannelGyroSource) {
                val hz = rateWindow.rateHz
                gyroControl.post { onDirectCapped(source, hz) }
            }
        }
    }
}
