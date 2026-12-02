package com.tradematrix.ai

import com.chaquo.python.PyException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TradeMatrixDiagnosticsTest {
    @Test
    fun loginActionIsOnlyRequiredAfterServerRejectsAuth() {
        assertTrue(pocketLoginRequiredForCode("AUTH_REJECTED"))
        assertFalse(pocketLoginRequiredForCode("AUTH_PARSE_ERROR"))
        assertFalse(pocketLoginRequiredForCode("WEBSOCKET_CONNECT_ERROR"))
    }

    @Test
    fun importGateMessagesDistinguishLoginRealAndUnknownMode() {
        assertEquals(
            "Ожидание входа в Pocket Option",
            pocketImportFailureStatus("AUTH_NOT_FOUND"),
        )
        assertEquals(
            "Обнаружен REAL-счёт. Переключитесь на DEMO",
            pocketImportFailureStatus("REAL_ACCOUNT"),
        )
        assertEquals(
            "Не удалось подтвердить DEMO-режим",
            pocketImportFailureStatus("DEMO_MODE_UNCONFIRMED"),
        )
    }

    @Test
    fun connectionIndicatorOnlyTurnsGreenAfterRepeatedFreshAuthorizedQuotes() {
        assertEquals(
            PocketConnectionIndicator.AUTHORIZING,
            connectedIndicator(quoteUpdateCount = 1),
        )
        assertEquals(
            PocketConnectionIndicator.CONNECTED,
            connectedIndicator(quoteUpdateCount = 2),
        )
        assertEquals(
            PocketConnectionIndicator.AUTHORIZING,
            connectedIndicator(quoteUpdateCount = 2, freshQuotes = false),
        )
    }

    @Test
    fun websocketStatusStaysNonGreenUntilDemoAuthAndTwoFreshQuotes() {
        assertFalse(
            pocketWebSocketStatusConnected(
                accountType = "DEMO",
                authorizationConfirmed = false,
                websocketConnected = true,
                freshQuotes = true,
                quoteUpdateCount = 2,
            ),
        )
        assertFalse(
            pocketWebSocketStatusConnected(
                accountType = "DEMO",
                authorizationConfirmed = true,
                websocketConnected = true,
                freshQuotes = true,
                quoteUpdateCount = 1,
            ),
        )
        assertFalse(
            pocketWebSocketStatusConnected(
                accountType = "REAL",
                authorizationConfirmed = true,
                websocketConnected = true,
                freshQuotes = true,
                quoteUpdateCount = 2,
            ),
        )
        assertTrue(
            pocketWebSocketStatusConnected(
                accountType = "DEMO",
                authorizationConfirmed = true,
                websocketConnected = true,
                freshQuotes = true,
                quoteUpdateCount = 2,
            ),
        )
    }

    @Test
    fun connectionIndicatorShowsWaitingAndErrorsWithoutClaimingConnected() {
        assertEquals(
            PocketConnectionIndicator.WAITING_FOR_AUTH,
            pocketConnectionIndicator(
                connectionStatus = "POCKET OPTION: DISCONNECTED",
                browserStatus = "Найден",
                pageStatus = "Ожидается Web Inspector и экспорт HAR",
                authStatus = "Ожидается",
                accountType = "UNKNOWN",
                websocketConnected = false,
                authorizationConfirmed = false,
                freshQuotes = false,
                quoteUpdateCount = 0,
            ),
        )
        assertEquals(
            PocketConnectionIndicator.ERROR,
            pocketConnectionIndicator(
                connectionStatus = "Состояние: ошибка импорта\nAUTH недействителен",
                browserStatus = "Найден",
                pageStatus = "Открыта",
                authStatus = "AUTH не найден или недействителен",
                accountType = "UNKNOWN",
                websocketConnected = false,
                authorizationConfirmed = false,
                freshQuotes = false,
                quoteUpdateCount = 0,
            ),
        )
    }

    @Test
    fun connectionIndicatorSeparatesDisconnectedAndBrowserOpening() {
        assertEquals(
            PocketConnectionIndicator.DISCONNECTED,
            pocketConnectionIndicator(
                connectionStatus = "POCKET OPTION: DISCONNECTED",
                browserStatus = "Найден",
                pageStatus = "Не открыта",
                authStatus = "Ожидается",
                accountType = "UNKNOWN",
                websocketConnected = false,
                authorizationConfirmed = false,
                freshQuotes = false,
                quoteUpdateCount = 0,
            ),
        )
        assertEquals(
            PocketConnectionIndicator.BROWSER_OPENING,
            pocketConnectionIndicator(
                connectionStatus = "POCKET OPTION: DISCONNECTED",
                browserStatus = "Найден",
                pageStatus = "Открытие Pocket Option передано Devel Browser",
                authStatus = "Ожидание входа в Pocket Option",
                accountType = "UNKNOWN",
                websocketConnected = false,
                authorizationConfirmed = false,
                freshQuotes = false,
                quoteUpdateCount = 0,
            ),
        )
    }

    @Test
    fun connectionIndicatorReportsBrowserLoginReturnAsWaitingForAuth() {
        assertEquals(
            PocketConnectionIndicator.WAITING_FOR_AUTH,
            pocketConnectionIndicator(
                connectionStatus = "Состояние: ожидание данных из Devel Browser",
                browserStatus = "Найден",
                pageStatus = "Возврат из браузера; состояние входа недоступно приложению",
                authStatus = "Ожидается HAR / AUTH после входа",
                accountType = "UNKNOWN",
                websocketConnected = false,
                authorizationConfirmed = false,
                freshQuotes = false,
                quoteUpdateCount = 0,
            ),
        )
    }

    @Test
    fun connectionIndicatorTracksDemoCheckAndAuthSearchStages() {
        assertEquals(
            PocketConnectionIndicator.AUTHORIZING,
            pocketConnectionIndicator(
                connectionStatus = "Проверяю авторизацию существующего WebSocket-соединения",
                browserStatus = "Найден",
                pageStatus = "Состояние входа недоступно приложению",
                authStatus = "Проверяю авторизацию",
                accountType = "UNKNOWN",
                websocketConnected = false,
                authorizationConfirmed = false,
                freshQuotes = false,
                quoteUpdateCount = 0,
            ),
        )
        assertEquals(
            PocketConnectionIndicator.WAITING_FOR_AUTH,
            pocketConnectionIndicator(
                connectionStatus = "Вход/DEMO браузера проверить нельзя",
                browserStatus = "Найден",
                pageStatus = "Состояние входа недоступно приложению",
                authStatus = "Ищу WebSocket AUTH",
                accountType = "UNKNOWN",
                websocketConnected = false,
                authorizationConfirmed = false,
                freshQuotes = false,
                quoteUpdateCount = 0,
            ),
        )
    }

    @Test
    fun connectionIndicatorWaitsForExplicitDemoConfirmationAndAuth() {
        assertEquals(
            PocketConnectionIndicator.WAITING_FOR_AUTH,
            pocketConnectionIndicator(
                connectionStatus = "Состояние: DEMO отмечен пользователем",
                browserStatus = "Найден",
                pageStatus = "Пользователь подтвердил DEMO; ожидается проверка AUTH",
                authStatus = "Ожидается AUTH; режим будет проверен по isDemo",
                accountType = "UNKNOWN",
                websocketConnected = false,
                authorizationConfirmed = false,
                freshQuotes = false,
                quoteUpdateCount = 0,
            ),
        )
    }

    @Test
    fun connectionIndicatorRejectsRealAndUnconfirmedModes() {
        assertEquals(
            PocketConnectionIndicator.ERROR,
            pocketConnectionIndicator(
                connectionStatus = "POCKET OPTION: CONNECTED",
                browserStatus = "Найден",
                pageStatus = "Открыта",
                authStatus = "Обнаружен REAL-счёт. Переключитесь на DEMO",
                accountType = "REAL",
                websocketConnected = true,
                authorizationConfirmed = true,
                freshQuotes = true,
                quoteUpdateCount = 3,
            ),
        )
        assertEquals(
            PocketConnectionIndicator.ERROR,
            pocketConnectionIndicator(
                connectionStatus = "POCKET OPTION: CONNECTED",
                browserStatus = "Найден",
                pageStatus = "Открыта",
                authStatus = "Не удалось подтвердить DEMO-режим",
                accountType = "UNKNOWN",
                websocketConnected = true,
                authorizationConfirmed = true,
                freshQuotes = true,
                quoteUpdateCount = 3,
            ),
        )
    }

    @Test
    fun importFailureIncludesCauseAndRedactsAuthValues() {
        val details = TradeMatrixApplication.describeDiagnosticError(
            PyException(
                "ModuleNotFoundError: No module named 'tzlocal'; " +
                    "sessionToken='secret-session', uid=12345",
            ),
        )

        assertTrue(details.contains("PyException"))
        assertTrue(details.contains("ModuleNotFoundError"))
        assertTrue(details.contains("tzlocal"))
        assertTrue(details.contains("sessionToken=[REDACTED]"))
        assertFalse(details.contains("secret-session"))
        assertFalse(details.contains("12345"))
    }

    @Test
    fun rawSocketAuthPacketIsRedactedFromFailureText() {
        val details = TradeMatrixApplication.describeDiagnosticError(
            PyException("""ImportError: failed after 42["auth",{"sessionToken":"secret"}]"""),
        )

        assertTrue(details.contains("[REDACTED AUTH PACKET]"))
        assertFalse(details.contains("secret"))
    }

    private fun connectedIndicator(
        quoteUpdateCount: Int,
        freshQuotes: Boolean = true,
    ) = pocketConnectionIndicator(
        connectionStatus = "POCKET OPTION: CONNECTED",
        browserStatus = "Найден",
        pageStatus = "Открытие Pocket Option передано Devel Browser",
        authStatus = "Подтверждён сервером",
        accountType = "DEMO",
        websocketConnected = true,
        authorizationConfirmed = true,
        freshQuotes = freshQuotes,
        quoteUpdateCount = quoteUpdateCount,
    )
}
