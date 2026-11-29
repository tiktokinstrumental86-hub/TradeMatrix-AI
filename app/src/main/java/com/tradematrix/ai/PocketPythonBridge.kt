package com.tradematrix.ai

import com.chaquo.python.Python
import org.json.JSONObject

object PocketPythonBridge {
    private fun module() = Python.getInstance().getModule("bridge")

    fun connect(ssid: String): JSONObject {
        val normalized = normalizeAuthPacket(ssid)
        if (normalized == null) {
            return JSONObject().apply {
                put("ok", false)
                put("code", "AUTH_PARSE_ERROR")
                put("error", "Пакет должен содержать событие Socket.IO auth и объект JSON")
            }
        }
        val result = try {
            module().callAttr("connect", normalized).toString()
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

    internal fun normalizeAuthPacket(raw: String): String? {
        var text = raw.trim().trim('\uFEFF')
        if (text.isEmpty()) return null

        val authIndex = text.indexOf("[\"auth\"")
        val bracketIndex = when {
            authIndex >= 0 -> authIndex
            text.indexOf("[ 'auth'") >= 0 -> text.indexOf("[ 'auth'")
            else -> -1
        }
        if (bracketIndex < 0) return null
        text = text.substring(bracketIndex)
        val payloadIndex = text.indexOf('{')
        if (payloadIndex < 0) return null
        val payloadEnd = findMatchingJsonObject(text, payloadIndex) ?: return null

        return try {
            val payloadText = text.substring(payloadIndex, payloadEnd + 1)
            val hasSession = payloadText.contains("\"sessionToken\"") || payloadText.contains("\"session\"")
            val hasUid = Regex(""""uid"\s*:\s*[^,}]+""").containsMatchIn(payloadText)
            if (!hasSession || !hasUid) return null
            "42[\"auth\",$payloadText]"
        } catch (_: Exception) {
            null
        }
    }

    private fun findMatchingJsonObject(text: String, start: Int): Int? {
        var depth = 0
        var inString = false
        var escaped = false
        for (index in start until text.length) {
            val char = text[index]
            if (inString) {
                if (escaped) escaped = false
                else if (char == '\\') escaped = true
                else if (char == '"') inString = false
            } else {
                when (char) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return index
                    }
                }
            }
        }
        return null
    }

    fun disconnect(): JSONObject =
        JSONObject(module().callAttr("disconnect").toString())

    fun subscribe(asset: String, period: Int): JSONObject =
        JSONObject(module().callAttr("subscribe", asset, period).toString())

    fun market(asset: String, period: Int, offset: Int, countRequest: Int): JSONObject =
        JSONObject(module().callAttr("market", asset, period, offset, countRequest).toString())

    fun deals(): JSONObject =
        JSONObject(module().callAttr("deals").toString())

    fun status(): JSONObject =
        JSONObject(module().callAttr("status").toString())
}

