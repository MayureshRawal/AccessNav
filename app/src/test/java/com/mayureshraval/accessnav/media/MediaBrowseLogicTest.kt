package com.mayureshraval.accessnav.media

import com.mayureshraval.accessnav.media.YtMusicBrowseLogic.MediaSource
import com.mayureshraval.accessnav.media.YtMusicBrowseLogic.TrackEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaBrowseLogicTest {

    @Test fun filtersPlaceholdersAndAcceptsRealTracks() {
        assertFalse(YtMusicBrowseLogic.isRecordableTrack("Music Ready", "Tap to play", null))
        assertFalse(YtMusicBrowseLogic.isRecordableTrack("YouTube Music", "Tap Browse", null))
        assertFalse(YtMusicBrowseLogic.isRecordableTrack("com.google.android.apps.youtube.music", "Artist", "com.google.android.apps.youtube.music"))
        assertTrue(YtMusicBrowseLogic.isRecordableTrack("Woke The F*ck Up", "Jon Bellion", "com.google.android.apps.youtube.music"))
    }

    @Test fun upsertsRecentTracksWithoutLosingArtwork() {
        val initial = listOf(
            TrackEntry(
                id = "a",
                title = "Ban Ja Tu",
                artist = "Author",
                artUri = "https://lh3.googleusercontent.com/art1",
                artFileKey = "art_1.jpg",
                updatedAtMs = 100L,
            ),
            TrackEntry(
                id = "b",
                title = "Munny Right",
                artist = "Jon Bellion",
                artUri = "https://lh3.googleusercontent.com/art2",
                artFileKey = "art_2.jpg",
                updatedAtMs = 200L,
            ),
        )
        val rePlayed = TrackEntry(
            id = "b2",
            title = "Munny Right ",
            artist = "jon bellion",
            artUri = null,
            artFileKey = null,
            updatedAtMs = 300L,
        )
        val updated = YtMusicBrowseLogic.upsertRecent(initial, rePlayed, maxSize = 2)
        assertEquals(2, updated.size)
        assertEquals("Munny Right ", updated[0].title)
        assertEquals("https://lh3.googleusercontent.com/art2", updated[0].artUri)
        assertEquals("art_2.jpg", updated[0].artFileKey)
    }

    @Test fun mergesBrowserQueueAndHistoryByPriority() {
        val browser = listOf(
            TrackEntry(id = "f1", title = "Speed Dial", artist = "", mediaId = "tab:speed", browsable = true, source = MediaSource.MEDIA_BROWSER),
            TrackEntry(id = "t1", title = "He Is The Same", artist = "Jon Bellion", mediaId = "m1", source = MediaSource.MEDIA_BROWSER),
        )
        val queue = listOf(
            TrackEntry(id = "q1", title = "He Is The Same", artist = "Jon Bellion", artUri = "https://art/same.jpg", queueId = 42L, source = MediaSource.SESSION_QUEUE),
            TrackEntry(id = "q2", title = "Asal G", artist = "Artist", queueId = 43L, source = MediaSource.SESSION_QUEUE),
        )
        val history = listOf(
            TrackEntry(id = "h1", title = "Asal G", artist = "Artist", artFileKey = "art_asal.jpg", source = MediaSource.RECENT_HISTORY),
            TrackEntry(id = "h2", title = "Cold", artist = "Boy In Space", artFileKey = "art_cold.jpg", source = MediaSource.RECENT_HISTORY),
        )

        val merged = YtMusicBrowseLogic.mergeBrowseCatalog(browser, queue, history)
        assertEquals(4, merged.size)
        // Priority order + metadata enrichment across duplicates
        assertTrue(merged[0].browsable)
        assertEquals("He Is The Same", merged[1].title)
        assertEquals("https://art/same.jpg", merged[1].artUri)
        assertEquals(42L, merged[1].queueId)
        assertEquals("m1", merged[1].mediaId)
        assertEquals("art_asal.jpg", merged[2].artFileKey)
        assertEquals("Cold", merged[3].title)
    }

    @Test fun computesBoundedProgressFraction() {
        assertEquals(0f, YtMusicBrowseLogic.computeProgressFraction(1000L, 0L, true, 1f, 5000L), 0.001f)
        assertEquals(0.5f, YtMusicBrowseLogic.computeProgressFraction(45_000L, 100_000L, true, 1f, 5_000L), 0.001f)
        assertEquals(0.45f, YtMusicBrowseLogic.computeProgressFraction(45_000L, 100_000L, false, 1f, 5_000L), 0.001f)
        assertEquals(1f, YtMusicBrowseLogic.computeProgressFraction(99_000L, 100_000L, true, 1f, 5_000L), 0.001f)
    }

    @Test fun roundTripsSerializedHistory() {
        val sample = listOf(
            TrackEntry(
                id = "1",
                title = "Desi Wine (From \"Movie\" | Remix)",
                artist = "Artist & Co.",
                artUri = "https://lh3.googleusercontent.com/x?a=1&b=2",
                pkg = "com.google.android.apps.youtube.music",
                artFileKey = "art_abc.jpg",
                updatedAtMs = 1797277500000L,
            ),
            TrackEntry(
                id = "2",
                title = "CCM Tetema",
                artist = "Rayvanny",
                artUri = null,
                pkg = null,
                artFileKey = null,
                updatedAtMs = 1797277400000L,
            ),
        )
        val raw = YtMusicBrowseLogic.serializeHistory(sample)
        val decoded = YtMusicBrowseLogic.deserializeHistory(raw)
        assertEquals(2, decoded.size)
        assertEquals(sample[0].title, decoded[0].title)
        assertEquals(sample[0].artist, decoded[0].artist)
        assertEquals(sample[0].artUri, decoded[0].artUri)
        assertEquals(sample[0].artFileKey, decoded[0].artFileKey)
        assertEquals(sample[0].updatedAtMs, decoded[0].updatedAtMs)
        assertEquals("CCM Tetema", decoded[1].title)
    }

    @Test fun buildsYtMusicDeepLinksAndFiltersLocalMatches() {
        assertEquals("https://music.youtube.com/watch?v=w_gK0chm8MA", YtMusicBrowseLogic.buildYtMusicWatchUrl(" w_gK0chm8MA "))
        assertEquals("https://music.youtube.com/channel/UCMXDyVR", YtMusicBrowseLogic.buildYtMusicChannelUrl("UCMXDyVR"))
        assertEquals("https://music.youtube.com/search?q=chris+brown", YtMusicBrowseLogic.buildYtMusicSearchUrl("chris brown"))

        val q = listOf(
            TrackEntry(id = "q1", title = "Under The Influence", artist = "Chris Brown", queueId = 1L, source = MediaSource.SESSION_QUEUE),
            TrackEntry(id = "q2", title = "Pal Pal", artist = "Afusic", queueId = 2L, source = MediaSource.SESSION_QUEUE),
        )
        val h = listOf(
            TrackEntry(id = "h1", title = "Forever", artist = "Chris Brown", source = MediaSource.RECENT_HISTORY),
        )
        val matches = YtMusicBrowseLogic.filterLocalMatches("chris brown", q, h)
        assertEquals(2, matches.size)
        assertEquals("Under The Influence", matches[0].title)
        assertEquals("Forever", matches[1].title)
        assertTrue(YtMusicBrowseLogic.filterLocalMatches("c", q, h).isEmpty())
    }

    @Test fun evaluatesSheetDragDismissThresholds() {
        assertFalse(YtMusicBrowseLogic.shouldDismissSheetDrag(-30f, 800, 0f, 240f))
        assertFalse(YtMusicBrowseLogic.shouldDismissSheetDrag(60f, 800, 100f, 240f))
        assertTrue(YtMusicBrowseLogic.shouldDismissSheetDrag(200f, 800, 50f, 240f))
        assertTrue(YtMusicBrowseLogic.shouldDismissSheetDrag(65f, 800, 1100f, 240f))
    }
}
