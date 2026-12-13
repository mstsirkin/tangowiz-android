package org.tangowiz.app
import android.app.*
import android.content.Intent
import android.os.*
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import java.io.File
import org.json.*
object ResidentValidation {
 fun run(instrumentation:Instrumentation){val report=JSONObject();try{
  val ctx=instrumentation.targetContext;val log=File(Store(ctx).root,"lifecycle.jsonl");val before=if(log.exists())log.readLines().size else 0
  ResourceStore(ctx).automaticChecks=false
  val activity=instrumentation.startActivitySync(Intent(ctx,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  Store(ctx).audio=true;Store(ctx).timing=true
  fun events()=if(log.exists())log.readLines().drop(before).map{JSONObject(it)} else emptyList()
  fun count(name:String)=events().count{it.optString("event")==name}
  fun await(name:String,expected:Int=1){val deadline=SystemClock.elapsedRealtime()+90000;while(count(name)<expected){check(SystemClock.elapsedRealtime()<deadline){"Timed out: $name ($expected)"};SystemClock.sleep(100)}}
  val notifications=ctx.getSystemService(NotificationManager::class.java)
  fun notification()=notifications.activeNotifications.singleOrNull{it.id==1}?.notification
  fun action(listening:Boolean){
   val glyph=if(listening)RecognitionService.PAUSE_ICON else RecognitionService.PLAY_ICON
   val label=if(listening)"Stop listening" else "Start listening"
   val deadline=SystemClock.elapsedRealtime()+10000
   while(SystemClock.elapsedRealtime()<deadline){
    val notice=notification()
    if(notice!=null){
     var clicked=false
     instrumentation.runOnMainSync{
      val view=notice.contentView.apply(activity,FrameLayout(activity))
      val button=view.findViewById<Button>(R.id.notification_listen)
      if(button.text.toString()==glyph){
       check(button.contentDescription.toString()==label)
       check(notice.extras.getCharSequence(Notification.EXTRA_TITLE).isNullOrBlank())
       check(notice.extras.getCharSequence(Notification.EXTRA_TEXT).isNullOrBlank())
       check(notice.actions.isNullOrEmpty()&&notice.deleteIntent!=null)
       clicked=button.performClick()
      }
     }
     if(clicked)return
    }
    SystemClock.sleep(100)
   }
   error("Notification control unavailable: $label")
  }
  fun dismiss(){
   checkNotNull(notification()?.deleteIntent).send()
   val deadline=SystemClock.elapsedRealtime()+10000
   while(notification()!=null&&SystemClock.elapsedRealtime()<deadline)SystemClock.sleep(100)
   check(notification()==null){"Dismissal did not remove the notification"}
  }
  ctx.startForegroundService(Intent(ctx,RecognitionService::class.java).setAction(RecognitionService.RESUME));await("index_loaded");await("capture_started");SystemClock.sleep(3500)
  action(true);await("pause_complete")
  check(!LiveState.current.listening&&LiveState.current.resident);check(LiveState.current.error.isEmpty());check(Store(ctx).root.walkTopDown().any{it.extension=="wav"&&it.length()>44}){"No microphone audio captured"}
  val files=Store(ctx).root.walkTopDown().filter{it.isFile&&it.name!="lifecycle.jsonl"}.associate{it.absolutePath to it.length()};SystemClock.sleep(1800)
  check(files.all{(p,n)->File(p).length()==n}){"Files grew while paused"}
  check(events().count{it.optString("event")=="model_loaded"}==1);check(events().count{it.optString("event")=="index_loaded"}==1)
  action(false);await("capture_started",2);SystemClock.sleep(2500)
  val activeDismiss=notification()!!.deleteIntent!!
  dismiss();await("pause_complete",2)
  check(!LiveState.current.listening&&LiveState.current.resident&&!activity.isFinishing)
  check(notification()==null){"Session cleanup reposted a dismissed notification"}
  instrumentation.runOnMainSync{
   val buttons=ArrayList<View>()
   activity.window.decorView.findViewsWithText(buttons,"Resume identification",View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
   check(buttons.single().performClick())
  }
  await("capture_started",3)
  check(notification()!!.deleteIntent!=activeDismiss){"New listening used the old dismissal intent"}
  activeDismiss.send()
  SystemClock.sleep(500)
  check(LiveState.current.listening&&notification()!=null){"An old dismissal stopped a new session"}
  action(true);await("pause_complete",3)
  check(events().count{it.optString("event")=="model_loaded"}==1);check(events().count{it.optString("event")=="index_loaded"}==1)
  // Quickly queue Resume/Pause/Resume, proving old sessions drain before new ownership.
  action(false);ctx.startService(Intent(ctx,RecognitionService::class.java).setAction(RecognitionService.PAUSE));ctx.startForegroundService(Intent(ctx,RecognitionService::class.java).setAction(RecognitionService.RESUME));SystemClock.sleep(3000)
  val lastPause=count("pause_complete")
  ctx.startService(Intent(ctx,RecognitionService::class.java).setAction(RecognitionService.PAUSE));await("pause_complete",lastPause+1)
  check(events().none{it.optString("event")=="session_error"});check(Store(ctx).root.walkTopDown().count{it.extension=="wav"&&it.length()>44}>=2){"Resume did not capture a second session"}
  val oldBundle=ResourceStore(ctx).current()!!;val newDir=File(oldBundle.directory.parentFile,"bundle-${oldBundle.archiveHash}-${java.util.UUID.randomUUID()}").apply{mkdirs()}
  for(name in listOf("catalog.bin","nmfp.tflite")){try{java.nio.file.Files.createLink(File(newDir,name).toPath(),File(oldBundle.directory,name).toPath())}catch(e:java.nio.file.AccessDeniedException){File(oldBundle.directory,name).copyTo(File(newDir,name))}}
  File(oldBundle.directory,"verified.json").copyTo(File(newDir,"verified.json"));val active=File(oldBundle.directory.parentFile,"active.json");val pointer=JSONObject(active.readText()).put("directory",newDir.name)
  val capturesBeforeReload=count("capture_started")
  val explicitStarts=count("resume_requested")+1
  val explicitStops=count("pause_requested")
  action(false);await("capture_started",capturesBeforeReload+1)
  await("resume_requested",explicitStarts)
  val receivingNotification=checkNotNull(notification()).deleteIntent
  val atomic=android.util.AtomicFile(active);val out=atomic.startWrite();out.write(pointer.toString().toByteArray());out.fd.sync();atomic.finishWrite(out)
  ctx.startService(Intent(ctx,RecognitionService::class.java).setAction(RecognitionService.RELOAD))
  await("resources_released");await("capture_started",capturesBeforeReload+2);await("index_loaded",2)
  val readyDeadline=SystemClock.elapsedRealtime()+10000
  while(PhoneWatch.activeBundle?.directory!=newDir&&SystemClock.elapsedRealtime()<readyDeadline)SystemClock.sleep(100)
  check(PhoneWatch.activeBundle?.directory==newDir){"Recognition did not load the new active bundle"}
  check(LiveState.current.listening&&notification()?.deleteIntent==receivingNotification)
  check(count("resume_requested")==explicitStarts&&count("pause_requested")==explicitStops)
  val pauseAfterRestart=count("pause_complete")+1
  action(true);await("pause_complete",pauseAfterRestart)
  val capturesWhilePaused=count("capture_started")
  ctx.startService(Intent(ctx,RecognitionService::class.java).setAction(RecognitionService.RELOAD))
  await("resources_released",2)
  check(!LiveState.current.listening&&count("capture_started")==capturesWhilePaused)
  check(events().none{it.optString("event")=="session_error"})
  dismiss()
  check(!LiveState.current.listening&&!activity.isFinishing)
  instrumentation.runOnMainSync{
   ctx.startService(Intent(ctx,RecognitionService::class.java).setAction(RecognitionService.EXIT))
   activity.moveTaskToBack(true)
  }
  await("engine_closed");SystemClock.sleep(1200)
  check(ctx.getSystemService(NotificationManager::class.java).activeNotifications.none{it.id==1})
  check(LiveState.current.exited);check(activity.isFinishing||activity.isDestroyed)
  report.put("status","passed").put("icon_only_notification_toggle",true).put("dismissal_stops_and_hides_notification",true).put("app_start_reposts_notification",true).put("stale_dismissal_ignored",true).put("paused_notification_can_be_dismissed",true).put("pause_no_file_growth",true).put("model_index_once_across_ordinary_pauses",true).put("safe_resource_generation_reload",true).put("capture_resumed_after_catalog_reload",true).put("paused_reload_did_not_start_capture",true).put("model_loads",count("model_loaded")).put("index_loads",count("index_loaded")).put("rapid_action_race",true).put("background_exit_finishes_activity",true).put("events",JSONArray(events()))
  File(ctx.filesDir,"resident-validation.json").writeText(report.toString(2));instrumentation.finish(0,Bundle().apply{putString("report",report.toString())})
 }catch(e:Throwable){report.put("status","failed").put("error",e.stackTraceToString());File(instrumentation.targetContext.filesDir,"resident-validation.json").writeText(report.toString(2));instrumentation.finish(1,Bundle().apply{putString("error",e.stackTraceToString())})}}
}
