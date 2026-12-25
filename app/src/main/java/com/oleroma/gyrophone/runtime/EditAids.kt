package com.oleroma.gyrophone.runtime

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What a dragged or pinched control is pulled to in edit mode; the menu's Snap pill goes through them in order. */
enum class EditSnap(val label: String) {
    /** Lines, gaps and sizes shared with the other controls and the pad's middle, with guides. */
    GUIDES("Snap: guides"),

    /** The 2 % grid. */
    GRID("Snap: grid"),
    OFF("Snap: off");

    val next: EditSnap get() = entries[(ordinal + 1) % entries.size]
}

/** Edit mode's drawing aids, remembered on this phone. */
class EditAids(private val prefs: SharedPreferences) {
    private val _snap = MutableStateFlow(EditSnap.entries.firstOrNull { it.name == prefs.getString(KEY_SNAP, null) } ?: EditSnap.GUIDES)
    val snap: StateFlow<EditSnap> = _snap

    private val _reach = MutableStateFlow(prefs.getBoolean(KEY_REACH, false))

    /** The thumbs' comfortable arcs show under the controls. */
    val reach: StateFlow<Boolean> = _reach

    fun setSnap(snap: EditSnap) {
        prefs.edit().putString(KEY_SNAP, snap.name).apply()
        _snap.value = snap
    }

    fun setReach(on: Boolean) {
        prefs.edit().putBoolean(KEY_REACH, on).apply()
        _reach.value = on
    }

    private companion object {
        const val KEY_SNAP = "edit_snap"
        const val KEY_REACH = "edit_reach"
    }
}
