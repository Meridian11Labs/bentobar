package com.meridian11.books.bentobar.items

import com.meridian11.books.bentobar.bar.StripContent
import com.meridian11.books.bentobar.data.Display
import com.meridian11.books.bentobar.data.HolidayChoices
import com.meridian11.books.bentobar.data.HolidayChoices.Amount
import com.meridian11.books.bentobar.data.HolidayChoices.ElfFor
import com.meridian11.books.bentobar.data.HolidayChoices.SnowFor
import com.meridian11.books.bentobar.data.HolidayChoices.State
import com.meridian11.books.bentobar.data.ItemConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Holiday cheer as a type: what removing it ends, that it draws nothing and isn't offered out of season, and what runs
 * (the snow's and Thomas's time) as the choices change. The choices are real, in a folder of the test's own; the clocks
 * are the test's.
 */
class HolidayItemTest {
    private val dir = File(System.getProperty("java.io.tmpdir"), "bentobar-holiday-item-${System.nanoTime()}")
    private val min = 60_000L
    private var elapsed = 5_000_000L
    private val wallBefore = HolidayItem.clock
    private val elapsedBefore = HolidayRun.clock

    private fun wall(t: String) = LocalDateTime.parse(t).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun choices() = HolidayChoices.state.value

    @Before fun fresh() {
        dir.mkdirs()
        HolidayChoices.init(dir)
        HolidayRun.clock = { elapsed }
        HolidayChoices.onChange = { before, after -> HolidayRun.follow(before, after) }
        HolidayItem.clock = { wall("2026-12-12T10:00") }
    }

    @After fun gone() {
        HolidayItem.debug(listOf("off"))
        HolidayChoices.onChange = { _, _ -> }
        HolidayRun.clock = elapsedBefore
        HolidayItem.clock = wallBefore
        dir.deleteRecursively()
        HolidayChoices.init(File(dir, "empty"))
        HolidayRun.follow(State(), State(), now = 0L)
    }

    @Test fun removalEndsEffects() {
        HolidayChoices.update { it.copy(barSnow = true, sides = true, elf = true, lights = true, amount = Amount.HEAVY, settle = false, confetti = false) }
        assertNotNull(HolidayRun.sidesUntil.value)
        assertNotNull(HolidayRun.elfUntil.value)
        HolidayItem.settle(Settle.LEFT_LAYOUT)
        val s = choices()
        assertFalse(s.barSnow)
        assertFalse(s.sides)
        assertFalse(s.elf)
        assertFalse(s.lights)
        // The rest are kept: Undo brings the item back, and the next one starts as this one was set.
        assertEquals(Amount.HEAVY, s.amount)
        assertFalse(s.settle)
        assertFalse(s.confetti)
        assertNull(HolidayRun.sidesUntil.value)
        assertNull(HolidayRun.elfUntil.value)
        HolidayChoices.init(dir)
        assertEquals("written, so a restart doesn't bring them back", s, choices())
    }

    @Test fun theBarHidingAndTheServiceEndingEndNothing() {
        HolidayChoices.update { it.copy(sides = true, elf = true) }
        val before = choices()
        HolidayItem.onIdle()
        HolidayItem.settle(Settle.SERVICE_ENDING)
        HolidayItem.settle(Settle.SERVICE_STARTED)
        assertEquals(before, choices())
    }

    @Test fun drawsNothingOffSeason() {
        HolidayItem.clock = { wall("2027-03-01T12:00") }
        val state = HolidayItem.state(ItemConfig("h", HolidayItem.type))
        assertNull(state.icon)
        assertNull(state.text)
        for (display in Display.entries) assertFalse(display.name, StripContent.draws(HolidayItem.type, display, state))
    }

    @Test fun offeredOnlyInSeason() {
        assertTrue(HolidayItem.offered(wall("2026-12-12T10:00")))
        assertTrue(HolidayItem.offered(wall("2026-12-01T00:00")))
        assertTrue(HolidayItem.offered(wall("2027-01-06T23:59")))
        assertFalse(HolidayItem.offered(wall("2027-01-07T00:00")))
        assertFalse(HolidayItem.offered(wall("2027-03-01T12:00")))
        assertFalse(HolidayItem.offered(wall("2026-11-30T23:59")))
    }

    @Test fun oneOfItPerBarInTools() {
        assertTrue(HolidayItem.single)
        assertEquals(ItemGroup.TOOLS, HolidayItem.group)
        assertEquals(listOf(Access.OVERLAY), HolidayItem.needs)
        assertTrue("every other type takes several", Items.all.filter { it.single } == listOf(HolidayItem))
    }

    @Test fun snowDownTheSidesStartsItsTimeWhenSwitchedOnAndEndsItWhenSwitchedOff() {
        HolidayChoices.update { it.copy(sides = true) }
        assertEquals(elapsed + 15 * min, HolidayRun.sidesUntil.value)
        // Another length while it snows starts it again from now.
        elapsed += 4 * min
        HolidayChoices.update { it.copy(snowFor = SnowFor.HOUR) }
        assertEquals(elapsed + 60 * min, HolidayRun.sidesUntil.value)
        // A change of something else leaves the time alone.
        elapsed += 1 * min
        HolidayChoices.update { it.copy(amount = Amount.LIGHT) }
        assertEquals(elapsed - min + 60 * min, HolidayRun.sidesUntil.value)
        HolidayChoices.update { it.copy(snowFor = SnowFor.ALWAYS) }
        assertNull("until it is stopped: no end", HolidayRun.sidesUntil.value)
        HolidayChoices.update { it.copy(snowFor = SnowFor.QUARTER) }
        assertEquals(elapsed + 15 * min, HolidayRun.sidesUntil.value)
        HolidayChoices.update { it.copy(sides = false) }
        assertNull(HolidayRun.sidesUntil.value)
        // The length chosen while it doesn't snow is used the next time.
        HolidayChoices.update { it.copy(snowFor = SnowFor.HOUR) }
        assertNull(HolidayRun.sidesUntil.value)
        HolidayChoices.update { it.copy(sides = true) }
        assertEquals(elapsed + 60 * min, HolidayRun.sidesUntil.value)
    }

    @Test fun thomasVisitsForTenMinutesOrUntilHeIsSentHome() {
        HolidayChoices.update { it.copy(elf = true) }
        assertEquals(elapsed + 10 * min, HolidayRun.elfUntil.value)
        HolidayChoices.update { it.copy(elfFor = ElfFor.ALWAYS) }
        assertNull(HolidayRun.elfUntil.value)
        HolidayChoices.update { it.copy(elf = false, elfFor = ElfFor.TEN) }
        assertNull(HolidayRun.elfUntil.value)
    }

    @Test fun theLayerEndsWhatRanOutAndItIsWritten() {
        HolidayChoices.update { it.copy(sides = true, elf = true) }
        HolidayRun.sidesExpired()
        assertFalse(choices().sides)
        assertNull(HolidayRun.sidesUntil.value)
        assertTrue(choices().elf)
        HolidayRun.elfLeft()
        assertFalse(choices().elf)
        assertNull(HolidayRun.elfUntil.value)
        HolidayChoices.init(dir)
        assertEquals(State(), choices())
    }

    @Test fun aRestartEndsAnEffectWithATimeAndKeepsOneWithNone() {
        HolidayChoices.update { it.copy(sides = true, elf = true, lights = true) }
        HolidayRun.resume()
        assertFalse("its time ended with the process that ran it", choices().sides)
        assertFalse(choices().elf)
        assertTrue("lights have no time", choices().lights)
        HolidayChoices.update { it.copy(sides = true, snowFor = SnowFor.ALWAYS, elf = true, elfFor = ElfFor.ALWAYS) }
        HolidayRun.resume()
        assertTrue(choices().sides)
        assertTrue(choices().elf)
    }

    @Test fun sweepIsSaidToWhoeverListens() {
        HolidayRun.sweepDrift()
        // No one listening: nothing waits for a layer that comes later.
        assertTrue(HolidayRun.sweep.replayCache.isEmpty())
    }

    @Test fun theHookStagesALookAndOffPutsTheChoicesBack() {
        HolidayChoices.update { it.copy(amount = Amount.LIGHT) }
        val mine = choices()
        assertNull("a state it doesn't know", HolidayItem.debug(listOf("stage", "blizzard")))
        assertEquals("and nothing staged", mine, choices())
        assertNotNull(HolidayItem.debug(listOf("stage", "sides")))
        assertTrue(choices().sides)
        assertNotNull(HolidayItem.debug(listOf("stage", "nap")))
        assertTrue(choices().elf)
        assertEquals("nap", HolidayRun.staged.value)
        assertNotNull(HolidayItem.debug(listOf("stage", "midnight")))
        assertEquals("midnight", HolidayRun.staged.value)
        assertNotNull(HolidayItem.debug(listOf("stage", "lights")))
        assertTrue(choices().lights)
        assertNotNull(HolidayItem.debug(listOf("off")))
        assertEquals(mine, choices())
        assertNull(HolidayRun.staged.value)
        assertNotNull(HolidayItem.debug(listOf("stage", "drift")))
        assertEquals("drift", HolidayRun.staged.value)
        assertNotNull(HolidayItem.debug(listOf("stage", "off")))
        assertEquals(mine, choices())
        assertNull(HolidayRun.staged.value)
        // Bare: what it knows, and never more than the choices and what runs.
        assertTrue(HolidayItem.debug(emptyList())!!.startsWith("holiday:"))
    }

    /** The Ticker asks the item again by its own clock: every second around New Year's midnight, else once a minute. */
    @Test fun itsWordsAreAskedForAgainByItsClock() {
        HolidayItem.clock = { wall("2026-12-31T23:59:59.900") }
        assertEquals(1_000L, HolidayItem.refreshMs)
        HolidayItem.clock = { wall("2027-01-01T00:00:00.005") }
        assertEquals(1_000L, HolidayItem.refreshMs)
        HolidayItem.clock = { wall("2026-12-12T10:00:30.005") }
        assertEquals(HolidayRules.refreshMs(LocalDateTime.parse("2026-12-12T10:00:30.005")), HolidayItem.refreshMs)
        assertTrue("not before the next minute", HolidayItem.refreshMs > 30_000L)
    }

    /** Out of the season the item draws nothing and asks for no access: its sample doesn't ask Android either. */
    @Test fun offSeasonTheSampleAsksAndroidNothing() {
        var asked = 0
        val before = HolidayItem.granted
        HolidayItem.granted = { asked++; false }
        try {
            HolidayItem.clock = { wall("2027-03-01T12:00") }
            HolidayItem.onLive()
            HolidayItem.sample(0L)
            HolidayItem.sample(10_000L)
            assertEquals(0, asked)
            HolidayItem.clock = { wall("2026-12-12T10:00") }
            HolidayItem.sample(20_000L)
            assertEquals("in the season, every 5 s", 1, asked)
        } finally {
            HolidayItem.granted = before
        }
    }

    @Test fun eachStageTheMenuTestComposesIsKnown() {
        assertEquals(listOf("stage sides", "stage elf", "stage noaccess", "stage lights"), HolidayItem.stages)
        for (stage in HolidayItem.stages) assertNotNull(stage, HolidayItem.debug(stage.split(" ")))
    }
}
