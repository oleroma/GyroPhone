package com.oleroma.gyrophone.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oleroma.gyrophone.core.model.ChildOverride
import com.oleroma.gyrophone.core.model.Profile
import com.oleroma.gyrophone.core.model.accentAt
import com.oleroma.gyrophone.runtime.GamepadRuntime

/*
 * A colour per workspace (Workspace.accent): the whole app and the pad take the active workspace's,
 * else the Defaults', else the app's own (App, Colour). GpColor.setAccent is still the one place it goes.
 */

/** The colour of the workspace being edited, while edit mode's draft may differ from what is saved; null outside edit mode. */
private var draftAccent by mutableStateOf<Long?>(null)

/** The colour the app shows now. */
internal fun accentInUse(runtime: GamepadRuntime): Long =
    runtime.activeProfile.value.accentAt(runtime.workspaceIndex.value) ?: runtime.touchVisuals.value.accent

/** Keeps the app in the active workspace's colour. Apart from the page tree, so a profile edit recomposes only this. */
@Composable
internal fun FollowAccent(runtime: GamepadRuntime) {
    val profile by runtime.activeProfile.collectAsStateWithLifecycle()
    val index by runtime.workspaceIndex.collectAsStateWithLifecycle()
    val visuals by runtime.touchVisuals.collectAsStateWithLifecycle()
    val accent = draftAccent ?: profile.accentAt(index) ?: visuals.accent
    LaunchedEffect(accent) { GpColor.setAccent(accent) }
}

/** Shows workspace [index] of edit mode's [draft] in its colour before it is saved; [app] is the app's own. */
@Composable
internal fun DraftAccent(draft: Profile?, index: Int, app: Long) {
    val accent = draft?.let { it.accentAt(index) ?: app }
    DisposableEffect(accent) {
        draftAccent = accent
        onDispose { draftAccent = null }
    }
}

/** Workspace [index]'s colour as its tab's mark shows it. */
internal fun workspaceColour(profile: Profile, index: Int, app: Long): Color = accentTones(argb(profile.accentAt(index) ?: app)).accent

/** The workspaces of [profile] with a colour of their own, listed under the Defaults' Colour. */
internal fun accentChildren(runtime: GamepadRuntime, profile: Profile): ChildInfo? =
    profile.workspaces.filter { it.accent != null }.takeIf { it.isNotEmpty() }?.let { own ->
        ChildInfo(own.map { ChildOverride(it.name, null) }) {
            runtime.editActiveProfile { p -> p.copy(workspaces = p.workspaces.map { if (it.accent == null) it else it.copy(accent = null) }) }
        }
    }

/** Whose colour shows instead of the app's now, for the app's own Colour; null = the app's shows. */
@Composable
internal fun accentOwner(runtime: GamepadRuntime): String? {
    val profile by runtime.activeProfile.collectAsStateWithLifecycle()
    val index by runtime.workspaceIndex.collectAsStateWithLifecycle()
    val ws = profile.workspaces.getOrNull(index)
    return if (ws?.accent != null) ws.name else if (profile.defaults.accent != null) "Defaults" else null
}

/** The Colour setting of a workspace or the Defaults ([level]). */
@Composable
internal fun AccentRow(runtime: GamepadRuntime, level: WorkspaceLevel) {
    val visuals by runtime.touchVisuals.collectAsStateWithLifecycle()
    OverrideRow(
        "Colour", level.ws.accent != null, { level.edit { it.copy(accent = null) } },
        hint = if (level.isRoot) "The whole app and pad take it in every workspace without its own. Not set, they take App settings' Colour."
        else "The whole app and pad turn this colour while this workspace is in use, and its tab carries it.",
        children = level.accentKids,
    ) {
        ColourSwatches("Workspace colour", level.ws.accent ?: level.accentAbove ?: visuals.accent) { c -> level.edit { it.copy(accent = c) } }
    }
}

/** The workspaces of [profile] with a backdrop choice of their own, listed under the Defaults'. */
internal fun backdropChildren(runtime: GamepadRuntime, profile: Profile): ChildInfo? =
    profile.workspaces.filter { it.backdrop != null }.takeIf { it.isNotEmpty() }?.let { own ->
        ChildInfo(own.map { ChildOverride(it.name, null) }) {
            runtime.editActiveProfile { p -> p.copy(workspaces = p.workspaces.map { if (it.backdrop == null) it else it.copy(backdrop = null) }) }
        }
    }

/** The Backdrop switch of a workspace or the Defaults ([level]). */
@Composable
internal fun BackdropRow(runtime: GamepadRuntime, level: WorkspaceLevel) = OverrideSwitch(
    "Backdrop", "Light and the rings of an instrument behind the controls. It is drawn once, so it costs nothing while you play.",
    level.ws.backdrop ?: level.backdropAbove, level.ws.backdrop != null, { level.edit { it.copy(backdrop = null) } }, children = level.backdropKids,
) { on -> level.edit { it.copy(backdrop = on) } }
