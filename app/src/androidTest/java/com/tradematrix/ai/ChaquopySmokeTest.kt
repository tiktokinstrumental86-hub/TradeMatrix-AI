package com.tradematrix.ai

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.chaquo.python.Python
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChaquopySmokeTest {
    @Test
    fun applicationStartsPythonAndBridgeImportsPocketOptionApi() {
        val application = InstrumentationRegistry.getInstrumentation()
            .targetContext.applicationContext
        assertTrue("TradeMatrixApplication must be registered", application is TradeMatrixApplication)
        assertTrue("Python must be started by TradeMatrixApplication", Python.isStarted())
        val startupReport = TradeMatrixApplication.diagnosticReport()
        assertTrue(startupReport, startupReport.contains("bridge.py: ИМПОРТИРОВАН"))
        assertTrue(startupReport, startupReport.contains("Pocket Option API: ДОСТУПЕН"))

        val python = Python.getInstance()
        python.getModule("bridge")
        python.getModule("pocketoptionapi.stable_api")

        val phase = PocketPythonBridge.connectionPhase()
        assertFalse("Kotlin bridge must call bridge.py in Android Python", phase.isBlank())
        val status = PocketPythonBridge.status()
        assertTrue("Kotlin bridge must parse a Python response", status.optBoolean("ok"))
    }
}
