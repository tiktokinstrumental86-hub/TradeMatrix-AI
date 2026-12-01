# Trade Matrix AI

Native Android application for Pocket Option market analysis. The app preserves the existing analytical engine and embeds an unofficial, vendored PocketOption WebSocket client through Chaquopy.

## Data source

Pocket Option is the only supported market-data source. The app does not use substitute quote providers.

If Pocket Option is disconnected or data is stale, missing, or unavailable, the app reports the failure and does not generate a trade signal.

## Connection

The app provides a browser button for opening Pocket Option and a manual auth-packet field.

Paste the complete `42["auth", {...}]` Socket.IO event captured from browser WebSocket frames. A copied JSON auth object or the recognizable `0: "auth"` / `1: { ... }` DevTools tree is also accepted. The app recognizes `sessionToken` or `session`, `uid`, and preserves additional fields without depending on JSON field order. Incomplete values and truncated packets are rejected. It does not ask for or store the password.

The session secret is used only in the Chaquopy process for the current connection; the input is cleared when submitted. It is not written to SharedPreferences or application logs. WebSocket TLS certificate verification remains enabled.

The app requires server authorization confirmation, WebSocket connectivity, time synchronization, and received market data before marking the connection as connected.
Chaquopy 16 starts once from the registered `Application` class. WebSocket handshake, subscriptions, and candle-history requests are dispatched to the connection's single I/O loop.
The native Jetpack Compose interface has Главная, Аналитика, История, and Настройки sections. Pocket Option diagnostics are available from Настройки and the Logcat tag `TradeMatrixDiag`; they report application startup, Python and module imports, API/WebSocket state, server authorization, and first/fresh market ticks without auth packet values.

## Manual fallback

Pair selection and expiration selection remain available when synchronization is unavailable. In that mode the user selects the same instrument and expiration manually in Pocket Option DEMO.

Expiration values include 5 seconds, 10 seconds, 15 seconds, 30 seconds, 1 through 15 minutes, 30 minutes, 1 hour, and 2 hours.

## Analysis

The existing support/resistance, pin-bar, engulfing, RSI, trend, volatility, confidence, and signal-history logic remains in use. The signal engine rejects stale or missing market data.

## Market synchronization

The app requests candle history for the selected Pocket Option symbol at a fixed 60-second candle period and polls that symbol's live tick buffer about once per second. New ticks update the shared market snapshot and its current candle; history is refreshed periodically. On WebSocket reauthorization, the client restores the active symbol subscription. Subscriptions are limited to the selected instrument rather than a platform-wide feed.

The selected expiration is passed to the existing analysis engine independently of candle period. Analysis is blocked unless the snapshot matches the selected symbol and expiration and has a fresh quote and sufficient recent candles. Automatic order placement is not used.

## Implementation status

- Source: unofficial vendored PocketOption WebSocket client
- Market data and subscription behavior are protocol-dependent and have not been verified against a live user session in this development environment
- Account mode is shown only when supported by explicit session metadata
- Real user-session approval must be provided by the user
- No order-opening API is exposed
- No random or simulated quote/signal fallback is used

## Build

Open the repository in Android Studio with JDK 17 and Android SDK 35.

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
./gradlew :app:connectedDebugAndroidTest
python -m unittest discover -s app/src/test/python -v
```

The Android instrumentation smoke test exercises the Kotlin bridge in Android's Python runtime; it requires a connected device or emulator. Live Pocket Option authorization and market-data behavior require a valid user session and are not covered by local tests.
The current release build configuration uses the Android debug signing key; configure the organization's protected release keystore before distributing a production APK.
