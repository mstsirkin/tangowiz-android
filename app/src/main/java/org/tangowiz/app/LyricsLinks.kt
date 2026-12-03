package org.tangowiz.app

import org.json.JSONObject
import java.io.File
import java.net.URI
import java.security.MessageDigest

class LyricsLinks private constructor(private val urls: Map<String, String>) {
    fun attach(candidate: Candidate?): Candidate? {
        if (candidate == null || !candidate.lyricsAvailable) return candidate
        return candidate.copy(lyricsUrl = urls[candidate.id])
    }

    companion object {
        const val FILE_NAME = "lyrics-links.json"
        const val MAX_BYTES = 16 * 1024 * 1024
        private val empty = LyricsLinks(emptyMap())

        fun decode(bytes: ByteArray, catalogHash: String): LyricsLinks {
            require(bytes.size in 1..MAX_BYTES)
            val json = JSONObject(String(bytes, Charsets.UTF_8))
            require(json.getInt("version") == 1 && json.getString("catalog_sha256") == catalogHash)
            val links = json.getJSONObject("links")
            val urls = links.keys().asSequence().associateWith { id ->
                require(id.isNotBlank())
                val value = links.get(id) as String
                val uri = URI(value)
                require((uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) &&
                    !uri.host.isNullOrBlank() && uri.rawUserInfo == null)
                value
            }
            require(urls.isNotEmpty())
            return LyricsLinks(urls)
        }

        fun load(bundle: BundleSnapshot): LyricsLinks = runCatching {
            val files = JSONObject(File(bundle.directory, "verified.json").readText())
                .getJSONObject("files")
            val spec = files.optJSONObject(FILE_NAME) ?: return empty
            val file = File(bundle.directory, FILE_NAME)
            val size = spec.getLong("bytes")
            require(size in 1..MAX_BYTES.toLong() && file.length() == size)
            val bytes = file.readBytes()
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            require(hash == spec.getString("sha256"))
            decode(bytes, files.getJSONObject("catalog.bin").getString("sha256"))
        }.getOrDefault(empty)
    }
}
