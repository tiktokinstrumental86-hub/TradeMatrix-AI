package com.tradematrix.ai

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("tradematrix_v14", MODE_PRIVATE) }
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var pairSpinner: Spinner
    private lateinit var expirationSpinner: Spinner
    private lateinit var yahooStatus: TextView
    private lateinit var yahooResult: TextView
    private lateinit var pocketStatus: TextView
    private lateinit var pocketResult: TextView
    private lateinit var compareResult: TextView
    private lateinit var historyView: TextView
    private lateinit var ssidInput: EditText
    private var pocketAssets = linkedMapOf<String, JSONObject>()

    private var yahooSnapshot: MarketSnapshot? = null
    private var yahooConnected = false
    private var pocketAccountConfirmed = false
    private var pocketAccountId: String? = null
    private var pocketState = PocketConnectionState.DISCONNECTED
    private var pocketLatestPrice: Double? = null
    private var pocketLatestTimestamp = 0L
    private val pocketCandles = mutableListOf<Candle>()

    private val refreshRunnable = object : Runnable {
        override fun run() {
            refreshYahoo(showErrors = false)
            handler.postDelayed(this, 60_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            setBackgroundColor(0xFF151A1F.toInt())
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(0xFF151A1F.toInt()) }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF151A1F.toInt())
        }
        scroll.addView(content)

        content.addView(title("Trade Matrix AI", 28f))
        content.addView(title("Аналитический сканер · 2 независимых источника", 14f))

        content.addView(title("Валютная пара", 18f))
        pairSpinner = Spinner(this)
        val pairs = MarketDataRepository.instruments.map { it.displayName }
        pairSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, pairs)
        pairSpinner.setSelection(prefs.getInt("selectedPair", 0).coerceIn(0, pairs.lastIndex))
        content.addView(pairSpinner)

        content.addView(title("Время экспирации", 18f))
        expirationSpinner = Spinner(this)
        val expirations = MarketDataRepository.expirations.map { it.second }
        expirationSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, expirations)
        val savedExpiration = prefs.getInt("expirationSeconds", 60)
        val expIndex = MarketDataRepository.expirations.indexOfFirst { it.first == savedExpiration }.let {
            if (it >= 0) it else 0
        }
        expirationSpinner.setSelection(expIndex)
        content.addView(expirationSpinner)

        content.addView(title("YAHOO FINANCE", 20f))
        yahooStatus = TextView(this).apply {
            text = "Статус: НЕ ПОДКЛЮЧЕНО\nИсточник: Yahoo Chart API\nПоследняя котировка: —"
            textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xFF232A31.toInt())
            setPadding(12, 12, 12, 12)
        }
        content.addView(yahooStatus)
        content.addView(Button(this).apply {
            text = "ПОЛУЧИТЬ СИГНАЛ YAHOO FINANCE"
            setOnClickListener { requestYahooSignal() }
        })
        yahooResult = TextView(this)
        content.addView(resultText(yahooResult, "YAHOO РЕЗУЛЬТАТ\nНажмите для получения сигнала"))

        content.addView(title("POCKET OPTION", 20f))
        ssidInput = EditText(this).apply {
            hint = "Полный SSID auth payload (42[...])"
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9AA7B2.toInt())
            setBackgroundColor(0xFF232A31.toInt())
            setPadding(20, 16, 20, 16)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        content.addView(ssidInput)
        content.addView(Button(this).apply {
            text = "ПОДКЛЮЧИТЬ POCKET OPTION"
            setOnClickListener { verifyPocketAccount() }
        })
        pocketStatus = TextView(this).apply {
            text = "Состояние: НЕ ПОДКЛЮЧЕНО\nID аккаунта: не получен\nSSID: не введён"
            textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xFF232A31.toInt())
            setPadding(12, 12, 12, 12)
        }
        content.addView(pocketStatus)
        content.addView(Button(this).apply {
            text = "ПОЛУЧИТЬ СИГНАЛ POCKET OPTION"
            setOnClickListener { requestPocketSignal() }
        })
        pocketResult = TextView(this)
        content.addView(resultText(pocketResult, "POCKET РЕЗУЛЬТАТ\nПодключение ещё не подтверждено"))

        content.addView(title("СРАВНЕНИЕ ДВУХ ИСТОЧНИКОВ", 20f))
        content.addView(Button(this).apply {
            text = "СРАВНИТЬ АНАЛИЗ"
            setOnClickListener { compareSources() }
        })
        compareResult = TextView(this)
        content.addView(resultText(compareResult, "Сравнение ещё не выполнено"))

        content.addView(title("Факторы анализа", 18f))
        linkedMapOf(
            "useLevels" to "Support / resistance",
            "usePriceAction" to "Pin Bar / Engulfing",
            "useRsi" to "RSI",
            "useTrend" to "Краткосрочный тренд",
            "useVolatility" to "Волатильность",
        ).forEach { (key, label) ->
            content.addView(Switch(this).apply {
                text = label
                setTextColor(0xFFFFFFFF.toInt())
                isChecked = prefs.getBoolean(key, key == "useLevels" || key == "usePriceAction" || key == "useRsi")
                setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean(key, checked).apply() }
            })
        }

        content.addView(title("История сигналов", 18f))
        historyView = TextView(this).apply {
            text = formatHistory()
            textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xFF232A31.toInt())
            setPadding(12, 12, 12, 12)
        }
        content.addView(historyView)

        pairSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                prefs.edit().putInt("selectedPair", position).apply()
                refreshYahoo(showErrors = false)
                if (pocketAccountConfirmed) subscribePocketPair()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        expirationSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                MarketDataRepository.expirations.getOrNull(position)?.first?.let {
                    prefs.edit().putInt("expirationSeconds", it).apply()
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        handler.postDelayed(refreshRunnable, 60_000)
        refreshYahoo(showErrors = false)
    }

    override fun onDestroy() {
        handler.removeCallbacks(refreshRunnable)
        executor.execute {
            try {
                PocketPythonBridge.disconnect()
            } catch (_: Exception) {
                // Best-effort disconnect; no trading or order operations are used.
            }
        }
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun title(text: String, size: Float = 18f): TextView = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(0xFFFFFFFF.toInt())
        setPadding(0, 14, 0, 6)
    }

    private fun resultText(view: TextView, text: String): TextView = view.apply {
        this.text = text
        textSize = 16f
        setTextColor(0xFFFFFFFF.toInt())
        setBackgroundColor(0xFF232A31.toInt())
        setPadding(12, 12, 12, 12)
    }

    private fun verifyPocketAccount() {
        val ssid = ssidInput.text?.toString()?.trim().orEmpty()
        if (ssid.isBlank()) {
            pocketStatus.text = "Состояние: ОЖИДАНИЕ АВТОРИЗАЦИИ\nВведите ваш полный SSID auth payload. Пароль не запрашивается."
            return
        }
        pocketState = PocketConnectionState.VERIFYING_ACCOUNT
        pocketStatus.text = "Состояние: ПРОВЕРКА АККАУНТА\nPocketOptionApi подтверждает авторизацию через WebSocket…"
        executor.execute {
            val result = try {
                PocketPythonBridge.connect(ssid)
            } catch (error: Exception) {
                JSONObject().apply {
                    put("ok", false)
                    put("error", error.message ?: "Python bridge unavailable")
                }
            }
            handler.post {
                if (result.optBoolean("ok", false)) {
                    pocketAccountConfirmed = true
                    pocketAccountId = result.optString("account_id").takeIf { it.isNotBlank() }
                    pocketState = PocketConnectionState.ACCOUNT_CONFIRMED
                    pocketStatus.text = "Состояние: АККАУНТ ПОДТВЕРЖДЁН\n" +
                        "ID аккаунта: ${pocketAccountId ?: "получен сервером без ID"}\n" +
                        "Время сервера синхронизировано"
                    loadPocketAssets(result.optJSONObject("assets"))
                    subscribePocketPair()
                } else {
                    pocketAccountConfirmed = false
                    pocketAccountId = null
                    pocketState = PocketConnectionState.ERROR
                    pocketStatus.text = "Состояние: ОШИБКА ПОДКЛЮЧЕНИЯ\n" +
                        (result.optString("error", "PocketOptionApi did not confirm the session"))
                }
            }
        }
    }

    private fun loadPocketAssets(assetsObject: JSONObject?) {
        pocketAssets.clear()
        if (assetsObject == null) return
        val keys = assetsObject.keys()
        while (keys.hasNext()) {
            val symbol = keys.next()
            val info = assetsObject.optJSONObject(symbol) ?: continue
            if (info.optBoolean("is_available", false)) {
                pocketAssets[symbol] = info
            }
        }
    }

    private fun subscribePocketPair() {
        val symbol = pocketSymbol()
        if (symbol.isBlank()) return
        executor.execute {
            val result = try {
                PocketPythonBridge.subscribe(symbol, 60)
            } catch (error: Exception) {
                JSONObject().apply {
                    put("ok", false)
                    put("error", error.message ?: "Subscription failed")
                }
            }
            handler.post {
                if (result.optBoolean("ok", false)) {
                    pocketState = PocketConnectionState.CONNECTED
                    updatePocketStatus("PocketOptionApi подписан на $symbol")
                    refreshPocketMarket(showErrors = false)
                } else {
                    pocketState = PocketConnectionState.ERROR
                    pocketStatus.text = "Состояние: ОШИБКА ПОДКЛЮЧЕНИЯ\n" +
                        result.optString("error", "Не удалось подписаться на котировки")
                }
            }
        }
    }

    private fun updatePocketStatus(detail: String) {
        val stateText = when (pocketState) {
            PocketConnectionState.DISCONNECTED -> "НЕ ПОДКЛЮЧЕНО"
            PocketConnectionState.WAITING_AUTHORIZATION -> "ОЖИДАНИЕ АВТОРИЗАЦИИ"
            PocketConnectionState.WAITING_USER_CONFIRMATION -> "ОЖИДАНИЕ ПОДТВЕРЖДЕНИЯ ПОЛЬЗОВАТЕЛЯ"
            PocketConnectionState.VERIFYING_ACCOUNT -> "ПРОВЕРКА АККАУНТА"
            PocketConnectionState.ACCOUNT_CONFIRMED -> "АККАУНТ ПОДТВЕРЖДЁН"
            PocketConnectionState.ACCOUNT_ID_RECEIVED -> "ID АККАУНТА ПОЛУЧЕН"
            PocketConnectionState.CONNECTING -> "ПОДКЛЮЧЕНИЕ WEBSOCKET"
            PocketConnectionState.CONNECTED -> "WEBSOCKET ПОДКЛЮЧЁН"
            PocketConnectionState.RECEIVING_QUOTES -> "ПОЛУЧЕНИЕ КОТИРОВОК"
            PocketConnectionState.RECONNECTING -> "ПЕРЕПОДКЛЮЧЕНИЕ"
            PocketConnectionState.ERROR -> "ОШИБКА ПОДКЛЮЧЕНИЯ"
        }
        pocketStatus.text = "Состояние: $stateText\n" +
            "ID аккаунта: ${pocketAccountId ?: "не получен"}\n" +
            "Последняя котировка: ${pocketLatestPrice?.let { "%.5f".format(Locale.US, it) } ?: "—"}\n" +
            "$detail"
    }

    private fun refreshYahoo(showErrors: Boolean) {
        val instrument = currentInstrument()
        executor.execute {
            val loaded = MarketDataRepository.fetch(instrument)
            handler.post {
                loaded.fold(
                    onSuccess = { snapshot ->
                        yahooSnapshot = snapshot
                        yahooConnected = true
                        val age = (System.currentTimeMillis() - snapshot.timestampMillis).coerceAtLeast(0)
                        val ageText = "${age / 60_000} мин"
                        val candleCount = snapshot.candles.size
                        yahooStatus.text = "Статус: ${if (age <= 5 * 60_000) "ПОДКЛЮЧЕНО" else "ДАННЫЕ УСТАРЕЛИ"}\n" +
                            "Пара: ${snapshot.displayName}\nИсточник: YAHOO FINANCE (periodic HTTP polling)\n" +
                            "Цена: ${"%.5f".format(Locale.US, snapshot.currentPrice)}\n" +
                            "Последнее обновление: ${formatMillis(snapshot.timestampMillis)}\n" +
                            "Возраст свечи: $ageText\nСвечей получено: $candleCount\n" +
                            "Обновление каждые 60 секунд; не WebSocket"
                    },
                    onFailure = { error ->
                        yahooConnected = false
                        yahooStatus.text = "Статус: НЕ ПОДКЛЮЧЕНО\nИсточник: YAHOO FINANCE\n${error.message}"
                        if (showErrors) Toast.makeText(this, error.message, Toast.LENGTH_LONG).show()
                    },
                )
            }
        }
    }

    private fun requestYahooSignal() {
        refreshAndAnalyzeYahoo()
    }

    private fun refreshAndAnalyzeYahoo(onResult: ((SourceAnalysisResult) -> Unit)? = null) {
        val instrument = currentInstrument()
        val expiration = currentExpiration()
        executor.execute {
            val loaded = MarketDataRepository.fetch(instrument)
            handler.post {
                loaded.fold(
                    onSuccess = { snapshot ->
                        yahooSnapshot = snapshot
                        yahooConnected = true
                        val result = YahooAnalysisEngine.analyze(snapshot, expiration.first, strategyConfig())
                        val text = formatSourceResult("YAHOO FINANCE", instrument.displayName, expiration.second, result)
                        yahooStatus.text = "Статус: ${if (result.available) "ПОДКЛЮЧЕНО" else "ДАННЫЕ УСТАРЕЛИ"}\n" +
                            "Пара: ${snapshot.displayName}\nИсточник: YAHOO FINANCE (HTTP polling)\n" +
                            "Цена: ${"%.5f".format(Locale.US, snapshot.currentPrice)}\n" +
                            "Последнее обновление: ${formatMillis(snapshot.timestampMillis)}\n" +
                            "Возраст свечи: ${(System.currentTimeMillis() - snapshot.timestampMillis).coerceAtLeast(0) / 60_000} мин\n" +
                            "Свечей получено: ${snapshot.candles.size}"
                        yahooResult.text = text
                        addHistory(instrument.displayName, expiration.second, result.direction?.name ?: "НЕТ СИГНАЛА", result.confidencePercent)
                        onResult?.invoke(result)
                    },
                    onFailure = { error ->
                        yahooConnected = false
                        val result = SourceAnalysisResult(
                            null, null, emptyList(), Double.NaN, 0,
                            0, false, "Yahoo Finance недоступен: ${error.message}",
                        )
                        yahooResult.text = "НЕТ СИГНАЛА\nИсточник: YAHOO FINANCE\n${error.message}"
                        yahooStatus.text = "Статус: НЕ ПОДКЛЮЧЕНО\n${error.message}"
                        addHistory(instrument.displayName, expiration.second, "НЕТ СИГНАЛА", null)
                        onResult?.invoke(result)
                    },
                )
            }
        }
    }

    private fun pocketSymbol(): String {
        val display = currentInstrument().displayName.replace("/", "")
        val otc = "${display}_otc"
        if (pocketAssets.containsKey(otc)) return otc
        if (pocketAssets.containsKey(display)) return display
        return otc
    }

    private fun refreshPocketMarket(showErrors: Boolean, onComplete: (() -> Unit)? = null) {
        if (!pocketAccountConfirmed) {
            pocketState = PocketConnectionState.ERROR
            pocketStatus.text = "Состояние: ОШИБКА ПОДКЛЮЧЕНИЯ\nPocket Option не авторизован"
            onComplete?.invoke()
            return
        }
        val symbol = pocketSymbol()
        executor.execute {
            val result = try {
                PocketPythonBridge.subscribe(symbol, 60)
                PocketPythonBridge.market(symbol, 60, 45000, 1)
            } catch (error: Exception) {
                JSONObject().apply {
                    put("ok", false)
                    put("error", error.message ?: "Market request failed")
                }
            }
            handler.post {
                if (result.optBoolean("ok", false)) {
                    pocketCandles.clear()
                    val candles = result.optJSONArray("candles")
                    if (candles != null) {
                        for (i in 0 until candles.length()) {
                            val candle = candles.optJSONObject(i) ?: continue
                            val time = candle.optLong("time", candle.optLong("timestamp", 0L))
                            val open = candle.optDouble("open", Double.NaN)
                            val high = candle.optDouble("high", Double.NaN)
                            val low = candle.optDouble("low", Double.NaN)
                            val close = candle.optDouble("close", Double.NaN)
                            if (time > 0 && open.isFinite() && high.isFinite() &&
                                low.isFinite() && close.isFinite() && open > 0 &&
                                high >= low && close > 0
                            ) {
                                pocketCandles += Candle(time, open, high, low, close)
                            }
                        }
                        while (pocketCandles.size > 120) pocketCandles.removeAt(0)
                    }
                    val ticks = result.optJSONArray("ticks")
                    if (ticks != null && ticks.length() > 0) {
                        val last = ticks.optJSONArray(ticks.length() - 1)
                        if (last != null) {
                            pocketLatestTimestamp = last.optLong(0)
                            pocketLatestPrice = last.optDouble(1, Double.NaN).takeIf { it.isFinite() && it > 0 }
                        }
                    }
                    if (pocketLatestTimestamp <= 0 && pocketCandles.isNotEmpty()) {
                        pocketLatestTimestamp = pocketCandles.last().startBucket
                        pocketLatestPrice = pocketCandles.last().close
                    }
                    pocketState = if (pocketCandles.isNotEmpty() && pocketLatestPrice != null) {
                        PocketConnectionState.RECEIVING_QUOTES
                    } else {
                        PocketConnectionState.CONNECTED
                    }
                    updatePocketStatus("Реальные котировки и свечи Pocket Option обновлены")
                } else {
                    pocketState = PocketConnectionState.ERROR
                    pocketStatus.text = "Состояние: ОШИБКА ПОДКЛЮЧЕНИЯ\n" +
                        result.optString("error", "PocketOptionApi не получил рыночные данные")
                    if (showErrors) Toast.makeText(this, result.optString("error"), Toast.LENGTH_LONG).show()
                }
                onComplete?.invoke()
            }
        }
    }

    private fun requestPocketSignal() {
        refreshPocketMarket(showErrors = true, onComplete = {
            calculatePocketSignal()
        })
    }

    private fun calculatePocketSignal() {
        val instrument = currentInstrument()
        val expiration = currentExpiration()
        val result = PocketAnalysisEngine.analyze(
            instrument.displayName,
            pocketState == PocketConnectionState.RECEIVING_QUOTES ||
                pocketState == PocketConnectionState.CONNECTED,
            pocketAccountConfirmed,
            pocketCandles,
            pocketLatestPrice,
            pocketLatestTimestamp,
            expiration.first,
            strategyConfig(),
        )
        pocketResult.text = formatSourceResult("POCKET OPTION", instrument.displayName, expiration.second, result)
        pocketResult.setTextColor(
            when (result.direction) {
                Direction.CALL -> 0xFF35D07F.toInt()
                Direction.PUT -> 0xFFFF5A67.toInt()
                null -> 0xFFB0BAC5.toInt()
            }
        )
        addHistory(instrument.displayName, expiration.second, result.direction?.name ?: "НЕТ СИГНАЛА", result.confidencePercent)
    }

    private fun compareSources() {
        val instrument = currentInstrument()
        val expiration = currentExpiration()
        refreshAndAnalyzeYahoo { yahoo ->
            val pocket = PocketAnalysisEngine.analyze(
                instrument.displayName,
                pocketState == PocketConnectionState.RECEIVING_QUOTES ||
                    pocketState == PocketConnectionState.CONNECTED,
                pocketAccountConfirmed,
                pocketCandles,
                pocketLatestPrice,
                pocketLatestTimestamp,
                expiration.first,
                strategyConfig(),
            )
            val outcome = SourceComparisonEngine.compare(yahoo, pocket)
            val outcomeText = when (outcome) {
                ComparisonOutcome.BOTH_CALL -> "ОБА ИСТОЧНИКА CALL"
                ComparisonOutcome.BOTH_PUT -> "ОБА ИСТОЧНИКА PUT"
                ComparisonOutcome.SIGNALS_MATCH -> "СИГНАЛЫ СОВПАДАЮТ"
                ComparisonOutcome.CONTRADICTION -> "СИГНАЛЫ ПРОТИВОРЕЧАТ ДРУГ ДРУГУ"
                ComparisonOutcome.INSUFFICIENT_DATA -> "НЕДОСТАТОЧНО ДАННЫХ"
                ComparisonOutcome.ONE_SOURCE_NOT_CONNECTED -> "ОДИН ИЗ ИСТОЧНИКОВ НЕ ПОДКЛЮЧЁН"
                ComparisonOutcome.ONE_SOURCE_STALE -> "ОДИН ИЗ ИСТОЧНИКОВ ПЕРЕДАЁТ УСТАРЕВШИЕ ДАННЫЕ"
            }
            val syncWarning = synchronizationWarning(yahoo, pocket)
            compareResult.text = "ИТОГ: $outcomeText\nПара: ${instrument.displayName}\nЭкспирация: ${expiration.second}\n\n" +
                "YAHOO: ${yahoo.direction?.name ?: "NO SIGNAL"} · ${yahoo.confidencePercent?.let { "$it%" } ?: "—"}\n" +
                "Цена: ${validPrice(yahoo.price)} · Время: ${formatMillis(yahoo.timestampMillis)} · Возраст: ${sourceAge(yahoo.timestampMillis)} мин\n" +
                "Причина: ${yahoo.reason}\n\n" +
                "POCKET: ${pocket.direction?.name ?: "NO SIGNAL"} · ${pocket.confidencePercent?.let { "$it%" } ?: "—"}\n" +
                "Цена: ${validPrice(pocket.price)} · Время: ${formatMillis(pocket.timestampMillis)} · Возраст: ${sourceAge(pocket.timestampMillis)} мин\n" +
                "Причина: ${pocket.reason}\n\n" +
                (syncWarning ?: "Совмещение котировок проверено.") +
                "\nСовпадение не гарантирует прибыль."
        }
    }

    private fun synchronizationWarning(yahoo: SourceAnalysisResult, pocket: SourceAnalysisResult): String? {
        if (!yahoo.available || !pocket.available || yahoo.timestampMillis <= 0 || pocket.timestampMillis <= 0) return null
        val timeDeltaMinutes = kotlin.math.abs(yahoo.timestampMillis - pocket.timestampMillis) / 60_000
        if (timeDeltaMinutes > 10) return "ИСТОЧНИКИ НЕ СИНХРОНИЗИРОВАНЫ — СРАВНЕНИЕ НЕДОСТОВЕРНО"
        if (yahoo.price.isFinite() && pocket.price.isFinite() && yahoo.price > 0) {
            val divergence = kotlin.math.abs(yahoo.price - pocket.price) / yahoo.price
            if (divergence > 0.005) return "ОБНАРУЖЕНО РАСХОЖДЕНИЕ КОТИРОВОК"
        }
        return null
    }

    private fun strategyConfig(): StrategyConfig {
        return StrategyConfig(
            expirationSeconds = currentExpiration().first,
            useLevels = prefs.getBoolean("useLevels", true),
            usePriceAction = prefs.getBoolean("usePriceAction", true),
            useRsi = prefs.getBoolean("useRsi", true),
            useTrend = prefs.getBoolean("useTrend", false),
            useVolatility = prefs.getBoolean("useVolatility", false),
        )
    }

    private fun formatSourceResult(source: String, pair: String, expiration: String, result: SourceAnalysisResult): String {
        val direction = result.direction?.name ?: "НЕТ СИГНАЛА"
        val confidence = result.confidencePercent?.let { "$it% (не вероятность прибыли)" } ?: "—"
        val reasons = if (result.reasons.isEmpty()) result.reason else result.reasons.joinToString("\n")
        return "$direction\nИсточник: $source\nПара: $pair\nЭкспирация: $expiration\n" +
            "Цена: ${validPrice(result.price)}\nВремя: ${formatMillis(result.timestampMillis)}\n" +
            "Возраст: ${sourceAge(result.timestampMillis)} мин\nСвечей: ${result.candleCount}\n" +
            "Уверенность: $confidence\nПричины:\n$reasons"
    }

    private fun currentInstrument() = MarketDataRepository.instruments[pairSpinner.selectedItemPosition]
    private fun currentExpiration() = MarketDataRepository.expirations[expirationSpinner.selectedItemPosition]
    private fun validPrice(price: Double): String =
        if (price.isFinite() && price > 0) "%.5f".format(Locale.US, price) else "—"
    private fun sourceAge(timestampMillis: Long): String =
        if (timestampMillis <= 0) "—" else ((System.currentTimeMillis() - timestampMillis).coerceAtLeast(0) / 60_000).toString()
    private fun formatMillis(timestampMillis: Long): String =
        if (timestampMillis <= 0) "—"
        else SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(timestampMillis))

    private fun addHistory(symbol: String, expiration: String, result: String, confidence: Int?) {
        SignalHistoryStore.add(prefs, SignalHistoryItem(System.currentTimeMillis(), symbol, expiration, result, confidence))
        historyView.text = formatHistory()
    }

    private fun formatHistory(): String {
        val items = SignalHistoryStore.load(prefs)
        if (items.isEmpty()) return "Сигналов пока нет"
        val formatter = SimpleDateFormat("MM-dd HH:mm", Locale.US)
        return items.joinToString("\n") {
            val confidence = it.confidencePercent?.let { value -> " · $value%" } ?: ""
            "${formatter.format(Date(it.atMillis))} · ${it.symbol} · ${it.expirationLabel} · ${it.result}$confidence"
        }
    }
}
