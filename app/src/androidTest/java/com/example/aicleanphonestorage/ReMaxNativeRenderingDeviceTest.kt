package com.example.aicleanphonestorage

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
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
    fun cardKeepsAssetsReadableAndSeparateAtSmallWidths() {
        for (fontScale in listOf(1f, 2f)) {
            val label = "remax_320_font${fontScale.toInt()}"
            capture("${label}_compact", fontScale, media = false, locale = Locale.US)
            capture("${label}_media", fontScale, media = true, locale = Locale.US)
        }
        capture("remax_320_rtl_font2_media", 2f, media = true, locale = Locale.forLanguageTag("ar"))
        capture("remax_320_zh_tw_media", 1f, media = true, locale = Locale.TAIWAN)
    }

    private fun capture(name: String, fontScale: Float, media: Boolean, locale: Locale) {
        lateinit var card: NativeLayout
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val configuration = Configuration(activity.resources.configuration).apply {
                    screenWidthDp = 320
                    this.fontScale = fontScale
                    setLocale(locale)
                }
                val themed = ContextThemeWrapper(
                    activity.createConfigurationContext(configuration),
                    R.style.Theme_AICleanPhoneStorage,
                )
                card = ReMaxNativeRenderer.create(themed)
                if (locale.language == "ar") card.root.layoutDirection = View.LAYOUT_DIRECTION_RTL
                assertAssets(card)
                populateFixture(card, media, locale)
                activity.setContentView(FrameLayout(themed).apply {
                    addView(card.root, FrameLayout.LayoutParams(dp(card.root, 320), ViewGroup.LayoutParams.WRAP_CONTENT))
                })
            }
            // 使用窗口的实际测量结果核对文本和媒体，不以 XML 的标称尺寸代替。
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
                    val requiredHeight = layout.height + text.compoundPaddingTop + text.compoundPaddingBottom
                    val viewName = text.resources.getResourceEntryName(text.id)
                    assertTrue("$name $viewName clipped: height=${text.height}, required=$requiredHeight", text.height >= requiredHeight)
                    repeat(layout.lineCount) { line ->
                        assertEquals("$name $viewName fixture text must not ellipsize", 0, layout.getEllipsisCount(line))
                    }
                    assertInside(name, root, text)
                }
                assertTrue("$name CTA touch height", card.action.height >= dp(root, 48))
                val privacyBounds = bounds(root, privacy)
                val titleBounds = bounds(root, card.title)
                val copyBounds = bounds(root, card.description)
                val actionBounds = bounds(root, card.action)
                assertFalse("Ad label is attribution", label.isClickable)
                assertTrue("Ad attribution text is accessible", label.text.isNotBlank())
                assertInside(name, root, privacy)
                assertFalse("Privacy overlaps the attribution label", Rect.intersects(privacyBounds, bounds(root, label)))
                assertTrue("Privacy control stays above the content", privacyBounds.bottom <= titleBounds.top)
                assertTrue("CTA stays below the ad copy", actionBounds.top >= copyBounds.bottom)
                if (media) {
                    val mediaBounds = bounds(root, card.media)
                    assertTrue("Video media has at least 120dp width", card.media.width >= dp(root, 120))
                    assertEquals(dp(root, 120), card.media.height)
                    assertInside(name, root, card.media)
                    assertTrue("Media stays below the copy", mediaBounds.top >= copyBounds.bottom)
                    assertTrue("CTA stays below the media", actionBounds.top >= mediaBounds.bottom)
                } else {
                    assertEquals("Unused media must not occupy empty height", 0, card.media.height)
                    assertEquals("Adapters may mount media into the collapsed slot", View.VISIBLE, card.media.visibility)
                }
            }
            saveFixture(name, card.root)
        }
    }

    @Test
    fun asynchronouslyBoundIconAndMediaRecoverFromTheEmptyState() {
        lateinit var card: NativeLayout
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val themed = ContextThemeWrapper(activity, R.style.Theme_AICleanPhoneStorage)
                card = ReMaxNativeRenderer.create(themed)
                card.title.text = "Test placement"
                card.action.text = "Install now"
                activity.setContentView(card.root)
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                assertEquals(View.GONE, card.root.findViewById<View>(R.id.ad_icon_frame).visibility)
                assertEquals(View.GONE, card.description.visibility)
                assertEquals(0, card.media.height)
                // 平台图标可能经异步图片加载，SDK 此时仍使用初始注册的同一个 ImageView。
                card.icon.setImageResource(R.drawable.new_user_phone)
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                assertTrue("An icon arriving after the empty layout must become visible", card.icon.isShown)
                card.description.text = "Loaded body"
                card.media.addView(ImageView(card.root.context),
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                assertTrue(card.description.isShown)
                assertEquals(dp(card.root, 120), card.media.height)
                card.media.removeAllViews()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { assertEquals(0, card.media.height) }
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

    private fun populateFixture(card: NativeLayout, media: Boolean, locale: Locale) {
        val root = card.root
        when (locale.language) {
            "zh" -> {
                card.title.text = "智慧儲存管理"
                card.description.text = "找出大型檔案，讓手機儲存空間保持井然有序。"
                card.action.text = "安裝"
            }
            "ar" -> {
                card.title.text = "إدارة التخزين"
                card.description.text = "اعثر على الملفات الكبيرة ونظّم مساحة هاتفك."
                card.action.text = "تثبيت التطبيق"
            }
            else -> {
                card.title.text = "Smart Storage Manager Pro"
                card.description.text = "Find large files, organize downloads and review what takes up space on your Android phone."
                card.action.text = "Install now"
            }
        }
        card.icon.setImageResource(R.drawable.new_user_phone)
        requireNotNull(card.logoContainer).addView(TextView(root.context).apply {
            text = if (locale.language == "zh") "Google 廣告" else "AdChoices"
            textSize = 10f
            setTextColor(android.graphics.Color.rgb(73, 98, 142))
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (media) {
            card.media.addView(ImageView(root.context).apply {
                setImageResource(R.drawable.new_user_phone)
                scaleType = ImageView.ScaleType.FIT_CENTER
                val pad = dp(root, 14)
                setPadding(pad, pad, pad, pad)
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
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
