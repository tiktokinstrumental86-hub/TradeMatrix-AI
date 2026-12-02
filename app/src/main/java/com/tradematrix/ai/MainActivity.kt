package com.tradematrix.ai

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.json.JSONArray
import org.json.JSONTokener
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences("tradematrix_v14", MODE_PRIVATE) }
    private val executor = Executors.newSingleThreadExecutor()
    private val connectionProgressExecutor = Executors.newSingleThreadExecutor()
    private val quoteExecutor = Executors.newSingleThreadExecutor()
    private val importExecutor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val importFilePicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri?.let(::importSharedUri)
    }

    private var selectedPairIndex by mutableIntStateOf(0)
    private var selectedExpirationIndex by mutableIntStateOf(0)
    private var authInput by mutableStateOf("")
    private var devBrowserStatus by mutableStateOf("Проверка")
    private var pocketPageStatus by mutableStateOf("Не открыта")
    private var authTransferStatus by mutableStateOf("Ожидание входа в Pocket Option")
    private var pocketLoginRequired by mutableStateOf(false)
    private var connectionStatusText by mutableStateOf(
        "POCKET OPTION: DISCONNECTED\nАвторизация не подтверждена\nWebSocket отключён",
    )
    private var diagnosticsText by mutableStateOf("")
    private var marketSyncStatusText by mutableStateOf(
        "Валюты и экспирация выбираются вручную; для котировок требуется подключение.",
    )
    private var demoDealsStatusText by mutableStateOf("")
    private var signalTimingText by mutableStateOf("Ожидание сигнала")
    private var latestAnalysis by mutableStateOf<SourceAnalysisResult?>(null)
    private var pocketSnapshot by mutableStateOf<MarketSnapshot?>(null)
    private var pocketState by mutableStateOf(PocketConnectionState.DISCONNECTED)
    private var pocketAccountConfirmed by mutableStateOf(false)
    private var pocketAccountType by mutableStateOf("—")
    private var historyItems by mutableStateOf<List<SignalHistoryItem>>(emptyList())
    private val strategyFlags = mutableStateMapOf<String, Boolean>()
    private var pocketAssets = linkedMapOf<String, JSONObject>()

    private var pocketAccountId: String? = null
    private var pocketTimeSynced = false
    private var pocketWebSocketRunning by mutableStateOf(false)
    private var pocketAuthorizationConfirmed by mutableStateOf(false)
    private var pocketFirstQuoteReceived by mutableStateOf(false)
    private var pocketMarketDataFresh by mutableStateOf(false)
    private var pocketQuoteUpdateCount by mutableIntStateOf(0)
    private var lastPocketQuoteTimestamp = 0L
    private var pocketServerTimestamp = 0L
    private var signalExpiresMillis = 0L
    private var signalEndPrice: Double? = null
    private var signalResultChecked = false
    private var serverTimeConfirmedMillis = 0L
    private var localTimeConfirmedMillis = 0L
    private var refreshTick = 0
    private var connectionAttemptActive = false
    private var phaseQueryRunning = false
    private var diagnosticsQueryRunning = false
    private var lastDiagnosticsLog = ""
    private var quoteQueryRunning = false
    private var marketGeneration = 0
    private var browserReturnPending = false
    private var browserLoginReturnPending = false
    private var demoCheckInProgress = false
    private var browserDemoConfirmed = false
    private var pendingPocketImportContent: String? = null

    private val pocketLatestPrice: Double?
        get() = pocketSnapshot?.currentPrice

    private val pocketLatestTimestamp: Long
        get() = pocketSnapshot?.timestampMillis?.div(1000) ?: 0L

    private val connectionPhasePoll = object : Runnable {
        override fun run() {
            if (!connectionAttemptActive || phaseQueryRunning) return
            phaseQueryRunning = true
            connectionProgressExecutor.execute {
                val phase = try {
                    PocketPythonBridge.connectionPhase()
                } catch (_: Exception) {
                    ""
                }
                handler.post {
                    phaseQueryRunning = false
                    if (connectionAttemptActive && phase.isNotBlank()) {
                        connectionStatusText = "Состояние: $phase"
                        authTransferStatus = when {
                            phase.contains("Подключение WebSocket", ignoreCase = true) ->
                                "Подключаюсь к WebSocket"
                            phase.contains("Получение данных", ignoreCase = true) ->
                                "Ожидаю подтверждение авторизации и котировок"
                            phase.contains("Проверка JSON", ignoreCase = true) ->
                                "Проверяю AUTH"
                            else -> authTransferStatus
                        }
                        handler.postDelayed(this, 350)
                    }
                }
            }
        }
    }

    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (pocketAccountConfirmed) {
                refreshTick++
                refreshPocketQuote()
                if (refreshTick % 60 == 0) refreshPocketMarket(showErrors = false)
                if (refreshTick % 5 == 0) refreshDealStatus()
            }
            updateSignalCountdown()
            handler.postDelayed(this, 1_000)
        }
    }

    private val diagnosticsRunnable = object : Runnable {
        override fun run() {
            if (!diagnosticsQueryRunning) {
                diagnosticsQueryRunning = true
                connectionProgressExecutor.execute {
                    val diagnostic = try {
                        PocketPythonBridge.diagnostics()
                    } catch (error: Exception) {
                        JSONObject().apply {
                            put("ok", false)
                            put("error", "Вызов диагностики не выполнен (${error.javaClass.simpleName})")
                        }
                    }
                    val report = buildString {
                        append(TradeMatrixApplication.diagnosticReport())
                        append("\nPocket Option API: ")
                        append(if (diagnostic.optBoolean("api_available")) "ДОСТУПЕН" else "НЕ ИНИЦИАЛИЗИРОВАН")
                        append("\nWebSocket: ")
                        append(if (diagnostic.optBoolean("websocket_running")) "ОТКРЫТ" else "НЕ ОТКРЫТ")
                        append("\nАвторизация: ")
                        append(if (diagnostic.optBoolean("authorized")) "ПОДТВЕРЖДЕНА СЕРВЕРОМ" else "НЕ ПОДТВЕРЖДЕНА")
                        append("\nРежим из принятого AUTH/ответа баланса: ")
                        append(diagnostic.optString("account_type", "UNKNOWN"))
                        append("\nПервая реальная котировка: ")
                        append(if (diagnostic.optBoolean("first_market_quote")) "ПОЛУЧЕНА" else "НЕ ПОЛУЧЕНА")
                        append("\nАктуальность котировки выбранного инструмента: ")
                        append(if (diagnostic.optBoolean("market_data_fresh")) "АКТУАЛЬНА" else "НЕТ ДАННЫХ")
                        append("\nСинхронизация времени: ")
                        append(if (diagnostic.optBoolean("time_synced")) "ПОДТВЕРЖДЕНА" else "НЕ ПОДТВЕРЖДЕНА")
                        append("\nСостояние: ")
                        append(diagnostic.optString("phase", "НЕИЗВЕСТНО"))
                        if (!diagnostic.optBoolean("ok", false)) {
                            append("\nОшибка: ")
                            append(diagnostic.optString("error", "неизвестная ошибка"))
                        }
                    }
                    handler.post {
                        diagnosticsQueryRunning = false
                        pocketWebSocketRunning = diagnostic.optBoolean("websocket_running")
                        pocketAuthorizationConfirmed = diagnostic.optBoolean("authorized")
                        pocketAccountType = diagnostic.optString("account_type", pocketAccountType)
                        pocketFirstQuoteReceived = diagnostic.optBoolean("first_market_quote")
                        pocketMarketDataFresh = diagnostic.optBoolean("market_data_fresh")
                        if (pocketAccountType == "REAL" && pocketAuthorizationConfirmed) {
                            pocketAccountConfirmed = false
                            pocketQuoteUpdateCount = 0
                            lastPocketQuoteTimestamp = 0L
                            pocketState = PocketConnectionState.ERROR
                            connectionStatusText =
                                "Состояние: обнаружен REAL-счёт; подключение DEMO остановлено"
                        }
                        if (
                            pocketState == PocketConnectionState.CONNECTED &&
                            (!pocketWebSocketRunning || !pocketAuthorizationConfirmed ||
                                !pocketFirstQuoteReceived || !pocketMarketDataFresh)
                        ) {
                            if (!pocketWebSocketRunning || !pocketAuthorizationConfirmed) {
                                pocketQuoteUpdateCount = 0
                                lastPocketQuoteTimestamp = 0L
                            }
                            pocketState = if (pocketWebSocketRunning && pocketAuthorizationConfirmed) {
                                PocketConnectionState.RECEIVING_QUOTES
                            } else {
                                PocketConnectionState.RECONNECTING
                            }
                            updatePocketStatus("Проверка этапов авторизации и получения котировки")
                        }
                        diagnosticsText = report
                        if (report != lastDiagnosticsLog) {
                            Log.i("TradeMatrixDiag", report.replace('\n', ';'))
                            lastDiagnosticsLog = report
                        }
                    }
                }
            }
            handler.postDelayed(this, 2_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedPairIndex = prefs.getInt("selectedPair", 0)
            .coerceIn(0, MarketDataRepository.instruments.lastIndex)
        val savedExpiration = prefs.getInt("expirationSeconds", 60)
        selectedExpirationIndex = MarketDataRepository.expirations.indexOfFirst { it.first == savedExpiration }
            .coerceAtLeast(0)
        listOf("useLevels", "usePriceAction", "useRsi", "useTrend", "useVolatility").forEach { key ->
            strategyFlags[key] = prefs.getBoolean(
                key,
                key == "useLevels" || key == "usePriceAction" || key == "useRsi",
            )
        }
        historyItems = SignalHistoryStore.load(prefs)
        diagnosticsText = TradeMatrixApplication.diagnosticReport()
        window.statusBarColor = Color(0xFF080D17).toArgb()
        window.navigationBarColor = Color(0xFF111A29).toArgb()

        setContent {
            TradeMatrixApp(
                    selectedPair = selectedPairIndex,
                    selectedExpiration = selectedExpirationIndex,
                    connectionStatus = connectionStatusText,
                    devBrowserStatus = devBrowserStatus,
                    pocketPageStatus = pocketPageStatus,
                    authTransferStatus = authTransferStatus,
                    pocketLoginRequired = pocketLoginRequired,
                    accountType = pocketAccountType,
                    authorizationConfirmed = pocketAuthorizationConfirmed,
                    websocketConnected = pocketWebSocketRunning,
                    firstQuoteReceived = pocketFirstQuoteReceived,
                    freshQuoteReceived = pocketMarketDataFresh,
                    quoteUpdateCount = pocketQuoteUpdateCount,
                    snapshot = pocketSnapshot,
                    analysis = latestAnalysis,
                    signalTiming = signalTimingText,
                    marketSyncStatus = marketSyncStatusText,
                    demoDealsStatus = demoDealsStatusText,
                    history = historyItems,
                    authInput = authInput,
                    diagnostics = diagnosticsText,
                    strategyFlags = strategyFlags,
                    onPairSelected = ::selectPair,
                    onExpirationSelected = ::selectExpiration,
                    onConnectPocket = ::verifyPocketAccount,
                    onAuthInputChange = {
                        authInput = it
                        authTransferStatus = if (it.isBlank()) {
                            "Ожидание входа в Pocket Option"
                        } else {
                            "Введён вручную"
                        }
                    },
                    onOpenPocket = ::openDevBrowser,
                    onPocketLogin = ::openPocketLogin,
                    onConfirmPocketDemo = ::confirmPocketDemo,
                    onImportPocketAuth = { importFilePicker.launch(arrayOf("*/*")) },
                    onRequestSignal = ::requestPocketSignal,
                    onStrategyChanged = ::updateStrategy,
            )
        }

        handleIncomingIntent(intent)
        refreshDevBrowserStatus()
        handler.post(diagnosticsRunnable)
        handler.postDelayed(refreshRunnable, 1_000)
    }

    override fun onResume() {
        super.onResume()
        if (browserReturnPending) {
            browserReturnPending = false
            if (browserLoginReturnPending) {
                browserLoginReturnPending = false
                pocketPageStatus = "Возврат из браузера; подтвердите активный DEMO-счёт"
                authTransferStatus = "Ожидание подтверждения DEMO и HAR / AUTH"
                connectionStatusText =
                    "Состояние: подтвердите DEMO в Pocket Option\n" +
                        "Приложение не может проверить вход или выбранный счёт внутри Devel Browser."
            } else {
                pocketPageStatus = "Вернулись из браузера; подтвердите активный DEMO-счёт"
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onDestroy() {
        handler.removeCallbacks(refreshRunnable)
        handler.removeCallbacks(connectionPhasePoll)
        handler.removeCallbacks(diagnosticsRunnable)
        connectionAttemptActive = false
        authInput = ""
        pendingPocketImportContent = null
        executor.execute {
            try {
                PocketPythonBridge.disconnect()
            } catch (_: Exception) {
                // Best-effort disconnect; no trading or order operations are used.
            }
        }
        connectionProgressExecutor.shutdownNow()
        quoteExecutor.shutdownNow()
        importExecutor.shutdownNow()
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun selectPair(position: Int) {
        if (position !in MarketDataRepository.instruments.indices || position == selectedPairIndex) return
        selectedPairIndex = position
        pocketQuoteUpdateCount = 0
        lastPocketQuoteTimestamp = 0L
        prefs.edit().putInt("selectedPair", position).apply()
        marketGeneration++
        pocketSnapshot = null
        latestAnalysis = null
        signalTimingText = "Ожидание сигнала"
        signalExpiresMillis = 0L
        if (pocketAccountConfirmed) subscribePocketPair()
    }

    private fun selectExpiration(position: Int) {
        val expiration = MarketDataRepository.expirations.getOrNull(position) ?: return
        if (position == selectedExpirationIndex) return
        selectedExpirationIndex = position
        prefs.edit().putInt("expirationSeconds", expiration.first).apply()
        pocketSnapshot = pocketSnapshot?.copy(expirationSeconds = expiration.first)
        latestAnalysis = null
        signalTimingText = "Ожидание сигнала"
        signalExpiresMillis = 0L
        if (pocketAccountConfirmed) refreshPocketMarket(showErrors = false)
    }

    private fun updateStrategy(key: String, enabled: Boolean) {
        if (key !in strategyFlags) return
        strategyFlags[key] = enabled
        prefs.edit().putBoolean(key, enabled).apply()
    }

    private fun verifyPocketAccount() {
        if (!browserDemoConfirmed) {
            authTransferStatus = "Подтвердите активный DEMO перед проверкой AUTH"
            connectionStatusText =
                "Состояние: ожидание подтверждения DEMO\n" +
                    "Откройте Pocket Option, выберите DEMO и подтвердите это в приложении."
            return
        }
        val ssid = authInput.trim()
        authInput = ""
        if (ssid.isBlank()) {
            authTransferStatus = "Ожидание входа в Pocket Option"
            connectionStatusText = "Состояние: ОШИБКА ПОДКЛЮЧЕНИЯ\nВставьте полный пакет авторизации."
            return
        }
        connectPocketAccount(ssid, "Ручной AUTH")
    }

    private fun connectPocketAccount(ssid: String, source: String) {
        pocketState = PocketConnectionState.VERIFYING_ACCOUNT
        pocketLoginRequired = false
        pocketAccountType = "UNKNOWN"
        authTransferStatus = "Проверяю DEMO"
        pocketQuoteUpdateCount = 0
        lastPocketQuoteTimestamp = 0L
        pocketAccountConfirmed = false
        pocketWebSocketRunning = false
        pocketAuthorizationConfirmed = false
        pocketFirstQuoteReceived = false
        pocketMarketDataFresh = false
        pocketAccountId = null
        connectionAttemptActive = true
        connectionStatusText = "Состояние: Проверка $source"
        handler.removeCallbacks(connectionPhasePoll)
        handler.postDelayed(connectionPhasePoll, 250)
        executor.execute {
            val result = try {
                PocketPythonBridge.connect(ssid)
            } catch (error: Exception) {
                JSONObject().apply {
                    put("ok", false)
                    put("code", "ANDROID_BRIDGE_CALL_ERROR")
                    put("error", "Ошибка вызова PocketPythonBridge.connect (${error.javaClass.simpleName})")
                }
            }
            handler.post {
                connectionAttemptActive = false
                handler.removeCallbacks(connectionPhasePoll)
                if (result.optBoolean("ok", false)) {
                    authTransferStatus = "Подтверждён сервером"
                    pocketLoginRequired = false
                    pocketAccountConfirmed = true
                    pocketAuthorizationConfirmed = result.optString("authorization") == "CONFIRMED"
                    pocketAccountId = result.optString("account_id").takeIf { it.isNotBlank() }
                    pocketAccountType = result.optString("account_type", "—")
                    pocketTimeSynced = result.optBoolean("time_synced", false)
                    pocketServerTimestamp = result.optLong("server_timestamp", 0L).let { if (it > 1_000_000_000_000) it else it * 1000 }
                    pocketState = PocketConnectionState.RECEIVING_QUOTES
                    loadPocketAssets(result.optJSONObject("assets"))
                    updatePocketStatus("Авторизация подтверждена сервером; получение рыночных данных")
                    subscribePocketPair()
                } else {
                    val code = result.optString("code", "WEBSOCKET_CONNECT_ERROR")
                    val safeError = TradeMatrixApplication.describeDiagnosticError(
                        IllegalStateException(result.optString("error", "Unknown connection error")),
                    )
                    Log.w("TradeMatrixDiag", "AUTH connection failed: code=$code; $safeError")
                    pocketLoginRequired = pocketLoginRequiredForCode(code)
                    pocketAccountType = when (code) {
                        "REAL_ACCOUNT" -> "REAL"
                        else -> "UNKNOWN"
                    }
                    authTransferStatus = when (code) {
                        "AUTH_PARSE_ERROR" -> "Недействителен"
                        "AUTH_REJECTED" -> "Сессия отклонена; требуется авторизация Pocket Option"
                        "REAL_ACCOUNT" -> "Обнаружен REAL-счёт. Переключитесь на DEMO"
                        "DEMO_MODE_UNCONFIRMED" -> "Не удалось подтвердить DEMO-режим"
                        else -> "Не подтверждён сервером"
                    }
                    pocketAccountConfirmed = false
                    pocketAccountId = null
                    pocketState = PocketConnectionState.ERROR
                    connectionStatusText = "Состояние: ОШИБКА ПОДКЛЮЧЕНИЯ\n" +
                        "$code\n" +
                        result.optString("error", "PocketOptionApi did not confirm the session")
                }
            }
        }
    }

    private fun refreshDevBrowserStatus(): Intent? {
        val applicationInfo = try {
            packageManager.getApplicationInfo(DEV_BROWSER_PACKAGE, 0)
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
            devBrowserStatus = "Не найден ($DEV_BROWSER_PACKAGE)"
            return null
        } catch (error: SecurityException) {
            devBrowserStatus = "Проверка запрещена: ${error.javaClass.simpleName}"
            return null
        }

        if (!applicationInfo.enabled) {
            devBrowserStatus = "Установлен, но отключён"
            return null
        }

        val launchIntent = packageManager.getLaunchIntentForPackage(DEV_BROWSER_PACKAGE)
        if (launchIntent == null) {
            devBrowserStatus = "Установлен, но launcher недоступен"
            return null
        }
        devBrowserStatus = "Найден"
        return launchIntent
    }

    private fun openDevBrowser() {
        openPocketInDevBrowser(
            Uri.parse("https://pocketoption.com/"),
            loginPage = false,
        )
    }

    private fun openPocketLogin() {
        openPocketInDevBrowser(
            Uri.parse("https://pocketoption.com/en/login/"),
            loginPage = true,
        )
    }

    private fun openPocketInDevBrowser(url: Uri, loginPage: Boolean) {
        val launchIntent = refreshDevBrowserStatus()
        if (launchIntent == null) {
            Toast.makeText(this, "Dev Browser: $devBrowserStatus", Toast.LENGTH_LONG).show()
            return
        }

        val browserIntent = Intent(Intent.ACTION_VIEW, url)
            .setPackage(DEV_BROWSER_PACKAGE)
        try {
            browserDemoConfirmed = false
            browserReturnPending = true
            browserLoginReturnPending = loginPage
            startActivity(browserIntent)
            pocketPageStatus =
                "Ссылка передана Devel Browser; загрузка страницы не доступна для проверки"
            if (loginPage) {
                pocketLoginRequired = false
                authTransferStatus = "Ожидается вход и HAR / AUTH"
            }

        } catch (error: android.content.ActivityNotFoundException) {
            try {
                startActivity(launchIntent)
                pocketPageStatus =
                    "Devel Browser запущен; Android не подтверждает загрузку Pocket Option"
            } catch (launchError: android.content.ActivityNotFoundException) {
                browserReturnPending = false
                pocketPageStatus = "Не удалось запустить Devel Browser (${launchError.javaClass.simpleName})"
                Toast.makeText(this, "Dev Browser: $pocketPageStatus", Toast.LENGTH_LONG).show()
            } catch (launchError: SecurityException) {
                browserReturnPending = false
                pocketPageStatus = "Запуск запрещён (${launchError.javaClass.simpleName})"
                Toast.makeText(this, "Dev Browser: $pocketPageStatus", Toast.LENGTH_LONG).show()
            }
        } catch (error: SecurityException) {
            browserReturnPending = false
            pocketPageStatus = "Не удалось открыть ссылку (${error.javaClass.simpleName})"
            Toast.makeText(this, "Dev Browser: $pocketPageStatus", Toast.LENGTH_LONG).show()
        }
    }

    private fun confirmPocketDemo() {
        if (demoCheckInProgress) {
            authTransferStatus = "Проверка уже выполняется"
            return
        }
        demoCheckInProgress = true
        // This records the user's declaration only. Server AUTH is still required below.
        browserDemoConfirmed = true
        pocketPageStatus = "Состояние входа и счёта в Devel Browser недоступно приложению"
        authTransferStatus = "Проверяю авторизацию"
        connectionStatusText = "Проверяю авторизацию существующего WebSocket-соединения…"
        Log.i("TradeMatrixDiag", "DEMO confirmation requested; checking existing sanitized connection state")
        val pendingContent = pendingPocketImportContent
        pendingPocketImportContent = null
        connectionProgressExecutor.execute {
            val diagnostic = try {
                PocketPythonBridge.diagnostics()
            } catch (error: Exception) {
                JSONObject().apply {
                    put("ok", false)
                    put(
                        "error",
                        "Не удалось проверить существующее соединение: " +
                            TradeMatrixApplication.describeDiagnosticError(error),
                    )
                }
            }
            handler.post {
                demoCheckInProgress = false
                authTransferStatus = "Проверяю DEMO"
                val authorized = diagnostic.optBoolean("authorized")
                val accountType = diagnostic.optString("account_type", "UNKNOWN")
                pocketWebSocketRunning = diagnostic.optBoolean("websocket_running")
                pocketAuthorizationConfirmed = authorized
                pocketAccountType = accountType
                pocketFirstQuoteReceived = diagnostic.optBoolean("first_market_quote")
                pocketMarketDataFresh = diagnostic.optBoolean("market_data_fresh")
                pocketTimeSynced = diagnostic.optBoolean("time_synced")
                pocketAccountConfirmed = false

                if (authorized && accountType == "DEMO") {
                    pocketAccountConfirmed = true
                    pocketLoginRequired = false
                    pocketState = PocketConnectionState.RECEIVING_QUOTES
                    authTransferStatus = "Подтверждён сервером · подключаюсь к котировкам"
                    connectionStatusText =
                        "Авторизация WebSocket подтверждена; DEMO определён по принятому AUTH. " +
                            "Ожидаю свежие котировки."
                    Log.i(
                        "TradeMatrixDiag",
                        "Existing WebSocket AUTH confirmed; mode=DEMO, " +
                            "websocket=${pocketWebSocketRunning}, freshQuotes=${pocketMarketDataFresh}",
                    )
                    subscribePocketPair()
                } else if (authorized && accountType == "REAL") {
                    pocketState = PocketConnectionState.ERROR
                    authTransferStatus = "Обнаружен REAL-счёт. Переключитесь на DEMO"
                    connectionStatusText =
                        "WebSocket авторизован, но принят AUTH/ответ баланса указывает REAL. " +
                            "Подключение DEMO не выполняется."
                    Log.w("TradeMatrixDiag", "Existing authorized WebSocket is REAL; DEMO connection refused")
                } else if (pendingContent != null) {
                    authTransferStatus = "Ищу WebSocket AUTH"
                    importSharedContent(pendingContent)
                } else if (!diagnostic.optBoolean("ok", false)) {
                    authTransferStatus = "Ошибка проверки авторизации"
                    connectionStatusText = diagnostic.optString(
                        "error",
                        "Не удалось проверить существующее соединение",
                    )
                    Log.w("TradeMatrixDiag", connectionStatusText)
                } else {
                    authTransferStatus = "Ищу WebSocket AUTH"
                    connectionStatusText =
                        "Вход/DEMO браузера проверить нельзя. Devel Browser не предоставляет " +
                            "документированный интерфейс передачи AUTH. Поделитесь HAR или вставьте " +
                            "полное 42[\"auth\", {...}] сообщение; сервер проверит авторизацию и DEMO."
                    Log.i(
                        "TradeMatrixDiag",
                        "No authorized local WebSocket or imported AUTH; manual HAR/AUTH is required",
                    )
                }
            }
        }
    }

    private fun handleIncomingIntent(incoming: Intent?) {
        if (incoming == null) return
        if (incoming.action != Intent.ACTION_SEND && incoming.action != Intent.ACTION_SEND_MULTIPLE) return
        authTransferStatus = "Получен файл или текст; поиск AUTH"

        if (incoming.action == Intent.ACTION_SEND_MULTIPLE) {
            @Suppress("DEPRECATION")
            val sharedUris = incoming.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                .orEmpty()
                .ifEmpty {
                    buildList {
                        val clip = incoming.clipData ?: return@buildList
                        for (index in 0 until clip.itemCount) {
                            clip.getItemAt(index).uri?.let(::add)
                        }
                    }
                }
            if (sharedUris.isNotEmpty()) {
                importSharedUris(sharedUris)
                return
            }
        } else {
            @Suppress("DEPRECATION")
            val streamUri = incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                ?: incoming.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            if (streamUri != null) {
                importSharedUri(streamUri)
                return
            }
        }

        val sharedText = incoming.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        if (!sharedText.isNullOrBlank()) {
            importSharedContent(sharedText)
        } else {
            Toast.makeText(this, "В переданных данных нет HAR-файла или AUTH-текста.", Toast.LENGTH_LONG).show()
        }
    }

    private fun importSharedUri(uri: Uri) {
        authTransferStatus = "Чтение файла"
        connectionStatusText = "Состояние: чтение переданного HAR / AUTH"
        importExecutor.execute {
            val content = try {
                contentResolver.openInputStream(uri)?.use(::readImportedText)
                    ?: throw IllegalStateException("Не удалось открыть переданный файл")
            } catch (error: Exception) {
                handler.post {
                    authTransferStatus = "Импорт недействителен"
                    connectionStatusText =
                        "Состояние: ошибка импорта\nНе удалось прочитать HAR / AUTH (${error.javaClass.simpleName})"
                }
                return@execute
            }
            importSharedContent(content)
        }
    }

    private fun importSharedUris(uris: List<Uri>) {
        authTransferStatus = "Чтение файлов HAR / AUTH"
        importExecutor.execute {
            val combinedContent = JSONArray()
            var lastReadError: String? = null
            for (uri in uris) {
                val content = try {
                    contentResolver.openInputStream(uri)?.use(::readImportedText)
                        ?: throw IllegalStateException("Не удалось открыть переданный файл")
                } catch (error: Exception) {
                    lastReadError = "Не удалось прочитать файл (${error.javaClass.simpleName})"
                    continue
                }
                combinedContent.put(parseImportedJsonOrText(content))
            }
            if (combinedContent.length() == 0) {
                handler.post {
                    authTransferStatus = "Импорт недействителен"
                    connectionStatusText = "Состояние: ошибка импорта\n" +
                        (lastReadError ?: "В переданных файлах нет данных.")
                }
                return@execute
            }
            val combinedText = combinedContent.toString()
            handler.post { importSharedContent(combinedText) }
        }
    }

    private fun parseImportedJsonOrText(content: String): Any {
        return try {
            val tokener = JSONTokener(content)
            val parsed = tokener.nextValue()
            if (tokener.nextClean() == '\u0000') parsed else content
        } catch (_: Exception) {
            content
        }
    }

    private fun readImportedText(input: java.io.InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > MAX_IMPORTED_CONTENT_BYTES) {
                throw IllegalArgumentException("Файл превышает лимит импорта 25 МБ")
            }
            output.write(buffer, 0, count)
        }
        return output.toByteArray().toString(StandardCharsets.UTF_8)
    }

    private fun importSharedContent(content: String) {
        handler.post {
            if (content.isBlank()) {
                authTransferStatus = "Импорт недействителен"
                connectionStatusText = "Состояние: ошибка импорта\nПереданный HAR / AUTH пуст."
                return@post
            }
            if (content.length > MAX_IMPORTED_CONTENT_BYTES) {
                authTransferStatus = "Импорт недействителен"
                connectionStatusText = "Состояние: ошибка импорта\nФайл превышает лимит импорта 25 МБ."
                return@post
            }
            if (!browserDemoConfirmed) {
                pendingPocketImportContent = content
                authTransferStatus = "Подтвердите активный DEMO перед поиском AUTH"
                connectionStatusText =
                    "Состояние: ожидание подтверждения DEMO\n" +
                        "Нажмите «Я ПОДКЛЮЧИЛСЯ К DEMO» после проверки счёта в Pocket Option."
                return@post
            }
            authTransferStatus = "Поиск AUTH"
            connectionStatusText = "Состояние: поиск Demo AUTH в переданных данных"
            importExecutor.execute {
                val result = try {
                    PocketPythonBridge.extractImportedAuth(content)
                } catch (error: Exception) {
                    JSONObject().apply {
                        put("ok", false)
                        put("error", "Не удалось разобрать HAR / AUTH (${error.javaClass.simpleName})")
                    }
                }
                handler.post {
                    finishImportedAuthImport(result)
                }
            }
        }
    }

    private fun finishImportedAuthImport(result: JSONObject) {
        if (!result.optBoolean("ok", false)) {
            val code = result.optString("code")
            authTransferStatus = pocketImportFailureStatus(code)
            pocketAccountType = if (code == "REAL_ACCOUNT") "REAL" else "UNKNOWN"
            connectionStatusText =
                "Состояние: $authTransferStatus\n" +
                    result.optString("error", "Не удалось извлечь или проверить данные сессии")
            return
        }
        val packet = result.optString("auth_packet")
        if (packet.isBlank()) {
            authTransferStatus = "Импорт недействителен"
            connectionStatusText = "Состояние: ошибка импорта\nИмпорт не вернул AUTH-пакет."
            return
        }
        authInput = ""
        connectPocketAccount(packet, "Demo AUTH из экспорта; проверка сервера")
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
        marketSyncStatusText = if (syncedNames.isEmpty()) {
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
        val period = MarketDataRepository.CANDLE_PERIOD_SECONDS
        val generation = marketGeneration
        pocketState = PocketConnectionState.RECEIVING_QUOTES
        updatePocketStatus("Синхронизация выбранного инструмента…")
        executor.execute {
            val result = try {
                PocketPythonBridge.subscribe(symbol, period)
            } catch (error: Exception) {
                JSONObject().apply {
                    put("ok", false)
                    put("code", "ANDROID_BRIDGE_CALL_ERROR")
                    put("error", "Ошибка вызова bridge при подписке (${error.javaClass.simpleName})")
                }
            }
            handler.post {
                if (generation != marketGeneration || symbol != pocketSymbol()) return@post
                if (result.optBoolean("ok", false)) {
                    pocketState = PocketConnectionState.RECEIVING_QUOTES
                    updatePocketStatus("Получение актуальной цены и свечей")
                    refreshPocketMarket(showErrors = false)
                } else {
                    pocketState = if (result.optString("error").contains("disconnected", true)) {
                        PocketConnectionState.RECONNECTING
                    } else {
                        PocketConnectionState.ERROR
                    }
                    connectionStatusText = "Состояние: ОШИБКА ПОДКЛЮЧЕНИЯ\n" +
                        result.optString("code").takeIf { it.isNotBlank() }?.plus("\n").orEmpty() +
                        result.optString("error", "Не удалось подписаться на котировки")
                }
            }
        }
    }

    private fun updatePocketStatus(detail: String) {
        val snapshot = pocketSnapshot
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
        val connected = pocketAccountConfirmed &&
            pocketWebSocketRunning &&
            pocketAuthorizationConfirmed &&
            pocketTimeSynced &&
            pocketFirstQuoteReceived &&
            pocketMarketDataFresh &&
            pocketQuoteUpdateCount >= MIN_CONNECTED_QUOTE_UPDATES &&
            pocketState == PocketConnectionState.CONNECTED &&
            snapshot?.currentPrice != null &&
            snapshot.candles.size >= 2 &&
            snapshot.timestampMillis > 0 &&
            System.currentTimeMillis() - snapshot.timestampMillis <= MarketDataRepository.MAX_QUOTE_AGE_MILLIS
        val quotes = pocketLatestPrice != null &&
            pocketLatestTimestamp > 0 &&
            (System.currentTimeMillis() - pocketLatestTimestampMillis()) in 0..MarketDataRepository.MAX_QUOTE_AGE_MILLIS
        val instrument = currentInstrument()
        val assetInfo = pocketAssets[instrument.symbol]
        connectionStatusText =
            "POCKET OPTION: ${if (connected) "CONNECTED" else "DISCONNECTED"}\n" +
            "Состояние: $stateText\n" +
            "Авторизация: ${if (pocketAuthorizationConfirmed) "подтверждена" else "не подтверждена"} · " +
            "Аккаунт: $pocketAccountType\n" +
            "WebSocket: ${if (pocketWebSocketRunning) "подключён" else "отключён"} · " +
            "DEMO: ${if (pocketAccountType == "DEMO") "да" else "не подтверждён"}\n" +
            "Инструмент: ${instrument.displayName} · ${if (instrument.isOtc) "OTC" else "обычный"} · " +
            "Доступность: ${if (assetInfo != null) "есть" else "ожидание"}\n" +
            "Экспирация: ${currentExpiration().second}\n" +
            "Цена: ${if (quotes) validPrice(pocketLatestPrice ?: Double.NaN) else "ожидание котировки"}\n" +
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
            connectionStatusText = "Состояние: ОШИБКА ПОДКЛЮЧЕНИЯ\nPocket Option не авторизован"
            onComplete?.invoke()
            return
        }
        val symbol = pocketSymbol()
        val period = MarketDataRepository.CANDLE_PERIOD_SECONDS
        val expirationSeconds = currentExpiration().first
        val generation = marketGeneration
        pocketState = PocketConnectionState.RECEIVING_QUOTES
        updatePocketStatus("Получение свечей и рыночных обновлений…")
        executor.execute {
            val result = try {
                val subscribed = PocketPythonBridge.subscribe(symbol, period)
                if (!subscribed.optBoolean("ok", false)) {
                    JSONObject().apply {
                        put("ok", false)
                        put("code", subscribed.optString("code", "SUBSCRIPTION_ERROR"))
                        put("error", subscribed.optString("error", "Не удалось подписаться на котировки"))
                    }
                } else {
                    PocketPythonBridge.market(symbol, period, 120, 1)
                }
            } catch (error: Exception) {
                JSONObject().apply {
                    put("ok", false)
                    put("code", "ANDROID_BRIDGE_CALL_ERROR")
                    put("error", "Ошибка вызова bridge при запросе рыночных данных (${error.javaClass.simpleName})")
                }
            }
            handler.post {
                if (generation != marketGeneration || symbol != pocketSymbol() || expirationSeconds != currentExpiration().first) {
                    onComplete?.invoke()
                    return@post
                }
                if (result.optBoolean("ok", false) &&
                    result.optString("symbol") == symbol &&
                    result.optInt("period", -1) == period &&
                    result.optBoolean("connected", false) &&
                    result.optBoolean("time_synced", false)
                ) {
                    pocketTimeSynced = true
                    pocketServerTimestamp = result.optLong("server_timestamp", pocketServerTimestamp)
                    val candles = mutableListOf<Candle>()
                    val ticks = mutableListOf<MarketTick>()
                    val candleArray = result.optJSONArray("candles")
                    if (candleArray != null) {
                        for (i in 0 until candleArray.length()) {
                            val candle = candleArray.optJSONObject(i) ?: continue
                            val time = candle.optLong("time", candle.optLong("timestamp", 0L))
                            val open = candle.optDouble("open", Double.NaN)
                            val high = candle.optDouble("high", Double.NaN)
                            val low = candle.optDouble("low", Double.NaN)
                            val close = candle.optDouble("close", Double.NaN)
                            if (time > 0 && open.isFinite() && high.isFinite() &&
                                low.isFinite() && close.isFinite() && open > 0 &&
                                high >= low && close > 0
                            ) {
                                candles += Candle(normalizeSeconds(time), open, high, low, close)
                            }
                        }
                    }
                    val tickArray = result.optJSONArray("ticks")
                    if (tickArray != null) {
                        for (i in 0 until tickArray.length()) {
                            val tick = tickArray.optJSONArray(i) ?: continue
                            val time = normalizeSeconds(tick.optLong(0))
                            val price = tick.optDouble(1, Double.NaN)
                            if (time > 0 && price.isFinite() && price > 0) {
                                ticks += MarketTick(time, price)
                            }
                        }
                    }
                    val instrument = currentInstrument()
                    val snapshot = MarketSnapshot(
                        symbol = symbol,
                        displayName = instrument.displayName,
                        assetId = result.optString("asset_id").takeIf { it.isNotBlank() }
                            ?: pocketAssets[symbol]?.optString("id")?.takeIf { it.isNotBlank() },
                        isOtc = result.optBoolean("is_otc", instrument.isOtc),
                        expirationSeconds = expirationSeconds,
                        currentPrice = null,
                        candles = candles.sortedBy { it.startBucket }.distinctBy { it.startBucket }.takeLast(120),
                        ticks = ticks.sortedBy { it.timestampSeconds }.distinctBy { it.timestampSeconds }.takeLast(500),
                        timestampMillis = 0L,
                        technicalIndicators = MarketSnapshot.indicators(candles),
                    )
                    pocketSnapshot = snapshot.ticks.lastOrNull()?.let {
                        snapshot.withTick(it, MarketDataRepository.CANDLE_PERIOD_SECONDS)
                    } ?: snapshot
                    if (
                        pocketSnapshot?.currentPrice != null &&
                        isSnapshotFresh(pocketSnapshot) &&
                        pocketQuoteUpdateCount >= MIN_CONNECTED_QUOTE_UPDATES
                    ) {
                        pocketState = PocketConnectionState.CONNECTED
                    } else {
                        pocketState = PocketConnectionState.RECEIVING_QUOTES
                    }
                    updatePocketStatus("Данные Pocket Option синхронизированы")
                } else {
                    pocketState = when {
                        !pocketAccountConfirmed -> PocketConnectionState.ERROR
                        !result.optBoolean("connected", false) -> PocketConnectionState.RECONNECTING
                        else -> PocketConnectionState.RECEIVING_QUOTES
                    }
                    connectionStatusText = "POCKET OPTION: DISCONNECTED\nСостояние: " +
                        "${if (pocketState == PocketConnectionState.RECONNECTING) "ПЕРЕПОДКЛЮЧЕНИЕ" else "ОЖИДАНИЕ РЫНОЧНЫХ ДАННЫХ"}\n" +
                        result.optString("code").takeIf { it.isNotBlank() }?.plus("\n").orEmpty() +
                        result.optString("error", "Для выбранного инструмента данные пока недоступны")
                    if (showErrors) Toast.makeText(this, "Не удалось получить актуальные данные Pocket Option", Toast.LENGTH_LONG).show()
                }
                onComplete?.invoke()
            }
        }
    }

    private fun refreshPocketQuote() {
        if (!pocketAccountConfirmed || quoteQueryRunning) return
        quoteQueryRunning = true
        val symbol = pocketSymbol()
        val generation = marketGeneration
        quoteExecutor.execute {
            val result = try {
                PocketPythonBridge.quote(symbol)
            } catch (error: Exception) {
                JSONObject().apply {
                    put("ok", false)
                    put("connected", false)
                    put("code", "ANDROID_BRIDGE_CALL_ERROR")
                    put("error", "Ошибка вызова bridge при запросе цены (${error.javaClass.simpleName})")
                }
            }
            handler.post {
                quoteQueryRunning = false
                if (!pocketAccountConfirmed || generation != marketGeneration || symbol != pocketSymbol()) return@post
                if (!result.optBoolean("connected", false)) {
                    pocketWebSocketRunning = false
                    pocketAuthorizationConfirmed = false
                    pocketMarketDataFresh = false
                    pocketQuoteUpdateCount = 0
                    lastPocketQuoteTimestamp = 0L
                    pocketState = PocketConnectionState.RECONNECTING
                    val code = result.optString("code")
                    val detail = result.optString("error").ifBlank {
                        "Восстановление соединения Pocket Option…"
                    }
                    updatePocketStatus(if (code.isBlank()) detail else "$code · $detail")
                    return@post
                }
                pocketTimeSynced = result.optBoolean("time_synced", pocketTimeSynced)
                if (!result.optBoolean("ok", false) || result.optString("symbol") != symbol) {
                    pocketState = PocketConnectionState.RECEIVING_QUOTES
                    updatePocketStatus("Ожидание обновления цены Pocket Option…")
                    return@post
                }
                val timestamp = normalizeSeconds(result.optLong("timestamp", 0L))
                val price = result.optDouble("price", Double.NaN)
                if (timestamp <= 0 || !price.isFinite() || price <= 0) return@post
                if (timestamp > lastPocketQuoteTimestamp) {
                    lastPocketQuoteTimestamp = timestamp
                    pocketQuoteUpdateCount++
                }

                val current = pocketSnapshot
                val instrument = currentInstrument()
                val base = if (current?.symbol == symbol) current else MarketSnapshot(
                    symbol = symbol,
                    displayName = instrument.displayName,
                    assetId = result.optString("asset_id").takeIf { it.isNotBlank() }
                        ?: pocketAssets[symbol]?.optString("id")?.takeIf { it.isNotBlank() },
                    isOtc = result.optBoolean("is_otc", instrument.isOtc),
                    expirationSeconds = currentExpiration().first,
                    currentPrice = null,
                    candles = emptyList(),
                    ticks = emptyList(),
                    timestampMillis = 0L,
                    technicalIndicators = emptyMap(),
                )
                pocketSnapshot = base.withTick(
                    MarketTick(timestamp, price),
                    MarketDataRepository.CANDLE_PERIOD_SECONDS,
                )
                pocketState = if (
                    isSnapshotFresh(pocketSnapshot) &&
                    pocketQuoteUpdateCount >= MIN_CONNECTED_QUOTE_UPDATES
                ) {
                    PocketConnectionState.CONNECTED
                } else {
                    PocketConnectionState.RECEIVING_QUOTES
                }
                updatePocketStatus("Цена обновляется из WebSocket Pocket Option")
            }
        }
    }

    private fun isSnapshotFresh(snapshot: MarketSnapshot?): Boolean {
        if (!pocketTimeSynced || snapshot == null || snapshot.currentPrice == null ||
            snapshot.candles.size < 2 || snapshot.timestampMillis <= 0
        ) return false
        val age = System.currentTimeMillis() - snapshot.timestampMillis
        return age in 0..MarketDataRepository.MAX_QUOTE_AGE_MILLIS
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
            pocketSnapshot,
            instrument.symbol,
            pocketState == PocketConnectionState.RECEIVING_QUOTES ||
                pocketState == PocketConnectionState.CONNECTED,
            pocketAccountConfirmed,
            expiration.first,
            strategyConfig(),
        )
        val formationMillis = if (pocketTimeSynced && serverTimeMillis() > 0) serverTimeMillis() else System.currentTimeMillis()
        signalExpiresMillis = formationMillis + expiration.first * 1000L
        signalEndPrice = null
        signalResultChecked = false
        val countdown = formatCountdown(signalExpiresMillis - formationMillis)
        latestAnalysis = result
        signalTimingText = "Вход ${formatMillis(formationMillis)} · до экспирации $countdown"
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
            signalTimingText = "$resultText · котировка: ${validPrice(signalEndPrice ?: Double.NaN)}"
        } else if (remaining > 0) {
            signalTimingText = "Вход ${formatMillis(signalExpiresMillis - currentExpiration().first * 1000L)} · до экспирации $countdown"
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
                demoDealsStatusText = "DEMO DEALS: open=$openCount · closed=$closedCount · pending=$pendingCount"
            }
        }
    }

    private fun currentInstrument() = MarketDataRepository.instruments[selectedPairIndex]
    private fun currentExpiration() = MarketDataRepository.expirations[selectedExpirationIndex]
    private fun validPrice(price: Double): String =
        if (price.isFinite() && price > 0) "%.5f".format(Locale.US, price) else "—"
    private fun formatMillis(timestampMillis: Long): String =
        if (timestampMillis <= 0) "—"
        else SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(timestampMillis))

    private fun normalizeSeconds(timestamp: Long): Long =
        if (timestamp >= 1_000_000_000_000L) timestamp / 1000 else timestamp

    private fun pocketLatestTimestampMillis(): Long = pocketSnapshot?.timestampMillis ?: 0L

    private fun serverTimeMillis(): Long =
        if (pocketServerTimestamp <= 0) 0L else if (pocketServerTimestamp >= 1_000_000_000_000L) {
            pocketServerTimestamp
        } else {
            pocketServerTimestamp * 1000
        }

    private fun addHistory(item: SignalHistoryItem) {
        SignalHistoryStore.add(prefs, item)
        historyItems = SignalHistoryStore.load(prefs)
    }

    companion object {
        private const val DEV_BROWSER_PACKAGE = "ooo.alienz.devinspector"
        private const val MAX_IMPORTED_CONTENT_BYTES = 25 * 1024 * 1024
        private const val MIN_CONNECTED_QUOTE_UPDATES = 2
    }
}
