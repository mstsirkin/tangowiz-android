package org.tangowiz.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.tangowiz.app.VibrationSignalPolicy.Signal

class WatchResultMemoryTest {
    private val memory = WatchResultMemory()
    private val identified = Candidate("a", "Osvaldo Pugliese", "La mariposa")
    private val tentative = Candidate("b", "Osvaldo Pugliese", "Adiós Corazón", "Jorge Maciel")

    private fun display(current: Candidate? = null) =
        memory.result(current) { JSONObject().put("title", it.watchTitle()) }

    @Test fun noBracketsBeforeFirstIdentification() {
        assertEquals("Adiós Corazón", (display(tentative) as JSONObject).getString("title"))
        assertSame(JSONObject.NULL, display())
    }

    @Test fun onlyIdentificationUpdatesMemoryEvenBetweenWatchRefreshes() {
        // The decision is independent of both device vibration switches.
        memory.onSignal(Signal.IDENTIFIED, identified)
        val first = display() as JSONObject
        assertEquals("[La mariposa]", first.getString("title"))
        assertEquals("[Osvaldo Pugliese]", first.getString("orchestra"))
        assertEquals("", first.getString("singer"))
        assertEquals(0, first.getInt("percent"))
        repeat(10) { display(tentative) }
        memory.onSignal(Signal.NONE, tentative)
        memory.onSignal(Signal.ENDING, tentative)
        assertEquals("a", (display() as JSONObject).getString("id"))
        memory.onSignal(Signal.IDENTIFIED, tentative)
        val next = display() as JSONObject
        assertEquals("[Adiós Corazón]", next.getString("title"))
        assertEquals("[Jorge Maciel]", next.getString("singer"))
    }
}
