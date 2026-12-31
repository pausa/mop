package dev.pausa.mop.e2e

import dev.pausa.mop.core.LinkPreviews
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Link-preview parsing: og/twitter meta, <title> fallback, entity decode, relative images. */
class LinkPreviewE2E {

    private fun parse(html: String) = LinkPreviews.parse(html, "https://example.org/page")

    @Test
    fun `og meta wins and decodes entities - relative image resolves against the page`() {
        val p = parse(
            """<html><meta property="og:title" content="A &amp; B"/>""" +
                """<meta name="og:image" content="/img/cover.jpg"/></html>""",
        )
        assertEquals("A & B", p?.title)
        assertEquals("https://example.org/img/cover.jpg", p?.imageUrl)
    }

    @Test
    fun `plain title tag is the fallback when no og meta`() {
        val p = parse("<html><title>  Page Title </title></html>")
        assertEquals("Page Title", p?.title)
        assertNull(p?.imageUrl)
    }

    @Test
    fun `no title and no image parses to null`() {
        assertNull(parse("<html><body>hello</body></html>"))
    }

    @Test
    fun `microlink success body parses title and nested image url`() {
        val json = """{"status":"success","data":{"title":"Combat in progress : r/OpenMW","image":{"url":"https://share.redd.it/preview/post/1ywvy45","type":"jpg"}}}"""
        val p = LinkPreviews.parseMicrolink(json, "https://www.reddit.com/r/OpenMW/comments/1ywvy45/")
        assertEquals("Combat in progress : r/OpenMW", p?.title)
        assertEquals("https://share.redd.it/preview/post/1ywvy45", p?.imageUrl)
    }

    @Test
    fun `microlink non-success or empty body parses to null`() {
        assertNull(LinkPreviews.parseMicrolink("""{"status":"error","message":"oops"}""", "https://x.org"))
        assertNull(LinkPreviews.parseMicrolink("""{"status":"success","data":{}}""", "https://x.org"))
        assertNull(LinkPreviews.parseMicrolink("oops", "https://x.org"))
    }

    @Test
    fun `non-web and web schemes canonicalize to https for fetching`() {
        assertEquals("https://youtube.com", LinkPreviews.toHttps("http://youtube.com"))
        assertEquals("https://x.org", LinkPreviews.toHttps("HTTPS://x.org"))
        assertNull("non-web schemes never fetch", LinkPreviews.toHttps("ftp://x.org"))
        assertNull("already-bare hosts never fetch", LinkPreviews.toHttps("youtube.com"))
    }
}
