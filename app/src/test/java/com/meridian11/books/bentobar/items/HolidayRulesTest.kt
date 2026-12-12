package com.meridian11.books.bentobar.items

import com.meridian11.books.bentobar.items.HolidayRules.Day
import com.meridian11.books.bentobar.items.HolidayRules.LayerFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** The season by the device's own clock: what each date and time says in the bar, and when the effects may show. */
class HolidayRulesTest {
    private val words = HolidayRules.Words(
        days = { if (it == 1) "1 day" else "$it days" },
        eve = "Christmas Eve",
        christmas = "Merry Christmas",
        daysTo = { d, y -> "$d days to $y" },
        hoursTo = { h, y -> "$h h to $y" },
        minutesTo = { m, y -> "$m min to $y" },
        happy = { "Happy $it" },
    )

    private fun at(t: String) = LocalDateTime.parse(t)

    private fun says(t: String, day: Day, text: String?) {
        assertEquals("$t: the day", day, HolidayRules.day(at(t)))
        assertEquals("$t: the bar", text, HolidayRules.barText(at(t), words))
    }

    @Test fun dayOfEachDate() {
        says("2026-12-12T10:00", Day.COUNTDOWN, "13 days")
        assertEquals(13, HolidayRules.daysToChristmas(at("2026-12-12T10:00")))
        says("2026-12-23T23:59", Day.COUNTDOWN, "2 days")
        assertEquals(2, HolidayRules.daysToChristmas(at("2026-12-23T23:59")))
        says("2026-12-24T00:00", Day.EVE, "Christmas Eve")
        says("2026-12-24T23:59:59", Day.EVE, "Christmas Eve")
        says("2026-12-25T00:00", Day.CHRISTMAS, "Merry Christmas")
        says("2026-12-25T18:30", Day.CHRISTMAS, "Merry Christmas")
        // Days to 1 January counted by the date, not by 24 hours.
        says("2026-12-26T00:00", Day.TO_NEW_YEAR, "6 days to 2027")
        says("2026-12-26T23:00", Day.TO_NEW_YEAR, "6 days to 2027")
        says("2026-12-30T23:59", Day.TO_NEW_YEAR, "2 days to 2027")
        says("2026-12-31T18:00", Day.NEW_YEARS_EVE, "6 h to 2027")
        // In the last hour the minutes, rounded up.
        says("2026-12-31T23:18", Day.NEW_YEARS_EVE, "42 min to 2027")
        says("2026-12-31T23:18:30", Day.NEW_YEARS_EVE, "42 min to 2027")
        says("2027-01-01T00:00", Day.NEW_YEAR, "Happy 2027")
        says("2027-01-01T23:59:59", Day.NEW_YEAR, "Happy 2027")
        says("2027-01-02T00:00", Day.QUIET, null)
        says("2027-01-06T23:59:59", Day.QUIET, null)
        says("2027-01-07T00:00", Day.OFF_SEASON, null)
        says("2026-11-30T23:59", Day.OFF_SEASON, null)
        says("2027-07-04T12:00", Day.OFF_SEASON, null)
        says("2026-12-01T00:00", Day.COUNTDOWN, "24 days")
        assertEquals(24, HolidayRules.daysToChristmas(at("2026-12-01T00:00")))
    }

    @Test fun newYearsEveCountsWholeHoursUpAndTheLastHourInMinutes() {
        says("2026-12-31T00:00", Day.NEW_YEARS_EVE, "24 h to 2027")
        says("2026-12-31T18:00:01", Day.NEW_YEARS_EVE, "6 h to 2027")
        says("2026-12-31T22:00", Day.NEW_YEARS_EVE, "2 h to 2027")
        says("2026-12-31T22:59:59", Day.NEW_YEARS_EVE, "2 h to 2027")
        says("2026-12-31T23:00", Day.NEW_YEARS_EVE, "60 min to 2027")
        says("2026-12-31T23:59", Day.NEW_YEARS_EVE, "1 min to 2027")
        // Never "0 min": the last half second is still a minute to go.
        says("2026-12-31T23:59:59.500", Day.NEW_YEARS_EVE, "1 min to 2027")
    }

    @Test fun theSeasonIsTheFirstOfDecemberToTheSixthOfJanuary() {
        assertFalse(HolidayRules.inSeason(at("2026-11-30T23:59:59.999")))
        assertTrue(HolidayRules.inSeason(at("2026-12-01T00:00")))
        assertTrue(HolidayRules.inSeason(at("2027-01-06T23:59:59")))
        assertFalse(HolidayRules.inSeason(at("2027-01-07T00:00")))
        assertFalse(HolidayRules.inSeason(at("2027-06-15T12:00")))
    }

    @Test fun theComingYearIsTheNextOneOrTheOneThatJustStarted() {
        assertEquals(2027, HolidayRules.coming(at("2026-12-01T00:00")))
        assertEquals(2027, HolidayRules.coming(at("2026-12-31T23:59:59")))
        assertEquals(2027, HolidayRules.coming(at("2027-01-01T00:00")))
        assertEquals(2027, HolidayRules.coming(at("2027-01-01T23:59")))
    }

    @Test fun theDayIsTheDevicesLocalDayWhereverItIs() {
        // The same instant: midnight has come in Tokyo, not yet in Los Angeles (a time-zone change while travelling).
        val instant = ZonedDateTime.parse("2027-01-01T00:30+09:00[Asia/Tokyo]").toInstant().toEpochMilli()
        val tokyo = HolidayRules.local(instant, ZoneId.of("Asia/Tokyo"))
        val la = HolidayRules.local(instant, ZoneId.of("America/Los_Angeles"))
        assertEquals(Day.NEW_YEAR, HolidayRules.day(tokyo))
        assertEquals("Happy 2027", HolidayRules.barText(tokyo, words))
        assertEquals(Day.NEW_YEARS_EVE, HolidayRules.day(la))
        // 07:30 there: 16½ hours to go, said as 17.
        assertEquals("17 h to 2027", HolidayRules.barText(la, words))
    }

    private val shows = LayerFacts(stripOnView = true, appUnderBar = false, keyboardUp = false, panelOver = false, presenting = false,
        motionOff = false, inSeason = true)

    @Test fun layerShowsNeedsEveryFact() {
        assertTrue(HolidayRules.layerShows(shows))
        val flipped = listOf(
            "the strip off view" to shows.copy(stripOnView = false),
            "an app under the bar" to shows.copy(appUnderBar = true),
            "the keyboard up" to shows.copy(keyboardUp = true),
            "a panel over a snow window" to shows.copy(panelOver = true),
            "presenting" to shows.copy(presenting = true),
            "no animations" to shows.copy(motionOff = true),
            "out of season" to shows.copy(inSeason = false),
        )
        for ((why, facts) in flipped) assertFalse(why, HolidayRules.layerShows(facts))
    }

    @Test fun lightsHideForAnAppAgainstTheBar() {
        assertTrue(HolidayRules.lightsShow(shows, appAgainstBar = false))
        assertFalse(HolidayRules.lightsShow(shows, appAgainstBar = true))
        // And never where the layer doesn't show at all.
        assertFalse(HolidayRules.lightsShow(shows.copy(keyboardUp = true), appAgainstBar = false))
    }

    @Test fun theMinutesLeftAreRoundedUp() {
        val min = 60_000L
        assertEquals(15, HolidayRules.minutesLeft(15 * min, 0))
        assertEquals(14, HolidayRules.minutesLeft(15 * min, min))
        assertEquals(14, HolidayRules.minutesLeft(15 * min, min + 1))
        assertEquals(1, HolidayRules.minutesLeft(15 * min, 15 * min - 1))
        assertNull("its time is up", HolidayRules.minutesLeft(15 * min, 15 * min))
        assertNull("no end", HolidayRules.minutesLeft(null, 0))
    }

    @Test fun nothingIsSaidOutOfSeason() {
        assertNull(HolidayRules.barText(at("2027-02-14T12:00"), words))
    }
}
