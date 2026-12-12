package com.meridian11.books.bentobar.bar

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sign

/**
 * Thomas the elf (docs/design/2.4/holiday.md, "The pure rules"), from the board's `Elf` demo: his round as a state
 * machine, in px and seconds, with no Android types; the layer steps him and `HolidayPaint.elf` draws him in every
 * window he overlaps.
 *
 * He walks in from the left along the ground to the right edge, climbs the right side until his feet are at 42% of the
 * side's height (counted from its top, as on the board), waves for 2.4 s, slides down, walks to the middle, stands, walks
 * to the left edge, climbs to 30%, waves, slides, walks to a fifth of the width, sits, naps for 6 s, stands, and goes
 * round again. The nap spot is a fifth in from the left, so he never naps over the taskbar's corner. [goHome] ends the
 * visit: down from the wall if he is on one, then off the nearer side, and [gone].
 *
 * The frame is the layer's: x from the screen's left edge ([screenW] wide), y from the status bar's lower edge, in px.
 * [climbH] is the sides' height from there down to the screen's bottom, which the climbs are measured on; his hat never
 * goes above its top. The board was drawn for 1.5 px per dp, so every length and speed of it is taken times
 * [density] / 1.5: walking 46 px a second, climbing 28, sliding 150, leaving 60, and to a ground that moved 260 down
 * and 180 up.
 */
class Elf(val screenW: Float, val climbH: Float, val density: Float) {
    enum class Pose { WALK, STAND, CLIMB, WAVE, SLIDE, SIT, NAP }

    /** The board's px to this screen's. */
    private val k = density / 1.5f

    /** Where he stands along the screen: the middle of his feet. */
    var x = -ENTER * k
        private set
    /** How high his feet are above the ground: above 0 only on a side. */
    var lift = 0f
        private set
    var pose = Pose.WALK
        private set
    /** 1 facing right, -1 facing left. */
    var facing = 1
        private set
    /** Seconds since he came: what his steps, his hat and his z's swing by. */
    var t = 0f
        private set
    /** He walked off a side after [goHome]: nothing of him is drawn, and steps do nothing. */
    var gone = false
        private set
    /** Asleep at the nap spot: the layer draws him at 8 frames a second. */
    val napping: Boolean get() = !gone && pose == Pose.NAP

    /** Where his feet are: the ground he stands on (on its way to a ground that moved) less his [lift]. */
    val y: Float get() = eased - lift

    /** The ground he was given, and the one under him on its way there. */
    private var target = climbH
    private var eased = climbH
    private var placed = false

    private var leg = 0
    private var held = 0f
    private var dir = 1
    private var leaving = false

    private class Leg(val act: Pose, val to: Float = 0f, val side: Int = 0, val hold: Float = 0f)

    /** The round. A walk's [Leg.to] is an x; a climb's a share of [climbH] from the top his feet stop at. */
    private val plan = arrayOf(
        Leg(Pose.WALK, to = screenW - EDGE * k),
        Leg(Pose.CLIMB, side = 1, to = 0.42f),
        Leg(Pose.WAVE, hold = 2.4f),
        Leg(Pose.SLIDE),
        Leg(Pose.WALK, to = screenW * 0.55f),
        Leg(Pose.STAND, hold = 1.2f),
        Leg(Pose.WALK, to = EDGE * k),
        Leg(Pose.CLIMB, side = -1, to = 0.30f),
        Leg(Pose.WAVE, hold = 1.8f),
        Leg(Pose.SLIDE),
        Leg(Pose.WALK, to = screenW * NAP_SPOT),
        Leg(Pose.SIT, hold = 1f),
        Leg(Pose.NAP, hold = 6f),
        Leg(Pose.STAND, hold = 0.8f),
    )

    /**
     * The ground is at [y]: the taskbar's top edge, or the screen's bottom with none. The first is taken as it is; a
     * later one he drops or hops to (sliding meanwhile), and on a side he holds on where he is until he slides down.
     */
    fun ground(y: Float) {
        target = y
        if (!placed) {
            eased = y
            placed = true
        }
    }

    /** The visit is over: down from a side if he is on one, then off the nearer side of the screen. */
    fun goHome() {
        if (leaving || gone) return
        leaving = true
        dir = if (x < screenW / 2) -1 else 1
    }

    /**
     * Debug builds' staged look (`holiday stage nap`): asleep at the nap spot now, his whole nap ahead, then up and round
     * again. Nothing once he has been sent home.
     */
    internal fun napNow() {
        if (leaving || gone) return
        x = screenW * NAP_SPOT
        lift = 0f
        dir = 1
        facing = 1
        leg = plan.indexOfFirst { it.act == Pose.NAP }
        held = 0f
        pose = Pose.NAP
    }

    /** Moves him on by [dt] seconds, in slices of at most 0.05 s (see [inSlices]). */
    fun step(dt: Float) {
        if (gone) return
        inSlices(dt) { advance(it) }
    }

    private fun advance(dt: Float) {
        if (gone) return
        t += dt
        val gap = target - eased
        val moving = abs(gap) > SETTLED
        if (moving) {
            val reach = (if (gap > 0f) DROP else HOP) * k * dt
            val move = if (abs(gap) <= reach) gap else sign(gap) * reach
            eased = if (abs(gap) <= reach) target else eased + move
            // On a side he holds on where he is; a ground that comes up to him lifts him.
            if (lift > 0f) lift = max(0f, lift + move)
        } else {
            eased = target
        }
        if (leaving) leave(dt) else follow(dt)
        if (moving && lift == 0f && !gone) pose = Pose.SLIDE
    }

    private fun follow(dt: Float) {
        val p = plan[leg]
        when (p.act) {
            Pose.WALK -> {
                dir = if (p.to > x) 1 else -1
                facing = dir
                pose = Pose.WALK
                x += dir * WALK * k * dt
                if ((dir > 0 && x >= p.to) || (dir < 0 && x <= p.to)) {
                    x = p.to
                    next()
                }
            }
            Pose.CLIMB -> {
                facing = p.side
                pose = Pose.CLIMB
                val top = max(p.to * climbH, TALL * k)
                lift += CLIMB * k * dt
                if (eased - lift <= top) {
                    lift = max(0f, eased - top)
                    next()
                }
            }
            Pose.SLIDE -> {
                pose = Pose.SLIDE
                facing = wall()
                lift = max(0f, lift - SLIDE * k * dt)
                if (lift == 0f) next()
            }
            else -> {
                pose = p.act
                facing = if (p.act == Pose.WAVE) wall() else dir
                held += dt
                if (held >= p.hold) next()
            }
        }
    }

    private fun leave(dt: Float) {
        if (lift > 0f) {
            pose = Pose.SLIDE
            facing = wall()
            lift = max(0f, lift - SLIDE * k * dt)
            return
        }
        pose = Pose.WALK
        facing = dir
        x += dir * LEAVE * k * dt
        if (x < -OFF * k || x > screenW + OFF * k) gone = true
    }

    /** The nearer side: where he faces on a wall. */
    private fun wall() = if (x > screenW / 2) 1 else -1

    private fun next() {
        leg = (leg + 1) % plan.size
        held = 0f
    }

    companion object {
        // The board's numbers, in its px (1.5 per dp) and px a second.
        /** He starts this far off the left edge. */
        const val ENTER = 24f
        /** Where he stands to climb, from the edge: his feet touch it. */
        const val EDGE = 13f
        /** How far off the edge he is gone. */
        const val OFF = 30f
        /** From his soles to his hat's tip. */
        const val TALL = 47f
        const val WALK = 46f
        const val CLIMB = 28f
        const val SLIDE = 150f
        const val LEAVE = 60f
        /** To a ground that went down. */
        const val DROP = 260f
        /** To a ground that came up. */
        const val HOP = 180f
        /** The nap spot, as a share of the width from the left. */
        const val NAP_SPOT = 0.2f
        /** A ground less than this many px off is reached. */
        const val SETTLED = 0.5f
    }
}
