package com.tradematrix.ai

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("strategy", MODE_PRIVATE) }
    private val status by lazy { TextView(this) }
    private val assetInput by lazy { EditText(this) }
    private val candleInput by lazy { EditText(this) }
    private val factorsInput by lazy { EditText(this) }
    private val expirationInput by lazy { EditText(this) }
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
            text = "Local OHLC signal analysis · Android"
            textSize = 15f; setPadding(0, 4, 0, 20)
        })
        content.addView(status.apply {
            textSize = 16f
            text = "POCKET OPTION: НЕ ПОДКЛЮЧЕНА\nНет подтвержденного официального API или live market-data feed."
            setPadding(14, 14, 14, 14)
        })
        content.addView(Button(this).apply {
            text = "ПОДКЛЮЧИТЬ POCKET OPTION"
            setOnClickListener {
                status.text = "POCKET OPTION: ОЖИДАЕТСЯ РУЧНАЯ АВТОРИЗАЦИЯ\n" +
                    "Открыт официальный сайт. Приложение не запрашивает пароли и не подтверждает подключение до получения поддерживаемого market-data feed."
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://pocketoption.com/")))
            }
        })
        content.addView(TextView(this).apply {
            text = "Market data"; textSize = 20f; setPadding(0, 22, 0, 8)
        })
        content.addView(assetInput.apply {
            hint = "Asset code"
            setText(prefs.getString("assetCode", "MANUAL"))
            setPadding(0, 10, 0, 10)
        })
        content.addView(expirationInput.apply {
            hint = "Время экспирации"
            setText(prefs.getString("expiration", "60 seconds"))
            setPadding(0, 10, 0, 10)
        })
        content.addView(candleInput.apply {
            hint = "OHLC rows: open,high,low,close"
            setText(prefs.getString("ohlcText", ""))
            minLines = 4
            setSingleLine(false)
            setPadding(0, 10, 0, 10)
        })
        content.addView(TextView(this).apply {
            text = "Strategy factors"; textSize = 20f; setPadding(0, 22, 0, 8)
        })
        switches.forEach { (key, label) ->
            content.addView(Switch(this).apply {
                text = label
                isChecked = prefs.getBoolean(
                    key,
                    when (key) { "useLevels", "usePriceAction", "useRsi" -> true; else -> false },
                )
                setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean(key, checked).apply() }
            })
        }
        content.addView(factorsInput.apply {
            hint = "Minimum agreeing factors (1-5)"
            setText(prefs.getInt("minFactors", 1).toString())
            setPadding(0, 10, 0, 10)
        })
        content.addView(TextView(this).apply {
            text = "Введите закрытые свечи вручную. Live-данные не имитируются."
            textSize = 14f
            setPadding(0, 12, 0, 12)
        })
        content.addView(Button(this).apply {
            text = "ПОЛУЧИТЬ СИГНАЛ"
            setOnClickListener { analyzeCandles() }
        })
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun analyzeCandles() {
        val assetCode = assetInput.text.toString().trim()
        if (assetCode.isEmpty()) {
            Toast.makeText(this, "Enter an asset code", Toast.LENGTH_SHORT).show()
            return
        }
        val expiration = expirationInput.text.toString().trim()
        if (expiration.isEmpty()) {
            Toast.makeText(this, "Enter expiration time", Toast.LENGTH_SHORT).show()
            return
        }

        val minFactors = factorsInput.text.toString().toIntOrNull()?.coerceIn(1, 5)
        if (minFactors == null) {
            Toast.makeText(this, "Minimum factors must be a number from 1 to 5", Toast.LENGTH_SHORT).show()
            return
        }

        val parseResult = SignalEngine.parseCandles(candleInput.text.toString())
        val candles = parseResult.getOrElse {
            status.text = "Input error: ${it.message}"
            Toast.makeText(this, it.message, Toast.LENGTH_LONG).show()
            return
        }

        val cfg = StrategyConfig(
            minFactors = minFactors,
            useLevels = prefs.getBoolean("useLevels", true),
            usePriceAction = prefs.getBoolean("usePriceAction", true),
            useRsi = prefs.getBoolean("useRsi", true),
            useTrend = prefs.getBoolean("useTrend", false),
            useVolatility = prefs.getBoolean("useVolatility", false),
        )
        prefs.edit()
            .putString("assetCode", assetCode)
            .putString("ohlcText", candleInput.text.toString())
            .putString("expiration", expiration)
            .putInt("minFactors", minFactors)
            .apply()

        val signal = SignalEngine.detectSignal(assetCode, candles, cfg)
        status.text = if (signal == null) {
            "НЕТ КАЧЕСТВЕННОГО СИГНАЛА\nВалютная пара: $assetCode\nЭкспирация: $expiration\nСвечей проанализировано: ${candles.size}"
        } else {
            "Сигнал: ${signal.direction}\nВалютная пара: $assetCode\nЭкспирация: $expiration\nУверенность: ${signal.confidencePercent}%\nПричины:\n${signal.reasons.joinToString("\n")}"
        }
    }
}
