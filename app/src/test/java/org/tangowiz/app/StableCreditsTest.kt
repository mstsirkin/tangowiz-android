package org.tangowiz.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StableCreditsTest {
    private val best = Candidate("a", "Rodolfo Biagi", "La maleva", year="1939", score=.792,
        confidence=99, metadataAlternatives=mapOf("year" to listOf("1939-03-24")))
    private val other = Candidate("b", "Rodolfo Biagi", "Alguien", "Hugo Duval", "1956", score=.329)
    private val runner = Candidate("c", "Miguel Caló", "Tú", score=.45)
    private val pool = listOf(other, runner, best)

    @Test fun onlyStableLeadingRecordingContributesCredits() {
        val tentative = OrchestraPresentation.merge(pool).first()
        assertEquals("La maleva / Alguien ?", tentative.watchTitle())
        val rows = OrchestraPresentation.merge(pool, best)
        val shown = rows.first()
        assertEquals("La maleva", shown.display("title"))
        assertEquals("La maleva", shown.watchTitle())
        assertEquals("", shown.display("singer"))
        assertEquals("1939-03-24", shown.display("year"))
        assertEquals(best.sourceIds, shown.sourceIds)
        assertEquals(best.rankingScore, shown.rankingScore, 0.0)
        assertEquals(tentative.presentationContributors, shown.presentationContributors)
        assertEquals(runner, rows[1])
    }

    @Test fun aDifferentAcousticWinnerCannotSuppressAlternatives() {
        assertEquals(OrchestraPresentation.merge(pool), OrchestraPresentation.merge(pool, other))
    }

    private fun row(at:Double, winnerOnly:Boolean):JSONObject {
        val c = if(winnerOnly) best else OrchestraPresentation.merge(pool).first()
        return JSONObject().put("id",c.id).put("title",c.title).put("year",c.year)
            .put("orchestra",c.orchestra).put("session","s").put("audio_seconds",at)
            .put("confidence_score",99).put("score",if(winnerOnly) .70 else .79)
            .put("metadataAlternatives",c.alternativesJson()).put("winner_only",winnerOnly)
            .put("clean_history",JSONObject().put("confirmed",winnerOnly))
    }

    @Test fun tentativeCreditsCannotLeakBackIntoAStableHistoryEntry() {
        val mixed = row(1.0,false)
        val stable = row(3.0,true)
        for (clean in listOf(false,true)) {
            val c = Candidate.fromJson(CleanHistory.rows(listOf(mixed,stable),clean).single())
            assertEquals("La maleva", c.display("title"))
            assertEquals("", c.display("singer"))
            assertEquals("1939-03-24", c.display("year"))
        }
        assertEquals("La maleva / Alguien ?",Candidate.fromJson(mixed).display("title"))
    }
}
