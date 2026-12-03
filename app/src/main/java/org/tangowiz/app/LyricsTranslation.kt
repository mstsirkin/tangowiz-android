package org.tangowiz.app

import java.net.URI
import java.net.URLEncoder
import java.util.Locale

internal object LyricsTranslation {
    private val document = Regex("""\.(pdf|docx?|odt|rtf|pptx?|xlsx?|txt|jpe?g|png|tiff?)(?:$|[/?&#])""")
    private val pdfFormat = Regex("""(?:[?&])(?:format|output)=pdf(?:&|$)""")
    private val unsupportedHosts = setOf("drive.google.com", "docs.google.com", "youtube.com", "youtu.be")

    fun englishUrl(original: String): String? {
        val uri = runCatching { URI(original) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (uri.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https") || uri.userInfo != null ||
            unsupportedHosts.any { host == it || host.endsWith(".$it") }) return null

        val resource = (uri.path.orEmpty() + "?" + uri.query.orEmpty()).lowercase(Locale.ROOT)
        if (document.containsMatchIn(resource) || pdfFormat.containsMatchIn(resource)) return null

        val page = URLEncoder.encode(original, "UTF-8")
        return "https://translate.google.com/translate?sl=auto&tl=en&u=$page"
    }
}
