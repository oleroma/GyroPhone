package com.oleroma.gyrophone.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Reads and writes profile files. A file saved before workspaces existed (no "workspaces" key)
 * becomes a profile with one workspace holding its layout, touchpad, gyro and opacity; its
 * controller mappings become one attached pad (its single auto-select controller, else any game
 * pad), and its fullscreen corners become the ← / → corners. Nothing in an old file is lost.
 */
object ProfileJson {
    val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    fun encode(profile: Profile): String = json.encodeToString(Profile.serializer(), profile)

    /** [json], an enum value it does not know (a newer build's shape or look) read as that setting's default. */
    private val coercing = Json(json) { coerceInputValues = true }

    fun decode(text: String): Profile = decode(text, json)

    private fun decode(text: String, json: Json): Profile {
        val obj = json.parseToJsonElement(text).jsonObject
        val profile = if ("workspaces" in obj) json.decodeFromJsonElement(Profile.serializer(), obj)
        else migrate(json.decodeFromJsonElement(LegacyProfile.serializer(), obj))
        return normalize(profile)
    }

    /** A profile read by [decodeLenient], and how many things it had to leave out (never 0 when it lost any). */
    class Lenient(val profile: Profile, val dropped: Int)

    /**
     * [text] read like [decode], but when that fails (a newer build's action or input this one does
     * not know), with each mapping it cannot read left out, so one unknown mapping cannot hide the
     * whole profile, and a setting's value it does not know as its default. Null when even that fails.
     */
    fun decodeLenient(text: String): Lenient? {
        runCatching { return Lenient(decode(text), 0) }
        return runCatching {
            var dropped = 0
            fun prune(e: JsonElement, key: String?): JsonElement = when (e) {
                is JsonObject -> JsonObject(e.mapValues { (k, v) -> prune(v, k) })
                is JsonArray -> JsonArray(
                    when (val item = PRUNED_LISTS[key]) {
                        null -> e.map { prune(it, null) }
                        else -> e.filter { m ->
                            runCatching { json.decodeFromJsonElement(item, m) }.isSuccess.also { if (!it) dropped++ }
                        }
                    },
                )
                else -> e
            }
            val pruned = prune(json.parseToJsonElement(text), null)
            val rest = json.encodeToString(JsonElement.serializer(), pruned)
            // Nothing left out, yet unreadable: a setting's value is lost, which counts too (the file is then kept aside).
            runCatching { decode(rest).takeIf { dropped > 0 } }.getOrNull()?.let { Lenient(it, dropped) }
                ?: Lenient(decode(rest, coercing), dropped + 1)
        }.getOrNull()
    }

    /**
     * Keys of lists whose items hold an action or input a newer build may add, with their items'
     * type: an item of one this build can't read is left out. Only arrays are pruned, so a key that
     * is also an object elsewhere (a workspace's "touchpad" settings) is read as usual there.
     */
    private val PRUNED_LISTS: Map<String, KSerializer<*>> = mapOf(
        "mappings" to Mapping.serializer(),
        "controller" to Mapping.serializer(),
        "keyboard" to Mapping.serializer(),
        "mouse" to Mapping.serializer(),
        "touch" to Mapping.serializer(),
        // A workspace's or device preset's volume keys, a pad's own, a mapping profile's touchpad.
        "phone" to Mapping.serializer(),
        "own" to Mapping.serializer(),
        "touchpad" to Mapping.serializer(),
        "sliders" to SliderOverride.serializer(),
        "heldButtons" to HeldButton.serializer(),
        "held" to HeldButton.serializer(),
    )

    /**
     * At least one workspace, all corners present, no corner inside a workspace, unique workspace
     * ids and gyro displays in the current settings layout ([GyroDisplay.migrated]).
     */
    fun normalize(p: Profile): Profile {
        var workspaces = p.workspaces.map { w ->
            var clean = if (w.touchControls.none { it.kind == TouchKind.FULLSCREEN }) w
            else w.copy(touchControls = w.touchControls.filterNot { it.kind == TouchKind.FULLSCREEN })
            if (clean.touchControls.any { (it.display?.v ?: GyroDisplay.VERSION) < GyroDisplay.VERSION }) {
                clean = clean.copy(touchControls = clean.touchControls.map { c -> c.display?.let { c.copy(display = it.migrated()) } ?: c })
            }
            if (clean.gyro.mode == GyroMode.HOLD_OR_TOGGLE) clean.copy(gyro = clean.gyro.copy(mode = GyroMode.OFF)) else clean
        }
        if (workspaces.isEmpty()) workspaces = listOf(Workspace(id = "ws1", name = "Main"))
        val seen = HashSet<String>()
        workspaces = workspaces.map { w ->
            if (seen.add(w.id)) w else w.copy(id = newWorkspaceId(workspaces.map { it.id } + seen)).also { seen.add(it.id) }
        }
        // After the ← / → buttons ([Profile.navButtons]) there are no corners.
        val corners = if (p.navButtons) p.corners.filter { it.id == NavCorners.GYRO } else NavCorners.normalize(p.corners)
        return if (workspaces == p.workspaces && corners == p.corners) p else p.copy(workspaces = workspaces, corners = corners)
    }

    /** "ws<n>" not in [taken]. */
    fun newWorkspaceId(taken: Collection<String>): String {
        var n = 1
        while ("ws$n" in taken) n++
        return "ws$n"
    }

    internal fun migrate(old: LegacyProfile): Profile {
        val padMappings = old.mappings.filterNot { it.source.isTouch }
        val match = old.controllers.singleOrNull()
        val known = match?.let { m -> KnownLayouts.controllers.firstOrNull { it.match == m } }
        val pads = if (padMappings.isEmpty()) emptyList() else listOf(
            AttachedPad(
                id = "pad1",
                match = match,
                name = known?.name ?: match?.nameContains ?: AttachedPad.ANY_NAME,
                family = known?.layout ?: FaceLayout.XBOX,
                mappings = padMappings,
            ),
        )
        val workspace = Workspace(
            id = "ws1",
            name = "Main",
            touchControls = old.touchControls.filterNot { it.kind == TouchKind.FULLSCREEN },
            mappings = old.mappings.filter { it.source.isTouch },
            touchpad = old.touchpad,
            gyro = old.gyro,
            controlOpacity = old.controlOpacity,
            pads = pads,
        )
        return Profile(
            id = old.id,
            name = old.name,
            workspaces = listOf(workspace),
            games = old.games,
            controllers = old.controllers,
            corners = NavCorners.fromLegacy(old.touchControls),
            cornerOpacity = old.fullscreenOpacity,
            cornerSameSize = old.fullscreenSameSize,
        )
    }

    /** The profile file format before workspaces (app builds up to 0.1.45). */
    @Serializable
    internal data class LegacyProfile(
        val id: String,
        val name: String,
        val mappings: List<Mapping> = emptyList(),
        val touchControls: List<TouchControl> = emptyList(),
        val gyro: GyroSettings = GyroSettings(),
        val controllers: List<DeviceMatch> = emptyList(),
        val games: List<String> = emptyList(),
        val touchpad: TouchpadSettings = TouchpadSettings(),
        val controlOpacity: Float = 1f,
        val fullscreenOpacity: Float = 0.5f,
        val fullscreenSameSize: Boolean = true,
    )

}
