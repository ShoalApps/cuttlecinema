package io.github.shoalapps.cuttlecinema.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WishTest {
    private fun version(name: String, detail: String = "", file: String? = null, size: Long? = null) =
        Version(name, detail, Version.Kind.PLAY, "x", filename = file, videoSize = size)
    private fun quality(name: String, detail: String = "", file: String? = null) = version(name, detail, file).look.quality

    @Test fun readsTheQuality() {
        assertEquals(2160, quality("Quay\n4K"))
        assertEquals(1080, quality("Quay 1080p", "Harbour Lights 2160p remaster"))
        assertEquals(720, quality("Quay", "", "Harbour.Lights.S01E02.720p.WEB.x265.mkv"))
        // A wide film, cut to fewer lines.
        assertEquals(1080, quality("Quay", "1920x800"))
        assertEquals(1080, quality("[1080p]"))
        // A year, an episode and a frame rate aren't one.
        assertEquals(null, quality("Harbour Lights 2024", "Episode 1080, 60fps"))
    }

    @Test fun readsTheSize() {
        assertEquals(2_300_000_000, version("Quay", "👤 12 💾 2.3 GB").look.bytes)
        assertEquals(850_000_000L, version("Quay", "850 MB").look.bytes)
        assertEquals(1_400_000_000L, version("Quay", "1,4 GiB").look.bytes)
        assertEquals(7L, version("Quay", "2 GB", size = 7).look.bytes)
        assertEquals(null, version("Quay", "20 Mbps, 5.1").look.bytes)
    }

    @Test fun knowsACinemaRecording() {
        assertTrue(version("Quay", "The.Long.Tide.2026.HDCAM.1080p").look.recording)
        assertFalse(version("Quay", "The.Long.Tide.Camera.Obscura.1080p.ts").look.recording)
    }

    @Test fun putsTheWantedQualityFirst() {
        val all = listOf("4K", "480p", "odd", "1080p HDTS", "720p", "1080p one", "1080p two").map(::version)
        assertEquals(listOf("1080p one", "1080p two", "720p", "480p", "odd", "4K", "1080p HDTS"), Wish(1080).order(all).map { it.name })
        // Without a wish only recordings move.
        assertEquals(listOf("4K", "480p", "odd", "720p", "1080p one", "1080p two", "1080p HDTS"), Wish().order(all).map { it.name })
    }

    @Test fun somethingTooLargeComesLater() {
        val all = listOf(version("1080p", "12 GB"), version("1080p", "3 GB"), version("720p", "1 GB"))
        assertEquals(listOf("3 GB", "1 GB", "12 GB"), Wish(1080, 5_000_000_000).order(all).map { it.detail })
        assertFalse(Wish(1080, 5_000_000_000).met(all[0]))
        assertTrue(Wish(1080, 5_000_000_000).met(all[1]))
    }

    @Test fun theNextEpisodeKeepsToItUnlessThisOneDoesNot() {
        val next = listOf(version("Quay 4K"), version("Quay 720p"))
        assertEquals("Quay 720p", Wish(1080).alike(version("Quay 1080p"), next)?.name)
        assertEquals("Quay 4K", Wish(1080).alike(version("Quay 4K"), next)?.name)
        assertEquals("Quay 4K", Wish(1080).alike(version("Quay 1080p"), next.take(1))?.name)
    }

    @Test fun mobileDataHasItsOwn() {
        val s = Settings(streamQuality = 2160, streamQualityMobile = 720, streamGigabytes = 5)
        assertEquals(Wish(2160, 5_000_000_000), Wish.of(s, metered = false))
        assertEquals(Wish(720, 5_000_000_000), Wish.of(s, metered = true))
        assertEquals(2160, Wish.of(s.copy(streamQualityMobile = 0), metered = true).quality)
    }
}
