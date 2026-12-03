package org.tangowiz.app

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import java.io.*
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.CRC32
import java.util.zip.ZipFile
import org.tensorflow.lite.Interpreter
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request

const val RESOURCE_FORMAT=2
const val RESOURCE_MANIFEST_URL="https://github.com/mstsirkin/tangowiz-android/releases/download/resources-v2/manifest.json"
const val APP_UPDATE_URL="https://github.com/mstsirkin/tangowiz-android/releases/latest"
class AppUpdateRequired(message:String):IOException(message)
fun validateCatalogFormat(bundle:BundleSnapshot){val expected="TWIDX00${bundle.formatVersion}".toByteArray(Charsets.US_ASCII);val actual=ByteArray(8);FileInputStream(bundle.catalog).use{input->var count=0;while(count<8){val n=input.read(actual,count,8-count);require(n>0){"Truncated catalog header"};count+=n}};require(actual.contentEquals(expected)){"Manifest format does not match catalog format"}}
data class ResourceState(val kind:String="idle",val message:String="",val received:Long=0,val total:Long=0)
object ResourceProgress {
 @Volatile var current=ResourceState()
 @Volatile var checkedOnlineVersion:String?=null
 val listeners=CopyOnWriteArrayList<()->Unit>()
 fun publish(value:ResourceState){current=value;listeners.forEach{it()}}
}
data class BundleSnapshot(val directory:File,val version:String,val archiveHash:String,val formatVersion:Int=1){val catalog get()=File(directory,"catalog.bin");val model get()=File(directory,"nmfp.tflite")}
data class ResourceFile(val bytes:Long,val sha256:String)
private val requiredResources = setOf("catalog.bin", "nmfp.tflite")
private val resourceSizeLimits = mapOf(
 "catalog.bin" to 8L * 1024 * 1024 * 1024,
 "nmfp.tflite" to 512L * 1024 * 1024,
 "orchestra-keywords.json" to 262144L,
 ConfidenceCalibration.FILE_NAME to 4096L,
 DjPriorTable.FILE_NAME to 4194304L,
 EndingReferenceData.FILE_NAME to EndingReferenceData.MAX_BYTES.toLong(),
 RecordingLinks.LYRICS_FILE to RecordingLinks.MAX_BYTES.toLong(),
 RecordingLinks.LISTENING_FILE to RecordingLinks.MAX_BYTES.toLong()
)

internal fun resourceNamesForInstall(declared: Set<String>): Set<String> {
 require(declared.containsAll(requiredResources))
 return declared.intersect(resourceSizeLimits.keys)
}

data class ResourceManifest(val version:String,val archiveUrl:String,val archive:ResourceFile,val files:Map<String,ResourceFile>,val json:JSONObject,val formatVersion:Int=1){
 companion object {
  fun parse(json:JSONObject):ResourceManifest {
   try{
    val format=json.getInt("formatVersion");if(format !in 1..RESOURCE_FORMAT)throw AppUpdateRequired("This resource format needs a newer app")
    val version=json.getString("bundleVersion");require(version.isNotBlank()&&version.length<=128)
    fun file(j:JSONObject,max:Long):ResourceFile{val size=j.getLong("bytes");val hash=j.getString("sha256").lowercase();require(size in 1..max&&hash.matches(Regex("[0-9a-f]{64}")));return ResourceFile(size,hash)}
    val a=json.getJSONObject("archive");val url=a.getString("url");require(URL(url).protocol=="https"||URL(url).host in setOf("127.0.0.1","localhost"))
    val declared=json.getJSONObject("files")
    val files=resourceNamesForInstall(declared.keys().asSequence().toSet()).associateWith { name ->
     file(declared.getJSONObject(name), resourceSizeLimits.getValue(name))
    }
    return ResourceManifest(version,url,file(a,9L*1024*1024*1024),files,json,format)
   }catch(e:AppUpdateRequired){throw e}catch(e:Exception){throw AppUpdateRequired("The resource manifest is incompatible; update the app")}
  }
 }
}
class RemoteResponse(val code:Int,val headers:Map<String,String>,val body:InputStream,private val done:()->Unit={}):Closeable{fun header(name:String)=headers.entries.firstOrNull{it.key.equals(name,true)}?.value;override fun close(){try{body.close()}finally{done()}}}
fun interface ResourceTransport {fun open(url:String,headers:Map<String,String>):RemoteResponse;fun cancel(){}}
class HttpResourceTransport(private val httpClient:OkHttpClient=client,private val idleTimeoutMs:Long=45000):ResourceTransport {
 companion object {
  private val client=OkHttpClient.Builder()
   .socketFactory(DownloadSocketFactory(SocketFactory.getDefault(),DownloadSocketFactory.REQUESTED_RECEIVE_BYTES){android.util.Log.i("TangoDownload",it)})
   .connectTimeout(20,TimeUnit.SECONDS).readTimeout(30,TimeUnit.SECONDS)
   .protocols(listOf(Protocol.HTTP_1_1)).followSslRedirects(false).build()
 }
 private val calls=java.util.concurrent.ConcurrentHashMap<Call,Boolean>()
 override fun cancel(){calls.keys.forEach{it.cancel()}}
 override fun open(url:String,headers:Map<String,String>):RemoteResponse {
  val request=Request.Builder().url(url).header("Accept-Encoding","identity");headers.forEach{(k,v)->request.header(k,v)}
  val call=httpClient.newCall(request.build());calls[call]=true
  try{val response=call.execute();val h=response.headers.names().associateWith{response.headers.values(it).joinToString(",")}
   return RemoteResponse(response.code,h,DownloadReadWatchdog(response.body?.byteStream()?:ByteArrayInputStream(byteArrayOf()),idleTimeoutMs){call.cancel()}){calls.remove(call);response.close()}
  }catch(e:Exception){calls.remove(call);call.cancel();throw e}
 }
}
object ResourcePins {
 val lock=Any()
 val held=mutableMapOf<String,Int>()
 fun release(bundle:BundleSnapshot){synchronized(lock){val key=bundle.directory.absolutePath;val n=(held[key]?:1)-1;if(n<=0)held.remove(key) else held[key]=n}}
}
/** Immutable generations plus an atomic pointer; network and ZIP work stay off the UI thread. */
class ResourceStore(context:Context,private val transport:ResourceTransport=HttpResourceTransport(),private val manifestUrl:String=RESOURCE_MANIFEST_URL,private val progress:(ResourceState)->Unit={ResourceProgress.publish(it)},private val validate:(BundleSnapshot)->Unit={bundle->
 var native=0L;try{validateCatalogFormat(bundle);native=NativeEngine.initFile(bundle.catalog.absolutePath);FileInputStream(bundle.model).channel.use{ch->Interpreter(ch.map(java.nio.channels.FileChannel.MapMode.READ_ONLY,0,ch.size()),Interpreter.Options().setNumThreads(1)).use{model->require(model.getInputTensor(0).shape().contentEquals(intArrayOf(1,256,33,1))&&model.getOutputTensor(0).shape().contentEquals(intArrayOf(1,128))){"Unsupported recognition model shape"}}}}finally{if(native!=0L)NativeEngine.close(native)}
},private val beforeActivationCommit:()->Unit={}){
 val root=File(context.filesDir,"resources-v1").apply{mkdirs()}
 private val pointer=AtomicFile(File(root,"active.json"))
 private val pending=File(root,"pending.json")
 private val offer=File(root,"offer.json")
 private val cancelled=java.util.concurrent.atomic.AtomicBoolean(false)
 private val prefs=context.getSharedPreferences("settings",0)
 var automaticChecks:Boolean get()=prefs.getBoolean("automatic_update_checks",false);set(value){prefs.edit().putBoolean("automatic_update_checks",value).apply()}
 fun dueAutomaticCheck()=automaticChecks&&System.currentTimeMillis()-prefs.getLong("last_resource_check",0)>24*60*60*1000L
 fun hasPending()=pending.isFile
 fun cancel(){cancelled.set(true);transport.cancel()}
 private fun checkCancelled(){if(cancelled.get()||Thread.currentThread().isInterrupted)throw InterruptedIOException("Download paused; resume to continue")}
 fun discardPartialDownloads(){
  val transient=Regex("(?:[0-9a-f]{64}\\.(?:part|single|ranges\\.json)(?:\\.bak|\\.new)?|(?:pending|offer)\\.json(?:\\.bak|\\.new)?|staging-[0-9a-f]{64})")
  root.listFiles()?.filter{transient.matches(it.name)}?.forEach{if(!it.deleteRecursively())throw IOException("Could not remove partial download")}
 }
 private fun write(file:File,j:JSONObject){val a=AtomicFile(file);val out=a.startWrite();try{out.write(j.toString().toByteArray());out.fd.sync();a.finishWrite(out)}catch(e:Exception){a.failWrite(out);throw e}}
 fun current():BundleSnapshot?=synchronized(ResourcePins.lock){runCatching{
  val j=pointer.openRead().use{JSONObject(it.bufferedReader().readText())};val m=ResourceManifest.parse(j);val directory=j.getString("directory");require(directory.matches(Regex("bundle-[a-f0-9]{64}-[a-f0-9-]{36}")));val dir=File(root,directory)
  require(File(dir,"verified.json").isFile&&m.files.filterKeys{it in setOf("catalog.bin","nmfp.tflite")}.all{(n,v)->File(dir,n).isFile&&File(dir,n).length()==v.bytes});BundleSnapshot(dir,m.version,m.archive.sha256,m.formatVersion)
 }.getOrNull()}
 fun pinCurrent():BundleSnapshot?=synchronized(ResourcePins.lock){current()?.also{val key=it.directory.absolutePath;ResourcePins.held[key]=(ResourcePins.held[key]?:0)+1}}
 fun cleanupUnused(){synchronized(ResourcePins.lock){val active=current()?.directory?.absolutePath;root.listFiles()?.filter{it.isDirectory&&it.name.startsWith("bundle-")&&it.absolutePath!=active&&it.absolutePath !in ResourcePins.held}?.forEach{it.deleteRecursively()}}}
 fun offered():ResourceManifest?=runCatching{ResourceManifest.parse(JSONObject(offer.readText()))}.getOrNull()?.takeIf{it.archive.sha256!=current()?.archiveHash}
 fun check(download:Boolean):Boolean {
  checkCancelled()
  ResourceProgress.checkedOnlineVersion=null
  progress(ResourceState("checking","Checking updates…"))
  val m=transport.open(manifestUrl,emptyMap()).use{r->
   if(r.code==404||r.code==410)throw AppUpdateRequired("Resources for this app format are no longer available")
   if(r.code!=200)throw IOException("Update check failed (HTTP ${r.code}); retry later")
   val text=r.body.readBytesLimited(128*1024).toString(Charsets.UTF_8);ResourceManifest.parse(runCatching{JSONObject(text)}.getOrElse{throw AppUpdateRequired("The resource manifest needs a newer app")})
  }
  checkCancelled()
  ResourceProgress.checkedOnlineVersion=m.version
  prefs.edit().putLong("last_resource_check",System.currentTimeMillis()).apply()
  if(current()?.archiveHash==m.archive.sha256){progress(ResourceState("ready","Up to date"));return false}
  write(offer,m.json)
  if(download){write(pending,m.json);install(m);return true}
  progress(ResourceState("available","New resources available",total=m.archive.bytes));return false
 }
 fun resume():Boolean{val m=ResourceManifest.parse(JSONObject(pending.readText()));install(m);return true}
 fun acceptOffer():Boolean{val m=offered()?:throw IOException("Check for updates first");write(pending,m.json);install(m);return true}
 private fun sha(file:File,onBytes:(Long)->Unit={}):String{var count=0L;val digest=MessageDigest.getInstance("SHA-256");file.inputStream().buffered().use{input->val b=ByteArray(262144);while(true){checkCancelled();val n=input.read(b);if(n<0)break;digest.update(b,0,n);count+=n;onBytes(count)}};return digest.digest().joinToString(""){"%02x".format(it)}}
 private fun install(m:ResourceManifest){
  checkCancelled()
  val part=File(root,"${m.archive.sha256}.part");if(part.length()>m.archive.bytes)part.delete()
  val single=File(root,"${m.archive.sha256}.single")
  if(!single.exists()&&!ParallelArchive(transport,progress,cancelled={cancelled.get()}).fetch(m,part))single.writeText("range fallback")
  if(single.exists())downloadSingle(m,part)
  val verificationTotal=m.archive.bytes+m.files.values.sumOf{it.bytes};var lastVerification=0L;var lastBytes=0L;var rawVerified=0L
  fun verification(received:Long){if(received-lastBytes<262144&&received!=verificationTotal)return;lastBytes=received;val now=System.currentTimeMillis();if(now-lastVerification>=250||received==verificationTotal){progress(ResourceState("verifying","Verifying resources…",received,verificationTotal));lastVerification=now}}
  progress(ResourceState("verifying","Verifying resources…",0,verificationTotal));if(sha(part){verification(it)}!=m.archive.sha256){part.delete();File(root,"${m.archive.sha256}.ranges.json").delete();throw IOException("Downloaded archive failed verification; retry")}
  val stage=File(root,"staging-${m.archive.sha256}");stage.deleteRecursively();stage.mkdirs()
  try{
   val seen=mutableSetOf<String>()
   ZipFile(part).use { archive ->
    val entries=archive.entries()
    val buffer=ByteArray(262144)
    while (entries.hasMoreElements()) {
     checkCancelled()
     val entry=entries.nextElement()
     val name=entry.name
     requireDownload(!name.startsWith('/') && '\\' !in name && '\u0000' !in name &&
      name.removeSuffix("/").split('/').none { it == ".." || it == "." || it.isEmpty() },
      "Unsafe resource ZIP entry")
     val expected=m.files[name] ?: continue
     requireDownload(!entry.isDirectory && seen.add(name), "Duplicate or invalid ZIP entry")
     requireDownload(entry.size==expected.bytes, "Resource ZIP size differs from manifest")
     val digest=MessageDigest.getInstance("SHA-256")
     val crc=CRC32()
     var bytes=0L
     archive.getInputStream(entry).use { input ->
      FileOutputStream(File(stage,name)).use { fileOut ->
       val out=BufferedOutputStream(fileOut,262144)
       while (true) {
        checkCancelled()
        val count=input.read(buffer)
        if (count<0) break
        bytes+=count
        requireDownload(bytes<=expected.bytes, "Resource ZIP expands beyond expected size")
        digest.update(buffer,0,count)
        crc.update(buffer,0,count)
        out.write(buffer,0,count)
        rawVerified+=count
        verification(m.archive.bytes+rawVerified)
       }
       out.flush()
       fileOut.fd.sync()
      }
     }
     requireDownload(bytes==expected.bytes && crc.value==entry.crc &&
      digest.digest().joinToString("") { "%02x".format(it) }==expected.sha256,
      "Resource file failed verification")
    }
   }
   requireDownload(seen==m.files.keys, "Incomplete resource ZIP")
   if(m.files.containsKey(EndingReferenceData.FILE_NAME)){try{EndingReferenceData.decode(File(stage,EndingReferenceData.FILE_NAME).readBytes(),m.files.getValue("catalog.bin").sha256)}catch(e:Exception){throw IOException("Musical ending data is incompatible; update app or retry",e)}}
   for (name in listOf(RecordingLinks.LYRICS_FILE, RecordingLinks.LISTENING_FILE)) {
    if (name !in m.files) continue
    try {
     RecordingLinks.decode(File(stage,name).readBytes(),m.files.getValue("catalog.bin").sha256)
    } catch (e:Exception) {
     throw IOException("Recording links are incompatible; update app or retry",e)
    }
   }
   if(m.files.containsKey(DjPriorTable.FILE_NAME)){try{val data=DjPriorTable.decode(File(stage,DjPriorTable.FILE_NAME).readBytes());require(data.catalogHash.joinToString(""){"%02x".format(it)}==m.files.getValue("catalog.bin").sha256)}catch(e:Exception){throw IOException("DJ data is incompatible; update app or retry",e)}}
   if(m.files.containsKey("orchestra-keywords.json")){try{CatalogKeywords.decode(File(stage,"orchestra-keywords.json").readBytes())}catch(e:Exception){throw IOException("Orchestra display data is incompatible; update app or retry",e)}}
   if(m.files.containsKey(ConfidenceCalibration.FILE_NAME)){try{ConfidenceCalibration.decode(File(stage,ConfidenceCalibration.FILE_NAME).readBytes())}catch(e:Exception){throw IOException("Confidence display data is incompatible; update app or retry",e)}}
   try{validate(BundleSnapshot(stage,m.version,m.archive.sha256,m.formatVersion))}catch(e:Exception){throw AppUpdateRequired("These recognition resources need a newer app")}
   write(File(stage,"verified.json"),m.json);val target=File(root,"bundle-${m.archive.sha256}-${UUID.randomUUID()}")
   synchronized(ResourcePins.lock){
   beforeActivationCommit();checkCancelled();requireDownload(stage.renameTo(target),"Cannot activate resource directory")
   val out=pointer.startWrite();try{out.write(JSONObject(m.json.toString()).put("directory",target.name).toString().toByteArray());out.fd.sync();pointer.finishWrite(out)}catch(e:Exception){pointer.failWrite(out);throw e}
   }
   pending.delete();offer.delete();part.delete();File(root,"${m.archive.sha256}.ranges.json").delete();single.delete();progress(ResourceState("ready","Resources ready"))
  }catch(e:Exception){stage.deleteRecursively();throw e}
 }
 private fun downloadSingle(m:ResourceManifest,part:File){
  var offset=part.length()
  if(offset<m.archive.bytes){
   val headers=if(offset>0)mapOf("Range" to "bytes=$offset-") else emptyMap()
   transport.open(m.archiveUrl,headers).use{r->
    if(r.code==416){if(part.length()!=m.archive.bytes){part.delete();throw IOException("Download range expired; retry to restart")}}
    else{
     if(r.code==200){offset=0}
     else if(r.code==206){val range=Regex("bytes (\\d+)-(\\d+)/(\\d+)").matchEntire(r.header("Content-Range")?:"")?:throw IOException("Invalid download range response");requireDownload(range.groupValues[1].toLong()==offset&&range.groupValues[3].toLong()==m.archive.bytes&&range.groupValues[2].toLong() in offset until m.archive.bytes,"Download range does not match the checkpoint")}
     else throw IOException("Download failed (HTTP ${r.code}); retry to continue")
     FileOutputStream(part,offset>0).use{out->var received=offset;var syncAt=offset;var updateAt=0L;val b=ByteArray(262144)
      while(true){checkCancelled();val n=r.body.read(b);if(n<0)break;requireDownload(received+n<=m.archive.bytes,"Download exceeds expected size");out.write(b,0,n);received+=n
       if(received-syncAt>=4*1024*1024){out.fd.sync();syncAt=received};val now=System.currentTimeMillis();if(now-updateAt>250){progress(ResourceState("downloading","Downloading resources",received,m.archive.bytes));updateAt=now}
      };out.fd.sync();requireDownload(received==m.archive.bytes,"Download interrupted; retry to continue")
     }
    }
   }
  }
 }
 private fun requireDownload(value:Boolean,message:String){if(!value)throw IOException(message)}
}
internal fun InputStream.readBytesLimited(max:Int):ByteArray {val out=ByteArrayOutputStream();val b=ByteArray(4096);while(true){val n=read(b);if(n<0)break;if(out.size()+n>max)throw IOException("Manifest is too large");out.write(b,0,n)};return out.toByteArray()}
