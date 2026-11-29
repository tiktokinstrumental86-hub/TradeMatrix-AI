# Trade Matrix AI

Android project scaffold and initial Kotlin port of the analysis rules from the public `artyomkap/PocketOptionBot` source. The upstream repository is not modified.

## Current implementation status

- Native Android application shell, branded **Trade Matrix AI**.
- Local persistence of the five original analysis-factor switches.
- Kotlin analysis core for candle aggregation, support/resistance, pin-bars, engulfing, RSI, trend, volatility and CALL/PUT conflict/minimum-factor gating.
- Unit tests for candle aggregation, RSI and conflict handling.

## Not yet implemented or verified

This is not yet a full PocketOption client or a release-ready trading application. The original source relies on the third-party `pocket-option==0.1.5` Python client, Socket.IO authentication/session handling, a runtime OTC enum and SQLite-backed settings/history. Those pieces have not been ported or integrated here. Consequently this app currently has **no broker connection, no real-time quotes, no OTC catalog feed, no generated live signals, no background worker, and no APK/Release link**. It intentionally does not claim successful authentication and does not fabricate quotes. Numeric settings and the complete original control panel are also not yet exposed in the Android UI.

The strategy defaults and thresholds are modeled from the upstream source, but numerical behavior should be validated against the original implementation with a test corpus before claiming exact equivalence. In particular, the upstream README describes Wilder-smoothed RSI while the checked-in Python code computes a simple average over the configured period; this initial Kotlin implementation follows the actual Python implementation.

## Build

Open this directory in Android Studio (AGP 8.7.3, Kotlin 2.0.21, JDK 17; Android SDK 35), sync Gradle and run `:app:testDebugUnitTest` and `:app:assembleDebug`. No APK has been built or device-tested in this task environment.

## Upstream

- https://github.com/artyomkap/PocketOptionBot
- Signal logic: `services/new_signal.py`
- Control panel settings: `bot/control_panel_bot.py`

This software provides analysis only and is not financial advice. Binary options involve substantial risk.
