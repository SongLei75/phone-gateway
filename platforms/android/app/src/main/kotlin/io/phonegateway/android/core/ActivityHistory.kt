package io.phonegateway.android.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Short, user-visible summaries. Never clear replay identifiers or pending work here. */
class ActivityHistory(context: Context) {
    private val prefs = context.getSharedPreferences("gateway_settings", Context.MODE_PRIVATE)
    data class Entry(val at: Long, val label: String, val detail: String)

    private fun items() = JSONArray(prefs.getString("history", "[]"))

    fun add(label: String, detail: String) = synchronized(lock) {
        val old = items()
        val next = JSONArray().put(JSONObject().put("at", System.currentTimeMillis())
            .put("label", label).put("result", identifiers.replace(detail, "••••").take(160)))
        for (i in 0 until minOf(29, old.length())) next.put(old.getJSONObject(i))
        prefs.edit().putString("history", next.toString()).apply()
    }

    fun recent(limit: Int = 30): List<Entry> {
        val data = items()
        return List(minOf(limit, data.length())) {
            val row = data.getJSONObject(it)
            Entry(row.getLong("at"), row.getString("label"), row.getString("result"))
        }
    }

    fun clear() = synchronized(lock) { prefs.edit().remove("history").apply() }

    companion object {
        private val lock = Any()
        private val identifiers = Regex("[0-9]{14,}")
    }
}
