# Trade Matrix AI

Native Android application for Pocket Option market analysis. The app preserves the existing analytical engine and embeds an unofficial, vendored PocketOption WebSocket client through Chaquopy.

## Data source

Pocket Option is the only supported market-data source. The app does not use substitute quote providers.

If Pocket Option is disconnected or data is stale, missing, or unavailable, the app reports the failure and does not generate a trade signal.

## Connection

The **Connect Pocket Option** button checks the installed package `ooo.alienz.devinspector`, confirms that it has a launchable activity, and sends `https://pocketoption.com/` only to that package. It never falls back to Chrome or another browser. The status distinguishes an absent package from an installed package that is disabled or has no launcher. Android package visibility is declared with `<queries>` for Android 11 and newer. The connection screen can receive a user-shared HAR/AUTH file or multiple files, or open one using Android's file picker. It also retains the manual auth-packet field.

The package ID and supported features are verified against the [Google Play listing for Devel Browser: Web Inspector](https://play.google.com/store/apps/details?id=ooo.alienz.devinspector), which documents Network inspection of WebSocket traffic and HAR export/share. The app launches this browser and opens Pocket Option, but Android exposes no documented API for confirming page-load completion, reading browser login/account state, opening the browser's inspector panel, or initiating its export. The user must open Web Inspector and explicitly export/share the HAR. The importer accepts only an explicit `isDemo=1`/true value in a complete Socket.IO `42["auth", {...}]` frame; it does not infer DEMO from the URL or missing/ambiguous values. Explicit `isDemo=0` is rejected as REAL before the app's WebSocket client starts, and unknown mode is rejected with a DEMO confirmation error. HTTP `Authorization` headers are not treated as Socket.IO AUTH. No cross-app cookie or traffic access is attempted. The WebSocket server must still confirm the provided session, report DEMO mode, and deliver fresh market data before connected status is shown.

The public app listing documents HAR export/share but no supported DevTools Intent/deep link, API, or public source repository. Open the in-browser inspector after the page loads and export/share the network HAR. Sharing one or more resulting files to Trade Matrix AI starts strict AUTH and explicit DEMO-mode validation; only a packet passing that gate is given to the existing WebSocket client. The file picker and manual AUTH remain fallbacks, and both are subject to the same server-side DEMO gate. If the server explicitly rejects an AUTH packet, an **Authorize** action opens Pocket Option's official sign-in page in Devel Browser. Returning from sign-in does not expose a success signal to Android, so the exported HAR must still be shared for AUTH extraction and connection to continue. Passwords are entered only on Pocket Option's official page and are never handled by Trade Matrix AI. Because the external browser exposes no documented login/account-state API, Trade Matrix AI cannot prove the browser's displayed account mode before receiving its exported AUTH; it rejects unknown mode before opening its own WebSocket rather than treating page load as proof.

After returning from Devel Browser, **Я ПОДКЛЮЧИЛСЯ К DEMO** runs diagnostics against an existing Trade Matrix WebSocket session and reports the stages in the UI. It does not treat the tap, browser task return, or successful page-intent dispatch as proof of browser login or account mode. If there is no already-authorized local session, share/import HAR or paste the complete AUTH packet; the app validates its explicit `isDemo` value and waits for server authorization and fresh quotes. The WebSocket row remains non-green until server authorization and at least two fresh quotes are confirmed. The confirmation action never reopens the browser.

Imported AUTH is used only in memory for the current connection. The app does not ask for or store the password, and rejects an imported packet that does not confirm Demo mode. A connection is considered successful only after server authorization and actual market data have been confirmed.

The session secret is used only in the Chaquopy process for the current connection; the manual input is cleared when submitted. It is not written to SharedPreferences or application logs. WebSocket TLS certificate verification remains enabled.

The app requires server authorization confirmation, WebSocket connectivity, time synchronization, and received market data before marking the connection as connected.
Chaquopy 16 starts once from the registered `Application` class. Import failures report the module, Java/Python exception details, and error text; diagnostic output redacts auth/session/token values. WebSocket handshake, subscriptions, and candle-history requests are dispatched to the connection's single I/O loop.
The native Jetpack Compose interface has Главная, Аналитика, История, and Настройки sections. Pocket Option diagnostics are available from Настройки and the Logcat tag `TradeMatrixDiag`; they report application startup, Python and module imports, API/WebSocket state, server authorization, and first/fresh market ticks without auth packet values.
The connection screen's color indicator stays green only when server authorization, WebSocket connectivity, fresh market data, and at least two distinct increasing quote timestamps have all been observed. It does not imply that the external browser or its session was inspected.

## Manual AUTH connection

When automatic browser export is unavailable, the connection screen keeps a manual path: open Devel Browser, sign in to Pocket Option, select DEMO, open Web Inspector → Network → WebSocket frames, copy the complete `42["auth", {...}]` message, then expand **Manual AUTH connection**, paste it, and select **Check and connect**. The app validates the packet fields and explicit DEMO flag before opening the existing WebSocket client. A valid-looking packet alone is not success: the server must accept it, and the app must then receive fresh consecutive quotes. Credentials are held in memory for the attempt and are not written to preferences or logs. A REAL or unknown mode is rejected before connecting.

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
