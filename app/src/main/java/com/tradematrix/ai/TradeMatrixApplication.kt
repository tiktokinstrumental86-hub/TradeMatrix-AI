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
                startupFailure = "Не удалось запустить Python runtime (${error.javaClass.simpleName})"
                report("Python runtime", "ОШИБКА: ${error.javaClass.simpleName}")
            } catch (error: LinkageError) {
                startupFailure = "Не удалось загрузить Python runtime (${error.javaClass.simpleName})"
                report("Python runtime", "ОШИБКА: ${error.javaClass.simpleName}")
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
        } catch (error: Exception) {
            report("bridge.py", "ОШИБКА ИМПОРТА: ${error.javaClass.simpleName}")
        } catch (error: LinkageError) {
            report("bridge.py", "ОШИБКА ЗАГРУЗКИ: ${error.javaClass.simpleName}")
        }

        try {
            Python.getInstance().getModule("pocketoptionapi.stable_api")
            report("Pocket Option API", "ДОСТУПЕН")
        } catch (error: Exception) {
            report("Pocket Option API", "ОШИБКА ИМПОРТА: ${error.javaClass.simpleName}")
        } catch (error: LinkageError) {
            report("Pocket Option API", "ОШИБКА ЗАГРУЗКИ: ${error.javaClass.simpleName}")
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
    }
}
