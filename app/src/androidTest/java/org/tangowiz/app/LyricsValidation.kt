package org.tangowiz.app

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object LyricsValidation {
    private const val URL = "https://example.org/lyrics#words"

    private fun catalog(flag: Boolean): ByteArray {
        val strings = "\u0000recording\u0000A tango\u0000An orchestra\u0000".toByteArray()
        val sizes = intArrayOf(1024, 128, 16, 131072, 512, 16, 4, 28, strings.size)
        var next = 4096
        val offsets = sizes.map { size ->
            val offset = next
            next = (offset + size + 4095) and -4096
            offset
        }
        val end = offsets.last() + strings.size
        val data = ByteBuffer.allocate(end + if (flag) 1 else 0).order(ByteOrder.LITTLE_ENDIAN)
        data.put("TWIDX002".toByteArray())
        longArrayOf(2, 128, 64, 1, 1, 1, 1, 9).forEach { data.putLong(it) }
        sizes.forEachIndexed { index, size -> data.putLong(offsets[index].toLong()).putLong(size.toLong()) }
        if (flag) {
            data.put("TWLYRIC1".toByteArray()).putLong(end.toLong())
            data.put(end, 1)
        }
        for (lane in 1..15) data.putLong(offsets[1] + lane * 8, -1)
        data.putLong(offsets[2] + 8, 1).putLong(offsets[5] + 8, 1)
        data.putFloat(offsets[4], .9f)
        data.position(offsets[7])
        intArrayOf(1, 11, 19, 0, 0, 0, 0).forEach { data.putInt(it) }
        data.position(offsets[8])
        data.put(strings)
        return data.array()
    }

    private fun findBook(view: View): View? {
        if (view.contentDescription == "Open lyrics") return view
        if (view is ViewGroup)
            for (index in 0 until view.childCount) findBook(view.getChildAt(index))?.let { return it }
        return null
    }

    fun run(test: Instrumentation) {
        try {
            val context = test.targetContext
            fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            fun spec(bytes: ByteArray) = JSONObject().put("bytes", bytes.size).put("sha256", hash(bytes))
            fun install(flag: Boolean) {
                val catalog = catalog(flag)
                val files = linkedMapOf("catalog.bin" to catalog, "nmfp.tflite" to byteArrayOf(1))
                if (flag) files[LyricsLinks.FILE_NAME] = JSONObject().put("version", 1)
                    .put("catalog_sha256", hash(catalog))
                    .put("links", JSONObject().put("recording", URL)).toString().toByteArray()
                val archive = ByteArrayOutputStream().also { output ->
                    ZipOutputStream(output).use { zip ->
                        files.forEach { (name, bytes) ->
                            zip.putNextEntry(ZipEntry(name))
                            zip.write(bytes)
                            zip.closeEntry()
                        }
                    }
                }.toByteArray()
                val manifest = JSONObject().put("formatVersion", 2).put("bundleVersion", "lyrics-$flag")
                    .put("archive", spec(archive).put("url", "https://example.org/fixture.zip"))
                    .put("files", JSONObject().also { obj -> files.forEach { (name, bytes) -> obj.put(name, spec(bytes)) } })
                val transport = ResourceTransport { url, headers ->
                    if (url == RESOURCE_MANIFEST_URL) RemoteResponse(200, emptyMap(), manifest.toString().byteInputStream())
                    else {
                        val (from, to) = headers.getValue("Range").removePrefix("bytes=").split('-')
                        val start = from.toInt()
                        val end = to.toIntOrNull() ?: archive.lastIndex
                        RemoteResponse(206, mapOf("Content-Range" to "bytes $start-$end/${archive.size}"),
                            archive.copyOfRange(start, end + 1).inputStream())
                    }
                }
                val store = ResourceStore(context, transport, progress = {}, validate = { validateCatalogFormat(it) })
                store.automaticChecks = false
                store.check(true)
            }
            fun recognize(): Candidate {
                val bundle = checkNotNull(ResourceStore(context).current())
                val handle = NativeEngine.initFile(bundle.catalog.absolutePath)
                try {
                    val query = FloatArray(128).apply { this[0] = 1f }
                    val raw = JSONObject(NativeEngine.search(handle, query, 1, 1f, 0f))
                    val candidate = OrchestraPresentation.candidates(raw).single()
                    return checkNotNull(LyricsLinks.load(bundle).attach(candidate))
                } finally {
                    NativeEngine.close(handle)
                }
            }
            install(false)
            val legacy = recognize()
            check(!legacy.lyricsAvailable && legacy.lyricsUrl == null)
            install(true)
            val linked = recognize()
            check(linked.lyricsAvailable && linked.lyricsUrl == URL)
            val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val monitor = test.addMonitor(IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                addDataScheme("https")
                addDataAuthority("example.org", null)
                addDataPath("/lyrics", android.os.PatternMatcher.PATTERN_LITERAL)
            }, Instrumentation.ActivityResult(Activity.RESULT_OK, null), true)
            try {
                test.runOnMainSync {
                    LiveState.publish(RecognitionState(best = legacy))
                    check(findBook(activity.window.decorView) == null)
                    LiveState.publish(RecognitionState(best = linked))
                    check(checkNotNull(findBook(activity.window.decorView)).performClick())
                }
                check(monitor.hits == 1) { "Lyrics browser intent was not dispatched to the expected URL" }
            } finally {
                test.removeMonitor(monitor)
                test.runOnMainSync { activity.finish() }
            }
            test.finish(0, Bundle().apply { putString("summary", "ZIP, native flag, book visibility, browser dispatch passed") })
        } catch (failure: Throwable) {
            test.finish(1, Bundle().apply { putString("error", failure.stackTraceToString()) })
        }
    }
}
