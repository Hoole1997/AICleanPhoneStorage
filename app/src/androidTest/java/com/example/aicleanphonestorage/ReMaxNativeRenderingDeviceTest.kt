package com.example.aicleanphonestorage

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.view.ContextThemeWrapper
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.aicleanphonestorage.app.ad.renderer.ReMaxNativeRenderer
import com.example.aicleanphonestorage.feature.settings.AboutActivity
import com.example.aicleanphonestorage.testing.NoHotStartAdsRule
import com.remax.ads.NativeLayout
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 用本地尺寸夹具验证 ReMax 原生资产绑定与排版，不触发平台广告请求或统计。 */
@RunWith(AndroidJUnit4::class)
class ReMaxNativeRenderingDeviceTest {
    @get:Rule val noHotStartAds = NoHotStartAdsRule()

    private val instrumentation
        get() = InstrumentationRegistry.getInstrumentation()

    @Test
    fun compactCardKeepsPlatformMediaBesideTheTextAndPrivacyTargets() {
        for (fontScale in listOf(1f, 2f)) {
            val label = "remax_320_font${fontScale.toInt()}"
            capture("${label}_compact", fontScale, media = false)
            capture("${label}_media", fontScale, media = true)
        }
    }

    private fun capture(name: String, fontScale: Float, media: Boolean) {
        lateinit var card: NativeLayout
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val configuration = Configuration(activity.resources.configuration).apply {
                    screenWidthDp = 320
                    this.fontScale = fontScale
                    setLocale(Locale.US)
                }
                val themed = ContextThemeWrapper(
                    activity.createConfigurationContext(configuration),
                    R.style.Theme_AICleanPhoneStorage,
                )
                card = ReMaxNativeRenderer.create(themed)
                assertAssets(card)
                populateFixture(card, media)
                activity.setContentView(FrameLayout(themed).apply {
                    addView(card.root, FrameLayout.LayoutParams(dp(card.root, 320), ViewGroup.LayoutParams.WRAP_CONTENT))
                })
            }
            // 等 Android 在实际窗口完成整套文字测量后，再检查边界并输出夹具截图。
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                val root = card.root
                val privacy = requireNotNull(card.logoContainer)
                val label = root.findViewById<TextView>(R.id.tv_ad_label)
                assertEquals(dp(root, 320), root.width)
                assertTrue(root.isShown && root.isAttachedToWindow)
                for (text in listOf(label, card.title, card.description, card.action)) {
                    val layout = requireNotNull(text.layout)
                    assertTrue("$name text must have measured lines", layout.lineCount > 0)
                    assertTrue("$name text vertically clipped", text.height >= layout.height +
                        text.compoundPaddingTop + text.compoundPaddingBottom)
                    assertInside(name, root, text)
                }
                assertTrue("$name CTA touch height", card.action.height >= dp(root, 48))
                val ctaLayout = requireNotNull(card.action.layout)
                repeat(ctaLayout.lineCount) { line ->
                    assertEquals("$name CTA must not ellipsize", 0, ctaLayout.getEllipsisCount(line))
                }
                assertFalse("Ad label is attribution", label.isClickable)
                assertTrue("Ad attribution text is accessible", label.text.isNotBlank())
                assertInside(name, root, privacy)
                assertFalse("Privacy control overlaps CTA", Rect.intersects(bounds(root, privacy), bounds(root, card.action)))
                assertFalse("Privacy control overlaps ad label", Rect.intersects(bounds(root, privacy), bounds(root, label)))
                if (media) {
                    val mediaBounds = bounds(root, card.media)
                    assertEquals(dp(root, 120), card.media.width)
                    assertEquals(dp(root, 120), card.media.height)
                    assertInside(name, root, card.media)
                    assertTrue("Media must sit beside the ad details", mediaBounds.right <= bounds(root, card.title).left)
                    assertFalse("Media overlaps CTA", Rect.intersects(mediaBounds, bounds(root, card.action)))
                    if (fontScale == 1f) assertTrue("Media must not add a full-width row", root.height <= dp(root, 132))
                } else {
                    assertEquals("Unused media must not occupy empty space", 0, card.media.width)
                    assertEquals("Unused media must not occupy empty space", 0, card.media.height)
                    if (fontScale == 1f) assertTrue("Standard card should stay close to 72dp", root.height <= dp(root, 80))
                }
            }
            saveFixture(name, card.root)
        }
    }

    private fun assertAssets(card: NativeLayout) {
        val root = card.root
        assertSame(root.findViewById<View>(R.id.tv_ad_title), card.title)
        assertSame(root.findViewById<View>(R.id.tv_ad_description), card.description)
        assertSame(root.findViewById<View>(R.id.iv_ad_icon), card.icon)
        assertSame(root.findViewById<View>(R.id.btn_ad_cta), card.action)
        assertSame(root.findViewById<View>(R.id.fl_ad_options), card.logoContainer)
        assertSame(root.findViewById<View>(R.id.fl_media_container), card.media)
    }

    private fun populateFixture(card: NativeLayout, media: Boolean) {
        val root = card.root
        card.title.text = "Test placement title"
        card.description.text = "Test-only description used to check native asset sizing."
        card.action.text = "Install now"
        card.icon.setImageDrawable(ColorDrawable(Color.DKGRAY))
        requireNotNull(card.logoContainer).addView(
            View(root.context).apply { setBackgroundColor(Color.CYAN) },
            FrameLayout.LayoutParams(dp(root, 20), dp(root, 20)),
        )
        if (media) {
            card.media.addView(
                View(root.context).apply { setBackgroundColor(Color.DKGRAY) },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
        }
    }

    private fun assertInside(name: String, root: ViewGroup, view: View) {
        val rect = bounds(root, view)
        assertTrue("$name asset outside host: $rect", rect.left >= 0 && rect.top >= 0 &&
            rect.right <= root.width && rect.bottom <= root.height)
    }

    private fun bounds(root: ViewGroup, view: View) =
        Rect().also {
            view.getDrawingRect(it)
            root.offsetDescendantRectToMyCoords(view, it)
        }

    private fun dp(view: View, value: Int) = (value * view.resources.displayMetrics.density).roundToInt()

    private fun saveFixture(name: String, view: View) {
        lateinit var bitmap: Bitmap
        instrumentation.runOnMainSync {
            bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
        }
        try {
            val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "remax-native-tests").apply { mkdirs() }
            File(folder, "$name.png").outputStream().use {
                assertTrue("$name fixture encoding", bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            bitmap.recycle()
        }
    }
}
