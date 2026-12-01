package com.tradematrix.ai

import com.chaquo.python.Python
import com.chaquo.python.PyObject
import org.json.JSONObject

object PocketPythonBridge {
    private class BridgeFailure(val code: String, message: String) : Exception(message)

    private fun module(): PyObject {
        TradeMatrixApplication.pythonStartupFailure()?.let {
            throw BridgeFailure("PYTHON_STARTUP_ERROR", it)
        }
        if (!Python.isStarted()) {
            throw BridgeFailure("PYTHON_STARTUP_ERROR", "Python runtime не инициализирован")
        }

        val python = try {
            Python.getInstance()
        } catch (error: Exception) {
            throw BridgeFailure(
                "PYTHON_STARTUP_ERROR",
                "Python runtime: ${TradeMatrixApplication.describeDiagnosticError(error)}",
            )
        }
        return try {
            python.getModule("bridge")
        } catch (error: Exception) {
            throw BridgeFailure(
                "PYTHON_IMPORT_ERROR",
                "bridge.py: ${TradeMatrixApplication.describeDiagnosticError(error)}",
            )
        }
    }

    private fun invoke(method: String, vararg args: Any): JSONObject {
        val result = try {
            module().callAttr(method, *args).toString()
        } catch (error: BridgeFailure) {
            return errorResult(error.code, error.message ?: "Ошибка Python bridge")
        } catch (_: Exception) {
            return errorResult("PYTHON_CALL_ERROR", "Не удалось выполнить операцию Python bridge")
        }

        return try {
            JSONObject(result)
        } catch (_: Exception) {
            errorResult("PYTHON_RESPONSE_ERROR", "Python bridge вернул некорректный ответ")
        }
    }

    private fun errorResult(code: String, message: String) = JSONObject().apply {
        put("ok", false)
        put("code", code)
        put("error", message)
    }

    fun connect(ssid: String): JSONObject {
        if (ssid.isBlank()) {
            return errorResult("AUTH_PARSE_ERROR", "Полный пакет авторизации не введён")
        }
        return invoke("connect", ssid)
    }

    fun extractImportedAuth(content: String): JSONObject =
        invoke("extract_imported_auth", content)

    fun connectionPhase(): String {
        val result = invoke("connection_phase")
        return result.optString("phase").ifBlank {
            result.optString("error", "Не удалось получить состояние Python bridge")
        }
    }

    fun markConnected(): JSONObject =
        invoke("mark_connected")

    fun disconnect(): JSONObject =
        invoke("disconnect")

    fun subscribe(asset: String, period: Int): JSONObject =
        invoke("subscribe", asset, period)

    fun market(asset: String, period: Int, offset: Int, countRequest: Int): JSONObject =
        invoke("market", asset, period, offset, countRequest)

    fun quote(asset: String): JSONObject =
        invoke("quote", asset)

    fun deals(): JSONObject =
        invoke("deals")

    fun status(): JSONObject =
        invoke("status")

    fun diagnostics(): JSONObject =
        invoke("diagnostics")
}

