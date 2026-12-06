package org.tangowiz.app

import org.json.JSONArray
import org.json.JSONObject

/** Each watch pages through a fixed timeline, even while the phone appends new matches. */
internal class WatchHistoryPages {
 private data class SnapshotKey(val peer: String, val token: String)
 private val snapshots = LinkedHashMap<SnapshotKey, List<JSONObject>>(8, 0.75f, true)

 // PhoneWatch's command worker owns these snapshots.
 fun page(peer: String, request: JSONObject, load: () -> List<JSONObject>): JSONObject {
  val query = request.optString("historyQuery")
  val paged = query.isNotEmpty()
  val requestedToken = request.optString("historyToken")
  require(query.length <= 64 && requestedToken.length <= 64) { "Invalid history request" }
  val continued = if (requestedToken.isNotEmpty()) snapshots[SnapshotKey(peer, requestedToken)] else null
  val token = if (continued != null) requestedToken else query
  val key = SnapshotKey(peer, token)
  val snapshot = if (!paged) load() else snapshots[key] ?: load().also {
   snapshots[key] = it
   if (snapshots.size > 8) snapshots.remove(snapshots.keys.first())
  }
  val offset = if (continued == null) 0 else request.optInt("historyOffset").coerceIn(0, snapshot.size)
  val rows = mutableListOf<JSONObject>()
  var bytes = 0
  for (index in snapshot.lastIndex - offset downTo 0) {
   val row = historyRow(snapshot[index])
   val size = row.toString().toByteArray(Charsets.UTF_8).size + 1
   if (rows.size == 40 || bytes + size > 85_000) break
   rows.add(row)
   bytes += size
  }
  return JSONObject().put("rows", JSONArray(rows.asReversed())).apply {
   if (paged) {
    put("historyQuery", query)
    put("historyToken", token)
    put("historyOffset", offset)
    if (offset + rows.size < snapshot.size) put("historyNextOffset", offset + rows.size)
   }
  }
 }

 private fun historyRow(row: JSONObject): JSONObject {
  val candidate = Candidate.fromJson(row)
  // The watch history UI uses these credits; retain small existing DJ records for older peers.
  val dj = row.optJSONObject("dj")?.takeIf { it.toString().length <= 2000 }
  return JSONObject()
   .put("time", row.optString("time").take(100))
   .put("orchestra", candidate.display("orchestra").take(500))
   .put("title", candidate.watchTitle().take(500))
   .put("singer", candidate.display("singer").take(300))
   .put("year", candidate.display("year").take(100))
   .put("confidence_score", row.optInt("confidence_score"))
   .put("dj", dj ?: JSONObject.NULL)
 }
}
