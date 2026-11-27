package com.example.aicleanphonestorage.app.ad.renderer

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.constraintlayout.widget.ConstraintSet
import androidx.constraintlayout.widget.ConstraintSet.BOTTOM
import androidx.constraintlayout.widget.ConstraintSet.END
import androidx.constraintlayout.widget.ConstraintSet.PARENT_ID
import androidx.constraintlayout.widget.ConstraintSet.TOP
import androidx.core.view.isNotEmpty
import androidx.core.view.updateLayoutParams
import com.example.aicleanphonestorage.R
import com.example.aicleanphonestorage.databinding.LayoutRemaxNativeAdBinding
import com.remax.ads.NativeLayout
import com.remax.ads.NativeRenderer

/** 宿主提供紧凑卡片，各 ReMax 适配器负责绑定素材和注册曝光、点击。 */
internal object ReMaxNativeRenderer : NativeRenderer {
    override fun create(context: Context): NativeLayout {
        val binding = LayoutRemaxNativeAdBinding.inflate(LayoutInflater.from(context))
        binding.root.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        binding.arrangeMedia()
        return NativeLayout(
            root = binding.root,
            title = binding.tvAdTitle,
            description = binding.tvAdDescription,
            icon = binding.ivAdIcon,
            media = binding.flMediaContainer,
            action = binding.btnAdCta,
        ).apply { logoContainer = binding.flAdOptions }
    }

    private fun LayoutRemaxNativeAdBinding.arrangeMedia() {
        val resources = root.resources
        val mediaSize = resources.getDimensionPixelSize(R.dimen.remax_native_media_size)
        val mediaSpacing = resources.getDimensionPixelSize(R.dimen.remax_native_media_spacing)
        val compact = ConstraintSet().apply { clone(adDetails) }
        val withMedia by lazy(LazyThreadSafetyMode.NONE) {
            ConstraintSet().apply {
                clone(compact)
                connect(R.id.ad_copy, END, PARENT_ID, END)
                connect(R.id.ad_copy, TOP, R.id.fl_ad_options, BOTTOM)
                clear(R.id.ad_copy, BOTTOM)
                connect(R.id.ad_icon_frame, TOP, R.id.ad_copy, TOP)
                connect(R.id.ad_icon_frame, BOTTOM, R.id.ad_copy, BOTTOM)
                connect(R.id.btn_ad_cta, TOP, R.id.ad_copy, BOTTOM)
            }
        }
        var mediaVisible = false
        flMediaContainer.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View, child: View) = update()
            override fun onChildViewRemoved(parent: View, child: View) = update()

            private fun update() {
                val hasMedia = flMediaContainer.isNotEmpty()
                if (mediaVisible == hasMedia) return
                mediaVisible = hasMedia
                flMediaContainer.updateLayoutParams<LinearLayout.LayoutParams> {
                    // 视频素材保留 120×120dp；并排显示，避免整行大媒体压高卡片。
                    width = if (hasMedia) mediaSize else 0
                    height = width
                    marginEnd = if (hasMedia) mediaSpacing else 0
                }
                (if (hasMedia) withMedia else compact).applyTo(adDetails)
            }
        })
    }
}
