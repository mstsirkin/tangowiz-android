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
    private const val PDF = "https://example.org/lyrics.pdf"
    private const val LISTEN = "https://artist.bandcamp.com/track/recording"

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

    private fun findButton(view: View, description: String): View? {
        if (view.contentDescription == description) return view
        if (view is ViewGroup)
            for (index in 0 until view.childCount) findButton(view.getChildAt(index), description)?.let { return it }
        return null
    }

    fun run(test: Instrumentation) {
        try {
            val context = test.targetContext
            fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            fun spec(bytes: ByteArray) = JSONObject().put("bytes", bytes.size).put("sha256", hash(bytes))
            fun install(flag: Boolean, lyrics: String = URL, listening: Boolean = flag) {
                val catalog = catalog(flag)
                val files = linkedMapOf("catalog.bin" to catalog, "nmfp.tflite" to byteArrayOf(1))
                fun sidecar(url: String) = JSONObject().put("version", 1)
                    .put("catalog_sha256", hash(catalog))
                    .put("links", JSONObject().put("recording", url)).toString().toByteArray()
                if (flag) files[RecordingLinks.LYRICS_FILE] = sidecar(lyrics)
                if (listening) files[RecordingLinks.LISTENING_FILE] = sidecar(LISTEN)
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
                    return checkNotNull(RecordingLinks.load(bundle).attach(candidate))
                } finally {
                    NativeEngine.close(handle)
                }
            }
            install(false)
            val legacy = recognize()
            check(!legacy.lyricsAvailable && legacy.lyricsUrl == null && legacy.listeningUrl == null)
            install(false, listening = true)
            val listeningOnly = recognize()
            check(!listeningOnly.lyricsAvailable && listeningOnly.listeningUrl == LISTEN)
            install(true)
            val linked = recognize()
            check(linked.lyricsAvailable && linked.lyricsUrl == URL && linked.listeningUrl == LISTEN)
            install(true, lyrics = PDF, listening = false)
            val document = recognize()
            check(document.lyricsUrl == PDF && document.listeningUrl == null)
            val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            fun monitor(host: String, path: String) = test.addMonitor(IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                addDataScheme("https")
                addDataAuthority(host, null)
                addDataPath(path, android.os.PatternMatcher.PATTERN_LITERAL)
            }, Instrumentation.ActivityResult(Activity.RESULT_OK, null), true)
            val original = monitor("example.org", "/lyrics")
            val translation = monitor("translate.google.com", "/translate")
            val recording = monitor("artist.bandcamp.com", "/track/recording")
            val pdf = monitor("example.org", "/lyrics.pdf")
            val es = "Open original lyrics"
            val en = "Translate lyrics into English"
            val listen = "Open recording listening page"
            try {
                test.runOnMainSync {
                    fun button(description: String) = findButton(activity.window.decorView, description)
                    fun click(description: String) = check(checkNotNull(button(description)).performClick())
                    LiveState.publish(RecognitionState(best = legacy))
                    check(listOf(es, en, listen).all { button(it) == null })
                    LiveState.publish(RecognitionState(best = listeningOnly))
                    check(button(es) == null && button(en) == null && button(listen) != null)
                    LiveState.publish(RecognitionState(best = linked))
                    click(es)
                    click(en)
                    click(listen)
                    LiveState.publish(RecognitionState(best = document))
                    check(button(en) == null && button(listen) == null)
                    click(es)
                }
                check(listOf(original, translation, recording, pdf).all { it.hits == 1 }) {
                    "Expected original, translated, Bandcamp and document browser intents"
                }
            } finally {
                listOf(original, translation, recording, pdf).forEach(test::removeMonitor)
                test.runOnMainSync { activity.finish() }
            }
            test.finish(0, Bundle().apply { putString("summary", "ES, EN, PDF and Listen browser dispatch passed") })
        } catch (failure: Throwable) {
            test.finish(1, Bundle().apply { putString("error", failure.stackTraceToString()) })
        }
    }
}
