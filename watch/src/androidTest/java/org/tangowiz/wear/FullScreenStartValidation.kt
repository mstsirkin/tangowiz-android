package org.tangowiz.wear

import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import com.google.android.gms.wearable.MessageEvent
import org.json.JSONObject
import org.tangowiz.link.WearMessages

/** Checks the full-screen controls and revisioned command with synthetic phone replies. */
object FullScreenStartValidation {
 fun run(i:Instrumentation){
  val context=i.targetContext
  WatchCache.init(context)
  val original=JSONObject(WatchCache.state.toString())
  val connected=WatchCache.connected
  val error=WatchCache.error
  var revision=original.optLong("revision")+1000
  var activity:AmbientDisplayActivity?=null
  var failure:Throwable?=null
  val outstanding=WatchLink::class.java.getDeclaredField("outstanding").apply{isAccessible=true}
  val report=JSONObject()

  fun ui(block:()->Unit){
   var thrown:Throwable?=null
   i.runOnMainSync{try{block()}catch(e:Throwable){thrown=e}}
   thrown?.let{throw it}
  }
  fun field(name:String)=AmbientDisplayActivity::class.java.getDeclaredField(name).apply{isAccessible=true}
  fun state(listening:Boolean)=JSONObject().put("listening",listening).put("microphone","phone")
   .put("revision",++revision).put("updatedAt",System.currentTimeMillis()).put("ready",listening)
   .put("best",JSONObject().put("orchestra","Previous orchestra").put("title","Previous song").put("percent",0))
  fun requests()=(outstanding.get(WatchLink) as Map<*,*>).values.map{request->
   request!!.javaClass.getDeclaredField("json").apply{isAccessible=true}.get(request) as JSONObject
  }
  fun acknowledge(request:JSONObject,phoneState:JSONObject){
   val message=JSONObject().put("ok",true).put("requestId",request.getString("requestId")).put("state",phoneState)
   WatchLink.receive(object:MessageEvent{
    override fun getRequestId()=0
    override fun getSourceNodeId()="synthetic-phone"
    override fun getPath()=WearMessages.ACK_PATH
    override fun getData()=message.toString().toByteArray()
   })
  }
  try{
   ui{WatchCache.accept(state(false))}
   activity=i.startActivitySync(Intent(context,AmbientDisplayActivity::class.java)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as AmbientDisplayActivity
   i.waitForIdleSync()
   ui{
    val play=field("play").get(activity) as Button
    val orchestra=field("orchestra").get(activity) as TextView
    val song=field("song").get(activity) as TextView
    check(play.visibility==View.VISIBLE&&play.text.toString()=="▶")
    check(orchestra.visibility==View.GONE&&song.visibility==View.GONE)
    WatchCache.accept(state(true).apply{remove("best")})
    check(play.visibility==View.GONE&&orchestra.visibility==View.VISIBLE)
    WatchCache.accept(state(true).apply{remove("listening")})
    check(play.visibility==View.GONE)
    field("ambient").setBoolean(activity,true)
    WatchCache.accept(state(false))
    check(play.visibility==View.VISIBLE&&!play.isEnabled&&orchestra.visibility==View.GONE)
    field("ambient").setBoolean(activity,false)
    WatchCache.connected=true
    val paused=state(false)
    WatchCache.accept(paused)
    val seen=requests().map{it.getString("requestId")}.toSet()
    check(play.isEnabled&&play.performClick())
    fun added(kind:String)=requests().single{it.getString("requestId") !in seen&&it.optString("kind")==kind}
    check(!play.isEnabled)
    acknowledge(added("state"),paused)
    val start=added("set")
    check(start.getBoolean("listening")&&start.getLong("expectedRevision")==paused.getLong("revision"))
    check(!start.has("microphone"))
    acknowledge(start,state(true).apply{remove("best")})
    check(play.visibility==View.GONE&&orchestra.visibility==View.VISIBLE)
    check(!WatchCache.capturing)
   }
   report.put("paused_display_starts_listening_with_existing_command",true)
    .put("listening_without_match_keeps_result_view",true).put("status","passed")
  }catch(e:Throwable){
   failure=e
   report.put("status","failed").put("error",e.stackTraceToString())
  }finally{
   ui{DisplaySession.close(context);activity?.finish()}
   WatchCache::class.java.getDeclaredField("state").apply{isAccessible=true}.set(null,original)
   context.getSharedPreferences("watch-cache",0).edit().putString("state",original.toString()).commit()
   WatchCache.connected=connected;WatchCache.error=error;WatchCache.changed()
   i.finish(if(failure==null)0 else 1,Bundle().apply{putString("report",report.toString())})
  }
 }
}
