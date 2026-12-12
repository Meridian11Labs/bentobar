package com.meridian11.books.bentobar.bar

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Where the holiday effects' windows go (docs/design/2.4/holiday.md, "Windows" and "The ground"), and what the window
 * list `BarController.check` already has says to them. Pure, so the screens the effects were measured on are tested
 * (`HolidayGeometryTest`); `HolidayLayer` reads the window metrics and places the windows by it.
 *
 * With the screen's bounds S, the status bar's height `top` (its `statusBars` inset) and the ground g (S's bottom less
 * the `navigationBars` inset that shows: the taskbar's top edge, or the screen's bottom with none): a side window at
 * either edge from `top` down to the band, 17% of S's width and 300 dp at most; the band, 56 dp tall, its bottom at g,
 * the whole width; the lights, 28 dp tall under the status bar; the confetti, the whole screen below `top`.
 *
 * Android adds up the opacity of one app's windows over a point, and lets a touch through only while that is 0.8 or less:
 * two of the effects' windows over one point (0.8 each, 0.96 together) would keep touches from the app below. So the
 * windows that are up at once never overlap: the sides end where the band starts, the sides start under the lights
 * while the lights are up ([Windows.left] with `underLights`), and the confetti is the only window while it flies
 * (`HolidayLayerRules.up`).
 */
internal object HolidayGeometry {
    /** A side window's share of the screen's width, and the most it takes, in dp. */
    const val SIDE_SHARE = 0.17f
    const val SIDE_MOST_DP = 300f
    /** The band along the ground: the drift, flakes landing, Thomas walking and napping. */
    const val BAND_DP = 56f
    /** The lights' window under the status bar. */
    const val LIGHTS_DP = 28f

    /**
     * The windows' places on the screen, in px. [groundY] is the ground (the band's bottom), [top] the status bar's lower
     * edge: the effects' own frame starts there, at the screen's left edge.
     */
    data class Windows(
        val left: Box,
        val right: Box,
        val ground: Box,
        val lights: Box,
        val confetti: Box,
        val groundY: Int,
    ) {
        val top: Int get() = lights.top
        val side: Int get() = left.width()

        private val leftUnder = left.copy(top = min(lights.bottom, left.bottom))
        private val rightUnder = right.copy(top = min(lights.bottom, right.bottom))

        /** The left side window; with [underLights] from the lights' lower edge, so the two don't overlap. Made once. */
        fun left(underLights: Boolean): Box = if (underLights) leftUnder else left

        /** The right side window, as [left] has it. */
        fun right(underLights: Boolean): Box = if (underLights) rightUnder else right
    }

    /**
     * The windows for a screen of [screen], a status bar [statusBarH] tall, a `navigationBars` inset of [navInsetBottom]
     * (0 with the taskbar hidden or absent) and [density] px per dp. A screen too short for them leaves the sides empty
     * (a height of 0 or less), never a band above the status bar.
     */
    fun of(screen: Box, statusBarH: Int, navInsetBottom: Int, density: Float): Windows {
        val top = screen.top + statusBarH.coerceAtLeast(0)
        val g = (screen.bottom - navInsetBottom.coerceAtLeast(0)).coerceIn(top, screen.bottom)
        val side = min((screen.width() * SIDE_SHARE).roundToInt(), (SIDE_MOST_DP * density).roundToInt())
        val bandTop = max(top, g - (BAND_DP * density).roundToInt())
        return Windows(
            left = Box(screen.left, top, screen.left + side, bandTop),
            right = Box(screen.right - side, top, screen.right, bandTop),
            ground = Box(screen.left, bandTop, screen.right, g),
            lights = Box(screen.left, top, screen.right, top + (LIGHTS_DP * density).roundToInt()),
            confetti = Box(screen.left, top, screen.right, screen.bottom),
            groundY = g,
        )
    }

    /**
     * Thomas's box on the screen, with his feet at [x], [feetY] in the effects' frame (the screen's left edge [screenLeft],
     * the status bar's lower edge [top]): as far as he is ever drawn, his hat, a raised arm and a nap's z's
     * (`HolidayPaint.elf` skips him outside it). A window he overlaps draws him.
     */
    fun thomas(x: Float, feetY: Float, density: Float, screenLeft: Int, top: Int): Box =
        thomas(x, feetY, density, screenLeft, top) { l, t, r, b -> Box(l, t, r, b) }

    /** Thomas's box as [thomas] has it, its edges handed to [edges]: the layer's frames take them so, and make no box. */
    inline fun <T> thomas(x: Float, feetY: Float, density: Float, screenLeft: Int, top: Int, edges: (Int, Int, Int, Int) -> T): T {
        val k = density / 1.5f
        val sx = screenLeft + x
        val sy = top + feetY
        return edges(floor(sx - 26f * k).toInt(), floor(sy - 66f * k).toInt(), ceil(sx + 26f * k).toInt(), ceil(sy + 6f * k).toInt())
    }

    /**
     * The taskbar where it rests: a system window along the screen's bottom edge, a quarter of the screen tall at the
     * most. The window manager makes its window taller than its inset (room for its tooltips), so it can reach into the
     * band; that is no panel. Open over the screen (its own menu), it is one.
     */
    fun isTaskbar(w: WindowFact, screen: Box): Boolean =
        w.kind == WindowFact.Kind.SYSTEM && w.box.bottom >= screen.bottom && w.box.height() * 4 <= screen.height()

    /**
     * A panel of the system's lies over a snow window ([over]: the side windows and the band): a listed system window that
     * is not the status bar's ([barId]), not the taskbar where it rests and not one of the effects' own ([ours]; their
     * windows take no touch, and a window that takes none is not listed, but a list that had one must not hide them).
     */
    fun panelOver(listed: List<WindowFact>, barId: Int?, over: List<Box>, screen: Box, ours: Collection<Box> = emptyList()): Boolean =
        listed.any { w ->
            w.kind == WindowFact.Kind.SYSTEM && w.id != barId && !isTaskbar(w, screen) && w.box !in ours && over.any { w.box.intersects(it) }
        }

    /**
     * The home screen's window as this look shows it, from what an earlier look remembered ([home], null: none): with a
     * taskbar listed, the lowest listed app window under the bar (the desktop the taskbar stands on), or none; with no
     * taskbar listed, what was remembered, since only a look with the taskbar tells the home screen from an app. So a
     * later look with the taskbar and no such window forgets it.
     */
    fun home(listed: List<WindowFact>, under: Set<BarNeighbours.Under>, screen: Box, home: Int?): Int? {
        if (listed.none { isTaskbar(it, screen) }) return home
        return listed.lastOrNull { w -> w.kind == WindowFact.Kind.APPLICATION && under.any { it.id == w.id } }?.id
    }

    /**
     * A full-screen app kept the bar: no taskbar is listed, and an app window listed lies under the bar
     * (`BarNeighbours.under`) that is not the home screen [home] remembered ([HolidayGeometry.home]). The home screen lies
     * under the bar on every desktop, alone once the taskbar hides itself; an app's own popup on top of it full screen
     * leaves the app listed under it, which counts.
     */
    fun fullScreenApp(listed: List<WindowFact>, under: Set<BarNeighbours.Under>, screen: Box, home: Int?): Boolean =
        listed.none { isTaskbar(it, screen) } &&
            listed.any { w -> w.kind == WindowFact.Kind.APPLICATION && w.id != home && under.any { it.id == w.id } }
}
