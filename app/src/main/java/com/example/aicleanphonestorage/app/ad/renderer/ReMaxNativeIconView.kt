package com.example.aicleanphonestorage.app.ad.renderer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.net.Uri
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatImageView

/**
 * 原生广告图标位。各平台可能同步写入，也可能经 Glide 等稍后异步写入；
 * 图标框 GONE 时子 View 不参与布局，无法靠布局回调感知，所以在每次写入图片后直接通知。
 * 只追加回调，不改变绘制、尺寸或点击，SDK 仍按普通 ImageView 绑定。
 */
class ReMaxNativeIconView
@JvmOverloads
constructor(context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0) :
    AppCompatImageView(context, attrs, defStyleAttr) {
    // 父类构造期间可能已设置 src，此时监听尚为空，安全跳过；注册后由渲染器主动同步一次。
    private var onContentChanged: (() -> Unit)? = null

    fun setOnContentChangedListener(listener: (() -> Unit)?) {
        onContentChanged = listener
    }

    override fun setImageDrawable(drawable: Drawable?) {
        super.setImageDrawable(drawable)
        onContentChanged?.invoke()
    }

    override fun setImageBitmap(bm: Bitmap?) {
        super.setImageBitmap(bm)
        onContentChanged?.invoke()
    }

    override fun setImageResource(resId: Int) {
        super.setImageResource(resId)
        onContentChanged?.invoke()
    }

    override fun setImageURI(uri: Uri?) {
        super.setImageURI(uri)
        onContentChanged?.invoke()
    }
}
