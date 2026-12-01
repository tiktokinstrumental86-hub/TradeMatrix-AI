package com.tradematrix.ai

import android.app.Application
import android.util.Log
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform

class TradeMatrixApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        report("Android Application", "ЗАПУЩЕНА")
        initializePython()
    }

    private fun initializePython() {
        synchronized(PYTHON_START_LOCK) {
            if (Python.isStarted()) {
                startupFailure = null
                report("Python runtime", "УЖЕ ЗАПУЩЕН")
                verifyPythonImports()
                return
            }

            try {
                Python.start(AndroidPlatform(this))
                startupFailure = null
                report("Python runtime", "ЗАПУЩЕН")
                verifyPythonImports()
            } catch (error: Exception) {
                startupFailure = "Python runtime: ${describeDiagnosticError(error)}"
                report("Python runtime", "ОШИБКА: ${describeDiagnosticError(error)}")
            } catch (error: LinkageError) {
                startupFailure = "Python runtime: ${describeDiagnosticError(error)}"
                report("Python runtime", "ОШИБКА: ${describeDiagnosticError(error)}")
            }
        }
    }

    private fun verifyPythonImports() {
        if (!Python.isStarted()) {
            report("bridge.py", "НЕ ПРОВЕРЕН: Python не запущен")
            report("Pocket Option API", "НЕ ПРОВЕРЕН: Python не запущен")
            return
        }

        try {
            val python = Python.getInstance()
            python.getModule("bridge")
            report("bridge.py", "ИМПОРТИРОВАН")
            startupFailure = null
        } catch (error: Exception) {
            val details = "bridge.py: ${describeDiagnosticError(error)}"
            startupFailure = details
            report("bridge.py", "ОШИБКА ИМПОРТА: ${describeDiagnosticError(error)}")
        } catch (error: LinkageError) {
            val details = "bridge.py: ${describeDiagnosticError(error)}"
            startupFailure = details
            report("bridge.py", "ОШИБКА ЗАГРУЗКИ: ${describeDiagnosticError(error)}")
        }

        try {
            Python.getInstance().getModule("pocketoptionapi.stable_api")
            report("Pocket Option API", "ДОСТУПЕН")
        } catch (error: Exception) {
            val details = "pocketoptionapi.stable_api: ${describeDiagnosticError(error)}"
            if (startupFailure == null) startupFailure = details
            report("Pocket Option API", "ОШИБКА ИМПОРТА: ${describeDiagnosticError(error)}")
        } catch (error: LinkageError) {
            val details = "pocketoptionapi.stable_api: ${describeDiagnosticError(error)}"
            if (startupFailure == null) startupFailure = details
            report("Pocket Option API", "ОШИБКА ЗАГРУЗКИ: ${describeDiagnosticError(error)}")
        }
    }

    private fun report(stage: String, result: String) {
        synchronized(PYTHON_START_LOCK) {
            diagnostics[stage] = result
        }
        Log.i(TAG, "$stage: $result")
    }

    companion object {
        private const val TAG = "TradeMatrixDiag"
        private val PYTHON_START_LOCK = Any()

        @Volatile
        private var startupFailure: String? = null

        private val diagnostics = linkedMapOf<String, String>()

        fun pythonStartupFailure(): String? = startupFailure

        internal fun describeDiagnosticError(error: Throwable): String {
            val safeMessage = error.message.orEmpty()
                .replace(SENSITIVE_FIELD) { "${it.groupValues[1]}=[REDACTED]" }
                .replace(Regex("""(?i)42\s*\[\s*["']auth["'].*"""), "[REDACTED AUTH PACKET]")
                .replace(Regex("[\\r\\n\\t]+"), " ")
                .take(MAX_DIAGNOSTIC_LENGTH)
                .ifBlank { "no error text" }
            return "${error.javaClass.simpleName}: $safeMessage"
        }

        fun diagnosticReport(): String = synchronized(PYTHON_START_LOCK) {
            listOf(
                "Android Application" to "НЕ ЗАПУЩЕНА",
                "Python runtime" to "НЕ ЗАПУЩЕН",
                "bridge.py" to "НЕ ПРОВЕРЕН",
                "Pocket Option API" to "НЕ ПРОВЕРЕН",
            ).joinToString("\n") { (stage, default) ->
                "$stage: ${diagnostics[stage] ?: default}"
            }
        }

        private const val MAX_DIAGNOSTIC_LENGTH = 1500
        private val SENSITIVE_FIELD = Regex(
            """(?i)\b(sessionToken|session|token|password|ssid|authorization|auth|uid|account[_-]?id|cookie)\b["']?\s*[:=]\s*(?:"[^"]*"|'[^']*'|[^,;\s}\]]+)"""
        )
    }
}
