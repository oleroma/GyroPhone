package com.oleroma.gyrophone.core.net

/** What the phone offers for a PC it found. */
enum class HostAction {
    /** Key file pairing is ready on both sides. */
    CONNECT_BY_KEY,
    /** Paired by code, and the PC still knows this phone. */
    CONNECT,
    /** Its pairing window is open. */
    PAIR,
    /** The person has to open the pairing window on the PC first. */
    OPEN_PAIRING;

    companion object {
        /** The PC's ANNOUNCE says it has no pairing with this phone any more, though the phone holds one ([paired]). */
        fun forgotPhone(announceFlags: Int, paired: Boolean): Boolean =
            paired && announceFlags and AnnounceFlags.PAIRED_WITH_YOU == 0

        /** A pairing only the phone still holds can't connect: such a PC is offered like a new one. */
        fun of(announceFlags: Int, paired: Boolean, keyStatus: KeyStatus): HostAction {
            val codeWorks = paired && !forgotPhone(announceFlags, paired)
            return when {
                codeWorks -> CONNECT
                keyStatus == KeyStatus.READY -> CONNECT_BY_KEY
                announceFlags and AnnounceFlags.PAIRING_OPEN != 0 -> PAIR
                else -> OPEN_PAIRING
            }
        }
    }
}
