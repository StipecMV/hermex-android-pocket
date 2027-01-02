package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.transport.HermesProfileLook
import com.uzairansar.hermex.transport.HermesProfileLookAppearance
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * A bot's static look as Desktop stores it (iOS `BotProfileAppearance`): the five keys this
 * build writes — `custom`, `shape`, `color`, `imageKind`, `expression`. Reading is defensive,
 * because every key is written by whichever client last edited the bot: a missing `custom` is
 * inferred from a stored [shape] or [color], exactly as iOS infers it.
 *
 * `generated` is deliberately not read: that avatar belongs to the "Describe It" slice, and a
 * save that never touched it leaves the host's value in the block (the look writer only replaces
 * the keys it owns).
 */
data class BotAppearance(
    val shape: String? = null,
    val color: String? = null,
    val expression: String? = null,
    val custom: Boolean = false,
    val imageKind: String? = null,
) {
    /** The stored shape as a known value; an unknown one reads as null, never as an error. */
    val shapeValue: BotAvatarShape? get() = BotAvatarShape.resolve(shape)

    /** iOS `BotAvatarExpression.resolve`: an unknown or missing stored value reads as neutral. */
    val expressionValue: BotAvatarExpression get() = BotAvatarExpression.resolve(expression)

    /** The stored colour as a palette entry, or null when Desktop stored a hex we don't offer. */
    val colorValue: BotAvatarColor? get() = BotAvatarColor.resolve(color)

    /** iOS `setShape`: a chosen shape is a custom, drawn face. */
    fun withShape(shape: BotAvatarShape): BotAppearance =
        copy(shape = shape.raw, custom = true, imageKind = DRAWN_KIND)

    /** iOS `setColor`: a colour needs a shape to paint, and picks the circle when none is stored. */
    fun withColor(color: BotAvatarColor): BotAppearance = copy(
        shape = shapeValue?.raw ?: BotAvatarShape.Fallback.raw,
        color = color.hex,
        custom = true,
        imageKind = DRAWN_KIND,
    )

    /**
     * iOS `setExpression`: neutral is stored as *no* expression, and only the eyes change — the
     * photo, the `custom` flag and the default bot's fixed look are left alone.
     */
    fun withExpression(expression: BotAvatarExpression): BotAppearance =
        copy(expression = expression.raw.takeIf { expression != BotAvatarExpression.Neutral })

    /** iOS `selectAvatar`: a chosen photo makes the face custom and `imageKind = "photo"`. */
    fun withPhoto(): BotAppearance = copy(custom = true, imageKind = PHOTO_KIND)

    /** iOS `removeAvatar`: the drawn face returns (`imageKind = "shape"`), the photo is gone. */
    fun withRemovedPhoto(): BotAppearance = copy(custom = true, imageKind = DRAWN_KIND)

    /** iOS `resetAppearance`: every key this slice owns goes back to Desktop's default. */
    fun reset(): BotAppearance = Default

    /** The write shape of the look seam; only the keys this slice owns. */
    fun write(): HermesProfileLookAppearance = HermesProfileLookAppearance(
        custom = custom,
        shape = shape,
        color = color,
        imageKind = imageKind,
        expression = expression,
    )

    companion object {
        /** `imageKind` for a face this build drew. */
        const val DRAWN_KIND = "shape"

        /** `imageKind` for an uploaded photo (`profiles.set_asset` carries the bytes). */
        const val PHOTO_KIND = "photo"

        val Default = BotAppearance()

        /** Reads the appearance out of a `hermes-bots` block (iOS `init(look:fallbackTitle:)`). */
        fun read(look: HermesProfileLook): BotAppearance = read(look.fields)

        fun read(fields: JsonObject): BotAppearance {
            val shape = fields.text(HermesProfileLook.SHAPE_KEY)
            val color = fields.text(HermesProfileLook.COLOR_KEY)
            return BotAppearance(
                shape = shape,
                color = color,
                expression = fields.text(HermesProfileLook.EXPRESSION_KEY),
                custom = fields.flag(HermesProfileLook.CUSTOM_KEY) == true || shape != null || color != null,
                imageKind = fields.text(HermesProfileLook.IMAGE_KIND_KEY),
            )
        }
    }
}

private fun JsonObject.unused() = Unit

/**
 * Every shape a bot can take (iOS `BotAvatarShape`), in iOS's order, with the raw value that is
 * written to the look and the English string-catalog key its name is shown through.
 */
enum class BotAvatarShape(val raw: String, val label: String) {
    Circle("circle", "Circle"),
    Blob("blob", "Blob"),
    Squircle("squircle", "Squircle"),
    Pill("pill", "Pill"),
    Triangle("triangle", "Triangle"),
    Hexagon("hexagon", "Hexagon"),
    Cloud("cloud", "Cloud"),
    Drop("drop", "Drop"),
    Book("book", "Book"),
    Brain("brain", "Brain"),
    Bull("bull", "Bull"),
    Bunny("bunny", "Bunny"),
    Camera("camera", "Camera"),
    Cat("cat", "Cat"),
    Ghost("ghost", "Ghost"),
    Magnifier("magnifier", "Magnifier"),
    PaintBrush("paint-brush", "Paint Brush"),
    Palette("palette", "Palette"),
    Rocket("rocket", "Rocket"),
    Shield("shield", "Shield"),
    Star("star", "Star"),
    WitchHat("witch-hat", "Witch Hat"),
    Controller("controller", "Controller"),
    Barbell("barbell", "Barbell"),
    Mug("mug", "Mug"),
    Lightbulb("lightbulb", "Lightbulb"),
    Chat("chat", "Chat Bubble"),
    Sprout("sprout", "Sprout"),
    WateringCan("watering-can", "Watering Can"),
    ;

    companion object {
        /** iOS `BotAvatarShape.classic`: the shapes a name-seeded face picks from. */
        val classic: List<BotAvatarShape> =
            listOf(Circle, Blob, Squircle, Pill, Triangle, Hexagon, Cloud, Drop)

        /** A bot with no stored shape is drawn as a circle. */
        val Fallback: BotAvatarShape = Circle

        fun resolve(raw: String?): BotAvatarShape? =
            raw?.trim()?.let { value -> entries.firstOrNull { it.raw == value } }
    }
}

/** One eye's size and lean, in Bloub's units of body radius and degrees (iOS `Eye`). */
data class BotAvatarEye(val width: Double, val height: Double, val tilt: Double)

/** A rest expression's eyes and the spacing between them (iOS `Geometry`). */
data class BotAvatarEyeGeometry(val left: BotAvatarEye, val right: BotAvatarEye, val split: Double)

/**
 * The sixteen named rest expressions (iOS `BotAvatarExpression`) with the measured eye geometry
 * the static mark draws. No pose, no animation: ADR-16 keeps Android on a still face.
 */
enum class BotAvatarExpression(
    val raw: String,
    val label: String,
    val geometry: BotAvatarEyeGeometry,
) {
    Neutral("neutral", "Neutral", pair(0.186, 0.412, split = 15.46)),
    Attentive("attentive", "Attentive", pair(0.21, 0.44, split = 16.0)),
    Surprised("surprised", "Surprised", pair(0.45, 0.47, split = 19.0)),
    Excited("excited", "Excited", pair(0.4, 0.56, tilt = -10.0, split = 19.5)),
    Happy("happy", "Happy", pair(0.27, 0.17, tilt = 14.0, split = 17.0)),
    Laughing("laughing", "Laughing", pair(0.34, 0.13, tilt = 20.0, split = 18.0)),
    Angry("angry", "Angry", pair(0.34, 0.15, tilt = 30.0, split = 17.0)),
    Sad("sad", "Sad", pair(0.22, 0.4, tilt = -28.0, split = 16.0)),
    Scared("scared", "Scared", pair(0.4, 0.6, split = 20.5)),
    Wary(
        "wary",
        "Wary",
        BotAvatarEyeGeometry(
            left = BotAvatarEye(0.21, 0.4, 0.0),
            right = BotAvatarEye(0.22, 0.15, 0.0),
            split = 16.0,
        ),
    ),
    Confused(
        "confused",
        "Confused",
        BotAvatarEyeGeometry(
            left = BotAvatarEye(0.2, 0.44, -18.0),
            right = BotAvatarEye(0.28, 0.17, 14.0),
            split = 16.5,
        ),
    ),
    Curious(
        "curious",
        "Curious",
        BotAvatarEyeGeometry(
            left = BotAvatarEye(0.24, 0.46, -8.0),
            right = BotAvatarEye(0.2, 0.38, -8.0),
            split = 16.5,
        ),
    ),
    Proud("proud", "Proud", pair(0.3, 0.15, tilt = 18.0, split = 17.0)),
    Shy("shy", "Shy", pair(0.17, 0.3, split = 14.0)),
    Bored("bored", "Bored", pair(0.3, 0.12, split = 16.0)),
    Sleepy("sleepy", "Sleepy", pair(0.2, 0.42 * 0.42, split = 16.0)),
    ;

    companion object {
        fun resolve(raw: String?): BotAvatarExpression =
            raw?.trim()?.let { value -> entries.firstOrNull { it.raw == value } } ?: Neutral
    }
}

/** iOS `pair`: mirrored eyes with one lean. */
private fun pair(width: Double, height: Double, tilt: Double = 0.0, split: Double) =
    BotAvatarEyeGeometry(
        left = BotAvatarEye(width, height, tilt),
        right = BotAvatarEye(width, height, -tilt),
        split = split,
    )

/**
 * The swatches the editor offers for a drawn face (iOS `BotAvatarColor.palette`), in iOS's order.
 * The first, Desktop's `#ffffff`, is the adaptive one: white on a dark screen and black on a
 * light one, so it never disappears into the background.
 */
data class BotAvatarColor(val hex: String, val label: String) {
    companion object {
        const val AdaptiveHex = "#ffffff"

        val palette: List<BotAvatarColor> = listOf(
            BotAvatarColor(AdaptiveHex, "Auto"),
            BotAvatarColor("#a9703d", "Brown"),
            BotAvatarColor("#ef4444", "Red"),
            BotAvatarColor("#f97316", "Orange"),
            BotAvatarColor("#f59e0b", "Amber"),
            BotAvatarColor("#22c55e", "Green"),
            BotAvatarColor("#14b8a6", "Teal"),
            BotAvatarColor("#38bdf8", "Blue"),
            BotAvatarColor("#8b5cf6", "Purple"),
            BotAvatarColor("#ec4899", "Pink"),
            BotAvatarColor("#8e8e93", "Gray"),
        )

        /** The palette entry for a stored hex, case-insensitively; null for a hex we don't offer. */
        fun resolve(hex: String?): BotAvatarColor? =
            hex?.trim()?.let { value -> palette.firstOrNull { it.hex.equals(value, ignoreCase = true) } }

        /**
         * The swatches the grid draws for [storedHex] (#718): the palette, plus the stored colour
         * itself when Desktop (or an older build) wrote a hex outside it (e.g. `#8251d6`). That
         * keeps one swatch selected and the grid in agreement with the preview.
         */
        fun paletteWithStored(storedHex: String?): List<BotAvatarColor> {
            val value = storedHex?.trim()?.takeIf { it.isNotEmpty() } ?: return palette
            if (palette.any { it.hex.equals(value, ignoreCase = true) }) return palette
            return palette + BotAvatarColor(value, value)
        }
    }
}

/**
 * What a bot's still face is drawn from when no photo covers it (iOS `BotAvatarPresentation`,
 * minus the generated avatar): the stored shape and colour, or — when the bot was never
 * customised — the same name-seeded shape and colour iOS picks, so a bot looks the same in both
 * apps without anything being written.
 */
data class BotAvatarMark(val shape: BotAvatarShape, val colorHex: String) {
    companion object {
        /** The eight colours iOS seeds an uncustomised bot's face from. */
        private val seededColors = listOf(
            "#8b5cf6", "#38bdf8", "#14b8a6", "#22c55e",
            "#f59e0b", "#f97316", "#ef4444", "#ec4899",
        )

        /** iOS `BotAvatarPresentation.init`: the default Profile keeps its fixed purple squircle. */
        private val DefaultProfileFace = BotAvatarMark(BotAvatarShape.Squircle, "#8b5cf6")

        fun resolve(name: String, appearance: BotAppearance): BotAvatarMark {
            if (name.equals(BotIdentity.DefaultProfileName, ignoreCase = true) && !appearance.custom) {
                return DefaultProfileFace
            }
            val hash = nameHash(name)
            val shapes = BotAvatarShape.classic.filter { it != BotAvatarShape.Blob }
            val shape = appearance.shapeValue ?: shapes[(hash % shapes.size.toULong()).toInt()]
            val hex = appearance.color?.trim()?.takeIf { it.isNotEmpty() }
                ?: seededColors[(hash % seededColors.size.toULong()).toInt()]
            return BotAvatarMark(shape = shape, colorHex = hex)
        }

        /** iOS's FNV-1a seed over the Profile id's UTF-8 bytes, wrapping at 64 bits. */
        private fun nameHash(name: String): ULong =
            name.toByteArray(Charsets.UTF_8).fold(1_469_598_103_934_665_603UL) { hash, byte ->
                (hash xor byte.toUByte().toULong()) * 1_099_511_628_211UL
            }
    }
}
