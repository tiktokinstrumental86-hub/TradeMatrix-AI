package com.tradematrix.ai

data class SourceAnalysisResult(
    val direction: Direction?,
    val confidencePercent: Int?,
    val reasons: List<String>,
    val price: Double,
    val timestampMillis: Long,
    val candleCount: Int,
    val available: Boolean,
    val reason: String,
)

object PocketAnalysisEngine {
    fun analyze(
        snapshot: MarketSnapshot?,
        selectedSymbol: String,
        connected: Boolean,
        accountConfirmed: Boolean,
        expirationSeconds: Int,
        cfg: StrategyConfig,
    ): SourceAnalysisResult {
        val nowMillis = System.currentTimeMillis()
        if (!connected || !accountConfirmed) return SourceAnalysisResult(
            null, null, emptyList(), Double.NaN, 0,
            snapshot?.candles?.size ?: 0, false, "Pocket Option не подключён",
        )
        if (snapshot == null || snapshot.symbol != selectedSymbol || snapshot.expirationSeconds != expirationSeconds) {
            return SourceAnalysisResult(
                null, null, emptyList(), Double.NaN, 0,
                snapshot?.candles?.size ?: 0, false, "Данные для выбранного инструмента ещё не получены",
            )
        }
        val quoteAge = nowMillis - snapshot.timestampMillis
        if (snapshot.timestampMillis <= 0 || quoteAge !in 0..MarketDataRepository.MAX_QUOTE_AGE_MILLIS) {
            return SourceAnalysisResult(
                null, null, emptyList(), snapshot.currentPrice ?: Double.NaN, snapshot.timestampMillis,
                snapshot.candles.size, false, "Котировка Pocket Option отсутствует или устарела",
            )
        }
        if (snapshot.currentPrice == null || !snapshot.currentPrice.isFinite() || snapshot.currentPrice <= 0) {
            return SourceAnalysisResult(
                null, null, emptyList(), Double.NaN, snapshot.timestampMillis,
                snapshot.candles.size, false, "Pocket Option котировки отсутствуют",
            )
        }
        val minimumCandles = SignalEngine.requiredCandles(cfg.copy(expirationSeconds = expirationSeconds))
        if (snapshot.candles.size < minimumCandles) {
            return SourceAnalysisResult(
                null, null, emptyList(), snapshot.currentPrice, snapshot.timestampMillis,
                snapshot.candles.size, false, "Недостаточно актуальных свечей для выбранных факторов",
            )
        }
        val latestCandleMillis = snapshot.candles.lastOrNull()?.startBucket?.let {
            if (it < 1_000_000_000_000L) it * 1000 else it
        } ?: 0
        val candleAge = nowMillis - latestCandleMillis
        if (latestCandleMillis <= 0 || candleAge !in 0..(2 * MarketDataRepository.CANDLE_PERIOD_SECONDS * 1000L)) {
            return SourceAnalysisResult(
                null, null, emptyList(), snapshot.currentPrice, snapshot.timestampMillis,
                snapshot.candles.size, false, "Свечи Pocket Option устарели",
            )
        }

        val signal = SignalEngine.detectSignal(
            snapshot.assetId ?: snapshot.symbol,
            snapshot.candles,
            cfg.copy(expirationSeconds = expirationSeconds),
        )
        return SourceAnalysisResult(
            signal?.direction, signal?.confidencePercent, signal?.reasons ?: emptyList(),
            snapshot.currentPrice, snapshot.timestampMillis, snapshot.candles.size, true,
            if (signal == null) "Условия индикаторов не сформировали направление" else "Сигнал рассчитан по Pocket OHLC",
        )
    }

    @Deprecated("Use analyze with a unified Pocket Option MarketSnapshot")
    fun analyze(
        symbol: String,
        connected: Boolean,
        accountConfirmed: Boolean,
        candles: List<Candle>,
        price: Double?,
        timestampSeconds: Long,
        expirationSeconds: Int,
        cfg: StrategyConfig,
    ): SourceAnalysisResult {
        val snapshot = if (price == null || timestampSeconds <= 0) null else MarketSnapshot(
            symbol = symbol,
            displayName = symbol,
            assetId = null,
            isOtc = symbol.endsWith("_otc", ignoreCase = true),
            expirationSeconds = expirationSeconds,
            currentPrice = price,
            candles = candles,
            ticks = listOf(MarketTick(timestampSeconds, price)),
            timestampMillis = timestampSeconds * 1000,
            technicalIndicators = MarketSnapshot.indicators(candles),
        )
        return analyze(snapshot, symbol, connected, accountConfirmed, expirationSeconds, cfg)
    }
}
