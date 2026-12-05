package com.example.aicleanphonestorage.app.ad.renderer

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.view.isGone
import androidx.core.view.isNotEmpty
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.widget.doAfterTextChanged
import com.example.aicleanphonestorage.R
import com.example.aicleanphonestorage.databinding.LayoutRemaxNativeAdBinding
import com.remax.ads.NativeLayout
import com.remax.ads.NativeRenderer

/** 宿主提供纵向紧凑卡片，各 ReMax 适配器负责绑定素材和注册曝光、点击。 */
internal object ReMaxNativeRenderer : NativeRenderer {
    override fun create(context: Context): NativeLayout {
        val binding = LayoutRemaxNativeAdBinding.inflate(LayoutInflater.from(context))
        binding.root.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        binding.collapseEmptyAssets()
        return NativeLayout(
            root = binding.root,
            title = binding.tvAdTitle,
            description = binding.tvAdDescription,
            icon = binding.ivAdIcon,
            media = binding.flMediaContainer,
            action = binding.btnAdCta,
            logoContainer = binding.flAdOptions,
        )
    }

    /**
     * 只按素材实际有无收起占位；不替换、不包裹 SDK 绑定的 View，也不设置点击监听。
     * 三处都由 SDK 的写入事件驱动，没有轮询或动画。
     */
    private fun LayoutRemaxNativeAdBinding.collapseEmptyAssets() {
        collapseEmptyMedia(stacked = stackMediaIfNarrow())
        // 平台可能不提供描述；空文本的 TextView 仍会占一行高度。
        tvAdDescription.isGone = tvAdDescription.text.isNullOrBlank()
        tvAdDescription.doAfterTextChanged { tvAdDescription.isGone = it.isNullOrBlank() }
        collapseEmptyIcon()
    }

    /**
     * 创建时一次性选定媒体位置，运行时不切换：
     * - 并排（默认）：120dp 方形媒体在起始侧，信息列在旁边，整张卡最矮。
     * - 堆叠：屏宽 < 360dp（扫描弹框此时只剩约 270dp）或字号 > 1.15 时，并排的信息列过窄，
     *   把媒体移到信息列下方改为全宽 × 120dp。此时 SDK 尚未接触这些 View，调整顺序不影响绑定。
     */
    private fun LayoutRemaxNativeAdBinding.stackMediaIfNarrow(): Boolean {
        val configuration = root.resources.configuration
        val stacked = configuration.screenWidthDp < SIDE_MEDIA_MIN_SCREEN_WIDTH_DP ||
            configuration.fontScale > SIDE_MEDIA_MAX_FONT_SCALE
        if (stacked) {
            adBody.orientation = LinearLayout.VERTICAL
            adBody.removeView(flMediaContainer)
            adBody.addView(flMediaContainer)
            adDetails.updateLayoutParams<LinearLayout.LayoutParams> {
                width = ViewGroup.LayoutParams.MATCH_PARENT
                weight = 0f
            }
            // 宽度先占满；高度仍为 0，背景不可见，直到素材挂入。
            flMediaContainer.updateLayoutParams<LinearLayout.LayoutParams> {
                width = ViewGroup.LayoutParams.MATCH_PARENT
            }
        }
        return stacked
    }

    /**
     * 媒体槽保持 VISIBLE（Pangle 不向 GONE 槽挂载素材），仅在 SDK 挂入/移除子 View 时展开或收起：
     * 并排为 120dp 方形 + 末端间距，堆叠为全宽 × 120dp + 上间距；两边都不小于 Google 视频要求的 120dp。
     */
    private fun LayoutRemaxNativeAdBinding.collapseEmptyMedia(stacked: Boolean) {
        val resources = root.resources
        val mediaSize = resources.getDimensionPixelSize(R.dimen.remax_native_media_size)
        val mediaSpacing = resources.getDimensionPixelSize(R.dimen.remax_native_media_spacing)
        flMediaContainer.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View, child: View) = update()
            override fun onChildViewRemoved(parent: View, child: View) = update()

            private fun update() {
                val hasMedia = flMediaContainer.isNotEmpty()
                val spacing = if (hasMedia) mediaSpacing else 0
                flMediaContainer.updateLayoutParams<LinearLayout.LayoutParams> {
                    height = if (hasMedia) mediaSize else 0
                    if (stacked) {
                        topMargin = spacing
                    } else {
                        width = height
                        marginEnd = spacing
                    }
                }
            }
        })
    }

    /** 低于该屏宽时，扫描弹框内并排信息列不足约 90dp，改为堆叠。 */
    private const val SIDE_MEDIA_MIN_SCREEN_WIDTH_DP = 360

    /** 系统“较大”字号（1.15）以上时，并排信息列每行字数过少，改为堆叠。 */
    private const val SIDE_MEDIA_MAX_FONT_SCALE = 1.15f

    /**
     * 图标可能同步设置（Google/MAX），也可能经 Glide 异步加载（Pangle/TopOn）。
     * ReMaxNativeIconView 在每次写入图片后回调；TopOn 用同 ID 容器替换图标 View 时由图标框的
     * 层级监听感知。两者都只切换图标框显隐，不改动 SDK 绑定的 View。注册后立即同步一次初始状态。
     */
    private fun LayoutRemaxNativeAdBinding.collapseEmptyIcon() {
        val sync = { adIconFrame.isVisible = adIconFrame.hasIconContent() }
        ivAdIcon.setOnContentChangedListener(sync)
        adIconFrame.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View, child: View) = sync()
            override fun onChildViewRemoved(parent: View, child: View) = sync()
        })
        sync()
    }

    /** TopOn 可能把图标 ImageView 换成携带平台 View 的同 ID 容器，此时视为已有图标。 */
    private fun ViewGroup.hasIconContent(): Boolean {
        val icon = getChildAt(0) ?: return false
        return icon !is ImageView || icon.drawable != null
    }
}
