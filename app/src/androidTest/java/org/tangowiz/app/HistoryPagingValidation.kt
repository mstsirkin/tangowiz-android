package org.tangowiz.app

import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import org.json.JSONObject
import java.time.Instant

object HistoryPagingValidation {
 fun run(instrumentation: Instrumentation) {
  val context = instrumentation.targetContext
  val store = Store(context)
  val backup = if (store.history.isFile) store.history.readBytes() else null
  val cleanSetting = store.prefs.all["clean_history_enabled"] as? Boolean
  var activity: MainActivity? = null
  var failure: Throwable? = null
  var largestPacket = 0
  try {
   check(!LiveState.current.listening)
   val count = 1205
   fun row(index: Int) = JSONObject().put("time", Instant.ofEpochSecond(1700000000L + index).toString())
    .put("session", "history-paging-test").put("id", "recording-$index")
    .put("orchestra", "Test Orchestra").put("title", "Recording $index " + "á".repeat(500))
    .put("confidence_score", 90)
   synchronized(SessionFiles.lock) {
    store.history.bufferedWriter().use { file ->
     repeat(count) { index -> file.appendLine(row(index).toString()) }
    }
   }
   store.cleanHistoryEnabled = true
   val history = store.displayHistory()
   check(store.history.length() > 512_000)
   check(history.size == count) { "Phone returned ${history.size} of $count saved History entries" }
   check(history.first().getString("id") == "recording-0")

   val pages = WatchHistoryPages()
   val collected = mutableListOf<String>()
   val shortRows = history.mapIndexed { index, row ->
    JSONObject(row.toString()).put("title", "Recording $index")
   }
   val largePage = pages.page("test-watch", JSONObject().put("historyQuery", "short-credits")) { shortRows }
   check(largePage.getJSONArray("rows").length() == 120)
   var token = ""
   var offset = 0
   var pageNumber = 0
   do {
    val request = JSONObject().put("historyQuery", "page-${pageNumber++}")
     .put("historyToken", token).put("historyOffset", offset)
    val response = pages.page("test-watch", request, store::displayHistory)
    val bytes = response.toString().toByteArray(Charsets.UTF_8).size
    check(bytes <= 85_000)
    largestPacket = maxOf(largestPacket, bytes)
    check(response.getInt("historyOffset") == offset)
    val rows = response.getJSONArray("rows")
    for (index in rows.length() - 1 downTo 0) {
     collected.add(rows.getJSONObject(index).getString("title").split(' ')[1])
    }
    if (token.isEmpty()) {
     // Continuing must still see the original snapshot after a new entry is saved.
     token = response.getString("historyToken")
     store.append(store.history, row(count))
    }
    offset = response.optInt("historyNextOffset", -1)
   } while (offset >= 0)
   check(collected == (count - 1 downTo 0).map(Int::toString))
   check(largestPacket > 80_000)
   val legacy = pages.page("old-watch", JSONObject(), store::displayHistory)
   check(!legacy.has("historyToken") && legacy.getJSONArray("rows").length() in 1..40)

   check(ResourceStore(context).current() != null) { "Install the test resource bundle first" }
   activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
   fun historyList(root: View): ListView? = when (root) {
    is ListView -> root
    is ViewGroup -> (0 until root.childCount).firstNotNullOfOrNull { historyList(root.getChildAt(it)) }
    else -> null
   }
   val deadline = SystemClock.elapsedRealtime() + 20_000
   var displayed = 0
   while (displayed != count + 1 && SystemClock.elapsedRealtime() < deadline) {
    instrumentation.runOnMainSync { displayed = historyList(activity!!.window.decorView)?.count ?: 0 }
    if (displayed != count + 1) SystemClock.sleep(100)
   }
   check(displayed == count + 1) { "Phone History adapter showed $displayed of ${count + 1} songs" }
  } catch (error: Throwable) {
   failure = error
  } finally {
   instrumentation.runOnMainSync { activity?.finishAndRemoveTask() }
   synchronized(SessionFiles.lock) {
    if (backup == null) store.history.delete() else store.history.writeBytes(backup)
   }
   if (cleanSetting == null) store.prefs.edit().remove("clean_history_enabled").commit()
   else store.cleanHistoryEnabled = cleanSetting
   LiveState.historyVersion.incrementAndGet()
   instrumentation.finish(if (failure == null) 0 else 1, Bundle().apply {
    putString("result", failure?.stackTraceToString() ?: "All 1,206 phone rows and complete snapshot paging verified. Largest packet: $largestPacket bytes")
   })
  }
 }
}
