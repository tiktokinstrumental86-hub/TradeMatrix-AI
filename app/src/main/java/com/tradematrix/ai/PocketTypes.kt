package com.tradematrix.ai

enum class PocketConnectionState {
    DISCONNECTED,
    WAITING_AUTHORIZATION,
    WAITING_USER_CONFIRMATION,
    VERIFYING_ACCOUNT,
    ACCOUNT_CONFIRMED,
    ACCOUNT_ID_RECEIVED,
    CONNECTING,
    CONNECTED,
    RECEIVING_QUOTES,
    RECONNECTING,
    ERROR,
}

enum class PocketConnectionIndicator {
    DISCONNECTED,
    BROWSER_OPENING,
    WAITING_FOR_AUTH,
    AUTHORIZING,
    CONNECTED,
    ERROR,
}

fun pocketLoginRequiredForCode(code: String): Boolean = code == "AUTH_REJECTED"

fun pocketImportFailureStatus(code: String): String = when (code) {
    "AUTH_NOT_FOUND" -> "Ожидание входа в Pocket Option"
    "REAL_ACCOUNT" -> "Обнаружен REAL-счёт. Переключитесь на DEMO"
    "DEMO_MODE_UNCONFIRMED" -> "Не удалось подтвердить DEMO-режим"
    else -> "AUTH не найден или недействителен"
}

fun pocketWebSocketStatusConnected(
    accountType: String,
    authorizationConfirmed: Boolean,
    websocketConnected: Boolean,
    freshQuotes: Boolean,
    quoteUpdateCount: Int,
): Boolean =
    accountType == "DEMO" &&
        authorizationConfirmed &&
        websocketConnected &&
        freshQuotes &&
        quoteUpdateCount >= 2

fun pocketConnectionIndicator(
    connectionStatus: String,
    browserStatus: String,
    pageStatus: String,
    authStatus: String,
    accountType: String,
    websocketConnected: Boolean,
    authorizationConfirmed: Boolean,
    freshQuotes: Boolean,
    quoteUpdateCount: Int,
): PocketConnectionIndicator {
    if (
        connectionStatus.startsWith("POCKET OPTION: CONNECTED") &&
        pocketWebSocketStatusConnected(
            accountType = accountType,
            authorizationConfirmed = authorizationConfirmed,
            websocketConnected = websocketConnected,
            freshQuotes = freshQuotes,
            quoteUpdateCount = quoteUpdateCount,
        )
    ) {
        return PocketConnectionIndicator.CONNECTED
    }

    val failureText = listOf(connectionStatus, browserStatus, pageStatus, authStatus)
        .joinToString(" ")
        .lowercase()
    if (
        failureText.contains("ошибка") ||
        failureText.contains("недействителен") ||
        failureText.contains("отклонена") ||
        failureText.contains("real-счёт") ||
        failureText.contains("не удалось подтвердить demo") ||
        failureText.contains("не найден")
    ) {
        return PocketConnectionIndicator.ERROR
    }

    if (
        authStatus.contains("проверя", ignoreCase = true) ||
        authStatus.contains("подключаюсь", ignoreCase = true) ||
        authStatus.contains("ожидаю подтверждение авторизации", ignoreCase = true) ||
        authStatus == "Подтверждён сервером" ||
        connectionStatus.contains("ПОДКЛЮЧЕНИЕ WEBSOCKET", ignoreCase = true) ||
        connectionStatus.contains("авторизация подтверждена", ignoreCase = true)
    ) {
        return PocketConnectionIndicator.AUTHORIZING
    }

    if (
        pageStatus.contains("открытие", ignoreCase = true) ||
        pageStatus.contains("запущен", ignoreCase = true)
    ) {
        return PocketConnectionIndicator.BROWSER_OPENING
    }

    if (
        authStatus.contains("поиск", ignoreCase = true) ||
        authStatus.contains("ищу websocket auth", ignoreCase = true) ||
        authStatus.contains("ожидание входа", ignoreCase = true) ||
        authStatus.contains("ожидается auth", ignoreCase = true) ||
        authStatus.contains("ожидание подтверждения demo", ignoreCase = true) ||
        authStatus.contains("подтвердите активный demo", ignoreCase = true) ||
        authStatus.contains("импорт", ignoreCase = true) ||
        authStatus.contains("ожидается har", ignoreCase = true) ||
        pageStatus.contains("подтвердите", ignoreCase = true) ||
        pageStatus.contains("пользователь подтвердил demo", ignoreCase = true) ||
        pageStatus.contains("вход", ignoreCase = true) ||
        pageStatus.contains("Web Inspector", ignoreCase = true) ||
        pageStatus.contains("экспорт HAR", ignoreCase = true) ||
        pageStatus.contains("возврат выполнен", ignoreCase = true)
    ) {
        return PocketConnectionIndicator.WAITING_FOR_AUTH
    }

    return PocketConnectionIndicator.DISCONNECTED
}
