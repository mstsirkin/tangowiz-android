package org.tangowiz.app

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import org.json.JSONArray
import org.json.JSONObject
import org.tangowiz.link.WearMessages
import org.tangowiz.link.WatchUpdateSettings
import org.tangowiz.link.WearProtocol
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The phone owns effective settings. Commands are explicit, revisioned and retry-safe. */
object PhoneWatch {
 private lateinit var context:Context
 private val worker=Executors.newSingleThreadExecutor()
 private val network=Executors.newSingleThreadExecutor()
 private val haptics=Executors.newSingleThreadExecutor()
 private val stateQueued=java.util.concurrent.atomic.AtomicBoolean(false)
 private val stateDirty=java.util.concurrent.atomic.AtomicBoolean(false)
 private val peerKeywords=java.util.concurrent.ConcurrentHashMap<String,Boolean>()
 @Volatile private var captureRequested=false
 private val main=Handler(Looper.getMainLooper())
 @Volatile private var initialized=false
 @Volatile var engineReady=false
 @Volatile var activeBundle:BundleSnapshot?=null
 fun djAvailable():Boolean=DjPopularity.table(if(LiveState.current.listening)activeBundle?:ResourceStore(context).current() else ResourceStore(context).current())!=null
 @Volatile private var pendingListening:Boolean?=null
 private var lastSent=0L
 private val pushPolicy=WatchPushPolicy()
 private val historyPages=WatchHistoryPages()
 private var previousWatchResult: Candidate? = null
 private val urgentState=java.util.concurrent.atomic.AtomicBoolean(false)
 private var lastStatus=""
 fun init(ctx:Context){synchronized(this){if(initialized)return;context=ctx.applicationContext;initialized=true;LiveState.listeners.add{scheduleState()}}}
 private fun prefs()=context.getSharedPreferences("watch-link",0)
 private fun revision()=prefs().getLong("revision",0)
 private fun candidate(c:Candidate?,bundle:BundleSnapshot?,calibration:ConfidenceCalibration.Parameters):Any {
  c?:return JSONObject.NULL
  val result=JSONObject().put("id",c.id).put("orchestra",c.display("orchestra").take(500)).put("title",c.watchTitle().take(1000)).put("singer",c.display("singer").take(300)).put("year",c.display("year").take(100)).put("score",c.score).put("rankingScore",c.rankingScore).put("dj",DjPopularity.record(c)).put("percent",calibration.percent(c.rankingScore))
  CatalogKeywords.hint(bundle,c.orchestra.ifBlank{c.display("orchestra")},c.display("orchestra"))?.let{result.put("orchestraKeyword",it.json())}
  return result
 }
 private fun watchResult(current: Candidate?, bundle: BundleSnapshot?, calibration: ConfidenceCalibration.Parameters): Any {
  if (current != null) {
   previousWatchResult = current
   return candidate(current, bundle, calibration)
  }
  val previous = previousWatchResult ?: return JSONObject.NULL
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
 @Synchronized fun state():JSONObject {
  val store=Store(context);val live=LiveState.current;val bundle=ResourceStore(context).current();val calibration=ConfidenceCalibration.parameters(bundle)
  val signature="${pendingListening?:live.listening}|${store.microphone}|${store.audio}|${store.timing}|${store.watchUpdateInterval}|${store.watchImmediatePercent}|${store.dj}|${store.phoneVibration}|${store.watchVibration}|${store.phoneEndVibration}|${store.watchEndVibration}"
  if(prefs().getString("control_signature","")!=signature)prefs().edit().putString("control_signature",signature).putLong("revision",revision()+1).commit()
  return JSONObject().put("protocol",WearProtocol.VERSION).put("supportedProtocols",JSONArray(listOf(WearProtocol.VERSION))).put("capabilities",JSONArray(listOf(WearProtocol.ORCHESTRA_KEYWORD,WearProtocol.DJ_BOOST))).put("revision",revision()).put("listening",pendingListening?:live.listening)
   .put("microphone",store.microphone).put("audio",store.audio).put("timing",store.timing).put("updateIntervalMs",store.watchUpdateInterval).put("immediateUpdatePercent",store.watchImmediatePercent)
   .put("phoneVibration",store.phoneVibration).put("watchVibration",store.watchVibration)
   .put("phoneEndVibration",store.phoneEndVibration).put("watchEndVibration",store.watchEndVibration)
   .put("djEnabled",store.dj&&djAvailable()).put("djAvailable",djAvailable())
   .put("phase",if(pendingListening==true&&!live.listening)"Starting phone…" else if(live.listening&&store.microphone=="watch"&&!WatchAudioInput.connected)"Waiting for watch audio" else live.phase)
   .put("ready",engineReady&&live.listening).put("error",live.error).put("best",watchResult(live.best,bundle,calibration)).put("second",candidate(live.second,bundle,calibration)).put("updatedAt",System.currentTimeMillis())
 }
 fun vibrationSignal(signal:VibrationSignalPolicy.Signal){
  if(!initialized||!LiveState.current.listening||signal==VibrationSignalPolicy.Signal.NONE)return
  val store=Store(context);val pulses=if(signal==VibrationSignalPolicy.Signal.IDENTIFIED)1 else 2
  AudioReplay.current?.log("vibration_signal",JSONObject().put("pulses",pulses).put("phone_enabled",store.phoneVibrationEnabled(pulses)).put("watch_enabled",store.watchVibrationEnabled(pulses)).put("phone_audio_seconds",LiveState.current.seconds))
  if(AudioReplay.current?.dryRunWatch==true)return
  if(store.phoneVibrationEnabled(pulses))org.tangowiz.link.VibrationPattern.play(context,pulses)
  if(store.watchVibrationEnabled(pulses)){val sentAt=System.currentTimeMillis();val id=java.util.UUID.randomUUID().toString();haptics.execute{runCatching{
   if(System.currentTimeMillis()-sentAt>1500||!Store(context).watchVibrationEnabled(pulses)||!LiveState.current.listening)return@runCatching
   val nodes=Tasks.await(Wearable.getNodeClient(context).connectedNodes,2,TimeUnit.SECONDS)
   if(System.currentTimeMillis()-sentAt>1500)return@runCatching
   for(node in nodes.filter{it.isNearby})send(node.id,WearMessages.VIBRATION_PATH,JSONObject().put("id",id).put("pulses",pulses).put("sentAt",sentAt))
  }}}
 }
 fun awaitReplayTrace(){network.submit{}.get(15,TimeUnit.SECONDS)}
 fun peerConnected(ctx:Context){init(ctx);captureRequested=false;changed()}
 fun changed(){if(initialized)scheduleState(true)}
 private fun scheduleState(force:Boolean=false){
  if(!initialized)return
  val live=LiveState.current
  if(pendingListening==live.listening||live.exited)pendingListening=null
  val key="${live.listening}|${live.error}|${live.resident}|$engineReady"
  val displayPercent=live.best?.let{ConfidenceCalibration.percent(ResourceStore(context).current(),it.rankingScore)}?:0
  val confident=live.listening&&live.error.isEmpty()&&WatchUpdateSettings.immediate(live.best!=null,displayPercent,Store(context).watchImmediatePercent)
  val decision=pushPolicy.observe(SystemClock.elapsedRealtime(),Store(context).watchUpdateInterval,key,confident,force)
  AudioReplay.current?.log("watch_schedule",JSONObject().put("decision",decision.name).put("confident",confident).put("force",force).put("interval_ms",Store(context).watchUpdateInterval).put("immediate_percent",Store(context).watchImmediatePercent).put("current_percent",displayPercent).put("phone_audio_seconds",live.seconds))
  if(decision==WatchPushPolicy.Decision.SKIP)return
  if(decision==WatchPushPolicy.Decision.NEWLY_CONFIDENT)urgentState.set(true)
  stateDirty.set(true)
  if(stateQueued.compareAndSet(false,true))network.execute{try{do{stateDirty.set(false);publishState()}while(stateDirty.get())}finally{stateQueued.set(false);if(stateDirty.get())scheduleState(true)}}
 }
 private fun forPeer(node:String,value:JSONObject):JSONObject{if(peerKeywords[node]==true)return value;return JSONObject(value.toString()).apply{optJSONObject("best")?.remove("orchestraKeyword");optJSONObject("second")?.remove("orchestraKeyword")}}
 private fun send(node:String,path:String,value:JSONObject){val replay=AudioReplay.current;replay?.log("watch_message",JSONObject().put("path",path).put("payload",value));if(replay?.dryRunWatch==true)return;val bytes=value.toString().toByteArray();require(bytes.size<=90000){"Watch message too large"};Wearable.getMessageClient(context).sendMessage(node,path,bytes)}
 private fun publishState(){
  runCatching{
   val urgent=urgentState.getAndSet(false)
   val snapshot=state();val now=SystemClock.elapsedRealtime()
   val replay=AudioReplay.current
   val dataDue=urgent||now-lastSent>=Store(context).watchUpdateInterval
   replay?.log("watch_publish",JSONObject().put("payload",snapshot).put("urgent",urgent).put("data_item_due",dataDue).put("phone_audio_seconds",LiveState.current.seconds))
   if(replay?.dryRunWatch==true){if(dataDue)lastSent=now;return@runCatching}
   val nodes=Tasks.await(Wearable.getNodeClient(context).connectedNodes,10,TimeUnit.SECONDS)
   for(node in nodes)runCatching{send(node.id,WearMessages.STATE_PATH,forPeer(node.id,snapshot))}
   if(snapshot.optBoolean("ready")&&snapshot.optBoolean("listening")&&snapshot.optString("microphone")=="watch"&&!captureRequested&&nodes.any{it.isNearby}){captureRequested=true;requestCapture(true)}
   // Persist the latest result so a sleeping/reconnecting companion can catch up.
   if(urgent||now-lastSent>=Store(context).watchUpdateInterval){lastSent=now;val request=PutDataMapRequest.create(WearMessages.STATE_PATH);request.dataMap.putString("json",snapshot.toString());val data=request.asPutDataRequest();if(urgent)data.setUrgent();Wearable.getDataClient(context).putDataItem(data)}
  }
 }
 fun command(ctx:Context,node:String,raw:ByteArray){init(ctx);if(raw.size>16000)return;worker.execute{
  runCatching{
   val request=JSONObject(String(raw,Charsets.UTF_8));val id=request.optString("requestId");require(id.length in 1..100){"Invalid request ID"}
   val versions=request.optJSONArray("supportedProtocols")?.let{a->require(a.length() in 1..16);IntArray(a.length()){a.getInt(it)}}
   require(WearProtocol.compatible(request.optInt("protocol",1),versions)){"Update phone or watch: incompatible communication protocol"}
   val caps=request.optJSONArray("capabilities");peerKeywords[node]=caps!=null&&(0 until caps.length()).any{caps.optString(it)==WearProtocol.ORCHESTRA_KEYWORD}
   val kind=request.optString("kind");val signature=java.security.MessageDigest.getInstance("SHA-256").digest(raw).joinToString(""){"%02x".format(it)}
   val cache=JSONObject(prefs().getString("handled","{}")?:"{}");val cached=cache.optJSONObject(id)
   if(cached!=null){require(cached.optString("signature")==signature){"Request ID reused with different command"};send(node,WearMessages.ACK_PATH,cached.getJSONObject("ack"));return@execute}
   var ok=true;var error=""
   try{when(kind){
    "state"->Unit
    "reset"->{check(LiveState.current.listening){"Start identification first"};main.post{if(LiveState.current.listening)context.startService(Intent(context,RecognitionService::class.java).setAction(RecognitionService.RESET))}}
    "history"->send(node, WearMessages.HISTORY_PATH,
     historyPages.page(node, request) { Store(context).displayHistory() })
    "set"->{state();check(request.has("expectedRevision")&&request.getLong("expectedRevision")==revision()){"Settings changed; refresh and try again"};applyValues(request)}
    else->kotlin.error("Unknown watch command")
   }}catch(e:Exception){ok=false;error=e.message?:"Command failed"}
   val ack=JSONObject().put("requestId",id).put("ok",ok).put("state",forPeer(node,state()));if(error.isNotEmpty())ack.put("error",error)
   if(kind=="set"||kind=="reset"){cache.put(id,JSONObject().put("signature",signature).put("ack",ack));while(cache.length()>64)cache.remove(cache.keys().next());prefs().edit().putString("handled",cache.toString()).commit()}
   send(node,WearMessages.ACK_PATH,ack);scheduleState(true)
  }.onFailure{e->runCatching{val id=JSONObject(String(raw,Charsets.UTF_8)).optString("requestId");send(node,WearMessages.ACK_PATH,JSONObject().put("requestId",id).put("ok",false).put("error",e.message?:"Command failed").put("state",forPeer(node,state())))}}
 }}
 fun setLocal(ctx:Context,values:JSONObject){init(ctx);worker.execute{runCatching{applyValues(values)}.onFailure{e->LiveState.publish(LiveState.current.copy(error=e.message?:"Watch control failed"))};scheduleState(true)}}
 @Synchronized private fun applyValues(values:JSONObject){
  val store=Store(context);val oldSource=store.microphone
  val source=values.optString("microphone",oldSource);require(source in setOf("phone","watch")){"Unknown microphone"}
  val interval=values.optLong("updateIntervalMs",store.watchUpdateInterval);require(interval in 2000L..60000L){"Update interval must be 2–60 seconds"}
  val immediatePercent=values.optInt("immediateUpdatePercent",store.watchImmediatePercent);require(immediatePercent in 0..100){"Immediate update confidence must be 0–100%"}
  val listening=if(values.has("listening"))values.getBoolean("listening") else pendingListening?:LiveState.current.listening
  val audio=if(values.has("audio"))values.getBoolean("audio") else store.audio
  val timing=if(values.has("timing"))values.getBoolean("timing") else store.timing
  val dj=if(values.has("djEnabled"))values.getBoolean("djEnabled") else store.dj
  if(values.has("djEnabled")&&dj)check(djAvailable()){"DJ data is unavailable in this library"}
  val phoneVibration=if(values.has("phoneVibration"))values.getBoolean("phoneVibration") else store.phoneVibration
  val watchVibration=if(values.has("watchVibration"))values.getBoolean("watchVibration") else store.watchVibration
  store.phoneVibration=phoneVibration;store.watchVibration=watchVibration
  if(values.has("phoneEndVibration"))store.phoneEndVibration=values.getBoolean("phoneEndVibration")
  if(values.has("watchEndVibration"))store.watchEndVibration=values.getBoolean("watchEndVibration")
  val djChanged=store.dj!=dj;store.dj=dj
  if(djChanged)store.append(java.io.File(store.root,"settings.jsonl"),JSONObject().put("time",java.time.Instant.now().toString()).put("event","dj_setting_changed").put("djRequested",dj).put("djAvailable",djAvailable()))
  store.microphone=source;store.watchUpdateInterval=interval;store.watchImmediatePercent=immediatePercent;store.audio=audio;store.timing=timing
  pendingListening=listening
  prefs().edit().putLong("revision",revision()+1).putString("control_signature","$listening|$source|$audio|$timing|$interval|$immediatePercent|$dj|${store.phoneVibration}|${store.watchVibration}|${store.phoneEndVibration}|${store.watchEndVibration}").commit()
  if(!listening||source=="phone"){WatchAudioInput.close();captureRequested=false;network.execute{requestCapture(false)}}
  else if(oldSource!=source)captureRequested=false
  pendingListening=listening
  main.post{
   if(!listening){if(LiveState.current.resident||LiveState.current.listening)context.startService(Intent(context,RecognitionService::class.java).setAction(RecognitionService.PAUSE));else{pendingListening=null;LiveState.publish(LiveState.current.copy(listening=false))}}
   else if(LiveState.current.listening&&!(oldSource!=source&&source=="phone")){if(oldSource!=source)context.startService(Intent(context,RecognitionService::class.java).setAction(RecognitionService.RESTART));else changed()}
   else{
    runCatching{context.startActivity(Intent(context,MainActivity::class.java).setAction("WATCH_START").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))}
     .onFailure{pendingListening=null;LiveState.publish(LiveState.current.copy(error="Open TangoWiz on the phone to start listening"))}
    main.postDelayed({if(pendingListening==true&&!LiveState.current.listening){pendingListening=null;LiveState.publish(LiveState.current.copy(error="Open TangoWiz on the phone to start listening"));offerPhoneStart()}},20000)
   }
   changed()
  }
 }
 private fun requestCapture(capture:Boolean){if(capture!=(Store(context).microphone=="watch"&&(pendingListening?:LiveState.current.listening)))return;runCatching{val nodes=Tasks.await(Wearable.getNodeClient(context).connectedNodes,10,TimeUnit.SECONDS).filter{it.isNearby};if(capture&&nodes.isEmpty()){LiveState.publish(LiveState.current.copy(error="Watch not connected nearby"));return};for(node in nodes)runCatching{send(node.id,WearMessages.WATCH_REQUEST_PATH,JSONObject().put("capture",capture))}}}
 fun watchStatus(ctx:Context,node:String,raw:ByteArray){init(ctx);if(raw.size>8000)return;runCatching{val value=JSONObject(String(raw,Charsets.UTF_8));lastStatus=value.toString();if(value.optString("error").isNotEmpty()&&Store(context).microphone=="watch")LiveState.publish(LiveState.current.copy(error=value.optString("error")));changed()}}
 private fun offerPhoneStart(){
  val manager=context.getSystemService(android.app.NotificationManager::class.java)
  manager.createNotificationChannel(android.app.NotificationChannel("watch-start","Watch controls",android.app.NotificationManager.IMPORTANCE_DEFAULT))
  val intent=Intent(context,MainActivity::class.java).setAction("WATCH_START").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
  val open=android.app.PendingIntent.getActivity(context,7,intent,android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
  runCatching{manager.notify(7,android.app.Notification.Builder(context,"watch-start").setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("Start TangoWiz").setContentText("Tap to start recognition requested from your watch").setContentIntent(open).setAutoCancel(true).build())}
 }
 fun stopRemoteCapture(){if(initialized){captureRequested=false;network.execute{requestCapture(false)}}}
 fun inputError(message:String){if(initialized)main.post{if(Store(context).microphone=="watch"&&LiveState.current.listening)context.startService(Intent(context,RecognitionService::class.java).setAction(RecognitionService.RESTART).putExtra("automatic_input_restart",true).putExtra("input_error",message))}}
 fun restartInput(){if(initialized)main.post{if(Store(context).microphone=="watch"&&(pendingListening?:LiveState.current.listening))context.startService(Intent(context,RecognitionService::class.java).setAction(RecognitionService.RESTART).putExtra("automatic_input_restart",true))}}
}
