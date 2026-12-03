package com.cadence.music.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.text.font.ResourceFont
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class ThemeContrastTest {

    private fun srgbChannelToLinear(c: Int): Double {
        val v = c / 255.0
        return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }

    private fun wcagLuminance(color: Color): Double {
        val argb = color.toArgb()
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return 0.2126 * srgbChannelToLinear(r) +
            0.7152 * srgbChannelToLinear(g) +
            0.0722 * srgbChannelToLinear(b)
    }

    private fun contrastRatio(a: Color, b: Color): Double {
        val la = wcagLuminance(a)
        val lb = wcagLuminance(b)
        val hi = maxOf(la, lb)
        val lo = minOf(la, lb)
        return (hi + 0.05) / (lo + 0.05)
    }

    @Test
    fun onPrimaryPicksHigherContrastBetweenBlackAndWhiteAndPassesAA() {
        for (spec in BUILTIN_THEMES) {
            for (dark in listOf(false, true)) {
                val scheme = schemeFor(spec, dark)
                val crBlack = contrastRatio(Color.Black, scheme.primary)
                val crWhite = contrastRatio(Color.White, scheme.primary)
                val expected = if (crBlack > crWhite) Color.Black else Color.White
                assertEquals("${spec.id} dark=$dark onPrimary", expected, scheme.onPrimary)
                val actualCr = contrastRatio(scheme.onPrimary, scheme.primary)
                assertTrue(
                    "${spec.id} dark=$dark onPrimary/primary CR=$actualCr < 4.5",
                    actualCr >= 4.5,
                )
            }
        }
    }

    @Test
    fun lightAccentsHitAAOnBackgroundExceptAppleAndDarkBrandHexesPreserved() {
        val expectedDarkAccents = mapOf(
            "iris" to 0xFF9D8BFF.toInt(),
            "spotify" to 0xFF1ED760.toInt(),
            "applemusic" to 0xFFFC5163.toInt(),
            "analog" to 0xFFE5734A.toInt(),
            "studio" to 0xFF00E5FF.toInt(),
            "nocturne" to 0xFFDDB558.toInt(),
        )
        for (spec in BUILTIN_THEMES) {
            assertEquals("${spec.id} accentDark preserved", expectedDarkAccents[spec.id], spec.accentDark)
            val light = schemeFor(spec, dark = false)
            val crPrimaryBg = contrastRatio(light.primary, light.background)
            if (spec.id == "applemusic") {
                assertEquals("applemusic accentLight untouched", 0xFFFA2D48.toInt(), spec.accentLight)
            } else {
                assertTrue(
                    "${spec.id} light primary/bg CR=$crPrimaryBg < 4.5",
                    crPrimaryBg >= 4.5,
                )
            }
        }
    }

    @Test
    fun darkOutlinesMeetNonTextContrastAndOutlineVariantDoesNotLeakDefault() {
        val m3DefaultDarkOutlineVariant = Color(0xFF49454F)
        val m3DefaultLightOutlineVariant = Color(0xFFCAC4D0)
        for (spec in BUILTIN_THEMES) {
            val dark = schemeFor(spec, dark = true)
            val crOutlineBg = contrastRatio(dark.outline, dark.background)
            val crOutlineSv = contrastRatio(dark.outline, dark.surfaceVariant)
            assertTrue("${spec.id} dark outline/bg CR=$crOutlineBg < 3.0", crOutlineBg >= 3.0)
            assertTrue("${spec.id} dark outline/surfaceVariant CR=$crOutlineSv < 3.0", crOutlineSv >= 3.0)
            assertNotEquals("${spec.id} dark outlineVariant leaked M3 default", m3DefaultDarkOutlineVariant, dark.outlineVariant)

            val light = schemeFor(spec, dark = false)
            assertNotEquals("${spec.id} light outlineVariant leaked M3 default", m3DefaultLightOutlineVariant, light.outlineVariant)
        }
    }

    @Test
    fun serifDisplayTitleMediumDoesNotForceDisplayOpticalSize44() {
        val typo = typographyFor(SkinFont.SERIF_DISPLAY)
        val titleFamily = typo.titleMedium.fontFamily as FontListFontFamily
        val displayFamily = typo.displayLarge.fontFamily as FontListFontFamily
        val density = Density(1f)
        val titleOpsz = titleFamily.fonts
            .filterIsInstance<ResourceFont>()
            .first()
            .variationSettings.settings
            .firstOrNull { it.axisName == "opsz" }
            ?.toVariationValue(density)
        val displayOpsz = displayFamily.fonts
            .filterIsInstance<ResourceFont>()
            .first()
            .variationSettings.settings
            .firstOrNull { it.axisName == "opsz" }
            ?.toVariationValue(density)
        assertEquals(44f, displayOpsz)
        assertTrue("titleMedium opsz=$titleOpsz should be <= 20f", (titleOpsz ?: 44f) <= 20f)
    }

    @Test
    fun nowPlayingBackdropClampsBrightCoversToKeepLightForegroundReadable() {
        val covers = listOf(null, Color.White, Color(0xFFFFEE55), Color(0xFF80FFFF), Color(0xFF142038))
        for (spec in BUILTIN_THEMES) {
            for (cover in covers) {
                val palette = nowPlayingBackdrop(spec, cover)
                val scheme = palette.colorScheme
                for ((idx, stop) in palette.gradientColors.withIndex()) {
                    val fgCr = contrastRatio(scheme.onSurface, stop)
                    val variantCr = contrastRatio(scheme.onSurfaceVariant, stop)
                    val primaryCr = contrastRatio(scheme.primary, stop)
                    assertTrue("${spec.id} cover=$cover stop#$idx fg CR=$fgCr < 7.0", fgCr >= 7.0)
                    assertTrue("${spec.id} cover=$cover stop#$idx variant CR=$variantCr < 4.5", variantCr >= 4.5)
                    assertTrue("${spec.id} cover=$cover stop#$idx primary CR=$primaryCr < 4.5", primaryCr >= 4.5)
                }
                val onPrimaryCr = contrastRatio(scheme.onPrimary, scheme.primary)
                assertTrue("${spec.id} cover=$cover onPrimary CR=$onPrimaryCr < 4.5", onPrimaryCr >= 4.5)
            }
        }
    }
}
