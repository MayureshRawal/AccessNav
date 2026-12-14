package com.mayureshraval.accessnav.media

import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

/**
 * Pure-Kotlin catalog merge, recent-track history persistence, and playback
 * progress math for the YouTube Music / Media player strip and Browse sheet.
 */
object YtMusicBrowseLogic {

    enum class MediaSource {
        MEDIA_BROWSER,
        SESSION_QUEUE,
        RECENT_HISTORY,
    }

    data class TrackEntry(
        val id: String,
        val title: String,
        val artist: String,
        val artUri: String? = null,
        val mediaId: String? = null,
        val queueId: Long? = null,
        val browsable: Boolean = false,
        val source: MediaSource = MediaSource.RECENT_HISTORY,
        val pkg: String? = null,
        val artFileKey: String? = null,
        val updatedAtMs: Long = 0L,
    )

    private val PLACEHOLDER_TITLES = setOf(
        "music ready",
        "music control",
        "youtube music",
        "audio playing",
        "music player",
    )

    fun normalizeKey(title: String, artist: String): String {
        val t = title.trim().lowercase(Locale.US).replace(Regex("\\s+"), " ")
        val a = artist.trim().lowercase(Locale.US).replace(Regex("\\s+"), " ")
        return "$t|$a"
    }

    fun isRecordableTrack(title: String, artist: String, pkg: String?): Boolean {
        val cleanTitle = title.trim()
        if (cleanTitle.length < 2) return false
        if (cleanTitle.lowercase(Locale.US) in PLACEHOLDER_TITLES) return false
        if (!pkg.isNullOrBlank() && cleanTitle.equals(pkg.trim(), ignoreCase = true)) return false
        if (artist.trim().isEmpty() && pkg.isNullOrBlank()) return false
        return true
    }

    fun upsertRecent(
        existing: List<TrackEntry>,
        incoming: TrackEntry,
        maxSize: Int = 24,
    ): List<TrackEntry> {
        val key = normalizeKey(incoming.title, incoming.artist)
        val match = existing.firstOrNull { normalizeKey(it.title, it.artist) == key }
        val merged = incoming.copy(
            artUri = incoming.artUri?.takeIf { it.isNotBlank() } ?: match?.artUri,
            artFileKey = incoming.artFileKey?.takeIf { it.isNotBlank() } ?: match?.artFileKey,
            pkg = incoming.pkg?.takeIf { it.isNotBlank() } ?: match?.pkg,
            source = MediaSource.RECENT_HISTORY,
        )
        val out = ArrayList<TrackEntry>(maxSize.coerceAtLeast(1))
        out += merged
        for (item in existing) {
            if (normalizeKey(item.title, item.artist) != key) {
                out += item
                if (out.size >= maxSize) break
            }
        }
        return out
    }

    fun mergeBrowseCatalog(
        browserItems: List<TrackEntry>,
        queueItems: List<TrackEntry>,
        historyItems: List<TrackEntry>,
        maxItems: Int = 36,
    ): List<TrackEntry> {
        val out = ArrayList<TrackEntry>(maxItems.coerceAtLeast(1))
        val byKey = LinkedHashMap<String, Int>()
        fun accept(list: List<TrackEntry>) {
            for (item in list) {
                if (item.title.isBlank()) continue
                val key = if (item.browsable) {
                    "dir:${item.mediaId ?: item.id}"
                } else {
                    normalizeKey(item.title, item.artist)
                }
                val existingIdx = byKey[key]
                if (existingIdx == null) {
                    if (out.size >= maxItems) continue
                    byKey[key] = out.size
                    out += item
                } else {
                    val prev = out[existingIdx]
                    if ((prev.artUri.isNullOrBlank() && !item.artUri.isNullOrBlank()) ||
                        (prev.artFileKey.isNullOrBlank() && !item.artFileKey.isNullOrBlank()) ||
                        (prev.queueId == null && item.queueId != null) ||
                        (prev.mediaId.isNullOrBlank() && !item.mediaId.isNullOrBlank())
                    ) {
                        out[existingIdx] = prev.copy(
                            artUri = prev.artUri?.takeIf { it.isNotBlank() } ?: item.artUri,
                            artFileKey = prev.artFileKey?.takeIf { it.isNotBlank() } ?: item.artFileKey,
                            queueId = prev.queueId ?: item.queueId,
                            mediaId = prev.mediaId?.takeIf { it.isNotBlank() } ?: item.mediaId,
                        )
                    }
                }
            }
        }
        accept(browserItems)
        accept(queueItems)
        accept(historyItems)
        return out
    }

    fun computeProgressFraction(
        positionMs: Long,
        durationMs: Long,
        playing: Boolean,
        playbackSpeed: Float,
        elapsedSinceUpdateMs: Long,
    ): Float {
        if (durationMs <= 0L) return 0f
        val extra = if (playing && elapsedSinceUpdateMs > 0L) {
            val speed = if (playbackSpeed > 0f && playbackSpeed < 4f) playbackSpeed else 1f
            (elapsedSinceUpdateMs * speed).toLong()
        } else {
            0L
        }
        val effective = (positionMs.coerceAtLeast(0L) + extra).coerceIn(0L, durationMs)
        return effective.toFloat() / durationMs.toFloat()
    }

    fun safeArtFileKey(title: String, artist: String): String {
        val key = normalizeKey(title, artist)
        val hash = key.fold(0x811c9dc5.toInt()) { acc, ch -> (acc xor ch.code) * 0x01000193 }
        return "art_" + Integer.toUnsignedString(hash, 16) + ".jpg"
    }

    fun buildYtMusicWatchUrl(videoId: String): String =
        "https://music.youtube.com/watch?v=${enc(videoId.trim())}"

    fun buildYtMusicChannelUrl(browseId: String): String =
        "https://music.youtube.com/channel/${enc(browseId.trim())}"

    fun buildYtMusicSearchUrl(query: String): String =
        "https://music.youtube.com/search?q=${enc(query.trim())}"

    fun shouldDismissSheetDrag(
        dragDyPx: Float,
        sheetHeightPx: Int,
        velocityYPx: Float,
        minDragPx: Float,
    ): Boolean {
        if (dragDyPx <= 0f) return false
        val distThreshold = if (sheetHeightPx > 0) {
            minOf(sheetHeightPx * 0.24f, minDragPx)
        } else {
            minDragPx
        }
        return dragDyPx >= distThreshold || (dragDyPx >= minDragPx * 0.2f && velocityYPx >= 950f)
    }

    fun filterLocalMatches(
        query: String,
        queueItems: List<TrackEntry>,
        historyItems: List<TrackEntry>,
        limit: Int = 4,
    ): List<TrackEntry> {
        val q = query.trim().lowercase(Locale.US)
        if (q.length < 2) return emptyList()
        val combined = mergeBrowseCatalog(emptyList(), queueItems, historyItems, maxItems = 48)
        return combined.filter { item ->
            item.title.lowercase(Locale.US).contains(q) ||
                item.artist.lowercase(Locale.US).contains(q)
        }.take(limit)
    }

    fun serializeHistory(items: List<TrackEntry>): String {
        val sb = StringBuilder()
        for (item in items) {
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(enc(item.id)).append('|')
                .append(enc(item.title)).append('|')
                .append(enc(item.artist)).append('|')
                .append(enc(item.artUri.orEmpty())).append('|')
                .append(enc(item.artFileKey.orEmpty())).append('|')
                .append(enc(item.pkg.orEmpty())).append('|')
                .append(item.updatedAtMs)
        }
        return sb.toString()
    }

    fun deserializeHistory(raw: String): List<TrackEntry> {
        if (raw.isBlank()) return emptyList()
        val out = ArrayList<TrackEntry>()
        for (line in raw.lineSequence()) {
            if (line.isBlank()) continue
            val parts = line.split('|')
            if (parts.size < 3) continue
            val id = dec(parts[0])
            val title = dec(parts[1])
            val artist = dec(parts[2])
            if (title.isBlank()) continue
            val artUri = parts.getOrNull(3)?.let { dec(it) }?.takeIf { it.isNotBlank() }
            val artFileKey = parts.getOrNull(4)?.let { dec(it) }?.takeIf { it.isNotBlank() }
            val pkg = parts.getOrNull(5)?.let { dec(it) }?.takeIf { it.isNotBlank() }
            val updatedAt = parts.getOrNull(6)?.toLongOrNull() ?: 0L
            out += TrackEntry(
                id = id.ifBlank { normalizeKey(title, artist) },
                title = title,
                artist = artist,
                artUri = artUri,
                source = MediaSource.RECENT_HISTORY,
                pkg = pkg,
                artFileKey = artFileKey,
                updatedAtMs = updatedAt,
            )
        }
        return out
    }

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")
    private fun dec(v: String): String = try {
        URLDecoder.decode(v, "UTF-8")
    } catch (_: Exception) {
        v
    }
}
