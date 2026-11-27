package com.remax.ads

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** The adapter registers these views with its vendor SDK for impressions and clicks. */
data class NativeLayout(
    val root: ViewGroup, val title: TextView, val description: TextView,
    val icon: ImageView, val media: FrameLayout, val action: Button,
) {
    /** Optional dedicated slot for the platform's ad logo in a host-provided card. */
    var logoContainer: FrameLayout? = null
}
fun interface NativeRenderer {
    fun create(context: Context): NativeLayout
    companion object {
        val Default = NativeRenderer { context ->
            val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            root.addView(TextView(context).apply { text = "Ad" })
            val title = TextView(context)
            val body = TextView(context)
            val icon = ImageView(context)
            val media = FrameLayout(context)
            val action = Button(context)
            listOf<View>(title, body, icon, media, action).forEach(root::addView)
            NativeLayout(root, title, body, icon, media, action)
        }
    }
}
