package dev.pausa.mop.core

/**
 * One GIF search result. [previewUrl] is a small looping image for the picker grid;
 * [contentUrl] is what the user sends (phase 1: appended to the message as a plain
 * link, since the notification bridge carries text only).
 */
data class Gif(
    val id: String,
    val previewUrl: String,
    val contentUrl: String,
    val description: String? = null,
)

/**
 * GIF search, isolated from the UI and from the send path. When a later phase adds
 * real bridge integrations (visitor/facade over [PlatformPlugin]), this interface is
 * the seam: richer GIF payloads or binary transfer hook in here without touching
 * the chat UI.
 */
interface GifProvider {
    /** Search for GIFs; empty query should yield trending/featured results. */
    suspend fun search(query: String, limit: Int = 20): List<Gif>
}
