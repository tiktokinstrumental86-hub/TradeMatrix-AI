package com.tradematrix.ai

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("strategy", MODE_PRIVATE) }
    private val status by lazy { TextView(this) }
    private val switches = linkedMapOf(
        "useLevels" to "Support / resistance",
        "usePriceAction" to "Price Action",
        "useRsi" to "RSI",
        "useTrend" to "Trend filter",
        "useVolatility" to "Volatility spike",
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 28, 24, 24) }
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(content)
        content.addView(TextView(this).apply { text = "Trade Matrix AI"; textSize = 28f })
        content.addView(TextView(this).apply {
            text = "PocketOption signal analysis · Android"
            textSize = 15f; setPadding(0, 4, 0, 20)
        })
        content.addView(status.apply {
            textSize = 16f; text = "Connection: not configured\nNo live quotes or signals are being received."
            setPadding(14, 14, 14, 14)
        })
        content.addView(TextView(this).apply {
            text = "Strategy factors (saved on this device)"; textSize = 20f; setPadding(0, 22, 0, 8)
        })
        switches.forEach { (key, label) ->
            content.addView(Switch(this).apply {
                text = label
                isChecked = prefs.getBoolean(key, when (key) { "useLevels", "usePriceAction", "useRsi" -> true; else -> false })
                setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean(key, checked).apply() }
            })
        }
        content.addView(TextView(this).apply {
            text = "Original defaults: timeframe 60s · buffer 120 · levels lookback 60 · RSI 14 · minimum factors 1 · cooldown 60s."
            textSize = 14f; setPadding(0, 18, 0, 14)
        })
        content.addView(TextView(this).apply {
            text = "Live PocketOption connection, complete OTC catalog, candle history, adjustable numeric parameters, signal feed and background monitoring are not yet integrated. This build does not use simulated quotes."
            textSize = 14f; setPadding(0, 8, 0, 20)
        })
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }
}
