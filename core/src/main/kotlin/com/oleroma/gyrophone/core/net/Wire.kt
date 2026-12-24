package com.oleroma.gyrophone.core.net

/**
 * Constants of the GyroPhone Wi-Fi wire protocol v1. Every value here must match `Wire.cs` in the
 * Windows companion; the golden vectors in `protocol/v1/wire-v1.json` pin both sides.
 */
object Wire {
    const val PORT = 47800
    const val VERSION = 1
    const val MAGIC0: Byte = 0x47 // 'G'
    const val MAGIC1: Byte = 0x50 // 'P'
    const val HEADER = 12
    const val GCM_TAG = 16
    const val HELLO_MAC = 16
    /** The largest datagram: a sealed STATE_GYRO ([STATE_GYRO_PLAIN]) with room to spare. */
    const val MAX_DATAGRAM = 512

    const val DISCOVER_SIZE = 64
    const val ANNOUNCE_SIZE = 64
    const val PAIR_START_SIZE = 160
    const val PAIR_HOST_SIZE = 145
    const val PAIR_REVEAL_SIZE = 48
    const val PAIR_ACK_SIZE = 17
    const val PAIR_CONFIRM_SIZE = 64
    const val PAIR_DONE_SIZE = 49
    const val HELLO_SIZE = 68
    const val WELCOME_SIZE = 80
    const val ERROR_SIZE = 16
    /** QR code pairing: the phone sends its key, MACed with the QR's one-time token. */
    const val KEY_ENROLL_SIZE = 137
    const val KEY_ENROLL_ACK_SIZE = 41

    const val STATE_PLAIN = 66
    /** STATE_HIRES: STATE with the wheel total in 1/120 notch, plus a horizontal wheel total. */
    const val STATE_HIRES_PLAIN = 70
    /** STATE_GYRO: STATE_HIRES plus the raw gyro samples and the gyro settings for the PC ([PcGyroFeed.encodeTail]). */
    const val STATE_GYRO_PLAIN = STATE_HIRES_PLAIN + PcGyroFeed.TAIL_SIZE
    /** PAD_GYRO: the controller buttons that ratchet or toggle the gyro ([PcGyroFeed.encodeButtons]). */
    const val PAD_GYRO_PLAIN = 4 + PcGyroFeed.MAX_BUTTONS * 2
    /** PAD_GYRO_SET: u8 place, u8 0, then a config block ([PcGyroFeed.CONFIG_SIZE]). */
    const val PAD_GYRO_SET_PLAIN = 2 + PcGyroFeed.CONFIG_SIZE
    const val PING_PLAIN = 8
    const val LINK_INFO_PLAIN = 22
    const val BYE_PLAIN = 4
    const val PONG_PLAIN = 24
    const val HOST_STATUS_PLAIN = 23
    const val RUMBLE_PLAIN = 4
    /** KEY_LABELS: u32 layout id, then a u16 character per [KeyLabels.USAGES] key. */
    val KEY_LABELS_PLAIN = 4 + 2 * KeyLabels.USAGES.size
    const val FOREGROUND_PLAIN = 66
    /** OVERLAY: the phone's pose, touches and presses for the PC's phone overlay ([OverlayFeed]). */
    const val OVERLAY_PLAIN = 152
    /** OVERLAY_LAYOUT: one piece of the layout the overlay draws on the phone's screen. */
    const val OVERLAY_LAYOUT_PLAIN = 200
    /** OVERLAY_SAMPLES: each gyro sample's turn in the OVERLAY that follows ([OverlayFeed.encodeSamples]). */
    const val OVERLAY_SAMPLES_PLAIN = 264
    /** OVERLAY_FRAMES: one piece of what the pad shows over its buttons ([OverlayFeed.encodeFrames]), as OVERLAY_LAYOUT's. */
    const val OVERLAY_FRAMES_PLAIN = OVERLAY_LAYOUT_PLAIN
    /** MOTION: the phone's raw gyro and accelerometer samples for the PC's DualShock 4 or DualSense ([MotionFeed]). */
    const val MOTION_PLAIN = MotionFeed.SIZE
    /** PRESS_TIME: u32 STATE time, u32 input event time (both low 32 bits of the phone's elapsed-realtime µs). */
    const val PRESS_TIME_PLAIN = 8
    /**
     * PHONE_STATS: u32 time, u16 states, packets, failed, slow sends, u32 send total µs, send max µs, wake late max µs,
     * STATE gap max µs, phone tx packets; then (from 32) i32 best round trip µs, typical round trip µs, clock drift ppb,
     * u16 pings; the setup: u8 battery %, flags, i16 battery temperature (0.1 °C), u8 thermal status, Wi-Fi standard,
     * u16 USB network adapter vendor, product, Wi-Fi channel width MHz; 6 reserved bytes ([PhoneStats]).
     */
    const val PHONE_STATS_PLAIN = 64
    /** TEST_MODE: u8 [TestModeFlags], 3 reserved bytes. */
    const val TEST_MODE_PLAIN = 4
    /** CAPTURE: u8 [CaptureFlags], 3 reserved bytes. */
    const val CAPTURE_PLAIN = 4
    /** CAPTURED: u8 count, u8 0, then [CAPTURED_MAX] × 4 bytes (kind u8, arg i8, code u16), unused ones zero. */
    const val CAPTURED_PLAIN = 64
    const val CAPTURED_MAX = 15
    /** The phone resends CAPTURE this often while its "Press a key" screen is open; the PC stops after [CAPTURE_TIMEOUT_MS] without one. */
    const val CAPTURE_RESEND_MS = 1000
    const val CAPTURE_TIMEOUT_MS = 3000

    /** Sealed packet size for a plaintext of [plain] bytes. */
    fun sealedSize(plain: Int): Int = HEADER + plain + GCM_TAG

    val RATES_HZ = listOf(250, 500, 1000)
    const val DEFAULT_RATE_HZ = 1000
    const val KEEPALIVE_MS = 20
    val REPEAT_OFFSETS_MS = listOf(2, 6)
    const val RELEASE_TIMEOUT_MS = 250
    const val SESSION_TIMEOUT_MS = 10_000
    const val PENDING_SESSION_MS = 2000
    const val WATCHDOG_TICK_MS = 50
    const val PING_INTERVAL_MS = 1000
    const val STATUS_INTERVAL_MS = 1000
    const val HOST_SILENT_MS = 3000
    /** HELLO retries for one nP; after the last entry they continue every [HELLO_RETRY_LATER_MS]. */
    val HELLO_RETRY_MS = listOf(0, 100, 200, 400, 800)
    const val HELLO_RETRY_LATER_MS = 1000
    const val DISCOVERY_FALLBACK_MS = 500
    const val DISCOVER_INTERVAL_MS = 1000
    const val HOST_EXPIRY_MS = 3000
    const val PAIRING_WINDOW_S = 120
    const val PAIR_RETX_MS = 250
    const val PAIR_CONFIRM_RETX_MS = 500
    const val PAIR_COOLDOWN_MS = 5000
    const val PAIR_MAX_FAILS = 3
    const val PAIR_USER_TIMEOUT_S = 60
    /** How long a QR code shown by the PC stays valid. */
    const val QR_PAIRING_S = 300
    const val QR_TOKEN_SIZE = 16
    const val QR_RETX_MS = 250
    /** The phone gives up a QR enrolment that got no answer after this long. */
    const val QR_GIVE_UP_MS = 10_000
    const val MAX_MOUSE_DELTA = 16384
    const val MAX_WHEEL_DELTA = 64
    /** [MAX_WHEEL_DELTA] in STATE_HIRES units (1/120 notch). */
    const val MAX_WHEEL_DELTA_HIRES = MAX_WHEEL_DELTA * 120
    /** P->H seq at which the phone runs a new HELLO (unsigned, so compare as Long). */
    const val REKEY_SEQ = 0xF0000000L
    const val ERROR_RATE_PER_IP = 10
    const val ERROR_RATE_GLOBAL = 50
    /** CS6 -> 802.11 UP6 -> WMM AC_VO. */
    const val DSCP_TRAFFIC_CLASS = 0xC0

    /** Nonce direction words of sealed packets. */
    const val DIR_P2H = 1
    const val DIR_H2P = 2

    const val ID_SIZE = 16
    const val NONCE_SIZE = 16
    const val PUBLIC_KEY_SIZE = 65
    const val HASH_SIZE = 32
    /** [KeyPairing.keyId]: the first 8 bytes of SHA-256 of a static public key. */
    const val KEY_ID_SIZE = 8
    const val ANNOUNCE_NAME_MAX = 29
    const val PAIR_NAME_MAX = 31
    const val FOREGROUND_EXE_MAX = 64

    /** Exact datagram size of [type], or -1 if the type is unknown. */
    fun sizeOf(type: Int): Int = when (type) {
        PacketType.DISCOVER -> DISCOVER_SIZE
        PacketType.ANNOUNCE -> ANNOUNCE_SIZE
        PacketType.PAIR_START -> PAIR_START_SIZE
        PacketType.PAIR_HOST -> PAIR_HOST_SIZE
        PacketType.PAIR_REVEAL -> PAIR_REVEAL_SIZE
        PacketType.PAIR_ACK -> PAIR_ACK_SIZE
        PacketType.PAIR_CONFIRM -> PAIR_CONFIRM_SIZE
        PacketType.PAIR_DONE -> PAIR_DONE_SIZE
        PacketType.HELLO -> HELLO_SIZE
        PacketType.WELCOME -> WELCOME_SIZE
        PacketType.ERROR -> ERROR_SIZE
        PacketType.KEY_ENROLL -> KEY_ENROLL_SIZE
        PacketType.KEY_ENROLL_ACK -> KEY_ENROLL_ACK_SIZE
        else -> plainSizeOf(type).let { if (it < 0) -1 else sealedSize(it) }
    }

    /** Plaintext size of a sealed [type], or -1 if it is not a sealed type. */
    fun plainSizeOf(type: Int): Int = when (type) {
        PacketType.STATE -> STATE_PLAIN
        PacketType.STATE_HIRES -> STATE_HIRES_PLAIN
        PacketType.STATE_GYRO -> STATE_GYRO_PLAIN
        PacketType.PAD_GYRO -> PAD_GYRO_PLAIN
        PacketType.PAD_GYRO_SET -> PAD_GYRO_SET_PLAIN
        PacketType.PING -> PING_PLAIN
        PacketType.LINK_INFO -> LINK_INFO_PLAIN
        PacketType.BYE -> BYE_PLAIN
        PacketType.PONG -> PONG_PLAIN
        PacketType.HOST_STATUS -> HOST_STATUS_PLAIN
        PacketType.RUMBLE -> RUMBLE_PLAIN
        PacketType.KEY_LABELS -> KEY_LABELS_PLAIN
        PacketType.FOREGROUND -> FOREGROUND_PLAIN
        PacketType.OVERLAY -> OVERLAY_PLAIN
        PacketType.OVERLAY_LAYOUT -> OVERLAY_LAYOUT_PLAIN
        PacketType.OVERLAY_SAMPLES -> OVERLAY_SAMPLES_PLAIN
        PacketType.OVERLAY_FRAMES -> OVERLAY_FRAMES_PLAIN
        PacketType.MOTION -> MOTION_PLAIN
        PacketType.PRESS_TIME -> PRESS_TIME_PLAIN
        PacketType.PHONE_STATS -> PHONE_STATS_PLAIN
        PacketType.TEST_MODE -> TEST_MODE_PLAIN
        PacketType.CAPTURE -> CAPTURE_PLAIN
        PacketType.CAPTURED -> CAPTURED_PLAIN
        PacketType.HOST_BYE -> BYE_PLAIN
        else -> -1
    }
}

object PacketType {
    const val DISCOVER = 0x01
    const val ANNOUNCE = 0x02
    const val PAIR_START = 0x03
    const val PAIR_HOST = 0x04
    const val PAIR_REVEAL = 0x05
    const val PAIR_ACK = 0x06
    const val PAIR_CONFIRM = 0x07
    const val PAIR_DONE = 0x08
    /** Phone to PC: this phone's key, for the PC whose QR code it scanned. */
    const val KEY_ENROLL = 0x09
    const val KEY_ENROLL_ACK = 0x0A
    const val HELLO = 0x10
    const val WELCOME = 0x11
    const val STATE = 0x20
    const val PING = 0x21
    const val LINK_INFO = 0x22
    /** Sent instead of STATE when WELCOME has [HostFlags.HIRES_WHEEL]. */
    const val STATE_HIRES = 0x23
    /** Sent only while HOST_STATUS has [HostStatusFlags.OVERLAY]: pose, touches, presses. */
    const val OVERLAY = 0x24
    /** Sent only while HOST_STATUS has [HostStatusFlags.OVERLAY]: the layout, in pieces. */
    const val OVERLAY_LAYOUT = 0x25
    /** Sent instead of STATE_HIRES while "Use PC controller for gyro ratchet" is on and WELCOME has [HostFlags.PC_GYRO]: the PC runs the gyro. */
    const val STATE_GYRO = 0x26
    /** Sent once a second (and on change) to a host with [HostFlags.PC_GYRO]: the controller's gyro buttons. */
    const val PAD_GYRO = 0x27
    /** With PAD_GYRO, per PC controller button with gyro settings of its own while held: those settings ([PcGyroFeed.encodeHeld]). */
    const val PAD_GYRO_SET = 0x28
    /** Sent while WELCOME has [HostFlags.MOTION] and HOST_STATUS says the PC's pad is a plugged DualShock 4 or DualSense: raw motion for its gyro ([MotionFeed]). */
    const val MOTION = 0x29
    /** Sent while TEST_MODE has [TestModeFlags.PRESS_TIMES], after the STATE that first carries a press or release: when the phone saw that input ([PressTime]). */
    const val PRESS_TIME = 0x2A
    /** About once a second while the "Press a key" screen is open, and when it closes ([CaptureListen]): the PC then sends CAPTURED. */
    const val CAPTURE = 0x2B
    /** Sent just before each OVERLAY while HOST_STATUS has [HostStatusFlags2.OVERLAY_SAMPLES]: each gyro sample's turn in it. */
    const val OVERLAY_SAMPLES = 0x2C
    /** Once a second while TEST_MODE has [TestModeFlags.PHONE_STATS] (a Performance record runs): the phone's side of the link ([PhoneStats]). */
    const val PHONE_STATS = 0x2D
    /** Sent while HOST_STATUS has [HostStatusFlags.OVERLAY], when they change and every second: the pad's button frames and bars, in pieces. Older PCs drop it. */
    const val OVERLAY_FRAMES = 0x2E
    const val BYE = 0x2F
    const val PONG = 0x30
    const val HOST_STATUS = 0x31
    const val RUMBLE = 0x32
    const val FOREGROUND = 0x33
    /** Once a second with HOST_STATUS: what each character key types on the PC's keyboard layout ([KeyLabels]). */
    const val KEY_LABELS = 0x34
    /** With every HOST_STATUS and on change: the PC's latency tests the phone takes part in ([TestModeFlags]). Older phones drop it. */
    const val TEST_MODE = 0x35
    /** While CAPTURE is on: what is held on the PC's keyboard, mouse and controller ([PcPresses]), on change and every 200 ms. Older phones drop it. */
    const val CAPTURED = 0x37
    const val HOST_BYE = 0x3F
    const val ERROR = 0x7F

    /** Sealed (AES-GCM) session packets are types 0x20..0x3F. */
    fun isSealed(type: Int): Boolean = type in 0x20..0x3F

    /** Phone-to-host sealed types are 0x20..0x2F, host-to-phone 0x30..0x3F. */
    fun isPhoneToHost(type: Int): Boolean = type in 0x20..0x2F
}

/** DISCOVER flags. */
object DiscoverFlags {
    const val WANT_PAIRING = 1
}

/** ANNOUNCE flags. */
object AnnounceFlags {
    const val PAIRING_OPEN = 1
    const val VIGEM_OK = 2
    const val PAIRED_WITH_YOU = 4
    const val BUSY = 8
    /** DISCOVER's hostKeyId is this PC's key (key file pairing). */
    const val KEY_MATCH = 16
    /** DISCOVER's phoneKeyId is in this PC's authorized_phones folder. */
    const val KNOWS_YOUR_KEY = 32
}

/** PAIR_ACK status. */
object AckStatus {
    const val OK = 0
    const val BAD_COMMIT = 1
    const val CLOSED = 2
    const val BUSY = 3
    const val COOLDOWN = 4
    const val UNKNOWN_ATTEMPT = 5
}

/** PAIR_DONE status. */
object DoneStatus {
    const val ACCEPTED = 0
    const val DENIED = 1
    const val TIMEOUT = 2
    const val BAD_CONFIRM = 3
    const val PENDING = 4
}

/** KEY_ENROLL_ACK status. */
object EnrollStatus {
    const val OK = 0
    /** No QR code with that token is open (closed, expired or never shown). Not MACed. */
    const val EXPIRED = 1
    /** Another phone already used this QR code. */
    const val USED = 2
    /** The PC has no key of its own. Not MACed. */
    const val NO_KEY = 3
}

/** HELLO caps. */
object Caps {
    const val RUMBLE = 1
    const val FOREGROUND = 2
}

/** WELCOME / HOST_STATUS output mode. */
object OutputMode {
    const val NONE = 0
    const val XBOX360 = 1
    const val DUALSHOCK4 = 2
    /** The companion's own driver's DualSense (driver/): the DualShock 4's buttons, sticks and motion. */
    const val DUALSENSE = 3

    /** The pad has a gyro and accelerometer, so it takes MOTION. */
    fun takesMotion(mode: Int): Boolean = mode == DUALSHOCK4 || mode == DUALSENSE
}

/** WELCOME hostFlags. */
object HostFlags {
    const val VIGEM_OK = 1
    const val FOREGROUND_SUPPORTED = 2
    /** The host accepts STATE_HIRES (smooth vertical and horizontal wheel). */
    const val HIRES_WHEEL = 4
    /**
     * The host takes STATE_GYRO and PAD_GYRO and runs the gyro math on the phone's raw samples, so a
     * controller plugged into it can ratchet the gyro. Bit 8 (the old share-based gate) is no longer used.
     */
    const val PC_GYRO = 16
    /** The host takes MOTION: while its pad is a DualShock 4 or DualSense, the phone sends its raw motion for the pad's gyro and accelerometer. */
    const val MOTION = 32
}

/** STATE flags. */
object StateFlags {
    const val GYRO_ACTIVE = 1
    const val REPEAT = 2
    const val KEEPALIVE = 4

    /** A Link test packet: fake input the PC counts but never injects. */
    const val LINK_TEST = 8

    /** Controls for games: the PC hands the buttons and sticks to its cemuhook server and keeps its pad at rest. */
    const val LOCAL_PAD = 16
}

/** LINK_INFO flags. */
object LinkInfoFlags {
    const val LOW_LATENCY_LOCK_HELD = 1

    /** The phone sends over USB tethering (the Wi-Fi fields are then not this link's). */
    const val USB = 2

    /** With [USB]: the cable runs in accessory mode (direct USB), not tethering. */
    const val USB_DIRECT = 4

    /** Diagnostics is on in the phone: the companion's switch follows it when it changes. */
    const val DEBUG_TRACE = 8

    /** With [DEBUG_TRACE]: a 3-bit counter; the PC saves its Diagnostics when it changes (a Save on the phone). */
    const val DEBUG_SAVE_MASK = 0x70
    const val DEBUG_SAVE_SHIFT = 4

    /** The phone sends over a wired Ethernet adapter (the Wi-Fi fields are then not this link's). */
    const val ETHERNET = 0x80

    fun debugSave(counter: Int): Int = (counter and 7) shl DEBUG_SAVE_SHIFT
}

/** HOST_STATUS's second flags byte (byte 22). */
object HostStatusFlags2 {
    /** "Use the phone over the USB cable" is on in the companion: the phone tries the cable now. */
    const val USB_DIRECT = 1

    /** The PC reaches the phone through its own Wi-Fi as a client (of a router or the phone's hotspot), not by cable or as the hotspot. */
    const val PC_WIFI = 2
    /** With [PC_WIFI]: the PC's Wi-Fi is on 2.4 GHz. */
    const val PC_WIFI_24 = 4
    /** With [PC_WIFI]: the PC's Wi-Fi signal is weak (below about -70 dBm). */
    const val PC_WIFI_WEAK = 8
    /** The PC runs on battery. */
    const val PC_ON_BATTERY = 16
    /** The PC saves power: energy (battery) saver on, or power mode "Best power efficiency". */
    const val PC_POWER_SAVING = 32
    /**
     * With [HostStatusFlags.OVERLAY]: the PC follows every gyro sample (a pointer that paints or has a Snake): the
     * phone sends OVERLAY_SAMPLES before each OVERLAY. Older PCs never set it; older phones ignore it.
     */
    const val OVERLAY_SAMPLES = 64
    /** Diagnostics is on in the companion: the phone's switch follows it when it changes, and the pad shows its red dot. */
    const val PC_LOGGING = 128
}

/** HOST_STATUS flags. */
object HostStatusFlags {
    const val VIGEM_OK = 1
    const val PAD_PLUGGED = 2
    const val INPUT_PAUSED = 4
    const val ELEVATED_FOREGROUND = 8
    const val NETWORK_PUBLIC = 16
    /** The PC's phone overlay is on: the phone sends OVERLAY and OVERLAY_LAYOUT. */
    const val OVERLAY = 32
    /** With [OVERLAY]: the overlay holds its heading by the compass, so the phone sends magnetometer readings too. */
    const val OVERLAY_COMPASS = 64
    /** With [OVERLAY]: the PC takes OVERLAY's turn, time and camera degrees as running totals ([OverlayFeed.FLAG_TOTALS]). */
    const val OVERLAY_TOTALS = 128
}

/** CAPTURE flags. */
object CaptureFlags {
    /** The "Press a key" screen is open: the PC reads its keyboard, mouse and controller (read-only, never held back). */
    const val ON = 1
}

/** TEST_MODE flags. */
object TestModeFlags {
    /** "Measure buttons" is on: the phone sends PRESS_TIME for each press and release. */
    const val PRESS_TIMES = 1

    // 2 is unused: it was the video latency test's markers, now a separate tool (tools/latency-test).

    /** The PC runs a Link test: the phone sends fake moving input at its full rate, marked [StateFlags.LINK_TEST]. */
    const val LINK_TEST = 4

    /** Diagnostics is on in the companion: the phone measures its side of the link and sends PHONE_STATS once a second. */
    const val PHONE_STATS = 8

    /** With [PHONE_STATS]: a 3-bit counter; the phone saves its Diagnostics when it changes (a Save on the PC). */
    const val DIAG_SAVE_MASK = 0x70
    const val DIAG_SAVE_SHIFT = 4

    /**
     * Not a test: a Keys overlay is open on the PC, so the phone reads its attached pad's keys and sends them with the
     * frames (OVERLAY_FRAMES, [OverlayFeed.keysWanted]) while HOST_STATUS has [HostStatusFlags.OVERLAY]. Older phones ignore it.
     */
    const val OVERLAY_KEYS = 0x80
}

/** BYE reason (phone). */
object ByeReason {
    const val USER = 0
    const val TRANSPORT_SWITCH = 1
    const val SHUTDOWN = 2
    const val REKEY = 3
}

/** HOST_BYE reason. */
object HostByeReason {
    const val EXIT = 0
    const val FORGOTTEN = 1
    const val REPLACED = 2
}

/** ERROR code. */
object ErrorCode {
    const val VERSION = 1
    const val NOT_PAIRED = 2
    const val SESSION_UNKNOWN = 3
}
