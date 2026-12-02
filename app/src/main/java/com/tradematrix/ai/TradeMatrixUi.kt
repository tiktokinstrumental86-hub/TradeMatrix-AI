package com.tradematrix.ai

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Screen = Color(0xFF080D17)
private val Panel = Color(0xFF111A29)
private val PanelRaised = Color(0xFF172235)
private val Line = Color(0xFF26344A)
private val TextPrimary = Color(0xFFEAF1FC)
private val TextMuted = Color(0xFF8A9AB2)
private val Green = Color(0xFF35D07F)
private val Red = Color(0xFFFF5A67)
private val Blue = Color(0xFF5B9CFF)

private enum class TradeTab(val title: String, val glyph: String) {
    HOME("Главная", "⌂"),
    ANALYTICS("Аналитика", "◈"),
    HISTORY("История", "◷"),
    SETTINGS("Настройки", "⚙"),
}

@Composable
fun TradeMatrixApp(
    selectedPair: Int,
    selectedExpiration: Int,
    connectionStatus: String,
    devBrowserStatus: String,
    pocketPageStatus: String,
    authTransferStatus: String,
    pocketLoginRequired: Boolean,
    accountType: String,
    authorizationConfirmed: Boolean,
    websocketConnected: Boolean,
    firstQuoteReceived: Boolean,
    freshQuoteReceived: Boolean,
    quoteUpdateCount: Int,
    snapshot: MarketSnapshot?,
    analysis: SourceAnalysisResult?,
    signalTiming: String,
    marketSyncStatus: String,
    demoDealsStatus: String,
    history: List<SignalHistoryItem>,
    authInput: String,
    onAuthInputChange: (String) -> Unit,
    diagnostics: String,
    strategyFlags: Map<String, Boolean>,
    onPairSelected: (Int) -> Unit,
    onExpirationSelected: (Int) -> Unit,
    onConnectPocket: () -> Unit,
    onOpenPocket: () -> Unit,
    onPocketLogin: () -> Unit,
    onConfirmPocketDemo: () -> Unit,
    onImportPocketAuth: () -> Unit,
    onRequestSignal: () -> Unit,
    onStrategyChanged: (String, Boolean) -> Unit,
) {
    var selectedTab by remember { mutableStateOf(TradeTab.HOME) }
    val pair = MarketDataRepository.instruments.getOrNull(selectedPair)
    val expiration = MarketDataRepository.expirations.getOrNull(selectedExpiration)
    val connected = connectionStatus.startsWith("POCKET OPTION: CONNECTED") &&
        accountType == "DEMO" &&
        authorizationConfirmed &&
        websocketConnected &&
        freshQuoteReceived &&
        quoteUpdateCount >= 2
    val colors = darkColorScheme(
        primary = Green,
        secondary = Blue,
        background = Screen,
        surface = Panel,
        onPrimary = Color(0xFF06130D),
        onBackground = TextPrimary,
        onSurface = TextPrimary,
    )

    MaterialTheme(colorScheme = colors) {
        Scaffold(
            containerColor = Screen,
            bottomBar = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Panel)
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TradeTab.entries.forEach { tab ->
                        val active = tab == selectedTab
                        TextButton(onClick = { selectedTab = tab }) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    tab.glyph,
                                    color = if (active) Green else TextMuted,
                                    fontSize = 19.sp,
                                    lineHeight = 21.sp,
                                )
                                Text(
                                    tab.title,
                                    color = if (active) TextPrimary else TextMuted,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp),
            ) {
                AppHeader(connected = connected, accountType = accountType)
                AnimatedContent(
                    targetState = selectedTab,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "trade-screen",
                    modifier = Modifier.weight(1f),
                ) { tab ->
                    when (tab) {
                        TradeTab.HOME -> HomeScreen(
                            selectedPair = pair?.displayName ?: "—",
                            selectedExpiration = expiration?.second ?: "—",
                            connectionStatus = connectionStatus,
                            connected = connected,
                            snapshot = snapshot,
                            analysis = analysis,
                            signalTiming = signalTiming,
                            marketSyncStatus = marketSyncStatus,
                            onPairSelected = onPairSelected,
                            onExpirationSelected = onExpirationSelected,
                            onRequestSignal = onRequestSignal,
                        )
                        TradeTab.ANALYTICS -> AnalyticsScreen(snapshot, analysis, strategyFlags)
                        TradeTab.HISTORY -> HistoryScreen(history)
                        TradeTab.SETTINGS -> SettingsScreen(
                            connectionStatus = connectionStatus,
                            devBrowserStatus = devBrowserStatus,
                            pocketPageStatus = pocketPageStatus,
                            authTransferStatus = authTransferStatus,
                            pocketLoginRequired = pocketLoginRequired,
                            accountType = accountType,
                            authorizationConfirmed = authorizationConfirmed,
                            websocketConnected = websocketConnected,
                            firstQuoteReceived = firstQuoteReceived,
                            freshQuoteReceived = freshQuoteReceived,
                            quoteUpdateCount = quoteUpdateCount,
                            marketSyncStatus = marketSyncStatus,
                            demoDealsStatus = demoDealsStatus,
                            authInput = authInput,
                            diagnostics = diagnostics,
                            strategyFlags = strategyFlags,
                            onAuthInputChange = onAuthInputChange,
                            onConnectPocket = onConnectPocket,
                            onOpenPocket = onOpenPocket,
                            onPocketLogin = onPocketLogin,
                            onConfirmPocketDemo = onConfirmPocketDemo,
                            onImportPocketAuth = onImportPocketAuth,
                            onStrategyChanged = onStrategyChanged,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppHeader(connected: Boolean, accountType: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(PanelRaised, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text("TM", color = Green, fontWeight = FontWeight.Black, fontSize = 15.sp)
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text("TRADE MATRIX", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("AI  ·  TRADING TERMINAL", color = TextMuted, fontSize = 9.sp, letterSpacing = 1.2.sp)
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(7.dp)
                        .background(if (connected) Green else Red, CircleShape),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    if (connected) "ONLINE" else "OFFLINE",
                    color = if (connected) Green else TextMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = .8.sp,
                )
            }
            Spacer(Modifier.height(5.dp))
            Text(
                if (accountType == "DEMO") "DEMO ACCOUNT" else "DEMO · НЕ ПОДТВЕРЖДЁН",
                color = if (accountType == "DEMO") Blue else TextMuted,
                fontSize = 8.sp,
            )
        }
    }
}

@Composable
private fun HomeScreen(
    selectedPair: String,
    selectedExpiration: String,
    connectionStatus: String,
    connected: Boolean,
    snapshot: MarketSnapshot?,
    analysis: SourceAnalysisResult?,
    signalTiming: String,
    marketSyncStatus: String,
    onPairSelected: (Int) -> Unit,
    onExpirationSelected: (Int) -> Unit,
    onRequestSignal: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SelectorField(
                label = "ВАЛЮТНАЯ ПАРА",
                value = selectedPair,
                items = MarketDataRepository.instruments.map { it.displayName },
                onSelected = onPairSelected,
                modifier = Modifier.weight(1.35f),
            )
            SelectorField(
                label = "ЭКСПИРАЦИЯ",
                value = selectedExpiration,
                items = MarketDataRepository.expirations.map { it.second },
                onSelected = onExpirationSelected,
                modifier = Modifier.weight(1f),
            )
        }

        CardPanel {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column {
                    Eyebrow("РЫНОЧНЫЙ ГРАФИК  ·  1M")
                    Spacer(Modifier.height(5.dp))
                    Text(
                        snapshot?.currentPrice?.let { "%.5f".format(Locale.US, it) } ?: "—",
                        color = TextPrimary,
                        fontSize = 25.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    if (snapshot?.currentPrice != null) "LIVE" else "ОЖИДАНИЕ ДАННЫХ",
                    color = if (snapshot?.currentPrice != null) Green else TextMuted,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(12.dp))
            CandlestickChart(snapshot = snapshot, modifier = Modifier.fillMaxWidth().height(170.dp))
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    if (snapshot == null) "Котировки появятся после подключения Pocket Option"
                    else "${snapshot.candles.size} свечей · данные Pocket Option",
                    color = TextMuted,
                    fontSize = 10.sp,
                )
                Text(
                    snapshot?.timestampMillis?.let { formatTime(it) } ?: "—",
                    color = TextMuted,
                    fontSize = 10.sp,
                )
            }
        }

        CardPanel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(8.dp)
                        .background(if (connected) Green else Red, CircleShape),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (connected) "POCKET OPTION ПОДКЛЮЧЁН" else connectionHeadline(connectionStatus),
                    color = if (connected) Green else TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(5.dp))
            Text(
                when {
                    connected -> "WebSocket подтверждён · получаем актуальные котировки"
                    connectionStatus.contains("ПРОВЕР", ignoreCase = true) -> "Проверка авторизации и соединения"
                    else -> "Откройте настройки, чтобы подключить DEMO-аккаунт"
                },
                color = TextMuted,
                fontSize = 11.sp,
            )
        }
        if (marketSyncStatus.isNotBlank()) {
            CardPanel {
                Eyebrow("СИНХРОНИЗАЦИЯ РЫНКА")
                Spacer(Modifier.height(6.dp))
                Text(marketSyncStatus, color = TextMuted, fontSize = 10.sp, lineHeight = 14.sp, maxLines = 4)
            }
        }

        Button(
            onClick = onRequestSignal,
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color(0xFF07130D)),
        ) {
            Text("ПОЛУЧИТЬ СИГНАЛ", fontWeight = FontWeight.ExtraBold, letterSpacing = .8.sp)
        }

        SignalCard(analysis = analysis, timing = signalTiming, snapshot = snapshot)
        Text(
            "Сигнал — аналитическая оценка, не гарантия результата. Сделки исполняются вручную.",
            color = TextMuted,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            modifier = Modifier.padding(horizontal = 3.dp),
        )
    }
}

@Composable
private fun SignalCard(analysis: SourceAnalysisResult?, timing: String, snapshot: MarketSnapshot?) {
    val direction = analysis?.direction
    val accent = when (direction) {
        Direction.CALL -> Green
        Direction.PUT -> Red
        null -> Blue
    }
    CardPanel {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Column {
                Eyebrow("РЕЗУЛЬТАТ АНАЛИЗА")
                Spacer(Modifier.height(7.dp))
                Text(
                    direction?.name ?: if (analysis == null) "ОЖИДАНИЕ СИГНАЛА" else "НЕТ СИГНАЛА",
                    color = accent,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.sp,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Eyebrow("УВЕРЕННОСТЬ")
                Spacer(Modifier.height(7.dp))
                Text(
                    analysis?.confidencePercent?.let { "$it%" } ?: "—",
                    color = TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            when {
                analysis == null -> "Запросите сигнал на основе актуальных данных."
                analysis.reasons.isNotEmpty() -> analysis.reasons.joinToString("  ·  ")
                else -> analysis.reason
            },
            color = TextMuted,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        if (analysis != null) {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Metric("ВХОДНАЯ ЦЕНА", formatPrice(analysis.price))
                Metric("СВЕЧЕЙ", analysis.candleCount.toString())
            }
            Spacer(Modifier.height(8.dp))
            Text(timing, color = TextPrimary, fontSize = 11.sp)
        }
        if (snapshot?.currentPrice != null && direction != null) {
            Spacer(Modifier.height(8.dp))
            Text("Уверенность алгоритма не является вероятностью прибыли.", color = TextMuted, fontSize = 9.sp)
        }
    }
}

@Composable
private fun AnalyticsScreen(
    snapshot: MarketSnapshot?,
    analysis: SourceAnalysisResult?,
    strategyFlags: Map<String, Boolean>,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionTitle("Техническая картина", "Только расчёты по актуальным свечам")
        val candles = snapshot?.candles.orEmpty()
        val rsi = SignalEngine.computeRsi(candles, 14)
        val (supports, resistances) = SignalEngine.findSupportResistance(candles, 60)
        CardPanel {
            AnalyticsMetric("RSI · 14", rsi?.let { "%.1f".format(Locale.US, it) } ?: "Недостаточно данных")
            DividerLine()
            AnalyticsMetric(
                "MACD",
                "Не реализован в текущем движке",
                accent = TextMuted,
            )
            DividerLine()
            AnalyticsMetric(
                "Тренд",
                factorResult("trend", strategyFlags, analysis),
            )
            DividerLine()
            AnalyticsMetric(
                "Волатильность",
                factorResult("volatility", strategyFlags, analysis),
            )
            DividerLine()
            AnalyticsMetric(
                "Свечные модели",
                analysis?.reasons?.filter { it.contains("pin-bar", true) || it.contains("engulfing", true) }
                    ?.takeIf { it.isNotEmpty() }?.joinToString(" · ") ?: "Нет подтверждённой модели",
            )
            DividerLine()
            AnalyticsMetric(
                "Поддержка",
                supports.lastOrNull()?.let(::formatPrice) ?: "Недостаточно данных",
            )
            DividerLine()
            AnalyticsMetric(
                "Сопротивление",
                resistances.lastOrNull()?.let(::formatPrice) ?: "Недостаточно данных",
            )
        }

        CardPanel {
            Eyebrow("СИЛА СИГНАЛА")
            Spacer(Modifier.height(8.dp))
            Text(
                analysis?.confidencePercent?.let { "$it% · оценка алгоритма" } ?: "Не рассчитана",
                color = analysis?.confidencePercent?.let { Green } ?: TextMuted,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Включённые факторы: ${strategyFlags.count { it.value }} из ${strategyFlags.size}",
                color = TextMuted,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun HistoryScreen(history: List<SignalHistoryItem>) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionTitle("История сигналов", "${history.size} последних записей")
        if (history.isEmpty()) {
            CardPanel {
                Text("Сигналов пока нет", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                Text("Полученные сигналы появятся здесь.", color = TextMuted, fontSize = 12.sp)
            }
        } else {
            val wins = history.count { it.outcome == "WIN" }
            val losses = history.count { it.outcome == "LOSS" }
            val resolved = wins + losses
            val successRate = if (resolved > 0) "${wins * 100 / resolved}%" else "—"
            CardPanel {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Metric("CALL", history.count { it.direction == "CALL" }.toString())
                    Metric("PUT", history.count { it.direction == "PUT" }.toString())
                    Metric("WIN / LOSS", "$wins / $losses")
                    Metric("УСПЕХ", successRate)
                }
            }
        }
        history.forEach { item ->
            val direction = item.direction
            val accent = when (direction) {
                "CALL" -> Green
                "PUT" -> Red
                else -> TextMuted
            }
            CardPanel {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.symbol, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text("${item.expirationLabel} · ${if (item.isOtc) "OTC" else "Классический"}", color = TextMuted, fontSize = 10.sp)
                    }
                    Text(
                        direction.ifBlank { item.result },
                        color = accent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Metric("ВРЕМЯ", formatTime(item.atMillis))
                    Metric("УВЕРЕННОСТЬ", item.confidencePercent?.let { "$it%" } ?: "—")
                    Metric("РЕЗУЛЬТАТ", outcomeLabel(item.outcome))
                }
                if (item.factors.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(item.factors.joinToString(" · "), color = TextMuted, fontSize = 10.sp)
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    connectionStatus: String,
    devBrowserStatus: String,
    pocketPageStatus: String,
    authTransferStatus: String,
    pocketLoginRequired: Boolean,
    accountType: String,
    authorizationConfirmed: Boolean,
    websocketConnected: Boolean,
    firstQuoteReceived: Boolean,
    freshQuoteReceived: Boolean,
    quoteUpdateCount: Int,
    marketSyncStatus: String,
    demoDealsStatus: String,
    authInput: String,
    diagnostics: String,
    strategyFlags: Map<String, Boolean>,
    onAuthInputChange: (String) -> Unit,
    onConnectPocket: () -> Unit,
    onOpenPocket: () -> Unit,
    onPocketLogin: () -> Unit,
    onConfirmPocketDemo: () -> Unit,
    onImportPocketAuth: () -> Unit,
    onStrategyChanged: (String, Boolean) -> Unit,
) {
    var showDiagnostics by remember { mutableStateOf(false) }
    var manualAuthExpanded by remember { mutableStateOf(false) }
    val indicator = pocketConnectionIndicator(
        connectionStatus = connectionStatus,
        browserStatus = devBrowserStatus,
        pageStatus = pocketPageStatus,
        authStatus = authTransferStatus,
        accountType = accountType,
        websocketConnected = websocketConnected,
        authorizationConfirmed = authorizationConfirmed,
        freshQuotes = freshQuoteReceived,
        quoteUpdateCount = quoteUpdateCount,
    )
    val indicatorColor = when (indicator) {
        PocketConnectionIndicator.DISCONNECTED -> Color(0xFF8993A4)
        PocketConnectionIndicator.BROWSER_OPENING -> Color(0xFFFFD54F)
        PocketConnectionIndicator.WAITING_FOR_AUTH -> Color(0xFFFF8A32)
        PocketConnectionIndicator.AUTHORIZING -> Color(0xFF4F9BFF)
        PocketConnectionIndicator.CONNECTED -> Color(0xFF35D07F)
        PocketConnectionIndicator.ERROR -> Color(0xFFFF5A67)
    }
    val indicatorText = when (indicator) {
        PocketConnectionIndicator.DISCONNECTED -> "Pocket Option не подключён"
        PocketConnectionIndicator.BROWSER_OPENING -> "Открываем Pocket Option"
        PocketConnectionIndicator.WAITING_FOR_AUTH -> "Ожидаем Web Inspector / HAR"
        PocketConnectionIndicator.AUTHORIZING -> if (authorizationConfirmed) {
            "Авторизация подтверждена · получаем котировки"
        } else {
            "Проверяем AUTH / подключаем WebSocket"
        }
        PocketConnectionIndicator.CONNECTED ->
            "POCKET OPTION ПОДКЛЮЧЁН — КОТИРОВКИ ПОЛУЧАЮТСЯ"
        PocketConnectionIndicator.ERROR -> when {
            devBrowserStatus.contains("не найден", ignoreCase = true) ||
                devBrowserStatus.contains("ошибка", ignoreCase = true) ->
                "Devel Browser: $devBrowserStatus"
            pocketPageStatus.contains("ошибка", ignoreCase = true) ->
                "Pocket Option: $pocketPageStatus"
            authTransferStatus.contains("недействителен", ignoreCase = true) ||
                authTransferStatus.contains("отклонена", ignoreCase = true) ||
                authTransferStatus.contains("не найден", ignoreCase = true) -> "AUTH: $authTransferStatus"
            else -> connectionStatus.lines().drop(1).firstOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: "Ошибка подключения"
        }
    }
    val websocketStatusConnected = pocketWebSocketStatusConnected(
        accountType = accountType,
        authorizationConfirmed = authorizationConfirmed,
        websocketConnected = websocketConnected,
        freshQuotes = freshQuoteReceived,
        quoteUpdateCount = quoteUpdateCount,
    )
    val websocketStatusText = when {
        accountType == "REAL" -> "Отключён: обнаружен REAL-счёт"
        !websocketConnected -> "Отключён"
        !authorizationConfirmed -> "Транспорт открыт; ожидается подтверждение сервера"
        !websocketStatusConnected -> "AUTH подтверждён; ожидаются две свежие котировки"
        else -> "Подключён · DEMO, AUTH и котировки подтверждены"
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionTitle("Подключение", "Devel Browser · импорт HAR / AUTH")
        CardPanel {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(13.dp)
                        .background(indicatorColor, CircleShape),
                )
                Text(
                    indicatorText,
                    color = indicatorColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            StatusLine("Devel Browser", devBrowserStatus, devBrowserStatus == "Найден")
            StatusLine("Pocket Option", pocketPageStatus, pocketPageStatus == "Возврат выполнен")
            StatusLine(
                "AUTH",
                authTransferStatus,
                authTransferStatus == "Подтверждён сервером",
            )
            StatusLine(
                "Авторизация",
                when {
                    authorizationConfirmed -> "Подтверждена сервером"
                    connectionStatus.contains("ПРОВЕР", ignoreCase = true) -> "Проверка авторизации"
                    else -> "Не подтверждена"
                },
                authorizationConfirmed,
            )
            StatusLine("WebSocket", websocketStatusText, websocketStatusConnected)
            StatusLine(
                "Котировки",
                when {
                    freshQuoteReceived -> "Актуальные · $quoteUpdateCount обновления"
                    firstQuoteReceived -> "Получены · ожидается обновление"
                    else -> "Не получены"
                },
                freshQuoteReceived && quoteUpdateCount >= 2,
            )
            StatusLine(
                "Аккаунт",
                when (accountType) {
                    "DEMO" -> "DEMO указан в AUTH; авторизация сервера подтверждена"
                    "REAL" -> "Обнаружен REAL-счёт. Переключитесь на DEMO"
                    else -> "Не удалось подтвердить DEMO-режим"
                },
                accountType == "DEMO",
            )
            Spacer(Modifier.height(6.dp))
            Text(connectionStatus.lines().drop(1).joinToString("\n").take(700), color = TextMuted, fontSize = 10.sp, lineHeight = 15.sp)
            Text(
                marketSyncStatus.lines().take(14).joinToString("\n"),
                color = TextMuted,
                fontSize = 10.sp,
                lineHeight = 14.sp,
            )
            if (demoDealsStatus.isNotBlank()) {
                Text(demoDealsStatus, color = TextMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 5.dp))
            }
            Button(
                onClick = onOpenPocket,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PanelRaised, contentColor = TextPrimary),
            ) {
                Text("ПОДКЛЮЧИТЬ ЧЕРЕЗ DEVEL BROWSER")
            }
            Button(
                onClick = onConfirmPocketDemo,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFFF8A32),
                    contentColor = Color(0xFF1B1006),
                ),
            ) {
                Text("Я ПОДКЛЮЧИЛСЯ К DEMO")
            }
            Button(
                onClick = { manualAuthExpanded = !manualAuthExpanded },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PanelRaised, contentColor = TextPrimary),
            ) {
                Text("РУЧНОЕ ПОДКЛЮЧЕНИЕ AUTH")
            }
            if (pocketLoginRequired) {
                Text(
                    "Сервер отклонил переданный AUTH. Требуется повторный вход в аккаунт.",
                    color = Color(0xFFFF8A32),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
                Button(
                    onClick = onPocketLogin,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PanelRaised,
                        contentColor = TextPrimary,
                    ),
                ) {
                    Text("АВТОРИЗОВАТЬСЯ")
                }
            }
            Button(
                onClick = onImportPocketAuth,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PanelRaised, contentColor = TextPrimary),
            ) {
                Text("ИМПОРТИРОВАТЬ HAR / AUTH")
            }
            Text(
                "Кнопка открывает pocketoption.com в Devel Browser. После возврата нажмите «Я ПОДКЛЮЧИЛСЯ К DEMO»: " +
                    "приложение проверит существующее соединение, но не может прочитать состояние браузера. " +
                    "Для новой сессии откройте Web Inspector → Network и экспортируйте HAR (загрузка/поделиться). " +
                    "Передайте HAR в Trade Matrix AI: приложение " +
                    "ищет Socket.IO AUTH именно в WebSocket frames, проверяет Demo и отправляет его существующему " +
                    "клиенту. Само переключение панели и экспорт требуют действия в браузере. " +
                    "Приложение не может проверить состояние входа или продолжить чтение данных из другого приложения " +
                    "без экспорта.",
                color = TextMuted,
                fontSize = 10.sp,
                lineHeight = 14.sp,
            )
            if (manualAuthExpanded) {
                OutlinedTextField(
                    value = authInput,
                    onValueChange = onAuthInputChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Полное сообщение Socket.IO AUTH") },
                    placeholder = { Text("""42["auth", {...}]""") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = false,
                    minLines = 6,
                    maxLines = 10,
                    shape = RoundedCornerShape(12.dp),
                )
                Button(
                    onClick = onConnectPocket,
                    enabled = authInput.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Green,
                        contentColor = Color(0xFF07130D),
                    ),
                ) {
                    Text("ПРОВЕРИТЬ И ПОДКЛЮЧИТЬСЯ", fontWeight = FontWeight.Bold)
                }
            }
        }

        SectionTitle("Факторы анализа", "Существующий движок SignalEngine")
        CardPanel {
            listOf(
                "useLevels" to "Поддержка и сопротивление",
                "usePriceAction" to "Pin Bar / Engulfing",
                "useRsi" to "RSI",
                "useTrend" to "Краткосрочный тренд",
                "useVolatility" to "Волатильность",
            ).forEachIndexed { index, (key, title) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(title, color = TextPrimary, fontSize = 13.sp)
                    Switch(
                        checked = strategyFlags[key] == true,
                        onCheckedChange = { onStrategyChanged(key, it) },
                    )
                }
                if (index < 4) DividerLine()
            }
        }
        CardPanel {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Диагностика", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                    Text("Без значений AUTH, SSID и токенов", color = TextMuted, fontSize = 10.sp)
                }
                TextButton(onClick = { showDiagnostics = !showDiagnostics }) {
                    Text(if (showDiagnostics) "Скрыть" else "Показать")
                }
            }
            if (showDiagnostics) {
                Spacer(Modifier.height(8.dp))
                Text(diagnostics, color = TextMuted, fontSize = 10.sp, lineHeight = 15.sp)
            }
        }
    }
}

@Composable
private fun SelectorField(
    label: String,
    value: String,
    items: List<String>,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Column(modifier) {
        Eyebrow(label)
        Spacer(Modifier.height(5.dp))
        Box {
            TextButton(
                onClick = { expanded = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Panel, RoundedCornerShape(12.dp))
                    .padding(horizontal = 7.dp),
            ) {
                Text(
                    value,
                    modifier = Modifier.weight(1f),
                    color = TextPrimary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text("⌄", color = Green, fontSize = 16.sp)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                items.forEachIndexed { index, item ->
                    DropdownMenuItem(
                        text = { Text(item) },
                        onClick = {
                            onSelected(index)
                            expanded = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun CandlestickChart(snapshot: MarketSnapshot?, modifier: Modifier = Modifier) {
    val candles = snapshot?.candles.orEmpty().takeLast(42)
    Canvas(
        modifier = modifier
            .background(Color(0xFF0B1320), RoundedCornerShape(12.dp)),
    ) {
        val left = 8.dp.toPx()
        val right = size.width - 8.dp.toPx()
        val top = 10.dp.toPx()
        val bottom = size.height - 10.dp.toPx()
        repeat(4) { index ->
            val y = top + (bottom - top) * index / 3f
            drawLine(Line, Offset(left, y), Offset(right, y), strokeWidth = 1.dp.toPx())
        }
        if (candles.isEmpty()) return@Canvas
        val minValue = candles.minOf { it.low }
        val maxValue = candles.maxOf { it.high }
        val spread = (maxValue - minValue).takeIf { it > 0 } ?: (maxValue * .001)
        fun y(price: Double) = bottom - ((price - minValue) / spread).toFloat() * (bottom - top)
        val xStep = (right - left) / candles.size
        val candleWidth = (xStep * .56f).coerceIn(2.dp.toPx(), 9.dp.toPx())
        candles.forEachIndexed { index, candle ->
            val x = left + xStep * (index + .5f)
            val color = if (candle.close >= candle.open) Green else Red
            drawLine(color, Offset(x, y(candle.high)), Offset(x, y(candle.low)), strokeWidth = 1.dp.toPx())
            val bodyTop = y(maxOf(candle.open, candle.close))
            val bodyBottom = y(minOf(candle.open, candle.close))
            drawLine(
                color,
                Offset(x, bodyTop),
                Offset(x, maxOf(bodyTop + 1.dp.toPx(), bodyBottom)),
                strokeWidth = candleWidth,
                cap = StrokeCap.Square,
            )
        }
        val last = candles.last()
        val lastY = bottom - ((last.close - minValue) / spread).toFloat() * (bottom - top)
        drawLine(
            Blue.copy(alpha = .8f),
            Offset(left, lastY),
            Offset(right, lastY),
            strokeWidth = 1.dp.toPx(),
            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
        )
    }
}

@Composable
private fun CardPanel(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Panel),
        border = androidx.compose.foundation.BorderStroke(1.dp, Line),
    ) {
        Column(
            modifier = Modifier.padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
            content = content,
        )
    }
}

@Composable
private fun SectionTitle(title: String, subtitle: String) {
    Column(modifier = Modifier.padding(top = 3.dp, bottom = 1.dp)) {
        Text(title, color = TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Text(subtitle, color = TextMuted, fontSize = 11.sp)
    }
}

@Composable
private fun Eyebrow(value: String) {
    Text(value, color = TextMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = .8.sp)
}

@Composable
private fun Metric(label: String, value: String) {
    Column {
        Eyebrow(label)
        Spacer(Modifier.height(3.dp))
        Text(value, color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun AnalyticsMetric(label: String, value: String, accent: Color = TextPrimary) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = TextMuted, fontSize = 12.sp)
        Spacer(Modifier.width(12.dp))
        Text(value, color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun StatusLine(label: String, value: String, good: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = TextMuted, fontSize = 12.sp)
        Text(value, color = if (good) Green else TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun DividerLine() {
    Spacer(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Line),
    )
}

private fun connectionHeadline(status: String): String = when {
    status.contains("ОШИБКА", ignoreCase = true) -> "ОШИБКА ПОДКЛЮЧЕНИЯ"
    status.contains("ПРОВЕР", ignoreCase = true) -> "ПРОВЕРКА АВТОРИЗАЦИИ"
    status.contains("ПЕРЕПОДКЛЮЧ", ignoreCase = true) -> "ПЕРЕПОДКЛЮЧЕНИЕ"
    status.contains("КОТИРОВ", ignoreCase = true) -> "ПОЛУЧЕНИЕ КОТИРОВОК"
    else -> "POCKET OPTION ОТКЛЮЧЁН"
}

private fun factorResult(key: String, flags: Map<String, Boolean>, analysis: SourceAnalysisResult?): String {
    if (flags[key] != true) return "Отключён в настройках"
    if (analysis == null) return "Ожидание анализа"
    val matches = analysis.reasons.filter { it.contains(key, ignoreCase = true) }
    return matches.takeIf { it.isNotEmpty() }?.joinToString(" · ") ?: "Фактор не подтвердил направление"
}

private fun formatPrice(price: Double): String =
    if (price.isFinite() && price > 0) "%.5f".format(Locale.US, price) else "—"

private fun formatTime(timestampMillis: Long): String =
    if (timestampMillis <= 0) "—" else SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(timestampMillis))

private fun outcomeLabel(outcome: String): String = when (outcome) {
    "WIN" -> "WIN"
    "LOSS" -> "LOSS"
    "PENDING" -> "ОЖИДАНИЕ"
    "NO_SIGNAL" -> "НЕТ СИГНАЛА"
    else -> outcome.ifBlank { "—" }
}
