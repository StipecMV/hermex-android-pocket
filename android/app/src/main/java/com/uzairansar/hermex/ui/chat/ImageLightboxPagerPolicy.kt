package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.TranscriptMediaReference
import kotlin.math.abs

/**
 * iOS `ImageLightboxPager.swift` (v2.2.0, `df6bca1f` #1518): a reply's images open as one
 * gallery at the tapped one. The pure half of the pager lives here so the gallery order,
 * the ±1 admission window and the zoomed-page bookkeeping are asserted on the JVM.
 */
internal val TranscriptMediaReference.opensInImageLightbox: Boolean
    get() = isRasterImageCandidate && !isExtensionlessRemoteMediaCandidate

/**
 * The images one lightbox pages through: a message's images in message order, opened at the
 * one the user tapped. A single image is a gallery of one.
 */
internal data class ImageLightboxGallery(
    val items: List<TranscriptMediaReference>,
    val startId: String,
) {
    /** Opens on the tapped page; unknown ids fall back to the first page. */
    val startIndex: Int
        get() = ImageLightboxPagerPolicy.selectedIndex(items, startId)

    companion object {
        /** iOS `ImageLightboxGallery.init(tapped:siblings:isImage:)`. */
        fun of(
            tapped: TranscriptMediaReference,
            siblings: List<TranscriptMediaReference>,
            isImage: (TranscriptMediaReference) -> Boolean = { it.opensInImageLightbox },
        ): ImageLightboxGallery {
            val seen = mutableSetOf<String>()
            val images = siblings.filter { isImage(it) && seen.add(it.id) }
            val items = if (images.any { it.id == tapped.id }) images else listOf(tapped)
            return ImageLightboxGallery(items = items, startId = tapped.id)
        }
    }
}

/**
 * Which pages exist: the selected one and its immediate neighbours, so a swipe lands on a
 * loaded image without a long gallery fetching them all.
 */
internal object ImageLightboxAdmission {
    fun admits(index: Int, selectedIndex: Int): Boolean = abs(index - selectedIndex) <= 1
}

internal object ImageLightboxPagerPolicy {
    /** The selected page index, clamped into the gallery (iOS falls back to 0). */
    fun selectedIndex(items: List<TranscriptMediaReference>, selectedId: String?): Int {
        if (items.isEmpty()) return 0
        val index = items.indexOfFirst { it.id == selectedId }
        return index.coerceIn(0, items.lastIndex)
    }

    /**
     * Keeps the live zoomed ids among the pages admitted around [selectedIndex]: a page that
     * leaves the ±1 window drops its host and comes back at fit scale.
     */
    fun prunedZoomedIds(
        zoomedIds: Set<String>,
        items: List<TranscriptMediaReference>,
        selectedIndex: Int,
    ): Set<String> {
        val admitted = items.indices
            .filter { ImageLightboxAdmission.admits(index = it, selectedIndex = selectedIndex) }
            .map { items[it].id }
            .toSet()
        return zoomedIds.intersect(admitted)
    }
}
