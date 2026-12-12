package com.meridian11.books.bentobar.bar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where the holiday effects' windows go (docs/design/2.4/holiday.md, "Windows" and "The ground"), and what the window
 * list says to them: a panel of the system's over a snow window, a full-screen app that kept the bar. The screen is the
 * Googlebook the effects were measured on: 2560 by 1600 px at 1.5 px per dp, a 54 px status bar, a taskbar whose
 * `navigationBars` inset is 84 px.
 */
class HolidayGeometryTest {
    private val screen = Box(0, 0, 2560, 1600)
    private val density = 1.5f
    private val g = HolidayGeometry.of(screen, statusBarH = 54, navInsetBottom = 84, density = density)

    @Test fun sidesAreASixthCappedAt300dp() {
        // 17% of the width, as the spec's table has it: 435 px here, under 300 dp (450 px).
        assertEquals(435, g.left.width())
        assertEquals(435, g.right.width())
        assertEquals(Box(0, 54, 435, g.left.bottom), g.left)
        assertEquals(Box(2560 - 435, 54, 2560, g.right.bottom), g.right)
        val wide = HolidayGeometry.of(Box(0, 0, 4000, 1600), 54, 84, density)
        assertEquals("300 dp at the most", 450, wide.left.width())
        assertEquals(4000 - 450, wide.right.left)
    }

    @Test fun groundIsAboveTheTaskbarInset() {
        assertEquals(1516, g.groundY)
        // The band: 56 dp tall, its bottom on the ground, the screen's whole width.
        assertEquals(Box(0, 1516 - 84, 2560, 1516), g.ground)
    }

    @Test fun noInsetGroundIsTheScreensBottom() {
        val hidden = HolidayGeometry.of(screen, 54, navInsetBottom = 0, density = density)
        assertEquals(1600, hidden.groundY)
        assertEquals(1600, hidden.ground.bottom)
        assertEquals(1600 - 84, hidden.left.bottom)
    }

    @Test fun sideWindowsEndAboveTheBand() {
        assertEquals(g.ground.top, g.left.bottom)
        assertEquals(g.ground.top, g.right.bottom)
        assertFalse(g.left.intersects(g.ground))
        assertFalse(g.right.intersects(g.ground))
    }

    @Test fun theLightsAndTheConfettiHangUnderTheStatusBar() {
        assertEquals(Box(0, 54, 2560, 54 + 42), g.lights)
        assertEquals(Box(0, 54, 2560, 1600), g.confetti)
        assertEquals(54, g.top)
    }

    /**
     * Android adds up the opacity of one app's windows over a point: two of 0.8 make 0.96, and a touch there no longer
     * passes through. So no two windows that are up at once overlap: under the lights the sides start below them.
     */
    @Test fun noTwoWindowsThatAreUpTogetherOverlap() {
        val withLights = listOf(g.left(underLights = true), g.right(underLights = true), g.ground, g.lights)
        for (a in withLights.indices) for (b in withLights.indices) if (a != b) assertFalse("${withLights[a]} ${withLights[b]}", withLights[a].intersects(withLights[b]))
        assertEquals(g.lights.bottom, g.left(underLights = true).top)
        assertEquals(g.left, g.left(underLights = false))
        val without = listOf(g.left, g.right, g.ground)
        for (a in without.indices) for (b in without.indices) if (a != b) assertFalse(without[a].intersects(without[b]))
    }

    @Test fun aScreenTooShortForTheSidesHasNoneLeft() {
        val short = HolidayGeometry.of(Box(0, 0, 800, 130), 54, 0, density)
        assertTrue(short.left.height() <= 0)
        assertTrue(short.left(underLights = true).height() <= 0)
        assertEquals(130, short.groundY)
        assertTrue("the band never reaches above the status bar", short.ground.top >= 54)
    }

    @Test fun theGroundMovesWithTheTaskbarAndTheSidesFollow() {
        val tall = HolidayGeometry.of(screen, 54, navInsetBottom = 120, density = density)
        assertEquals(1480, tall.groundY)
        assertEquals(1480 - 84, tall.left.bottom)
        assertEquals(1480, tall.ground.bottom)
    }

    /** Thomas's box is the one his painter draws him in, around his feet, on the screen. */
    @Test fun thomasIsBoxedAroundHisFeet() {
        assertEquals(Box(1174, 54 + 1462 - 66, 1226, 54 + 1462 + 6), HolidayGeometry.thomas(1200f, 1462f, 1.5f, 0, 54))
        // At 3 px per dp, twice as big.
        assertEquals(Box(1148, 54 + 1462 - 132, 1252, 54 + 1462 + 12), HolidayGeometry.thomas(1200f, 1462f, 3f, 0, 54))
    }

    // ---- what the window list says to the effects

    private val bar = WindowFact(1, WindowFact.Kind.SYSTEM, Box(0, 0, 2560, 54))
    private val taskbar = WindowFact(9, WindowFact.Kind.SYSTEM, Box(0, 1516, 2560, 1600))
    private val home = WindowFact(5, WindowFact.Kind.APPLICATION, Box(0, 0, 2560, 1600))
    private val floating = WindowFact(24, WindowFact.Kind.APPLICATION, Box(358, 170, 2201, 1322))
    private val fullScreen = WindowFact(24, WindowFact.Kind.APPLICATION, Box(0, 0, 2560, 1600))
    private val strip = WindowFact(25, WindowFact.Kind.OVERLAY, Box(1354, 0, 2243, 54))
    private val snowBoxes = listOf(g.left, g.right, g.ground)

    private fun panel(vararg listed: WindowFact) = HolidayGeometry.panelOver(listed.toList(), barId = 1, over = snowBoxes, screen = screen)

    /** The device's quick panel (src/test/resources/windows/quick-panel.txt) opens over the right side's snow. */
    @Test fun aPanelFromTheBarOverASnowWindowCounts() {
        val quick = WindowFact(6, WindowFact.Kind.SYSTEM, Box(1960, 54, 2524, 993))
        assertTrue(panel(strip, taskbar, quick, bar, floating, home))
        // One in the middle of the screen covers no snow.
        assertFalse(panel(strip, taskbar, WindowFact(7, WindowFact.Kind.SYSTEM, Box(1000, 54, 1400, 400)), bar, home))
    }

    @Test fun theTaskbarTheBarAndAppsAreNoPanel() {
        assertFalse(panel(strip, taskbar, bar, floating, home))
        // A taskbar window taller than its inset, as the window manager has it on the device, still is none.
        assertFalse(panel(WindowFact(9, WindowFact.Kind.SYSTEM, Box(0, 1425, 2560, 1600)), bar, home))
        // The bar's own window, whatever its size.
        assertFalse(panel(WindowFact(1, WindowFact.Kind.SYSTEM, Box(0, 0, 2560, 1600))))
    }

    @Test fun aTaskbarThatOpensOverTheScreenIsAPanel() {
        // The taskbar's window takes the whole screen while its own menu is open.
        assertTrue(panel(WindowFact(9, WindowFact.Kind.SYSTEM, Box(0, 0, 2560, 1600)), bar, home))
    }

    @Test fun theEffectsOwnWindowsAreNoPanel() {
        val listed = snowBoxes.mapIndexed { i, b -> WindowFact(100 + i, WindowFact.Kind.SYSTEM, b) }
        assertFalse(HolidayGeometry.panelOver(listed + bar, barId = 1, over = snowBoxes, screen = screen, ours = snowBoxes + g.lights + g.confetti))
    }

    private fun under(ids: Set<Int>) = ids.map { BarNeighbours.Under(it, 0, 2560) }.toSet()

    private fun fullScreenApp(under: Set<Int>, vararg listed: WindowFact, home: Int? = null) =
        HolidayGeometry.fullScreenApp(listed.toList(), under(under), screen, home)

    private fun home(under: Set<Int>, before: Int?, vararg listed: WindowFact) =
        HolidayGeometry.home(listed.toList(), under(under), screen, before)

    /** src/test/resources/windows/fullscreen.txt: the app lies under the bar and the taskbar has gone. */
    @Test fun aFullScreenAppThatKeptTheBarCounts() {
        assertTrue(fullScreenApp(setOf(24), strip, bar, fullScreen))
        assertTrue("whatever was remembered as the home screen", fullScreenApp(setOf(24), strip, bar, fullScreen, home = 5))
    }

    /** The home screen lies under the bar too, on every desktop: with the taskbar over it, it is no full-screen app. */
    @Test fun theHomeScreenUnderTheBarIsNoFullScreenApp() {
        assertFalse(fullScreenApp(setOf(5), strip, taskbar, bar, home))
        // floating.txt: an app's window over the home screen.
        assertFalse(fullScreenApp(setOf(5), strip, taskbar, bar, WindowFact(22, WindowFact.Kind.OTHER, Box(358, 170, 2201, 230)), floating, home))
        // A list that ends at a floating window (a dialog, the settings window): the remembered home screen is not listed.
        assertFalse(fullScreenApp(setOf(5), strip, bar, floating))
        // maximized.txt: against the bar, not under it.
        assertFalse(fullScreenApp(emptySet(), strip, taskbar, bar, WindowFact(24, WindowFact.Kind.APPLICATION, Box(0, 54, 2560, 1516))))
    }

    /**
     * The home screen is the app window that lies under the bar while a taskbar is listed (the lowest, under any other):
     * remembered while no taskbar is listed, and let go by a look with a taskbar that no longer lists it.
     */
    @Test fun theHomeScreenIsRememberedFromALookWithTheTaskbar() {
        assertEquals(5, home(setOf(5), null, strip, taskbar, bar, home))
        assertEquals(5, home(setOf(5), null, strip, taskbar, bar, WindowFact(22, WindowFact.Kind.OTHER, Box(358, 170, 2201, 230)), floating, home))
        assertEquals("no taskbar: what was remembered stays", 5, home(setOf(5), 5, strip, bar, home))
        assertEquals(5, home(setOf(24), 5, strip, bar, fullScreen))
        assertEquals("nothing remembered, nothing learned without a taskbar", null, home(setOf(5), null, strip, bar, home))
        assertEquals("a taskbar again, and the home screen not listed: let go", null, home(setOf(5), 5, strip, taskbar, bar, floating))
    }

    /** The taskbar set to hide: the bare desktop lists the home screen under the bar and no taskbar, and the snow stays. */
    @Test fun theBareDesktopWithTheTaskbarHiddenIsNoFullScreenApp() {
        val remembered = home(setOf(5), null, strip, taskbar, bar, home)
        assertFalse(fullScreenApp(setOf(5), strip, bar, home, home = remembered))
        assertTrue("without the look that had the taskbar it would hide everything", fullScreenApp(setOf(5), strip, bar, home))
    }

    /** A full-screen app's own popup on top (a menu, a dialog of its own): the app under the bar is still listed, and counts. */
    @Test fun aFullScreenAppWithAPopupOfItsOwnOnTopCounts() {
        val popup = WindowFact(30, WindowFact.Kind.APPLICATION, Box(900, 400, 1400, 800))
        assertTrue(fullScreenApp(setOf(24), strip, bar, popup, fullScreen, home = 5))
        assertTrue(fullScreenApp(setOf(24), strip, bar, popup, fullScreen, home, home = 5))
    }

    /** A floating app over the home screen, with the taskbar: the effects show. */
    @Test fun aFloatingAppOverTheHomeScreenWithTheTaskbarIsNone() {
        assertFalse(fullScreenApp(setOf(5), strip, taskbar, bar, floating, home, home = 5))
        assertFalse(fullScreenApp(setOf(5), strip, taskbar, bar, floating, home))
    }
}
