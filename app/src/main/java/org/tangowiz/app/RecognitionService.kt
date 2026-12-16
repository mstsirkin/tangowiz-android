package org.tangowiz.app

import android.app.*
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.*
import android.widget.RemoteViews
import org.json.JSONObject
import org.tensorflow.lite.Interpreter
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** One engine owner thread; capture sessions are disposable, the engine is resident. */
class RecognitionService:Service(){
 companion object {
  const val RESUME="RESUME"
  const val RESTART="RESTART"
  const val RESET="RESET"
  const val RELOAD="RELOAD"
  const val PAUSE="PAUSE"
  const val EXIT="EXIT"
  const val EXIT_ACTIVITY="org.tangowiz.app.EXIT_ACTIVITY"
  const val PLAY_ICON="▶"
  const val PAUSE_ICON="Ⅱ"
  private const val DISMISS_NOTIFICATION="DISMISS_NOTIFICATION"
  private const val NOTIFICATION_ID=1
 }
 private val stateLock=Object()
 private val runState=RecognitionRunState()
 @Volatile private var recorder:AudioRecord?=null
 @Volatile private var captureThread:Thread?=null
 private var owner:Thread?=null
 @Volatile private var recentAudio:RecentAudioWindow?=null
 private var resetLookback:ShortArray?=null
 private var wake:PowerManager.WakeLock?=null
 private val io=Executors.newSingleThreadExecutor()
 private lateinit var store:Store
 private var model:Interpreter?=null
 private var bundle:BundleSnapshot?=null
 private var native=0L
 private var modelLoads=0
 private var indexLoads=0
 private val main=Handler(Looper.getMainLooper())
 private var notificationToken:Uri?=null
 private var foreground=false
 private var destroyed=false
 override fun onBind(intent:Intent?)=null
 override fun onCreate(){super.onCreate();store=Store(this);PhoneWatch.init(this);getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("recognition","Recognition",NotificationManager.IMPORTANCE_LOW))}
 private fun event(name:String,extra:JSONObject=JSONObject()){store.append(File(store.root,"lifecycle.jsonl"),extra.put("event",name).put("time",Instant.now().toString()).put("generation",runState.generation).put("model_loads",modelLoads).put("index_loads",indexLoads))}
 private fun notification(token:Uri,listening:Boolean):Notification {
  val command=Intent(this,RecognitionService::class.java).setAction(if(listening)PAUSE else RESUME)
  val toggle=if(listening)PendingIntent.getService(this,1,command,PendingIntent.FLAG_IMMUTABLE)
   else PendingIntent.getForegroundService(this,2,command,PendingIntent.FLAG_IMMUTABLE)
  val dismiss=PendingIntent.getService(this,3,
   Intent(this,RecognitionService::class.java).setAction(DISMISS_NOTIFICATION).setData(token),PendingIntent.FLAG_IMMUTABLE)
  val open=PendingIntent.getActivity(this,4,Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE)
  val controls=RemoteViews(packageName,R.layout.recognition_notification).apply{
   setTextViewText(R.id.notification_listen,if(listening)PAUSE_ICON else PLAY_ICON)
   setContentDescription(R.id.notification_listen,if(listening)"Stop listening" else "Start listening")
   setOnClickPendingIntent(R.id.notification_listen,toggle)
  }
  return Notification.Builder(this,"recognition").setSmallIcon(android.R.drawable.ic_btn_speak_now)
   .setShowWhen(false).setOnlyAlertOnce(true).setContentIntent(open).setDeleteIntent(dismiss)
   .setCustomContentView(controls).setStyle(Notification.DecoratedCustomViewStyle()).apply{
    if(Build.VERSION.SDK_INT>=31&&listening)setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
   }.build()
 }
 private fun startRecognitionForeground(renewDismissalToken:Boolean=false){
  // A queued swipe from before an explicit start cannot stop the new session.
  val token=notificationToken?.takeUnless{renewDismissalToken}?:Uri.fromParts("recognition",java.util.UUID.randomUUID().toString(),null)
  notificationToken=token
  val notice=notification(token,true)
  if(Build.VERSION.SDK_INT>=29)startForeground(NOTIFICATION_ID,notice,if(store.microphone=="watch")android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(NOTIFICATION_ID,notice)
  foreground=true
 }
 private fun showPausedNotification(){
  val token=notificationToken?:return
  if(foreground){
   stopForeground(STOP_FOREGROUND_DETACH)
   foreground=false
  }
  getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID,notification(token,false))
 }
 private fun removeNotification(){
  notificationToken=null
  if(foreground){
   stopForeground(STOP_FOREGROUND_REMOVE)
   foreground=false
  }
  getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
 }
 private fun refreshNotification(){
  main.post{if(!runState.isListening&&!runState.isExiting)showPausedNotification()}
 }
 override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
  if(runState.isExiting)return START_NOT_STICKY
  when(intent?.action){
   EXIT->{requestExit();return START_NOT_STICKY}
   RELOAD->synchronized(stateLock){
    runState.requestReload()
    resetLookback=null;recentAudio=null
    stopCapture();releaseWake()
    WatchAudioInput.discardBuffered()
    PhoneWatch.activeBundle=null;PhoneWatch.engineReady=false
    val listening=runState.isListening
    LiveState.publish(RecognitionState(listening=listening,resident=true,phase=if(listening)"…" else "Ⅱ"))
    event("resource_reload_requested",JSONObject().put("listening_requested",listening))
    stateLock.notifyAll()
   }
   RESET->{
    synchronized(stateLock){
     if(!runState.isListening||runState.isExiting)return START_NOT_STICKY
     resetLookback=recentAudio?.snapshot()?:ShortArray(0)
     runState.invalidateCapture();stopCapture();stateLock.notifyAll()
     WatchAudioInput.discardBuffered()
     LiveState.publish(RecognitionState(listening=true,resident=true,phase="…"))
     event("manual_reset_requested",JSONObject().put("retained_samples",resetLookback!!.size))
    }
    PhoneWatch.changed()
   }
   RESTART->{
    if(intent.getBooleanExtra("automatic_input_restart",false)&&!runState.isListening)return START_NOT_STICKY
    startRecognitionForeground()
    synchronized(stateLock){runState.restart();stateLock.notifyAll()};stopCapture()
    LiveState.publish(RecognitionState(listening=true,resident=true,phase="…",error=intent.getStringExtra("input_error")?:""));event("input_restart_requested")
   }
   PAUSE,"STOP",DISMISS_NOTIFICATION->{
    val dismissed=intent?.action==DISMISS_NOTIFICATION
    if(dismissed&&(notificationToken==null||intent?.data!=notificationToken)){
     if(owner==null)stopSelfResult(startId)
     return START_NOT_STICKY
    }
    synchronized(stateLock){runState.pause();resetLookback=null;recentAudio=null;stateLock.notifyAll()}
    stopCapture();WatchAudioInput.close();releaseWake()
    LiveState.publish(RecognitionState(resident=true,phase="Ⅱ"));PhoneWatch.stopRemoteCapture();event("pause_requested")
    if(dismissed)removeNotification()
   }
   else->{
    if(runState.isExiting)return START_NOT_STICKY
    if(ResourceStore(this).current()==null){removeNotification();LiveState.publish(RecognitionState(error="Download resources first"));stopSelf();return START_NOT_STICKY}
    startRecognitionForeground(renewDismissalToken=true)
    synchronized(stateLock){runState.start();stateLock.notifyAll()}
    LiveState.publish(RecognitionState(listening=true,resident=true,phase="…"));event("resume_requested")
   }
  }
  if(!runState.isListening)showPausedNotification()
  if(owner==null)owner=Thread({engineLoop()},"tango-engine-owner").apply{start()}
  return START_NOT_STICKY
 }
 private fun active(token:Long)=runState.isActive(token)
 private fun stopCapture(){runCatching{recorder?.stop()};captureThread?.interrupt()}
 private fun releaseWake(){synchronized(stateLock){if(wake?.isHeld==true)wake?.release()}}
 private fun requestExit(){
  synchronized(stateLock){if(runState.isExiting)return;runState.exit();stateLock.notifyAll()}
  event("exit_requested");stopCapture();WatchAudioInput.close();PhoneWatch.stopRemoteCapture();releaseWake();LiveState.publish(RecognitionState(resident=true,phase="…"))
  if(owner==null){io.shutdown();finishExit()}
 }
 override fun onDestroy(){
  destroyed=true
  val wasExiting=runState.isExiting
  synchronized(stateLock){runState.exit();stateLock.notifyAll()}
  stopCapture();WatchAudioInput.close();PhoneWatch.activeBundle=null;PhoneWatch.engineReady=false;releaseWake()
  if(!wasExiting&&owner!=null)LiveState.publish(RecognitionState())
  if(owner==null)io.shutdown()
  super.onDestroy()
 }
 private fun finishExit(){main.post{
  if(destroyed)return@post
  PhoneWatch.activeBundle=null;PhoneWatch.engineReady=false
  LiveState.publish(RecognitionState(exited=true));sendBroadcast(Intent(EXIT_ACTIVITY).setPackage(packageName))
  removeNotification();stopSelf()
 }}
 private fun engineLoop(){
  try{
   while(true){
    val token=synchronized(stateLock){
     while(!runState.hasWork())stateLock.wait()
     runState.nextWork()
    }?:break
    if(token==RecognitionRunState.RELOAD_RESOURCES){model?.close();model=null;if(native!=0L)NativeEngine.close(native);native=0L;bundle?.let{ResourcePins.release(it)};bundle=null;ResourceStore(this).cleanupUnused();event("resources_released");continue}
    runSession(token)
    synchronized(stateLock){if(!runState.isListening&&!runState.isExiting){LiveState.publish(LiveState.current.copy(listening=false,resident=true,phase="Ⅱ",best=null,second=null));event("pause_complete");refreshNotification()}}
   }
  }finally{
   stopCapture();releaseWake();model?.close();model=null;if(native!=0L)NativeEngine.close(native);native=0L
   bundle?.let{ResourcePins.release(it)};bundle=null;ResourceStore(this).cleanupUnused()
   io.shutdown();runCatching{io.awaitTermination(10,java.util.concurrent.TimeUnit.SECONDS)}
   event("engine_closed");finishExit()
  }
 }
 private fun runSession(token:Long){
  val replay=AudioReplay.current
  var replaySuccess=false;var replayError="Replay stopped before completion"
  val session=(if(replay!=null)"replay-" else "")+Instant.now().toString().replace(":","-");val dir=SessionFiles.begin(store.root,session)
  var audio:WavWriter?=null;var fingerprintLog:DataOutputStream?=null;var fallbackWorker:FallbackMatcher?=null;var adaptiveWorker:AdaptiveRecognizer?=null
  val start=SystemClock.elapsedRealtimeNanos();val timings=File(dir,"timing.jsonl")
  fun timing(stage:String,t0:Long,cpu0:Long=0,extra:JSONObject=JSONObject(),process0:Long=0){if(store.timing){extra.put("stage",stage).put("time",Instant.now().toString()).put("elapsed_ms",(SystemClock.elapsedRealtimeNanos()-t0)/1e6);if(cpu0>0)extra.put("caller_thread_cpu_ms",(android.os.Debug.threadCpuTimeNanos()-cpu0)/1e6);if(process0>0)extra.put("process_cpu_ms",android.os.Process.getElapsedCpuTime()-process0);io.execute{store.append(timings,extra)}}}
  try{
   val usingWatch=replay==null&&store.microphone=="watch";val captureMode=store.phoneCaptureMode
   val ar=if(usingWatch||replay!=null)null else {
    PhoneCapture.create(captureMode)
   }
   recorder=ar
   val queue=ArrayBlockingQueue<ShortArray>(if(usingWatch)8 else 240)
   val recent=RecentAudioWindow(16000)
   val retained=synchronized(stateLock){if(!active(token))return;recentAudio=recent;resetLookback.also{resetLookback=null}}?:ShortArray(0)
   for(offset in retained.indices step 4000){val block=retained.copyOfRange(offset,minOf(offset+4000,retained.size));queue.add(block);recent.append(block)}
   event("manual_reset_seed",JSONObject().put("retained_samples",retained.size))
   synchronized(stateLock){
    if(!active(token)){ar?.release();recorder=null;return}
    ar?.startRecording();wake=(getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"TangoWiz:Recognition").apply{acquire()}
   }
   event("capture_started",JSONObject().put("source",if(replay!=null)"file-replay" else if(usingWatch)"watch" else "phone"));val captured=java.util.concurrent.atomic.AtomicLong(retained.size.toLong())
   captureThread=Thread({
    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
    try{
     var watchStream:String?=null;var captureLogged=false
     while(active(token)){
      val block:ShortArray
      if(replay!=null){
       block=replay.next()?:break
      }else if(usingWatch){
       val packet=WatchAudioInput.take()?:continue
       if(!active(token))break
       if(watchStream!=null&&watchStream!=packet.stream){WatchAudioInput.returnFirst(packet);PhoneWatch.restartInput();break}
       watchStream=packet.stream;block=packet.pcm
      }else{
       block=ShortArray(4000);var n=0
       while(n<block.size&&active(token)){val got=ar!!.read(block,n,block.size-n,AudioRecord.READ_BLOCKING);if(got<0)throw IOException("Microphone error $got");n+=got}
       if(n!=block.size)continue
      }
      if(!active(token))break
      if(!captureLogged&&ar!=null){captureLogged=true;event("capture_configuration",PhoneCapture.describe(ar).put("requested_mode",captureMode))}
      recent.append(block);queue.put(block);captured.addAndGet(block.size.toLong())
     }
    }catch(e:Exception){
     synchronized(stateLock){
      if(active(token)){runState.pause();LiveState.publish(RecognitionState(resident=true,error=e.message?:"Audio capture failed"))}
     }
    }
   },"tango-audio").apply{start()}
   var t=SystemClock.elapsedRealtimeNanos()
   if(model==null){if(bundle==null)bundle=ResourceStore(this).pinCurrent()?:throw IOException("Download resources first");FileInputStream(bundle!!.model).channel.use{ch->model=Interpreter(ch.map(java.nio.channels.FileChannel.MapMode.READ_ONLY,0,ch.size()),Interpreter.Options().setNumThreads(2))}
   modelLoads++;event("model_loaded");timing("model_load",t)}
   if(runState.isExiting)return
   if(native==0L){t=SystemClock.elapsedRealtimeNanos();native=NativeEngine.initFile(bundle!!.catalog.absolutePath);check(native!=0L){"Index initialization failed"};indexLoads++;event("index_loaded");timing("index_load",t)}
   synchronized(stateLock){
    if(!active(token))return
    PhoneWatch.activeBundle=bundle;PhoneWatch.engineReady=true;PhoneWatch.changed()
   }
   NativeEngine.reset(native)
   replay?.log("configuration",JSONObject().put("bundle_version",bundle!!.version).put("app_version",packageManager.getPackageInfo(packageName,0).versionName).put("adaptive",store.adaptiveRecognition).put("adaptive_interval",store.adaptiveInterval).put("early_answer_gate",store.earlyAnswerGate).put("dj",store.dj).put("watch_interval_ms",store.watchUpdateInterval).put("watch_immediate_percent",store.watchImmediatePercent))
   val input=ByteBuffer.allocateDirect(256*33*4).order(ByteOrder.nativeOrder());val output=ByteBuffer.allocateDirect(128*4).order(ByteOrder.nativeOrder())
   val pcmHistory=FloatArray(131072);var pcmSize=0;val nextFrame=IntArray(13);var baseSample=0L;var samples=0L;var lastLogged:Candidate?=null;var lastWinnerOnly=false;var logSecond=-60.0;var lastFallback=-30.0;var hadSignal=false
   val fallbackResult=java.util.concurrent.atomic.AtomicReference<Triple<JSONObject,Long,Long>?>(null)
   val signalGeneration=java.util.concurrent.atomic.AtomicLong(0)
   // Matcher-context resets retain indexed timing. Offline musical endpoints
   // are used for notifications only; the paired saved-phone replay guards this separation.
   val songEnd=SongEndPredictor()
   val shortWindowAgreement=ShortWindowAgreement()
   val vibration=VibrationSignalPolicy()
   val identificationSignals=IdentificationSignals()
   val warningEnd=EndingConsensus()
   val endingReferences=EndingReferenceData.load(bundle!!)
   val recordingLinks=RecordingLinks.load(bundle!!)
   val adaptive=if(store.adaptiveRecognition)AdaptiveRecognizer(bundle!!,store.adaptiveInterval){row->io.execute{store.append(File(dir,"adaptive.jsonl"),row)}} else null;adaptiveWorker=adaptive
   var fallbackEarliestSample=0L
   val fp=DataOutputStream(BufferedOutputStream(File(dir,"fingerprints.bin").outputStream()));fingerprintLog=fp
   fallbackWorker=FallbackMatcher(bundle!!){offset,speed,embedding->if(active(token))io.execute{if(active(token)){fp.writeDouble(offset.toDouble());fp.writeFloat(speed);embedding.forEach{fp.writeFloat(it)}}}}
   File(dir,"session.json").writeText(JSONObject().put("start",Instant.now().toString()).put("sample_rate",8000).put("input_source",if(replay!=null)"file-replay" else if(usingWatch)"watch" else "phone").put("fingerprint_format","big-endian: float64 query_offset_seconds, float32 speed, 128 float32 embedding; repeated records").put("confidence","Heuristic score, not calibrated probability").put("resource_format",bundle!!.formatVersion).put("bundle_version",bundle!!.version).put("archive_sha256",bundle!!.archiveHash).put("app_version",packageManager.getPackageInfo(packageName,0).versionName).toString(2))
   while(active(token)){
    val block=queue.poll(1,java.util.concurrent.TimeUnit.SECONDS)
    if(block==null){if(replay?.exhausted==true&&queue.isEmpty())break;continue}
    val saveAudio=store.audio;val audioSample=samples
    io.execute{if(saveAudio){if(audio==null)audio=WavWriter(File(dir,"microphone-${audioSample}.wav"));audio!!.write(block)}else{audio?.close();audio=null}}
    check(pcmSize+block.size<=pcmHistory.size){"PCM buffer overflow"}
    for(i in block.indices)pcmHistory[pcmSize+i]=block[i]/32768f;pcmSize+=block.size;samples+=4000
    val offset=(samples-8000)/8000.0
    if(samples<8240)continue
    var result:JSONObject?=null;var audibleWindow=false
    var agreementResult:JSONObject?=null
    // Each speed stream advances by half a second of adjusted audio.
    for(si in listOf(0)){if(!active(token))break;val speed=1f+si*.005f
    while(active(token)){
     val frame=nextFrame[si+6];val sourceStart=frame*4000.0*speed
     if(sourceStart+7999*speed+33>=samples)break
     val pcm=NativeEngine.resample(pcmHistory,sourceStart-baseSample,speed.toDouble())
     nextFrame[si+6]++
     val queryOffset=(sourceStart/8000.0).toFloat()
     val rms=SignalGate.rms(pcm)
     if(rms<SignalGate.MIN_RMS){
      shortWindowAgreement.clear();agreementResult=null
      if(hadSignal){NativeEngine.reset(native);signalGeneration.incrementAndGet()};songEnd.clear();warningEnd.clearEvidence();fallbackEarliestSample=sourceStart.toLong();hadSignal=false;audibleWindow=false;result=null;fallbackResult.set(null)
      if(store.timing)io.execute{store.append(timings,JSONObject().put("stage","silence_gate").put("query_offset",queryOffset).put("rms",rms).put("threshold",SignalGate.MIN_RMS))}
      continue
     }
     val boundary=songEnd.takeReset(queryOffset.toDouble())
     if(boundary!=null){
      shortWindowAgreement.clear();agreementResult=null
      vibration.clear();identificationSignals.clear();warningEnd.clearEvidence()
      NativeEngine.reset(native);signalGeneration.incrementAndGet();fallbackResult.set(null)
      fallbackEarliestSample=sourceStart.toLong();lastLogged=null;logSecond=-60.0
      val transition=JSONObject().put("query_offset",queryOffset).put("predicted_end",boundary.endSeconds).put("group_id",boundary.identity).put("score",boundary.score).put("observations",boundary.observations).put("support_span_seconds",boundary.spanSeconds).put("last_confirmation_age_seconds",queryOffset-boundary.lastConfirmedSeconds)
      io.execute{store.append(File(dir,"transitions.jsonl"),transition.put("time",Instant.now().toString()))}
     }
     audibleWindow=true;hadSignal=true
     t=SystemClock.elapsedRealtimeNanos();val cpu=android.os.Debug.threadCpuTimeNanos();val features=NativeEngine.features(pcm);timing("frontend",t,cpu)
     require(features.size==8448){"Invalid model frontend shape ${features.size}"};input.rewind();input.asFloatBuffer().put(features);output.rewind()
     t=SystemClock.elapsedRealtimeNanos();val inferenceCpu=android.os.Debug.threadCpuTimeNanos();val inferenceProcess=android.os.Process.getElapsedCpuTime();model!!.run(input,output);timing("fingerprint",t,inferenceCpu,process0=inferenceProcess)
     val embedding=FloatArray(128);output.rewind();output.asFloatBuffer().get(embedding);check(embedding.all{it.isFinite()}){"Invalid neural fingerprint"}
     io.execute{fp.writeDouble(queryOffset.toDouble());fp.writeFloat(speed);embedding.forEach{fp.writeFloat(it)};if(frame%4==0)fp.flush()}
     if(!active(token))break
     t=SystemClock.elapsedRealtimeNanos();val matchCpu=android.os.Debug.threadCpuTimeNanos();val matchProcess=android.os.Process.getElapsedCpuTime();val raw=NativeEngine.search(native,embedding,1,speed,queryOffset);timing("lookup_and_aggregation",t,matchCpu,JSONObject().put("query_offset",offset).put("speed",speed),process0=matchProcess);result=JSONObject(raw)
     val matched=result!!.optJSONArray("candidates")?.optJSONObject(0)
     agreementResult=null
     if(!store.disableShortWindow && result!!.optInt("frames")>=RecentNormalRecovery.RECENT_FRAMES){
      val recent=JSONObject(NativeEngine.recentResult(native,RecentNormalRecovery.RECENT_FRAMES))
      val shortCandidate=recent.optJSONArray("candidates")?.optJSONObject(0)
      if(shortWindowAgreement.observe(queryOffset.toDouble(),
        matched?.optString("groupId"),shortCandidate?.optString("groupId"),
        matched?.optDouble("score")?:Double.NaN,result!!.optInt("frames"),
        shortCandidate?.optDouble("score")?:Double.NaN,recent.optInt("frames"))){
       agreementResult=if(ShortWindowAgreement.strong(matched?.optDouble("score")?:Double.NaN,result!!.optInt("frames"))) result else recent
      }
     }else shortWindowAgreement.clear()

     if(adaptive==null&&matched!=null)endingReferences.observeMatcherReset(songEnd,queryOffset.toDouble(),matched,result!!.optInt("frames"))
    }
    }
    val earliest=(nextFrame[6]*4000.0).toLong()-80064
    val trim=(earliest-baseSample).toInt().coerceAtLeast(0);if(trim>16000){System.arraycopy(pcmHistory,trim,pcmHistory,0,pcmSize-trim);pcmSize-=trim;baseSample+=trim}
    // Buffered fingerprint stream is flushed at session close.
    if(!active(token))break
    if(adaptive!=null){
     val queryOffset=(nextFrame[6]-1)*.5
     result=adaptive.update(pcmHistory,pcmSize,baseSample,samples,queryOffset,result,native,signalGeneration.get(),fallbackEarliestSample,audibleWindow)
     if(result?.optBoolean("normalRecovery")==true){
      shortWindowAgreement.clear();agreementResult=null
      // Rebased context belongs to a new hypothesis; old worker results and end predictions cannot survive it.
      signalGeneration.incrementAndGet();fallbackResult.set(null);songEnd.clear();warningEnd.clearEvidence()
      fallbackEarliestSample=maxOf(fallbackEarliestSample,((queryOffset-(RecentNormalRecovery.RECENT_FRAMES-1)*.5)*8000).toLong())
      lastLogged=null;logSecond=-60.0
     }
     val c=result?.optJSONArray("candidates")?.optJSONObject(0)
     if(c!=null)endingReferences.observeMatcherReset(songEnd,queryOffset,c,result!!.optInt("frames"))
    }
    val primary=result?.optJSONArray("candidates")?.optJSONObject(0)
    if(!store.disableShortWindow && agreementResult!=null &&
      !ShortWindowAgreement.strong(primary?.optDouble("score")?:Double.NaN,result?.optInt("frames")?:0)){
     result=agreementResult?.put("shortWindowAgreement",true)
    }
    val candidates=OrchestraPresentation.candidates(result)
    var presentationPool=candidates
    val nativeBest=candidates.firstOrNull();var selectedResult=result
    if(adaptive==null&&audibleWindow&&offset>10&&offset-lastFallback>=30&&(nativeBest?.score?:0.0)<.60&&pcmSize>=48000&&samples-48000>=fallbackEarliestSample){
     lastFallback=offset;val fallbackGeneration=signalGeneration.get();val matchedBaseline=NativeEngine.recent(native,10);val snapshot=pcmHistory.copyOfRange(pcmSize-48000,pcmSize)
     fallbackWorker!!.start(snapshot,(samples-48000)/8000.0,RecognitionSpeeds.factors(store.recognitionSpeeds)){r,t0->val variantScore=r.optJSONArray("candidates")?.optJSONObject(0)?.optDouble("score")?:0.0;r.put("matched_duration_baseline_score",matchedBaseline);val allowed=matchedBaseline.isFinite()&&variantScore>=matchedBaseline+.08&&signalGeneration.get()==fallbackGeneration&&active(token);r.put("matched_duration_guard",allowed).put("same_signal_generation",signalGeneration.get()==fallbackGeneration);if(allowed)fallbackResult.set(Triple(r,t0,fallbackGeneration));io.execute{val row=JSONObject().put("stage","speed_fallback").put("elapsed_ms",(SystemClock.elapsedRealtimeNanos()-t0)/1e6).put("result",r);store.append(File(dir,"fallback.jsonl"),row);if(store.timing)store.append(timings,row)}}
    }
    val fallback=fallbackResult.get()
    if(audibleWindow&&fallback!=null&&fallback.third==signalGeneration.get()&&(SystemClock.elapsedRealtimeNanos()-fallback.second)<15_000_000_000L){
     val f=fallback.first.optJSONArray("candidates")?.optJSONObject(0)
     if(f!=null&&f.optDouble("score")>=.65&&f.optDouble("score")>(nativeBest?.score?:0.0)+.08){selectedResult=fallback.first;presentationPool=OrchestraPresentation.candidates(fallback.first)+candidates}
    }
    val djData=DjPopularity.table(bundle);val djRequested=store.dj
    val boosted=DjPopularity.rank(presentationPool.filter{ConfidenceVisibility.visible(ConfidenceCalibration.percent(bundle,it.score))},djData,djRequested)
    val settled=EarlyAnswerGate.visible(selectedResult?.optInt("frames")?:0,store.earlyAnswerGate)
    selectedResult=selectedResult?.let{JSONObject(it.toString()).put("dj",JSONObject().put("requested",djRequested).put("available",djData!=null).put("dataVersion",djData?.version?:""))}
    val acoustic=OrchestraPresentation.candidates(selectedResult).sortedByDescending{it.score}
    val acousticBest=acoustic.firstOrNull()
    val titleRunnerScore=Candidate.distinctRunner(acousticBest,acoustic)?.score?:0.0
    val warningConfidence=acousticBest?.let{ConfidenceCalibration.percent(bundle,it.score)}?:0
    val warningUnambiguous=acousticBest!=null&&acousticBest.score-titleRunnerScore>=.08
    val warningCandidate=acousticBest?.rawJson?.let{JSONObject(it)}
    val timelyWarning=queue.size<=2&&active(token)
    val identification=vibration.observe(offset+1,if(settled&&audibleWindow)acousticBest?.groupId else null,warningConfidence,warningUnambiguous,null,timelyWarning)
    val stableRecording=acousticBest?.takeIf { vibration.isStableIdentification(offset+1,it.groupId) }
    val presented=if(!settled)emptyList() else OrchestraPresentation.merge(boosted,stableRecording).map{it.copy(confidence=ConfidenceCalibration.percent(bundle,it.rankingScore))}.filter{ConfidenceVisibility.visible(it.confidence)};val best=recordingLinks.attach(presented.firstOrNull());val second=recordingLinks.attach(presented.getOrNull(1))
    val winnerOnly=stableRecording!=null && best?.sameRecording(stableRecording)==true
    synchronized(stateLock){
     if(active(token)){
      // Capture the confidence decision even between watch updates and with haptics muted.
      PhoneWatch.onIdentificationDecision(identification,stableRecording)
      LiveState.publish(RecognitionState(listening=true,resident=true,phase="♪",best=best,second=second,seconds=offset+1))
     }
    }
    val query=selectedResult?.optDouble("queryOffsetSeconds",(nextFrame[6]-1)*.5)?:((nextFrame[6]-1)*.5)
    val endingCandidate=warningCandidate?.let(endingReferences::candidate)
    val ending=if(settled&&audibleWindow&&warningCandidate!=null&&endingCandidate!=null){
     val raw=selectedResult?.optJSONArray("candidates")
     val rival=raw?.let{rows->(0 until rows.length()).mapNotNull{rows.optJSONObject(it)}.firstOrNull{it.optString("id")!=warningCandidate.optString("id")}}
     warningEnd.observe(query,offset+1,selectedResult?.optInt("frames")?:0,timelyWarning,endingCandidate,rival?.let{endingReferences.candidate(it)}) {
      // Independent seven-frame search on the matching speed stream, never the retained long window.
      val recent=if(adaptive!=null)adaptive.recentEndingResult(native,acousticBest!!.speed) else if(EndingVerificationStream.select(acousticBest!!.speed,1.0,false)==EndingVerificationStream.Stream.NORMAL)JSONObject(NativeEngine.recentResult(native,7)) else null
      if(recent?.optInt("frames")!=7)null else recent.optJSONArray("candidates")?.optJSONObject(0)?.let{endingReferences.candidate(it)}
     }
    }else null
    val confirmed=identification==VibrationSignalPolicy.Signal.IDENTIFIED&&timelyWarning&&
     acousticBest!=null&&best?.sameRecording(acousticBest)==true
    if(best!=null&&(confirmed||(winnerOnly&&!lastWinnerOnly)||lastLogged==null||!best.sameRecording(lastLogged!!)||best.djRequested!=lastLogged!!.djRequested||best.djAvailable!=lastLogged!!.djAvailable||best.djVersion!=lastLogged!!.djVersion||offset-logSecond>=5)){val logged=best;val raw=selectedResult;io.execute{store.result(logged,second,offset+1,session,raw,confirmed,winnerOnly)};lastLogged=best;lastWinnerOnly=winnerOnly;logSecond=offset}
    // History still receives every confirmation, even when the watch card
    // and musical deadline describe a play we already announced.
    val timely=queue.size<=2&&active(token)
    val signal=when {
     ending!=null -> VibrationSignalPolicy.Signal.ENDING
     timely && identification==VibrationSignalPolicy.Signal.IDENTIFIED &&
      !identificationSignals.shouldNotify(best.takeIf { confirmed },query,selectedResult?.optInt("frames")?:0,endingCandidate) ->
       VibrationSignalPolicy.Signal.NONE
     else -> identification
    }
    // Audio backlog would make a timely warning arrive late in the room.
    if(signal!=VibrationSignalPolicy.Signal.NONE){
     val receipt=JSONObject().put("time",Instant.now().toString()).put("signal",signal.name).put("audio_seconds",offset+1).put("predicted_end",ending?.end?:JSONObject.NULL).put("timely",timely).put("phone_enabled",store.phoneVibrationEnabled(if(signal==VibrationSignalPolicy.Signal.IDENTIFIED)1 else 2)).put("watch_enabled",store.watchVibrationEnabled(if(signal==VibrationSignalPolicy.Signal.IDENTIFIED)1 else 2))
     io.execute{store.append(File(dir,"vibration-signals.jsonl"),receipt)}
     if(timely)PhoneWatch.vibrationSignal(signal)
    }
    replay?.log("recognition_decision",JSONObject().put("frames",selectedResult?.optInt("frames")?:0).put("settled",settled).put("normal_top_score",nativeBest?.score?:JSONObject.NULL).put("selected_top_score",best?.score?:JSONObject.NULL).put("phone_audio_seconds",offset+1))
    replay?.progress(LiveState.current)
    timing("end_to_end",start,extra=JSONObject().put("audio_seconds",samples/8000.0).put("audio_to_result_lag_ms",(SystemClock.elapsedRealtimeNanos()-start)/1e6-samples/8.0).put("backlog_seconds",queue.size*.5).put("captured_seconds",captured.get()/8000.0))
   }
   replaySuccess=replay?.exhausted==true&&active(token);if(replaySuccess)replayError=""
   captureThread?.interrupt()
  }catch(e:Throwable){
   replayError=e.message?:e.javaClass.simpleName
   if(active(token)){
    val error=e.message?:e.javaClass.simpleName
    File(dir,"error.txt").writeText(e.stackTraceToString())
    synchronized(stateLock){
     if(active(token)){
      runState.pause();LiveState.publish(RecognitionState(resident=true,error=error))
      event("session_error",JSONObject().put("message",error));refreshNotification()
     }
    }
   }
  }finally{
   stopCapture();runCatching{captureThread?.join(2000)};captureThread=null;recorder?.release();recorder=null
   runCatching{adaptiveWorker?.close()}.onFailure{if(replay!=null){replaySuccess=false;replayError="Adaptive worker failed: ${it.message}"}}
   runCatching{fallbackWorker?.close()}
   io.execute{runCatching{audio?.close()};audio=null;runCatching{fingerprintLog?.close()}}
   val writesClosed=runCatching{io.submit{}.get(10,java.util.concurrent.TimeUnit.SECONDS)}.isSuccess
   releaseWake();if(native!=0L)NativeEngine.reset(native);event("session_closed",JSONObject().put("session",session));if(writesClosed)SessionFiles.end(store.root,session)
   if(replay!=null){
    runCatching{PhoneWatch.awaitReplayTrace()}.onFailure{replaySuccess=false;replayError="Watch trace did not drain"}
    synchronized(stateLock){runState.pause()}
    runCatching{File(dir,"replay.json").writeText(JSONObject().put("output",replay.directory.absolutePath).put("total_seconds",replay.totalSeconds).toString());dir.listFiles()?.filter{it.isFile}?.forEach{it.copyTo(File(replay.directory,it.name),overwrite=true)}}
    replay.finish(replaySuccess&&writesClosed,replayError);AudioReplay.release(replay)
   }
  }
 }
}

class WavWriter(val file:File):Closeable {
 private val out=RandomAccessFile(file,"rw");private var bytes=0L
 init{out.write(ByteArray(44))}
 fun write(samples:ShortArray){val b=ByteBuffer.allocate(samples.size*2).order(ByteOrder.LITTLE_ENDIAN);samples.forEach{b.putShort(it)};out.write(b.array());bytes+=b.capacity();if(bytes%32000L==0L)header()}
 private fun header(){val pos=out.filePointer;val h=ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);h.put("RIFF".toByteArray()).putInt((bytes+36).toInt()).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16).put("data".toByteArray()).putInt(bytes.toInt());out.seek(0);out.write(h.array());out.seek(pos)}
 override fun close(){header();out.close()}
}
