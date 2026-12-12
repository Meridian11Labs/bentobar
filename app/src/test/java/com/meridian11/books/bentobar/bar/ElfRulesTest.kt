package com.meridian11.books.bentobar.bar

import com.meridian11.books.bentobar.bar.Elf.Pose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

/**
 * Thomas's round (docs/design/2.4/holiday.md, "The pure rules"): in from the left, up the right side, a wave, down,
 * across, up the left side, a nap a fifth of the way in, and round again; off the nearer side when his visit ends; down
 * or up to a ground that moves. Lengths and speeds are the board's, drawn for 1.5 px per dp, times density / 1.5.
 */
class ElfRulesTest {
    private val width = 2560f
    private val climbH = 1500f
    private val ground = climbH - 84f
    private val frame = 1f / 30f

    private fun elf(density: Float = 1.5f) = Elf(width, climbH, density).apply { ground(ground) }

    private fun Elf.run(seconds: Float, each: (Elf) -> Unit = {}) =
        repeat((seconds / frame).roundToInt()) { step(frame); each(this) }

    /** Steps until [until] holds, at most [most] seconds; the seconds it took. */
    private fun Elf.runUntil(most: Float = 900f, until: (Elf) -> Boolean): Float {
        var t = 0f
        while (!until(this)) {
            assertTrue("not within $most s", t < most)
            step(frame)
            t += frame
        }
        return t
    }

    @Test fun walksInThenClimbsTheRightSide() {
        for (density in listOf(1.5f, 2f)) {
            val k = density / 1.5f
            val e = elf(density)
            assertEquals(Pose.WALK, e.pose)
            assertEquals(1, e.facing)
            assertTrue(e.x < 0f) // in from the left, off screen
            assertEquals(ground, e.y, 0f)
            val walk = (width - 13f * k - e.x) / (46f * k)
            e.run(walk - 0.2f)
            assertEquals(Pose.WALK, e.pose)
            assertEquals(0f, e.lift)
            e.run(0.3f)
            assertEquals(Pose.CLIMB, e.pose)
            assertEquals(width - 13f * k, e.x, 0.01f)
            assertEquals(1, e.facing)
            assertTrue(e.lift > 0f)
            // Up at 28 px a second (times k).
            val lift = e.lift
            e.run(1f)
            assertEquals(28f * k, e.lift - lift, 0.01f)
        }
    }

    @Test fun climbsTheRightSideToFortyTwoPercentThenWavesAndSlides() {
        val e = elf()
        e.runUntil { it.pose == Pose.WAVE }
        // Feet at 42% of the side's height, counted from its top, as on the board.
        assertEquals(0.42f * climbH, e.y, 0.01f)
        assertEquals(1, e.facing) // to the wall
        val waved = e.runUntil { it.pose != Pose.WAVE }
        assertEquals(2.4f, waved, 0.05f)
        assertEquals(Pose.SLIDE, e.pose)
        val slid = e.runUntil { it.pose != Pose.SLIDE }
        assertEquals((ground - 0.42f * climbH) / 150f, slid, 0.05f)
        assertEquals(ground, e.y, 0f)
    }

    @Test fun theLeftSideTakesHimToThirtyPercent() {
        val e = elf()
        e.runUntil { it.pose == Pose.CLIMB && it.x < width / 2 }
        assertEquals(13f, e.x, 0.01f)
        assertEquals(-1, e.facing)
        e.runUntil { it.pose == Pose.WAVE }
        assertEquals(0.30f * climbH, e.y, 0.01f)
        assertEquals(-1, e.facing)
    }

    @Test fun napSpotIsAFifthIn() {
        val e = elf()
        e.runUntil { it.pose == Pose.SIT }
        assertEquals(0.2f * width, e.x, 0.01f)
        assertEquals(ground, e.y, 0f)
        assertFalse(e.napping)
        e.runUntil(5f) { it.pose == Pose.NAP }
        assertTrue(e.napping)
        val napped = e.runUntil { it.pose != Pose.NAP }
        assertEquals(6f, napped, 0.05f)
        assertEquals(0.2f * width, e.x, 0.01f)
        // Then up, and round again.
        assertEquals(Pose.STAND, e.pose)
        e.runUntil(5f) { it.pose == Pose.WALK }
        assertEquals(1, e.facing)
    }

    @Test fun goHomeWalksOffTheNearerSide() {
        val k = 1f
        // Near the left edge: off to the left.
        val left = elf()
        left.run(3f)
        assertTrue(left.x < width / 2)
        left.goHome()
        val tookLeft = left.runUntil(60f) { it.gone }
        assertTrue(tookLeft <= (width / 2 + 30f * k) / (60f * k))
        assertTrue(left.x < 0f)

        // Up the right side: down first, then off to the right.
        val right = elf()
        right.runUntil { it.pose == Pose.CLIMB }
        right.run(3f)
        assertTrue(right.lift > 0f)
        right.goHome()
        right.step(frame)
        assertEquals(Pose.SLIDE, right.pose)
        val tookRight = right.runUntil(60f) { it.gone }
        assertTrue(tookRight <= right.climbH / (150f * k) + (width / 2 + 30f * k) / (60f * k))
        assertTrue(right.x > width)

        // Gone is gone: steps move him no more.
        val x = right.x
        right.run(1f)
        assertTrue(right.gone)
        assertEquals(x, right.x)
        assertFalse(right.napping)
    }

    @Test fun goHomeFromANapWakesHimAndWalksOff() {
        val e = elf()
        e.runUntil { it.pose == Pose.NAP }
        e.goHome()
        e.step(frame)
        assertEquals(Pose.WALK, e.pose)
        assertEquals(-1, e.facing) // the nap spot is a fifth in: the left is nearer
        e.runUntil(60f) { it.gone }
        assertTrue(e.x < 0f)
    }

    @Test fun groundMovesHeDropsToIt() {
        val e = elf()
        e.run(2f)
        assertEquals(0f, e.lift)
        assertEquals(ground, e.y, 0f)
        // The taskbar hid: down to the screen's bottom at 260 px a second, sliding meanwhile.
        e.ground(ground + 100f)
        e.step(frame)
        assertEquals(Pose.SLIDE, e.pose)
        assertTrue(e.y > ground && e.y < ground + 100f)
        val down = e.runUntil(5f) { it.y == ground + 100f }
        assertTrue(down <= 100f / 260f + 0.05f)
        e.step(frame)
        assertEquals(Pose.WALK, e.pose)
        // It came back: up again at 180.
        e.ground(ground)
        e.step(frame)
        assertEquals(Pose.SLIDE, e.pose)
        val up = e.runUntil(5f) { it.y == ground }
        assertTrue(up <= 100f / 180f + 0.05f)
        assertTrue(up > 100f / 260f)
    }

    @Test fun onTheWallHeHoldsOnThenSlidesToTheNewGround() {
        val e = elf()
        e.runUntil { it.pose == Pose.WAVE }
        val y = e.y
        e.ground(ground + 100f)
        e.run(1f)
        assertEquals(Pose.WAVE, e.pose)
        assertEquals(y, e.y, 0.01f)
        e.runUntil { it.pose == Pose.WALK }
        assertEquals(ground + 100f, e.y, 0f)
        assertEquals(0f, e.lift)
    }

    @Test fun neverAboveTheClimbHeight() {
        // A tall screen at two densities, and one so short that the left climb's 30% would put his hat above the top.
        for ((density, h) in listOf(1.5f to climbH, 2f to climbH, 1.5f to 120f)) {
            val k = density / 1.5f
            val e = Elf(width, h, density).apply { ground(h - 20f) }
            // The left side's 30% is the highest his feet go, and his hat (47 px at k = 1) stays below the sides' top.
            val highest = maxOf(0.3f * h, 47f * k)
            var top = Float.MAX_VALUE
            e.run(900f) {
                assertTrue("y=${it.y}", it.y >= highest - 0.01f)
                assertTrue("y=${it.y}", it.y - 47f * k >= -0.01f)
                assertTrue(it.lift >= 0f)
                top = minOf(top, it.y)
            }
            assertEquals(highest, top, 0.01f)
        }
    }

    @Test fun aLongGapDoesNotSkipHisRound() {
        val e = elf()
        e.run(1f)
        val x = e.x
        e.step(120f)
        assertTrue(e.x - x <= 46f * 0.5f + 0.01f)
    }

    /** Debug builds stage him asleep: at the nap spot now, the whole nap ahead, then up and round again. */
    @Test fun napNowNapsAtTheNapSpot() {
        val e = elf()
        e.run(3f)
        e.napNow()
        assertTrue(e.napping)
        assertEquals(0.2f * width, e.x, 0.01f)
        assertEquals(ground, e.y, 0f)
        // Six seconds, to a frame or two: the pose changes on the frame after the nap's time is up.
        val napped = e.runUntil { it.pose != Pose.NAP }
        assertEquals(6f, napped, 0.1f)
        assertEquals(Pose.STAND, e.pose)
        // Sent home, he is not put back to sleep.
        e.goHome()
        e.napNow()
        assertFalse(e.napping)
    }
}
