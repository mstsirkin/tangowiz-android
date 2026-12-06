package org.tangowiz.wear

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

object HistoryPagingValidation {
 fun run(instrumentation: Instrumentation) {
  val context = instrumentation.targetContext
  val original = WatchCache.history
  var activity: Activity? = null
  var failure: Throwable? = null
  val requestField = WatchLink::class.java.getDeclaredField("historyRequest").apply { isAccessible = true }

  fun query(): String {
   val request = checkNotNull(requestField.get(WatchLink))
   val field = request.javaClass.getDeclaredField("query").apply { isAccessible = true }
   return field.get(request) as String
  }

  fun views(root: View): List<View> = listOf(root) + if (root is ViewGroup) {
   (0 until root.childCount).flatMap { views(root.getChildAt(it)) }
  } else emptyList()

  fun labels() = views(checkNotNull(activity).window.decorView).filterIsInstance<TextView>()
  fun button(title: String) {
   val view = labels().filterIsInstance<Button>().first { it.text.toString() == title }
   instrumentation.runOnMainSync { view.performClick() }
  }

  fun response(label: String, offset: Int, next: Int?, requested: String = query()): JSONObject =
   JSONObject().put("historyQuery", requested).put("historyToken", "test-history-snapshot")
    .put("historyOffset", offset).put("historyNextOffset", next)
    .put("rows", JSONArray().put(JSONObject().put("title", label)))

  fun accept(value: JSONObject) {
   instrumentation.runOnMainSync { WatchLink.acceptHistoryMessage(value) }
   instrumentation.waitForIdleSync()
  }

  try {
   activity = instrumentation.startActivitySync(Intent(context, WatchHistoryActivity::class.java)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
   instrumentation.waitForIdleSync()
   val latest = response("Latest tango", 0, 40)
   accept(latest)
   check(labels().any { it.text.toString() == "Latest tango" })
   button("Older songs")
   accept(latest)
   check(labels().any { it.text.toString() == "Latest tango" }) { "A delayed page replaced the current page" }
   accept(response("Oldest tango", 40, null))
   check(labels().any { it.text.toString() == "Oldest tango" })
   check(labels().none { it.text.toString() == "Older songs" })
   button("Newer songs")
   accept(response("Latest tango", 0, 40))
   check(labels().any { it.text.toString() == "Latest tango" })
   check(labels().none { it.text.toString() == "Newer songs" })
   WatchLink.history()
   accept(JSONObject().put("rows", JSONArray().put(JSONObject().put("title", "Legacy tango"))))
   check(labels().any { it.text.toString() == "Legacy tango" })
   check(labels().none { it.text.toString() == "Older songs" })
  } catch (error: Throwable) {
   failure = error
  } finally {
   instrumentation.runOnMainSync {
    activity?.finish()
    WatchCache.acceptHistory(original)
   }
   instrumentation.finish(if (failure == null) 0 else 1, Bundle().apply {
    putString("result", failure?.stackTraceToString() ?: "Watch older, newer and legacy History verified")
   })
  }
 }
}
