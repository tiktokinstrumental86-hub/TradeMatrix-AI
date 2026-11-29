package com.tradematrix.ai

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object MarketDataRepository {
    data class Instrument(val displayName: String, val yahooSymbol: String) {
        val symbol: String
            get() = yahooSymbol.removeSuffix("=X")

        val isOtc: Boolean
            get() = false
    }

    val instruments = listOf(
        Instrument("EUR/USD", "EURUSD=X"),
        Instrument("GBP/USD", "GBPUSD=X"),
        Instrument("USD/JPY", "USDJPY=X"),
        Instrument("AUD/USD", "AUDUSD=X"),
        Instrument("USD/CAD", "USDCAD=X"),
        Instrument("NZD/USD", "NZDUSD=X"),
    )

    val expirations = listOf(
        60 to "1 минута",
        120 to "2 минуты",
        180 to "3 минуты",
        300 to "5 минут",
        600 to "10 минут",
    )

    fun fetch(instrument: Instrument): Result<MarketSnapshot> = try {
        var lastError: Exception? = null
        repeat(3) { attempt ->
            try {
                val separator = if (attempt == 0) "&" else "&"
                val url = URL("https://query2.finance.yahoo.com/v8/finance/chart/${instrument.yahooSymbol}?interval=1m&range=1d${separator}period2=${System.currentTimeMillis() / 1000}")
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    setRequestProperty("User-Agent", "TradeMatrix-AI/1.4.0")
                    setRequestProperty("Cache-Control", "no-cache")
                }
                if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    val parsed = parse(instrument, body)
                    if (parsed.isSuccess) return parsed
                    lastError = parsed.exceptionOrNull() as? Exception
                        ?: IllegalStateException(parsed.exceptionOrNull()?.message ?: "Invalid Yahoo response")
                } else {
                    lastError = IllegalStateException("Yahoo returned HTTP ${connection.responseCode}")
                }
                connection.disconnect()
            } catch (e: Exception) {
                lastError = e
            }
            if (attempt < 2) Thread.sleep(750L * (attempt + 1))
        }
        Result.failure(IllegalStateException("Yahoo Finance unavailable after 3 attempts: ${lastError?.message ?: "unknown network error"}"))
    } catch (e: Exception) {
        Result.failure(IllegalStateException("Market source unavailable: ${e.message}", e))
    }

    fun parse(instrument: Instrument, body: String): Result<MarketSnapshot> {
        try {
            val root = JSONObject(body)
            val resultArray = root.optJSONObject("chart")?.optJSONArray("result")
            val result = resultArray?.optJSONObject(0)
            if (result == null) return Result.failure(IllegalStateException("Market source returned no data"))
            val timestamps = result.optJSONArray("timestamp")
            if (timestamps == null) return Result.failure(IllegalStateException("Market source returned no timestamps"))
            val quote = result.optJSONObject("indicators")?.optJSONArray("quote")?.optJSONObject(0)
            if (quote == null) return Result.failure(IllegalStateException("Market source returned no OHLC data"))
            val opens = quote.optJSONArray("open")
            val highs = quote.optJSONArray("high")
            val lows = quote.optJSONArray("low")
            val closes = quote.optJSONArray("close")
            if (opens == null || highs == null || lows == null || closes == null) {
                return Result.failure(IllegalStateException("OHLC arrays are incomplete"))
            }
            val candles = mutableListOf<Candle>()
            for (i in 0 until timestamps.length()) {
                if (opens.isNull(i) || highs.isNull(i) || lows.isNull(i) || closes.isNull(i)) continue
                val open = opens.getDouble(i)
                val high = highs.getDouble(i)
                val low = lows.getDouble(i)
                val close = closes.getDouble(i)
                if (open <= 0 || high <= 0 || low <= 0 || close <= 0) continue
                candles += Candle(timestamps.getLong(i), open, high, low, close)
            }
            if (candles.size < 20) {
                return Result.failure(IllegalStateException("Only ${candles.size} usable candles; at least 20 required"))
            }
            val meta = result.optJSONObject("meta")
            val current = meta?.optDouble("regularMarketPrice", Double.NaN)?.takeIf { it.isFinite() && it > 0 }
                ?: candles.last().close
            val lastCandleTimestampMillis = candles.last().startBucket * 1000
            val timestampMillis = lastCandleTimestampMillis
            return Result.success(MarketSnapshot(
                instrument.displayName,
                instrument.displayName,
                current,
                candles.takeLast(120),
                timestampMillis,
            ))
        } catch (e: Exception) {
            return Result.failure(IllegalStateException("Invalid market data: ${e.message}", e))
        }
    }
}
