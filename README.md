# Trade Matrix AI

Android project scaffold and initial Kotlin port of the analysis rules from the public `artyomkap/PocketOptionBot` source. The upstream repository is not modified.

## Pocket Option integration status

The app does not claim or emulate a broker connection. No public official Pocket Option trading API or official Android SDK is integrated. The app only opens the official Pocket Option website and performs local analysis of user-supplied, closed OHLC candles. It does not receive live quotes, execute trades, authenticate accounts or access a broker session.

Use of `https://pocketoption.com/` is limited to opening the official website from the device browser.

## Current implementation status

- Native Android application shell, branded **Trade Matrix AI**.
- Local persistence of the five original analysis-factor switches.
- Kotlin analysis core for candle aggregation, support/resistance, pin-bars, engulfing, RSI, trend, volatility and CALL/PUT conflict/minimum-factor gating.
- Unit tests for candle aggregation, RSI and conflict handling.

## Not yet implemented or verified

This is not yet a full PocketOption client or a release-ready trading application. The original source relies on the third-party `pocket-option==0.1.5` Python client, Socket.IO authentication/session handling, a runtime OTC enum and SQLite-backed settings/history. Those pieces have not been ported or integrated here. Consequently this app currently has **no broker connection, no real-time quotes, no OTC catalog feed, no generated live signals, no background worker, and no APK/Release link**. It intentionally does not claim successful authentication and does not fabricate quotes. Numeric settings and the complete original control panel are also not yet exposed in the Android UI.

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
