package com.tradematrix.ai

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("strategy", MODE_PRIVATE) }
    private val status by lazy { TextView(this) }
    private val currentPrice by lazy { TextView(this) }
    private val freshness by lazy { TextView(this) }
    private val result by lazy { TextView(this) }
    private val history by lazy { TextView(this) }
    private val dataSource by lazy { TextView(this) }
    private val pocketAccountStatus by lazy { TextView(this) }
    private lateinit var pairSpinner: Spinner
    private lateinit var expirationSpinner: Spinner
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val switches = linkedMapOf(
        "useLevels" to "Support / resistance",
        "usePriceAction" to "Price Action",
        "useRsi" to "RSI",
        "useTrend" to "Trend filter",
        "useVolatility" to "Volatility spike",
    )
    private var snapshot: MarketSnapshot? = null
    private var marketConnected = false
    private var pendingBrowserCheck = false
    private var activeSource = "YAHOO FINANCE"
    private val pocketCandles = mutableListOf<Candle>()
    private var pocketLatestPrice: Double? = null
    private var pocketLatestTimestamp: Long = 0
    private lateinit var pocketClient: PocketWebSocketClient
    private var pocketState = PocketConnectionState.DISCONNECTED
    private var pocketAccountId: String? = null

    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (activeSource == "YAHOO FINANCE" && marketConnected) refreshMarketData(showErrors = false)
            handler.postDelayed(this, 60_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 24)
        }
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(content)
        content.addView(TextView(this).apply { text = "Trade Matrix AI"; textSize = 28f })
        content.addView(TextView(this).apply {
            text = "Анализ рынка · автоматическое получение данных"
            textSize = 15f
            setPadding(0, 4, 0, 14)
        })
        content.addView(status.apply {
            textSize = 16f
            text = "ПОТОК ДАННЫХ: НЕ ПОДКЛЮЧЕН\nРеального авторизованного Pocket Option feed нет."
            setPadding(14, 14, 14, 14)
        })
        content.addView(Button(this).apply {
            text = "ПОДКЛЮЧИТЬ POCKET OPTION"
            setOnClickListener {
                pendingBrowserCheck = true
                pocketState = PocketConnectionState.DISCONNECTED
                pocketAccountStatus.text = "POCKET OPTION ACCOUNT\nСтатус авторизации: ОЖИДАЕТ ПОДТВЕРЖДЕНИЯ\n" +
                    "ID аккаунта: не получен\nСтатус WebSocket: не подключён\nКотировки: не получены\n" +
                    "Время последней проверки: —"
                status.text = "РУЧНАЯ АВТОРИЗАЦИЯ\nОткрыт официальный сайт Pocket Option. Войдите самостоятельно и вернитесь."
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://pocketoption.com/")))
            }
        })
        content.addView(Button(this).apply {
            text = "Я ПОДКЛЮЧИЛСЯ"
            setOnClickListener { verifyPocketAccount() }
        })
        content.addView(pocketAccountStatus.apply {
            text = "POCKET OPTION ACCOUNT\nСтатус авторизации: не проверен\nID аккаунта: не получен\n" +
                "Статус WebSocket: не подключён\nСтатус получения котировок: не получено\nВремя последней проверки: —"
            textSize = 13f
            setPadding(14, 12, 14, 12)
        })
        content.addView(dataSource.apply {
            text = "Источник данных: YAHOO FINANCE"
            textSize = 14f
            setPadding(0, 8, 0, 8)
        })
        content.addView(Button(this).apply {
            text = "ИСПОЛЬЗОВАТЬ YAHOO FINANCE"
            setOnClickListener {
                activeSource = "YAHOO FINANCE"
                dataSource.text = "Источник данных: YAHOO FINANCE"
                refreshMarketData(showErrors = true)
            }
        })
        content.addView(TextView(this).apply {
            text = "Валютная пара"; textSize = 18f; setPadding(0, 18, 0, 6)
        })
        pairSpinner = Spinner(this)
        val pairNames = MarketDataRepository.instruments.map { it.displayName }
        pairSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, pairNames)
        pairSpinner.setSelection(prefs.getInt("selectedPair", 0).coerceIn(0, pairNames.lastIndex))
        content.addView(pairSpinner)
        content.addView(TextView(this).apply {
            text = "Время экспирации"; textSize = 18f; setPadding(0, 14, 0, 6)
        })
        expirationSpinner = Spinner(this)
        val expirationNames = MarketDataRepository.expirations.map { it.second }
        expirationSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, expirationNames)
        val savedExpiration = prefs.getInt("expirationSeconds", 60)
        val expirationIndex = MarketDataRepository.expirations.indexOfFirst { it.first == savedExpiration }.let {
            if (it >= 0) it else 0
        }
        expirationSpinner.setSelection(expirationIndex)
        content.addView(expirationSpinner)
        content.addView(currentPrice.apply {
            text = "Текущая цена: —"
            textSize = 18f
            setPadding(0, 16, 0, 4)
        })
        content.addView(freshness.apply {
            text = "Актуальность данных: нет данных"
            textSize = 14f
            setPadding(0, 4, 0, 12)
        })
        content.addView(TextView(this).apply {
            text = "Факторы анализа"; textSize = 18f; setPadding(0, 10, 0, 6)
        })
        switches.forEach { (key, label) ->
            content.addView(Switch(this).apply {
                text = label
                isChecked = prefs.getBoolean(key, when (key) {
                    "useLevels", "usePriceAction", "useRsi" -> true
                    else -> false
                })
                setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean(key, checked).apply() }
            })
        }
        content.addView(Button(this).apply {
            text = "ПОЛУЧИТЬ СИГНАЛ"
            setOnClickListener { requestSignal() }
        })
        content.addView(result.apply {
            text = "РЕЗУЛЬТАТ\nНажмите «ПОЛУЧИТЬ СИГНАЛ»"
            textSize = 22f
            setPadding(14, 18, 14, 18)
        })
        content.addView(TextView(this).apply {
            text = "История сигналов"; textSize = 18f; setPadding(0, 16, 0, 6)
        })
        content.addView(history.apply { textSize = 14f; text = formatHistory() })
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        pocketClient = PocketWebSocketClient(object : PocketConnectionListener {
            override fun onState(state: PocketConnectionState, detail: String) {
                handler.post {
                    pocketState = state
                    val formattedCheck = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                        .format(Date(System.currentTimeMillis()))
                    val wsStatus = when (state) {
                        PocketConnectionState.CONNECTING -> "ПОДКЛЮЧЕНИЕ WEBSOCKET"
                        PocketConnectionState.CONNECTED -> "WEBSOCKET ПОДКЛЮЧЁН"
                        PocketConnectionState.RECEIVING_QUOTES -> "ПОЛУЧЕНИЕ КОТИРОВОК"
                        PocketConnectionState.RECONNECTING -> "ПЕРЕПОДКЛЮЧЕНИЕ"
                        PocketConnectionState.ERROR -> "ОШИБКА ПОДКЛЮЧЕНИЯ"
                        PocketConnectionState.DISCONNECTED -> "не подключён"
                    }
                    pocketAccountStatus.text = "POCKET OPTION ACCOUNT\nСтатус авторизации: " +
                        (if (pocketAccountId != null) "АККАУНТ ПОДТВЕРЖДЁН" else "не подтверждён") +
                        "\nID аккаунта: ${pocketAccountId ?: "не получен"}" +
                        "\nСтатус WebSocket: $wsStatus" +
                        "\nСтатус получения котировок: " +
                        (if (pocketLatestTimestamp > 0) "получено" else "не получено") +
                        "\nВремя последней проверки: $formattedCheck" +
                        "\nПроверка: $detail"
                    if (state == PocketConnectionState.ERROR) {
                        activeSource = "YAHOO FINANCE"
                        dataSource.text = "Источник данных: YAHOO FINANCE — резервный"
                    }
                    status.text = "POCKET OPTION\n$wsStatus\n$detail"
                }
            }

            override fun onTick(tick: PocketTick) {
                handler.post {
                    pocketLatestPrice = tick.price
                    pocketLatestTimestamp = tick.timestampSeconds
                    val bucket = tick.timestampSeconds / 60
                    val last = pocketCandles.lastOrNull()
                    if (last == null || last.startBucket != bucket) {
                        pocketCandles += Candle(bucket, tick.price, tick.price, tick.price, tick.price)
                    } else {
                        pocketCandles[pocketCandles.lastIndex] = last.copy(
                            high = maxOf(last.high, tick.price),
                            low = minOf(last.low, tick.price),
                            close = tick.price,
                        )
                    }
                    while (pocketCandles.size > 120) pocketCandles.removeAt(0)
                    activeSource = "POCKET OPTION"
                    dataSource.text = "Источник данных: POCKET OPTION"
                    currentPrice.text = "Текущая цена: ${"%.5f".format(Locale.US, tick.price)}"
                    val ageMillis = (System.currentTimeMillis() - tick.timestampSeconds * 1000).coerceAtLeast(0)
                    freshness.text = if (ageMillis <= 5 * 60_000) {
                        "Актуальность данных: АКТУАЛЬНЫЕ"
                    } else {
                        "Актуальность данных: УСТАРЕЛИ"
                    }
                }
            }
        })
        handler.postDelayed(refreshRunnable, 60_000)
    }

    override fun onResume() {
        super.onResume()
        pendingBrowserCheck = false
        if (::pairSpinner.isInitialized && activeSource == "YAHOO FINANCE") {
            refreshMarketData(showErrors = false)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(refreshRunnable)
        if (this::pocketClient.isInitialized) pocketClient.disconnect()
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun verifyPocketAccount() {
        val checkedAt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            .format(Date(System.currentTimeMillis()))
        pocketState = PocketConnectionState.DISCONNECTED
        pocketAccountId = null
        pocketAccountStatus.text = "POCKET OPTION ACCOUNT\nСтатус авторизации: ПРОВЕРКА АККАУНТА\n" +
            "ID аккаунта: получение\nСтатус WebSocket: не подключён\n" +
            "Статус получения котировок: не получено\nВремя последней проверки: $checkedAt"
        status.text = "ПРОВЕРКА АККАУНТА\nПроверяется подтверждённый серверный ответ Pocket Option…"

        val verification = PocketAccountVerifier.verify()
        handler.post {
            verification.fold(
                onSuccess = { session ->
                    pocketAccountId = session.accountId
                    pocketAccountStatus.text = "POCKET OPTION ACCOUNT\nСтатус авторизации: АККАУНТ ПОДТВЕРЖДЁН\n" +
                        "ID аккаунта: ${session.accountId}\nСтатус WebSocket: ПОДКЛЮЧЕНИЕ WEBSOCKET\n" +
                        "Статус получения котировок: ожидание\nВремя последней проверки: $checkedAt"
                    status.text = "ID АККАУНТА ПОЛУЧЕН\nПодключение авторизованного WebSocket неофициального канала…"
                    pocketClient.connect(MarketDataRepository.instruments[pairSpinner.selectedItemPosition].displayName)
                },
                onFailure = { error ->
                    pocketAccountStatus.text = "POCKET OPTION ACCOUNT\nСтатус авторизации: НЕ ПОДТВЕРЖДЕН\n" +
                        "ID аккаунта: не получен\nСтатус WebSocket: не подключён\n" +
                        "Статус получения котировок: не получено\nВремя последней проверки: $checkedAt\n" +
                        "Причина: ${error.message}"
                    status.text = "ОШИБКА ПОДКЛЮЧЕНИЯ\n${error.message}"
                },
            )
        }
    }

    private fun refreshMarketData(showErrors: Boolean) {
        val instrument = MarketDataRepository.instruments[pairSpinner.selectedItemPosition]
        executor.execute {
            val loaded = MarketDataRepository.fetch(instrument)
            handler.post {
                loaded.fold(
                    onSuccess = { newSnapshot ->
                        snapshot = newSnapshot
                        marketConnected = true
                        prefs.edit().putInt("selectedPair", pairSpinner.selectedItemPosition).apply()
                        updateMarketFields(newSnapshot)
                        status.text = "YAHOO FINANCE\nПериодическое обновление каждые 60 секунд\n" +
                            "Постоянный WebSocket-поток не используется. Возможна задержка источника.\n" +
                            "Это не авторизованный Pocket Option broker feed."
                    },
                    onFailure = { error ->
                        marketConnected = false
                        status.text = "ПОТОК ДАННЫХ: НЕДОСТУПЕН\n${error.message ?: "Unknown error"}"
                        freshness.text = "Актуальность данных: неизвестна"
                        if (showErrors) Toast.makeText(this, error.message, Toast.LENGTH_LONG).show()
                    },
                )
            }
        }
    }

    private fun updateMarketFields(snapshot: MarketSnapshot) {
        currentPrice.text = "Текущая цена: ${"%.5f".format(Locale.US, snapshot.currentPrice)}"
        val ageMillis = (System.currentTimeMillis() - snapshot.timestampMillis).coerceAtLeast(0)
        val ageMinutes = ageMillis / 60_000
        freshness.text = if (ageMillis <= 5 * 60_000) {
            "Актуальность данных: АКТУАЛЬНЫЕ (меньше 5 мин)"
        } else {
            "Актуальность данных: УСТАРЕЛИ (${ageMinutes} мин)"
        }
    }

    private fun requestSignal() {
        val instrument = MarketDataRepository.instruments[pairSpinner.selectedItemPosition]
        val expiration = MarketDataRepository.expirations[expirationSpinner.selectedItemPosition]
        prefs.edit()
            .putInt("selectedPair", pairSpinner.selectedItemPosition)
            .putInt("expirationSeconds", expiration.first)
            .apply()
        if (activeSource == "POCKET OPTION" &&
            pocketState == PocketConnectionState.RECEIVING_QUOTES &&
            pocketLatestPrice != null &&
            pocketCandles.size >= 20
        ) {
            val ageMillis = (System.currentTimeMillis() - pocketLatestTimestamp * 1000).coerceAtLeast(0)
            if (ageMillis <= 5 * 60_000) {
                analyzeCandleSnapshot(instrument.displayName, pocketCandles, pocketLatestPrice!!, expiration)
                return
            }
            val stale = "НЕТ СИГНАЛА\nPocket Option данные устарели."
            result.text = stale
            addHistory(instrument.displayName, expiration.second, "НЕТ СИГНАЛА", null)
            return
        }
        result.text = "Получение актуальных свечей…"
        executor.execute {
            val loaded = MarketDataRepository.fetch(instrument)
            handler.post {
                loaded.fold(
                    onSuccess = { newSnapshot ->
                        snapshot = newSnapshot
                        marketConnected = true
                        updateMarketFields(newSnapshot)
                        val ageMillis = (System.currentTimeMillis() - newSnapshot.timestampMillis).coerceAtLeast(0)
                        if (ageMillis > 5 * 60_000) {
                            val stale = "НЕТ СИГНАЛА\nДанные устарели (${ageMillis / 60_000} мин)."
                            result.text = stale
                            addHistory(instrument.displayName, expiration.second, "НЕТ СИГНАЛА", null)
                            status.text = "ПОТОК ДАННЫХ: ПОДКЛЮЧЕН, НО ДАННЫЕ УСТАРЕЛИ"
                            return@fold
                        }
                        val cfg = StrategyConfig(
                            expirationSeconds = expiration.first,
                            useLevels = prefs.getBoolean("useLevels", true),
                            usePriceAction = prefs.getBoolean("usePriceAction", true),
                            useRsi = prefs.getBoolean("useRsi", true),
                            useTrend = prefs.getBoolean("useTrend", false),
                            useVolatility = prefs.getBoolean("useVolatility", false),
                        )
                        val signal = SignalEngine.detectSignal(instrument.displayName, newSnapshot.candles, cfg)
                        val formattedTime = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                            .format(Date(System.currentTimeMillis()))
                        if (signal == null) {
                            result.text = "НЕТ СИГНАЛА\nИсточник: YAHOO FINANCE\nПара: ${instrument.displayName}\nЭкспирация: ${expiration.second}\n" +
                                "Цена: ${"%.5f".format(Locale.US, newSnapshot.currentPrice)}\nВремя: $formattedTime"
                            addHistory(instrument.displayName, expiration.second, "НЕТ СИГНАЛА", null)
                        } else {
                            result.text = "${signal.direction}\nИсточник: YAHOO FINANCE\nПара: ${instrument.displayName}\nЭкспирация: ${expiration.second}\n" +
                                "Цена: ${"%.5f".format(Locale.US, newSnapshot.currentPrice)}\n" +
                                "Уверенность: ${signal.confidencePercent}% (не вероятность прибыли)\n" +
                                "Время: $formattedTime\nПричины:\n${signal.reasons.joinToString("\n")}"
                            addHistory(instrument.displayName, expiration.second, signal.direction.name, signal.confidencePercent)
                        }
                        status.text = "ПОДКЛЮЧЕНО\nИсточник рыночных данных: публичный Yahoo Chart"
                    },
                    onFailure = { error ->
                        marketConnected = false
                        val text = "НЕТ СИГНАЛА\nДанные недоступны: ${error.message ?: "unknown error"}"
                        result.text = text
                        status.text = "ПОТОК ДАННЫХ: НЕДОСТУПЕН"
                        addHistory(instrument.displayName, expiration.second, "НЕТ СИГНАЛА", null)
                        Toast.makeText(this, error.message, Toast.LENGTH_LONG).show()
                    },
                )
            }
        }
    }

    private fun addHistory(symbol: String, expiration: String, resultText: String, confidence: Int?) {
        SignalHistoryStore.add(prefs, SignalHistoryItem(
            System.currentTimeMillis(), symbol, expiration, resultText, confidence,
        ))
        history.text = formatHistory()
    }

    private fun analyzeCandleSnapshot(
        symbol: String,
        candles: List<Candle>,
        currentPrice: Double,
        expiration: Pair<Int, String>,
    ) {
        val cfg = StrategyConfig(
            expirationSeconds = expiration.first,
            useLevels = prefs.getBoolean("useLevels", true),
            usePriceAction = prefs.getBoolean("usePriceAction", true),
            useRsi = prefs.getBoolean("useRsi", true),
            useTrend = prefs.getBoolean("useTrend", false),
            useVolatility = prefs.getBoolean("useVolatility", false),
        )
        val signal = SignalEngine.detectSignal(symbol, candles, cfg)
        val formattedTime = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            .format(Date(System.currentTimeMillis()))
        if (signal == null) {
            result.text = "НЕТ СИГНАЛА\nИсточник: POCKET OPTION\nПара: $symbol\n" +
                "Экспирация: ${expiration.second}\nЦена: ${"%.5f".format(Locale.US, currentPrice)}\nВремя: $formattedTime"
            addHistory(symbol, expiration.second, "НЕТ СИГНАЛА", null)
        } else {
            result.text = "${signal.direction}\nИсточник: POCKET OPTION\nПара: $symbol\n" +
                "Экспирация: ${expiration.second}\nЦена: ${"%.5f".format(Locale.US, currentPrice)}\n" +
                "Уверенность: ${signal.confidencePercent}% (не вероятность прибыли)\n" +
                "Время: $formattedTime\nПричины:\n${signal.reasons.joinToString("\n")}"
            addHistory(symbol, expiration.second, signal.direction.name, signal.confidencePercent)
        }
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
