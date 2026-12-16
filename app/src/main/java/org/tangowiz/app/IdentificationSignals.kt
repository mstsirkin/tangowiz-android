package org.tangowiz.app

import kotlin.math.abs

/** Session-local filter for confirmed identification notifications only. */
internal class IdentificationSignals {
    private data class Credits(val work: String, val orchestra: String, val singer: String)
    private data class Sent(val credits: Credits, val end: Double)
    private var last: Sent? = null

    fun clear() { last = null }

    private fun credits(card: Candidate): Credits? {
        val work = MetadataLabels.unambiguousTitleKey(card) ?: return null
        val orchestra = MetadataLabels.orchestraKey(card) ?: return null
        val singers = MetadataLabels.resolve(card, "singer")
        if (singers.size > 1) return null
        return Credits(work, orchestra, DisplayLabelKey.normalizeArtist(singers.firstOrNull().orEmpty()))
    }

    // Called only when the existing stability policy would send IDENTIFIED.
    fun shouldNotify(card: Candidate?, query: Double, frames: Int, timing: EndingConsensus.Candidate?): Boolean {
        val key = card?.let(::credits)
        val end = timing?.projectedEnd(query, frames)
        if (key == null || end == null || !end.isFinite() || end <= query ||
            frames < 1 || query < 0 || timing.reference < 0 || timing.speed !in 0.85..1.15) {
            clear()
            return true
        }
        val previous = last
        // Keep the last *sent* projection so small shifts cannot accumulate.
        if (previous != null && previous.credits == key && abs(previous.end - end) <= 0.5) return false
        last = Sent(key, end)
        return true
    }
}
