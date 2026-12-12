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
            val variant = Candidate("variant", "Second orchestra", "Y… siempre igual?", score = .85)
            val rival = Candidate("rival", "Aníbal Troilo", "Garras", "Alberto Marino", score = .8,
                metadataAlternatives = mapOf("title" to listOf("Garras", "Pa que seguir"),
                    "singer" to listOf("Alberto Marino", "Francisco Fiorentino")))
            val ranked = listOf(leader, variant, rival)
            check(Candidate.distinctRunner(leader, ranked) == rival) { "Punctuation variant still competes for confidence" }
            val rows = OrchestraPresentation.merge(ranked)
            check(rows == listOf(leader, rival)) { "Equivalent title still occupies a second row" }

            val screen = instrumentation.startActivitySync(
                Intent(instrumentation.targetContext, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            activity = screen
            instrumentation.runOnMainSync {
                LiveState.publish(RecognitionState(best = rows[0], second = rows[1]))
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
        } catch (error: Throwable) {
            failure = error
        } finally {
            activity?.let { screen -> instrumentation.runOnMainSync { screen.finish() } }
            instrumentation.finish(if (failure == null) 0 else 1, Bundle().apply {
                putString("title_variants", if (failure == null) "passed" else "failed")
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
