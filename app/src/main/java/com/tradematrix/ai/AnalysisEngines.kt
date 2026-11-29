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

enum class ComparisonOutcome {
    BOTH_CALL,
    BOTH_PUT,
    SIGNALS_MATCH,
    CONTRADICTION,
    INSUFFICIENT_DATA,
    ONE_SOURCE_NOT_CONNECTED,
    ONE_SOURCE_STALE,
}

object YahooAnalysisEngine {
    fun analyze(snapshot: MarketSnapshot, expirationSeconds: Int, cfg: StrategyConfig): SourceAnalysisResult {
        val age = (System.currentTimeMillis() - snapshot.timestampMillis).coerceAtLeast(0)
        if (age > 5 * 60_000) return SourceAnalysisResult(
            null, null, emptyList(), snapshot.currentPrice, snapshot.timestampMillis,
            snapshot.candles.size, false, "YAHOO FINANCE передаёт устаревшие данные (${age / 60_000} мин)",
        )
        val effectiveCfg = cfg.copy(expirationSeconds = expirationSeconds)
        val signal = SignalEngine.detectSignal(snapshot.displayName, snapshot.candles, effectiveCfg)
        return SourceAnalysisResult(
            signal?.direction, signal?.confidencePercent, signal?.reasons ?: emptyList(),
            snapshot.currentPrice, snapshot.timestampMillis, snapshot.candles.size, true,
            if (signal == null) "Условия индикаторов не сформировали направление" else "Сигнал рассчитан по Yahoo OHLC",
        )
    }
}

object PocketAnalysisEngine {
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
        val nowMillis = System.currentTimeMillis()
        val timestampMillis = timestampSeconds * 1000
        val age = (nowMillis - timestampMillis).coerceAtLeast(0)
        if (!connected || !accountConfirmed) return SourceAnalysisResult(
            null, null, emptyList(), price ?: Double.NaN, timestampMillis,
            candles.size, false, "Pocket Option не подключён",
        )
        if (timestampSeconds <= 0 || age > 5 * 60_000) return SourceAnalysisResult(
            null, null, emptyList(), price ?: Double.NaN, timestampMillis,
            candles.size, false, "Pocket Option передаёт устаревшие или отсутствующие данные",
        )
        if (price == null) return SourceAnalysisResult(
            null, null, emptyList(), Double.NaN, timestampMillis,
            candles.size, false, "Pocket Option котировки отсутствуют",
        )
        val signal = SignalEngine.detectSignal(
            symbol,
            candles,
            cfg.copy(expirationSeconds = expirationSeconds),
        )
        return SourceAnalysisResult(
            signal?.direction, signal?.confidencePercent, signal?.reasons ?: emptyList(),
            price, timestampMillis, candles.size, true,
            if (signal == null) "Условия индикаторов не сформировали направление" else "Сигнал рассчитан по Pocket OHLC",
        )
    }
}

object SourceComparisonEngine {
    fun compare(yahoo: SourceAnalysisResult, pocket: SourceAnalysisResult): ComparisonOutcome {
        if (!pocket.available && pocket.reason.contains("не подключён", ignoreCase = true)) {
            return ComparisonOutcome.ONE_SOURCE_NOT_CONNECTED
        }
        if (!yahoo.available || !pocket.available) {
            if (!yahoo.available && yahoo.reason.contains("устар", ignoreCase = true)) {
                return ComparisonOutcome.ONE_SOURCE_STALE
            }
            if (!pocket.available && pocket.reason.contains("устар", ignoreCase = true)) {
                return ComparisonOutcome.ONE_SOURCE_STALE
            }
            return ComparisonOutcome.INSUFFICIENT_DATA
        }
        val y = yahoo.direction
        val p = pocket.direction
        if (y == null || p == null) return ComparisonOutcome.INSUFFICIENT_DATA
        if (y == p) {
            return if (y == Direction.CALL) ComparisonOutcome.BOTH_CALL
            else ComparisonOutcome.BOTH_PUT
        }
        return ComparisonOutcome.CONTRADICTION
    }
}
