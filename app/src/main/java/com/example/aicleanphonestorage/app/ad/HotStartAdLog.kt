package com.example.aicleanphonestorage.app.ad

import android.util.Log

/** 热启动诊断统一 Tag；仅在生命周期事件/限频查询时输出，不轮询、不记录通知或广告 ID。 */
internal object HotStartAdLog {
    const val TAG = "HotStartAds"

    fun event(message: String) { Log.i(TAG, message) }
    fun failure(message: String, error: Throwable) { Log.w(TAG, message, error) }

}
