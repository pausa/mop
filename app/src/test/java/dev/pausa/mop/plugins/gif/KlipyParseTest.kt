package dev.pausa.mop.plugins.gif

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** KLIPY JSON → Gif parsing (pure JVM, no network); official docs.klipy.com shape. */
class KlipyParseTest {
    @Test
    fun `parses nested gif items - hd content and md preview`() {
        val json =
            """
            {"result":true,"data":{"has_next":true,"meta":{},"data":[
              {"id":8041071659142944,"slug":"hello-hi-662","title":"Hello","type":"gif",
               "file":{"hd":{"gif":{"url":"https://k/hd.gif"},"webp":{"url":"https://k/hd.webp"}},
                       "md":{"gif":{"url":"https://k/md.gif"},"webp":{"url":"https://k/md.webp"}}}},
              {"slug":"dog-wow","title":"excited dog",
               "file":{"md":{"webp":{"url":"https://k/dog.webp"},"gif":{"url":"https://k/dog.gif"}}}}
            ]}}
            """.trimIndent()
        val gifs = parseKlipy(json)
        assertEquals(2, gifs.size)
        assertEquals("hello-hi-662", gifs[0].id)
        assertEquals("https://k/hd.gif", gifs[0].contentUrl)
        assertEquals("https://k/md.gif", gifs[0].previewUrl)
        assertEquals("Hello", gifs[0].description)
        // no hd → md used for both; gif preferred over webp
        assertEquals("https://k/dog.gif", gifs[1].previewUrl)
        assertEquals("https://k/dog.gif", gifs[1].contentUrl)
    }

    @Test
    fun `webp falls back mp4 and flat size url is tolerated - ad and bare items skipped`() {
        val json =
            """
            {"result":true,"data":{"data":[
              {"slug":"ad1","type":"ad","width":50,"height":50,"content":"x"},
              {"slug":"bare","title":"no media","type":"gif"},
              {"slug":"webp-only","title":"w","file":{"md":{"webp":{"url":"https://k/w.webp"}}}},
              {"slug":"mp-only","title":"m","file":{"md":{"mp4":{"url":"https://k/m.mp4"}}}},
              {"slug":"flat","title":"f","file":{"hd":{"url":"https://k/flat.gif"}}}
            ]}}
            """.trimIndent()
        val gifs = parseKlipy(json)
        assertEquals(3, gifs.size) // 5 items; ad + no-media intentionally skipped
        assertEquals("https://k/w.webp", gifs[0].previewUrl)
        assertEquals("https://k/w.webp", gifs[0].contentUrl)
        assertEquals("https://k/m.mp4", gifs[1].contentUrl)
        assertEquals("https://k/flat.gif", gifs[2].contentUrl)
    }

    @Test
    fun `malformed json and empty result sets yield empty list without throwing`() {
        assertTrue(parseKlipy("<html>oops</html>").isEmpty())
        assertTrue(parseKlipy("""{"result":false,"data":null}""").isEmpty())
        assertTrue(parseKlipy("""{"result":true,"data":{"data":[]}}""").isEmpty())
    }
}
