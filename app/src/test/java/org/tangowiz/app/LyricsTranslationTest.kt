package org.tangowiz.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.URI
import java.net.URLDecoder

class LyricsTranslationTest {
    @Test fun englishLinkPreservesOriginalPageAndChapter() {
        val original = "https://example.org/letra?tema=Coraz%C3%B3n&n=2#estrofa"
        val uri = URI(requireNotNull(LyricsTranslation.englishUrl(original)))
        assertEquals("translate.google.com", uri.host)
        assertEquals(original, URLDecoder.decode(uri.rawQuery.substringAfter("&u="), "UTF-8"))
    }

    @Test fun documentsAndVideoPagesKeepOnlyTheOriginalLink() {
        listOf("https://example.org/document.PDF?download=1",
            "https://archive.example.org/web/2026/https://example.org/document%2Epdf",
            "https://example.org/get?format=pdf", "https://drive.google.com/file/d/abcdef/view",
            "https://www.youtube.com/watch?v=12345678901", "file:/tmp/lyrics.html")
            .forEach { assertNull(it, LyricsTranslation.englishUrl(it)) }
    }
}
