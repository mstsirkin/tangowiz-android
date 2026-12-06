package org.tangowiz.app

import android.app.Instrumentation
import android.os.Bundle
import org.json.JSONObject

object PreviousWatchResultValidation {
 fun run(instrumentation: Instrumentation) {
  val original = LiveState.current
  var failure: Throwable? = null
  try {
   check(!original.listening) { "This test needs an idle emulator" }
   PhoneWatch.init(instrumentation.targetContext)
   LiveState.current = RecognitionState(listening = true)
   check(PhoneWatch.state().isNull("best")) { "An empty session should start without a result" }
   val first = Candidate("first", "Miguel Caló", "Jamás retornarás", "Alberto Podestá", score = 0.9)
   LiveState.current = LiveState.current.copy(best = first)
   fun result() = PhoneWatch.state().optJSONObject("best") ?: error("Phone dropped the previous watch result")
   fun verify(orchestra: String, singer: String, title: String): JSONObject {
    val best = result()
    check(best.getString("orchestra") == orchestra && best.getString("singer") == singer &&
     best.getString("title") == title) { "Unexpected watch result: $best" }
    return best
   }
   val live = verify("Miguel Caló", "Alberto Podestá", "Jamás retornarás")
   check(live.getInt("percent") > 0)
   LiveState.current = LiveState.current.copy(best = null)
   repeat(2) {
    val previous = verify("[Miguel Caló]", "[Alberto Podestá]", "[Jamás retornarás]")
    check(previous.getInt("percent") == 0)
    check(!previous.has("score") && !previous.has("orchestraKeyword"))
    check(LiveState.current.best == null)
   }
   val second = Candidate("second", "Carlos Di Sarli", "Bahía Blanca", "Instrumental", score = 0.95)
   LiveState.current = LiveState.current.copy(best = second)
   verify("Carlos Di Sarli", "", "Bahía Blanca")
   LiveState.current = RecognitionState()
   verify("[Carlos Di Sarli]", "", "[Bahía Blanca]")
  } catch (error: Throwable) {
   failure = error
  } finally {
   LiveState.current = original
   instrumentation.finish(if (failure == null) 0 else 1, Bundle().apply {
    putString("result", failure?.stackTraceToString() ?: "Phone watch payload preserves previous results")
   })
  }
 }
}
