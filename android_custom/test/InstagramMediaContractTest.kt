package com.darkmodestudio.mediadrop

import org.junit.Assert.*
import org.junit.Test

class InstagramMediaContractTest {
    private val cover = InstagramMediaItem("https://example.test/cover.jpg", false, "", true)
    private val photo = InstagramMediaItem("https://example.test/photo.jpg", false, "")
    private val video = InstagramMediaItem("https://example.test/video.mp4", true, "")

    @Test fun coverNeverMatchesDownload() {
        for (kind in listOf(true, false, null)) {
            assertFalse(cover.matchesRequest(kind, true))
            assertFalse(cover.matchesRequest(kind, false))
        }
    }
    @Test fun reelCannotBeMistakenForPhoto() {
        assertFalse(photo.matchesRequest(false, true))
        assertFalse(photo.matchesRequest(true, false))
        assertTrue(photo.matchesRequest(false, false))
        assertTrue(video.matchesRequest(true, true))
        assertFalse(video.matchesRequest(false, false))
    }
    @Test fun hostMatchingRejectsSpoofedDomains() {
        assertTrue(InstagramExtractor.isInstagramUrl("https://www.instagram.com/reel/example/"))
        assertFalse(InstagramExtractor.isInstagramUrl("https://instagram.com.example.test/reel/example/"))
        assertFalse(InstagramExtractor.isInstagramUrl("https://example.test/?q=instagram.com"))
    }
    @Test fun audioCatalogPageIsNotAReel() {
        val url = "https://www.instagram.com/reels/audio/123456789/"
        assertTrue(InstagramExtractor.isAudioPageUrl(url))
        assertNull(InstagramExtractor.extractShortcode(url))
        assertFalse(InstagramExtractor.isAudioPageUrl("https://www.instagram.com/reel/test/"))
    }

}
