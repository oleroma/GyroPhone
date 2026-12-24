package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.model.BuiltinProfiles
import com.oleroma.gyrophone.core.model.Profile
import com.oleroma.gyrophone.core.model.ProfileExport
import com.oleroma.gyrophone.core.model.ProfileJson
import com.oleroma.gyrophone.core.model.WorkspaceEdits
import com.oleroma.gyrophone.core.model.WorkspaceMappings
import com.oleroma.gyrophone.core.model.accentAt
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
    fun aCopyKeepsIt() = assertEquals(red, WorkspaceEdits.duplicate(set(own = red), 0).first.workspaces[1].accent)

    @Test
    fun anExportCarriesTheColourItHad() {
        fun import(from: Profile, into: Profile) = ProfileExport.addWorkspace(into, ProfileExport.read(ProfileExport.workspace(from, 0))).workspaces.last().accent
        assertEquals(red, import(set(own = red), set()))
        assertEquals("the Defaults' colour it was made under", teal, import(set(defaults = teal), set()))
        assertNull("same Defaults: goes on following", import(set(defaults = teal), set(defaults = teal)))
    }
}
