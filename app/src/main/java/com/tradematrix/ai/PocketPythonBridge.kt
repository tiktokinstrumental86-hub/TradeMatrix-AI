package com.tradematrix.ai

import com.chaquo.python.Python
import org.json.JSONObject

object PocketPythonBridge {
    private fun module() = Python.getInstance().getModule("bridge")

    fun connect(ssid: String): JSONObject =
        JSONObject(module().callAttr("connect", ssid).toString())

    fun disconnect(): JSONObject =
        JSONObject(module().callAttr("disconnect").toString())

    fun subscribe(asset: String, period: Int): JSONObject =
        JSONObject(module().callAttr("subscribe", asset, period).toString())

    fun market(asset: String, period: Int, offset: Int, countRequest: Int): JSONObject =
        JSONObject(module().callAttr("market", asset, period, offset, countRequest).toString())
}

