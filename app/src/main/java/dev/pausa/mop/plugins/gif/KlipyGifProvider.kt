package dev.pausa.mop.plugins.gif

import dev.pausa.mop.core.Gif
import dev.pausa.mop.core.GifProvider
import android.util.Log
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * KLIPY GIF API (ex-Tenor team's platform; official Tenor replacement since it shut
 * down 2026-06-30). Key from https://partner.klipy.com (test: 100 req/h; production
 * free on request). Attribution requirement honored in the picker UI: search-input
 * placeholder is exactly "Search KLIPY".
 *
 * Phase 1 contract: results are links the chat sends as text (notification bridge
 * carries text only). Binary transfer via a future bridge plugs into [GifProvider].
 */
class KlipyGifProvider(
    private val apiKey: () -> String,
    private val customerId: () -> String,
) : GifProvider {

    override suspend fun search(query: String, limit: Int): List<Gif> {
        val key = apiKey().trim()
        if (key.isBlank()) return emptyList()
        val kind = if (query.isBlank()) {
            "trending?page=1&per_page=$limit"
        } else {
            "search?q=${URLEncoder.encode(query, "UTF-8")}&page=1&per_page=$limit"
        }
        val url = URL(
            "https://api.klipy.com/api/v1/${URLEncoder.encode(key, "UTF-8")}/gifs/$kind" +
                "&customer_id=${URLEncoder.encode(customerId(), "UTF-8")}",
        )
        val body = withContext(Dispatchers.IO) {
            var conn: HttpURLConnection? = null
            try {
                conn = url.openConnection() as HttpURLConnection
                conn.connectTimeout = 10_000
                conn.readTimeout = 10_000
                if (conn.responseCode !in 200..299) {
                    Log.w("MopGif", "HTTP ${conn.responseCode} key.len=${key.length} $kind")
                    error("klipy HTTP ${conn.responseCode}")
                }
                conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn?.disconnect()
            }
        }
        return parseKlipy(body).also { gifs ->
            Log.d("MopGif", "${kind.substringBefore('?')} → ${gifs.size} gifs (key.len=${key.length})")
        }
    }
}

private val json = Json { ignoreUnknownKeys = true }

/**
 * Pure JSON → [Gif] mapping. Official shape (docs.klipy.com): result.data.data[] with
 * per-item file.{hd,md,sm,xs}.{gif,webp,mp4}.url — a FORMAT level inside each size
 * (the third-party docs omit it; the official SDK resolves it via type-based
 * pickStaticSource). We prefer gif (animated), then webp/mp4; a flat size.url is
 * tolerated for proxy-shaped responses. Ads and items without media are skipped.
 */
internal fun parseKlipy(body: String): List<Gif> = runCatching {
    val items = json.parseToJsonElement(body)
        .jsonObject["data"]?.jsonObject?.get("data")?.jsonArray
        ?: return emptyList()
    items.mapNotNull { el ->
        val r = el.jsonObject
        if (r["type"]?.jsonPrimitive?.contentOrNull == "ad") return@mapNotNull null
        val file = r["file"]?.jsonObject ?: return@mapNotNull null
        fun urlOf(size: String): String? = file[size]?.jsonObject?.let { s ->
            s["gif"]?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
                ?: s["webp"]?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
                ?: s["mp4"]?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
                ?: s["url"]?.jsonPrimitive?.contentOrNull
        }
        val contentUrl = urlOf("hd") ?: urlOf("md") ?: urlOf("sm") ?: return@mapNotNull null
        Gif(
            id = r["slug"]?.jsonPrimitive?.contentOrNull
                ?: r["id"]?.jsonPrimitive?.contentOrNull ?: contentUrl,
            previewUrl = urlOf("md") ?: urlOf("sm") ?: urlOf("xs") ?: contentUrl,
            contentUrl = contentUrl,
            description = r["title"]?.jsonPrimitive?.contentOrNull,
        )
    }
}.getOrDefault(emptyList()) // search()'s "→ 0 gifs" log discriminates parse vs empty
