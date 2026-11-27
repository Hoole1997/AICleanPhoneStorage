package com.example.aicleanphonestorage.app.ad

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.remax.ads.DiagnosticSink
import com.remax.ads.ReMax
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.corekit.core.controller.ChannelUserController
import net.corekit.core.controller.ChannelUserController.UserChannelType
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AdChannelFallbackTest {
    // localRiskDebug 没有 Firebase，两个方向都必须通过渠道回调应用缓存或缺省配置。
    @Test
    fun remaxFollowsChannelChangesInBothDirectionsBeforeActivation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assertNotNull(runBlocking { withTimeout(30_000) { AdSdkInitializer.awaitReady() } })
        val original = ChannelUserController.getCurrentChannel()
        val other = if (original == UserChannelType.PAID) UserChannelType.NATURAL else UserChannelType.PAID
        val previousSink = ReMax.diagnosticSink
        val applied = LinkedBlockingQueue<String>()
        try {
            ReMax.diagnosticSink = DiagnosticSink { name, fields ->
                if (name == "config_applied" && fields["phase"] == "remote") {
                    applied.offer(fields["channel"].toString())
                }
            }
            for (channel in listOf(other, original)) {
                applied.clear()
                instrumentation.runOnMainSync { ChannelUserController.forceSetChannel(channel) }
                val expected = if (channel == UserChannelType.PAID) "paid" else "organic"
                do {
                    val actual = applied.poll(20, TimeUnit.SECONDS)
                    assertNotNull("等待 ReMax 应用渠道 $expected 超时", actual)
                } while (actual != expected)
            }
        } finally {
            instrumentation.runOnMainSync { ChannelUserController.forceSetChannel(original) }
            ReMax.diagnosticSink = previousSink
        }
    }
}
