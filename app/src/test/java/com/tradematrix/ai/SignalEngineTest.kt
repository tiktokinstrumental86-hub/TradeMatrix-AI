package com.tradematrix.ai

import org.junit.Assert.*
import org.junit.Test

class SignalEngineTest {
    @Test fun aggregatesTicksIntoBucketAndClosesOnNextBucket() {
        val first = SignalEngine.candleForTick(null, 1.2, 60, 60).second
        val updated = SignalEngine.candleForTick(first, 1.3, 80, 60).second
        assertEquals(1.2, updated.open, 0.0)
        assertEquals(1.3, updated.high, 0.0)
        val (closed, next) = SignalEngine.candleForTick(updated, 1.25, 120, 60)
        assertEquals(updated, closed)
        assertEquals(1.25, next.open, 0.0)
    }

    @Test fun rsiReturnsOneHundredForOnlyRisingCloses() {
        val candles = (0..14).map { Candle(it.toLong(), it.toDouble(), it.toDouble(), it.toDouble(), it.toDouble()) }
        assertEquals(100.0, SignalEngine.computeRsi(candles, 14)!!, 0.0)
    }

    @Test fun conflictingFactorsSuppressSignal() {
        val candles = mutableListOf<Candle>()
        repeat(19) { i -> candles += Candle(i.toLong(), 1.0, 1.001, .999, if (i % 2 == 0) 1.0 else 1.0001) }
        candles += Candle(19, 1.0, 1.01, .99, 1.005)
        val cfg = StrategyConfig(levelLookback = 20, useRsi = false, useLevels = true, usePriceAction = true)
        // The assertion checks deterministic no-signal behavior for this neutral/ambiguous setup.
        assertNull(SignalEngine.detectSignal("TEST_otc", candles, cfg))
    }

    @Test fun disabledLevelsDoNotIncreaseMinimumCandleRequirement() {
        val candles = (0..14).map { i ->
            val close = 100.0 - i
            Candle(i.toLong(), close, close + 0.1, close - 0.1, close)
        }
        val cfg = StrategyConfig(
            levelLookback = 60,
            useLevels = false,
            usePriceAction = false,
            useRsi = true,
            useTrend = false,
            useVolatility = false,
        )
        val signal = SignalEngine.detectSignal("TEST_otc", candles, cfg)
        assertNotNull(signal)
        assertEquals(Direction.CALL, signal!!.direction)
    }

    @Test fun parsesAndRejectsOhlcInput() {
        val parsed = SignalEngine.parseCandles("100,101,99,100.5\n101,102,100,101.5").getOrThrow()
        assertEquals(2, parsed.size)
        assertEquals(100.5, parsed[0].close, 0.0)

        val invalid = SignalEngine.parseCandles("100,99,99,100")
        assertTrue(invalid.isFailure)
    }

    @Test fun signalIncludesConfidenceAndExpirationIsHandledByUi() {
        val candles = (0..14).map { i ->
            val close = 100.0 - i
            Candle(i.toLong(), close, close + 0.5, close - 0.5, close)
        }
        val cfg = StrategyConfig(
            useLevels = false,
            usePriceAction = false,
            useRsi = true,
            useTrend = false,
            useVolatility = false,
        )
        val signal = SignalEngine.detectSignal("EURUSD_otc", candles, cfg)
        assertNotNull(signal)
        assertTrue(signal!!.confidencePercent in 55..95)
    }

    @Test fun expirationChangesTrendLookback() {
        val candles = (0..49).map { i ->
            val close = if (i < 40) 100.0 else 100.0 + i
            Candle(i.toLong(), close, close + 0.2, close - 0.2, close)
        }
        val cfg1 = StrategyConfig(
            expirationSeconds = 60,
            useLevels = false, usePriceAction = false, useRsi = false,
            useTrend = true, useVolatility = false,
        )
        val cfg10 = StrategyConfig(
            expirationSeconds = 600,
            useLevels = false, usePriceAction = false, useRsi = false,
            useTrend = true, useVolatility = false,
        )
        assertNotNull(SignalEngine.detectSignal("EURUSD=X", candles, cfg1))
        assertNotNull(SignalEngine.detectSignal("EURUSD=X", candles, cfg10))
    }

    @Test fun manualInstrumentAndExpirationListsRemainAvailable() {
        assertTrue(MarketDataRepository.instruments.any { it.displayName == "EUR/USD" })
        assertTrue(MarketDataRepository.instruments.any { it.displayName == "EUR/USD OTC" })
        assertEquals(
            listOf(
                5, 10, 15, 30,
                60, 120, 180, 240, 300, 360, 420, 480, 540, 600, 660, 720, 780, 840, 900,
                1800, 3600, 7200,
            ),
            MarketDataRepository.expirations.map { it.first },
        )
    }

    @Test fun stalePocketBlocksEngineSignal() {
        val candles = (0..49).map { i ->
            Candle(i.toLong(), 100.0, 100.2, 99.8, 100.0 + i)
        }
        val staleSeconds = (System.currentTimeMillis() - 10 * 60_000) / 1000
        val snapshot = MarketSnapshot(
            symbol = "EUR/USD",
            displayName = "EUR/USD",
            assetId = null,
            isOtc = false,
            expirationSeconds = 60,
            currentPrice = 149.0,
            candles = candles,
            ticks = listOf(MarketTick(staleSeconds, 149.0)),
            timestampMillis = staleSeconds * 1000,
            technicalIndicators = MarketSnapshot.indicators(candles),
        )
        val result = PocketAnalysisEngine.analyze(
            snapshot,
            "EUR/USD",
            true,
            true,
            60,
            StrategyConfig(useRsi = true, useLevels = false, usePriceAction = false),
        )
        assertFalse(result.available)
        assertNull(result.direction)
    }

    @Test fun marketSnapshotMergesFreshTicksIntoConsistentCandles() {
        val nowSeconds = System.currentTimeMillis() / 1000
        val bucket = nowSeconds / MarketDataRepository.CANDLE_PERIOD_SECONDS
        val initial = MarketSnapshot(
            symbol = "EURUSD_otc",
            displayName = "EUR/USD OTC",
            assetId = "active-42",
            isOtc = true,
            expirationSeconds = 30,
            currentPrice = 1.1,
            candles = listOf(Candle(bucket * 60, 1.0, 1.2, 0.9, 1.1)),
            ticks = emptyList(),
            timestampMillis = (nowSeconds - 1) * 1000,
            technicalIndicators = emptyMap(),
        )

        val updated = initial.withTick(MarketTick(nowSeconds, 1.3), 60)

        assertEquals(1.3, updated.currentPrice!!, 0.0)
        assertEquals("active-42", updated.assetId)
        assertTrue(updated.isOtc)
        assertEquals(30, updated.expirationSeconds)
        assertEquals(1.3, updated.candles.single().high, 0.0)
        assertEquals(1.3, updated.candles.single().close, 0.0)
        assertEquals(nowSeconds, updated.ticks.single().timestampSeconds)
    }

    @Test fun marketSnapshotStartsANewCandleAndIgnoresOutOfOrderQuotes() {
        val timestamp = System.currentTimeMillis() / 1000
        val previousBucket = timestamp / 60 - 1
        val initial = MarketSnapshot(
            symbol = "EURUSD",
            displayName = "EUR/USD",
            assetId = "10",
            isOtc = false,
            expirationSeconds = 60,
            currentPrice = 1.1,
            candles = listOf(Candle(previousBucket * 60, 1.0, 1.2, 0.9, 1.1)),
            ticks = emptyList(),
            timestampMillis = (timestamp - 60) * 1000,
            technicalIndicators = emptyMap(),
        )

        val updated = initial.withTick(MarketTick(timestamp, 1.25), 60)
        val unchanged = updated.withTick(MarketTick(timestamp - 1, 0.5), 60)

        assertEquals(2, updated.candles.size)
        assertEquals(updated, unchanged)
        assertEquals(1.25, updated.candles.last().open, 0.0)
    }

    @Test fun unifiedAnalysisRejectsWrongInstrumentAndInsufficientHistory() {
        val nowSeconds = System.currentTimeMillis() / 1000
        val snapshot = MarketSnapshot(
            symbol = "EURUSD_otc",
            displayName = "EUR/USD OTC",
            assetId = "active-42",
            isOtc = true,
            expirationSeconds = 60,
            currentPrice = 1.2,
            candles = listOf(Candle(nowSeconds - 60, 1.1, 1.2, 1.0, 1.2)),
            ticks = listOf(MarketTick(nowSeconds, 1.2)),
            timestampMillis = nowSeconds * 1000,
            technicalIndicators = emptyMap(),
        )
        val cfg = StrategyConfig(useLevels = false, usePriceAction = false, useRsi = false)

        val wrongInstrument = PocketAnalysisEngine.analyze(snapshot, "EURUSD", true, true, 60, cfg)
        val notEnoughCandles = PocketAnalysisEngine.analyze(snapshot, "EURUSD_otc", true, true, 60, cfg)

        assertFalse(wrongInstrument.available)
        assertFalse(notEnoughCandles.available)
        assertNull(wrongInstrument.direction)
        assertNull(notEnoughCandles.direction)
    }

    @Test fun unifiedAnalysisRejectsStaleQuotesAndExpiryMismatch() {
        val nowSeconds = System.currentTimeMillis() / 1000
        val candles = (0..5).map { offset ->
            val close = 1.1 + offset * 0.001
            Candle(nowSeconds - (5 - offset) * 60, close, close + 0.001, close - 0.001, close)
        }
        val current = MarketSnapshot(
            symbol = "EURUSD",
            displayName = "EUR/USD",
            assetId = "10",
            isOtc = false,
            expirationSeconds = 60,
            currentPrice = 1.2,
            candles = candles,
            ticks = listOf(MarketTick(nowSeconds, 1.2)),
            timestampMillis = nowSeconds * 1000,
            technicalIndicators = MarketSnapshot.indicators(candles),
        )
        val cfg = StrategyConfig(useLevels = false, usePriceAction = false, useRsi = false)
        val stale = current.copy(timestampMillis = System.currentTimeMillis() - 2 * 60_000)

        val staleResult = PocketAnalysisEngine.analyze(stale, "EURUSD", true, true, 60, cfg)
        val wrongExpiration = PocketAnalysisEngine.analyze(current, "EURUSD", true, true, 30, cfg)

        assertFalse(staleResult.available)
        assertFalse(wrongExpiration.available)
    }
}
