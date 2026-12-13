package com.meridian11.books.bentobar.game

import com.meridian11.books.bentobar.game.JobBarRules.Form
import com.meridian11.books.bentobar.game.JobBarRules.Needs
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What the game's job bar shows in its room (docs/design/2.5/game.md, "Job bar"): the job buttons with their names and
 * keycaps, then with their names, then with their counts alone, each beside the end button's words; at last the counts
 * beside the end button's symbol. Chosen from what each part needs at the text size in use, never from the window's
 * width, so nothing is cut at any width or size. The needs here are about the standard text size's: a name or "None
 * here" 60 dp, a keycap 27 more, "None here" small 57, the longer end words 195.
 */
class JobBarRulesTest {
    private val needs = Needs(names = 132f, keycap = 27f, counts = 69f, words = 253f)

    /** The room a window of [width] dp leaves the bar: its padding off. */
    private fun form(width: Float, n: Needs = needs) = JobBarRules.form(width - 2 * JobBarRules.PAD, n)

    /** The window width from which five job buttons of [button] dp fit beside the end button's words. */
    private fun from(button: Float) = 2 * JobBarRules.PAD + JobBarRules.GAP + needs.words + 4 * JobBarRules.GAP + 5 * button

    @Test fun eachFormFromWhereItFits() {
        // A job button's share: what the end button and the gaps leave, by five, and at most the design's 186 dp.
        assertEquals(186f, JobBarRules.share(2000f, 253f), 0f)
        assertEquals((1000f - 10f - 253f - 40f) / 5f, JobBarRules.share(1000f, 253f), 1e-4f)
        // Names and keycaps from where five buttons of 159 dp fit beside the words; names from 132; counts from 69.
        assertEquals(Form(JobForm.KEYCAPS, words = true), form(from(159f)))
        assertEquals(Form(JobForm.NAMES, words = true), form(from(159f) - 1f))
        assertEquals(Form(JobForm.NAMES, words = true), form(from(132f)))
        assertEquals(Form(JobForm.COUNTS, words = true), form(from(132f) - 1f))
        assertEquals(Form(JobForm.COUNTS, words = true), form(from(69f)))
        // Below that the end button's words go too, the last thing that does: its symbol, its words in what it says.
        assertEquals(Form(JobForm.COUNTS, words = false), form(from(69f) - 1f))
        assertEquals(Form(JobForm.COUNTS, words = false), form(640f))
        assertEquals(Form(JobForm.COUNTS, words = false), form(300f))
    }

    /** A button never grows past the design's 186 dp: a form that needs more never shows, however wide the window. */
    @Test fun neverWiderThanTheDesign() {
        val big = Needs(names = 170f, keycap = 27f, counts = 120f, words = 450f)
        assertEquals(Form(JobForm.NAMES, words = true), form(4000f, big))
        val bigger = Needs(names = 192f, keycap = 27f, counts = 126f, words = 448f)
        assertEquals(Form(JobForm.COUNTS, words = true), form(4000f, bigger))
        assertEquals(Form(JobForm.COUNTS, words = true), form(1180f, bigger))
        assertEquals(Form(JobForm.COUNTS, words = false), form(1150f, bigger))
    }

    /** What each form needs, from the widest text it shows; the parts around the text are the design's. */
    @Test fun needsFromTheWidestTexts() {
        val n = JobBarRules.needs(name = 60f, key = 7f, small = 57f, end = 195f)
        // A named button: 10 in, the 40 dp disc, 10, the text, 12 out (and 1 for rounding); its keycap 10 and 5 a side.
        assertEquals(10f + 40f + 10f + 60f + 12f + 1f, n.names, 1e-4f)
        assertEquals(10f + 5f + 7f + 5f, n.keycap, 1e-4f)
        // Counted: 6 a side around the disc or the count, whichever is wider.
        assertEquals(6f + 57f + 6f + 1f, n.counts, 1e-4f)
        assertEquals(6f + 40f + 6f + 1f, JobBarRules.needs(name = 60f, key = 7f, small = 20f, end = 195f).counts, 1e-4f)
        // The end button: 16 a side, its 18 dp symbol and 8 before the words.
        assertEquals(16f + 18f + 8f + 195f + 16f + 1f, n.words, 1e-4f)
    }
}
