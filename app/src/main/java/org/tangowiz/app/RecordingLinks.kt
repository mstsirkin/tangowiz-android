package org.tangowiz.app

import org.json.JSONObject
import java.io.File
import java.net.URI
import java.security.MessageDigest

class RecordingLinks private constructor(private val lyrics: Map<String, String>, private val listening: Map<String, String>) {
    fun attach(candidate: Candidate?): Candidate? = candidate?.copy(
        lyricsUrl = if (candidate.lyricsAvailable) lyrics[candidate.id] else null,
        listeningUrl = listening[candidate.id]
    )

    companion object {
        const val LYRICS_FILE = "lyrics-links.json"
        const val LISTENING_FILE = "listening-links.json"
        const val MAX_BYTES = 16 * 1024 * 1024

        fun decode(bytes: ByteArray, catalogHash: String): Map<String, String> {
            require(bytes.size in 1..MAX_BYTES)
            val json = JSONObject(String(bytes, Charsets.UTF_8))
            require(json.getInt("version") == 1 && json.getString("catalog_sha256") == catalogHash)
            val links = json.getJSONObject("links")
            return links.keys().asSequence().associateWith { id ->
                require(id.isNotBlank())
                val value = links.get(id) as String
                val uri = URI(value)
                require((uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) &&
                    !uri.host.isNullOrBlank() && uri.rawUserInfo == null)
                value
            }
        }

        fun load(bundle: BundleSnapshot): RecordingLinks {
            val files = runCatching {
                JSONObject(File(bundle.directory, "verified.json").readText()).getJSONObject("files")
            }.getOrNull()
            val catalogHash = files?.optJSONObject("catalog.bin")?.optString("sha256")
            return if (files == null || catalogHash.isNullOrEmpty()) RecordingLinks(emptyMap(), emptyMap())
            else RecordingLinks(loadFile(bundle, files, catalogHash, LYRICS_FILE),
                loadFile(bundle, files, catalogHash, LISTENING_FILE))
        }

        private fun loadFile(bundle: BundleSnapshot, files: JSONObject, catalogHash: String,
                             name: String): Map<String, String> = runCatching {
            val spec = files.optJSONObject(name) ?: return emptyMap()
            val file = File(bundle.directory, name)
            val size = spec.getLong("bytes")
            require(size in 1..MAX_BYTES.toLong() && file.length() == size)
            val bytes = file.readBytes()
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            require(hash == spec.getString("sha256"))
            decode(bytes, catalogHash)
        }.getOrDefault(emptyMap())
    }
}
