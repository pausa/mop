package dev.pausa.mop.core

import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One link's sniffed metadata; either field may be null (the card shows what it has). */
data class LinkPreview(val url: String, val title: String?, val imageUrl: String?)

object LinkPreviews {
    private const val MAX_HTML = 256_000 // meta lives in the first KBs; cap the read
    // most sites accept any UA; a real browser UA avoids the hostile-403 subset
    private const val UA =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    private val cache = ConcurrentHashMap<String, LinkPreview>()

    /** Cached once-per-session fetch; call from IO-friendly context. */
    suspend fun get(url: String): LinkPreview? = toHttps(url)?.let { https -> cache[https] ?: fetch(https) }

    /** Linkify keeps user-typed bare domains as http:// — force https (no cleartext fetch). */
    fun toHttps(url: String): String? =
        url.replaceFirst("(?i)^https?://".toRegex(), "https://").takeIf { it.startsWith("https://", true) }

    /**
     * Direct GET + og-parse; when that finds no og:image (bot-walled sites like Reddit
     * serve JS shells, some pages have none), one keyless microlink.io fallback.
     * shortcut: free tier = 5 req/day/IP (microlink.io/docs/api/basics/rate-limit),
     * fallback silently stops on 429; optional API key idea lives in ISSUES.org.
     */
    suspend fun fetch(url: String): LinkPreview? = withContext(Dispatchers.IO) {
        val page = toHttps(url) ?: return@withContext null
        val host = runCatching { URL(page).host }.getOrNull() ?: return@withContext null
        val addr = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return@withContext null
        // never probe internal/loopback hosts
        if (addr.isSiteLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress || addr.isAnyLocalAddress)
            return@withContext null
        val direct = httpGet(page, 5_000)?.let { parse(it, page) }
        if (direct?.imageUrl != null) return@withContext direct
        microlink(page) ?: direct
    }

    /** Pure: sniff og:title/<title> + og:image/twitter:image out of the page HTML. */
    fun parse(html: String, page: String): LinkPreview? {
        fun contentFor(name: String) = Regex("""<meta[^>]+(?:property|name)\s*=\s*["']$name["'][^>]*>""", RegexOption.IGNORE_CASE)
            .find(html)?.value
            ?.let { Regex("""content\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }
            ?.let(::decode)
        fun titleTag() = Regex("""<title[^>]*>([^<]{1,1500}?)</title>""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
        fun absolute(src: String) = runCatching { URL(URL(page), src).toString() }.getOrNull()

        val title = contentFor("og:title") ?: titleTag()
        val image = contentFor("og:image") ?: contentFor("twitter:image")
        return if (title == null && image == null) null
        else LinkPreview(page, title, image?.let(::absolute))
    }

    /** Pure: microlink success body {data:{title, image:{url}}} → LinkPreview; junk → null. */
    fun parseMicrolink(json: String, page: String): LinkPreview? = runCatching {
        val data = Json.parseToJsonElement(json).jsonObject["data"]?.jsonObject
        val title = data?.get("title")?.jsonPrimitive?.contentOrNull
        val image = data?.get("image")?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
        if (data == null || (title.isNullOrBlank() && image.isNullOrBlank())) null
        else LinkPreview(page, title?.takeIf(String::isNotBlank), image?.takeIf(String::isNotBlank))
    }.getOrNull()

    private suspend fun microlink(page: String): LinkPreview? {
        val q = URLEncoder.encode(page, "UTF-8")
        return httpGet("https://api.microlink.io/?url=$q", 10_000)?.let { parseMicrolink(it, page) }
    }

    private suspend fun httpGet(url: String, timeoutMs: Int): String? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.setRequestProperty("User-Agent", UA)
                if (conn.responseCode !in 200..299) return@withContext null
                val cs = conn.contentType?.substringAfter("charset=")?.takeIf { it.isNotBlank() } ?: "UTF-8"
                val reader = InputStreamReader(conn.inputStream, cs)
                val sb = StringBuilder()
                val buf = CharArray(8_192)
                while (sb.length < MAX_HTML) {
                    val n = reader.read(buf)
                    if (n <= 0) break
                    sb.append(buf, 0, n)
                }
                sb.toString()
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private val ENTITIES = listOf("&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&#39;" to "'", "&apos;" to "'")

    private fun decode(s: String) = ENTITIES.fold(s) { acc, (e, c) -> acc.replace(e, c) }
}
