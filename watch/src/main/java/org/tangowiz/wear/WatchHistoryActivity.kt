package org.tangowiz.wear

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.wear.widget.SwipeDismissFrameLayout
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A real child activity: system dismissal returns to whichever screen opened it. */
class WatchHistoryActivity : Activity() {
 private lateinit var list: ListView
 private var visible = false
 private var renderedHistory: JSONArray? = null
 private var renderedPage: WatchHistoryPage? = null
 private var loaded = 0
 private val rows = mutableListOf<JSONObject>()
 private val timeFormat = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
 private val changed: () -> Unit = { runOnUiThread { if (visible) render() } }
 private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

 private val historyAdapter = object : BaseAdapter() {
  override fun getCount() = rows.size.coerceAtLeast(1)
  override fun getItem(position: Int) = rows.getOrNull(position)
  override fun getItemId(position: Int) = position.toLong()
  override fun getView(position: Int, previous: View?, parent: ViewGroup?): View {
   val row = getItem(position)
   val label = if (row == null) "No history yet" else describe(row)
   return ((previous as? TextView) ?: TextView(this@WatchHistoryActivity).apply {
    textSize = 15f
    setTextColor(Color.WHITE)
    gravity = Gravity.CENTER
    setPadding(0, dp(5), 0, dp(5))
    maxLines = 5
    ellipsize = TextUtils.TruncateAt.END
   }).apply {
    text = label
    contentDescription = label
    setOnClickListener(if (row == null) null else View.OnClickListener { showDetails(label) })
    isClickable = row != null
   }
  }
 }

 override fun onCreate(state: Bundle?) {
  super.onCreate(state)
  WatchCache.init(this)
  val root = LinearLayout(this).apply {
   orientation = LinearLayout.VERTICAL
   setBackgroundColor(Color.BLACK)
  }
  list = ListView(this).apply {
   setPadding(dp(26), dp(32), dp(26), dp(12))
   divider = null
   adapter = historyAdapter
   setOnScrollListener(object : AbsListView.OnScrollListener {
    override fun onScrollStateChanged(view: AbsListView, state: Int) = Unit
    override fun onScroll(view: AbsListView, first: Int, visibleCount: Int, total: Int) {
     val page = renderedPage ?: return
     if (visible && visibleCount > 0 && page.nextOffset == loaded && total - first - visibleCount <= 10) {
      // Request outside the ListView layout callback.
      post { if (visible && page === renderedPage) WatchLink.loadOlder(page) }
     }
    }
   })
  }
  root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
  val footer = LinearLayout(this).apply { gravity = Gravity.CENTER }
  footer.addView(historyButton("↻", "Refresh history") { WatchLink.history() }, LinearLayout.LayoutParams(dp(48), dp(48)))
  footer.addView(historyButton("⊗", "Close history") { finish() }, LinearLayout.LayoutParams(dp(48), dp(48)))
  root.addView(footer, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(20) })
  setContentView(SwipeDismissFrameLayout(this).apply {
   addView(root)
   addCallback(object : SwipeDismissFrameLayout.Callback() {
    override fun onDismissed(layout: SwipeDismissFrameLayout) { finish() }
   })
  })
  window.decorView.isFocusableInTouchMode = true
  window.decorView.requestFocus()
  window.decorView.setOnGenericMotionListener { _, event ->
   if (event.action != MotionEvent.ACTION_SCROLL) return@setOnGenericMotionListener false
   list.smoothScrollBy((-event.getAxisValue(MotionEvent.AXIS_SCROLL) * dp(36)).toInt(), 120)
   true
  }
 }

 private fun historyButton(symbol: String, description: String, action: () -> Unit) = Button(this).apply {
  text = symbol
  textSize = 16f
  setTextColor(Color.WHITE)
  setPadding(0, 0, 0, 0)
  background = RippleDrawable(
   ColorStateList.valueOf(0x33FFFFFF), null,
   GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
  )
  contentDescription = description
  setOnClickListener { action() }
 }

 override fun onStart() {
  super.onStart()
  visible = true
  WatchCache.listeners.add(changed)
  WatchLink.history()
  render()
 }

 override fun onStop() {
  visible = false
  WatchCache.listeners.remove(changed)
  super.onStop()
 }

 private fun describe(row: JSONObject): String {
  val time = runCatching { timeFormat.format(Instant.parse(row.optString("time"))) }.getOrDefault("")
  return listOf((time + "  " + row.optString("orchestra")).trim(), row.optString("title"),
   row.optString("singer"), row.optString("year")).filter { it.isNotBlank() }.joinToString("\n")
 }

 private fun showDetails(label: String) {
  val detail = TextView(this).apply {
   text = label
   textSize = 18f
   setTextColor(Color.WHITE)
   setPadding(dp(18), dp(16), dp(18), dp(16))
  }
  AlertDialog.Builder(this).setView(ScrollView(this).apply { addView(detail) }).setPositiveButton("Close", null)
   .show().also { WatchDialog.enableSwipe(it) }
 }

 private fun append(batch: JSONArray) {
  for (index in batch.length() - 1 downTo 0) batch.optJSONObject(index)?.let(rows::add)
  loaded += batch.length()
 }

 private fun render() {
  val (latest, page) = WatchCache.historySnapshot()
  val reset = latest !== renderedHistory
  val olderPage = page?.takeIf { it !== renderedPage && it.offset > 0 }
  renderedHistory = latest
  renderedPage = page
  if (reset) {
   loaded = 0
   rows.clear()
   append(latest)
  }
  val appendPage = olderPage?.takeIf { it.offset == loaded }
  appendPage?.let { append(it.rows) }
  if (reset || appendPage != null) historyAdapter.notifyDataSetChanged()
  if (reset) list.setSelection(0)
 }
}
