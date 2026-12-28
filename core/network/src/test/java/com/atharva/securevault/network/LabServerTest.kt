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
 * across verification (200/400/404/405/429) and authenticated control-plane endpoints (401/200).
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

    private class FakeControlDelegate : LabControlDelegate {
        var pin: String = "0042"
        var algorithm: HashAlgorithm = HashAlgorithm.PBKDF2_HMAC_SHA256

        override fun getActiveAlgorithm(): HashAlgorithm = algorithm
        override fun isHardwareBacked(): Boolean = true
        override fun configurePin(pin: String, algorithm: HashAlgorithm) {
            this.pin = pin
            this.algorithm = algorithm
        }
    }

    private lateinit var defenseManager: DefenseManager
    private lateinit var controlDelegate: FakeControlDelegate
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
        controlDelegate = FakeControlDelegate()
        server = LabServer(
            port = port,
            defenseManager = defenseManager,
            verifyPin = { pin ->
                VerificationResult(
                    isSuccess = pin == controlDelegate.pin,
                    executionTimeNanos = 1_500_000L,
                    algorithm = controlDelegate.algorithm,
                    isConstantTime = controlDelegate.algorithm.isHardened,
                    isHardwareBacked = true
                )
            },
            controlDelegate = controlDelegate
        )
        server.start()
    }

    @After
    fun tearDown() {
        server.stop()
    }

    private fun request(
        method: String,
        path: String,
        body: String? = null,
        headers: Map<String, String> = emptyMap()
    ): Pair<Int, String> {
        val conn = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 3000
        conn.readTimeout = 3000
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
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
    fun getMethodOnVerify_returns405() {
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
        assertEquals(1, server.blockedAttempts.value)

        val errorJson = JSONObject(conn.errorStream.bufferedReader().use { it.readText() })
        assertEquals("rate_limit_exceeded", errorJson.getString("error"))
        assertTrue(errorJson.getLong("retryAfterSeconds") > 0L)
        conn.disconnect()
    }

    @Test
    fun controlEndpoints_requireValidLabPinHeader() {
        val (unauthStatus, _) = request("GET", "/lab/status")
        assertEquals(401, unauthStatus)

        val (wrongPinConfig, _) = request(
            "POST",
            "/lab/configure",
            """{"defenseMode":"SLIDING_WINDOW"}""",
            headers = mapOf("X-Lab-Pin" to "0000")
        )
        assertEquals(401, wrongPinConfig)
    }

    @Test
    fun controlConfigureAndReset_updateServerRemotely() {
        val authHeaders = mapOf("X-Lab-Pin" to LabServer.DEFAULT_LAB_CONTROL_PIN)

        val (cfgCode, cfgBody) = request(
            "POST",
            "/lab/configure",
            """{"targetPin":"9876","algorithm":"LEGACY_SHA256","defenseMode":"ENTERPRISE_TOKEN_BUCKET","reset":true}""",
            headers = authHeaders
        )
        assertEquals(200, cfgCode)
        val cfgJson = JSONObject(cfgBody)
        assertTrue(cfgJson.getBoolean("configured"))
        assertEquals("LEGACY_SHA256", cfgJson.getString("algorithm"))
        assertEquals("ENTERPRISE_TOKEN_BUCKET", cfgJson.getString("defenseMode"))
        assertEquals("9876", controlDelegate.pin)

        // Verify newly configured PIN works
        val (verifyCode, verifyBody) = request("POST", "/lab/verify", """{"pin":"9876"}""")
        assertEquals(200, verifyCode)
        assertTrue(JSONObject(verifyBody).getBoolean("success"))

        // Remote reset clears unlocked state & attempts
        val (resetCode, resetBody) = request("POST", "/lab/reset", "{}", headers = authHeaders)
        assertEquals(200, resetCode)
        assertFalse(JSONObject(resetBody).getBoolean("vaultUnlocked"))
        assertEquals(0, server.attempts.value)
    }
}
