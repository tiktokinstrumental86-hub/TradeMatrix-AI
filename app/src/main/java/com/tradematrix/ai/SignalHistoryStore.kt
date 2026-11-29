package com.tradematrix.ai

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

object SignalHistoryStore {
    fun load(prefs: SharedPreferences): List<SignalHistoryItem> {
        val items = mutableListOf<SignalHistoryItem>()
        val raw = prefs.getString("signalHistory", "[]") ?: "[]"
        val array = runCatching { JSONArray(raw) }.getOrElse { return emptyList() }
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            items += SignalHistoryItem(
                row.optLong("atMillis"),
                row.optString("symbol"),
                row.optString("expiration"),
                row.optString("result"),
                row.opt("confidence").takeIf { it is Number }?.toString()?.toIntOrNull(),
                row.optString("direction"),
                row.optDouble("price", Double.NaN),
                row.optString("type", "CALCULATED"),
                row.optString("outcome", "PENDING"),
                row.optBoolean("isOtc", false),
                row.optJSONArray("factors")?.let { array ->
                    buildList { for (i in 0 until array.length()) add(array.optString(i)) }
                } ?: emptyList(),
            )
        }
        return items
    }

    fun add(prefs: SharedPreferences, item: SignalHistoryItem) {
        val items = (load(prefs).take(19) + item).reversed()
        val array = JSONArray()
        items.take(20).forEach {
            array.put(JSONObject().apply {
                put("atMillis", it.atMillis)
                put("symbol", it.symbol)
                put("expiration", it.expirationLabel)
                put("result", it.result)
                put("confidence", it.confidencePercent ?: JSONObject.NULL)
                put("direction", it.direction)
                put("price", if (it.price.isFinite()) it.price else JSONObject.NULL)
                put("type", it.type)
                put("outcome", it.outcome)
                put("isOtc", it.isOtc)
                put("factors", JSONArray(it.factors))
            })
        }
        prefs.edit().putString("signalHistory", array.toString()).apply()
    }
}
