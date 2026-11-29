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
    private lateinit var pocketStatus: TextView
    private lateinit var pocketResult: TextView
    private lateinit var syncStatus: TextView
    private lateinit var historyView: TextView
    private lateinit var ssidInput: EditText
    private var pocketAssets = linkedMapOf<String, JSONObject>()

    private var pocketAccountConfirmed = false
    private var pocketAccountId: String? = null
    private var pocketAccountType = "—"
    private var pocketTimeSynced = false
    private var pocketServerTimestamp = 0L
    private var pocketState = PocketConnectionState.DISCONNECTED
    private var pocketLatestPrice: Double? = null
    private var pocketLatestTimestamp = 0L
    private val pocketCandles = mutableListOf<Candle>()
    private var signalExpiresMillis = 0L
    private var signalEndPrice: Double? = null
    private var signalResultChecked = false
    private var serverTimeConfirmedMillis = 0L
    private var localTimeConfirmedMillis = 0L
    private var refreshTick = 0

    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (pocketAccountConfirmed) {
                refreshTick++
                if (refreshTick % 15 == 0) refreshPocketMarket(showErrors = false)
                if (refreshTick % 5 == 0) refreshDealStatus()
            }
            updateSignalCountdown()
            handler.postDelayed(this, 1_000)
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
        content.addView(title("Аналитический сканер · Pocket Option", 14f))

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

        content.addView(title("POCKET OPTION", 20f))
        content.addView(Button(this).apply {
            text = "ПОДКЛЮЧИТЬ POCKET OPTION"
            setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://pocketoption.com/en/cabinet/demo-quick-high-low")))
            }
        })
        ssidInput = EditText(this).apply {
            hint = "Вставьте полный пакет авторизации Pocket Option"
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
            text = "POCKET OPTION: DISCONNECTED\nТип аккаунта: —\nID аккаунта: не получен\n" +
                "Авторизация: не подтверждена\nWebSocket: отключён\nКотировки: недоступны\n" +
                "Последнее обновление: —\nСинхронизация времени: не подтверждена"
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
        syncStatus = TextView(this).apply {
            text = "Синхронизация: ручной режим\nВалюта и экспирация выбираются вручную."
            textSize = 13f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xFF232A31.toInt())
            setPadding(12, 12, 12, 12)
        }
        content.addView(syncStatus)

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
                if (pocketAccountConfirmed) subscribePocketPair()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        expirationSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                MarketDataRepository.expirations.getOrNull(position)?.first?.let {
                    prefs.edit().putInt("expirationSeconds", it).apply()
                }
                if (pocketAccountConfirmed) subscribePocketPair()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        handler.postDelayed(refreshRunnable, 1_000)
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
            pocketStatus.text = "Состояние: ОЖИДАНИЕ АВТОРИЗАЦИИ\nВставьте полный пакет авторизации. Пароль не запрашивается."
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
                    put("code", "PYTHON_BRIDGE_ERROR")
                    put("error", "Python bridge unavailable: ${error.javaClass.simpleName}")
                }
            }
            handler.post {
                if (result.optBoolean("ok", false)) {
                    pocketAccountConfirmed = true
                    pocketAccountId = result.optString("account_id").takeIf { it.isNotBlank() }
                    pocketAccountType = result.optString("account_type", "—")
                    pocketTimeSynced = result.optBoolean("time_synced", false)
                    pocketServerTimestamp = result.optLong("server_timestamp", 0L).let { if (it > 1_000_000_000_000) it else it * 1000 }
                    pocketState = PocketConnectionState.ACCOUNT_CONFIRMED
                    loadPocketAssets(result.optJSONObject("assets"))
                    updatePocketStatus("Сервер подтвердил авторизацию")
                    subscribePocketPair()
                } else {
                    pocketAccountConfirmed = false
                    pocketAccountId = null
                    pocketState = PocketConnectionState.ERROR
                    val code = result.optString("code", "WEBSOCKET_CONNECT_ERROR")
                    pocketStatus.text = "Состояние: ОШИБКА ПОДКЛЮЧЕНИЯ\n" +
                        "$code\n" +
                        result.optString("error", "PocketOptionApi did not confirm the session")
                }
            }
        }
    }

    private fun loadPocketAssets(assetsObject: JSONObject?) {
        pocketAssets.clear()
        if (assetsObject == null) return
        val keys = assetsObject.keys()
        val syncedNames = mutableListOf<String>()
        var expirationSyncAvailable = false
        while (keys.hasNext()) {
            val symbol = keys.next()
            val info = assetsObject.optJSONObject(symbol) ?: continue
            if (info.optBoolean("is_available", false)) {
                pocketAssets[symbol] = info
                val name = info.optString("name", symbol)
                syncedNames += "$name [${if (symbol.endsWith("_otc")) "OTC" else "обычный"}]"
                val timeframes = info.optJSONArray("timeframes")
                if (timeframes != null && timeframes.length() > 0) expirationSyncAvailable = true
            }
        }
        syncStatus.text = if (syncedNames.isEmpty()) {
            "POCKET OPTION SYNC\nASSETS: MANUAL SELECTION\n" +
                "EXPIRATION: MANUAL SELECTION\nИспользуется ручной список."
        } else {
            "POCKET OPTION SYNC\nASSETS: SYNCHRONIZED (${syncedNames.size} доступно)\n" +
                "EXPIRATION: ${if (expirationSyncAvailable) "SYNCHRONIZED" else "MANUAL SELECTION"}\n" +
                syncedNames.take(12).joinToString("\n")
        }
    }

    private fun subscribePocketPair() {
        val symbol = pocketSymbol()
        if (symbol.isBlank()) return
        val period = currentExpiration().first
        executor.execute {
            val result = try {
                PocketPythonBridge.subscribe(symbol, period)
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
        val connected = pocketAccountConfirmed && (
            pocketState == PocketConnectionState.CONNECTED ||
                pocketState == PocketConnectionState.RECEIVING_QUOTES
            )
        val quotes = pocketLatestPrice != null &&
            pocketLatestTimestamp > 0 &&
            (System.currentTimeMillis() - pocketLatestTimestampMillis()).coerceAtLeast(0) <= 5 * 60_000
        val serverMillis = serverTimeMillis()
        val localMillis = System.currentTimeMillis()
        val timeDelta = if (pocketTimeSynced && serverMillis > 0) {
            kotlin.math.abs(serverMillis - localMillis) / 1000
        } else null
        pocketStatus.text =
            "POCKET OPTION: ${if (connected) "CONNECTED" else "DISCONNECTED"}\n" +
            "POCKET OPTION CONNECTION\n" +
            "Состояние: $stateText\n" +
            "Тип аккаунта: $pocketAccountType\n" +
            "DEMO / REAL: $pocketAccountType\n" +
            "ID аккаунта: ${pocketAccountId ?: "не получен сервером"}\n" +
            "Авторизация: ${if (pocketAccountConfirmed) "CONFIRMED" else "NOT CONFIRMED"}\n" +
            "WebSocket: ${if (connected) "CONNECTED" else "DISCONNECTED"}\n" +
            "ASSETS: ${if (pocketAssets.isNotEmpty()) "SYNCHRONIZED" else "MANUAL SELECTION"}\n" +
            "EXPIRATION: MANUAL SELECTION\n" +
            "Котировки: ${if (quotes) "RECEIVING" else "UNAVAILABLE"}\n" +
            "Последняя котировка: ${pocketLatestPrice?.let { "%.5f".format(Locale.US, it) } ?: "—"}\n" +
            "Последнее обновление: ${if (pocketLatestTimestamp > 0) formatMillis(pocketLatestTimestampMillis()) else "—"}\n" +
            "Синхронизация времени: ${if (pocketTimeSynced) "CONFIRMED" else "NOT CONFIRMED"}\n" +
            "SERVER TIME: ${if (pocketTimeSynced) formatMillis(serverMillis) else "NOT SYNCHRONIZED"}\n" +
            "LOCAL TIME: ${formatMillis(localMillis)}\n" +
            "TIME DIFFERENCE: ${timeDelta?.let { "$it sec" } ?: "—"}\n" +
            "$detail"
    }

    private fun pocketSymbol(): String {
        val instrument = currentInstrument()
        if (pocketAssets.containsKey(instrument.symbol)) return instrument.symbol
        val fallback = instrument.symbol
        if (pocketAssets.containsKey(fallback)) return fallback
        return fallback
    }

    private fun refreshPocketMarket(showErrors: Boolean, onComplete: (() -> Unit)? = null) {
        if (!pocketAccountConfirmed) {
            pocketState = PocketConnectionState.ERROR
            pocketStatus.text = "Состояние: ОШИБКА ПОДКЛЮЧЕНИЯ\nPocket Option не авторизован"
            onComplete?.invoke()
            return
        }
        val symbol = pocketSymbol()
        val period = currentExpiration().first
        executor.execute {
            val result = try {
                PocketPythonBridge.subscribe(symbol, period)
                PocketPythonBridge.market(symbol, period, 45000, 1)
            } catch (error: Exception) {
                JSONObject().apply {
                    put("ok", false)
                    put("error", error.message ?: "Market request failed")
                }
            }
            handler.post {
                if (result.optBoolean("ok", false)) {
                    pocketTimeSynced = result.optBoolean("time_synced", pocketTimeSynced)
                    pocketServerTimestamp = result.optLong("server_timestamp", pocketServerTimestamp)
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
                            val rawTimestamp = last.optLong(0)
                            pocketLatestTimestamp = if (rawTimestamp > 1_000_000_000_000L) rawTimestamp / 1000 else rawTimestamp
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
        val formationMillis = if (pocketTimeSynced && serverTimeMillis() > 0) serverTimeMillis() else System.currentTimeMillis()
        signalExpiresMillis = formationMillis + expiration.first * 1000L
        signalEndPrice = null
        signalResultChecked = false
        val countdown = formatCountdown(signalExpiresMillis - formationMillis)
        pocketResult.text = formatSourceResult("POCKET OPTION", instrument.displayName, expiration.second, result) +
            "\nВремя формирования: ${formatMillis(formationMillis)}" +
            "\nПредполагаемый вход: ${formatMillis(formationMillis)}" +
            "\nОкончание сигнала: ${formatMillis(signalExpiresMillis)}" +
            "\nОбратный отсчёт: $countdown" +
            "\nЦена окончания: —" +
            "\nРасчётный результат: ОЖИДАЕТ ОКОНЧАНИЯ ЭКСПИРАЦИИ"
        pocketResult.setTextColor(
            when (result.direction) {
                Direction.CALL -> 0xFF35D07F.toInt()
                Direction.PUT -> 0xFFFF5A67.toInt()
                null -> 0xFFB0BAC5.toInt()
            }
        )
        addHistory(
            SignalHistoryItem(
                atMillis = System.currentTimeMillis(),
                symbol = instrument.displayName,
                expirationLabel = expiration.second,
                result = result.direction?.name ?: "НЕТ СИГНАЛА",
                confidencePercent = result.confidencePercent,
                direction = result.direction?.name ?: "",
                price = result.price,
                type = "CALCULATED",
                outcome = if (result.direction == null) "NO_SIGNAL" else "PENDING",
                isOtc = instrument.isOtc,
                factors = result.reasons,
            ),
        )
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

    private fun updateSignalCountdown() {
        if (signalExpiresMillis <= 0) return
        val now = if (pocketTimeSynced && serverTimeMillis() > 0) serverTimeMillis() else System.currentTimeMillis()
        val remaining = signalExpiresMillis - now
        val countdown = formatCountdown(remaining)

        if (remaining <= 0 && !signalResultChecked) {
            signalResultChecked = true
            signalEndPrice = pocketLatestPrice
            val resultText = if (signalEndPrice != null) {
                "Расчётный результат: завершён по котировке ${validPrice(signalEndPrice ?: Double.NaN)}"
            } else {
                "Расчётный результат: не определён — котировка на окончании недоступна"
            }
            pocketResult.text = pocketResult.text.toString()
                .replace(Regex("Обратный отсчёт:.*"), "Обратный отсчёт: $countdown")
                .replace(Regex("Цена окончания:.*"), "Цена окончания: ${validPrice(signalEndPrice ?: Double.NaN)}")
                .replace(Regex("Расчётный результат:.*"), resultText)
        } else if (remaining > 0) {
            pocketResult.text = pocketResult.text.toString()
                .replace(Regex("Обратный отсчёт:.*"), "Обратный отсчёт: $countdown")
        }
    }

    private fun formatCountdown(milliseconds: Long): String {
        val totalSeconds = (milliseconds.coerceAtLeast(0) / 1000)
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) "%02d:%02d:%02d".format(hours, minutes, seconds)
        else "%02d:%02d".format(minutes, seconds)
    }

    private fun refreshDealStatus() {
        executor.execute {
            val result = try {
                PocketPythonBridge.deals()
            } catch (error: Exception) {
                JSONObject().apply {
                    put("ok", false)
                    put("error", error.message ?: "Deal status unavailable")
                }
            }
            handler.post {
                if (!result.optBoolean("ok", false)) return@post
                val openCount = result.optJSONArray("open")?.length() ?: 0
                val closedCount = result.optJSONArray("closed")?.length() ?: 0
                val pendingCount = result.optJSONArray("pending")?.length() ?: 0
                syncStatus.text = syncStatus.text.toString() +
                    "\nDEMO DEALS: open=$openCount, closed=$closedCount, pending=$pendingCount"
            }
        }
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

    private fun normalizeMillis(timestamp: Long): Long =
        if (timestamp in 1_000_000_000_000..Long.MAX_VALUE) timestamp else timestamp * 1000

    private fun pocketLatestTimestampMillis(): Long = normalizeMillis(pocketLatestTimestamp)

    private fun serverTimeMillis(): Long =
        if (pocketServerTimestamp <= 0) 0L else normalizeMillis(pocketServerTimestamp)

    private fun addHistory(item: SignalHistoryItem) {
        SignalHistoryStore.add(prefs, item)
        historyView.text = formatHistory()
    }

    private fun formatHistory(): String {
        val items = SignalHistoryStore.load(prefs)
        if (items.isEmpty()) return "Сигналов пока нет"
        val buyCount = items.count { it.direction == "CALL" }
        val sellCount = items.count { it.direction == "PUT" }
        val calculated = items.count { it.type == "CALCULATED" }
        val confirmed = items.count { it.type == "DEMO_CONFIRMED" }
        val wins = items.count { it.outcome == "WIN" }
        val losses = items.count { it.outcome == "LOSS" }
        val otcCount = items.count { it.isOtc }
        val resolved = wins + losses
        val successPercent = if (resolved > 0) wins * 100 / resolved else null
        val stats = "Статистика: всего=${items.size}, BUY=$buyCount, SELL=$sellCount, " +
            "WIN=$wins, LOSS=$losses, успех=${successPercent?.let { "$it%" } ?: "—"}, " +
            "OTC=$otcCount, расчётные=$calculated, подтвержденные=$confirmed"
        val formatter = SimpleDateFormat("MM-dd HH:mm", Locale.US)
        val lines = items.joinToString("\n") {
            val confidence = it.confidencePercent?.let { value -> " · $value%" } ?: ""
            "${formatter.format(Date(it.atMillis))} · ${it.symbol} · ${it.expirationLabel} · ${it.result}$confidence"
        }
        return "$stats\n$lines"
    }
}
