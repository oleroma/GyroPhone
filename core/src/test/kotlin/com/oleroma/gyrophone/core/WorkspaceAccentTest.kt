package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.model.LookFill
import com.oleroma.gyrophone.core.model.LookTheme
import com.oleroma.gyrophone.core.model.ButtonLook
import com.oleroma.gyrophone.core.model.BuiltinProfiles
import com.oleroma.gyrophone.core.model.Profile
import com.oleroma.gyrophone.core.model.ProfileExport
import com.oleroma.gyrophone.core.model.ProfileJson
import com.oleroma.gyrophone.core.model.WorkspaceEdits
import com.oleroma.gyrophone.core.model.WorkspaceMappings
import com.oleroma.gyrophone.core.model.accentAt
import com.oleroma.gyrophone.core.model.backdropAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class WorkspaceAccentTest {
    private val red = 0xFFFF5A5AL
    private val teal = 0xFF3FE0C0L

    private fun set(own: Long? = null, defaults: Long? = null) = BuiltinProfiles.default.let { p ->
        p.copy(
            workspaces = listOf(BuiltinProfiles.blankWorkspace("A").copy(id = "a", accent = own), BuiltinProfiles.blankWorkspace("B").copy(id = "b")),
            defaults = p.defaults.copy(accent = defaults),
        )
    }

    @Test
    fun aWorkspaceFollowsTheDefaultsUntilItHasItsOwn() {
        assertNull(set().accentAt(0))
        assertEquals(teal, set(defaults = teal).accentAt(0))
        assertEquals(red, set(own = red, defaults = teal).accentAt(0))
        assertEquals("the other one still follows", teal, set(own = red, defaults = teal).accentAt(1))
        assertEquals("out of range", teal, set(defaults = teal).accentAt(9))
    }

    @Test
    fun itIsSavedAndLoaded() {
        val back = ProfileJson.decode(ProfileJson.encode(WorkspaceMappings.store(set(own = red, defaults = teal))))
        assertEquals(red, back.workspaces[0].accent)
        assertNull(back.workspaces[1].accent)
        assertEquals(teal, WorkspaceMappings.resolve(back).accentAt(1))
    }

    @Test
    fun oneThatSetsNoColourIsSavedWithoutIt() {
        val text = ProfileJson.encode(set())
        assertFalse(text, "\"accent\"" in text)
        assertNull(ProfileJson.decode(text).workspaces[0].accent)
    }

    @Test
    fun theBackdropFollowsTheDefaultsUntilItHasItsOwn() {
        fun set(own: Boolean?, defaults: Boolean?) = set().let { p ->
            p.copy(workspaces = p.workspaces.mapIndexed { i, w -> if (i == 0) w.copy(backdrop = own) else w }, defaults = p.defaults.copy(backdrop = defaults))
        }
        assertEquals("on until someone turns it off", true, set(null, null).backdropAt(0))
        assertEquals(false, set(null, false).backdropAt(0))
        assertEquals(true, set(true, false).backdropAt(0))
        assertEquals("the other one still follows", false, set(true, false).backdropAt(1))
        val file = ProfileExport.read(ProfileExport.workspace(set(null, false), 0))
        assertEquals("an export carries what it had", false, ProfileExport.addWorkspace(set(null, null), file).workspaces.last().backdrop)
    }

    @Test
    fun aCopyKeepsIt() = assertEquals(red, WorkspaceEdits.duplicate(set(own = red), 0).first.workspaces[1].accent)

    @Test
    fun anExportCarriesTheColourItHad() {
        fun import(from: Profile, into: Profile) = ProfileExport.addWorkspace(into, ProfileExport.read(ProfileExport.workspace(from, 0))).workspaces.last().accent
        assertEquals(red, import(set(own = red), set()))
        assertEquals("the Defaults' colour it was made under", teal, import(set(defaults = teal), set()))
        assertNull("same Defaults: goes on following", import(set(defaults = teal), set(defaults = teal)))
    }

    @Test
    fun anExportCarriesTheLookItHad() {
        val holo = LookTheme.HOLO.look
        fun with(own: ButtonLook, defaults: ButtonLook) = set().let { p ->
            p.copy(workspaces = p.workspaces.map { it.copy(look = own) }, defaults = p.defaults.copy(look = defaults))
        }
        fun import(from: Profile, into: Profile) = ProfileExport.addWorkspace(into, ProfileExport.read(ProfileExport.workspace(from, 0)))
            .let { p -> p.workspaces.last().look to p.workspaces.last().look.over(p.defaults.look).over(ButtonLook.BUILT_IN) }
        val none = ButtonLook.NOTHING
        assertEquals("the Defaults' look it was made under", holo.over(ButtonLook.BUILT_IN), import(with(none, holo), with(none, none)).second)
        assertEquals(ButtonLook.BUILT_IN, import(with(none, none), with(none, holo)).second)
        assertEquals("same Defaults: goes on following", none, import(with(none, holo), with(none, holo)).first)
        assertEquals("its own stays", LookFill.DOTS, import(with(ButtonLook(fill = LookFill.DOTS), holo), with(none, none)).first.fill)
    }
}
