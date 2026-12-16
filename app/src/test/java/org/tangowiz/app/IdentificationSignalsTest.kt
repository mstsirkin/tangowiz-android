package org.tangowiz.app

import org.junit.Assert.*
import org.junit.Test

class IdentificationSignalsTest {
    private val signals = IdentificationSignals()
    private val card = Candidate("A", "Osvaldo Pugliese", "Adiós, corazón", "Jorge Maciel", "1958")
    private fun timing(reference: Double, end: Double, speed: Double = 1.0) =
        EndingConsensus.Candidate("group", "source", .8, reference, end, speed)

    @Test fun fiveConfirmedGroupsDuringOnePlaySendOneSignal() {
        val policy = VibrationSignalPolicy()
        val sent = mutableListOf<Double>()
        fun confirm(now: Double, frames: Int, position: Double, other: Boolean) {
            val best = if (other) card.copy(id="B", groupId="B", title="Adiós Corazón") else card
            for (i in 4 downTo 0) {
                val at = now - i * .5
                val signal = policy.observe(at, best.groupId, 99, true, null)
                if (i == 0) {
                    assertEquals(VibrationSignalPolicy.Signal.IDENTIFIED, signal)
                    assertTrue(policy.isStableIdentification(at, best.groupId))
                    if (signals.shouldNotify(best, at - 1, frames,
                            timing(position, if (other) 200.40 else 200.44))) sent.add(at)
                }
            }
        }
        confirm(1884.5, 19, 0.0, false)
        confirm(1887.5, 10, 7.5, true)
        confirm(1893.5, 37, 0.0, false)
        confirm(1960.0, 60, 55.0, true)
        confirm(1965.0, 60, 60.0, false)
        assertEquals(listOf(1884.5), sent)
    }

    @Test fun comparesRemainingTimeAtLatestFingerprintAndDoesNotDrift() {
        // First: 100 + (225 - 20 - 5) * 1.05 = 310.
        assertTrue(signals.shouldNotify(card, 100.0, 11, timing(20.0, 225.0, 1.05)))
        val other = card.copy(id="B", groupId="B", title="Adios Corazon (tango)")
        // Different intro, observation time, frame count and speed. End = 310.5.
        assertFalse(signals.shouldNotify(other, 120.5, 21, timing(50.0, 260.0, .95)))
        assertTrue(signals.shouldNotify(card, 120.51, 21, timing(50.0, 260.0, .95)))
    }

    @Test fun datePrecisionIsNotPartOfTheLiveWatchCard() {
        val timing = timing(0.0, 200.0)
        assertTrue(signals.shouldNotify(card, 10.0, 10, timing))
        val other = card.copy(id="B", groupId="B", year="1958-05-29")
        assertFalse(signals.shouldNotify(other, 10.0, 10, timing))
    }

    @Test fun differentWatchCreditsAndNewPlaysStillNotify() {
        fun send(c: Candidate, end: Double = 201.0) =
            signals.shouldNotify(c, 12.0, 10, timing(3.0, end))
        for (other in listOf(card.copy(title="Otro"), card.copy(orchestra="Troilo"),
                card.copy(singer="Otra voz"))) {
            signals.clear()
            assertTrue(send(card))
            assertTrue(send(other))
        }
        assertTrue(send(card))
        assertTrue(send(card, 202.0))
        signals.clear()
        assertTrue(send(card, 202.0))
        assertTrue(send(card, Double.NaN))
        assertTrue(send(card, 202.0))
    }
}
