package org.tangowiz.app

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView

object TitleVariantValidation {
    fun run(instrumentation: Instrumentation) {
        var activity: Activity? = null
        var failure: Throwable? = null
        try {
            val leader = Candidate("tanturi", "Ricardo Tanturi", "Y siempre igual", score = .9,
                metadataAlternatives = mapOf("title" to listOf("Y… siempre igual?")))
            val variant = Candidate("variant", "Second orchestra", "Y… siempre igual? (1940) [Tango]", score = .85)
            val rival = Candidate("rival", "Aníbal Troilo", "Garras", "Alberto Marino", score = .8,
                metadataAlternatives = mapOf("title" to listOf("Garras", "Pa que seguir"),
                    "singer" to listOf("Alberto Marino", "Francisco Fiorentino")))
            val ranked = listOf(leader, variant, rival)
            check(Candidate.distinctRunner(leader, ranked) == rival) { "Punctuation variant still competes for confidence" }
            val rows = OrchestraPresentation.merge(ranked)
            check(rows == listOf(leader, rival)) { "Equivalent title still occupies a second row" }

            for (orchestra in listOf("Ricardo Malerba", "Osvaldo Pugliese")) {
                val first = Candidate("single", orchestra, "Remembranza", score = .91)
                val plural = Candidate("plural", orchestra, "Remembranzas", score = .89)
                check(Candidate.distinctRunner(first, listOf(plural, rival)) == rival)
                check(!first.sameRecording(plural))
                check(Candidate.distinctRunner(first, listOf(plural.copy(orchestra = "Gobbi"))) != null)
                val number = first.copy(title = "Tres esquinas")
                check(Candidate.distinctRunner(number, listOf(plural.copy(title = "3 esquina"))) == null)
                check(Candidate.distinctRunner(number, listOf(plural.copy(title = "Tre esquina"))) != null)
            }

            val candil = Candidate("candil", "Carlos Di Sarli", "A la luz del candil", score = .9,
                metadataAlternatives = mapOf("title" to listOf("A la luz del candil", "A la Luz de UN candil")))
            val alternate = Candidate("alternate", "Florindo Sassone", "A la luz de un candil", score = .85)
            val versions = listOf(candil, alternate, rival)
            check(MetadataLabels.displayTitles(candil).size == 1 && candil.labels("title").size == 2)
            check(Candidate.distinctRunner(candil, versions) == rival)
            check(OrchestraPresentation.merge(versions) == listOf(candil, rival))
            check(!candil.sameRecording(alternate))

            val words = Candidate("words", "Ángel D’Agostino", "Tres Esquinas", score = .9,
                metadataAlternatives = mapOf("title" to listOf("3 Esquinas", "¡TRÉS, ESQUINAS!")))
            val digits = Candidate("digits", "Second orchestra", "3-esquinas", score = .85)
            val different = rival.copy(title = "4 Esquinas", metadataAlternatives = emptyMap())
            val numbers = listOf(words, digits, different)
            check(Candidate.distinctRunner(words, numbers) == different)
            check(OrchestraPresentation.merge(numbers) == listOf(words, different))
            check(words.watchTitle() in words.labels("title"))

            val other = Candidate("other", leader.orchestra, "Alguien", "Hugo Duval", score = .3)
            val pool = ranked + other
            check(OrchestraPresentation.merge(pool).first().display("singer").contains("Duval"))
            val policy = VibrationSignalPolicy()
            policy.observe(0.0, leader.groupId, 99, true, null)
            val memory = WatchResultMemory()
            fun fallback() = memory.result(null) { error("Unexpected live result") }
            check(memory.result(other) { it.id } == other.id)
            check(fallback() === org.json.JSONObject.NULL)
            memory.onSignal(policy.observe(2.0, leader.groupId, 99, true, null), leader)
            check(memory.result(other) { it.id } == other.id)
            check((fallback() as org.json.JSONObject).getString("title") == "[${leader.watchTitle()}]")

            val signals = IdentificationSignals()
            val timing = EndingConsensus.Candidate("group", "source", .9, 20.0, 225.0, 1.0)
            check(signals.shouldNotify(other, 100.0, 11, timing))
            check(!signals.shouldNotify(other.copy(id = "alias"), 101.5, 13, timing))
            check(signals.shouldNotify(other, 102.0, 13, timing))
            val stable = OrchestraPresentation.merge(pool, leader.takeIf {
                policy.isStableIdentification(2.0, it.groupId)
            })
            check(stable.first().display("singer").isEmpty())
            check(stable.first().watchTitle() == "Y siempre igual" || stable.first().watchTitle() == "Y… siempre igual?")

            val screen = instrumentation.startActivitySync(
                Intent(instrumentation.targetContext, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            activity = screen
            instrumentation.runOnMainSync {
                LiveState.publish(RecognitionState(best = stable[0], second = stable[1]))
            }
            instrumentation.waitForIdleSync()
            fun card(name: String): List<String> = texts(
                MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(screen) as View)
            val best = card("best")
            check(best.any { it == "Y siempre igual" || it == "Y… siempre igual?" } &&
                best.none { it.contains("Y siempre igual") && it.contains("Y… siempre igual?") }) {
                "Best card retained duplicate title labels"
            }
            val runner = card("runner")
            check(runner.any { it.contains("Garras / Pa que seguir") }) { "Distinct titles missing from runner card" }
            check(runner.any { it.contains("Alberto Marino / Francisco Fiorentino") }) { "Distinct singers missing from runner card" }
            instrumentation.runOnMainSync {
                LiveState.publish(RecognitionState(best = words, second = different))
            }
            instrumentation.waitForIdleSync()
            check(card("best").count { it in words.labels("title") } == 1)
            check("4 Esquinas" in card("runner"))

            val firpo = Candidate("firpo", "Roberto Firpo y su Cuarteto TÍP.", "Noche calurosa", score = .9)
            val nuevo = Candidate("nuevo", "Roberto Firpo y su Nuevo Cuarteto Tip.", "Desde el alma", score = .8)
            instrumentation.runOnMainSync {
                LiveState.publish(RecognitionState(best = firpo, second = nuevo))
            }
            instrumentation.waitForIdleSync()
            check("Roberto Firpo" in card("best") && firpo.orchestra !in card("best"))
            check("Roberto Firpo y su Nuevo Cuarteto" in card("runner"))
            check(MetadataLabels.orchestraKey(firpo) == "roberto firpo y su cuarteto tip")
            check(firpo.labels("orchestra") == listOf(firpo.orchestra))
            val orchestraMemory = WatchResultMemory()
            val orchestraPolicy = VibrationSignalPolicy()
            orchestraPolicy.observe(0.0, firpo.groupId, 99, true, null)
            orchestraMemory.onSignal(orchestraPolicy.observe(2.0, firpo.groupId, 99, true, null), firpo)
            val watchResult = orchestraMemory.result(null) { error("Unexpected live result") } as org.json.JSONObject
            check(watchResult.getString("orchestra") == "[Roberto Firpo]")
        } catch (error: Throwable) {
            failure = error
        } finally {
            activity?.let { screen -> instrumentation.runOnMainSync { screen.finish() } }
            instrumentation.finish(if (failure == null) 0 else 1, Bundle().apply {
                putString("title_variants", if (failure == null) "passed" else "failed")
                if (failure == null) putString("orchestra_display", "passed")
                failure?.let { putString("error", it.stackTraceToString()) }
            })
        }
    }

    private fun texts(view: View): List<String> = when (view) {
        is TextView -> listOf(view.text.toString())
        is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
        else -> emptyList()
    }
}
