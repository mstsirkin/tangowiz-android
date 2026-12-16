package org.tangowiz.app

import org.json.JSONObject

internal class WatchResultMemory {
 @Volatile private var lastIdentified: Candidate? = null

 fun onSignal(signal: VibrationSignalPolicy.Signal, identified: Candidate?) {
  if (signal == VibrationSignalPolicy.Signal.IDENTIFIED && identified != null) {
   lastIdentified = identified
  }
 }

 fun result(current: Candidate?, live: (Candidate) -> Any): Any {
  if (current != null) return live(current)
  val previous = lastIdentified ?: return JSONObject.NULL
  fun bracket(label: String): String {
   val display = if (label.endsWith(" ?")) "? " + label.removeSuffix(" ?") else label
   return if (display.isBlank()) "" else "[$display]"
  }
  // Existing watches read labels from best and require a numeric display confidence.
  return JSONObject().put("id", previous.id)
   .put("orchestra", bracket(previous.display("orchestra").take(500)))
   .put("title", bracket(previous.watchTitle().take(1000)))
   .put("singer", bracket(previous.display("singer").take(300)))
   .put("percent", 0)
 }
}
