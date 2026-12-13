package com.meridian11.books.bentobar.bar

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Draws what the holiday rules hold (docs/design/2.4/holiday.md, "How things look") on Android's Canvas: the layer's
 * windows draw every frame, so no Compose. Every Paint, Path and array is made once and reused, so a frame makes no
 * object; the layer draws on the main thread only.
 *
 * The effects live in the layer's frame (the screen's left edge, the status bar's lower edge); each window passes its
 * offset from that frame ([dx], [dy]: minus its own place in it), so Thomas and the snow cross from one window into the
 * next without a seam, and what lies outside a window's canvas is not drawn at all.
 */
object HolidayPaint {
    // Snow: white with a cool grey rim, so it shows on a white page too.
    private const val SNOW = 0xFFF6F9FC.toInt()
    private const val DRIFT = 0xFFF8FBFD.toInt()
    private const val RIM = 0xFF466482.toInt() // rgb(70,100,130)
    private const val RIM_ALPHA = 0.6f
    private const val STAR_RIM_ALPHA = 0.45f
    private const val PUFF_RIM_ALPHA = 0.5f
    private const val RIM_DP = 0.8f

    // Thomas.
    private const val OUT = 0xFF16302D.toInt()
    private const val SKIN = 0xFFF1C7A1.toInt()
    private const val RED = 0xFFD23A44.toInt()
    private const val FUR = 0xFFFFFFFF.toInt()
    private const val TUNIC = 0xFF2E8C5A.toInt()
    private const val SLEEVE_BACK = 0xFF257349.toInt()
    private const val BELT = 0xFF3B2B1C.toInt()
    private const val GOLD = 0xFFE8B64A.toInt()
    private const val SHOE = 0xFF5A3A22.toInt()
    private const val CHEEK = 0x73D65454 // rgba(214,84,84,0.45)

    // Lights.
    private const val WIRE = 0xFF1C2B22.toInt()
    private const val BULB_CAP = 0xFF24382B.toInt()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    /** Thomas's lines: round ends and joins, as on the board. */
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        typeface = Typeface.create(Typeface.DEFAULT, 600, false)
        textSize = 7f
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()
    private val wire = Path()
    private var wireFor: LightsStrand? = null
    private val arms = FloatArray(24)

    /** A bulb's glow for each color and radius, made the first time one is drawn. */
    private val glowColors = IntArray(8)
    private val glowRadii = FloatArray(8)
    private val glows = arrayOfNulls<Shader>(8)
    private var glowNext = 0

    /** Where the last limb ended, for its mitt or its shoe. */
    private var endX = 0f
    private var endY = 0f

    /** Sets this paint's color to [rgb] at [alpha] (0 to 1), whatever alpha [rgb] had. */
    private fun Paint.tone(rgb: Int, alpha: Float) {
        color = (rgb and 0xFFFFFF) or ((alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt() shl 24)
    }

    // ---- snow down the sides ----------------------------------------------------------------------------------------

    /** The flakes, the drift and the puffs of [field], moved by [dx], [dy] into the window's canvas. */
    fun snow(c: Canvas, field: SnowField, dx: Float, dy: Float) {
        val d = field.density
        val k = d / 1.5f
        c.save()
        c.translate(dx, dy)
        stroke.strokeCap = Paint.Cap.BUTT
        val flakes = field.flakes
        for (i in 0 until flakes.size) {
            val f = flakes[i]
            val reach = field.reach(f)
            if (f.alpha <= 0f || c.quickReject(f.x - reach, f.y - reach, f.x + reach, f.y + reach)) continue
            if (f.star) {
                for (a in 0 until 6) {
                    val an = f.turn + a * (PI / 3).toFloat()
                    arms[a * 4] = f.x
                    arms[a * 4 + 1] = f.y
                    arms[a * 4 + 2] = f.x + cos(an) * f.r * 1.6f
                    arms[a * 4 + 3] = f.y + sin(an) * f.r * 1.6f
                }
                stroke.strokeWidth = 2.2f * k
                stroke.tone(RIM, STAR_RIM_ALPHA * f.alpha)
                c.drawLines(arms, stroke)
                stroke.strokeWidth = 1f * k
                stroke.tone(SNOW, f.alpha)
                c.drawLines(arms, stroke)
            } else {
                fill.tone(SNOW, f.alpha)
                c.drawCircle(f.x, f.y, f.r, fill)
                stroke.strokeWidth = RIM_DP * d
                stroke.tone(RIM, RIM_ALPHA * f.alpha)
                c.drawCircle(f.x, f.y, f.r, stroke)
            }
        }
        if (field.hasDrift) drift(c, field)
        val puffs = field.puffs
        stroke.strokeWidth = 0.6f * k
        for (i in 0 until puffs.size) {
            val p = puffs[i]
            val reach = field.reach(p)
            if (c.quickReject(p.x - reach, p.y - reach, p.x + reach, p.y + reach)) continue
            fill.tone(SNOW, p.alpha)
            c.drawCircle(p.x, p.y, p.r, fill)
            stroke.tone(RIM, PUFF_RIM_ALPHA * p.alpha)
            c.drawCircle(p.x, p.y, p.r, stroke)
        }
        c.restore()
    }

    /** The drift: filled from the ground up to its top, with the rim along the top where there is snow. */
    private fun drift(c: Canvas, field: SnowField) {
        val g = field.groundY
        val h = field.drift
        val col = SnowField.COLUMN
        if (c.quickReject(0f, g - SnowField.DRIFT_DP * field.density - 2f, field.width, g + 2f)) return
        path.rewind()
        path.moveTo(0f, g)
        for (i in h.indices) path.lineTo(i * col + col / 2, g - h[i])
        path.lineTo(field.width, g)
        path.close()
        fill.tone(DRIFT, 1f)
        c.drawPath(path, fill)

        path.rewind()
        var pen = false
        for (i in h.indices) {
            if (h[i] < 0.3f) {
                pen = false
                continue
            }
            if (!pen) {
                path.moveTo(i * col, g - h[i])
                pen = true
            } else {
                path.lineTo(i * col + col / 2, g - h[i])
            }
        }
        stroke.strokeWidth = RIM_DP * field.density
        stroke.tone(RIM, RIM_ALPHA)
        c.drawPath(path, stroke)
    }

    // ---- snow in the bar --------------------------------------------------------------------------------------------

    /** The strip's flakes in its text [color] (0xAARRGGBB; its alpha times each flake's), behind its items. */
    fun barSnow(c: Canvas, flakes: List<Flake>, color: Int) {
        val base = Color.alpha(color) / 255f
        for (i in 0 until flakes.size) {
            val f = flakes[i]
            fill.tone(color, base * f.alpha)
            c.drawCircle(f.x, f.y, f.r, fill)
        }
    }

    // ---- string lights ----------------------------------------------------------------------------------------------

    /** The strand at [alpha] (0 to 1: the lights fade out while an app lies against the bar). */
    fun lights(c: Canvas, s: LightsStrand, alpha: Float) {
        if (alpha <= 0f) return
        val d = s.density
        if (wireFor !== s) {
            wire.rewind()
            var x = 0f
            val stepX = 4f * d
            wire.moveTo(0f, s.wireY(0f))
            while (x < s.width) {
                x = minOf(x + stepX, s.width)
                wire.lineTo(x, s.wireY(x))
            }
            wireFor = s
        }
        stroke.strokeCap = Paint.Cap.BUTT
        stroke.strokeWidth = 1.4f * d
        stroke.tone(WIRE, alpha)
        c.drawPath(wire, stroke)

        val bulbs = s.bulbs
        val radius = 12f * d
        for (i in 0 until bulbs.size) {
            val b = bulbs[i]
            if (c.quickReject(b.x - radius, b.y - radius, b.x + radius, b.y + 7f * d + radius)) continue
            glow.shader = glowFor(b.color, radius)
            glow.alpha = (0.35f * b.glow * alpha * 255f + 0.5f).toInt().coerceIn(0, 255)
            c.save()
            c.translate(b.x, b.y + 7f * d)
            c.drawCircle(0f, 0f, radius, glow)
            c.restore()
            fill.tone(BULB_CAP, alpha)
            c.drawRect(b.x - 1.6f * d, b.y, b.x + 1.6f * d, b.y + 3.4f * d, fill)
            fill.tone(b.color, b.alpha * alpha)
            c.drawOval(b.x - 2.7f * d, b.y + 3f * d, b.x + 2.7f * d, b.y + 11.4f * d, fill)
            fill.tone(FUR, 0.6f * b.glow * alpha)
            c.drawCircle(b.x - 0.8f * d, b.y + 5.8f * d, 0.8f * d, fill)
        }
        glow.shader = null
    }

    /** A glow of [color] fading out to [radius] around 0, 0; made once for each color and size. */
    private fun glowFor(color: Int, radius: Float): Shader {
        for (i in glows.indices) {
            val made = glows[i] ?: break
            if (glowColors[i] == color && glowRadii[i] == radius) return made
        }
        val i = glowNext
        glowNext = (glowNext + 1) % glows.size
        val made = RadialGradient(0f, 0f, radius, color or (0xFF shl 24), color and 0xFFFFFF, Shader.TileMode.CLAMP)
        glowColors[i] = color
        glowRadii[i] = radius
        glows[i] = made
        return made
    }

    // ---- confetti ---------------------------------------------------------------------------------------------------

    /** The bits of [k], moved by [dx], [dy] into the window's canvas. */
    fun confetti(c: Canvas, k: Confetti, dx: Float, dy: Float) {
        c.save()
        c.translate(dx, dy)
        val bits = k.bits
        for (i in 0 until bits.size) {
            val b = bits[i]
            val half = b.size / 2
            if (b.alpha <= 0f || c.quickReject(b.x - half, b.y - half, b.x + half, b.y + half)) continue
            c.save()
            c.translate(b.x, b.y)
            c.rotate(Math.toDegrees(b.angle.toDouble()).toFloat())
            c.scale(b.squash, 1f)
            fill.tone(b.color, b.alpha)
            c.drawRect(-half, -b.size / 4, half, b.size / 4, fill)
            c.restore()
        }
        c.restore()
    }

    // ---- Thomas -----------------------------------------------------------------------------------------------------

    /** Thomas as he stands in [e], moved by [dx], [dy] into the window's canvas; nothing once he is gone. */
    fun elf(c: Canvas, e: Elf, dx: Float, dy: Float) {
        if (e.gone) return
        val k = e.density / 1.5f
        val x = dx + e.x
        val y = dy + e.y
        // His box with the hat, a raised arm, and a nap's z's: about 30 by 64 of the board's px around his feet.
        if (c.quickReject(x - 26f * k, y - 66f * k, x + 26f * k, y + 6f * k)) return
        c.save()
        c.translate(x, y)
        c.scale(e.facing * k, k)
        thomas(c, e.pose, e.t, e.facing)
        c.restore()
    }

    /**
     * The board's `elf()` in its own px (about 47 tall from his soles to his hat's tip), his feet at 0, 0, facing right:
     * the back arm and leg, the tunic and belt, the front leg, the front arm (after the head when it is raised, so it
     * comes in front of it), the head with its ear, cheek, eye, smile, hat, pompom and fur band, and a nap's z's.
     */
    private fun thomas(c: Canvas, pose: Elf.Pose, t: Float, facing: Int) {
        var legFront = 0f
        var legBack = 0f
        var armFront = 0.25f
        var armBack = -0.15f
        var bob = 0f
        var sit = 0f
        var tilt = 0f
        var awake = true
        val pi = PI.toFloat()
        when (pose) {
            Elf.Pose.WALK -> {
                val s = sin(t * 8f)
                legFront = s * 0.55f
                legBack = -s * 0.55f
                armFront = -s * 0.6f
                armBack = s * 0.6f
                bob = abs(s) * 1.1f
            }
            Elf.Pose.STAND -> {
                armFront = 0.15f
                armBack = -0.1f
            }
            Elf.Pose.CLIMB -> {
                val s = sin(t * 6f)
                legFront = 0.9f + s * 0.5f
                legBack = 0.9f - s * 0.5f
                armFront = pi - 0.75f + s * 0.25f
                armBack = pi + 0.55f - s * 0.25f
            }
            Elf.Pose.WAVE -> {
                legFront = 0.7f
                legBack = 1.2f
                armFront = pi - 0.95f + sin(t * 12f) * 0.45f
                armBack = pi + 0.5f
            }
            Elf.Pose.SLIDE -> {
                legFront = 0.35f
                legBack = 0.55f
                armFront = pi - 0.7f
                armBack = pi + 0.5f
            }
            Elf.Pose.SIT -> {
                legFront = 1.45f
                legBack = 1.3f
                armFront = 0.5f
                armBack = 0.7f
                sit = 7f
            }
            Elf.Pose.NAP -> {
                legFront = 1.45f
                legBack = 1.3f
                armFront = 0.9f
                armBack = 0.9f
                sit = 7f
                tilt = 0.32f
                awake = false
            }
            // 2.5's acts: drawn standing until the painter learns their poses.
            else -> {
                armFront = 0.15f
                armBack = -0.1f
            }
        }
        c.translate(0f, -bob + sit)
        val hipY = -9.5f
        val raised = cos(armFront) < -0.2f

        limb(c, -3.2f, -19.5f, armBack, 9f, 2.8f, SLEEVE_BACK)
        mitt(c)
        limb(c, -1.2f, hipY, legBack, 9.5f, 2.9f, RED)
        shoe(c)
        stripes(c, -1.2f, hipY, legBack, 9.5f)

        // The tunic, its hem in points, the belt and its buckle.
        path.rewind()
        path.moveTo(-4.8f, -21.5f)
        path.lineTo(4.8f, -21.5f)
        path.lineTo(7.4f, -9f)
        for (i in 0 until 5) path.lineTo(7.4f - (i + 0.5f) * 2.96f, if (i % 2 == 1) -9f else -7f)
        path.lineTo(-7.4f, -9f)
        path.close()
        fill.color = TUNIC
        c.drawPath(path, fill)
        outline(c, 1f)
        fill.color = BELT
        c.drawRect(-6.3f, -14f, 6.3f, -11.7f, fill)
        line.color = GOLD
        line.strokeWidth = 0.8f
        c.drawRect(-1.3f, -14.4f, 1.3f, -11.3f, line)

        limb(c, 1.2f, hipY, legFront, 9.5f, 2.9f, RED)
        shoe(c)
        stripes(c, 1.2f, hipY, legFront, 9.5f)
        if (!raised) {
            limb(c, 3.2f, -19.5f, armFront, 9f, 2.8f, TUNIC)
            mitt(c)
        }

        c.save()
        c.translate(1f, -27.5f)
        c.rotate(Math.toDegrees(tilt.toDouble()).toFloat())
        // The ear, pointed back, then the head over it.
        path.rewind()
        path.moveTo(-4.4f, -1.2f)
        path.lineTo(-10f, -4.6f)
        path.lineTo(-4.2f, 2.4f)
        path.close()
        fill.color = SKIN
        c.drawPath(path, fill)
        outline(c, 1f)
        c.drawCircle(0f, 0f, 6.2f, fill)
        line.color = OUT
        line.strokeWidth = 1f
        c.drawCircle(0f, 0f, 6.2f, line)
        fill.color = CHEEK
        c.drawCircle(3f, 2.2f, 1.4f, fill)
        line.strokeWidth = 0.9f
        if (awake) {
            fill.color = OUT
            c.drawCircle(2.6f, -0.6f, 0.95f, fill)
        } else {
            path.rewind()
            path.moveTo(1.4f, -0.4f)
            path.quadTo(2.6f, 0.6f, 3.8f, -0.4f)
            c.drawPath(path, line)
        }
        // The smile: an arc from 0.2 to 1.6 radians.
        c.drawArc(3.6f - 1.3f, 2.8f - 1.3f, 3.6f + 1.3f, 2.8f + 1.3f, 11.459f, 80.214f, false, line)

        // The hat, swinging, its pompom and its fur band.
        val sway = sin(t * 3f) * 1.2f
        path.rewind()
        path.moveTo(-5.6f, -4.8f)
        path.quadTo(-2f, -16f, -8f + sway, -17f)
        path.quadTo(-11f + sway, -15f, -12f + sway, -11.5f)
        path.quadTo(-6f, -12f, 6.2f, -4.8f)
        path.close()
        fill.color = RED
        c.drawPath(path, fill)
        outline(c, 1f)
        fill.color = FUR
        c.drawCircle(-12f + sway, -11f, 2.3f, fill)
        c.drawCircle(-12f + sway, -11f, 2.3f, line)
        path.rewind()
        path.moveTo(-6.6f, -6.4f)
        path.lineTo(7f, -6.4f)
        path.quadTo(8.2f, -4.9f, 7f, -3.4f)
        path.lineTo(-6.6f, -3.4f)
        path.quadTo(-7.8f, -4.9f, -6.6f, -6.4f)
        path.close()
        c.drawPath(path, fill)
        c.drawPath(path, line)
        c.restore()

        if (raised) {
            limb(c, 3.2f, -19.5f, armFront, 9f, 2.8f, TUNIC)
            mitt(c)
        }

        if (pose == Elf.Pose.NAP) {
            // The z's read the right way round whichever way he faces.
            c.save()
            c.scale(facing.toFloat(), 1f)
            for (i in 0 until 3) {
                val p = (t * 0.6f + i / 3f) % 1f
                text.tone(OUT, 1f - p)
                c.drawText("z", 6f + p * 8f * facing + i, -38f - p * 16f, text)
            }
            c.restore()
        }
    }

    /** Strokes [path] in the outline color at [width]. */
    private fun outline(c: Canvas, width: Float) {
        line.color = OUT
        line.strokeWidth = width
        c.drawPath(path, line)
    }

    /** An arm or a leg from [ox], [oy] at [a] radians from straight down: outlined, then in its [color]. */
    private fun limb(c: Canvas, ox: Float, oy: Float, a: Float, len: Float, w: Float, color: Int) {
        endX = ox + sin(a) * len
        endY = oy + cos(a) * len
        line.color = OUT
        line.strokeWidth = w + 1.6f
        c.drawLine(ox, oy, endX, endY, line)
        line.color = color
        line.strokeWidth = w
        c.drawLine(ox, oy, endX, endY, line)
    }

    /** A red mitt at the end of the last limb. */
    private fun mitt(c: Canvas) {
        fill.color = RED
        c.drawCircle(endX, endY, 1.9f, fill)
        line.color = OUT
        line.strokeWidth = 0.8f
        c.drawCircle(endX, endY, 1.9f, line)
    }

    /** A brown shoe at the end of the last limb, its toe curled up. */
    private fun shoe(c: Canvas) {
        val ex = endX
        val ey = endY
        fill.color = SHOE
        c.drawOval(ex + 1.6f - 3.1f, ey + 0.6f - 1.7f, ex + 1.6f + 3.1f, ey + 0.6f + 1.7f, fill)
        line.color = OUT
        line.strokeWidth = 0.8f
        c.drawOval(ex + 1.6f - 3.1f, ey + 0.6f - 1.7f, ex + 1.6f + 3.1f, ey + 0.6f + 1.7f, line)
        path.rewind()
        path.moveTo(ex + 4.4f, ey + 0.2f)
        path.quadTo(ex + 6f, ey - 1.2f, ex + 5f, ey - 2.2f)
        c.drawPath(path, line)
    }

    /** Two white bands across a leg: the red-and-white stripes. */
    private fun stripes(c: Canvas, ox: Float, oy: Float, a: Float, len: Float) {
        line.color = FUR
        line.strokeWidth = 2.9f
        val sa = sin(a)
        val ca = cos(a)
        for (i in 0 until 2) {
            val f = if (i == 0) 0.3f else 0.65f
            val sx = ox + sa * len * f
            val sy = oy + ca * len * f
            c.drawLine(sx, sy, sx + sa * 1.2f, sy + ca * 1.2f, line)
        }
    }
}
