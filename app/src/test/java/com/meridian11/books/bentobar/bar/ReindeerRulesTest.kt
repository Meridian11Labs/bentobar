package com.meridian11.books.bentobar.bar

import com.meridian11.books.bentobar.bar.Reindeer.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max

/**
 * The reindeer that drops by (docs/design/2.5/acts.md, "1 · Reindeer drops by"): in from outside the far edge, held
 * back behind Thomas while he is within its reach, a wait of 4.4 s at the foot of his side, and off the way it came.
 * The board's px times density / 1.5.
 */
class ReindeerRulesTest {
    private val frame = 1f / 30f
    private val ground = 476f

    @Test fun waitsFourPointFourSeconds() {
        for (density in listOf(1.5f, 2f)) {
            val k = density / 1.5f
            val w = 1280f
            // Heading left, toward Thomas up the left side and out of its reach.
            val d = Reindeer(w, density, -1, ground)
            assertEquals(w + 50f * k, d.x, 0f)
            assertEquals(ground, d.y, 0f)
            assertEquals(Mode.COME, d.mode)
            var scrapes = 0
            var t = 0f
            while (d.mode == Mode.COME) {
                d.advance(frame, 13f * k, false, ground)
                assertTrue(d.trotting || d.mode == Mode.WAIT)
                t += frame
                assertTrue(t < 20f)
            }
            // Its nose 6 px from the side's edge: its middle 24 + 6 in.
            assertEquals(30f * k, d.x, 0f)
            assertEquals(-1, d.facing)

            // Look up 0.6 s, paw 0.55 s twice, a puff of breath 1.1 s, stare 0.9 s, shake its head 0.7 s.
            var waited = 0f
            var pawed = 0f
            var breathed = 0f
            var shook = 0f
            while (d.mode == Mode.WAIT) {
                if (d.advance(frame, 13f * k, false, ground)) scrapes++
                waited += frame
                if (d.mode != Mode.WAIT) break
                assertTrue(!d.trotting)
                if (waited < 0.6f - frame) assertTrue(d.look < 1f)
                if (d.paw >= 0f) pawed += frame
                if (d.breath >= 0f) breathed += frame
                if (d.shake >= 0f) shook += frame
                assertTrue(waited < 10f)
            }
            assertEquals(4.4f, waited, 1.5f * frame)
            assertEquals(1.1f, pawed, 2f * frame)
            assertEquals(1.1f, breathed, 2f * frame)
            assertEquals(0.7f, shook, 2f * frame)
            // A front hoof scrapes once in each paw.
            assertEquals(2, scrapes)

            // Off the way it came, at the same pace, gone 50 px past that edge.
            assertEquals(Mode.LEAVE, d.mode)
            assertEquals(1, d.facing)
            val x = d.x
            d.advance(frame, 13f * k, false, ground)
            assertEquals(d.pace * frame, d.x - x, 0.01f)
            while (!d.gone) {
                d.advance(frame, 13f * k, false, ground)
                assertTrue(d.x <= w + 50f * k + d.pace * frame)
            }
            assertTrue(d.x > w + 50f * k)
        }
    }

    @Test fun speedGrowsWithWidth() {
        for ((w, density) in listOf(640f to 1.5f, 1280f to 1.5f, 2560f to 1.5f, 1280f to 2f, 2560f to 2.5f)) {
            val k = density / 1.5f
            // A canter of 140 board px a second, or across the screen in 6 s, whichever is quicker.
            val pace = max(140f * k, w / 6f)
            val d = Reindeer(w, density, 1, ground)
            assertEquals(pace, d.pace, 0.01f)
            val x = d.x
            val stride = d.stride
            d.advance(frame, 0f, false, ground)
            assertEquals(pace * frame, d.x - x, 0.01f)
            // Its legs go by the ground it covers: 0.085 rad a board px.
            assertEquals(pace / k * 0.085f * frame, d.stride - stride, 1e-4f)
        }
        // Across a wide screen in 6 s: from 50 px outside one edge to its stop 30 px inside the other in about that.
        val wide = Reindeer(2560f, 1.5f, -1, ground)
        var t = 0f
        while (wide.mode == Mode.COME) {
            wide.advance(frame, -1000f, false, ground)
            t += frame
        }
        assertEquals(6f * (2560f + 20f) / 2560f, t, 1.5f * frame)
    }

    @Test fun keepsBehindThomasWhileHeIsInReach() {
        val k = 1f
        val d = Reindeer(1280f, 1.5f, -1, ground)
        // He runs for the left side at 92 px a second, ahead of it: it keeps 90 px behind him plus its 24 px nose.
        var thomas = 200f
        repeat(300) {
            thomas = max(13f, thomas - 92f * frame)
            d.advance(frame, thomas, true, ground)
            assertTrue(d.x >= thomas + 114f * k - 0.01f)
        }
        // Up out of reach, it goes on to the foot of his side.
        while (d.mode == Mode.COME) d.advance(frame, thomas, false, ground)
        assertEquals(30f, d.x, 0f)
    }

    @Test fun turnsBackToItsNearerEdge() {
        val d = Reindeer(1280f, 1.5f, -1, ground)
        repeat(30) { d.advance(frame, 13f, false, ground) }
        assertTrue(d.x > 640f)
        d.turnBack()
        assertEquals(Mode.LEAVE, d.mode)
        assertEquals(1, d.facing)
        assertEquals(-1f, d.paw)
        // Turned back once, it stays turned.
        d.turnBack()
        assertEquals(1, d.facing)
    }
}
