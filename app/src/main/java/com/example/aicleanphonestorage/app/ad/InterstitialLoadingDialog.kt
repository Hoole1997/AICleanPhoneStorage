package com.example.aicleanphonestorage.app.ad

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Window
import android.view.WindowManager
import androidx.appcompat.app.AppCompatDialog
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import com.example.aicleanphonestorage.R
import com.example.aicleanphonestorage.databinding.LayoutAdLoadingBinding
import kotlin.math.roundToInt

/** 插屏加载 UI 属于单次 Activity 请求，关闭窗口本身与取消广告请求是两个入口。 */
internal class InterstitialLoadingDialog(
    private val activity: Activity,
    private val onCancel: () -> Unit,
) {
    private var dialog: AppCompatDialog? = null
    private var binding: LayoutAdLoadingBinding? = null
    var request: FullscreenAdRequest? = null
    val window: Window? get() = dialog?.window
    val isShowing: Boolean get() = dialog?.isShowing == true

    fun show() {
        if (isShowing || activity.isFinishing || activity.isDestroyed) return
        val content = LayoutAdLoadingBinding.inflate(activity.layoutInflater)
        val popup = AppCompatDialog(activity).apply {
            supportRequestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(content.root)
            (activity as? LifecycleOwner)?.let { content.root.setViewTreeLifecycleOwner(it) }
            setCanceledOnTouchOutside(false)
            setOnCancelListener { onCancel() }
        }
        content.adLoadingClose.setOnClickListener { onCancel() }
        dialog = popup
        binding = content
        popup.show()
        popup.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.45f)
            val maxWidth = activity.resources.getDimensionPixelSize(R.dimen.ad_loading_dialog_width)
            val density = activity.resources.displayMetrics.density
            val available = activity.window.decorView.width - (32 * density).roundToInt()
            setLayout(if (available > 0) minOf(maxWidth, available) else maxWidth,
                WindowManager.LayoutParams.WRAP_CONTENT)
        }
    }

    fun hide() {
        binding?.adLoadingClose?.setOnClickListener(null)
        binding?.adLoadingProgress?.release()
        binding = null
        dialog?.setOnCancelListener(null)
        dialog?.dismiss()
        dialog = null
    }
}
