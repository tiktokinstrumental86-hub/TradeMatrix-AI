package com.tradematrix.ai

data class MarketSnapshot(
    val symbol: String,
    val displayName: String,
    val assetId: String?,
    val isOtc: Boolean,
    val expirationSeconds: Int,
    val currentPrice: Double?,
    val candles: List<Candle>,
    val ticks: List<MarketTick>,
    val timestampMillis: Long,
    val technicalIndicators: Map<String, Double>,
) {
    fun withTick(tick: MarketTick, candleSeconds: Int): MarketSnapshot {
        require(candleSeconds > 0)
        if (tick.timestampSeconds <= 0 || !tick.price.isFinite() || tick.price <= 0.0) return this
        if (tick.timestampSeconds * 1000 < timestampMillis) return this
        if (tick.timestampSeconds * 1000 == timestampMillis && tick.price == currentPrice) return this

        val bucket = tick.timestampSeconds / candleSeconds
        val updatedCandles = candles.toMutableList()
        val last = updatedCandles.lastOrNull()
        when {
            last == null -> updatedCandles += Candle(bucket * candleSeconds, tick.price, tick.price, tick.price, tick.price)
            bucket == last.startBucket / candleSeconds -> updatedCandles[updatedCandles.lastIndex] = last.copy(
                high = maxOf(last.high, tick.price),
                low = minOf(last.low, tick.price),
                close = tick.price,
            )
            bucket > last.startBucket / candleSeconds -> updatedCandles += Candle(
                bucket * candleSeconds,
                tick.price,
                tick.price,
                tick.price,
                tick.price,
            )
        }

        val updatedTicks = (ticks.filterNot { it.timestampSeconds == tick.timestampSeconds } + tick).takeLast(500)
        return copy(
            currentPrice = tick.price,
            candles = updatedCandles.takeLast(120),
            ticks = updatedTicks,
            timestampMillis = tick.timestampSeconds * 1000,
            technicalIndicators = indicators(updatedCandles),
        )
    }

    companion object {
        fun indicators(candles: List<Candle>): Map<String, Double> = buildMap {
            SignalEngine.computeRsi(candles, 14)?.let { put("RSI_14", it) }
        }
    }
}

data class MarketTick(val timestampSeconds: Long, val price: Double)

data class SignalHistoryItem(
    val atMillis: Long,
    val symbol: String,
    val expirationLabel: String,
    val result: String,
    val confidencePercent: Int?,
    val direction: String = "",
    val price: Double = Double.NaN,
    val type: String = "CALCULATED",
    val outcome: String = "PENDING",
    val isOtc: Boolean = false,
    val factors: List<String> = emptyList(),
)
