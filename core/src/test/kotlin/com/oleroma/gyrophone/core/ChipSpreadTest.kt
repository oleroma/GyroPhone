package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.model.BindableInput
import com.oleroma.gyrophone.core.model.Bindings
import com.oleroma.gyrophone.core.model.ChipSpread
import com.oleroma.gyrophone.core.model.How
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.MapOptions
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.Trigger
import org.junit.Assert.assertEquals
import org.junit.Test

class ChipSpreadTest {
    private val touch = BindableInput("Touch", listOf(InputSource.Touch("b")))
    private val long = Bindings.triggerInput(touch, Trigger.LONG_PRESS)!!
    private val ctrl = OutputTarget.Key(0xE0)
    private val c = OutputTarget.Key(0x06)
    private val once = MapOptions(how = How.ONCE)

    private fun mapped(vararg t: OutputTarget) = t.fold(emptyList<Mapping>()) { m, x -> Bindings.addTarget(m, touch, x) }

    @Test
    fun aCombosKeysMoveTogether() {
        val m = mapped(ctrl, c)
        assertEquals(1, ChipSpread.others(m, touch, ctrl))
        val next = ChipSpread.spread(m, touch, long, once)
        assertEquals(emptyList<Bindings.Entry>(), Bindings.entries(next, touch))
        assertEquals(listOf(ctrl to once, c to once), Bindings.entries(next, long).map { it.target to it.options })
    }

    @Test
    fun onTheSameWhenEachKeepsItsPlace() {
        val next = ChipSpread.spread(mapped(ctrl, OutputTarget.NoOutput, c), touch, touch, once)
        assertEquals(listOf(ctrl, OutputTarget.NoOutput, c), Bindings.targets(next, touch))
        assertEquals(listOf(once, null, once), Bindings.entries(next, touch).map { it.options })
    }

    @Test
    fun aLoneChipHasNoOthers() = assertEquals(0, ChipSpread.others(mapped(ctrl), touch, ctrl))
}
