package com.tradematrix.ai

import kotlin.math.abs
import kotlin.math.max

/** Kotlin port of the signal-analysis rules in PocketOptionBot/services/new_signal.py.
 * No market data is invented here: callers must provide real, closed candles.
 */
data class Candle(val startBucket: Long, val open: Double, val high: Double, val low: Double, val close: Double) {
    val range: Double get() = high - low
}

data class StrategyConfig(
    val candleSeconds: Int = 60,
    val maxCandles: Int = 120,
    val expirationSeconds: Int = 60,
    val levelLookback: Int = 60,
    val rsiPeriod: Int = 14,
    val minFactors: Int = 1,
    val minSignalIntervalSec: Int = 60,
    val useLevels: Boolean = true,
    val usePriceAction: Boolean = true,
    val useRsi: Boolean = true,
    val useTrend: Boolean = false,
    val useVolatility: Boolean = false,
)

data class TradeSignal(
    val assetCode: String,
    val direction: Direction,
    val candle: Candle,
    val reasons: List<String>,
    val confidencePercent: Int,
)
enum class Direction { CALL, PUT }

object SignalEngine {
    fun requiredCandles(cfg: StrategyConfig): Int {
        val expirationCandles = (cfg.expirationSeconds / 60).coerceIn(1, 10)
        val requiredTrendCandles = max(11, 10 + expirationCandles)
        return buildList {
            add(2)
            if (cfg.useLevels) add(cfg.levelLookback.coerceAtLeast(20))
            if (cfg.useRsi) add(cfg.rsiPeriod + 1)
            if (cfg.useTrend || cfg.useVolatility) add(requiredTrendCandles)
        }.max()
    }

    fun parseCandles(text: String): Result<List<Candle>> {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return Result.failure(IllegalArgumentException("Enter at least two OHLC rows"))
        val candles = mutableListOf<Candle>()
        for ((index, line) in lines.withIndex()) {
            val values = line.split(',', ';', '|').map { it.trim() }
            if (values.size != 4) {
                return Result.failure(IllegalArgumentException("Row ${index + 1}: expected open,high,low,close"))
            }
            val numbers = values.mapNotNull { it.toDoubleOrNull() }
            if (numbers.size != 4 || numbers.any { !it.isFinite() || it <= 0.0 }) {
                return Result.failure(IllegalArgumentException("Row ${index + 1}: values must be positive numbers"))
            }
            val (open, high, low, close) = numbers
            if (high < maxOf(open, close) || low > minOf(open, close)) {
                return Result.failure(IllegalArgumentException("Row ${index + 1}: high/low are inconsistent"))
            }
            candles += Candle(index.toLong(), open, high, low, close)
        }
        return Result.success(candles)
    }

    fun candleForTick(current: Candle?, price: Double, timestampSeconds: Long, timeframeSeconds: Int): Pair<Candle?, Candle> {
        require(price > 0.0 && timeframeSeconds > 0)
        val bucket = timestampSeconds / timeframeSeconds
        if (current == null) return null to Candle(bucket, price, price, price, price)
        if (bucket == current.startBucket) return null to current.copy(
            high = max(current.high, price), low = minOf(current.low, price), close = price
        )
        return current to Candle(bucket, price, price, price, price)
    }

    fun computeRsi(candles: List<Candle>, period: Int): Double? {
        if (period <= 0 || candles.size < period + 1) return null
        val closes = candles.takeLast(period + 1).map { it.close }
        var gain = 0.0
        var loss = 0.0
        for (i in 1 until closes.size) {
            val diff = closes[i] - closes[i - 1]
            if (diff > 0) gain += diff else loss -= diff
        }
        val avgLoss = loss / period
        if (avgLoss == 0.0) return 100.0
        val rs = (gain / period) / avgLoss
        return 100.0 - 100.0 / (1.0 + rs)
    }

    fun findSupportResistance(candles: List<Candle>, lookback: Int): Pair<List<Double>, List<Double>> {
        val arr = candles.takeLast(lookback.coerceAtLeast(0))
        val supports = mutableListOf<Double>()
        val resistances = mutableListOf<Double>()
        for (i in 1 until arr.lastIndex) {
            val prev = arr[i - 1]; val c = arr[i]; val next = arr[i + 1]
            if (c.high >= prev.high && c.high >= next.high) resistances += c.high
            if (c.low <= prev.low && c.low <= next.low) supports += c.low
        }
        return supports to resistances
    }

    private fun factorTypes(reasons: List<String>): Set<String> = buildSet {
        val lower = reasons.map { it.lowercase() }
        if (lower.any { "support" in it || "resistance" in it }) add("Levels")
        if (lower.any { "pin-bar" in it || "engulfing" in it }) add("Price Action")
        if (lower.any { "rsi " in it || "rsi(" in it }) add("RSI")
        if (lower.any { "trend" in it }) add("Trend")
        if (lower.any { "volatility" in it }) add("Volatility")
    }

    fun detectSignal(assetCode: String, candles: List<Candle>, cfg: StrategyConfig): TradeSignal? {
        val minRequired = requiredCandles(cfg)
        val expirationCandles = (cfg.expirationSeconds / 60).coerceIn(1, 10)
        val requiredTrendCandles = max(11, 10 + expirationCandles)
        if (candles.size < minRequired || candles.size < 2) return null
        val last = candles.last(); val prev = candles[candles.lastIndex - 1]
        val bull = mutableListOf<String>(); val bear = mutableListOf<String>()
        if (cfg.useLevels) {
            val (supports, resistances) = findSupportResistance(candles, cfg.levelLookback)
            val tol = max(abs(last.close) * 0.0005, 0.0003)
            if (supports.any { abs(last.low - it) <= tol }) bull += "touch of strong support (levels)"
            if (resistances.any { abs(last.high - it) <= tol }) bear += "touch of strong resistance (levels)"
        }
        if (cfg.usePriceAction) {
            val range = last.range
            if (range > 0) {
                val body = abs(last.close - last.open)
                val lower = minOf(last.open, last.close) - last.low
                val upper = last.high - max(last.open, last.close)
                if (lower / range >= .6 && body / range <= .3 && last.close > last.open) bull += "bullish pin-bar (price action)"
                if (upper / range >= .6 && body / range <= .3 && last.close < last.open) bear += "bearish pin-bar (price action)"
            }
            if (last.close > last.open && prev.close < prev.open && last.open <= prev.close && last.close >= prev.open)
                bull += "bullish engulfing (price action)"
            if (last.close < last.open && prev.close > prev.open && last.open >= prev.close && last.close <= prev.open)
                bear += "bearish engulfing (price action)"
        }
        if (cfg.useRsi) computeRsi(candles, cfg.rsiPeriod)?.let {
            if (it < 35) bull += "RSI oversold (${"%.1f".format(java.util.Locale.US, it)})"
            if (it > 65) bear += "RSI overbought (${"%.1f".format(java.util.Locale.US, it)})"
        }
        if (cfg.useTrend && candles.size >= requiredTrendCandles) {
            val start = candles[candles.lastIndex - (requiredTrendCandles - 1)].close
            if (start > 0 && last.close > start * 1.0005) bull += "short-term bullish trend (trend)"
            else if (start > 0 && last.close < start * .9995) bear += "short-term bearish trend (trend)"
        }
        if (cfg.useVolatility && candles.size >= requiredTrendCandles) {
            val previous = candles.subList(candles.size - requiredTrendCandles, candles.lastIndex)
            val avgRange = previous.map { it.range }.average()
            if (avgRange > 0 && last.range >= avgRange * 1.5) {
                if (last.close > last.open) bull += "volatility spike on bullish candle (volatility)"
                else if (last.close < last.open) bear += "volatility spike on bearish candle (volatility)"
            }
        }
        if (bull.isNotEmpty() && bear.isEmpty() && factorTypes(bull).size >= cfg.minFactors)
            return TradeSignal(assetCode, Direction.CALL, last, bull, confidencePercent(factorTypes(bull), bull))
        if (bear.isNotEmpty() && bull.isEmpty() && factorTypes(bear).size >= cfg.minFactors)
            return TradeSignal(assetCode, Direction.PUT, last, bear, confidencePercent(factorTypes(bear), bear))
        return null
    }

    private fun confidencePercent(factors: Set<String>, reasons: List<String>): Int =
        (55 + factors.size * 12 + reasons.size * 4).coerceIn(55, 95)
}
