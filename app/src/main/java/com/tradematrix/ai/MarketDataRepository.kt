package com.tradematrix.ai

object MarketDataRepository {
    const val CANDLE_PERIOD_SECONDS = 60
    const val MAX_QUOTE_AGE_MILLIS = 90_000L

    data class Instrument(val displayName: String, val symbol: String, val isOtc: Boolean = false)

    val instruments = listOf(
        Instrument("EUR/USD", "EURUSD"),
        Instrument("GBP/USD", "GBPUSD"),
        Instrument("USD/JPY", "USDJPY"),
        Instrument("AUD/USD", "AUDUSD"),
        Instrument("USD/CAD", "USDCAD"),
        Instrument("USD/CHF", "USDCHF"),
        Instrument("NZD/USD", "NZDUSD"),
        Instrument("EUR/JPY", "EURJPY"),
        Instrument("GBP/JPY", "GBPJPY"),
        Instrument("EUR/GBP", "EURGBP"),
        Instrument("EUR/AUD", "EURAUD"),
        Instrument("EUR/CAD", "EURCAD"),
        Instrument("EUR/CHF", "EURCHF"),
        Instrument("EUR/NZD", "EURNZD"),
        Instrument("GBP/AUD", "GBPAUD"),
        Instrument("GBP/CAD", "GBPCAD"),
        Instrument("GBP/CHF", "GBPCHF"),
        Instrument("AUD/JPY", "AUDJPY"),
        Instrument("AUD/CAD", "AUDCAD"),
        Instrument("AUD/CHF", "AUDCHF"),
        Instrument("AUD/NZD", "AUDNZD"),
        Instrument("CAD/JPY", "CADJPY"),
        Instrument("CHF/JPY", "CHFJPY"),
        Instrument("EUR/USD OTC", "EURUSD_otc", true),
        Instrument("GBP/USD OTC", "GBPUSD_otc", true),
        Instrument("USD/JPY OTC", "USDJPY_otc", true),
        Instrument("AUD/USD OTC", "AUDUSD_otc", true),
        Instrument("USD/CAD OTC", "USDCAD_otc", true),
        Instrument("USD/CHF OTC", "USDCHF_otc", true),
        Instrument("NZD/USD OTC", "NZDUSD_otc", true),
        Instrument("EUR/JPY OTC", "EURJPY_otc", true),
        Instrument("GBP/JPY OTC", "GBPJPY_otc", true),
        Instrument("EUR/GBP OTC", "EURGBP_otc", true),
    )

    val expirations = listOf(
        5 to "5 секунд",
        10 to "10 секунд",
        15 to "15 секунд",
        30 to "30 секунд",
        60 to "1 минута",
        120 to "2 минуты",
        180 to "3 минуты",
        240 to "4 минуты",
        300 to "5 минут",
        360 to "6 минут",
        420 to "7 минут",
        480 to "8 минут",
        540 to "9 минут",
        600 to "10 минут",
        660 to "11 минут",
        720 to "12 минут",
        780 to "13 минут",
        840 to "14 минут",
        900 to "15 минут",
        1800 to "30 минут",
        3600 to "1 час",
        7200 to "2 часа",
    )
}
