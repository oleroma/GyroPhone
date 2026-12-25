package com.oleroma.gyrophone.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * GP's design tokens (docs/spec/phone-design.md): calm and dark, for use. One softened
 * accent, panes told apart by their shade, even round corners, sentence case throughout and
 * monospace digits for values. A line or a colour only where it tells something. The parts drawn with them are in GpComponents.kt.
 */

/** GP's colours. Every text colour keeps at least 4.5:1 on every surface step. */
internal object GpColor {
    /** Behind everything. */
    val bg = Color(0xFF0D0F12)
    /** The dark of glass (GpGlass.kt). */
    val glass = Color(0xFF121519)
    /** Panels. */
    val surface1 = Color(0xFF14181C)
    /** Raised: fields, menus, dialogs. */
    val surface2 = Color(0xFF1B2025)
    /** Pressed, dragged, the off part of a track. */
    val surface3 = Color(0xFF262C32)

    val text = Color(0xFFDDE1E5)
    val textDim = Color(0xFF9CA5AD)
    /** Disabled text only. */
    val textOff = Color(0xFF838C94)

    /** Panel edges and dividers. */
    val hairline = Color(0xFF23282D)
    /** The edge of something you can press. */
    val edge = Color(0xFF4A5259)

    /** The person's accent colour ([setAccent]) as lines, icons and handles are drawn in it. Read while composing or drawing, it follows a change at once. */
    val accent: Color get() = tones.accent
    /** Text on [accentFill]. */
    val accentText: Color get() = tones.text
    /** What is picked or on. */
    val accentFill: Color get() = tones.fill
    val onAccent = Color(0xFF041419)

    /** Warnings only. */
    val warn = Color(0xFFE5B455)
    /** Errors and deleting only. */
    val error = Color(0xFFF0808A)

    /** GP's own accent, until the person picks one. */
    const val DEFAULT_ACCENT = 0xFF63C7DCL
    private var tones by mutableStateOf(accentTones(argb(DEFAULT_ACCENT)))

    /** Makes [argb] the accent of the whole app, and of the pad controls that follow it. */
    fun setAccent(argb: Long) {
        val next = accentTones(argb(argb))
        if (next != tones) tones = next
    }
}

/** An accent's three tones: the colour itself, a light one for text and a dark one for fills. */
internal data class AccentTones(val accent: Color, val text: Color, val fill: Color)

/**
 * [c]'s tones: made lighter until it reads on GP's dark surfaces ([MIN_LUMINANCE]), so any colour can
 * be picked, a deep blue or red included. First as bright as its own hue goes, so a dark red stays red;
 * only then toward white.
 */
internal fun accentTones(c: Color): AccentTones {
    var a = c.copy(alpha = 1f)
    while (a.luminance() < MIN_LUMINANCE) {
        val top = maxOf(a.red, a.green, a.blue)
        if (top <= 0f || top >= 0.999f) break
        // At least one step of the 8 bits a channel has: 8 % of a nearly black one rounds back to itself.
        val k = minOf(maxOf(1.08f, 1f + 1f / (255f * top)), 1f / top)
        a = Color((a.red * k).coerceAtMost(1f), (a.green * k).coerceAtMost(1f), (a.blue * k).coerceAtMost(1f))
    }
    while (a.luminance() < MIN_LUMINANCE) a = lerp(a, Color.White, 0.08f)
    // A little of its own grey takes the glare off a pure colour on a dark screen.
    val soft = lerp(a, a.luminance().let { l -> kotlin.math.sqrt(l) }.let { Color(it, it, it) }, SOFTEN)
    return AccentTones(soft, lerp(soft, Color.White, 0.68f), lerp(GpColor.surface1, soft, 0.18f))
}

/** How much of its own grey an accent takes. */
private const val SOFTEN = 0.16f

/** 4.5:1 on the lightest surface text is put on. */
private const val MIN_LUMINANCE = 0.24f

/** The theme's shapes by role. */
internal object GpShape {
    /** Chips. */
    val chip = RoundedCornerShape(8.dp)
    /** Buttons and capsules. */
    val button = RoundedCornerShape(10.dp)
    val panel = RoundedCornerShape(14.dp)
    val dialog = RoundedCornerShape(20.dp)
}

/** Spacing steps and sizes shared by every page. */
internal object GpDim {
    val gapS = 4.dp
    val gap = 8.dp
    val gapL = 12.dp
    val hairline = 1.dp
    /** The smallest thing to tap, also where it draws smaller. */
    val touch = 44.dp
    val pageMaxWidth = 760.dp
}

/** How long a section, tab or switch takes to change: short enough never to be waited for. */
internal const val GP_MOTION_MS = 120

private val SANS: FontFamily = FontFamily.SansSerif
/** Values and codes, so their digits don't jump. */
internal val GP_MONO: FontFamily = FontFamily.Monospace

/** Equal-width digits, wherever a number changes inside a sentence. */
private const val TABULAR = "tnum"

private fun sans(size: Float, line: Float, weight: FontWeight = FontWeight.Normal, spacing: Float = 0.1f) = TextStyle(
    fontFamily = SANS, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = spacing.sp, fontFeatureSettings = TABULAR,
)

/** Text styles beyond Material's roles. */
internal object GpText {
    /** Section names, tags and units ([GpTag]). */
    val tag = sans(12f, 16f, FontWeight.Medium, 0.2f)
    /** A page's name. */
    val page = sans(19f, 24f, FontWeight.Normal, 0.1f)
    /** A setting's value beside its name. */
    val value = TextStyle(fontFamily = GP_MONO, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp)
}

private val GpTypography = Typography(
    displayLarge = sans(40f, 48f), displayMedium = sans(34f, 42f), displaySmall = sans(28f, 36f),
    headlineLarge = sans(24f, 30f), headlineMedium = sans(21f, 28f), headlineSmall = sans(18f, 24f, FontWeight.Medium),
    titleLarge = sans(17f, 22f, FontWeight.Medium),
    titleMedium = sans(15f, 20f, FontWeight.Medium),
    titleSmall = sans(14f, 19f, FontWeight.Medium),
    bodyLarge = sans(14f, 20f), bodyMedium = sans(14f, 19f), bodySmall = sans(12f, 17f),
    labelLarge = sans(13f, 18f, FontWeight.Medium, 0.3f),
    labelMedium = sans(12f, 16f, FontWeight.Medium, 0.4f),
    labelSmall = sans(11f, 15f, FontWeight.Medium, 0.5f),
)

private fun gpColors() = with(GpColor) {
    darkColorScheme(
        primary = accent, onPrimary = onAccent, primaryContainer = accentFill, onPrimaryContainer = accentText, inversePrimary = accentFill,
        secondary = textDim, onSecondary = bg, secondaryContainer = surface3, onSecondaryContainer = text,
        // No second accent: what Material draws in tertiary is only quieter than text.
        tertiary = Color(0xFFA9BDCB), onTertiary = bg, tertiaryContainer = surface3, onTertiaryContainer = text,
        background = bg, onBackground = text, surface = bg, onSurface = text, surfaceVariant = surface3, onSurfaceVariant = textDim,
        // No tint over raised surfaces.
        surfaceTint = bg,
        inverseSurface = text, inverseOnSurface = bg,
        error = error, onError = bg, errorContainer = Color(0xFF3A181D), onErrorContainer = Color(0xFFFFD9DC),
        outline = edge, outlineVariant = hairline, scrim = Color.Black,
        surfaceBright = surface3, surfaceDim = bg,
        surfaceContainerLowest = bg, surfaceContainerLow = surface1, surfaceContainer = surface2,
        surfaceContainerHigh = surface2, surfaceContainerHighest = surface3,
    )
}

private val GpShapes = Shapes(
    extraSmall = GpShape.chip, small = GpShape.chip, medium = GpShape.panel, large = GpShape.dialog, extraLarge = GpShape.dialog,
)

/** GP's look for everything inside [content]. */
@Composable
fun GpTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = remember(GpColor.accent) { gpColors() }, shapes = GpShapes, typography = GpTypography) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides GpDim.touch, content = content)
}
