package com.mayureshraval.accessnav.ui

import com.mayureshraval.accessnav.util.Prefs
import com.mayureshraval.accessnav.util.ThemeChoices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class ThemeIntegrationTest {
    @Test fun migratesGraphicThemeWithoutConfusingItWithColourMode() {
        assertEquals(ThemeChoices.Selection(Prefs.THEME_NORDIC, Prefs.THEME_Y2K_FUTURISM),
            ThemeChoices.migrate(Prefs.THEME_Y2K_FUTURISM))
        assertEquals(ThemeChoices.Selection(Prefs.THEME_LIGHT, Prefs.THEME_K_DESIGN),
            ThemeChoices.migrate(Prefs.THEME_K_DESIGN))
        assertEquals(ThemeChoices.Selection(Prefs.THEME_DARK, Prefs.THEME_HALFTONE),
            ThemeChoices.migrate(Prefs.THEME_HALFTONE))
        assertEquals(ThemeChoices.Selection(Prefs.THEME_DARK, Prefs.THEME_HYPERBLOOM),
            ThemeChoices.migrate(Prefs.THEME_HYPERBLOOM))
        assertEquals(ThemeChoices.Selection(Prefs.THEME_PAPER, Prefs.THEME_NEO_SWISS),
            ThemeChoices.migrate(Prefs.THEME_NEO_SWISS))
        for (mode in Prefs.THEME_SYSTEM..Prefs.THEME_POLYMORPHIC) {
            assertEquals(ThemeChoices.Selection(mode, 0), ThemeChoices.migrate(mode))
        }
    }

    @Test fun ridingCapsDecorationAndOffAlwaysWins() {
        for (intensity in 0..2) {
            assertEquals(intensity + 1, ThemeDecor.decorationLevel(true, intensity, riding = false))
            assertEquals(1, ThemeDecor.decorationLevel(true, intensity, riding = true))
            assertEquals(0, ThemeDecor.decorationLevel(false, intensity, riding = true))
            assertEquals(0, ThemeDecor.decorationLevel(false, intensity, riding = false))
        }
    }

    @Test fun adjacentSurfaceRolesKeepDistinctArtworkAndQuietControls() {
        assertEquals(PanelArtworkKind.AMBIENT, PanelRole.SCREEN.artworkKind)
        assertEquals(PanelArtworkKind.EMBLEM, PanelRole.HEADER.artworkKind)
        assertEquals(PanelArtworkKind.PROFILE, PanelRole.PROFILE.artworkKind)
        assertEquals(PanelArtworkKind.GROUP_EDGE, PanelRole.GROUP.artworkKind)
        assertEquals(PanelArtworkKind.CARD_CORNER, PanelRole.CARD.artworkKind)
        assertEquals(PanelArtworkKind.GAUGE, PanelRole.INSTRUMENT.artworkKind)
        assertEquals(PanelArtworkKind.KEYLINE, PanelRole.NAVIGATION.artworkKind)
        assertEquals(PanelArtworkKind.ACTIVE_MARK, PanelRole.SELECTED.artworkKind)
        for (quiet in listOf(PanelRole.ROW, PanelRole.ICON, PanelRole.BUTTON, PanelRole.CHOOSER)) {
            assertEquals(PanelArtworkKind.BARE, quiet.artworkKind)
        }
    }

    @Test fun panelsUseDistinctSemanticCompositionsWithoutChangingThemeOrElementIdentity() {
        assertEquals(PanelVariant.ROUTE, PanelVariant.fromHint("Navigation"))
        assertEquals(PanelVariant.ROUTE, PanelVariant.fromHint("Navigation & Voice"))
        assertEquals(PanelVariant.TELEMETRY, PanelVariant.fromHint("Fuel range"))
        assertEquals(PanelVariant.CONTROLS, PanelVariant.fromHint("Map settings"))
        assertEquals(PanelVariant.PERSONAL, PanelVariant.fromHint("Appearance"))
        assertEquals(4, listOf("Navigation", "Fuel range", "Map settings", "Appearance")
            .map { PanelVariant.fromHint(it) }.toSet().size)
        assertEquals(PanelVariant.fromHint("custom title 123"), PanelVariant.fromHint("Custom Title 456"))
        assertEquals(PanelVariant.DEFAULT, PanelVariant.fromHint(null))
        assertEquals(PanelVariant.DEFAULT, PanelVariant.fromHint("123"))
    }

    @Test fun panelArtworkLeavesCentralContentQuietAndSmallPanelsBare() {
        assertEquals(null, contentPanelBounds(68f, 32f, false))
        for (width in listOf(120f, 180f, 360f, 720f)) {
            for (height in listOf(80f, 160f, 440f)) {
                val card = requireNotNull(contentPanelBounds(width, height, false))
                val group = requireNotNull(contentPanelBounds(width, height, true))
                for (bounds in listOf(card, group)) {
                    assertTrue(bounds.left >= width * .68f)
                    assertTrue(bounds.left + bounds.width <= width)
                    assertTrue(bounds.top >= 0f)
                    assertTrue(bounds.top + bounds.height <= height)
                    assertTrue(bounds.height <= height * .21f)
                }
                assertTrue(card.top + card.height < height * .5f)
                assertTrue(group.top > height * .5f)
            }
        }
    }

    @Test fun everyDesignAccentSupportsReadableButtonsInEveryMode() {
        for (style in VisualTheme.entries) for (mode in Palette.Mode.entries) {
            val palette = style.accentFor(mode, mode == Palette.Mode.LIGHT || mode == Palette.Mode.PAPER)
            val end = Accents.blend(palette[0], palette[2], .45f)
            for (fill in listOf(palette[0], end)) {
                val fg = Accents.luminance(palette[3])
                val bg = Accents.luminance(fill)
                val contrast = (max(fg, bg) + .05) / (min(fg, bg) + .05)
                assertTrue("${style.title} with $mode has contrast $contrast", contrast >= 4.5)
            }
        }
    }
}
