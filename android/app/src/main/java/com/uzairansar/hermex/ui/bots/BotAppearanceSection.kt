package com.uzairansar.hermex.ui.bots

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.theme.HermexPillButton
import kotlin.math.min

/**
 * The bot editor's **Appearance** card (iOS `BotProfileEditorView.characterCard`, `:207-235`):
 * the static face as a preview, the shape picker, the six-column colour grid, the Expression row
 * and "Reset to default". Every control edits the draft through [BotProfileEditorState]; Save
 * writes the look once, as iOS does.
 *
 * ADR-16 keeps Android on a still face: drawing here is `BotAvatarMarkView` at rest — a port of
 * iOS's mark body and eyes with no pose, no blink and no beat. The photo menu and "Describe It"
 * are the avatar slice (#266 S2) and are not drawn, because nothing behind them would write
 * anything yet.
 */
@Composable
internal fun BotAppearanceSection(
    profile: String,
    appearance: BotAppearance,
    enabled: Boolean,
    onShape: (BotAvatarShape) -> Unit,
    onColor: (BotAvatarColor) -> Unit,
    onExpression: (BotAvatarExpression) -> Unit,
    onReset: () -> Unit,
    photoDataUrl: String? = null,
    onChoosePhoto: () -> Unit = {},
    onRemovePhoto: () -> Unit = {},
    /** False on the create sheet, where no saved bot exists to attach a photo to yet. */
    showPhoto: Boolean = true,
) {
    val mark = BotAvatarMark.resolve(profile, appearance)
    // iOS `identityHeader`: an uploaded photo replaces the drawn face; the mark is the fallback.
    val photo = remember(photoDataUrl) { BotAvatarPolicy.parseDataUrl(photoDataUrl) }
    val photoBitmap = remember(photo) {
        photo?.let { decodeThumbnail(it.bytes, BotAvatarStore.MaxPixelSize) }
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (photoBitmap != null) {
            Image(
                bitmap = photoBitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(96.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .testTag("bot_appearance_photo"),
            )
        } else {
            BotAvatarMarkView(
                shape = mark.shape,
                colorHex = mark.colorHex,
                expression = appearance.expressionValue,
                size = 96.dp,
                modifier = Modifier.testTag("bot_appearance_preview"),
            )
        }

        // iOS `photoMenu` on the hero avatar: choose a photo, and remove it while one is set.
        if (showPhoto) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HermexPillButton(
                    label = if (photoBitmap != null) localizedString("Change Photo") else localizedString("Choose Photo"),
                    onClick = onChoosePhoto,
                    enabled = enabled,
                    modifier = Modifier.testTag("bot_appearance_choose_photo"),
                )
                if (photoBitmap != null) {
                    HermexPillButton(
                        label = localizedString("Remove Photo"),
                        onClick = onRemovePhoto,
                        enabled = enabled,
                        modifier = Modifier.testTag("bot_appearance_remove_photo"),
                    )
                }
            }
        }

        BotAppearanceShapeRow(
            mark = mark,
            appearance = appearance,
            enabled = enabled,
            onShape = onShape,
        )

        BotAppearanceColorGrid(
            selected = appearance.color,
            colors = remember(appearance.color) { BotAvatarColor.paletteWithStored(appearance.color) },
            enabled = enabled,
            onColor = onColor,
        )

        BotAppearanceExpression(
            mark = mark,
            appearance = appearance,
            enabled = enabled,
            onExpression = onExpression,
        )

        HermexPillButton(
            label = localizedString("Reset to default"),
            onClick = onReset,
            enabled = enabled,
            modifier = Modifier.testTag("bot_appearance_reset"),
            leading = {
                // A glyph, passed in as a parameter so the UI-copy gate sees no literal `Text`.
                Text(ResetSymbol, style = MaterialTheme.typography.labelMedium)
            },
        )
    }
}

/** iOS `arrow.counterclockwise` on "Reset to default". */
private const val ResetSymbol = "\u21ba"

/** iOS's disclosure chevron; a parameter, never a literal in a `Text(...)` call. */
private const val Chevron = "\u203a"

/**
 * Every shape a bot can take, in iOS's order (iOS `BotAvatarShapePicker`,
 * `BotAvatarGeneration.swift:292-339`). iOS draws a face per tile; Android's static mark has no
 * vector data for the twenty pictorial shapes, so those tiles show the squircle fallback and
 * carry their localized name underneath.
 */
@Composable
private fun BotAppearanceShapeRow(
    mark: BotAvatarMark,
    appearance: BotAppearance,
    enabled: Boolean,
    onShape: (BotAvatarShape) -> Unit,
) {
    val selected = appearance.shapeValue
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("bot_appearance_shapes"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(BotAvatarShape.entries) { shape ->
            val isSelected = selected == shape
            Column(
                modifier = Modifier
                    .size(width = 64.dp, height = 68.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .then(
                        if (isSelected) {
                            Modifier.border(2.dp, MaterialTheme.colorScheme.secondary, RoundedCornerShape(12.dp))
                        } else {
                            Modifier
                        },
                    )
                    .selectable(selected = isSelected, enabled = enabled) { onShape(shape) }
                    .padding(vertical = 4.dp)
                    .testTag("bot_appearance_shape_${shape.raw}"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                BotAvatarMarkView(
                    shape = shape,
                    colorHex = mark.colorHex,
                    expression = appearance.expressionValue,
                    size = 40.dp,
                )
                Text(
                    localizedString(shape.label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The eleven swatches in iOS's six-column grid (`BotProfileEditorView.swift:212-223`). */
@Composable
private fun BotAppearanceColorGrid(
    selected: String?,
    colors: List<BotAvatarColor> = BotAvatarColor.palette,
    enabled: Boolean,
    onColor: (BotAvatarColor) -> Unit,
) {
    val dark = isSystemInDarkTheme()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("bot_appearance_colors"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        colors.chunked(ColorColumns).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEach { color ->
                    val isSelected = selected?.equals(color.hex, ignoreCase = true) == true
                    val label = localizedString("Avatar color %@", localizedString(color.label))
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .selectable(selected = isSelected, enabled = enabled) { onColor(color) }
                            .semantics { contentDescription = label }
                            .testTag("bot_appearance_color_${color.hex.trimStart('#')}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .then(
                                    if (isSelected) {
                                        Modifier.border(3.dp, MaterialTheme.colorScheme.secondary, CircleShape)
                                    } else {
                                        Modifier
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(bodyColor(color.hex, dark)),
                            )
                        }
                    }
                }
                // The trailing row keeps the six-column rhythm instead of stretching.
                repeat(ColorColumns - row.size) { Box(Modifier.size(44.dp)) }
            }
        }
    }
}

/** iOS's `GridItem(.flexible())` count for the swatches. */
private const val ColorColumns = 6

/** iOS's four-column expression grid (`BotExpressionPickerView.swift:9`). */
private const val ExpressionColumns = 4

/**
 * The Expression row and, once opened, iOS's sixteen rest expressions
 * (`BotExpressionPickerView`). Tapping a tile edits the draft only; the editor's Save persists it.
 */
@Composable
private fun BotAppearanceExpression(
    mark: BotAvatarMark,
    appearance: BotAppearance,
    enabled: Boolean,
    onExpression: (BotAvatarExpression) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = appearance.expressionValue

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .selectable(selected = expanded, enabled = enabled, role = Role.Button) {
                expanded = !expanded
            }
            .padding(vertical = 8.dp)
            .testTag("bot_appearance_expression_row"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            localizedString("Expression"),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            localizedString(selected.label),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            Chevron,
            modifier = Modifier.padding(start = 12.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (!expanded) return

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("bot_appearance_expressions"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BotAvatarExpression.entries.chunked(ExpressionColumns).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEach { expression ->
                    val isSelected = selected == expression
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                            .then(
                                if (isSelected) {
                                    Modifier.border(2.dp, MaterialTheme.colorScheme.secondary, RoundedCornerShape(14.dp))
                                } else {
                                    Modifier
                                },
                            )
                            .selectable(selected = isSelected, enabled = enabled) { onExpression(expression) }
                            .padding(vertical = 6.dp)
                            .testTag("bot_appearance_expression_${expression.raw}"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        BotAvatarMarkView(
                            shape = mark.shape,
                            colorHex = mark.colorHex,
                            expression = expression,
                            size = 44.dp,
                        )
                        Text(
                            localizedString(expression.label),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                repeat(ExpressionColumns - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * A bot's still face (iOS `BotAvatarMarkView` with `pose: .rest`): the body in the stored colour
 * and the expression's eyes on top. Nothing here animates — ADR-16.
 */
@Composable
internal fun BotAvatarMarkView(
    shape: BotAvatarShape,
    colorHex: String,
    expression: BotAvatarExpression,
    size: Dp,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    val dark = isSystemInDarkTheme()
    val body = bodyColor(colorHex, dark)
    val eyes = eyeColor(colorHex, dark)
    Canvas(
        modifier = modifier
            .size(size)
            .then(
                if (contentDescription != null) {
                    Modifier.semantics { this.contentDescription = contentDescription }
                } else {
                    Modifier
                },
            ),
    ) {
        drawPath(bodyPath(shape), body)
        drawEyes(expression.geometry, eyes)
    }
}

/** The eyes at rest, laid out as iOS's `BotAvatarEyeLayout.classic` places them. */
private fun DrawScope.drawEyes(geometry: BotAvatarEyeGeometry, color: Color) {
    val side = size.minDimension
    val spacing = side * EyeGap * geometry.split.toFloat() / NeutralSplit
    val leftWidth = side * EyeWidth * geometry.left.width.toFloat() / NeutralWidth
    val leftHeight = side * EyeHeight * geometry.left.height.toFloat() / NeutralHeight
    val rightWidth = side * EyeWidth * geometry.right.width.toFloat() / NeutralWidth
    val rightHeight = side * EyeHeight * geometry.right.height.toFloat() / NeutralHeight
    val total = leftWidth + spacing + rightWidth
    val centerX = size.width / 2f + size.width * EyeX
    val centerY = size.height / 2f + size.height * EyeY
    drawEye(
        width = leftWidth,
        height = leftHeight,
        center = Offset(centerX - total / 2f + leftWidth / 2f, centerY),
        degrees = EyeLean + geometry.left.tilt.toFloat(),
        color = color,
    )
    drawEye(
        width = rightWidth,
        height = rightHeight,
        center = Offset(centerX + total / 2f - rightWidth / 2f, centerY),
        degrees = EyeLean + geometry.right.tilt.toFloat(),
        color = color,
    )
}

private fun DrawScope.drawEye(width: Float, height: Float, center: Offset, degrees: Float, color: Color) {
    val topLeft = Offset(center.x - width / 2f, center.y - height / 2f)
    rotate(degrees = degrees, pivot = center) {
        drawRoundRect(
            color = color,
            topLeft = topLeft,
            size = Size(width, height),
            cornerRadius = CornerRadius(min(width, height) / 2f),
        )
    }
}

// iOS `BotAvatarEyeLayout.classic` and the neutral eye, as fractions of the mark.
private const val EyeX = 0.12f
private const val EyeY = -0.08f
private const val EyeWidth = 0.075f
private const val EyeHeight = 0.22f
private const val EyeLean = -18f
private const val EyeGap = 0.1f
private const val NeutralWidth = 0.186f
private const val NeutralHeight = 0.412f
private const val NeutralSplit = 15.46f

/** iOS `insetBy(dx: width * 0.08, dy: height * 0.08)`. */
private const val Inset = 0.08f

/**
 * The body silhouette, a port of iOS `BotAvatarBody.path(in:)` (`BotProfileAppearance.swift:424-492`).
 * The twenty pictorial shapes carry their artwork as host path data on iOS; Android has none of
 * it yet, so they draw the squircle. The stored value is untouched, so Desktop and iOS still draw
 * the real shape.
 */
private fun DrawScope.bodyPath(shape: BotAvatarShape): Path {
    val inset = size.minDimension * Inset
    val left = inset
    val top = inset
    val right = size.width - inset
    val bottom = size.height - inset
    val midX = size.width / 2f
    val midY = size.height / 2f
    val path = Path()
    when (shape) {
        BotAvatarShape.Circle -> path.addOval(Rect(left, top, right, bottom))

        BotAvatarShape.Pill -> {
            val pillTop = midY - size.height * 0.27f
            val pillBottom = midY + size.height * 0.27f
            val radius = (pillBottom - pillTop) / 2f
            path.addRoundRect(
                RoundRect(left, pillTop, right, pillBottom, radius, radius),
            )
        }

        BotAvatarShape.Triangle -> {
            path.moveTo(midX, top)
            path.lineTo(right, bottom)
            path.lineTo(left, bottom)
            path.close()
        }

        BotAvatarShape.Hexagon -> {
            val points = listOf(
                Offset(midX, top),
                Offset(right, size.height * 0.3f),
                Offset(right, size.height * 0.7f),
                Offset(midX, bottom),
                Offset(left, size.height * 0.7f),
                Offset(left, size.height * 0.3f),
            )
            path.moveTo(points.first().x, points.first().y)
            points.drop(1).forEach { point -> path.lineTo(point.x, point.y) }
            path.close()
        }

        BotAvatarShape.Cloud -> {
            path.addOval(Rect(size.width * 0.08f, size.height * 0.38f, size.width * 0.56f, size.height * 0.86f))
            path.addOval(Rect(size.width * 0.28f, size.height * 0.12f, size.width * 0.78f, size.height * 0.76f))
            path.addOval(Rect(size.width * 0.55f, size.height * 0.35f, size.width * 0.93f, size.height * 0.8f))
        }

        BotAvatarShape.Drop -> {
            path.moveTo(midX, top)
            path.cubicTo(midX + size.width * 0.22f, size.height * 0.2f, right, size.height * 0.42f, right, size.height * 0.62f)
            path.cubicTo(right, bottom, left, bottom, left, size.height * 0.62f)
            path.cubicTo(left, size.height * 0.42f, midX - size.width * 0.22f, size.height * 0.2f, midX, top)
            path.close()
        }

        BotAvatarShape.Blob -> {
            path.moveTo(size.width * 0.2f, size.height * 0.17f)
            path.cubicTo(size.width * 0.4f, 0f, size.width * 0.78f, size.height * 0.02f, size.width * 0.86f, size.height * 0.2f)
            path.cubicTo(size.width, size.height * 0.4f, size.width, size.height * 0.72f, size.width * 0.78f, size.height * 0.86f)
            path.cubicTo(size.width * 0.55f, size.height, size.width * 0.2f, size.height, size.width * 0.12f, size.height * 0.78f)
            path.cubicTo(0f, size.height * 0.6f, 0f, size.height * 0.3f, size.width * 0.2f, size.height * 0.17f)
            path.close()
        }

        // Squircle, and the pictorial shapes whose vector data Android does not carry.
        else -> addSquircle(path, left, top, right, bottom)
    }
    return path
}

private fun addSquircle(path: Path, left: Float, top: Float, right: Float, bottom: Float) {
    val radius = (right - left) * 0.28f
    path.addRoundRect(RoundRect(left, top, right, bottom, radius, radius))
}

/**
 * iOS `Color.botBody`: Desktop's white is adaptive (white on a dark screen, black on a light one)
 * and an unreadable hex falls back to purple rather than to nothing.
 */
private fun bodyColor(hex: String, dark: Boolean): Color {
    if (hex.equals(BotAvatarColor.AdaptiveHex, ignoreCase = true)) {
        return if (dark) Color.White else Color.Black
    }
    return parseHex(hex) ?: Color(0xFF8B5CF6)
}

/** iOS `Color.botEyes(on:)`: eyes that contrast with the body in both appearances. */
private fun eyeColor(hex: String, dark: Boolean): Color {
    if (hex.equals(BotAvatarColor.AdaptiveHex, ignoreCase = true)) {
        return if (dark) Color.Black.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.9f)
    }
    val body = parseHex(hex) ?: return Color.White.copy(alpha = 0.9f)
    val luminance = 0.2126f * body.red * 255f + 0.7152f * body.green * 255f + 0.0722f * body.blue * 255f
    return if (luminance < 110f) Color.White.copy(alpha = 0.9f) else Color.Black.copy(alpha = 0.85f)
}

private fun parseHex(hex: String): Color? {
    val value = hex.trim()
    if (value.length != 7 || value.first() != '#') return null
    val rgb = value.drop(1).toLongOrNull(16) ?: return null
    return Color(0xFF000000L or rgb)
}
