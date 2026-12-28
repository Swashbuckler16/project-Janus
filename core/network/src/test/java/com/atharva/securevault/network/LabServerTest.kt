package com.atharva.securevault.network

import com.atharva.securevault.DefenseMode
import com.atharva.securevault.defense.DefenseClock
import com.atharva.securevault.defense.DefenseManager
import com.atharva.securevault.defense.DefensePersistence
import com.atharva.securevault.defense.PersistedDefenseRecord
import com.atharva.securevault.defense.TokenBucket
import com.atharva.securevault.security.crypto.HashAlgorithm
import com.atharva.securevault.security.domain.VerificationResult
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL

/**
 * Integration tests exercising the embedded NanoHTTPD [LabServer] over local loopback HTTP
 * across 200, 400, 404, 405, and 429 rate-limited responses.
 */
class LabServerTest {

    private class FakeClock(var monoMs: Long = 10_000L) : DefenseClock {
        override fun elapsedRealtimeMs(): Long = monoMs
        override fun currentTimeMillis(): Long = 1_700_000_000_000L + monoMs
    }

    private class InMemoryPersistence : DefensePersistence {
        private var record = PersistedDefenseRecord(activeMode = DefenseMode.NONE)
        override fun load(): PersistedDefenseRecord = record
        override fun save(record: PersistedDefenseRecord) { this.record = record }
    }

    private lateinit var defenseManager: DefenseManager
    private lateinit var server: LabServer
    private var port: Int = 0

    @Before
    fun setUp() {
        port = ServerSocket(0).use { it.localPort }
        defenseManager = DefenseManager(
            persistence = InMemoryPersistence(),
            tokenBucket = TokenBucket(capacity = 100.0, refillRatePerSecond = 100.0),
            clock = FakeClock()
        )
        server = LabServer(
            port = port,
            defenseManager = defenseManager,
            verifyPin = { pin ->
                VerificationResult(
                    isSuccess = pin == "0042",
                    executionTimeNanos = 1_500_000L,
                    algorithm = HashAlgorithm.PBKDF2_HMAC_SHA256,
                    isConstantTime = true,
                    isHardwareBacked = true
                )
            }
        )
        server.start()
    }

    @After
    fun tearDown() {
        server.stop()
    }

    private fun request(method: String, path: String, body: String? = null): Pair<Int, String> {
        val conn = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 3000
        conn.readTimeout = 3000
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        conn.disconnect()
        return code to text
    }

    @Test
    fun unknownPath_returns404() {
        val (code, body) = request("POST", "/unknown", """{"pin":"0000"}""")
        assertEquals(404, code)
        assertEquals("endpoint_not_found", JSONObject(body).getString("error"))
    }

    @Test
    fun getMethod_returns405() {
        val (code, body) = request("GET", "/lab/verify")
        assertEquals(405, code)
        assertEquals("POST_required", JSONObject(body).getString("error"))
    }

    @Test
    fun malformedPin_returns400() {
        val (code, body) = request("POST", "/lab/verify", """{"pin":"12"}""")
        assertEquals(400, code)
        assertEquals("pin_must_be_4_digits", JSONObject(body).getString("error"))
    }

    @Test
    fun validAndWrongPin_returnTelemetryAndUpdateUnlockedState() {
        val (failCode, failBody) = request("POST", "/lab/verify", """{"pin":"1111"}""")
        assertEquals(200, failCode)
        val failJson = JSONObject(failBody)
        assertFalse(failJson.getBoolean("success"))
        assertEquals("PBKDF2_HMAC_SHA256", failJson.getString("algorithm"))
        assertTrue(failJson.getBoolean("constantTime"))
        assertFalse(server.vaultUnlocked.value)

        val (okCode, okBody) = request("POST", "/lab/verify", """{"pin":"0042"}""")
        assertEquals(200, okCode)
        val okJson = JSONObject(okBody)
        assertTrue(okJson.getBoolean("success"))
        assertEquals(2, okJson.getInt("attempt"))
        assertTrue(server.vaultUnlocked.value)
    }

    @Test
    fun enterpriseLockout_returnsHttp429WithRetryAfterHeader() {
        server.setDefenseMode(DefenseMode.ENTERPRISE_TOKEN_BUCKET)

        // Pre-seed 6 failed attempts directly into DefenseManager to trigger Tier 2 lockout without sleep
        repeat(6) {
            defenseManager.recordAttemptResult(false, DefenseMode.ENTERPRISE_TOKEN_BUCKET)
        }

        val conn = URL("http://127.0.0.1:$port/lab/verify").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.outputStream.use { it.write("""{"pin":"0042"}""".toByteArray(Charsets.UTF_8)) }

        assertEquals(429, conn.responseCode)
        assertNotNull("Retry-After header must be present", conn.getHeaderField("Retry-After"))
        assertEquals("TEMPORARY_LOCKOUT", conn.getHeaderField("X-RateLimit-Tier"))

        val errorJson = JSONObject(conn.errorStream.bufferedReader().use { it.readText() })
        assertEquals("rate_limit_exceeded", errorJson.getString("error"))
        assertTrue(errorJson.getLong("retryAfterSeconds") > 0L)
        conn.disconnect()
    }
}
