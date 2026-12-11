package com.uzairansar.hermex.ui.bots

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max

/**
 * The 48dp Bots row tile (iOS `BotInboxRow.tile`, `492afe81`): the Desktop avatar when the host
 * has one, otherwise the hashed-colour letter tile. Decorative either way — the row's text is
 * the accessible content, as on iOS.
 */
@Composable
fun BotAvatarTile(
    bot: BotSummary,
    avatar: BotAvatarStore.Avatar?,
    modifier: Modifier = Modifier,
    size: Dp = TileSize,
) {
    val image = remember(avatar) {
        avatar?.let { decodeThumbnail(it.bytes, BotAvatarStore.MaxPixelSize) }
    }
    if (image != null) {
        Image(
            bitmap = image.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(TileShape),
        )
    } else {
        val color = botColor(bot.id)
        Box(
            modifier = modifier
                .size(size)
                .clip(TileShape)
                .background(color.copy(alpha = 0.2f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                bot.name.take(1),
                style = if (size >= HeroTileSize) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = color,
            )
        }
    }
}

private val TileSize = 48.dp
private val HeroTileSize = 84.dp
private val TileShape = RoundedCornerShape(16.dp)

/** The inbox's palette, in iOS's order; the Profile id picks one so a bot keeps its colour. */
private val BotColors = listOf(
    Color(0xFF34C759), // green
    Color(0xFFFF9500), // orange
    Color(0xFFAF52DE), // purple
    Color(0xFFFF2D55), // pink
    Color(0xFF007AFF), // blue
    Color(0xFF30B0C7), // teal
)

private fun botColor(id: String): Color {
    val value = id.toByteArray(Charsets.UTF_8).sumOf { it.toInt() and 0xFF }
    return BotColors[value % BotColors.size]
}

/**
 * Bounds the decoded edge to [maxPixelSize] the way iOS's `CGImageSourceCreateThumbnailAtIndex`
 * does, without allocating the full-size bitmap. A payload Android cannot decode returns null and
 * the row keeps its letter tile — the same fallback iOS uses for a non-image asset.
 */
internal fun decodeThumbnail(bytes: ByteArray, maxPixelSize: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sampleSize = 1
    while (max(bounds.outWidth, bounds.outHeight) / sampleSize > maxPixelSize) {
        sampleSize *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}
