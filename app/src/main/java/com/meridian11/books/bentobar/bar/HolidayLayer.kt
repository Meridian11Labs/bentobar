package com.meridian11.books.bentobar.bar

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import com.meridian11.books.bentobar.bar.HolidayLayerRules.Scene
import com.meridian11.books.bentobar.bar.HolidayLayerRules.Steps
import com.meridian11.books.bentobar.bar.HolidayLayerRules.Win
import com.meridian11.books.bentobar.data.BarConfig
import com.meridian11.books.bentobar.data.HolidayChoices
import com.meridian11.books.bentobar.data.Position
import com.meridian11.books.bentobar.data.Store
import com.meridian11.books.bentobar.items.Access
import com.meridian11.books.bentobar.items.Accesses
import com.meridian11.books.bentobar.items.HolidayItem
import com.meridian11.books.bentobar.items.HolidayRules
import com.meridian11.books.bentobar.items.HolidayRun
import com.meridian11.books.bentobar.items.Ticker
import com.meridian11.books.bentobar.ui.Setup
import com.meridian11.books.bentobar.util.Now
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.util.EnumMap
import java.util.EnumSet
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Holiday cheer's effects over the screen's edges (docs/design/2.4/holiday.md, "How the effects are drawn"): snow down
 * the sides settling in a drift on the taskbar, Thomas the elf and his acts (2.5, docs/design/2.5/acts.md: a reindeer
 * dropping by, the shovel, a snowman that outlives his visit, and Santa's sleigh, which ends every visit while the layer
 * shows), string lights under the status bar and confetti at midnight. It belongs to [BarController] and lives as long
 * as the bar ([start], [stop]). The controller tells it what each look at the bar found ([update]): it reads nothing of
 * the accessibility API of its own.
 *
 * Plain app overlays (TYPE_APPLICATION_OVERLAY, "Display over other apps"), each drawn by a plain View on Android's Canvas
 * (no Compose: they draw every frame). They are added through a window context of that type, not the service's own
 * window manager: that one hangs every window it adds from the accessibility connection's token, which would put them
 * over the status bar, the taskbar and the system's panels. Each takes no touch and no focus, has an exact size and
 * place and a title, and an opacity of 0.8, the most at which Android lets a touch through an untrusted overlay; no two
 * overlap ([HolidayGeometry]). A window is up only while something is drawn in it ([HolidayLayerRules.up]: the band along
 * the ground waits for the first flake to fall that far), never while "Display over other apps" is not given, and an add
 * that throws (the access taken back) is caught, logged in one line and counts as not allowed.
 *
 * One window takes a touch (2.5.1): Thomas's own, "BentoBar Thomas", up only while a click on him can do something (he
 * walks or stands on the ground, or a click's turn or jump is under way), around him and moving with him
 * ([HolidayLayerRules.thomas]); busy, he is the band's again and a click reaches the app beneath. A click there
 * ([PokeGesture]) is a poke ([Visit.poke]: he turns around, jumps or gets his shovel out), and the pointer over it is a
 * hand while a click would do something. It takes no focus, passes no
 * touch on (so it may lie over the others), and is listed by Android as a window that takes touches: `BarService` leaves
 * it out of what it looks at ([thomasPlaced], [HolidayGeometry.thomasListed]). Nothing of a click is logged.
 *
 * One Choreographer callback draws every window, and only while something moves: 30 frames a second, 8 for a nap or the
 * lights alone, 2 for a drift or a standing snowman alone, none while nothing moves ([HolidayLayerRules.fps]), each
 * asked for so that it lands on the display's refresh that keeps the rate ([HolidayLayerRules.nextDue]). The effects
 * step by the time that passed; a frame makes no object, and nothing is logged per frame. While the layer is hidden its
 * windows go and no frame is drawn; what runs comes back as it was. The times (when the snow stops, when Thomas's visit
 * ends) are [HolidayRun]'s and go on: a tick watches them, the season and midnight, once a second while the effects show
 * and around New Year's midnight, else once a minute ([HolidayLayerRules.tickMs]).
 */
internal class HolidayLayer(private val context: Context, private val main: Handler, private val scope: CoroutineScope) {
    private val tag = BarService.TAG
    /** The service's own: the window metrics, as `BarController.check` reads them. */
    private val metricsWm = context.getSystemService(WindowManager::class.java)
    /** The app overlays' window context and its window manager, made before the first add and let go when an add is refused. */
    private var paneContext: Context? = null
    private var wm: WindowManager? = null
    private val choreographer: Choreographer by lazy { Choreographer.getInstance() }
    private val random = Random.Default

    private var started = false
    /** What the controller said last; null: nothing yet, so nothing shows. */
    private var facts: HolidayRules.LayerFacts? = null
    private var appAgainstBar = false
    /** The Holiday item's place on the screen, where the confetti bursts from; null: it isn't drawn. */
    private var itemAt: Rect? = null

    // What was last decided, away from the frames ([decide]).
    private var wants = HolidayLayerRules.Wants()
    private var season = false
    private var shows = false
    private var lightsShow = false
    /**
     * Android's answer to "is Display over other apps given?": asked on a look from `check` and when Setup's state says it
     * changed; null: to be asked at the next decision that needs it.
     */
    private var granted: Boolean? = null
    private var access = false
    /** When an add last threw: the layer waits [RETRY_MS] before it asks Android for a window again. */
    private var refusedAt = -RETRY_MS
    private var geo: HolidayGeometry.Windows? = null
    private var screen: Box? = null
    private var density = 0f
    /** The display's refreshes a second, which the frames are paced by. */
    private var hz = 60f

    // What runs, in memory only.
    private var field: SnowField? = null
    /** Thomas's visit, his acts and Santa coming for him (docs/design/2.5/acts.md); null: he isn't here. */
    private var visit: Visit? = null
    /** A snowman Thomas built, standing after his visit and melting; one still standing is handed to his next visit. */
    private var snowman: Snowman? = null
    private var strand: LightsStrand? = null
    private var strandColors: HolidayChoices.Lights? = null
    /** The lights' opacity: they fade out over 300 ms while an app's window lies against the bar, and in again. */
    private var lightsAlpha = 0f
    private var confetti: Confetti? = null
    /** A look a debug build staged ([HolidayRun.staged]), waiting for what it shows to be there. */
    private var staged: String? = null
    /** The local time at the last tick, for the confetti's midnight. */
    private var lastLocal: LocalDateTime? = null

    private val panes = EnumMap<Win, Pane>(Win::class.java)
    /** What runs as the windows see it, and the windows up for it: filled in again for each frame, never made anew. */
    private val scene = Scene()
    private val up: EnumSet<Win> = EnumSet.noneOf(Win::class.java)
    /**
     * For Thomas's hand-over between windows: the windows that have drawn since he was last handed back to them ([handBack];
     * his own: since it was added), and each one's frames so far, by its ordinal.
     */
    private val drawn: EnumSet<Win> = EnumSet.noneOf(Win::class.java)
    private val frameCounts = IntArray(Win.entries.size)
    private val handBack = HolidayLayerRules.HandBack()
    /** The last [PLACED] places Thomas's own window was put at, as left, top, right, bottom: how the window list knows it. */
    private val placedAt = IntArray(PLACED * 4)
    private var placedCount = 0
    private var placedNext = 0
    /** When Thomas's own window last went (uptime ms): the window list may show it a moment longer ([thomasPlaced]). */
    private var thomasDownAt = 0L
    /**
     * A window added while Thomas's own was up lies over it, and would draw the snow over him: his is put up again on top,
     * and the one it was ([oldThomas]) goes once the new one has drawn him. [above]: the windows added since his was last
     * put on top. It is put up again only while it stands still and one of them is still up: not for the band that comes
     * for a step and goes after it, and not while the one it was is still waiting to go.
     */
    private var oldThomas: Pane? = null
    private val above: EnumSet<Win> = EnumSet.noneOf(Win::class.java)
    /** The frames Thomas's own windows have drawn, all told: what his window's steps count by ([HolidayLayerRules.Steps]). */
    private var thomasFrames = 0
    /** The times his own window was moved (Android's `updateViewLayout`), for the debug line and the tests. */
    private var thomasMoves = 0
    private var frameAt = 0L
    /** When the next frame is due by its rate ([HolidayLayerRules.nextDue]), in ns; 0: none. */
    private var due = 0L
    /** The frames a second the next frame was asked for at; 0: none is asked for. */
    private var asked = 0
    private var inFrame = false
    /** The frames a second last decided, for the debug line. */
    private var fps = 0
    private var tickEvery = Long.MAX_VALUE

    fun start() {
        if (started) return
        started = true
        scope.launch { HolidayChoices.state.collect { decide() } }
        // "Display over other apps" given or taken back in Android's settings, as Setup and the item observe it: asked again.
        scope.launch { Setup.state.map { Access.OVERLAY in it.access }.distinctUntilChanged().collect { granted = null; decide() } }
        // The Holiday item taken out of the layout (or put back): what it ran ends at once, whatever the bar says next.
        scope.launch { Store.config.map { c -> c.items.any { it.type == HolidayItem.type } }.distinctUntilChanged().collect { decide() } }
        scope.launch { HolidayRun.staged.collect { staged = it; decide() } }
        scope.launch { HolidayRun.sweep.collect { field?.sweep(); apply() } }
        main.post(tick)
    }

    fun stop() {
        if (!started) return
        started = false
        main.removeCallbacks(tick)
        main.removeCallbacks(regrounded)
        main.removeCallbacks(again)
        frames(0)
        for (w in WINS) takeDown(w)
        drop()
        paneContext = null
        wm = null
    }

    /**
     * What a look at the bar found: [facts] for [HolidayRules.layerShows], whether an app's window lies against the bar
     * (the lights fade out for it), and where the Holiday item is drawn on the screen. With [measure] (a look by
     * `BarController.check`) the window metrics are read again (the ground, the status bar, the display's refresh) and
     * Android is asked whether the access is given, only while something may show; a strip coming or going reads neither.
     */
    fun update(facts: HolidayRules.LayerFacts, appAgainstBar: Boolean, itemAt: Rect?, measure: Boolean) {
        this.facts = facts
        this.appAgainstBar = appAgainstBar
        this.itemAt = itemAt
        decide(measure)
    }

    /** The bar left the screen: every window goes, and what runs waits as it is. */
    fun hide() {
        facts = facts?.copy(stripOnView = false)
        decide()
    }

    /** Thomas's own window is up: the one of the layer's that Android lists, since it takes touches. */
    val thomasUp: Boolean get() = panes[Win.THOMAS] != null || oldThomas != null

    /**
     * The places Thomas's own window was put at lately, newest first, while it is up and for [THOMAS_LISTED_MS] after it
     * went (none after that): what tells it apart in the window list ([HolidayGeometry.thomasListed]), whose box for it
     * can be a frame or two behind, and which can still list it a moment after it went.
     */
    fun thomasPlaced(): List<Box> {
        if (!thomasUp && SystemClock.uptimeMillis() - thomasDownAt > THOMAS_LISTED_MS) return emptyList()
        return List(placedCount) { n ->
            val i = Math.floorMod(placedNext - 1 - n, PLACED) * 4
            Box(placedAt[i], placedAt[i + 1], placedAt[i + 2], placedAt[i + 3])
        }
    }

    /**
     * A click on Thomas (his window's, or a debug build's `holiday poke`): what he did ([Visit.poke]), or null while it does
     * nothing (no visit, the layer hidden, or he isn't [Visit.pokeable]). The frames follow at once.
     */
    fun poke(): Poke? {
        if (!started || !shows || !access) return null
        val did = visit?.poke() ?: return null
        apply()
        return did
    }

    /** `debug holiday poke`: a click on Thomas, and what he did (`turn`, `jump`, `shovel`) or `nothing: why`. */
    fun pokeSaid(): String {
        val v = visit
        val why = when {
            !started -> "not started"
            v == null -> "no visit"
            !shows -> "hidden"
            !access -> "no access"
            else -> v.whyNot
        }
        if (why != null) return "nothing: $why"
        return poke()?.name?.lowercase() ?: "nothing"
    }

    /**
     * `debug holiday-layer`: what is up and what runs, in numbers; for Thomas's own window its place, its step and how
     * often it was moved. Nothing of the screen but its size.
     */
    fun dump(): String {
        val g = geo
        val f = field
        val own = panes[Win.THOMAS]?.params?.let { "[${it.x},${it.y}][${it.x + it.width},${it.y + it.height}]" } ?: "down"
        val step = if (scene.steps.placed) scene.steps.phase.name.lowercase() else "none"
        return "holiday-layer: windows=${panes.keys.joinToString(",") { it.name.lowercase() }} fps=$fps hz=${hz.roundToInt()} " +
            "tick=${tickEvery / 1000}s shows=$shows access=$access season=$season wants=$wants ground=${g?.groundY} top=${g?.top} side=${g?.side} " +
            "snow=${f?.let { "flakes=${it.flakes.size} falling=${it.falling} drift=${it.hasDrift}" } ?: "none"} " +
            "visit=${visitSaid()} thomas=$own step=$step moves=$thomasMoves " +
            "pokeable=${visit?.pokeable == true} " +
            "snowman=${snowmanSaid()} lights=${strand?.let { "${(lightsAlpha * 100).roundToInt()}%" } ?: "none"} " +
            "confetti=${confetti?.bits?.size ?: "none"} staged=${staged ?: "none"}"
    }

    /** The visit in the debug line: Thomas's pose, the act on, and whether Santa is on his way; or none. */
    private fun visitSaid(): String {
        val v = visit ?: return "none"
        return "${v.elf.pose.name.lowercase()} act=${v.act?.name?.lowercase() ?: "none"} home=${v.goingHome}"
    }

    /** The snowman in the debug line: none, building, or standing with how far it has melted. */
    private fun snowmanSaid(): String {
        val sm = visit?.snowman ?: snowman ?: return "none"
        return when {
            sm.gone -> "none"
            sm.standing -> "standing ${(sm.melt * 100).roundToInt()}%"
            else -> "building"
        }
    }

    // ---- deciding, off the frames

    /**
     * What the choices, the facts and the season ask for now: which effects run, whether the layer shows, and what is made
     * or let go. Runs on a look at the bar, a change of the choices, the access or the layout, a staged look, and the tick.
     */
    private fun decide(measure: Boolean = false) {
        if (!started) return
        var c = HolidayChoices.state.value
        val hasItem = Store.config.value.items.any { it.type == HolidayItem.type }
        val local = HolidayRules.local(Now.wall())
        season = HolidayRules.inSeason(local)
        wants = HolidayLayerRules.wants(c, hasItem, season)
        // Out of the season, or with the item gone, every effect stops at once.
        if (!hasItem || !season) drop()
        val f = facts?.copy(inSeason = season)
        shows = f != null && HolidayRules.layerShows(f)
        lightsShow = f != null && HolidayRules.lightsShow(f, appAgainstBar)
        // Hidden, the lights come back fading in, and confetti that was flying is over: nothing is saved up for later.
        if (!shows) { lightsAlpha = 0f; confetti = null }
        // Holiday cheer's own Allow, pressed with every effect off, waits for the access to be read.
        val allowed = c.asked && hasItem && season
        if (shows && (wants.any || alive() || allowed)) {
            if (measure || geo == null) measure()
            if (measure || granted == null) {
                granted = Accesses.granted(context, Access.OVERLAY)
                if (c.asked) {
                    HolidayChoices.update { HolidayRules.afterAllow(it, granted == true) }
                    c = HolidayChoices.state.value
                    wants = HolidayLayerRules.wants(c, hasItem, season)
                }
            }
            access = granted == true && SystemClock.uptimeMillis() - refusedAt >= RETRY_MS
        }
        follow(c)
        schedule(HolidayLayerRules.tickMs(wants, shows, local))
        apply()
    }

    /** Makes what the choices ask for and isn't there yet, while it can be shown; lets go of what they no longer ask for. */
    private fun follow(c: HolidayChoices.State) {
        val g = geo
        val s = screen
        val canMake = shows && access && g != null && s != null
        val fl = field
        if (wants.sides) {
            val made = fl ?: if (canMake) {
                SnowField(s!!.width().toFloat(), (s.bottom - g!!.top).toFloat(), g.side.toFloat(), density, random)
                    .apply { ground((g.groundY - g.top).toFloat()) }.also { field = it }
            } else null
            made?.apply { falling = true; settle = c.settle; amount(amountOf(c.amount)) }
        } else if (fl != null) {
            // Stopped: the last flakes fall, and the drift melts (over twenty minutes, quickly with Settle off).
            fl.falling = false
            fl.settle = c.settle
        }

        if (visit != null && !wants.elf) sendHome(timeUp = false)
        if (visit == null && wants.elf && canMake && !visitOver()) {
            visit = Visit(s.width().toFloat(), (s.bottom - g.top).toFloat(), g.side.toFloat(), density, random).apply {
                ground((g.groundY - g.top).toFloat())
                // One that stands from an earlier visit is his: he builds no second one beside it.
                snowman = this@HolidayLayer.snowman?.takeIf { !it.gone }
                drift = field
            }
            snowman = null
        }
        visit?.let { v ->
            if (v.tricks.deer != c.deer || v.tricks.shovel != c.shovel || v.tricks.snowman != c.snowman) {
                v.tricks = Tricks(c.deer, c.shovel, c.snowman)
            }
        }

        if (wants.lights && canMake && (strand == null || strandColors != c.lightColors)) {
            strand = LightsStrand(g!!.lights.width().toFloat(), density, paletteOf(c.lightColors), random)
            strandColors = c.lightColors
        }
        if (!wants.confetti) confetti = null

        when (staged) {
            "drift" -> field?.let { it.fill(); staged = null }
            "nap" -> visit?.let { it.elf.napNow(); staged = null }
            "midnight" -> if (canMake) { burst(); staged = null }
            "deer" -> visit?.let { it.stage(Act.DEER); staged = null }
            "snowman" -> visit?.let { it.stage(Act.SNOWMAN); staged = null }
            "santa" -> visit?.let { it.stage(Act.SANTA); staged = null }
            // A stretch of drift deep enough to shovel: the whole drift, as `drift` has it.
            "shovel" -> {
                val v = visit
                val fl = field
                if (v != null && fl != null) {
                    fl.fill()
                    v.drift = fl
                    v.stage(Act.SHOVEL)
                    staged = null
                }
            }
        }
    }

    /**
     * Thomas's visit is over ([timeUp]) or he was switched off: while the layer shows, Santa's sleigh comes for him
     * (acts.md, "When a visit ends"), and a visit whose time ran out turns him off once the sleigh has gone ([step]). While
     * it doesn't show nobody would see Santa come, and the visit is let go at once, as in 2.4; a snowman it built stays. A
     * sleigh already on its way finishes the pickup, hidden or not: hidden, it waits as it is, and comes back as it was.
     */
    private fun sendHome(timeUp: Boolean) {
        val v = visit
        if (v == null) {
            if (timeUp) HolidayRun.elfLeft()
            return
        }
        if (v.goingHome) return
        if (shows && access) {
            v.goHome()
            HolidayRun.going(v.goingHome)
            return
        }
        letGo(v)
        if (timeUp) HolidayRun.elfLeft()
    }

    /**
     * The visit is over and gone; a snowman it built stands on by itself. One still in the making stays as built, as when
     * Santa comes for him during the build ([Snowman.leave]).
     */
    private fun letGo(v: Visit) {
        v.snowman?.takeIf { !it.gone && (it.built || it.leave()) }?.let { sm ->
            sm.drift = field
            snowman = sm
        }
        visit = null
        HolidayRun.going(false)
    }

    private fun visitOver() = HolidayRun.elfUntil.value?.let { HolidayRun.clock() >= it } == true

    /** Confetti from the Holiday item's place in the bar, or the bar's middle while it isn't drawn. */
    private fun burst() {
        val g = geo ?: return
        val s = screen ?: return
        val at = itemAt
        val x = (at?.exactCenterX() ?: (s.left + s.width() / 2f)) - s.left
        val y = (at?.exactCenterY() ?: (s.top + g.top) / 2f) - g.top
        confetti = Confetti(x, y, g.confetti.width().toFloat(), g.confetti.height().toFloat(), random, density)
    }

    private fun alive() = field != null || visit != null || snowman != null || strand != null || confetti != null

    /** Everything that runs goes: no flake, no Thomas, no snowman, no lights, no confetti. */
    private fun drop() {
        field = null
        visit = null
        snowman = null
        HolidayRun.going(false)
        strand = null
        strandColors = null
        lightsAlpha = 0f
        confetti = null
        HolidayRun.hasDrift = false
    }

    /**
     * The window metrics, as `BarController.check` reads them: the screen, the status bar's height and the
     * `navigationBars` inset that shows, and the display's refresh. A ground that moved moves the drift (it falls away and
     * settles anew) and Thomas (he drops or hops to it); another screen (its size, its density, the status bar) lets
     * everything go, to start anew.
     */
    private fun measure() {
        val m = runCatching { metricsWm.currentWindowMetrics }.getOrNull() ?: return
        val insets = m.windowInsets
        val s = m.bounds.box()
        val d = context.resources.displayMetrics.density
        val next = HolidayGeometry.of(s, insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top,
            insets.getInsets(WindowInsets.Type.navigationBars()).bottom, d)
        val before = geo
        geo = next
        if (before == null || s != screen || d != density || next.top != before.top) {
            if (before != null) drop()
            screen = s
            density = d
        } else if (next.groundY != before.groundY) {
            val ground = (next.groundY - next.top).toFloat()
            field?.ground(ground)
            visit?.ground(ground)
            snowman?.ground(ground)
        }
        hz = runCatching { context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate }
            .getOrNull()?.takeIf { it >= 1f } ?: 60f
    }

    // ---- the windows

    /**
     * Which windows are up for what runs now, placed; then the frames for it. An add that fails takes every window down.
     * Runs for every frame: it fills in the one [scene] and [up] there are, and makes nothing.
     */
    private fun apply() {
        if (!started) return
        val g = geo
        val inOthers = scene.elfInOthers
        for (w in WINS) frameCounts[w.ordinal] = panes[w]?.frames ?: 0
        // Whether the windows that had him in the last frame have drawn him since: a step of his own waits for it.
        drawnSince()
        val handed = g == null || HolidayLayerRules.handed(scene, g, up, drawn)
        fill(handed)
        // Handed back from his own window to the ones he is in: from now on each counts once it has drawn again.
        if (!inOthers && scene.elfInOthers) {
            handBack.back(frameCounts)
            drawnSince()
        }
        if (g == null) up.clear() else {
            HolidayLayerRules.up(scene, g, up)
            // Leaving his own window, Thomas stays in it until the ones that have him now have drawn since.
            if (Win.THOMAS !in up && Win.THOMAS in panes && HolidayLayerRules.lingers(scene, g, up, drawn)) up.add(Win.THOMAS)
        }
        // What comes is up before what goes leaves, so no frame shows neither. Thomas's own comes last ([WINS]' order).
        if (g != null) for (w in WINS) if (w in up && !place(w, g, Win.LIGHTS in up)) { refused(); return }
        for (w in WINS) if (w !in up) takeDown(w)
        // The window his own was put up again over has drawn him: the old one goes.
        if (panes[Win.THOMAS]?.drew != false) oldThomas?.let { gone(it); oldThomas = null }
        for (w in WINS) panes[w]?.invalidate()
        oldThomas?.invalidate()
        panes[Win.THOMAS]?.hand(visit?.pokeable == true)
        fps = if (g == null) 0 else HolidayLayerRules.fps(scene)
        frames(fps)
    }

    /**
     * The windows that have drawn since Thomas was last handed to them ([handBack]), from their frames so far
     * ([frameCounts]): [drawn].
     */
    private fun drawnSince() {
        drawn.clear()
        for (w in WINS) if (w != Win.THOMAS && handBack.drawnSince(w, frameCounts[w.ordinal])) drawn.add(w)
    }

    /**
     * [scene] as things stand now; and whether Santa is on his way, for the menu. [handed]: the windows Thomas was in have
     * drawn him since he was handed to them, for his own window's steps.
     */
    private fun fill(handed: Boolean) {
        val s = scene
        val g = geo
        val sc = screen
        val v = visit
        val target = lightsTarget()
        s.access = access
        s.shows = shows
        // First: the sides start under the lights while they are up, and the snow is placed by that.
        s.lights = strand != null && (lightsAlpha > 0f || target > 0f)
        s.lightsFading = strand != null && lightsAlpha != target
        HolidayLayerRules.snow(s, field, g, sc?.left ?: 0)
        HolidayLayerRules.acts(s, v, snowman, g, sc?.left ?: 0)
        HolidayLayerRules.thomas(s, v, g?.takeIf { sc != null }, sc?.left ?: 0, thomasFrames, handed)
        s.confetti = confetti?.done == false
        HolidayRun.going(v?.goingHome == true)
    }

    private fun lightsTarget() = if (wants.lights && lightsShow && strand != null) 1f else 0f

    /** [w] up at its place: added, or moved and sized where it changed. False: Android doesn't allow it, or refused it. */
    private fun place(w: Win, g: HolidayGeometry.Windows, lightsUp: Boolean): Boolean {
        val s = scene
        // Thomas's own window stands where its steps put it ([Scene.steps]); lingering after he left the ground, where it was.
        val mine = w == Win.THOMAS
        if (mine && !s.own) return true
        // Put up again over one added after it that is still up: the one it was shows him until this one has drawn. Only
        // while it stands still (the band that came for a step goes once he is back), and not while one it was still
        // waits to go: then at the next frame that can.
        if (mine && oldThomas == null && s.steps.phase == Steps.Phase.STILL && coveredBy()) {
            panes.remove(Win.THOMAS)?.let { oldThomas = it }
        }
        val box = if (mine) null else HolidayLayerRules.boxOf(w, g, lightsUp)
        val left = box?.left ?: s.ownLeft
        val top = box?.top ?: s.ownTop
        val right = box?.right ?: s.ownRight
        val bottom = box?.bottom ?: s.ownBottom
        if (right <= left || bottom <= top) { takeDown(w); return true }
        panes[w]?.let { pane ->
            // Moved or resized by a pixel or more: Android is told; else nothing.
            if (pane.at(left, top, right, bottom, g)) {
                runCatching { pane.manager.updateViewLayout(pane, pane.params) }
                if (mine) {
                    thomasMoves++
                    placed(left, top, right, bottom)
                }
            }
            return true
        }
        // About to add: asked again, as Android has it now.
        if (!Accesses.granted(context, Access.OVERLAY)) return false
        val manager = windowManager() ?: return false
        val pane = Pane(paneContext ?: context, manager, w).also { it.at(left, top, right, bottom, g) }
        try {
            manager.addView(pane, pane.params)
        } catch (e: RuntimeException) {
            // The access taken back, or the window context gone: no window, no crash, and nothing of the exception's detail.
            // The next add makes a new window context; the windows that are up go through the one they came by.
            Log.w(tag, "holiday: a window was refused (${w.name.lowercase()})")
            refusedAt = SystemClock.uptimeMillis()
            paneContext = null
            wm = null
            return false
        }
        panes[w] = pane
        handBack.added(w)
        if (mine) {
            if (oldThomas == null) placedCount = 0
            above.clear()
            placed(left, top, right, bottom)
        } else if (panes[Win.THOMAS] != null || oldThomas != null) above.add(w)
        return true
    }

    /** A window added after Thomas's own lies over it and is up this frame ([above], [up]). */
    private fun coveredBy(): Boolean {
        for (w in WINS) if (w != Win.THOMAS && w in above && w in up) return true
        return false
    }

    /** Thomas's own window was put at [left], [top], [right], [bottom]: kept among the last [PLACED] ([thomasPlaced]). */
    private fun placed(left: Int, top: Int, right: Int, bottom: Int) {
        val i = placedNext * 4
        placedAt[i] = left
        placedAt[i + 1] = top
        placedAt[i + 2] = right
        placedAt[i + 3] = bottom
        placedNext = (placedNext + 1) % PLACED
        placedCount = min(PLACED, placedCount + 1)
    }

    /** The window context for app overlays on the default display, made once; the application's own where none can be made. */
    private fun windowManager(): WindowManager? {
        wm?.let { return it }
        val made = runCatching {
            val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
            display?.let { context.createWindowContext(it, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null) }
        }.getOrNull() ?: context.applicationContext
        paneContext = made
        return made.getSystemService(WindowManager::class.java).also { wm = it }
    }

    private fun takeDown(w: Win) {
        if (w == Win.THOMAS) {
            oldThomas?.let { gone(it); oldThomas = null }
            above.clear()
            // The next window of his is put up anew, where he is then.
            scene.steps.gone()
        } else above.remove(w)
        val pane = panes.remove(w) ?: return
        gone(pane)
    }

    private fun gone(pane: Pane) {
        runCatching { pane.manager.removeViewImmediate(pane) }
        if (pane.win == Win.THOMAS && !thomasUp) thomasDownAt = SystemClock.uptimeMillis()
    }

    /**
     * Android didn't allow a window, or refused one: every window goes, nothing is drawn, and the access counts as not
     * given until Android says it is again. Setup's state is asked again, so the menu says what is missing.
     */
    private fun refused() {
        access = false
        for (w in WINS) takeDown(w)
        fps = 0
        frames(0)
        HolidayItem.askAccess()
    }

    /**
     * A window of the layer's: it draws what runs, each at its offset from the effects' frame. Thomas's own ([Win.THOMAS])
     * draws him alone, takes a click on him ([PokeGesture]) and shows a hand while a click would do something; the others
     * take no touch. None is for a screen reader: they are decoration that moves all the time.
     */
    @SuppressLint("ViewConstructor")
    private inner class Pane(context: Context, val manager: WindowManager, val win: Win) : View(context) {
        val params = WindowManager.LayoutParams().apply {
            type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            format = PixelFormat.TRANSLUCENT
            flags = (if (win.touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
            alpha = OPACITY
            gravity = Gravity.TOP or Gravity.LEFT
            // Exactly where it is put, the bars' insets or not: the confetti falls past the taskbar's.
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setTitle(win.title)
        }
        private var dx = 0f
        private var dy = 0f
        /** The frames it has drawn since it was added ([drew]: one at least), for Thomas's hand-over between windows. */
        var frames = 0
            private set
        val drew: Boolean get() = frames > 0
        private val gesture = if (win.touchable) {
            val vc = ViewConfiguration.get(context)
            PokeGesture(vc.scaledTouchSlop.toFloat(), ViewConfiguration.getLongPressTimeout().toLong())
        } else null
        private val handIcon = if (win.touchable) PointerIcon.getSystemIcon(context, PointerIcon.TYPE_HAND) else null
        private var handShown = false

        init {
            // New insets (the taskbar hidden or shown): the ground is read again.
            setOnApplyWindowInsetsListener { _, insets -> main.removeCallbacks(regrounded); main.post(regrounded); insets }
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        /** Put from [left], [top] to [right], [bottom] (screen px); whether its place or size changed. */
        fun at(left: Int, top: Int, right: Int, bottom: Int, g: HolidayGeometry.Windows): Boolean {
            dx = (g.confetti.left - left).toFloat()
            dy = (g.top - top).toFloat()
            val changed = params.x != left || params.y != top || params.width != right - left || params.height != bottom - top
            params.x = left
            params.y = top
            params.width = right - left
            params.height = bottom - top
            return changed
        }

        override fun onDraw(c: Canvas) {
            frames++
            val v = visit
            val flying = confetti?.takeIf { !it.done }
            if (win == Win.THOMAS) {
                thomasFrames++
                // About to move, or moving: nothing, so that he is never drawn where the window was ([Steps]). The windows
                // he is in draw him meanwhile, and all that is in front of him.
                if (!scene.steps.draws) return
                // Him, and what the board draws in front of him, over the windows that draw what is behind him.
                v?.elf?.let { HolidayPaint.elf(c, it, dx, dy) }
                HolidayPaint.front(c, v, snowman, dx, dy)
                flying?.let { HolidayPaint.confetti(c, it, dx, dy) }
                return
            }
            field?.let { HolidayPaint.snow(c, it, dx, dy) }
            // The lights' own frame is their window's, which the confetti's shares.
            if (win == Win.LIGHTS || win == Win.CONFETTI) strand?.let { HolidayPaint.lights(c, it, lightsAlpha) }
            val own = panes[Win.THOMAS]?.params
            if (scene.elfInOthers || own == null) {
                HolidayPaint.acts(c, v, snowman, dx, dy)
                if (win == Win.CONFETTI) flying?.let { HolidayPaint.confetti(c, it, dx, dy) }
                return
            }
            // His own window has him: what is behind him is drawn here, and what is in front of him here only outside it.
            HolidayPaint.acts(c, v, snowman, dx, dy, elf = false, front = false)
            c.save()
            val x = (own.x - params.x).toFloat()
            val y = (own.y - params.y).toFloat()
            c.clipOutRect(x, y, x + own.width, y + own.height)
            HolidayPaint.front(c, v, snowman, dx, dy)
            if (win == Win.CONFETTI) flying?.let { HolidayPaint.confetti(c, it, dx, dy) }
            c.restore()
        }

        /** The hand over Thomas while a click would do something ([on]), else the pointer as it is: set as it changes. */
        fun hand(on: Boolean) {
            if (handIcon == null || on == handShown) return
            handShown = on
            pointerIcon = if (on) handIcon else null
        }

        override fun onResolvePointerIcon(event: MotionEvent, pointerIndex: Int): PointerIcon? =
            if (handShown) handIcon else super.onResolvePointerIcon(event, pointerIndex)

        /**
         * A press on Thomas's own window: a click (a mouse's or a finger's, [PokeGesture]) pokes him; anything else does
         * nothing. Every press is the window's: none passes on to what is under it.
         */
        override fun onTouchEvent(ev: MotionEvent): Boolean {
            val g = gesture ?: return false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    g.down(ev.rawX, ev.rawY, ev.eventTime, ev.buttonState and (MotionEvent.BUTTON_SECONDARY or MotionEvent.BUTTON_TERTIARY) == 0)
                MotionEvent.ACTION_MOVE -> g.move(ev.rawX, ev.rawY, ev.eventTime)
                MotionEvent.ACTION_UP -> if (g.up(ev.rawX, ev.rawY, ev.eventTime)) performClick()
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> g.cancel()
            }
            return true
        }

        override fun performClick(): Boolean {
            super.performClick()
            poke()
            return true
        }
    }

    // ---- the frames and the tick

    private val frame = Choreographer.FrameCallback { nanos -> onFrame(nanos) }

    /**
     * Frames at [rate] a second from now on; 0: none. From a frame the next is asked for to land on the display's refresh
     * that keeps the rate, whatever the display's ([HolidayLayerRules.nextDue], [HolidayLayerRules.askIn]); a faster rate
     * than the one asked for asks at once.
     */
    private fun frames(rate: Int) {
        if (rate <= 0) {
            if (asked > 0) choreographer.removeFrameCallback(frame)
            asked = 0
            frameAt = 0L
            due = 0L
            return
        }
        if (asked >= rate) return
        if (asked > 0) choreographer.removeFrameCallback(frame)
        val delay = if (inFrame) {
            due = HolidayLayerRules.nextDue(due, frameAt, rate)
            HolidayLayerRules.askIn(due, monotonicNanos(), hz)
        } else 0L
        choreographer.postFrameCallbackDelayed(frame, delay)
        asked = rate
    }

    /**
     * Now on the frames' clock: CLOCK_MONOTONIC, as Choreographer's frame times are (and a test's looper clock, which
     * `System.nanoTime` in the app's code is not). Before Android 15 in whole milliseconds, which the delay is anyway.
     */
    private fun monotonicNanos(): Long =
        if (Build.VERSION.SDK_INT >= 35) SystemClock.uptimeNanos() else SystemClock.uptimeMillis() * 1_000_000L

    private fun onFrame(nanos: Long) {
        asked = 0
        if (!started) return
        val dt = if (frameAt == 0L) 0f else (nanos - frameAt) / 1e9f
        frameAt = nanos
        step(dt)
        inFrame = true
        try { apply() } finally { inFrame = false }
    }

    /** Everything that runs moves on by [dt] seconds; what has nothing left to show is let go. */
    private fun step(dt: Float) {
        field?.let { f ->
            f.step(dt)
            HolidayRun.hasDrift = f.hasDrift
            if (f.idle) { field = null; HolidayRun.hasDrift = false }
        }
        visit?.let { v ->
            v.drift = field
            v.snowFalling = field?.falling == true
            v.step(dt)
            if (v.gone) {
                letGo(v)
                // The visit's time ran out: he is off now, with Santa. Switched on again meanwhile, he comes back in.
                if (HolidayChoices.state.value.elf && visitOver()) HolidayRun.elfLeft() else main.post(again)
            }
        }
        // A snowman of an earlier visit melts while it is drawn (frames run only then), Thomas being gone.
        snowman?.let { sm ->
            sm.drift = field
            sm.step(dt, melting = true)
            if (sm.gone) snowman = null
        }
        val target = lightsTarget()
        if (lightsAlpha < target) lightsAlpha = min(target, lightsAlpha + dt / FADE_S)
        else if (lightsAlpha > target) lightsAlpha = max(target, lightsAlpha - dt / FADE_S)
        strand?.step(dt)
        if (strand != null && !wants.lights && lightsAlpha <= 0f) { strand = null; strandColors = null }
        confetti?.let { k -> k.step(dt); if (k.done) confetti = null }
    }

    private val again = Runnable { decide() }
    /** New insets on a window of the layer's (the taskbar hidden or shown): the ground is read again, and nothing else. */
    private val regrounded = Runnable { if (started && geo != null) { measure(); decide() } }

    private val tick = Runnable { tick() }

    /** The tick within [every] ms: one asked for later than that is asked for again. */
    private fun schedule(every: Long) {
        if (every >= tickEvery) return
        main.removeCallbacks(tick)
        main.postDelayed(tick, delayOf(every))
        tickEvery = every
    }

    /** Once a second on the second (just after the Ticker's, so the year turns in the bar and the confetti together); else [every]. */
    private fun delayOf(every: Long) = if (every <= 1_000L) 1_000L - Math.floorMod(Now.wall(), 1_000L) + TICK_AFTER_MS else every

    /**
     * The snow's time and Thomas's visit, which run on while the layer is hidden; the season's first and last day; and
     * midnight on New Year's Eve, which fires only if the layer shows at that moment ([ConfettiRules.fires]). Then the
     * next, as [HolidayLayerRules.tickMs] says.
     */
    private fun tick() {
        if (!started) return
        main.removeCallbacks(tick)
        val now = HolidayRun.clock()
        val c = HolidayChoices.state.value
        if (c.sides && HolidayRun.sidesUntil.value?.let { now >= it } == true) HolidayRun.sidesExpired()
        if (c.elf && visitOver()) { sendHome(timeUp = true); apply() }
        val local = HolidayRules.local(Now.wall())
        val prev = lastLocal
        lastLocal = local
        if (HolidayRules.inSeason(local) != season) decide()
        if (prev != null && wants.confetti && ConfettiRules.fires(prev, local, shows && access)) {
            burst()
            // The bar says the new year in the same moment.
            Ticker.refresh(HolidayItem.type)
            apply()
        }
        tickEvery = HolidayLayerRules.tickMs(wants, shows, local)
        main.postDelayed(tick, delayOf(tickEvery))
    }

    private companion object {
        /** The windows' opacity: Android lets a touch through an untrusted overlay at this or below. */
        const val OPACITY = 0.8f
        /** The lights fade out and in over 300 ms. */
        const val FADE_S = 0.3f
        /** After a refused add, this long before the next. */
        const val RETRY_MS = 5_000L
        /** The tick once a second comes this long after the second (the Ticker's 5 ms after it). */
        const val TICK_AFTER_MS = 10L
        /** The windows, in their order, for the frames' loops (which make no iterator). */
        val WINS = Win.entries.toTypedArray()
        /** How many of the last places of Thomas's own window are kept for the window list ([thomasPlaced]). */
        const val PLACED = 16
        /** How long after Thomas's own window went the window list may still show it, in ms. */
        const val THOMAS_LISTED_MS = 3_000L

        fun amountOf(a: HolidayChoices.Amount) = when (a) {
            HolidayChoices.Amount.LIGHT -> SnowField.Amount.LIGHT
            HolidayChoices.Amount.STEADY -> SnowField.Amount.STEADY
            HolidayChoices.Amount.HEAVY -> SnowField.Amount.HEAVY
        }

        fun paletteOf(l: HolidayChoices.Lights) = when (l) {
            HolidayChoices.Lights.CLASSIC -> LightsStrand.CLASSIC
            HolidayChoices.Lights.WARM -> LightsStrand.WARM
            HolidayChoices.Lights.MINT -> LightsStrand.MINT
        }
    }
}

/**
 * What the holiday layer decides, as plain facts ([HolidayLayer] carries it out; `HolidayLayerRulesTest`): which effects
 * the choices ask for, which windows are up for what runs, how many frames a second they are drawn at and when each is
 * asked for, how often the layer's tick runs, and whether a strip has snow in it.
 */
internal object HolidayLayerRules {
    /**
     * The layer's windows, by their titles (docs/design/2.4/holiday.md, "Windows"). Every one takes no touch but Thomas's
     * own (2.5.1, [touchable]): it takes a click on him, and passes no touch on. Last, so that it is added after the others
     * and lies over them.
     */
    enum class Win(val title: String, val touchable: Boolean = false) {
        LEFT("BentoBar snow left"),
        RIGHT("BentoBar snow right"),
        GROUND("BentoBar snow ground"),
        LIGHTS("BentoBar lights"),
        CONFETTI("BentoBar confetti"),
        THOMAS("BentoBar Thomas", touchable = true),
    }

    /** The effects over the screen the choices ask for. Snow in the bar is the strip's own and needs no window. */
    data class Wants(val sides: Boolean = false, val elf: Boolean = false, val lights: Boolean = false, val confetti: Boolean = false) {
        val any: Boolean get() = sides || elf || lights || confetti
    }

    /**
     * The choices [c] as effects: none without a Holiday item in the layout (confetti is on from the start, and bursts
     * from the item) or outside the season.
     */
    fun wants(c: HolidayChoices.State, hasItem: Boolean, inSeason: Boolean): Wants =
        if (!hasItem || !inSeason) Wants() else Wants(c.sides, c.elf, c.lights, c.confetti)

    /**
     * What runs, as the windows see it ([up], [fps]). The layer keeps one and fills it in again for every frame, so a frame
     * makes no object. [access]: "Display over other apps" is given; [shows]: [HolidayRules.layerShows]. [snowing]: snow
     * falls or flakes are still in flight, whether or not one has reached a window yet; [snowLeft], [snowRight],
     * [snowGround]: a flake or a puff of snow is in that window now ([snow], and the acts' puffs and clumps, [acts]);
     * [puffs]: snow thrown off the drift flies; [drift]: the drift stands; [elf]: Thomas is there, his box on the screen
     * from [elfLeft] to [elfBottom] ([thomas]); [lights]: the strand is drawn (fading counts); [confetti]: it flies.
     *
     * Thomas's acts (docs/design/2.5/acts.md) add their characters, each a box on the screen ([actor]: the reindeer, the
     * sleigh, its two reindeer and its reins, the snowman, a snowball): [actors] of them now. [moving]: something of the
     * visit moves (Thomas up and about, the reindeer, the sleigh, the shovel's clumps, puffs); a standing snowman doesn't.
     *
     * Thomas's own window (2.5.1, [own]): while a click on him can do something he is drawn in a window of his own, from
     * [ownLeft] to [ownBottom] on the screen, which takes a click; [ownShown]: it has shown him and stands still, so the
     * others no longer draw him ([elfInOthers]). It moves in steps after him ([steps], 2.5.2), and the others have him for
     * each step.
     */
    class Scene {
        private val boxes = IntArray(MOST_ACTORS * 4)
        /** How many actors' boxes this frame has. */
        var actors = 0
            private set
        var moving = false

        /** No actor this frame (yet). */
        fun noActors() {
            actors = 0
        }

        /** An actor drawn in the box from [left], [top] to [right], [bottom] on the screen; past [MOST_ACTORS], none. */
        fun actor(left: Int, top: Int, right: Int, bottom: Int) {
            if (actors >= MOST_ACTORS) return
            val i = actors * 4
            boxes[i] = left
            boxes[i + 1] = top
            boxes[i + 2] = right
            boxes[i + 3] = bottom
            actors++
        }

        /** An actor overlaps [b], as `Box.intersects` has it. */
        fun actorIn(b: Box): Boolean {
            for (a in 0 until actors) {
                val i = a * 4
                if (boxes[i] < b.right && b.left < boxes[i + 2] && boxes[i + 1] < b.bottom && b.top < boxes[i + 3]) return true
            }
            return false
        }

        var access = false
        var shows = false
        var snowing = false
        var snowLeft = false
        var snowRight = false
        var snowGround = false
        var puffs = false
        var drift = false
        var elf = false
            private set
        var elfLeft = 0
            private set
        var elfTop = 0
            private set
        var elfRight = 0
            private set
        var elfBottom = 0
            private set
        var elfNapping = false
        var lights = false
        var lightsFading = false
        var confetti = false

        /** Thomas is in [box] on the screen; null: he isn't there. */
        fun thomas(box: Box?) {
            if (box == null) elf = false else thomas(box.left, box.top, box.right, box.bottom)
        }

        /** Thomas is in the box from [left], [top] to [right], [bottom] on the screen. */
        fun thomas(left: Int, top: Int, right: Int, bottom: Int) {
            elf = true
            elfLeft = left
            elfTop = top
            elfRight = right
            elfBottom = bottom
        }

        /** Thomas overlaps [b], as `Box.intersects` has it. */
        fun thomasIn(b: Box): Boolean = elf && elfLeft < b.right && b.left < elfRight && elfTop < b.bottom && b.top < elfBottom

        /** Thomas is in his own window ([Win.THOMAS]) this frame. */
        var own = false
            private set
        var ownLeft = 0
            private set
        var ownTop = 0
            private set
        var ownRight = 0
            private set
        var ownBottom = 0
            private set
        /**
         * His own window has shown him and stands still ([Steps.shown]): the windows he overlaps no longer draw him. Until
         * then, and while it steps, they do, so he never blinks out.
         */
        var ownShown = false

        /** Where his own window stands, and its steps after him (2.5.2): kept from frame to frame, as the window is. */
        val steps = Steps()

        /** Thomas's own window is from [left], [top] to [right], [bottom] on the screen; one with no room is none. */
        fun own(left: Int, top: Int, right: Int, bottom: Int) {
            own = right > left && bottom > top
            ownLeft = left
            ownTop = top
            ownRight = right
            ownBottom = bottom
        }

        /** Thomas has no window of his own this frame. */
        fun noOwn() {
            own = false
        }

        /** Thomas is drawn by the windows he overlaps, as before 2.5.1: not while his own window has him and has shown him. */
        val elfInOthers: Boolean get() = elf && !(own && ownShown)
    }

    /** Thomas's box above (and below) his feet while he jumps: the most of a jump, so the window needn't move for it. */
    private fun jumpRoom(e: Elf) = if (e.jumping) Elf.JUMP_UP * e.density / 1.5f else 0f

    /**
     * Fills in [s]'s Thomas from the visit [v] (null: none; none either while he is gone or rides in the sleigh, which
     * draws him): his box where the painter draws him, whether he naps, and his own window (2.5.1). That is up only while a
     * click on him can do something: he walks or stands on the ground between the sides' feet ([Visit.pokeable]), or a
     * click's turn or jump is under way ([Elf.tricking]; it holds the jump's whole height). Busy (an act, sitting, napping,
     * the ground moving, Santa on his way), at the edge, up a side or riding he has none and is drawn as in 2.5.0, and a
     * click there reaches the app beneath. Where it stands is [Scene.steps]' (2.5.2): around his box grown by
     * [HolidayGeometry.THOMAS_MARGIN_DP] on every side, with [HolidayGeometry.THOMAS_LEAD_DP] more ahead of him as he
     * walks, held inside the screen below the status bar ([HolidayGeometry.Windows.confetti]); it steps after him, and
     * whether it draws him and has shown him is the step's ([Steps.draws], [Steps.shown]). [drew]: the frames his window
     * has drawn so far; [handed]: the windows he is in have drawn him since he was handed to them ([handed]). The visit's
     * frame starts at the screen's left edge [screenLeft] and the status bar's lower edge, as the snow's does.
     */
    fun thomas(s: Scene, v: Visit?, g: HolidayGeometry.Windows?, screenLeft: Int, drew: Int = 0, handed: Boolean = false) {
        val drawn = v?.elf?.takeIf { !it.gone && !it.riding }
        if (drawn == null || g == null) {
            s.thomas(null)
            s.noOwn()
            s.ownShown = false
            s.elfNapping = false
            return
        }
        HolidayGeometry.thomas(drawn.x, drawn.y, drawn.density, screenLeft, g.top) { l, t, r, b -> s.thomas(l, t, r, b) }
        s.elfNapping = drawn.napping
        if (drawn.lift != 0f || !(v.pokeable || drawn.tricking)) {
            s.noOwn()
            s.ownShown = false
            return
        }
        // In a jump the window holds the whole of it from his feet on the ground, and has no lead.
        val up = jumpRoom(drawn)
        val feet = if (up > 0f) drawn.groundY else drawn.y
        val way = if (drawn.pose == Elf.Pose.WALK) drawn.facing else 0
        val st = s.steps
        HolidayGeometry.thomasWindow(drawn.x, feet, up, drawn.density, screenLeft, g.top, g.confetti) { l, t, r, b -> st.need(l, t, r, b) }
        HolidayGeometry.thomasWindow(drawn.x, feet, up, drawn.density, screenLeft, g.top, g.confetti, way) { l, t, r, b -> st.want(l, t, r, b) }
        st.follow(way, drew, handed)
        s.own(st.left, st.top, st.right, st.bottom)
        s.ownShown = s.own && st.shown
    }

    /**
     * Where Thomas's own window stands, and how it steps after him (2.5.2). Moving a window costs the system a relayout,
     * and, as this one takes touches, a new window list for every accessibility service: with every frame that was a
     * quarter of a core. So it stands still while his box and its margin ([need]) are inside it and its lead is ahead of
     * him (or he doesn't walk), and steps, to his box with the lead ahead ([want]), only once they would leave it, or as he
     * walks the other way: about once a second while he walks, never while he stands.
     *
     * Android may show a window's new place and its new picture in different frames, so it never draws him while it moves:
     * - [Phase.STILL]: it draws him, and alone ([shown]).
     * - [Phase.HANDING]: he is handed to the windows he is in ([Scene.elfInOthers]); it draws him where it is until they
     *   have drawn him ([handed]), then nothing.
     * - [Phase.MOVING]: once it has drawn nothing it is moved, once, and draws nothing until it has drawn a frame since.
     * - [Phase.BACK]: it draws him again, and the others too until it has drawn him: then still.
     *
     * Put up anew it starts back. A click on it is taken all along: the poke is the visit's, wherever the window is. The
     * layer moves the window where this says, and only when it says something else ([moves]).
     */
    class Steps {
        enum class Phase { STILL, HANDING, MOVING, BACK }

        var phase = Phase.BACK
            private set
        /** It has a place: the window is up, or about to be put up. */
        var placed = false
            private set
        var left = 0
            private set
        var top = 0
            private set
        var right = 0
            private set
        var bottom = 0
            private set
        /** The side its lead is on: 1 right, -1 left, 0 none (put while he stood or jumped). */
        var lead = 0
            private set
        /** It draws him (and what the board draws in front of him); not while it is about to move or moving. */
        var draws = true
            private set
        /** The times it was moved (not counting its putting up), for the tests. */
        var moves = 0
            private set
        /** Its frames when the phase began, or when it last drew him while handing. */
        private var mark = 0
        private var needLeft = 0
        private var needTop = 0
        private var needRight = 0
        private var needBottom = 0
        private var wantLeft = 0
        private var wantTop = 0
        private var wantRight = 0
        private var wantBottom = 0

        /** It has shown him and has him alone: the windows he is in leave him out. */
        val shown: Boolean get() = placed && phase == Phase.STILL

        /** What must be inside it this frame: his box and its margin. */
        fun need(left: Int, top: Int, right: Int, bottom: Int) {
            needLeft = left
            needTop = top
            needRight = right
            needBottom = bottom
        }

        /** Where it steps to this frame: his box, its margin and the lead ahead of him. */
        fun want(left: Int, top: Int, right: Int, bottom: Int) {
            wantLeft = left
            wantTop = top
            wantRight = right
            wantBottom = bottom
        }

        /**
         * A frame, after [need] and [want]: he walks the way [way] says (1 right, -1 left, 0 he doesn't); the window has
         * drawn [drew] frames so far; [handed]: the windows he is in have drawn him since he was handed to them.
         */
        fun follow(way: Int, drew: Int, handed: Boolean) {
            if (!placed) {
                put(way)
                placed = true
                back(drew)
                return
            }
            when (phase) {
                Phase.STILL -> if (!holds(way)) phase = Phase.HANDING
                Phase.HANDING -> when {
                    draws -> if (handed) {
                        draws = false
                        mark = drew
                    }
                    drew > mark -> {
                        put(way)
                        moves++
                        phase = Phase.MOVING
                        mark = drew
                    }
                }
                Phase.MOVING -> if (drew > mark) back(drew)
                Phase.BACK -> if (!holds(way)) phase = Phase.HANDING else if (drew > mark) phase = Phase.STILL
            }
        }

        /** The window went: the next frame that wants it puts it up anew. */
        fun gone() {
            placed = false
            phase = Phase.BACK
            draws = true
        }

        /** It may stand: all of [need] inside it, and the lead ahead of him or he doesn't walk. */
        private fun holds(way: Int): Boolean =
            needLeft >= left && needTop >= top && needRight <= right && needBottom <= bottom && (way == 0 || way == lead)

        private fun put(way: Int) {
            left = wantLeft
            top = wantTop
            right = wantRight
            bottom = wantBottom
            lead = way
        }

        private fun back(drew: Int) {
            phase = Phase.BACK
            draws = true
            mark = drew
        }
    }

    /**
     * Every window of [up] but his own that Thomas is in has drawn since he was handed to it ([drawn]: the windows that
     * have, [HandBack]): they show him. His own window going ([lingers]) and a step of it ([Steps]) wait for that.
     */
    fun handed(s: Scene, g: HolidayGeometry.Windows, up: Set<Win>, drawn: Set<Win>): Boolean {
        if (!s.elf) return true
        val all = Win.entries
        for (i in all.indices) {
            val w = all[i]
            if (w == Win.THOMAS || w !in up || w in drawn) continue
            if (s.thomasIn(boxOf(w, g, s.lights))) return false
        }
        return true
    }

    /**
     * Thomas left his own window (busy, up a side, into the sleigh) while a window that draws him now ([Scene.elfInOthers])
     * has not drawn since ([drawn]: the windows that have, [HandBack]): his own stays up where it was until that one has. A
     * window shows him only from the frame it draws after the hand-back, and he would blink out meanwhile.
     */
    fun lingers(s: Scene, g: HolidayGeometry.Windows, up: Set<Win>, drawn: Set<Win>): Boolean = !s.own && !handed(s, g, up, drawn)

    /**
     * Which windows have drawn since Thomas was last handed back to them from his own: [lingers] waits for those, since one
     * that drew before the hand-back has not drawn him yet, and would leave him out for a frame. Each window counts the
     * frames it drew; [back] notes every count as he is handed back, [added] starts a window put up anew at none.
     */
    class HandBack {
        private val at = IntArray(Win.entries.size)

        /** He is handed back to the windows he is in now; [frames]: each window's frames so far, by its ordinal. */
        fun back(frames: IntArray) {
            frames.copyInto(at, endIndex = at.size)
        }

        /** [w] was put up anew: its frames count from none. */
        fun added(w: Win) {
            at[w.ordinal] = 0
        }

        /** [w], having drawn [frames] frames, has drawn one since he was handed back. */
        fun drawnSince(w: Win, frames: Int): Boolean = frames > at[w.ordinal]
    }

    /**
     * Where [w] is on [g] (the sides under the lights while [lightsUp]). Thomas's own window moves with him: its place is
     * the [Scene]'s ([Scene.own]), and here it stands for the screen below the status bar it is held inside.
     */
    fun boxOf(w: Win, g: HolidayGeometry.Windows, lightsUp: Boolean): Box = when (w) {
        Win.LEFT -> g.left(lightsUp)
        Win.RIGHT -> g.right(lightsUp)
        Win.GROUND -> g.ground
        Win.LIGHTS -> g.lights
        Win.CONFETTI, Win.THOMAS -> g.confetti
    }

    /**
     * Fills in [s]'s snow from the field [f] (null: none): whether it snows, puffs fly or a drift stands, and in which of
     * the snow windows on [g] a flake or a puff is now, as far as its painter reaches; the sides start under the lights
     * while [Scene.lights]. The field's frame starts at the screen's left edge [screenLeft] and the status bar's lower edge.
     */
    fun snow(s: Scene, f: SnowField?, g: HolidayGeometry.Windows?, screenLeft: Int) {
        s.snowing = f != null && (f.falling || f.flakes.isNotEmpty())
        s.puffs = f != null && f.puffs.isNotEmpty()
        s.drift = f?.hasDrift == true
        s.snowLeft = false
        s.snowRight = false
        s.snowGround = false
        if (f == null || g == null) return
        val left = g.left(s.lights)
        val right = g.right(s.lights)
        val ground = g.ground
        val flakes = f.flakes
        for (i in flakes.indices) {
            val fl = flakes[i]
            if (fl.alpha <= 0f) continue
            mark(s, screenLeft + fl.x, g.top + fl.y, f.reach(fl), left, right, ground)
            if (s.snowLeft && s.snowRight && s.snowGround) return
        }
        val puffs = f.puffs
        for (i in puffs.indices) {
            val p = puffs[i]
            mark(s, screenLeft + p.x, g.top + p.y, f.reach(p), left, right, ground)
        }
    }

    /** Something drawn around ([x], [y]) on the screen as far as [r] is in the windows it overlaps. */
    private fun mark(s: Scene, x: Float, y: Float, r: Float, left: Box, right: Box, ground: Box) {
        if (!s.snowLeft && touches(left, x, y, r)) s.snowLeft = true
        if (!s.snowRight && touches(right, x, y, r)) s.snowRight = true
        if (!s.snowGround && touches(ground, x, y, r)) s.snowGround = true
    }

    private fun touches(b: Box, x: Float, y: Float, r: Float) = x + r > b.left && x - r < b.right && y + r > b.top && y - r < b.bottom

    /** The most actors a frame has: a reindeer, the sleigh, its team and two reins, a snowman, its ball and a loose one. */
    const val MOST_ACTORS = 12

    /**
     * Fills in [s]'s actors from the visit [v] (null: none) and the snowman [kept] that outlived an earlier one (null:
     * none), where the painter draws them on [g]: the reindeer, Santa's sleigh with its two reindeer and its reins, the
     * snowman with the ball in the making and one left lying beside it; and whether the visit moves. Thomas is
     * [Scene.thomas]'s (not while he rides: the sleigh draws him). The snow the acts throw (a hoof's puffs, the shovel's
     * clumps and what they break into) counts as snow in the windows it is in, as [snow]'s puffs do: call this after
     * [snow]. The visit's frame starts at the screen's left edge [screenLeft] and the status bar's lower edge, as the
     * snow's does.
     */
    fun acts(s: Scene, v: Visit?, kept: Snowman?, g: HolidayGeometry.Windows?, screenLeft: Int) {
        s.noActors()
        s.moving = v?.moving == true
        if (g == null) return
        val top = g.top
        if (v != null) {
            val d = v.density
            v.deer?.let { r ->
                HolidayGeometry.actor(r.x, r.y, r.facing, 0f, d, HolidayGeometry.DEER, screenLeft, top) { l, t, rr, b ->
                    s.actor(l, t, rr, b)
                }
            }
            v.sleigh?.let { sl -> team(s, sl, d, screenLeft, top) }
            val left = g.left(s.lights)
            val right = g.right(s.lights)
            val ground = g.ground
            val puffs = v.puffs
            for (i in puffs.indices) {
                val p = puffs[i]
                s.puffs = true
                mark(s, screenLeft + p.x, top + p.y, p.r + 1f, left, right, ground)
            }
            val clumps = v.clumps
            for (i in clumps.indices) {
                val c = clumps[i]
                mark(s, screenLeft + c.x, top + c.y, c.r + 1f, left, right, ground)
            }
        }
        (v?.snowman ?: kept)?.let { sm -> snowman(s, sm, screenLeft, top) }
    }

    /** The sleigh, its near reindeer and its lead, each turned to the path, and the two reins between them. */
    private fun team(s: Scene, sl: Sleigh, density: Float, screenLeft: Int, top: Int) {
        val h = sl.heading
        val body = sl.body
        val near = sl.near
        val lead = sl.lead
        HolidayGeometry.actor(body.x, body.y, h, body.tilt, density, HolidayGeometry.SLEIGH, screenLeft, top) { l, t, r, b ->
            s.actor(l, t, r, b)
        }
        HolidayGeometry.actor(near.x, near.y, h, near.tilt, density, HolidayGeometry.DEER, screenLeft, top) { l, t, r, b ->
            s.actor(l, t, r, b)
        }
        HolidayGeometry.actor(lead.x, lead.y, h, lead.tilt, density, HolidayGeometry.DEER, screenLeft, top) { l, t, r, b ->
            s.actor(l, t, r, b)
        }
        for (i in 0 until HolidayGeometry.REINS) {
            HolidayGeometry.rein(sl, i, screenLeft, top) { l, t, r, b -> s.actor(l, t, r, b) }
        }
    }

    /** The snowman as it stands, the ball in the making (rolled, lifted, or in his hands), and one left lying beside it. */
    private fun snowman(s: Scene, sm: Snowman, screenLeft: Int, top: Int) {
        if (sm.gone) return
        val k = sm.density / 1.5f
        if (sm.base.r > 0f) {
            HolidayGeometry.actor(sm.x, sm.footY, 1, 0f, sm.density, HolidayGeometry.SNOWMAN, screenLeft, top) { l, t, r, b ->
                s.actor(l, t, r, b)
            }
        }
        if (sm.ballOut) ball(s, sm.ballX, sm.ballY, sm.ballR * k, screenLeft, top)
        if (sm.looseR > 0f) ball(s, sm.looseX, sm.looseY, sm.looseR * k, screenLeft, top)
    }

    /** A snowball of radius [r] px around [x], [y], with its rim. */
    private fun ball(s: Scene, x: Float, y: Float, r: Float, screenLeft: Int, top: Int) {
        if (r <= 0f) return
        val reach = r + 1.5f
        s.actor(
            floor(screenLeft + x - reach).toInt(), floor(top + y - reach).toInt(),
            ceil(screenLeft + x + reach).toInt(), ceil(top + y + reach).toInt(),
        )
    }

    /** The windows up for [s] on [g], in a set of the test's own. */
    fun up(s: Scene, g: HolidayGeometry.Windows): Set<Win> = up(s, g, EnumSet.noneOf(Win::class.java))

    /**
     * The windows up for [s] on [g], put in [into] (emptied first; the layer keeps one): each only while something is drawn
     * in it. Flakes fall in the sides and the band, puffs fly there; the drift is the band's; Thomas and each actor of his
     * acts are in every window they overlap (the sleigh down a side, the snowman in the band); the lights have theirs, and
     * the sides start under it. While confetti flies its window, the whole screen below the status bar, is the only one of
     * those and draws everything: under it, two untouchable windows over one point would keep touches from the app below.
     *
     * Thomas has his own window while a click on him can do something ([Scene.own], 2.5.1), which takes a click and so
     * passes no touch on: it may lie over the others, the confetti's too. Once it has shown him ([Scene.ownShown]) he is
     * drawn in it alone, and the windows he overlaps are not up for him.
     */
    fun up(s: Scene, g: HolidayGeometry.Windows, into: EnumSet<Win>): EnumSet<Win> {
        into.clear()
        if (!s.access || !s.shows) return into
        if (s.own) into.add(Win.THOMAS)
        if (s.confetti) {
            into.add(Win.CONFETTI)
            return into
        }
        if (s.lights) into.add(Win.LIGHTS)
        val left = g.left(s.lights)
        val right = g.right(s.lights)
        val elf = s.elfInOthers
        if (s.snowLeft || (elf && s.thomasIn(left)) || s.actorIn(left)) into.add(Win.LEFT)
        if (s.snowRight || (elf && s.thomasIn(right)) || s.actorIn(right)) into.add(Win.RIGHT)
        if (s.snowGround || s.drift || (elf && s.thomasIn(g.ground)) || s.actorIn(g.ground)) into.add(Win.GROUND)
        return into
    }

    /**
     * Frames a second for [s]: 30 for falling snow, puffs, confetti, a Thomas who is up and about, anything of his acts
     * that moves and the lights fading; 8 for his nap or the lights twinkling; 2 for a drift or a standing snowman alone
     * (they melt); none while nothing moves or nothing shows. Frames don't wait for a window: the first flakes are stepped
     * until they reach one, a reindeer trotting in from past the edge until it is on the screen, and the sleigh flying off
     * above the top until it is gone.
     */
    fun fps(s: Scene): Int = when {
        !s.access || !s.shows -> 0
        s.confetti || s.snowing || s.puffs || s.moving || (s.elf && !s.elfNapping) || s.lightsFading -> 30
        s.elf || s.lights -> 8
        s.drift || s.actors > 0 -> 2
        else -> 0
    }

    /**
     * How often the layer's tick runs at [t], in ms: once a second while effects are wanted and the layer shows (Thomas's
     * visit and the snow's time end on the second the menu says), and within two minutes of New Year's midnight while the
     * confetti is on, shown or not, so the tick that sees the year turn is late by a second at most; else once a minute.
     */
    fun tickMs(wants: Wants, shows: Boolean, t: LocalDateTime): Long =
        if ((wants.any && shows) || (wants.confetti && HolidayRules.nearNewYear(t, before = 2, after = 2))) 1_000L else 60_000L

    /**
     * When the frame after the one at [frame] is due at [rate] a second, in ns, the last one having been due at [due] (0:
     * none). Frames keep to their own grid, so a frame drawn a refresh early or late doesn't change the rate; one that
     * fell more than half a period off it (the first, or one after a pause) starts the grid again from itself.
     */
    fun nextDue(due: Long, frame: Long, rate: Int): Long {
        val period = 1_000_000_000L / rate
        return if (due == 0L || abs(frame - due) > period / 2) frame + period else due + period
    }

    /**
     * The delay to ask Choreographer for at [now] (ns) so that the frame comes on the display's refresh nearest to [due],
     * on a display refreshing [hz] times a second, in whole ms: Choreographer runs a callback on the first refresh after
     * its delay, so it is asked half a refresh early.
     */
    fun askIn(due: Long, now: Long, hz: Float): Long = max(0L, ((due - now - 500_000_000f / hz) / 1_000_000f).toLong())

    /**
     * Snow in the bar falls in the strip of [area] while it is switched on, the Holiday item is in that area, the date
     * is in the season, and neither presenting nor "No animations" stops every effect.
     */
    fun barSnow(c: HolidayChoices.State, cfg: BarConfig, area: Position, inSeason: Boolean): Boolean =
        c.barSnow && inSeason && !cfg.presenting && !cfg.noAnimations && cfg.items.any { it.type == HolidayItem.type && it.area == area }
}

/**
 * A press on Thomas's own window (2.5.1): a click is the pointer going down and up again within the touch slop ([slop],
 * in px on the screen, since the window moves with him) and before the long-press time ([longPressMs]); a mouse's click
 * and a finger's tap alike. A drag, a hold, a press of the mouse's other buttons, a second finger and a press the system
 * takes away come to nothing. Pure, so `PokeGestureTest` holds it; the window's View hands it its events.
 */
internal class PokeGesture(private val slop: Float, private val longPressMs: Long) {
    /** A press is under way that may still be a click. */
    var armed = false
        private set
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L

    /** The pointer went down at [x], [y] (on the screen) at [at] ms; [primary]: a touch, or a mouse's primary button. */
    fun down(x: Float, y: Float, at: Long, primary: Boolean) {
        armed = primary
        downX = x
        downY = y
        downAt = at
    }

    /** It moved: past the slop, or held past the long-press time, it is no click. */
    fun move(x: Float, y: Float, at: Long) {
        if (armed && (beyond(x, y) || at - downAt >= longPressMs)) armed = false
    }

    /** It went up at [x], [y] at [at] ms: true if that was a click. */
    fun up(x: Float, y: Float, at: Long): Boolean {
        val click = armed && !beyond(x, y) && at - downAt < longPressMs
        armed = false
        return click
    }

    /** A second pointer went down, or the system took the press away: nothing comes of it. */
    fun cancel() {
        armed = false
    }

    private fun beyond(x: Float, y: Float) = abs(x - downX) > slop || abs(y - downY) > slop
}
