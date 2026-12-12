package com.meridian11.books.bentobar.bar

import com.meridian11.books.bentobar.bar.HolidayLayerRules.Scene
import com.meridian11.books.bentobar.bar.HolidayLayerRules.Win
import com.meridian11.books.bentobar.data.BarConfig
import com.meridian11.books.bentobar.data.HolidayChoices
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.data.Position
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which of the holiday effects' windows are up for what runs, and how many frames a second they are drawn at
 * (docs/design/2.4/holiday.md, "Windows" and "Frames"). A window is there only while something is drawn in it: Play
 * Protect looks for overlays that show nothing.
 */
class HolidayLayerRulesTest {
    private val g = HolidayGeometry.of(Box(0, 0, 2560, 1600), statusBarH = 54, navInsetBottom = 84, density = 1.5f)
    private val on = Scene(access = true, shows = true)
    private val everything = on.copy(flakes = true, puffs = true, drift = true, elf = thomasOnTheGround(), lights = true)

    /** Thomas's box with his feet at [x] on the ground: about 26 px either side and 66 up at 1.5 px per dp. */
    private fun thomasOnTheGround(x: Int = 1200) = Box(x - 26, g.groundY - 66, x + 26, g.groundY + 6)
    private fun thomasOnTheRightSide() = Box(2560 - 13 - 26, 700 - 66, 2560 - 13 + 26, 700 + 6)

    private fun up(s: Scene) = HolidayLayerRules.up(s, g)
    private fun fps(s: Scene) = HolidayLayerRules.fps(s)

    @Test fun noAccessNoWindows() {
        assertEquals(emptySet<Win>(), up(everything.copy(access = false)))
        assertEquals(emptySet<Win>(), up(everything.copy(access = false, confetti = true)))
        assertEquals(0, fps(everything.copy(access = false)))
    }

    @Test fun barSnowNeedsNoWindow() {
        val wants = HolidayLayerRules.wants(HolidayChoices.State(barSnow = true, confetti = false), hasItem = true, inSeason = true)
        assertFalse(wants.any)
        // With nothing made, nothing is up, and no frame is drawn.
        assertEquals(emptySet<Win>(), up(on))
        assertEquals(0, fps(on))
    }

    @Test fun lightsAloneMakeOnlyTheLightsWindow() {
        val lights = on.copy(lights = true)
        assertEquals(setOf(Win.LIGHTS), up(lights))
        assertEquals("the lights only twinkle", 8, fps(lights))
        assertEquals("fading in or out they move", 30, fps(lights.copy(lightsFading = true)))
    }

    @Test fun everythingHiddenWhenLayerHidden() {
        assertEquals(emptySet<Win>(), up(everything.copy(shows = false)))
        assertEquals(emptySet<Win>(), up(everything.copy(shows = false, confetti = true)))
        assertEquals(0, fps(everything.copy(shows = false)))
    }

    @Test fun snowMakesTheSidesAndTheBandAtThirtyFrames() {
        val snow = on.copy(flakes = true)
        assertEquals(setOf(Win.LEFT, Win.RIGHT, Win.GROUND), up(snow))
        assertEquals(30, fps(snow))
        assertEquals(setOf(Win.LEFT, Win.RIGHT, Win.GROUND, Win.LIGHTS), up(snow.copy(lights = true)))
    }

    /** Once the snow stops and the last flake has landed, only the drift is left: the band alone, at 2 frames a second. */
    @Test fun aDriftAloneKeepsOnlyTheBandAtTwoFrames() {
        val drift = on.copy(drift = true)
        assertEquals(setOf(Win.GROUND), up(drift))
        assertEquals(2, fps(drift))
        assertEquals("puffs off the drift fly", 30, fps(drift.copy(puffs = true)))
        assertEquals(setOf(Win.GROUND), up(on.copy(puffs = true)))
    }

    @Test fun thomasOnTheGroundNeedsOnlyTheBand() {
        val walking = on.copy(elf = thomasOnTheGround())
        assertEquals(setOf(Win.GROUND), up(walking))
        assertEquals(30, fps(walking))
        assertEquals("asleep at the nap spot", 8, fps(walking.copy(elfNapping = true)))
        // Walking in from the left edge, where he starts (24 px off it), the tip of his toe on the screen.
        assertEquals(setOf(Win.GROUND), up(on.copy(elf = thomasOnTheGround(x = -24))))
        assertEquals("all of him off the screen", emptySet<Win>(), up(on.copy(elf = thomasOnTheGround(x = -40))))
    }

    @Test fun thomasOnASideBringsThatSidesWindow() {
        assertEquals(setOf(Win.RIGHT), up(on.copy(elf = thomasOnTheRightSide())))
        // Sliding down to the ground he is in both for a moment.
        val low = Box(2560 - 39, g.groundY - 100, 2560 + 13, g.groundY - 28)
        assertEquals(setOf(Win.RIGHT, Win.GROUND), up(on.copy(elf = low)))
    }

    @Test fun confettiIsTheOnlyWindowWhileItFlies() {
        // Every other window would lie under it, and two windows of 0.8 over one point stop the touches there.
        val midnight = everything.copy(confetti = true)
        assertEquals(setOf(Win.CONFETTI), up(midnight))
        assertEquals(30, fps(midnight))
        assertEquals(setOf(Win.CONFETTI), up(on.copy(confetti = true)))
    }

    @Test fun nothingMovingNoFrames() {
        assertEquals(0, fps(on))
        assertEquals(30, fps(everything))
        assertEquals("the lights and a drift twinkle at the lights' pace", 8, fps(on.copy(lights = true, drift = true)))
    }

    @Test fun theChoicesAskForTheEffectsOnlyWithTheItemInTheSeason() {
        val all = HolidayChoices.State(barSnow = true, sides = true, elf = true, lights = true, confetti = true)
        val wants = HolidayLayerRules.wants(all, hasItem = true, inSeason = true)
        assertTrue(wants.sides && wants.elf && wants.lights && wants.confetti && wants.any)
        assertFalse("no Holiday item in the layout: confetti is on by default, and must not burst from nowhere",
            HolidayLayerRules.wants(HolidayChoices.State(), hasItem = false, inSeason = true).any)
        assertFalse(HolidayLayerRules.wants(all, hasItem = false, inSeason = true).any)
        assertFalse(HolidayLayerRules.wants(all, hasItem = true, inSeason = false).any)
        assertTrue("the defaults wait for midnight", HolidayLayerRules.wants(HolidayChoices.State(), hasItem = true, inSeason = true).confetti)
    }

    /** Snow in the bar falls through the Holiday item's own strip, and only while nothing stops every effect. */
    @Test fun snowInTheBarIsTheItemsOwnStripsOnly() {
        val on = HolidayChoices.State(barSnow = true)
        val bar = BarConfig(items = listOf(ItemConfig(id = "h", type = "holiday", area = Position.LEFT), ItemConfig(id = "c", type = "clock", area = Position.RIGHT)))
        assertTrue(HolidayLayerRules.barSnow(on, bar, Position.LEFT, inSeason = true))
        assertFalse("another area's strip", HolidayLayerRules.barSnow(on, bar, Position.RIGHT, inSeason = true))
        assertFalse("switched off", HolidayLayerRules.barSnow(HolidayChoices.State(), bar, Position.LEFT, inSeason = true))
        assertFalse("out of season", HolidayLayerRules.barSnow(on, bar, Position.LEFT, inSeason = false))
        assertFalse("presenting", HolidayLayerRules.barSnow(on, bar.copy(presenting = true), Position.LEFT, inSeason = true))
        assertFalse("No animations", HolidayLayerRules.barSnow(on, bar.copy(noAnimations = true), Position.LEFT, inSeason = true))
        assertFalse("no Holiday item", HolidayLayerRules.barSnow(on, bar.copy(items = bar.items.drop(1)), Position.RIGHT, inSeason = true))
    }
}
