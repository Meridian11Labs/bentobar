package com.meridian11.books.bentobar.compose

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
import android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
import android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
import androidx.test.core.app.ApplicationProvider
import com.meridian11.books.bentobar.bar.HolidayLayer
import com.meridian11.books.bentobar.data.BarConfig
import com.meridian11.books.bentobar.data.HolidayChoices
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.data.Store
import com.meridian11.books.bentobar.items.Env
import com.meridian11.books.bentobar.items.HolidayItem
import com.meridian11.books.bentobar.items.HolidayRules
import com.meridian11.books.bentobar.items.HolidayRun
import com.meridian11.books.bentobar.util.Now
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowWindowManagerImpl
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * The holiday layer on Android's window manager (`HolidayLayer`): which windows it adds and takes away as it is told what
 * the bar found, as the choices, the access and the layout change, and when it stops. Every window it puts up is an app
 * overlay that takes no touch and no focus, at 0.8, exactly sized and named; none is up with nothing in it, none without
 * "Display over other apps", none once the Holiday item is gone or the layer has stopped. The date is a December one.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w1280dp-h800dp-xhdpi")
class HolidayLayerTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var before: BarConfig
    private lateinit var scope: CoroutineScope
    private lateinit var layer: HolidayLayer
    private val shown = HolidayRules.LayerFacts(stripOnView = true, appUnderBar = false, keyboardUp = false, panelOver = false,
        presenting = false, motionOff = false, inSeason = true)

    private fun wall(t: String) = LocalDateTime.parse(t).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Before fun start() {
        Env.init(app)
        before = Store.config.value
        Now.ahead = wall("2026-12-12T12:00") - System.currentTimeMillis()
        HolidayRun.stage(null)
        HolidayChoices.update { HolidayChoices.State() }
        Store.update { BarConfig(items = listOf(ItemConfig("h", HolidayItem.type))) }
        ShadowSettings.setCanDrawOverlays(true)
        HolidayItem.askAccess()
        scope = MainScope()
        layer = HolidayLayer(app, Handler(Looper.getMainLooper()), scope)
        layer.start()
        idle()
    }

    @After fun end() {
        layer.stop()
        scope.cancel()
        HolidayRun.stage(null)
        HolidayChoices.update { HolidayChoices.State() }
        Store.update { before }
        Now.ahead = 0
    }

    private val wm get() = app.getSystemService(WindowManager::class.java)
    private fun windows(): List<View> = Shadow.extract<ShadowWindowManagerImpl>(wm).views
    private fun params(v: View) = v.layoutParams as WindowManager.LayoutParams
    private fun titles() = windows().map { params(it).title.toString() }.toSet()
    private fun idle(ms: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** What `BarController.check` tells it when it found the strip on view and nothing in the way. */
    private fun look() {
        layer.update(shown, appAgainstBar = false, itemAt = null, measure = true)
        idle()
    }

    /** As Android must have every one of the layer's windows. */
    private fun assertOverlay(v: View) {
        val p = params(v)
        assertEquals(TYPE_APPLICATION_OVERLAY, p.type)
        assertTrue("${p.title}: takes no touch", p.flags and FLAG_NOT_TOUCHABLE != 0)
        assertTrue("${p.title}: takes no focus", p.flags and FLAG_NOT_FOCUSABLE != 0)
        assertEquals(0.8f, p.alpha, 0f)
        assertTrue("${p.title}: an exact width, ${p.width}", p.width > 0)
        assertTrue("${p.title}: an exact height, ${p.height}", p.height > 0)
        assertTrue(p.title.startsWith("BentoBar "))
    }

    @Test fun theLightsHaveAWindowOfTheirOwnUnderTheBar() {
        HolidayChoices.update { it.copy(lights = true) }
        look()
        assertEquals(setOf("BentoBar lights"), titles())
        windows().forEach(::assertOverlay)
        val p = params(windows().single())
        assertEquals("the screen's width", wm.currentWindowMetrics.bounds.width(), p.width)
        assertEquals("28 dp", (28 * app.resources.displayMetrics.density).roundToInt(), p.height)
    }

    @Test fun thomasWalksInTheBandAndTheConfettiIsAlone() {
        HolidayChoices.update { it.copy(elf = true, lights = true) }
        look()
        assertEquals(setOf("BentoBar snow ground", "BentoBar lights"), titles())
        windows().forEach(::assertOverlay)
        // Midnight (staged): the confetti's window is the only one while it flies.
        HolidayRun.stage("midnight")
        idle()
        assertEquals(setOf("BentoBar confetti"), titles())
        windows().forEach(::assertOverlay)
    }

    @Test fun nothingToDrawNoWindow() {
        // As a new item starts: the confetti waits for midnight, nothing else is on.
        look()
        idle(2_000)
        assertEquals(emptySet<String>(), titles())
        // Snow switched on: no window until a flake is in it, and the band waits for the first to fall that far.
        HolidayChoices.update { it.copy(sides = true) }
        idle()
        assertEquals(emptySet<String>(), titles())
        idle(1_000)
        assertEquals(setOf("BentoBar snow left", "BentoBar snow right"), titles())
        windows().forEach(::assertOverlay)
    }

    @Test fun noWindowWithoutTheAccess() {
        ShadowSettings.setCanDrawOverlays(false)
        HolidayItem.askAccess()
        HolidayChoices.update { it.copy(lights = true, elf = true) }
        look()
        idle(1_000)
        assertEquals(emptySet<String>(), titles())
        // Given in Android's settings: Setup's state follows it (the item asks every 5 s), and the windows come.
        ShadowSettings.setCanDrawOverlays(true)
        HolidayItem.askAccess()
        idle()
        assertEquals(setOf("BentoBar snow ground", "BentoBar lights"), titles())
        // Taken back: they go.
        ShadowSettings.setCanDrawOverlays(false)
        HolidayItem.askAccess()
        idle()
        assertEquals(emptySet<String>(), titles())
    }

    @Test fun noWindowAfterStop() {
        HolidayChoices.update { it.copy(lights = true, elf = true, sides = true) }
        look()
        idle(1_000)
        assertTrue(windows().size >= 2)
        layer.stop()
        assertEquals(emptyList<View>(), windows())
        // No frame or tick that was on its way brings one back.
        idle(5_000)
        assertEquals(emptyList<View>(), windows())
    }

    @Test fun noWindowOnceTheItemIsRemoved() {
        HolidayChoices.update { it.copy(lights = true, elf = true) }
        look()
        assertEquals(2, windows().size)
        Store.update { it.copy(items = emptyList()) }
        idle()
        assertEquals(emptyList<View>(), windows())
        // The bar's next look brings none back: the confetti, on by default, has nothing to burst from either.
        look()
        idle(2_000)
        assertEquals(emptyList<View>(), windows())
    }

    @Test fun hiddenNoneAndBackAsTheyWere() {
        HolidayChoices.update { it.copy(lights = true) }
        look()
        layer.hide()
        idle()
        assertEquals(emptyList<View>(), windows())
        look()
        assertEquals(setOf("BentoBar lights"), titles())
        // An app full screen, the keyboard, a panel: hidden likewise.
        layer.update(shown.copy(appUnderBar = true), appAgainstBar = false, itemAt = null, measure = true)
        idle()
        assertEquals(emptyList<View>(), windows())
    }

    @Test fun outOfTheSeasonNone() {
        Now.ahead = wall("2027-02-01T12:00") - System.currentTimeMillis()
        HolidayChoices.update { it.copy(lights = true, elf = true) }
        look()
        idle(1_000)
        assertEquals(emptyList<View>(), windows())
    }
}
