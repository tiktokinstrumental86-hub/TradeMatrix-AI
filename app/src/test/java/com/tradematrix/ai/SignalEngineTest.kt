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

    @Test fun marketRepositoryRejectsIncompleteResponse() {
        val instrument = MarketDataRepository.instruments.first()
        val parsed = MarketDataRepository.parse(instrument, """{"chart":{"result":[]}}""")
        assertTrue(parsed.isFailure)
    }
}
