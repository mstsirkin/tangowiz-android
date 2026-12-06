package org.tangowiz.wear

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

object HistoryPagingValidation {
 // Uses the same cached response and UI contract on the published and candidate APKs.
 fun retainedRows(instrumentation: Instrumentation) {
  val context = instrumentation.targetContext
  val original = WatchCache.history
  var activity: Activity? = null
  var failure: Throwable? = null
  fun views(root: View): List<View> = listOf(root) + if (root is ViewGroup) {
   (0 until root.childCount).flatMap { views(root.getChildAt(it)) }
  } else emptyList()
  try {
   instrumentation.runOnMainSync {
    WatchCache.acceptHistory(JSONArray().apply {
     repeat(120) { put(JSONObject().put("title", "Retained song $it")) }
    })
   }
   activity = instrumentation.startActivitySync(Intent(context, WatchHistoryActivity::class.java)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
   instrumentation.waitForIdleSync()
   val screen = views(activity.window.decorView)
   val titles = screen.filterIsInstance<ListView>().singleOrNull()?.let { list ->
    (0 until list.count).map { (list.getItemAtPosition(it) as JSONObject).getString("title") }
   } ?: views(screen.filterIsInstance<ScrollView>().single()).filterIsInstance<TextView>()
    .map { it.text.toString() }.filter { it.startsWith("Retained song ") }
   check(titles.size == 120 && titles.first() == "Retained song 119" && titles.last() == "Retained song 0") {
    "Watch rendered ${titles.size} of 120 supplied History entries"
   }
  } catch (error: Throwable) {
   failure = error
  } finally {
   instrumentation.runOnMainSync {
    activity?.finish()
    WatchCache.acceptHistory(original)
   }
   instrumentation.finish(if (failure == null) 0 else 1, Bundle().apply {
    putString("result", failure?.stackTraceToString() ?: "Watch retained all 120 supplied History entries")
   })
  }
 }

 fun run(instrumentation: Instrumentation) {
  val context = instrumentation.targetContext
  val original = WatchCache.history
  var activity: Activity? = null
  var failure: Throwable? = null
  val requestField = WatchLink::class.java.getDeclaredField("historyRequest").apply { isAccessible = true }

  fun query(): String? {
   val request = requestField.get(WatchLink) ?: return null
   val field = request.javaClass.getDeclaredField("query").apply { isAccessible = true }
   return field.get(request) as String
  }

  fun awaitQuery(previous: String? = null): String {
   val deadline = SystemClock.elapsedRealtime() + 5000
   while (SystemClock.elapsedRealtime() < deadline) {
    val next = query()
    if (next != null && next != previous) return next
    SystemClock.sleep(30)
   }
   error("Scrolling did not request the next History batch")
  }

  fun views(root: View): List<View> = listOf(root) + if (root is ViewGroup) {
   (0 until root.childCount).flatMap { views(root.getChildAt(it)) }
  } else emptyList()

  fun response(offset: Int, count: Int, next: Int?, query: String): JSONObject =
   JSONObject().put("historyQuery", query).put("historyToken", "test-history-snapshot")
    .put("historyOffset", offset).put("historyNextOffset", next)
    .put("rows", JSONArray().apply {
     for (index in offset + count - 1 downTo offset) put(JSONObject().put("title", "Song $index"))
    })

  fun accept(value: JSONObject) {
   instrumentation.runOnMainSync { WatchLink.acceptHistoryMessage(value) }
   instrumentation.waitForIdleSync()
  }

  try {
   activity = instrumentation.startActivitySync(Intent(context, WatchHistoryActivity::class.java)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
   instrumentation.waitForIdleSync()
   val views = views(activity.window.decorView)
   val list = views.filterIsInstance<ListView>().single()
   check(views.filterIsInstance<Button>().map { it.contentDescription.toString() } ==
    listOf("Refresh history", "Close history"))
   fun title(index: Int) = (list.getItemAtPosition(index) as JSONObject).getString("title")
   val firstQuery = awaitQuery()
   val first = response(0, 120, 120, firstQuery)
   accept(first)
   check(list.count == 120 && title(0) == "Song 0" && title(119) == "Song 119")
   instrumentation.runOnMainSync { list.setSelection(113) }
   instrumentation.waitForIdleSync()
   val secondQuery = awaitQuery(firstQuery)
   accept(first)
   check(list.count == 120) { "A delayed reply changed the list" }
   accept(response(120, 120, 240, secondQuery))
   check(list.count == 240 && title(0) == "Song 0" && title(239) == "Song 239")
   check(list.firstVisiblePosition >= 110) { "Appending a batch reset the scroll position" }
   instrumentation.runOnMainSync { list.setSelection(235) }
   instrumentation.waitForIdleSync()
   val lastQuery = awaitQuery(secondQuery)
   accept(response(240, 3, null, lastQuery))
   check(list.count == 243 && title(242) == "Song 242" && query() == null)
   instrumentation.runOnMainSync { list.setSelection(0) }
   instrumentation.waitForIdleSync()
   check(list.firstVisiblePosition == 0 && title(0) == "Song 0")
   WatchLink.history()
   accept(JSONObject().put("rows", JSONArray().put(JSONObject().put("title", "Legacy tango"))))
   check(list.count == 1 && title(0) == "Legacy tango")
  } catch (error: Throwable) {
   failure = error
  } finally {
   instrumentation.runOnMainSync {
    activity?.finish()
    WatchCache.acceptHistory(original)
   }
   instrumentation.finish(if (failure == null) 0 else 1, Bundle().apply {
    putString("result", failure?.stackTraceToString() ?: "Continuous scrolling retained all 243 songs across three batches")
   })
  }
 }
}
