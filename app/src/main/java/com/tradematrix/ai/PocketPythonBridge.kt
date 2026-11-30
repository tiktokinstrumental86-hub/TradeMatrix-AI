package com.tradematrix.ai

import com.chaquo.python.Python
import org.json.JSONObject

object PocketPythonBridge {
    private fun module() = Python.getInstance().getModule("bridge")

    fun connect(ssid: String): JSONObject {
        if (ssid.isBlank()) {
            return JSONObject().apply {
                put("ok", false)
                put("code", "AUTH_PARSE_ERROR")
                put("error", "Полный пакет авторизации не введён")
            }
        }
        val result = try {
            module().callAttr("connect", ssid).toString()
        } catch (error: Exception) {
            JSONObject().apply {
                put("ok", false)
                put("code", "PYTHON_BRIDGE_ERROR")
                put("error", "Python bridge failed: ${error.javaClass.simpleName}")
            }.toString()
        }
        return try {
            JSONObject(result)
        } catch (_: Exception) {
            JSONObject().apply {
                put("ok", false)
                put("code", "PYTHON_BRIDGE_ERROR")
                put("error", "Python bridge returned invalid JSON")
            }
        }
    }

    fun connectionPhase(): String =
        JSONObject(module().callAttr("connection_phase").toString()).optString("phase", "")

    fun markConnected(): JSONObject =
        JSONObject(module().callAttr("mark_connected").toString())

    fun disconnect(): JSONObject =
        JSONObject(module().callAttr("disconnect").toString())

    fun subscribe(asset: String, period: Int): JSONObject =
        JSONObject(module().callAttr("subscribe", asset, period).toString())

    fun market(asset: String, period: Int, offset: Int, countRequest: Int): JSONObject =
        JSONObject(module().callAttr("market", asset, period, offset, countRequest).toString())

    fun quote(asset: String): JSONObject =
        JSONObject(module().callAttr("quote", asset).toString())

    fun deals(): JSONObject =
        JSONObject(module().callAttr("deals").toString())

    fun status(): JSONObject =
        JSONObject(module().callAttr("status").toString())
}

