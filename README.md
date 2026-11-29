# Trade Matrix AI

Android application TradeMatrix-AI v1.5.0. It keeps the existing analytical engine and UI while embedding the upstream PocketOptionApi Python client through Chaquopy.

## Pocket Option integration status

The app uses the user's full PocketOptionApi Socket.IO auth payload (SSID). The payload is passed only to the embedded Chaquopy Python process and is not persisted or sent to third-party servers. The app does not request a password or cookies and does not imitate authorization. It requires a real `successauth`/`connected` response from PocketOptionApi before displaying market data.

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

The old Kotlin/OkHttp reverse-engineered WebSocket client has been removed. Pocket Option now runs the vendored upstream `PocketOptionApi` 2.0 Python client inside the Android APK using Chaquopy. The bridge uses only connection, auth, asset, subscription, tick and candle APIs.

PocketOptionApi provides `successauth` confirmation, live assets, real-time ticks, historical candles and automatic reconnect/backoff behavior. The app never calls `buy`, `openOrder`, `check_win`, or any order/deal API.

Yahoo Finance remains an explicit fallback source. It is never represented as Pocket Option data.

## Manual workflow

1. Obtain your own valid PocketOption Socket.IO auth payload (`42["auth",{"session":"...","isDemo":...}]`) through your browser/session workflow.
2. Paste that payload into the SSID field and press **ПОДКЛЮЧИТЬ POCKET OPTION**.
3. PocketOptionApi must confirm `successauth`, synchronized server time and a live asset catalog.
4. Choose an available pair and expiration.
5. Press **ПОЛУЧИТЬ СИГНАЛ POCKET OPTION** to fetch live ticks and candles before analysis.
6. A stale tick/candle older than five minutes produces NO SIGNAL.

The app has no BUY/SELL controls, order API or background trade execution.

## Current implementation status

- Native Android application shell, branded **Trade Matrix AI**.
- Local persistence of the five original analysis-factor switches.
- Kotlin analysis core for candle aggregation, support/resistance, pin-bars, engulfing, RSI, trend, volatility and CALL/PUT conflict/minimum-factor gating.
- Unit tests for candle aggregation, RSI, OHLC validation, confidence and conflict handling.

## Implementation status

- PocketOptionApi source revision `5b7418a51f577732a4e7f7aeeecf969610bda3cb` is vendored under `app/src/main/python/pocketoptionapi`.
- Chaquopy runs the Python process inside the Android app.
- Kotlin calls a JSON-only bridge; it never exposes or calls PocketOptionApi trading methods.
- Live success is gated by PocketOptionApi auth, time sync, tick timestamps and candle freshness.
- If no real SSID is available or the server rejects it, the app reports a concrete connection failure and emits NO SIGNAL.

## Build

Open this directory in Android Studio (AGP 8.7.3, Kotlin 2.0.21, JDK 17; Android SDK 35), sync Gradle and run `:app:testDebugUnitTest` and `:app:assembleDebug`.

Command-line builds use the included Gradle Wrapper:

```bash
JAVA_HOME=/path/to/jdk-17 ./gradlew test
JAVA_HOME=/path/to/jdk-17 ./gradlew :app:assembleDebug
```

## Verified build

- Version: 1.5.0.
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

- DNS: the upstream demo and real `po.market` server names resolved.
- WebSocket: PocketOptionApi reached the demo Socket.IO endpoint and synchronized an initial server timestamp from the HTTP `Date` header.
- Asset catalog: a live asset-catalog update containing 183 entries was received during the network check.
- Authorization: a deliberately invalid SSID was rejected by the server with namespace disconnect `41`; no account or real market stream was claimed.
- Real user data: no valid user SSID is available in this environment, so successful auth, real ticks, user account ID and historical candles were **not** verified.
- The app deliberately reports NO SIGNAL until successauth, time sync and fresh real timestamps/candles are all confirmed.

## Upstream

- https://github.com/artyomkap/PocketOptionBot
- Signal logic: `services/new_signal.py`
- Control panel settings: `bot/control_panel_bot.py`

This software provides analysis only and is not financial advice. Binary options involve substantial risk.
