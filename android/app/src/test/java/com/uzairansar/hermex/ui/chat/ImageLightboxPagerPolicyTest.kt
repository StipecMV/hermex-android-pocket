package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.TranscriptMediaReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS `ImageLightboxPager.swift` (v2.2.0, `df6bca1f` #1518): a reply's images open as one
 * gallery at the tapped image, only the selected page and its neighbours load, and a page
 * that leaves the ±1 window loses its zoom. These tests fail before the port: there was no
 * gallery or admission policy, only a single-image preview sheet.
 */
class ImageLightboxPagerPolicyTest {

    private val before = TranscriptMediaReference("/tmp/shots/before.png")
    private val after = TranscriptMediaReference("/tmp/shots/after.png")
    private val report = TranscriptMediaReference("/tmp/shots/report.pdf")
    private val chart = TranscriptMediaReference("https://example.test/chart.jpg")

    @Test
    fun `tapping a reply image opens the reply's images in order at the tapped one`() {
        val gallery = ImageLightboxGallery.of(
            tapped = after,
            siblings = listOf(before, after, report, after, chart),
        )

        assertEquals(listOf(before.id, after.id, chart.id), gallery.items.map { it.id })
        assertEquals(1, gallery.startIndex)
        assertEquals(after.id, gallery.startId)
    }

    @Test
    fun `a tapped reference that is not among the reply's images opens alone`() {
        val lone = TranscriptMediaReference("/tmp/shots/lone.pdf")

        val gallery = ImageLightboxGallery.of(
            tapped = lone,
            siblings = listOf(before, report, chart),
        )

        assertEquals(listOf(lone), gallery.items)
        assertEquals(0, gallery.startIndex)
    }

    @Test
    fun `only the selected page and its neighbours may load`() {
        val admitted = (0 until 10).filter { ImageLightboxAdmission.admits(index = it, selectedIndex = 4) }

        assertEquals(listOf(3, 4, 5), admitted)
    }

    @Test
    fun `the selected index is clamped into the gallery`() {
        val items = listOf(before, after, chart)

        assertEquals(1, ImageLightboxPagerPolicy.selectedIndex(items, after.id))
        assertEquals(0, ImageLightboxPagerPolicy.selectedIndex(items, "missing"))
        assertEquals(0, ImageLightboxPagerPolicy.selectedIndex(emptyList(), after.id))
        assertEquals(0, ImageLightboxGallery(items = items, startId = "missing").startIndex)
    }

    @Test
    fun `a zoomed page that leaves the admission window loses its zoom`() {
        val items = listOf(before, after, chart)

        val kept = ImageLightboxPagerPolicy.prunedZoomedIds(
            zoomedIds = setOf(before.id, after.id, chart.id),
            items = items,
            selectedIndex = 1,
        )

        assertEquals(setOf(before.id, after.id, chart.id), kept)
        assertEquals(
            setOf(after.id),
            ImageLightboxPagerPolicy.prunedZoomedIds(
                zoomedIds = setOf(after.id, chart.id),
                items = items,
                selectedIndex = 0,
            ),
        )
    }

    @Test
    fun `only known raster images open straight in the lightbox`() {
        assertTrue(after.opensInImageLightbox)
        assertTrue(chart.opensInImageLightbox)
        assertFalse(report.opensInImageLightbox)
        assertFalse(TranscriptMediaReference("https://example.test/media").opensInImageLightbox)
    }
}
