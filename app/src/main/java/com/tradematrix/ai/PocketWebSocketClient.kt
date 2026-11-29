package com.tradematrix.ai

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.atomic.AtomicBoolean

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

data class PocketTick(
    val symbol: String,
    val price: Double,
    val timestampSeconds: Long,
)

interface PocketConnectionListener {
    fun onState(state: PocketConnectionState, detail: String)
    fun onTick(tick: PocketTick)
}

data class PocketAccountSession(
    val accountId: String,
    val sessionId: String,
)

object PocketAccountVerifier {
    fun verify(): Result<PocketAccountSession> = Result.failure(
        IllegalStateException(
            "Передача авторизованной сессии браузера в Android-приложение не поддерживается. " +
                "Pocket Option не предоставляет подтверждённый официальный OAuth-механизм для этой интеграции."
        )
    )
}

class PocketWebSocketClient(
    private val listener: PocketConnectionListener,
    private val sessionId: String? = null,
) {
    companion object {
        // Unofficial/non-documented endpoint observed in third-party reverse-engineered clients.
        // It is not an official Pocket Option SDK or public API.
        private const val ENDPOINT =
            "wss://api.pocketoption.com/socket.io/?EIO=4&transport=websocket"
    }

    private val client = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private var webSocket: WebSocket? = null
    private var stopped = false
    private var selectedSymbol = "EURUSD_otc"
    private val manuallySubscribed = AtomicBoolean(false)
    private val reconnectExecutor = Executors.newSingleThreadScheduledExecutor()
    private var reconnectTask: ScheduledFuture<*>? = null

    fun connect(symbol: String) {
        stopped = false
        selectedSymbol = normalizeSymbol(symbol)
        listener.onState(PocketConnectionState.CONNECTING, ENDPOINT)
        val request = Request.Builder().url(ENDPOINT).build()
        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                listener.onState(PocketConnectionState.CONNECTED, "TCP/WebSocket opened")
                webSocket.send("40")
                if (!sessionId.isNullOrBlank()) {
                    webSocket.send("""42["auth",{"session":"${sessionId.replace("\"", "\\\"")}","isDemo":1,"uid":0,"platform":2}]""")
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text == "2") webSocket.send("3")
                if (text.startsWith("42")) {
                    val payload = text.substring(2)
                    handleSocketIoPayload(webSocket, payload)
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!stopped) {
                    listener.onState(PocketConnectionState.RECONNECTING, "Closed: $code $reason")
                    scheduleReconnect()
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!stopped) {
                    listener.onState(
                        PocketConnectionState.ERROR,
                        "Connection failed: ${t.message ?: "unknown network error"}",
                    )
                    scheduleReconnect()
                }
            }
        })
    }

    fun subscribe(symbol: String) {
        selectedSymbol = normalizeSymbol(symbol)
        webSocket?.send("""42["subfor","$selectedSymbol"]""")
        manuallySubscribed.set(true)
    }

    fun disconnect() {
        stopped = true
        reconnectTask?.cancel(true)
        webSocket?.close(1000, "User disconnected")
        webSocket = null
        reconnectExecutor.shutdownNow()
        listener.onState(PocketConnectionState.DISCONNECTED, "Disconnected")
    }

    private fun scheduleReconnect() {
        reconnectTask?.cancel(false)
        reconnectTask = reconnectExecutor.schedule({
            if (!stopped) connect(selectedSymbol)
        }, 5, TimeUnit.SECONDS)
    }

    private fun handleSocketIoPayload(webSocket: WebSocket, payload: String) {
        try {
            val array = JSONArray(payload)
            val event = array.optString(0)
            if (event == "successauth" || event == "updateStream" || event == "updateStreamData") {
                listener.onState(PocketConnectionState.RECEIVING_QUOTES, "Pocket Option stream event: $event")
            }
            if (!manuallySubscribed.get()) subscribe(selectedSymbol)
            when (event) {
                "updateStream", "updateStreamData" -> parseTickArray(array)
            }
        } catch (_: Exception) {
            listener.onState(PocketConnectionState.ERROR, "Unrecognized Pocket Option message format")
        }
    }

    private fun parseTickArray(array: JSONArray) {
        for (i in 1 until array.length()) {
            val item = array.opt(i)
            val tick = parseTickItem(item) ?: continue
            listener.onTick(tick)
        }
    }

    private fun parseTickItem(item: Any?): PocketTick? {
        if (item is JSONArray) return parseTickItem(item.opt(0))
        if (item is JSONObject) {
            val symbol = item.optString("asset", item.optString("symbol", selectedSymbol))
            val price = item.optDouble("price",
                item.optDouble("ask",
                    item.optDouble("bid",
                        item.optDouble("value", Double.NaN),
                    ),
                ),
            )
            val timestamp = item.optLong("time",
                item.optLong("timestamp",
                    item.optLong("at", System.currentTimeMillis() / 1000),
                ),
            )
            if (symbol.isNotBlank() && price.isFinite() && price > 0) {
                val seconds = if (timestamp > 10_000_000_000L) timestamp / 1000 else timestamp
                return PocketTick(symbol, price, seconds)
            }
        }
        if (item is Number) {
            val now = System.currentTimeMillis() / 1000
            val price = item.toDouble()
            if (price > 0) return PocketTick(selectedSymbol, price, now)
        }
        return null
    }

    private fun normalizeSymbol(symbol: String): String {
        val compact = symbol.replace("/", "")
        return when (compact.uppercase()) {
            "EURUSD" -> "EURUSD_otc"
            "GBPUSD" -> "GBPUSD_otc"
            "USDJPY" -> "USDJPY_otc"
            "AUDUSD" -> "AUDUSD_otc"
            "USDCAD" -> "USDCAD_otc"
            "NZDUSD" -> "NZDUSD_otc"
            else -> compact
        }
    }
}
