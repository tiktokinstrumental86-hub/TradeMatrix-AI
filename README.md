# Trade Matrix AI

Android application TradeMatrix-AI v1.4.0. It includes independent Yahoo Finance and Pocket Option analysis engines, a strict Pocket Option verification workflow, source comparison and automatic Yahoo polling.

## Pocket Option integration status

The app does not claim or emulate an authenticated broker session. No public official Pocket Option trading API or official Android SDK is integrated. The app opens the official website for manual account login, but the Android app does not receive browser cookies or credentials.

The **Я ВОШЁЛ В СВОЙ АККАУНТ — ПРОВЕРИТЬ ПОДКЛЮЧЕНИЕ** action checks for an app-managed authorized session obtained through a supported official mechanism. It does not infer authorization from the fact that a browser was opened, and it does not accept or store a password. Without a verified server response containing the account ID, the app reports authentication as failed and does not start an authenticated Pocket Option WebSocket.

The alternative market-data source is the public Yahoo Chart JSON endpoint. It supplies real 1-minute OHLC history for the listed major FX pairs. It is not a Pocket Option broker feed and OTC pairs are not claimed or listed.

Use of `https://pocketoption.com/` is limited to opening the official website from the device browser.

## Market-data workflow

- The "ПОДКЛЮЧИТЬ POCKET OPTION" button opens the official website.
- The "Я ВОШЁЛ В СВОЙ АККАУНТ — ПРОВЕРИТЬ ПОДКЛЮЧЕНИЕ" button starts the server/account verification and never claims success from local state.
- The app automatically downloads and validates OHLC history; OHLC manual entry is not in the main UI.
- Available pairs: EUR/USD, GBP/USD, USD/JPY, AUD/USD, USD/CAD, NZD/USD.
- Available expirations: 1, 2, 3, 5 and 10 minutes. A 30-second option is omitted because the verified source supplies 1-minute candles rather than verified 30-second candles.
- A signal is rejected if no usable connection exists or the latest candle is older than five minutes.
- Signal history is stored locally.

## Pocket Option WebSocket status

The app contains a separate OkHttp WebSocket implementation for a third-party, reverse-engineered Pocket Option Socket.IO-style endpoint. It does not use an official Pocket Option SDK or official public API.

Practical validation on 2026-11-29 failed because `api.pocketoption.com` did not resolve in the build environment (`Name or service not known`). Therefore no live Pocket Option tick updates were received and the app never shows a false `ПОДКЛЮЧЕНО` state.

The client performs real DNS/TLS/TCP and WebSocket connection attempts, Engine.IO heartbeat handling, Socket.IO `subfor` subscription attempts and JSON tick parsing. External browser authentication does not transfer cookies or an authenticated SSID to Android, and no password or cookie is requested or persisted.

Yahoo Finance remains an explicit fallback source. It is never represented as Pocket Option data.

## Manual workflow

1. Press **ПОДКЛЮЧИТЬ POCKET OPTION** to open the official website in the device browser.
2. Log in there manually. The Android app does not request or store account passwords.
3. Return to the app and press **Я ВОШЁЛ В СВОЙ АККАУНТ — ПРОВЕРИТЬ ПОДКЛЮЧЕНИЕ**.
4. The app requires a verified server response, account ID and subsequent real ticks before showing Pocket Option as the source.
5. Choose the expiration and press **ПОЛУЧИТЬ СИГНАЛ** to analyze real source candles.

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

- Version: 1.4.0.
- Unit tests: passed.
- Android lint: passed.
- Debug APK: built and signature verification is reported below.
- Release variant: built successfully. It is unsigned unless a release keystore is supplied.
- Release signing: not performed because no release keystore or signing credentials are present in the repository/environment.
- Device launch test: no Android device or emulator is attached in this build environment.

## Live Yahoo Finance check (2026-11-29)

- Endpoint: `https://query2.finance.yahoo.com/v8/finance/chart/EURUSD=X?interval=1m&range=1d`
- HTTP: 200
- OHLC candles: live 1-minute history received; the response contains usable OHLC rows and a server `regularMarketTime`.
- App polling: every 60 seconds, explicitly labeled as periodic polling rather than a WebSocket stream.
- Freshness: the app compares server timestamp/last candle age against a five-minute threshold and rejects stale signals.

The live check on this date encountered stale Sunday/market-closed Yahoo data (the latest usable OHLC timestamp was older than five minutes). This correctly blocks signal generation instead of presenting delayed quotes as real-time.

## Live Pocket Option check (2026-11-29)

- External browser: official Pocket Option website can be opened; no password or cookie is requested by the app.
- DNS/TLS/handshake: `api.pocketoption.com` did not resolve in the build environment, and the official website request timed out in this environment.
- Account ID: not obtained because no confirmed Pocket Option server response/session was available.
- WebSocket: not authenticated, not claimed as connected, and no Pocket Option quotes are shown.

## Upstream

- https://github.com/artyomkap/PocketOptionBot
- Signal logic: `services/new_signal.py`
- Control panel settings: `bot/control_panel_bot.py`

This software provides analysis only and is not financial advice. Binary options involve substantial risk.
