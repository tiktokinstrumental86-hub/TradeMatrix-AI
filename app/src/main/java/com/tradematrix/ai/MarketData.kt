package com.tradematrix.ai

data class MarketSnapshot(
    val symbol: String,
    val displayName: String,
    val currentPrice: Double,
    val candles: List<Candle>,
    val timestampMillis: Long,
)

data class SignalHistoryItem(
    val atMillis: Long,
    val symbol: String,
    val expirationLabel: String,
    val result: String,
    val confidencePercent: Int?,
)
