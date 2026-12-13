package org.tangowiz.app

import android.app.Instrumentation
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import org.json.JSONObject
import java.io.File

/** The same test driver runs on the installed published and candidate phone APKs. */
object ReleaseControlsValidation {
 fun run(i:Instrumentation){
  val context=i.targetContext
  val store=Store(context)
  val lifecycle=File(store.root,"lifecycle.jsonl")
  val before=if(lifecycle.isFile)lifecycle.readLines().size else 0
  val notificationManager=context.getSystemService(NotificationManager::class.java)
  val report=JSONObject()
  var failure:Throwable?=null

  fun events(name:String)=if(lifecycle.isFile)lifecycle.readLines().drop(before)
   .count{runCatching{JSONObject(it).optString("event")==name}.getOrDefault(false)} else 0
  fun await(label:String,ready:()->Boolean){
   val end=SystemClock.elapsedRealtime()+60000
   while(!ready()){
    check(SystemClock.elapsedRealtime()<end){"Timed out waiting for $label"}
    SystemClock.sleep(100)
   }
  }
  fun command(action:String)=Intent(context,RecognitionService::class.java).setAction(action)
  try{
   ResourceStore(context).automaticChecks=false
   store.microphone="phone"
   i.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
   context.startForegroundService(command("RESUME"))
   await("first capture and index"){events("capture_started")==1&&PhoneWatch.engineReady}
   await("foreground notification"){notificationManager.activeNotifications.any{it.id==1}}
   val notice=notificationManager.activeNotifications.single{it.id==1}.notification
   report.put("hasTitle",!notice.extras.getCharSequence(Notification.EXTRA_TITLE).isNullOrBlank())
    .put("hasCustomControls",notice.contentView!=null)
    .put("hasDismissAction",notice.deleteIntent!=null)

   context.startService(command("RELOAD"))
   await("catalog reload"){events("resources_released")==1}
   if(LiveState.current.listening)await("resumed capture and index"){
    events("capture_started")==2&&events("index_loaded")==2&&PhoneWatch.engineReady
   }
   report.put("captureResumed",LiveState.current.listening&&events("capture_started")==2)
    .put("manualStarts",events("resume_requested"))
   notice.deleteIntent?.let{dismiss->
    dismiss.send()
    await("dismissal stops listening"){
     !LiveState.current.listening&&notificationManager.activeNotifications.none{it.id==1}
    }
    report.put("dismissedCapture",true)
   }
   report.put("status","passed")
  }catch(t:Throwable){
   failure=t;report.put("status","failed").put("error",t.stackTraceToString())
  }finally{
   runCatching{context.startService(command("EXIT"));await("service exit"){LiveState.current.exited}}
   i.finish(if(failure==null)0 else 1,Bundle().apply{putString("release_controls",report.toString())})
  }
 }
}
