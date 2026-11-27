package com.remax.ads

import android.util.Log
import org.json.JSONObject

fun interface DiagnosticSink {
    fun record(name: String, attributes: Map<String, Any>)
}

/** Shared diagnostic dispatch for core and config-remote. */
object Diagnostics {
    /** Multi-line JSON for Logcat, files or a host debug viewer. */
    fun format(name: String, fields: Map<String, Any>): String = "$name\n" + JSONObject(fields).toString(2)

    fun config(name: String, fields: () -> Map<String, Any>) = emit("ReMaxConfig", name, fields)

    internal fun ad(name: String, fields: () -> Map<String, Any>) = emit("ReMax", name, fields)

    internal fun error(name: String, error: Throwable, fields: Map<String, Any> = emptyMap()) =
        ad(name) { fields + ("error_type" to error.javaClass.name) }

    private val dispatching = ThreadLocal<Boolean>()

    private fun emit(tag: String, name: String, fields: () -> Map<String, Any>) {
        val sink = ReMax.diagnosticSink
        val print = ReMax.logEnabled
        if ((!print && sink == null) || dispatching.get() == true) return
        dispatching.set(true)
        try {
            val attributes = fields()
            if (print) {
                try {
                    format(name, attributes).lineSequence().forEach { line ->
                        line.chunked(900).forEach { Log.d(tag, it) }
                    }
                } catch (error: Exception) {
                    Log.w(tag, "Cannot print $name", error)
                }
            }
            sink?.record(name, attributes)
        } catch (error: Exception) {
            if (print) Log.w(tag, "Diagnostic dispatch failed for $name", error)
        } finally {
            dispatching.remove()
        }
    }
}
