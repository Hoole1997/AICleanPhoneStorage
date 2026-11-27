package com.remax.ads

import android.content.SharedPreferences
import java.time.LocalDate

internal class Frequency(private val store: SharedPreferences) {
    private val reserved = mutableMapOf<Long, AdUnit>()
    private var sequence = 0L
    fun reason(unit: AdUnit, config: AdConfig, loading: Boolean = false): String? {
        val placement = Placement(unit.platform, unit.format)
        val matching = reserved.values.filter { it.format == unit.format }
        val totalKey = unit.format.wire
        val platformKey = "${unit.format.wire}.${unit.platform.wire}"
        fun limited(key: String, limit: Limit?, pending: Int): Boolean {
            if (limit == null) return false
            val today = LocalDate.now()
            return store.getInt("$key.$today.shows", 0).toLong() + pending >= limit.shows ||
                store.getInt("$key.$today.clicks", 0) >= limit.clicks
        }
        if (limited(totalKey, config.totals[unit.format], matching.size)) return "frequency_capped"
        val pending = matching.count { it.platform == unit.platform }
        val limit = config.limits[placement]
        if (limited(platformKey, limit, pending)) return "frequency_capped"
        if (!loading && limit != null && limit.intervalSeconds > 0) {
            val elapsedSeconds = (System.currentTimeMillis() - store.getLong("$platformKey.last", 0)) / 1000
            if (pending > 0 || elapsedSeconds < limit.intervalSeconds) return "frequency_capped"
        }
        return null
    }
    fun reserve(unit: AdUnit): Long = (++sequence).also { reserved[it] = unit }
    fun release(token: Long) { reserved.remove(token) }
    fun confirm(token: Long) { reserved.remove(token)?.let { count(it, "shows") } }
    fun click(unit: AdUnit) = count(unit, "clicks")
    private fun count(unit: AdUnit, kind: String) {
        val day = LocalDate.now().toString()
        val platform = "${unit.format.wire}.${unit.platform.wire}"
        val editor = store.edit()
        if (store.getString("day", null) != day) {
            store.all.keys.filter { it.endsWith(".shows") || it.endsWith(".clicks") }.forEach(editor::remove)
            editor.putString("day", day)
        }
        for (prefix in listOf(unit.format.wire, platform)) {
            val key = "$prefix.$day.$kind"
            editor.putInt(key, store.getInt(key, 0) + 1)
        }
        if (kind == "shows") editor.putLong("$platform.last", System.currentTimeMillis())
        editor.apply()
    }
}
