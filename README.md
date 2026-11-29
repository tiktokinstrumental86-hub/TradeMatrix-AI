# Trade Matrix AI

Android project scaffold and initial Kotlin port of the analysis rules from the public `artyomkap/PocketOptionBot` source. The upstream repository is not modified.

## Pocket Option integration status

The app does not claim or emulate a broker connection. No public official Pocket Option trading API or official Android SDK is integrated. The app only opens the official Pocket Option website and performs local analysis of user-supplied, closed OHLC candles. It does not receive live quotes, execute trades, authenticate accounts or access a broker session.

Use of `https://pocketoption.com/` is limited to opening the official website from the device browser.

## Manual workflow

1. Press **ПОДКЛЮЧИТЬ POCKET OPTION** to open the official website in the device browser.
2. Log in there manually. The Android app does not request or store account passwords.
3. Enter a supported real OHLC data source manually until an official or documented Pocket Option market-data integration is available.
4. Enter the asset code and expiration time.
5. Press **ПОЛУЧИТЬ СИГНАЛ** to analyze closed candles.

The app has no BUY/SELL controls, order API or background trade execution.

## Current implementation status

- Native Android application shell, branded **Trade Matrix AI**.
- Local persistence of the five original analysis-factor switches.
- Kotlin analysis core for candle aggregation, support/resistance, pin-bars, engulfing, RSI, trend, volatility and CALL/PUT conflict/minimum-factor gating.
- Unit tests for candle aggregation, RSI, OHLC validation, confidence and conflict handling.

## Not yet implemented or verified

This is not a full PocketOption client. The original source relies on the third-party `pocket-option==0.1.5` Python client, Socket.IO authentication/session handling, a runtime OTC enum and SQLite-backed settings/history. Those pieces have not been ported or integrated here. Consequently the app currently has **no verified broker connection, no real-time Pocket Option quotes, no OTC catalog feed and no background worker**. It intentionally does not claim successful authentication or fabricate quotes.

The strategy defaults and thresholds are modeled from the upstream source, but numerical behavior should be validated against the original implementation with a test corpus before claiming exact equivalence. In particular, the upstream README describes Wilder-smoothed RSI while the checked-in Python code computes a simple average over the configured period; this initial Kotlin implementation follows the actual Python implementation.

## Build

Open this directory in Android Studio (AGP 8.7.3, Kotlin 2.0.21, JDK 17; Android SDK 35), sync Gradle and run `:app:testDebugUnitTest` and `:app:assembleDebug`.

Command-line builds use the included Gradle Wrapper:

```bash
JAVA_HOME=/path/to/jdk-17 ./gradlew test
JAVA_HOME=/path/to/jdk-17 ./gradlew :app:assembleDebug
```

## Verified build

- Unit tests: passed.
- Android lint: passed.
- Debug APK: built and APK Signature v2 verified.
- Release variant: built successfully as an unsigned APK.
- Release signing: not performed because no release keystore or signing credentials are present in the repository or environment.
- Device launch test: no Android device or emulator is attached in this build environment.

## Upstream

- https://github.com/artyomkap/PocketOptionBot
- Signal logic: `services/new_signal.py`
- Control panel settings: `bot/control_panel_bot.py`

This software provides analysis only and is not financial advice. Binary options involve substantial risk.
