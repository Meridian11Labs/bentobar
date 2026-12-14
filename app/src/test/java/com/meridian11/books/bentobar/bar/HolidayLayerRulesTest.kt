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

    // ---- 2.5's acts: the reindeer, the sleigh and its team, the snowman (docs/design/2.5/acts.md)

    /** Each actor's box brings the windows it is drawn in, and none it isn't: as Thomas's does. */
    @Test fun upCountsActors() {
        assertEquals("a snowman in the band", setOf(Win.GROUND), up(scene { actor(1200, g.groundY - 90, 1260, g.groundY + 4) }))
        assertEquals("the sleigh up the right side", setOf(Win.RIGHT), up(scene { actor(2480, 600, 2560, 700) }))
        assertEquals("the sleigh at the foot of the left side", setOf(Win.LEFT, Win.GROUND),
            up(scene { actor(20, g.ground.top - 30, 120, g.ground.top + 30) }))
        assertEquals("two actors, two windows", setOf(Win.LEFT, Win.GROUND),
            up(scene { actor(1200, g.groundY - 90, 1260, g.groundY); actor(10, 600, 60, 700) }))
        assertEquals("all of it off the screen: a reindeer before it trots in", emptySet<Win>(), up(scene { actor(-200, 1400, -100, 1500) }))
        assertEquals("above the sides' top: the sleigh coming in out of sight", emptySet<Win>(), up(scene { actor(10, -100, 60, g.top) }))
        assertEquals("in the middle of the screen, above the band", emptySet<Win>(), up(scene { actor(1200, 600, 1300, 700) }))
        assertEquals("nothing without the access", emptySet<Win>(), up(scene { actor(1200, g.groundY - 90, 1260, g.groundY); access = false }))
        assertEquals("nothing while hidden", emptySet<Win>(), up(scene { actor(1200, g.groundY - 90, 1260, g.groundY); shows = false }))
        // The scene is filled in again for each frame: the actors of the frame before are gone.
        val s = scene { actor(1200, g.groundY - 90, 1260, g.groundY) }
        s.noActors()
        assertEquals(0, s.actors)
        assertEquals(emptySet<Win>(), up(s))
    }

    /** Santa's sleigh swoops down the side farther from Thomas: that side's window is up while it is in it. */
    @Test fun sleighInSideKeepsSideUp() {
        val top = g.top
        val v = Visit(2560f, (1600 - top).toFloat(), g.side.toFloat(), 1.5f, Random(1)).apply { ground((g.groundY - top).toFloat()) }
        // He walks in from the left, so Santa comes down the right.
        repeat(60) { v.step(1f / 30f) }
        v.goHome()
        val s = scene()
        var inRight = 0
        var frames = 0
        while (v.sleigh?.stopped != true) {
            assertTrue("stopped within 20 s", frames++ < 600)
            v.step(1f / 30f)
            HolidayLayerRules.acts(s, v, null, g, screenLeft = 0)
            assertTrue(s.moving)
            assertEquals(30, fps(s))
            val body = v.sleigh!!.body
            val y = top + body.y
            // Well inside the side window (it comes in from past the screen's edge, where no window is).
            if (body.x > 2560 - g.side + 60 && body.x < 2560 - 60 && y > top + 70 && y < g.ground.top - 10) {
                inRight++
                assertTrue("in the right side at ${body.x}, $y: ${up(s)}", Win.RIGHT in up(s))
                assertFalse("never the left side's", Win.LEFT in up(s))
            }
        }
        assertTrue("it came down the right side ($inRight frames)", inRight > 5)
        assertTrue("stopped in the band", Win.GROUND in up(s))
        assertFalse(Win.RIGHT in up(s.apply { HolidayLayerRules.acts(this, v, null, g, screenLeft = 0) }))
    }

    /** A snowman left standing after the visit is still: it melts at the drift's two frames a second, in the band alone. */
    @Test fun standingSnowmanAloneIsTwoFps() {
        val sm = Snowman(2560f * Snowman.SPOT, 1, 1.5f, hat = true).apply {
            groundAt((g.groundY - g.top).toFloat())
            finish()
        }
        val s = scene()
        HolidayLayerRules.acts(s, null, sm, g, screenLeft = 0)
        assertFalse(s.moving)
        assertEquals(setOf(Win.GROUND), up(s))
        assertEquals(2, fps(s))
        assertEquals("with Thomas napping, his nap's pace", 8, fps(s.apply { thomas(thomasOnTheGround()); elfNapping = true }))
        assertEquals("with a drift too, still two", 2, fps(scene { drift = true }.also { HolidayLayerRules.acts(it, null, sm, g, screenLeft = 0) }))
        // Melted away: nothing is left of it, and no window.
        sm.advance(Snowman.MELT_S.toFloat() + 1f, melting = true)
        assertTrue(sm.gone)
        val after = scene()
        HolidayLayerRules.acts(after, null, sm, g, screenLeft = 0)
        assertEquals(emptySet<Win>(), up(after))
        assertEquals(0, fps(after))
    }

    /** Anything of the acts that moves (a reindeer, the sleigh, a rolling ball, the shovel, its clumps) is drawn at 30. */
    @Test fun movingActorIsThirtyFps() {
        assertEquals(30, fps(scene { actor(1200, g.groundY - 90, 1260, g.groundY); moving = true }))
        assertEquals("a reindeer still outside the edge: frames all the same, so it comes in; no window yet",
            30, fps(scene { moving = true }))
        assertEquals(emptySet<Win>(), up(scene { moving = true }))
        assertEquals("nothing moves while hidden", 0, fps(scene { moving = true; shows = false }))
        // From a visit: the reindeer staged, trotting in from the far side.
        val v = Visit(2560f, (1600 - g.top).toFloat(), g.side.toFloat(), 1.5f, Random(2)).apply { ground((g.groundY - g.top).toFloat()) }
        v.stage(Act.DEER)
        var frames = 0
        while (v.deer == null) {
            assertTrue(frames++ < 300)
            v.step(1f / 30f)
        }
        val s = scene()
        HolidayLayerRules.acts(s, v, null, g, screenLeft = 0)
        assertTrue("it comes from past the far edge", v.deer!!.x > 2560f)
        assertTrue(s.moving)
        assertEquals(30, fps(s))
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

    // ---- 2.5.1: Thomas's own window, which takes a click

    private val frame = 1f / 30f

    private fun visitOnG(density: Float = 1.5f, geo: HolidayGeometry.Windows = g) =
        Visit(2560f, (1600 - geo.top).toFloat(), geo.side.toFloat(), density, Random(1)).apply { ground((geo.groundY - geo.top).toFloat()) }

    private fun Visit.runUntil(most: Float = 300f, until: (Visit) -> Boolean) {
        var t = 0f
        while (!until(this)) {
            assertTrue("not within $most s", t < most)
            step(frame)
            t += frame
        }
    }

    private fun Scene.thomasFrom(v: Visit?, geo: HolidayGeometry.Windows = g) = also { HolidayLayerRules.thomas(it, v, geo, screenLeft = 0) }

    private fun ownBox(s: Scene) = Box(s.ownLeft, s.ownTop, s.ownRight, s.ownBottom)

    /** Where each window that is up for [s] is on the screen: Thomas's own where the scene has it. */
    private fun boxes(s: Scene): Map<Win, Box> =
        up(s).associateWith { w -> if (w == Win.THOMAS) ownBox(s) else HolidayLayerRules.boxOf(w, g, s.lights) }

    /**
     * On the ground Thomas has a window of his own, and once it has drawn him it is the only one that draws him: the band
     * is not up for him. Until then the band draws him too, so he never blinks out as the new window comes.
     */
    @Test fun thomasOnTheGroundIsInHisOwnWindowAlone() {
        val v = visitOnG()
        v.runUntil { it.elf.x > 1200f }
        val s = scene().thomasFrom(v)
        assertTrue(s.own)
        assertFalse(s.ownShown)
        assertTrue("the band draws him until his own window has", s.elfInOthers)
        assertEquals(setOf(Win.THOMAS, Win.GROUND), up(s))
        s.ownShown = true
        assertFalse(s.elfInOthers)
        assertEquals(setOf(Win.THOMAS), up(s))
        assertEquals("he walks", 30, fps(s))
        // With snow in the band the band is up for the snow, and still doesn't draw him.
        assertEquals(setOf(Win.THOMAS, Win.GROUND), up(s.apply { drift = true }))
        assertFalse(s.elfInOthers)
        // Nothing while hidden or without the access.
        assertEquals(emptySet<Win>(), up(scene { shows = false }.thomasFrom(v)))
        assertEquals(emptySet<Win>(), up(scene { access = false }.thomasFrom(v)))
        // Confetti: the one untouchable window, and his own over it.
        assertEquals(setOf(Win.THOMAS, Win.CONFETTI), up(scene { confetti = true }.thomasFrom(v).apply { ownShown = true }))
    }

    /** Up exactly while he is drawn on the ground: walking, standing, an act there, sitting, napping, jumping; never else. */
    /**
     * Up exactly while a click on him can do something (2.5.1, the review's I1): he walks or stands on the ground between
     * the sides' feet ([Visit.pokeable]), or a click's turn or jump is under way. Busy (an act, sitting, napping, the
     * ground moving, Santa on his way), at the edge or off the ground he is the band's or a side's, as in 2.5.0, and a click
     * there reaches the app beneath.
     */
    @Test fun thomasHasHisOwnWindowExactlyWhileAClickCanAct() {
        fun own(set: (Visit) -> Unit): Boolean {
            val v = visitOnG()
            set(v)
            return scene().thomasFrom(v).own
        }
        assertTrue("walking", own { v -> v.runUntil { it.elf.x > 600f } })
        assertTrue("standing", own { v -> v.runUntil { it.elf.doing == Elf.Pose.STAND } })
        assertTrue("a click's turn", own { v -> v.runUntil { it.elf.x > 600f }; v.poke(); v.step(frame); assertTrue(v.elf.tricking) })
        assertTrue("a click's jump", own { v -> v.runUntil { it.elf.x > 600f }; v.poke(); v.run(0.4f); v.poke(); v.run(0.2f); assertTrue(v.elf.jumping) })
        assertFalse("walking in, his toe on the screen", own { it.step(frame) })
        assertFalse("an act on the ground", own { v -> v.runUntil { it.elf.x > 600f }; v.stage(Act.SNOWMAN); v.runUntil { it.act != null } })
        assertFalse("a click's shovel", own { v ->
            v.runUntil { it.elf.x > 600f }; v.poke(); v.run(0.4f); v.poke(); v.run(0.7f); assertEquals(Poke.SHOVEL, v.poke())
        })
        assertFalse("sitting", own { v -> v.runUntil { it.elf.pose == Elf.Pose.SIT } })
        assertFalse("napping", own { v -> v.step(frame); v.elf.napNow(); v.step(frame) })
        assertFalse("the ground moving under him", own { v -> v.runUntil { it.elf.x > 600f }; v.ground(1546f); v.step(frame); assertTrue(v.elf.groundMoving) })
        assertFalse("Santa on his way", own { v -> v.runUntil { it.elf.x > 600f }; v.goHome(); v.step(frame) })
        assertFalse("climbing", own { v -> v.runUntil { it.elf.lift > 0f } })
        assertFalse("waving up a side", own { v -> v.runUntil { it.elf.pose == Elf.Pose.WAVE } })
        assertFalse("sliding down", own { v -> v.runUntil { it.elf.pose == Elf.Pose.SLIDE && it.elf.lift > 0f } })
        assertFalse("riding", own { v -> v.runUntil { it.elf.x > 600f }; v.goHome(); v.runUntil(30f) { it.elf.riding } })
        assertFalse("gone", own { v -> v.runUntil { it.elf.x > 600f }; v.goHome(); v.runUntil(30f) { it.elf.gone } })
        assertFalse("no visit", scene().thomasFrom(null).own)
        // Busy on the ground he is the band's, as in 2.5.0: the band is up for him and draws him.
        val busy = visitOnG()
        busy.runUntil { it.elf.pose == Elf.Pose.SIT }
        val s = scene().thomasFrom(busy)
        assertTrue(s.elfInOthers)
        assertEquals(setOf(Win.GROUND), up(s))
        // Up a side he is drawn as before, in the side's window.
        val v = visitOnG()
        v.runUntil { it.elf.pose == Elf.Pose.WAVE }
        val side = scene().thomasFrom(v)
        assertTrue(side.elf)
        assertEquals(setOf(Win.RIGHT), up(side))
    }

    /**
     * Where it is put up: his box grown by 4 dp, and 32 dp more ahead of him as he walks (2.5.2), held inside the screen;
     * in a jump the jump's whole height and no lead.
     */
    @Test fun thomasWindowIsHisBoxGrownAndHeldInside() {
        for (density in listOf(1.5f, 3f)) {
            val geo = HolidayGeometry.of(Box(0, 0, 2560, 1600), statusBarH = 54, navInsetBottom = 84, density = density)
            val k = density / 1.5f
            val m = kotlin.math.ceil(4f * density).toInt()
            val lead = kotlin.math.ceil(32f * density).toInt()
            val v = visitOnG(density, geo)
            v.runUntil { it.elf.x > 1000f }
            assertEquals("he walks to the right", 1, v.elf.facing)
            val s = Scene().apply { access = true; shows = true }.thomasFrom(v, geo)
            val box = HolidayGeometry.thomas(v.elf.x, v.elf.y, density, 0, geo.top)
            assertEquals(Box(box.left - m, box.top - m, box.right + m + lead, box.bottom + m), ownBox(s))
            assertEquals("his feet on the ground", geo.groundY + kotlin.math.ceil(6f * k).toInt() + m, s.ownBottom)
            // A click's jump: a window put up in it holds all of it, from his feet on the ground, and has no lead.
            v.poke()
            v.run(0.5f)
            v.poke()
            val at = HolidayGeometry.thomas(v.elf.x, v.elf.groundY, density, 0, geo.top)
            val jump = Box(at.left - m, at.top - kotlin.math.ceil(22f * k).toInt() - m, at.right + m, at.bottom + m)
            var frames = 0
            while (v.elf.jumping) {
                val mid = Scene().apply { access = true; shows = true }.thomasFrom(v, geo)
                assertEquals(jump, ownBox(mid))
                assertTrue("he is inside it", mid.elfTop >= mid.ownTop && mid.elfBottom <= mid.ownBottom)
                v.step(frame)
                frames++
            }
            assertTrue(frames >= 16)
            val after = Scene().apply { access = true; shows = true }.thomasFrom(v, geo)
            assertEquals("back down, it is his box again", box.top - m, after.ownTop)
        }
        // Just past the left side's foot, where a click first does something: held at the screen's edge, the lead whole.
        val v = visitOnG()
        v.runUntil { it.pokeable }
        val s = scene().thomasFrom(v)
        assertTrue(s.own)
        assertEquals(0, s.ownLeft)
        assertEquals(kotlin.math.ceil(v.elf.x + 36f).toInt() + 6 + 48, s.ownRight)
    }

    // ---- 2.5.2: Thomas's own window moves in steps

    /**
     * The layer's frames as far as Thomas's own window goes: each frame the visit moves on, the scene is filled in, his
     * window is put where the steps say, and every window that is up draws once: his own draws him or nothing
     * ([HolidayLayerRules.Steps.draws]), the others him while he is theirs ([Scene.elfInOthers]). What each drew, and where
     * his window was moved, frame by frame.
     */
    private inner class Frames(val v: Visit, val geo: HolidayGeometry.Windows = g) {
        val s = Scene().apply { access = true; shows = true }
        /** His window drew him in that frame; the others did; his window was moved in it. */
        val own = ArrayList<Boolean>()
        val others = ArrayList<Boolean>()
        val moved = ArrayList<Boolean>()
        /** Where his window was in each frame; null: none. */
        val at = ArrayList<Box?>()
        private var drew = 0
        private var handed = false

        fun frame() {
            v.step(frame)
            HolidayLayerRules.thomas(s, v, geo, 0, drew, handed)
            // Without a window of his own the layer takes it down (after a frame or so, as it lingers).
            if (!s.own) s.steps.gone()
            val place = if (s.own) ownBox(s) else null
            moved += place != null && at.lastOrNull() != null && place != at.last()
            at += place
            own += place != null && s.steps.draws
            if (place != null) drew++
            others += s.elfInOthers
            // A window drew him in this frame, so by the next he is handed over to it.
            handed = s.elfInOthers
        }

        fun run(seconds: Float) = repeat(kotlin.math.round(seconds / frame).toInt()) { frame() }

        fun runUntil(most: Float = 300f, until: () -> Boolean) {
            var t = 0f
            while (!until()) {
                assertTrue("not within $most s", t < most)
                frame()
                t += frame
            }
        }

        fun still() = runUntil(2f) { s.steps.phase == HolidayLayerRules.Steps.Phase.STILL }

        val moves: Int get() = moved.count { it }
    }

    /**
     * The step itself, frame by frame (2.5.2): his window stands still while his box and its margin are inside it and the
     * lead is ahead of him; once they would leave it he is handed to the windows he is in, and his window draws him until
     * they have drawn him, then nothing; once it has drawn nothing it is moved, once, to his box and the lead ahead; once it
     * has drawn a frame there it draws him again, and once it has drawn him the others leave him out.
     */
    @Test fun aStepHandsHimOverMovesOnceAndHandsHimBack() {
        val st = HolidayLayerRules.Steps()
        fun place() = Box(st.left, st.top, st.right, st.bottom)
        fun at(l: Int, r: Int, lead: Int) {
            st.need(l, 0, r, 50)
            st.want(if (lead < 0) l - 50 else l, 0, if (lead > 0) r + 50 else r, 50)
        }
        // Put up walking right: at his box and the lead, drawing him; the others too until it has drawn.
        at(100, 200, 1)
        st.follow(1, drew = 0, handed = false)
        assertEquals(Box(100, 0, 250, 50), place())
        assertEquals(HolidayLayerRules.Steps.Phase.BACK, st.phase)
        assertTrue(st.draws)
        assertFalse(st.shown)
        st.follow(1, drew = 0, handed = false)
        assertFalse("it has not drawn yet", st.shown)
        st.follow(1, drew = 1, handed = false)
        assertTrue(st.shown)
        // He walks into the lead: it stands still.
        at(140, 240, 1)
        st.follow(1, drew = 2, handed = false)
        assertEquals(HolidayLayerRules.Steps.Phase.STILL, st.phase)
        assertEquals(Box(100, 0, 250, 50), place())
        at(150, 250, 1)
        st.follow(1, drew = 3, handed = false)
        assertEquals("all of him still inside", HolidayLayerRules.Steps.Phase.STILL, st.phase)
        // A pixel more and he would leave it: he is handed over, and his window still draws him where it is.
        at(151, 251, 1)
        st.follow(1, drew = 4, handed = false)
        assertEquals(HolidayLayerRules.Steps.Phase.HANDING, st.phase)
        assertFalse(st.shown)
        assertTrue(st.draws)
        at(152, 252, 1)
        st.follow(1, drew = 5, handed = false)
        assertTrue("the others have not drawn him yet", st.draws)
        st.follow(1, drew = 6, handed = true)
        assertFalse("they have: it draws nothing", st.draws)
        assertEquals(Box(100, 0, 250, 50), place())
        st.follow(1, drew = 6, handed = true)
        assertEquals("not moved before it has drawn nothing", Box(100, 0, 250, 50), place())
        at(153, 253, 1)
        st.follow(1, drew = 7, handed = true)
        assertEquals(HolidayLayerRules.Steps.Phase.MOVING, st.phase)
        assertEquals("moved once, to his box and the lead now", Box(153, 0, 303, 50), place())
        assertEquals(1, st.moves)
        assertFalse(st.draws)
        st.follow(1, drew = 7, handed = true)
        assertFalse("nothing until it has drawn a frame where it is now", st.draws)
        st.follow(1, drew = 8, handed = true)
        assertEquals(HolidayLayerRules.Steps.Phase.BACK, st.phase)
        assertTrue(st.draws)
        assertFalse("the others draw him until it has", st.shown)
        st.follow(1, drew = 9, handed = true)
        assertTrue(st.shown)
        assertEquals(1, st.moves)
        // He stands, and turns: no lead is asked for, and it stands still.
        st.follow(0, drew = 10, handed = false)
        assertEquals(HolidayLayerRules.Steps.Phase.STILL, st.phase)
        // He walks the other way, his lead behind him: a step, though all of him is inside.
        at(160, 260, -1)
        st.follow(-1, drew = 11, handed = false)
        assertEquals(HolidayLayerRules.Steps.Phase.HANDING, st.phase)
        st.follow(-1, drew = 12, handed = true)
        st.follow(-1, drew = 13, handed = true)
        assertEquals(Box(110, 0, 260, 50), place())
        assertEquals(-1, st.lead)
        // Gone: put up again where he is.
        st.gone()
        assertFalse(st.placed)
        at(400, 500, 0)
        st.follow(0, drew = 14, handed = false)
        assertEquals(Box(400, 0, 500, 50), place())
        assertEquals("putting it up is no move", 2, st.moves)
    }

    /**
     * Measured (2.5.2): over 10 s of a walk his window moves about once a second (at most 12 times), each time to his box
     * and the lead ahead, and stands still between; while he stands it doesn't move at all. Both densities.
     */
    @Test fun hisWindowStepsAboutOnceASecondAndNeverWhileHeStands() {
        for (density in listOf(1.5f, 3f)) {
            val geo = HolidayGeometry.of(Box(0, 0, 2560, 1600), statusBarH = 54, navInsetBottom = 84, density = density)
            val m = kotlin.math.ceil(4f * density).toInt()
            val lead = kotlin.math.ceil(32f * density).toInt()
            val v = visitOnG(density, geo)
            v.runUntil { it.pokeable }
            val f = Frames(v, geo)
            f.still()
            val from = f.moved.size
            repeat(300) {
                f.frame()
                assertEquals("he walks all along", Elf.Pose.WALK, v.elf.pose)
                assertTrue(f.s.own)
                if (f.moved.last()) {
                    val box = HolidayGeometry.thomas(v.elf.x, v.elf.y, density, 0, geo.top)
                    assertEquals("to his box and the lead ahead", box.right + m + lead, f.at.last()!!.right)
                    assertEquals(box.left - m, f.at.last()!!.left)
                }
            }
            val walked = f.moved.subList(from, f.moved.size).count { it }
            assertTrue("$walked moves in 10 s at $density", walked in 6..12)
            // Standing in his round: none.
            f.runUntil { v.elf.doing == Elf.Pose.STAND && v.elf.pose == Elf.Pose.STAND }
            f.still()
            val stood = f.moved.size
            var frames = 0
            while (v.elf.pose == Elf.Pose.STAND) {
                f.frame()
                frames++
            }
            assertTrue("he stood $frames frames", frames >= 15)
            assertEquals("no move while he stands", 0, f.moved.subList(stood, f.moved.size - 1).count { it })
        }
    }

    /**
     * A click's turn: no step while he stands facing the other way, one as he walks off that way, the lead then ahead of
     * him on the other side. A click's jump: one step to the jump's window, which holds all of it and stands still while
     * he is up, and one as he walks on.
     */
    @Test fun aTurnAndAJumpStepOnceEach() {
        val v = visitOnG()
        v.runUntil { it.elf.x > 600f }
        val f = Frames(v)
        f.still()
        val before = f.moves
        assertEquals(Poke.TURN, v.poke())
        while (v.elf.pose == Elf.Pose.STAND) f.frame()
        assertEquals("none while he turns", before, f.moves)
        f.run(0.3f)
        assertEquals("one as he walks the other way", before + 1, f.moves)
        assertEquals(-1, f.s.steps.lead)
        f.still()
        val box = HolidayGeometry.thomas(v.elf.x, v.elf.y, 1.5f, 0, g.top)
        assertTrue("the lead ahead of him", f.at.last()!!.left < box.left - 6 - 20)
        // The jump.
        f.run(0.2f)
        val walked = f.moves
        assertEquals(Poke.JUMP, v.poke())
        f.frame()
        assertEquals(HolidayLayerRules.Steps.Phase.HANDING, f.s.steps.phase)
        f.runUntil(1f) { f.s.steps.phase == HolidayLayerRules.Steps.Phase.STILL && v.elf.jumping }
        assertEquals("one step into the jump's window", walked + 1, f.moves)
        val jump = f.at.last()!!
        while (v.elf.jumping) {
            f.frame()
            assertEquals("it stands still while he is up", jump, f.at.last())
            assertTrue("and holds him", f.s.elfTop >= jump.top && f.s.elfBottom <= jump.bottom)
        }
        f.run(0.3f)
        assertEquals("and one as he walks on", walked + 2, f.moves)
    }

    /**
     * Never displaced, never lost: over half a minute of walks, turns, jumps and stands, at both densities, his window is
     * moved only after a frame in which it drew nothing of him, and draws nothing in the frame it is moved in; it stops
     * drawing him only after the others have drawn him for a frame, and the others leave him out only after it has drawn
     * him for a frame. In every frame one or the other draws him.
     */
    @Test fun aStepNeverShowsHimDisplacedNorLosesHim() {
        for (density in listOf(1.5f, 3f)) {
            val geo = HolidayGeometry.of(Box(0, 0, 2560, 1600), statusBarH = 54, navInsetBottom = 84, density = density)
            val v = visitOnG(density, geo)
            v.runUntil { it.elf.x > 600f * density / 1.5f }
            val f = Frames(v, geo)
            for (second in 0 until 30) {
                if (second % 4 == 1) v.poke()
                f.run(1f)
            }
            assertTrue("it stepped: ${f.moves}", f.moves >= 15)
            for (i in 1 until f.own.size) {
                if (f.at[i] == null) continue
                assertTrue("someone draws him in frame $i", f.own[i] || f.others[i])
                if (f.moved[i]) {
                    assertFalse("moved in frame $i after a frame with him in it", f.own[i - 1])
                    assertFalse("moved in frame $i drawing him", f.own[i])
                }
                if (f.own[i - 1] && !f.own[i]) assertTrue("handed over in frame $i", f.others[i - 1] && f.others[i])
                if (f.others[i - 1] && !f.others[i]) assertTrue("handed back in frame $i", f.own[i - 1] && f.own[i])
            }
        }
    }

    private fun Visit.run(seconds: Float) = repeat(kotlin.math.round(seconds / frame).toInt()) { step(frame) }

    /**
     * Android adds up the opacity of one app's untouchable windows over a point and drops a touch through them above 0.8:
     * no two untouchable windows that are up together overlap. Thomas's own takes its touches and passes none on, so it
     * may lie over any of them. Swept over scenes of every effect, with Thomas on the ground, up a side and nowhere.
     */
    @Test fun noTwoUntouchableWindowsOverlap() {
        val onGround = visitOnG().apply { runUntil { it.elf.x > 300f } }
        val nearRight = visitOnG().apply { runUntil { it.elf.x > 2400f } }
        val upSide = visitOnG().apply { runUntil { it.elf.pose == Elf.Pose.WAVE } }
        var overlapsSeen = 0
        for (bits in 0 until (1 shl 8)) for (who in listOf(null, onGround, nearRight, upSide)) for (shown in listOf(false, true)) {
            val s = scene {
                lights = bits and 1 != 0
                snowLeft = bits and 2 != 0
                snowRight = bits and 4 != 0
                snowGround = bits and 8 != 0
                drift = bits and 16 != 0
                confetti = bits and 32 != 0
                if (bits and 64 != 0) actor(2400, 600, 2500, 700)
                if (bits and 128 != 0) actor(1200, g.groundY - 90, 1260, g.groundY)
            }.thomasFrom(who)
            s.ownShown = shown
            val b = boxes(s)
            val untouchable = b.filterKeys { !it.touchable }.entries.toList()
            for (i in untouchable.indices) for (j in i + 1 until untouchable.size) {
                val (wa, ba) = untouchable[i]
                val (wb, bb) = untouchable[j]
                assertFalse("$wa $ba and $wb $bb (scene $bits)", ba.intersects(bb))
            }
            if (Win.THOMAS in b && b.any { (w, box) -> w != Win.THOMAS && box.intersects(b.getValue(Win.THOMAS)) }) overlapsSeen++
        }
        assertTrue("his own window does lie over the others", overlapsSeen > 0)
        // Only his own takes touches.
        assertEquals(listOf(Win.THOMAS), Win.entries.filter { it.touchable })
        assertEquals("BentoBar Thomas", Win.THOMAS.title)
    }

    /**
     * Off the ground (up a side, into the sleigh), Thomas leaves his own window for the ones he overlaps; a window just
     * added shows nothing yet, so his own stays, drawing him, until the one that has him now has drawn.
     */
    @Test fun hisOwnWindowLingersUntilTheNextHasDrawn() {
        val v = visitOnG()
        v.runUntil { it.elf.lift > 0f }
        val s = scene().thomasFrom(v)
        assertFalse(s.own)
        val now = up(s)
        assertEquals(setOf(Win.GROUND), now)
        assertTrue("the band has not drawn yet", HolidayLayerRules.lingers(s, g, now, drawn = emptySet()))
        assertFalse("it has", HolidayLayerRules.lingers(s, g, now, drawn = setOf(Win.GROUND)))
        // On the ground, or gone, nothing lingers.
        val on = visitOnG().apply { runUntil { it.elf.x > 600f } }
        val ground = scene().thomasFrom(on)
        assertFalse(HolidayLayerRules.lingers(ground, g, up(ground), drawn = emptySet()))
        val none = scene().thomasFrom(null)
        assertFalse(HolidayLayerRules.lingers(none, g, up(none), drawn = emptySet()))
    }

    /**
     * Handed back from his own window to the ones he is in (the review's M2), he lingers in his own until each of those has
     * drawn a frame since: one that drew before the hand-back drew him not yet, and would leave him out for a frame.
     */
    @Test fun hisOwnWindowWaitsForAFrameDrawnSinceTheHandBack() {
        val h = HolidayLayerRules.HandBack()
        val frames = IntArray(Win.entries.size)
        frames[Win.RIGHT.ordinal] = 40
        frames[Win.GROUND.ordinal] = 41
        h.back(frames)
        assertFalse("the band drew before he was handed to it", h.drawnSince(Win.GROUND, 41))
        assertTrue("and once since", h.drawnSince(Win.GROUND, 42))
        h.added(Win.LEFT)
        assertFalse("a window just put up has drawn nothing", h.drawnSince(Win.LEFT, 0))
        assertTrue(h.drawnSince(Win.LEFT, 1))
        // With lingers: off the ground into the band that has drawn since the morning, his own stays for that frame.
        val v = visitOnG()
        v.runUntil { it.elf.lift > 0f }
        val s = scene().thomasFrom(v)
        val now = up(s)
        fun since(f: IntArray) = Win.entries.filterTo(HashSet()) { h.drawnSince(it, f[it.ordinal]) }
        assertTrue(HolidayLayerRules.lingers(s, g, now, since(frames)))
        frames[Win.GROUND.ordinal]++
        assertFalse(HolidayLayerRules.lingers(s, g, now, since(frames)))
    }
}
