package com.meridian11.books.bentobar.bar

import com.meridian11.books.bentobar.bar.HolidayLayerRules.Scene
import com.meridian11.books.bentobar.bar.HolidayLayerRules.Wants
import com.meridian11.books.bentobar.bar.HolidayLayerRules.Win
import com.meridian11.books.bentobar.data.BarConfig
import com.meridian11.books.bentobar.data.HolidayChoices
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.data.Position
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import kotlin.math.abs
import kotlin.random.Random

/**
 * Which of the holiday effects' windows are up for what runs, and how many frames a second they are drawn at
 * (docs/design/2.4/holiday.md, "Windows" and "Frames"). A window is there only while something is drawn in it: Play
 * Protect looks for overlays that show nothing.
 */
class HolidayLayerRulesTest {
    private val g = HolidayGeometry.of(Box(0, 0, 2560, 1600), statusBarH = 54, navInsetBottom = 84, density = 1.5f)

    /** A scene the layer shows with the access given, and [build] on top. */
    private fun scene(build: Scene.() -> Unit = {}) = Scene().apply { access = true; shows = true; build() }

    /** Snow falling in all three snow windows, puffs off a drift, Thomas on the ground and the lights. */
    private fun Scene.everything() {
        snowing = true; snowLeft = true; snowRight = true; snowGround = true; puffs = true; drift = true
        thomas(thomasOnTheGround()); lights = true
    }

    /** Thomas's box with his feet at [x] on the ground: about 26 px either side and 66 up at 1.5 px per dp. */
    private fun thomasOnTheGround(x: Int = 1200) = Box(x - 26, g.groundY - 66, x + 26, g.groundY + 6)
    private fun thomasOnTheRightSide() = Box(2560 - 13 - 26, 700 - 66, 2560 - 13 + 26, 700 + 6)

    private fun up(s: Scene) = HolidayLayerRules.up(s, g)
    private fun fps(s: Scene) = HolidayLayerRules.fps(s)

    @Test fun noAccessNoWindows() {
        assertEquals(emptySet<Win>(), up(scene { everything(); access = false }))
        assertEquals(emptySet<Win>(), up(scene { everything(); access = false; confetti = true }))
        assertEquals(0, fps(scene { everything(); access = false }))
    }

    @Test fun barSnowNeedsNoWindow() {
        val wants = HolidayLayerRules.wants(HolidayChoices.State(barSnow = true, confetti = false), hasItem = true, inSeason = true)
        assertFalse(wants.any)
        // With nothing made, nothing is up, and no frame is drawn.
        assertEquals(emptySet<Win>(), up(scene()))
        assertEquals(0, fps(scene()))
    }

    @Test fun lightsAloneMakeOnlyTheLightsWindow() {
        assertEquals(setOf(Win.LIGHTS), up(scene { lights = true }))
        assertEquals("the lights only twinkle", 8, fps(scene { lights = true }))
        assertEquals("fading in or out they move", 30, fps(scene { lights = true; lightsFading = true }))
    }

    @Test fun everythingHiddenWhenLayerHidden() {
        assertEquals(emptySet<Win>(), up(scene { everything(); shows = false }))
        assertEquals(emptySet<Win>(), up(scene { everything(); shows = false; confetti = true }))
        assertEquals(0, fps(scene { everything(); shows = false }))
    }

    @Test fun snowInEachWindowMakesThatWindowAtThirtyFrames() {
        val snow = scene { snowing = true; snowLeft = true; snowRight = true; snowGround = true }
        assertEquals(setOf(Win.LEFT, Win.RIGHT, Win.GROUND), up(snow))
        assertEquals(30, fps(snow))
        assertEquals(setOf(Win.LEFT, Win.RIGHT, Win.GROUND, Win.LIGHTS), up(snow.apply { lights = true }))
        assertEquals(setOf(Win.LEFT), up(scene { snowing = true; snowLeft = true }))
    }

    /** Snow that falls but has reached no window yet brings none: it is stepped all the same, so the first flakes come. */
    @Test fun snowInNoWindowYetBringsNoneButItsFrames() {
        val falling = scene { snowing = true }
        assertEquals(emptySet<Win>(), up(falling))
        assertEquals(30, fps(falling))
    }

    /** Once the snow stops and the last flake has landed, only the drift is left: the band alone, at 2 frames a second. */
    @Test fun aDriftAloneKeepsOnlyTheBandAtTwoFrames() {
        val melting = scene { drift = true }
        assertEquals(setOf(Win.GROUND), up(melting))
        assertEquals(2, fps(melting))
        assertEquals("puffs off the drift fly", 30, fps(scene { drift = true; puffs = true }))
        assertEquals("a puff in the band", setOf(Win.GROUND), up(scene { puffs = true; snowGround = true }))
        assertEquals("a puff in no window brings none, and is stepped until it is gone", emptySet<Win>(), up(scene { puffs = true }))
        assertEquals(30, fps(scene { puffs = true }))
    }

    @Test fun thomasOnTheGroundNeedsOnlyTheBand() {
        val walking = scene { thomas(thomasOnTheGround()) }
        assertEquals(setOf(Win.GROUND), up(walking))
        assertEquals(30, fps(walking))
        assertEquals("asleep at the nap spot", 8, fps(walking.apply { elfNapping = true }))
        // Walking in from the left edge, where he starts (24 px off it), the tip of his toe on the screen.
        assertEquals(setOf(Win.GROUND), up(scene { thomas(thomasOnTheGround(x = -24)) }))
        assertEquals("all of him off the screen", emptySet<Win>(), up(scene { thomas(thomasOnTheGround(x = -40)) }))
        assertEquals("gone", emptySet<Win>(), up(scene { thomas(thomasOnTheGround()); thomas(null) }))
    }

    @Test fun thomasOnASideBringsThatSidesWindow() {
        assertEquals(setOf(Win.RIGHT), up(scene { thomas(thomasOnTheRightSide()) }))
        // Sliding down to the ground he is in both for a moment.
        val low = Box(2560 - 39, g.groundY - 100, 2560 + 13, g.groundY - 28)
        assertEquals(setOf(Win.RIGHT, Win.GROUND), up(scene { thomas(low) }))
    }

    @Test fun confettiIsTheOnlyWindowWhileItFlies() {
        // Every other window would lie under it, and two windows of 0.8 over one point stop the touches there.
        val midnight = scene { everything(); confetti = true }
        assertEquals(setOf(Win.CONFETTI), up(midnight))
        assertEquals(30, fps(midnight))
        assertEquals(setOf(Win.CONFETTI), up(scene { confetti = true }))
    }

    @Test fun nothingMovingNoFrames() {
        assertEquals(0, fps(scene()))
        assertEquals(30, fps(scene { everything() }))
        assertEquals("the lights and a drift twinkle at the lights' pace", 8, fps(scene { lights = true; drift = true }))
    }

    /** The layer fills one scene in again for each frame: what a frame before set is gone when it no longer holds. */
    @Test fun oneSceneIsFilledInAgainForEachFrame() {
        val s = scene { everything() }
        val windows = java.util.EnumSet.noneOf(Win::class.java)
        assertEquals(setOf(Win.LEFT, Win.RIGHT, Win.GROUND, Win.LIGHTS), HolidayLayerRules.up(s, g, windows))
        HolidayLayerRules.snow(s, null, g, screenLeft = 0)
        s.thomas(null)
        s.lights = false
        assertEquals(emptySet<Win>(), HolidayLayerRules.up(s, g, windows))
        assertTrue("the same set, emptied", windows.isEmpty())
    }

    // ---- snow down the sides, from the field itself

    private fun field() = SnowField(2560f, (1600 - 54).toFloat(), g.side.toFloat(), 1.5f, Random(7)).apply { ground((g.groundY - g.top).toFloat()) }

    private fun Scene.snowFrom(f: SnowField?) = also { HolidayLayerRules.snow(it, f, g, screenLeft = 0) }

    /**
     * Snow that has just started: the flakes come in at the top of the sides, and fall for some fifteen seconds before the
     * first reaches the band along the ground. Until then nothing is drawn in the band, so its window is not up; once the
     * snow has stopped and the last of it has gone, no window is.
     */
    @Test fun theBandWaitsForTheFirstFlakeToReachIt() {
        val f = field()
        val s = scene().snowFrom(f)
        assertEquals("switched on, nothing has fallen yet", emptySet<Win>(), up(s))
        assertEquals("it moves all the same: frames come for the first flakes", 30, fps(s))

        f.step(0.5f)
        s.snowFrom(f)
        assertEquals("the first flakes are in the sides", setOf(Win.LEFT, Win.RIGHT), up(s))

        var seconds = 0.5f
        while (Win.GROUND !in up(s.snowFrom(f)) && seconds < 120f) {
            f.step(0.5f)
            seconds += 0.5f
        }
        assertTrue("the band came when a flake reached it, after $seconds s", seconds in 10f..60f)
        assertTrue("a flake is there", f.flakes.any { it.y + f.reach(it) > g.ground.top - g.top })

        // Under the lights the sides start below them: a flake up there is the lights window's.
        assertEquals(setOf(Win.LEFT, Win.RIGHT, Win.GROUND, Win.LIGHTS), up(s.apply { lights = true }.snowFrom(f)))

        f.falling = false
        f.settle = false
        var left = 0f
        while (!f.idle && left < 600f) { f.step(0.5f); left += 0.5f }
        s.lights = false
        assertEquals("the snow stopped, the last flake fell and the drift melted", emptySet<Win>(), up(s.snowFrom(f)))
        assertEquals(0, fps(s))
    }

    /** The drift is the band's, and Thomas's box decides his windows whatever the snow does. */
    @Test fun aDriftFromTheFieldKeepsTheBand() {
        val f = field()
        f.falling = false
        f.fill()
        val s = scene().snowFrom(f)
        assertTrue(s.drift)
        assertEquals(setOf(Win.GROUND), up(s))
        assertEquals(2, fps(s))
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

    // ---- the tick

    private fun at(t: String) = LocalDateTime.parse(t)

    /**
     * The layer's tick watches the snow's time, Thomas's visit, the season and midnight. Once a second only while effects
     * run and show, or around New Year's midnight while the confetti is on; else once a minute: nothing it watches needs
     * the second while nobody sees the effects.
     */
    @Test fun theTickIsOnceASecondOnlyWhileTheEffectsShowOrAtMidnight() {
        val snow = Wants(sides = true)
        val confetti = Wants(confetti = true)
        val day = at("2026-12-12T10:00")
        assertEquals(1_000L, HolidayLayerRules.tickMs(snow, shows = true, t = day))
        assertEquals("hidden: the bar is, or an app is full screen", 60_000L, HolidayLayerRules.tickMs(snow, shows = false, t = day))
        assertEquals("nothing wanted", 60_000L, HolidayLayerRules.tickMs(Wants(), shows = true, t = day))
        assertEquals("the confetti waits for midnight", 1_000L, HolidayLayerRules.tickMs(confetti, shows = true, t = day))
        assertEquals(60_000L, HolidayLayerRules.tickMs(confetti, shows = false, t = day))
        // Two minutes either side of midnight, shown or not, so the tick that sees the year turn is a second late at most.
        assertEquals(60_000L, HolidayLayerRules.tickMs(confetti, shows = false, t = at("2026-12-31T23:57:59.999")))
        assertEquals(1_000L, HolidayLayerRules.tickMs(confetti, shows = false, t = at("2026-12-31T23:58:00")))
        assertEquals(1_000L, HolidayLayerRules.tickMs(confetti, shows = false, t = at("2027-01-01T00:00:00")))
        assertEquals(1_000L, HolidayLayerRules.tickMs(confetti, shows = false, t = at("2027-01-01T00:01:59.999")))
        assertEquals(60_000L, HolidayLayerRules.tickMs(confetti, shows = false, t = at("2027-01-01T00:02:00")))
        assertEquals("confetti switched off", 60_000L, HolidayLayerRules.tickMs(Wants(lights = true), shows = false, t = at("2026-12-31T23:59:00")))
    }

    // ---- the frames' pace

    /**
     * Frames a second over [seconds] when each is asked for as the layer asks ([HolidayLayerRules.nextDue],
     * [HolidayLayerRules.askIn]) on a display refreshing [hz] times a second: Choreographer runs a callback on the first
     * refresh at or after its delay, and drawing a frame takes [workMs].
     */
    private fun paced(rate: Int, hz: Float, seconds: Int = 60, workMs: Long = 3): Double {
        val vsync = 1e9 / hz
        var frame = 0L
        var due = 0L
        var frames = 0
        val end = seconds * 1_000_000_000L
        while (true) {
            due = HolidayLayerRules.nextDue(due, frame, rate)
            val now = frame + workMs * 1_000_000
            val at = now + HolidayLayerRules.askIn(due, now, hz) * 1_000_000
            frame = (Math.ceil(at / vsync) * vsync).toLong()
            if (frame >= end) break
            frames++
        }
        return frames.toDouble() / seconds
    }

    /** 30, 8 and 2 frames a second hold on a display of 60, 90 or 120 Hz (a fixed 10 ms early made 40 at 120 Hz). */
    @Test fun theRatesHoldWhateverTheDisplaysRefresh() {
        for (hz in listOf(60f, 90f, 120f)) for (rate in listOf(30, 8, 2)) {
            val got = paced(rate, hz)
            assertTrue("$rate a second at $hz Hz: $got", abs(got - rate) <= 0.1)
        }
        // A slow frame doesn't make the next one come at once, nor two in a row.
        assertTrue(abs(paced(30, 120f, workMs = 20) - 30) <= 0.1)
    }

    @Test fun aFrameThatFellBehindStartsThePaceAgain() {
        val second = 1_000_000_000L
        val due = HolidayLayerRules.nextDue(0L, 5 * second, 30)
        assertEquals("the first: a period from the frame", 5 * second + second / 30, due)
        assertEquals("on time: a period after the one due", due + second / 30, HolidayLayerRules.nextDue(due, due + 1_000_000, 30))
        assertEquals("a second late: a period from the frame", 7 * second + second / 30, HolidayLayerRules.nextDue(due, 7 * second, 30))
        assertEquals("never a delay below none", 0L, HolidayLayerRules.askIn(due, due + second, 60f))
    }
}
