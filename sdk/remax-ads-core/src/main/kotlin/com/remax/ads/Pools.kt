package com.remax.ads

internal class Pools(private val events: Events, private val main: (() -> Unit) -> Unit,
                     private val post: (() -> Unit) -> Unit, private val changed: () -> Unit) {
    private data class Entry(val pool: ManagedPool, val size: Int, val rule: TargetingRule?, val observable: Boolean, var failure: Long = 0)
    private val entries = mutableMapOf<AdUnit, Entry>()
    var version = 0L
        private set
    fun waiting(unit: AdUnit, since: Long): LoadState? {
        val entry = entries[unit] ?: return null
        if (entry.failure > since) return null
        return if (entry.observable) LoadState.WAITING else LoadState.WAITING_LEGACY_POOL
    }
    fun active(unit: AdUnit) = unit in entries
    fun start(adapter: AdAdapter, spec: LoadSpec, size: Int, rule: TargetingRule?) {
        val unit = spec.unit
        if (entries[unit]?.let { it.size == size && it.rule == rule } == true) return
        stop(unit)
        var current: ManagedPool? = null
        val fields = unit.fields() + ("ad_buff_size" to size)
        val exhausted = {
            main { if (current != null && entries[unit]?.pool === current) events.send(Event.EXHAUSTED, unit.format, fields) }
        }
        val pool = if (adapter is ObservablePoolAdapter) {
            adapter.openPool(spec, size, exhausted) { success ->
                post {
                    val entry = entries[unit]
                    if (entry != null && entry.pool === current) {
                        if (!success) entry.failure = ++version
                        changed()
                    }
                }
            }
        } else adapter.openPool(spec, size, exhausted)
        if (pool == null) return
        current = pool
        entries[unit] = Entry(pool, size, rule, adapter is ObservablePoolAdapter)
        events.send(Event.POOL_START, unit.format, fields)
        events.send(Event.CAPACITY, unit.format, fields)
    }
    fun candidate(unit: AdUnit): Candidate? {
        val pool = entries[unit]?.pool ?: return null
        if (!pool.ready()) return null
        return Candidate(unit, { pool.price }, true, null, pool::take)
    }
    fun stop(unit: AdUnit) {
        val entry = entries.remove(unit) ?: return
        entry.pool.stop()
        events.send(Event.POOL_STOP, unit.format, unit.fields() + ("ad_buff_size" to entry.size))
    }
    fun prune(remove: (AdUnit, Int, TargetingRule?) -> Boolean) {
        entries.filter { (u, e) -> remove(u, e.size, e.rule) }.keys.toList().forEach(::stop)
    }
}
