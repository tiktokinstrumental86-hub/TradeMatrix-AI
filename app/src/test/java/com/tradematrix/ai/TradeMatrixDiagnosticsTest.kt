package com.tradematrix.ai

import com.chaquo.python.PyException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TradeMatrixDiagnosticsTest {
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
}
