package com.example.aicleanphonestorage.feature.startup

import android.app.Activity
import android.app.ActivityOptions
import android.os.Build
import com.example.aicleanphonestorage.R
import android.content.Context
import android.content.Intent
import com.example.aicleanphonestorage.app.MainActivity
import com.example.aicleanphonestorage.feature.home.preview.HomePreviewSupport
import com.example.aicleanphonestorage.feature.push.NotificationNavigation
import com.example.aicleanphonestorage.feature.push.NotificationLaunchTelemetry
import io.docview.push.NotificationDestination
import com.example.aicleanphonestorage.core.analytics.StartupTrace

/** 启动页只转交白名单目标、调试标记及有界通知埋点快照，不复制任意 URI 或完整 extras。 */
internal object StartupNavigation {
    private const val HOT_START = "startup.entry.hot"
    private const val LAUNCHER = "startup.entry.launcher"
    private const val RETENTION = "startup.entry.retention"
    private const val SCAN_RESTORE = "startup.entry.scan_restore"
    private const val HOT_RETURN = "startup.entry.hot_return"
    const val COMPLETED = "startup.completed"
    const val PERMISSION_COMPLETED = "startup.permission.completed"

    fun read(intent: Intent, fromBackground: Boolean = io.docview.push.analytics.NotificationVisibility.backgroundForClick()) = StartupEntry(
        NotificationNavigation.read(intent) ?: NotificationDestination.HOME,
        HomePreviewSupport.initialSelection(intent, null),
        hotStart = intent.getBooleanExtra(HOT_START, false) && NotificationNavigation.read(intent) == null,
        notification = NotificationLaunchTelemetry.read(intent, fromBackground),
        launcher = intent.getBooleanExtra(LAUNCHER, false) ||
            (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)),
        uninstallRetention = intent.action == com.example.aicleanphonestorage.feature.retention.RetentionShortcut.ACTION || intent.getBooleanExtra(RETENTION, false),
        scene = io.docview.push.scene.SceneLandingData.read(intent),
        notificationEntry = NotificationNavigation.read(intent) != null,
        deviceScanRestore = intent.getBooleanExtra(SCAN_RESTORE, false),
        hotReturnKey = StartupHotReturn.accept(intent.getStringExtra(HOT_RETURN)),
    )

    fun needsStartup(intent: Intent) = !intent.getBooleanExtra(COMPLETED, false) && NotificationNavigation.read(intent) != null

    fun hotIntent(context: Context, returnKey: String? = null) = Intent(context, StartupActivity::class.java)
        .putExtra(HOT_START, true)
        .putExtra(HOT_RETURN, returnKey)

    fun startupIntent(context: Context, entry: StartupEntry) =
        if (entry.hotStart) hotIntent(context, entry.hotReturnKey) else Intent(context, StartupActivity::class.java)
            .putExtra(NotificationNavigation.EXTRA_DESTINATION, entry.destination.key)
            .putExtra(HomePreviewSupport.EXTRA_MODE, entry.previewMode)
            .putExtra(LAUNCHER, entry.launcher)
            .putExtra(RETENTION, entry.uninstallRetention)
            .putExtra(SCAN_RESTORE, entry.deviceScanRestore)
            .apply { entry.scene?.write(this) }
            .apply { NotificationLaunchTelemetry.write(this, entry.notification) }
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun homeIntent(context: Context, entry: StartupEntry) =
        Intent(context, MainActivity::class.java)
            .apply { entry.scene?.write(this) }
            .putExtra(NotificationNavigation.EXTRA_DESTINATION, entry.destination.key)
            .putExtra(HomePreviewSupport.EXTRA_MODE, entry.previewMode)
            .apply { NotificationLaunchTelemetry.write(this, entry.notification) }
            .putExtra(COMPLETED, true)
            .putExtra(PERMISSION_COMPLETED, true)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun openDeviceScan(activity: Activity, trace: StartupTrace? = null) {
        activity.startActivity(Intent(activity, com.example.aicleanphonestorage.feature.onboarding.DeviceScanActivity::class.java)
            .apply { trace?.write(this) })
        activity.finish()
    }

    fun openRetention(activity: Activity, trace: StartupTrace? = null) {
        activity.startActivity(Intent(activity, com.example.aicleanphonestorage.feature.retention.UninstallRetentionActivity::class.java)
            .apply { trace?.write(this) })
        activity.finish()
    }

    /** 热启动只结束自身；不重建原页，不启动首页，不清理任务栈。 */
    @Suppress("DEPRECATION")
    fun returnToCaller(activity: Activity, animate: Boolean) {
        val enter = if (animate) android.R.anim.fade_in else 0
        val exit = if (animate) android.R.anim.fade_out else 0
        if (Build.VERSION.SDK_INT >= 34)
            activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, enter, exit)
        activity.finish()
        if (Build.VERSION.SDK_INT < 34) activity.overridePendingTransition(enter, exit)
    }

    /** 仅定制启动页到首页；低版本兼容和窗口动画统一放在导航边界，不改变其他业务页面。 */
    @Suppress("DEPRECATION")
    fun openHome(activity: Activity, entry: StartupEntry, animate: Boolean, trace: StartupTrace? = null) {
        val enter = if (animate) R.anim.startup_home_enter else 0
        val exit = if (animate) R.anim.startup_home_exit else 0
        val intent = homeIntent(activity, entry).apply {
            trace?.write(this)
            if (!animate) addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        if (Build.VERSION.SDK_INT >= 34) activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, enter, exit)
        activity.startActivity(intent, ActivityOptions.makeCustomAnimation(activity, enter, exit).toBundle())
        activity.finish()
        if (Build.VERSION.SDK_INT < 34) activity.overridePendingTransition(enter, exit)
    }

}
