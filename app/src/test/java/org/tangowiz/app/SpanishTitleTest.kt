package org.tangowiz.app

import org.junit.Assert.*
import org.junit.Test

class SpanishTitleTest {
    // Original labels from the 2026-12-17 catalog audit, grouped by normalized title.
    @Test fun catalogPairs() {
        val groups = javaClass.getResourceAsStream("/spanish-title-pairs.tsv")!!
            .bufferedReader().use { it.readLines() }
        assertEquals(264, groups.size)
        val failures = mutableListOf<String>()
        for (line in groups) {
            val (digits, words) = line.split("\t|\t").map { it.split('\t') }
            val matches = digits.flatMap { a -> words.map { b ->
                val candidate = Candidate("a", "", a, metadataAlternatives = mapOf("title" to listOf(b)))
                val first = Candidate("a", "A", a)
                val second = Candidate("b", "B", b)
                candidate.labels("title").size == 2 && MetadataLabels.displayTitles(candidate).size == 1 &&
                    Candidate.distinctRunner(first, listOf(second)) == null &&
                    Candidate.distinctRunner(second, listOf(first)) == null
            } }
            if (false in matches) failures.add(digits.first())
        }
        assertTrue("${failures.size} failed: ${failures.take(15)}", failures.isEmpty())
    }

    @Test fun scoreGapAndOriginalLabels() {
        val a = Candidate("a", "A", "Tres Esquinas")
        val b = Candidate("b", "B", "3 Esquinas", score = .9)
        val c = Candidate("c", "C", "4 Esquinas", score = .8)
        assertEquals(c, Candidate.distinctRunner(a, listOf(a,b,c)))
        assertEquals("Tres Esquinas", a.watchTitle())
        assertEquals("3 Esquinas", b.watchTitle())
        assertFalse(a.sameRecording(b))
    }

    @Test fun placeholdersRemainIndependent() {
        for (title in listOf("123", "Track 3", "Pista 2")) {
            val a = Candidate("a", "", title)
            val b = Candidate("b", "", title)
            assertEquals(b, Candidate.distinctRunner(a, listOf(b)))
        }
    }

    @Test fun boundaries() {
        fun key(t: String) = DisplayLabelKey.normalizeTitle(t)
        assertEquals(key("9999"), key("nueve mil novecientos noventa y nueve"))
        assertEquals(key("21 rosas"), key("veintiuna rosas"))
        assertEquals(key("1 noche"), key("una noche"))
        assertEquals(key("1 tango"), key("un tango"))
        assertNotEquals(key("1"), key("primero"))
        assertNotEquals(key("Milonga"), key("1000onga"))
        assertNotEquals(key("1 2"), key("12"))
        assertNotEquals(key("dos"), key("doce"))
    }
}
