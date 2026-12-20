package org.tangowiz.app

import org.junit.Assert.assertEquals
import org.junit.Test

class RecognitionTitleVariantsTest {
    @Test fun displaysOneTitleForEquivalentCandidateLabels() {
        val titles = listOf("El tango, del barrio", "Tango del barrio", "Tango de barrio", "Tango de el barrio")
        val candidate = Candidate(
            "recording", "Orquesta", titles.first(),
            metadataAlternatives = mapOf("title" to titles)
        )

        assertEquals(titles.first(), candidate.display("title"))
        assertEquals(titles.first(), candidate.watchTitle())
        assertEquals(titles, candidate.labels("title"))
    }

    @Test fun scoreGapUsesTheStrongestDifferentTitle() {
        val best = Candidate("a", "First orchestra", "El tango, del barrio", score = .91)
        val sameSong = Candidate("b", "Second orchestra", "Tango de barrio", score = .90)
        val rival = Candidate("c", "Third orchestra", "Otro tango", score = .80)

        val runner = Candidate.distinctRunner(best, listOf(best, sameSong, rival))
        assertEquals(rival, runner)
    }

    @Test fun scoreGapTreatsDecoratedVersionsAsTheSameWork() {
        val best = Candidate("original", "Los Herederos del Compás", "Bella Ciao Milonga (original version)", score = .91)
        val otherVersion = Candidate("percussion", "Los Herederos del Compás", "Bella Ciao Milonga [Percussion Version]", score = .90)
        val plainTitle = Candidate("plain", "Los Herederos del Compás", "Bella Ciao Milonga", score = .89)
        val rival = Candidate("rival", "Los Herederos del Compás", "Otra milonga", score = .80)

        assertEquals(rival, Candidate.distinctRunner(best, listOf(best, otherVersion, plainTitle, rival)))
        assertEquals(false, best.sameRecording(otherVersion))
    }

    @Test fun bracketNotesAnywhereDoNotCompeteButBareYearsAndGenreWordsDo() {
        val best = Candidate("a", "Orchestra", "Tema 1940", score = .91)
        val annotated = Candidate("b", "Orchestra", "Tema [nota] (en vivo (toma 2)) 1940", score = .89)
        val other = Candidate("c", "Orchestra", "Tema 1941", score = .87)
        assertEquals(other, Candidate.distinctRunner(best, listOf(best, annotated, other)))
        for (word in listOf("milonga", "tango", "vals")) {
            val plain = best.copy(title = "Me llaman")
            val full = other.copy(title = "Me llaman $word")
            assertEquals(full, Candidate.distinctRunner(plain, listOf(plain, full)))
        }
    }

    @Test fun champagneExceptionIsScopedToDiSarli() {
        val full = Candidate("a", "Orquesta Carlos Di Sarli", "Champagne Tango (versión 1958)", year = "1958", score = .91)
        val short = Candidate("b", "Carlos Di Sarli", "Champagne", score = .90)
        val other = Candidate("c", "Otros Aires", "Champagne Milonga", score = .87)
        val merged = OrchestraPresentation.merge(listOf(full, short, other)).first()
        assertEquals("Champagne", full.watchTitle())
        assertEquals("Champagne", merged.display("title"))
        assertEquals("1958", merged.display("year"))
        assertEquals(other, Candidate.distinctRunner(full, listOf(full, short, other)))
        assertEquals("Champagne tango", Candidate("d", "Otro", "Champagne tango").watchTitle())
        assertEquals("Champagne Milonga", other.watchTitle())
        assertEquals(false, full.sameRecording(short))
        assertEquals("Champagne Tango (versión 1958)", full.title)
    }

    @Test fun cleanHistoryUsesTheSameWorkException() {
        fun observation(id: String, t: Double, title: String) = org.json.JSONObject()
            .put("id", id).put("title", title).put("session", "one").put("orchestra", "Carlos Di Sarli")
            .put("score", .8).put("audio_seconds", t).put("confidence_score", 99)
            .put("clean_history", org.json.JSONObject().put("confirmed", true))
        val rows = listOf(observation("a", 0.0, "Champagne Tango (versión 1958)"), observation("b", 30.0, "Champagne"))
        assertEquals(1, CleanHistory.rows(rows, true).size)
    }

    @Test fun missingOrAmbiguousTitlesStillCompete() {
        val best = Candidate("a", "First orchestra", "El tango del barrio", score = .91)
        val blank = Candidate("b", "Second orchestra", "", score = .90)
        val ambiguous = Candidate("c", "Third orchestra", "Tango de barrio", score = .89,
            metadataAlternatives = mapOf("title" to listOf("Otro tango")))

        assertEquals(blank, Candidate.distinctRunner(best, listOf(best, blank)))
        assertEquals(ambiguous, Candidate.distinctRunner(best, listOf(best, ambiguous)))
    }

    @Test fun punctuationVariantsDoNotCompeteForConfirmation() {
        val best = Candidate("a", "Aníbal Troilo", "Milongueando en el ’40", score = .85)
        val copies = listOf(
            Candidate("b", "Aníbal Troilo", "Milongueando en el 40", score = .82),
            Candidate("c", "Aníbal Troilo", "Milongueando en el '40", score = .81),
            Candidate("d", "Aníbal Troilo", "Milongueando en el 40 –", score = .80)
        )
        val differentWork = Candidate("e", "Aníbal Troilo", "Milongueando en el 41", score = .70)

        assertEquals(differentWork, Candidate.distinctRunner(best, listOf(best) + copies + differentWork))
        assertEquals("Milongueando en el ’40", best.display("title"))
        assertEquals(false, best.sameRecording(copies.first()))
    }

    @Test fun keepsPunctuationSeparatingNumbersInWorkTitles() {
        val best = Candidate("a", "Orquesta", "Tema 1,2", score = .85)
        val differentWork = Candidate("b", "Orquesta", "Tema 12", score = .82)
        assertEquals(differentWork, Candidate.distinctRunner(best, listOf(best, differentWork)))
    }

    @Test fun formattingAndSpellingVariantsShareWorkKeysAndDisplayLabels() {
        val pairs = listOf(
            "A la luz del candil" to "A la Luz de UN candil",
            "Y siempre igual" to "Y… siempre igual",
            "Pa que seguir" to "Pa' que seguir",
            "Pipermint" to "Pippermint",
            "Flor de Monserrat" to "Flor de Montserrat",
            "Bella note" to "Bella notte"
        )
        for ((title, variant) in pairs) {
            val best = Candidate("best", "First orchestra", title, score = .9)
            val sameWork = Candidate("variant", "Second orchestra", variant, score = .85)
            val rival = Candidate("rival", "Third orchestra", "Otro tango", score = .8)
            val candidates = listOf(best, sameWork, rival)
            val withLabels = best.copy(metadataAlternatives = mapOf("title" to listOf(title, variant)))

            assertEquals("One label for $title", 1, MetadataLabels.displayTitles(withLabels).size)
            assertEquals("Distinct challenger for $title", rival, Candidate.distinctRunner(best, candidates))
            assertEquals("One live row for $title", listOf(best, rival), OrchestraPresentation.merge(candidates))
            assertEquals(listOf(title, variant), withLabels.labels("title"))
            assertEquals(false, best.sameRecording(sameWork))
        }
    }

    @Test fun sameWorkRowsDoNotDisplaceTheNextDistinctResult() {
        val winner = Candidate("winner", "Osvaldo Pugliese", "A Evaristo Carriego", score = .9)
        val sameWork = Candidate("other", "Color Tango", winner.title, score = .85)
        val rival = Candidate("rival", "Color Tango", "Otro tango", score = .8)
        assertEquals(listOf(winner, rival), OrchestraPresentation.merge(listOf(winner, sameWork, rival)))
    }

    @Test fun identicalPlaceholderTitlesRemainIndependent() {
        val a = Candidate("a", "First orchestra", "Track 2", score = .9)
        val b = Candidate("b", "Second orchestra", "Track 2", score = .8)
        assertEquals(b, Candidate.distinctRunner(a, listOf(a, b)))
        assertEquals(listOf(a, b), OrchestraPresentation.merge(listOf(a, b)))
    }

    @Test fun sameWorkRowsKeepUnknownOrConflictingOrchestraCredits() {
        val leader = Candidate("winner", "First orchestra", "Same title", score = .9)
        val unknown = Candidate("unknown", "", leader.title, score = .85)
        val conflicting = Candidate("conflicting", "Second orchestra", leader.title, score = .8,
            metadataAlternatives = mapOf("orchestra" to listOf("Third orchestra")))

        assertEquals(listOf(leader, unknown, conflicting),
            OrchestraPresentation.merge(listOf(leader, unknown, conflicting)))
        assertEquals(listOf(unknown.copy(score = .95), leader),
            OrchestraPresentation.merge(listOf(unknown.copy(score = .95), leader)))
    }

    @Test fun orthographicNormalizationKeepsMeaningfulConsonantsAndNumbers() {
        for ((title, other) in listOf("Caro" to "Carro", "Cayo" to "Callo", "Tema 1.2" to "Tema 12",
            "Historia del amor" to "Historia de un amor", "A la luz del candil" to "A la luz de una vela",
            "Tema 1/2" to "Tema 12", "Por las calles de la vida" to "Por las calles de mi vida")) {
            val a = Candidate("a", "First orchestra", title, score = .9)
            val b = Candidate("b", "Second orchestra", other, score = .8)
            assertEquals(b, Candidate.distinctRunner(a, listOf(a, b)))
            assertEquals(listOf(a, b), OrchestraPresentation.merge(listOf(a, b)))
        }
    }
    @Test fun sameOrchestraTitleVariantsPreserveRecordingIdentityAndLabels() {
        for ((a,b) in listOf("A Magaldi" to "Magaldi", "Remembranzas" to "Remembranza",
            "D’Amor" to "Amor", "Historia del amor" to "Historia de un amor",
            "Tres esquinas" to "3 esquina", "Dos rosas" to "2 rosa", "El 16" to "Dieciséis",
            "La flor [V]" to "Flor", "Campo afuera - milonga" to "Campo afuera",
            "Tema — tango" to "Tema", "Tema – vals" to "Tema", "Las margaritas" to "Margarita")) {
            val first = Candidate("a","Gobbi",a,score=.92)
            val second = Candidate("b","Gobbi",b,score=.89)
            assertEquals(a, null, Candidate.distinctRunner(first,listOf(second)))
            assertEquals(false, first.sameRecording(second))
            val combined = first.copy(metadataAlternatives=mapOf("title" to listOf(a,b)))
            assertEquals(listOf(a,b), combined.labels("title"))
            assertEquals(true, combined.watchTitle() in listOf(a,b))
        }
    }

    @Test fun broaderMatchesNeedSpecificTitlesAndSameKnownOrchestra() {
        val first = Candidate("a","Gobbi","Remembranza")
        for (name in listOf("Canaro", "", "Unknown")) {
            val rival = Candidate("b",name,"Remembranzas")
            assertEquals(rival,Candidate.distinctRunner(if(name=="Canaro") first else first.copy(orchestra=name),listOf(rival)))
        }
        for ((a,b) in listOf("Tres" to "Tre","Vals" to "Val","Una" to "Unas",
            "Tema 1.2" to "Tema 12","Tema tango" to "Tema","Track 3" to "Tracks 3")) {
            val rival=Candidate("b","Gobbi",b)
            assertEquals(a,rival,Candidate.distinctRunner(first.copy(title=a),listOf(rival)))
        }
    }

    @Test fun sharedCatalogVariantKeys() {
        javaClass.getResourceAsStream("/title-variants.tsv")!!.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                val (expected, a, b) = line.split('\t')
                val left = DisplayLabelKey.variantTitle(a)
                val right = DisplayLabelKey.variantTitle(b)
                assertEquals(line, expected == "same", left.isNotEmpty() && left == right)
            }
        }
    }
}
