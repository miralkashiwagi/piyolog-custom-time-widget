package com.example.piyologtimewidget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Instant

class TrackerCoreTest {

    @Test
    fun isRetryableError_classifiesNetworkAndHttpErrors() {
        assertTrue(TrackerCore.isRetryableError(UnknownHostException("Unable to resolve host")))
        assertTrue(TrackerCore.isRetryableError(SocketTimeoutException("timeout")))
        assertTrue(TrackerCore.isRetryableError(TrackerCore.HttpStatusException(503)))
        assertTrue(TrackerCore.isRetryableError(TrackerCore.HttpStatusException(429)))

        assertFalse(TrackerCore.isRetryableError(TrackerCore.HttpStatusException(404)))
        assertFalse(TrackerCore.isRetryableError(TrackerCore.HttpStatusException(401)))
        assertFalse(TrackerCore.isRetryableError(IllegalArgumentException("bad json")))
    }

    @Test
    fun formatResult_handlesNullAndElapsedTime() {
        assertEquals("記録なし", TrackerCore.formatResult(null))

        val latest = Instant.parse("2026-09-14T04:00:00Z")
        val now = Instant.parse("2026-09-14T06:15:30Z")
        val formatted = TrackerCore.formatResult(latest, now)
        assertTrue(formatted.startsWith("2時間15分前 ("))
    }
}
