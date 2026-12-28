package com.atharva.securevault.network

import android.content.Context
import com.atharva.securevault.DefenseMode
import com.atharva.securevault.authentication.PinAuthenticator
import com.atharva.securevault.defense.DefenseManager
import com.atharva.securevault.security.LabPinStore
import com.atharva.securevault.security.crypto.HashAlgorithm
import com.atharva.securevault.security.domain.VerificationResult
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

data class LabRequestEvent(
    val timestampMs: Long,
    val candidatePin: String,
    val httpStatus: Int,
    val isSuccess: Boolean,
    val responseTimeMs: Long,
    val tierName: String,
    val algorithmName: String
)

/**
 * Control-plane delegate allowing authenticated lab clients to inspect and reconfigure
 * KDF algorithm and target PIN between automated benchmark runs.
 */
interface LabControlDelegate {
    fun getActiveAlgorithm(): HashAlgorithm
    fun isHardwareBacked(): Boolean
    fun configurePin(pin: String, algorithm: HashAlgorithm)
}

private class AndroidLabControlDelegate(context: Context) : LabControlDelegate {
    private val pinStore = LabPinStore(context)

    override fun getActiveAlgorithm(): HashAlgorithm = pinStore.getActiveAlgorithm()
    override fun isHardwareBacked(): Boolean = pinStore.isHardwareProtected()
    override fun configurePin(pin: String, algorithm: HashAlgorithm) {
        pinStore.savePin(pin, algorithm, persistPlaintextForLab = true)
    }
}

/**
 * Embedded research verification daemon running within the Android 'lab' flavor on port 8080.
 *
 * Public target endpoint:
 * - POST /lab/verify { "pin": "0000" }
 *
 * Authenticated lab automation control endpoints (require header `X-Lab-Pin: 2468`):
 * - GET  /lab/status
 * - POST /lab/configure { "targetPin": "0042", "algorithm": "PBKDF2_HMAC_SHA256", "defenseMode": "ENTERPRISE_TOKEN_BUCKET", "reset": true }
 * - POST /lab/reset
 */
class LabServer(
    port: Int = 8080,
    val defenseManager: DefenseManager,
    private val verifyPin: (String) -> VerificationResult,
    private val controlDelegate: LabControlDelegate? = null,
    private val labControlPin: String = DEFAULT_LAB_CONTROL_PIN
) : NanoHTTPD(port) {

    companion object {
        const val HEADER_LAB_PIN = "x-lab-pin"
        const val DEFAULT_LAB_CONTROL_PIN = "2468"
        private const val MAX_RECENT_EVENTS = 15
    }

    constructor(
        context: Context,
        port: Int = 8080,
        defenseManager: DefenseManager = DefenseManager(context)
    ) : this(
        port = port,
        defenseManager = defenseManager,
        verifyPin = PinAuthenticator(context)::verifyWithTelemetry,
        controlDelegate = AndroidLabControlDelegate(context)
    )

    private val attemptCounter = AtomicInteger(0)
    private val blockedCounter = AtomicInteger(0)

    private val _attempts = MutableStateFlow(0)
    val attempts: StateFlow<Int> = _attempts.asStateFlow()

    private val _blockedAttempts = MutableStateFlow(0)
    val blockedAttempts: StateFlow<Int> = _blockedAttempts.asStateFlow()

    private val eventLock = Any()
    private val _recentEvents = MutableStateFlow<List<LabRequestEvent>>(emptyList())
    val recentEvents: StateFlow<List<LabRequestEvent>> = _recentEvents.asStateFlow()

    private val _vaultUnlocked = MutableStateFlow(false)
    val vaultUnlocked: StateFlow<Boolean> = _vaultUnlocked.asStateFlow()

    private val _successfulAttempt = MutableStateFlow(0)
    val successfulAttempt: StateFlow<Int> = _successfulAttempt.asStateFlow()

    private val _lastResponseTime = MutableStateFlow(0L)
    val lastResponseTime: StateFlow<Long> = _lastResponseTime.asStateFlow()

    private val _experimentStartTime = MutableStateFlow<Long?>(null)
    val experimentStartTime: StateFlow<Long?> = _experimentStartTime.asStateFlow()

    val defenseMode: StateFlow<DefenseMode> = defenseManager.defenseMode

    fun setDefenseMode(mode: DefenseMode) {
        defenseManager.setDefenseMode(mode)
    }

    fun resetAttempts() {
        attemptCounter.set(0)
        blockedCounter.set(0)
        _attempts.value = 0
        _blockedAttempts.value = 0
        _vaultUnlocked.value = false
        _successfulAttempt.value = 0
        _lastResponseTime.value = 0
        _experimentStartTime.value = null
        synchronized(eventLock) {
            _recentEvents.value = emptyList()
        }
        defenseManager.resetDefenseState()
    }

    private fun recordEvent(event: LabRequestEvent) {
        synchronized(eventLock) {
            _recentEvents.value = (listOf(event) + _recentEvents.value).take(MAX_RECENT_EVENTS)
        }
    }

    override fun serve(session: IHTTPSession): Response {
        return when (session.uri) {
            "/lab/verify" -> handleVerify(session)
            "/lab/status" -> handleStatus(session)
            "/lab/configure" -> handleConfigure(session)
            "/lab/reset" -> handleReset(session)
            else -> jsonResponse(Response.Status.NOT_FOUND, """{"error":"endpoint_not_found"}""")
        }
    }

    private fun isAuthorizedControlRequest(session: IHTTPSession): Boolean {
        val provided = session.headers[HEADER_LAB_PIN]
            ?: session.headers.entries.firstOrNull { it.key.equals(HEADER_LAB_PIN, ignoreCase = true) }?.value
        return provided == labControlPin
    }

    private fun handleStatus(session: IHTTPSession): Response {
        if (session.method != Method.GET) {
            return jsonResponse(Response.Status.METHOD_NOT_ALLOWED, """{"error":"GET_required"}""")
        }
        if (!isAuthorizedControlRequest(session)) {
            return jsonResponse(Response.Status.UNAUTHORIZED, """{"error":"unauthorized_lab_control"}""")
        }
        return jsonResponse(Response.Status.OK, buildStatusJson().toString())
    }

    private fun handleReset(session: IHTTPSession): Response {
        if (session.method != Method.POST) {
            return jsonResponse(Response.Status.METHOD_NOT_ALLOWED, """{"error":"POST_required"}""")
        }
        if (!isAuthorizedControlRequest(session)) {
            return jsonResponse(Response.Status.UNAUTHORIZED, """{"error":"unauthorized_lab_control"}""")
        }
        resetAttempts()
        return jsonResponse(Response.Status.OK, buildStatusJson().put("reset", true).toString())
    }

    private fun handleConfigure(session: IHTTPSession): Response {
        if (session.method != Method.POST) {
            return jsonResponse(Response.Status.METHOD_NOT_ALLOWED, """{"error":"POST_required"}""")
        }
        if (!isAuthorizedControlRequest(session)) {
            return jsonResponse(Response.Status.UNAUTHORIZED, """{"error":"unauthorized_lab_control"}""")
        }

        return try {
            val files = HashMap<String, String>()
            session.parseBody(files)
            val body = files["postData"] ?: "{}"
            val json = JSONObject(body)

            if (json.has("defenseMode")) {
                val modeName = json.getString("defenseMode")
                val parsedMode = runCatching { DefenseMode.valueOf(modeName) }.getOrNull()
                    ?: return jsonResponse(Response.Status.BAD_REQUEST, """{"error":"invalid_defense_mode"}""")
                setDefenseMode(parsedMode)
            }

            val requestedPin = json.optString("targetPin", "")
            val requestedAlgoName = json.optString("algorithm", "")

            if (requestedPin.isNotEmpty() || requestedAlgoName.isNotEmpty()) {
                val delegate = controlDelegate
                    ?: return jsonResponse(Response.Status.BAD_REQUEST, """{"error":"control_delegate_unavailable"}""")

                val algorithm = if (requestedAlgoName.isNotEmpty()) {
                    runCatching { HashAlgorithm.valueOf(requestedAlgoName) }.getOrNull()
                        ?: return jsonResponse(Response.Status.BAD_REQUEST, """{"error":"invalid_algorithm"}""")
                } else {
                    delegate.getActiveAlgorithm()
                }

                val pinToApply = requestedPin.ifEmpty { "1234" }
                if (!pinToApply.matches(Regex("\\d{4}"))) {
                    return jsonResponse(Response.Status.BAD_REQUEST, """{"error":"pin_must_be_4_digits"}""")
                }
                delegate.configurePin(pinToApply, algorithm)
            }

            if (json.optBoolean("reset", true)) {
                resetAttempts()
            }

            jsonResponse(Response.Status.OK, buildStatusJson().put("configured", true).toString())
        } catch (e: Exception) {
            jsonResponse(Response.Status.BAD_REQUEST, """{"error":"invalid_configure_request"}""")
        }
    }

    private fun handleVerify(session: IHTTPSession): Response {
        if (session.method != Method.POST) {
            return jsonResponse(Response.Status.METHOD_NOT_ALLOWED, """{"error":"POST_required"}""")
        }

        return try {
            val files = HashMap<String, String>()
            session.parseBody(files)
            val body = files["postData"] ?: ""
            val json = JSONObject(body)
            val pin = json.optString("pin", "")

            if (!pin.matches(Regex("\\d{4}"))) {
                return jsonResponse(Response.Status.BAD_REQUEST, """{"error":"pin_must_be_4_digits"}""")
            }

            // Phase 2 Defense Evaluation (Token Bucket & Persistent Lockout Check)
            val activeMode = defenseMode.value
            val defenseCheck = defenseManager.evaluateBeforeVerification(activeMode)
            if (!defenseCheck.isAllowed) {
                _blockedAttempts.value = blockedCounter.incrementAndGet()
                recordEvent(
                    LabRequestEvent(
                        timestampMs = System.currentTimeMillis(),
                        candidatePin = pin,
                        httpStatus = 429,
                        isSuccess = false,
                        responseTimeMs = 0L,
                        tierName = defenseCheck.tier.name,
                        algorithmName = controlDelegate?.getActiveAlgorithm()?.name ?: "RATE_LIMIT"
                    )
                )
                val errorJson = JSONObject().apply {
                    put("error", "rate_limit_exceeded")
                    put("tier", defenseCheck.tier.name)
                    put("failedAttempts", defenseCheck.failedAttempts)
                    put("retryAfterSeconds", defenseCheck.retryAfterSeconds ?: 1)
                    put("remainingLockoutSeconds", defenseCheck.remainingLockoutSeconds)
                    put("remainingTokens", defenseCheck.remainingTokens)
                    put("reason", defenseCheck.reason ?: "Defensive rate limit triggered")
                }
                return newFixedLengthResponse(
                    Response.Status.TOO_MANY_REQUESTS,
                    "application/json",
                    errorJson.toString()
                ).apply {
                    addHeader("Retry-After", (defenseCheck.retryAfterSeconds ?: 1).toString())
                    addHeader("X-RateLimit-Tier", defenseCheck.tier.name)
                }
            }

            // Inject progressive artificial latency if Tier 1 (Throttled)
            if (defenseCheck.penaltyDelayMs > 0) {
                try {
                    Thread.sleep(defenseCheck.penaltyDelayMs)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }

            val attempt = attemptCounter.incrementAndGet()
            _attempts.value = attempt
            if (attempt == 1) {
                _experimentStartTime.value = System.currentTimeMillis()
            }

            val telemetry = verifyPin(pin)
            val success = telemetry.isSuccess

            val outcomeState = defenseManager.recordAttemptResult(success, activeMode)

            if (success) {
                _vaultUnlocked.value = true
                _successfulAttempt.value = attempt
            }

            val responseTimeMs = telemetry.executionTimeMs.toLong() + defenseCheck.penaltyDelayMs
            _lastResponseTime.value = responseTimeMs

            recordEvent(
                LabRequestEvent(
                    timestampMs = System.currentTimeMillis(),
                    candidatePin = pin,
                    httpStatus = 200,
                    isSuccess = success,
                    responseTimeMs = responseTimeMs,
                    tierName = outcomeState.tier.name,
                    algorithmName = telemetry.algorithm.name
                )
            )

            val response = JSONObject().apply {
                put("success", success)
                put("attempt", attempt)
                put("responseTimeMs", responseTimeMs)
                put("executionTimeNanos", telemetry.executionTimeNanos)
                put("algorithm", telemetry.algorithm.name)
                put("constantTime", telemetry.isConstantTime)
                put("hardwareBacked", telemetry.isHardwareBacked)
                put("defenseTier", outcomeState.tier.name)
                put("failedAttempts", outcomeState.failedAttempts)
                put("penaltyDelayMs", defenseCheck.penaltyDelayMs)
                put("remainingTokens", outcomeState.remainingTokens)
            }

            jsonResponse(Response.Status.OK, response.toString())
        } catch (e: Exception) {
            jsonResponse(Response.Status.BAD_REQUEST, """{"error":"invalid_request"}""")
        }
    }

    private fun buildStatusJson(): JSONObject {
        val state = defenseManager.refreshState()
        return JSONObject().apply {
            put("defenseMode", defenseMode.value.name)
            put("algorithm", controlDelegate?.getActiveAlgorithm()?.name ?: "UNKNOWN")
            put("hardwareBacked", controlDelegate?.isHardwareBacked() ?: false)
            put("tier", state.tier.name)
            put("failedAttempts", state.failedAttempts)
            put("remainingLockoutSeconds", state.remainingLockoutSeconds)
            put("remainingTokens", state.remainingTokens)
            put("totalRequests", _attempts.value)
            put("blockedRequests", _blockedAttempts.value)
            put("vaultUnlocked", _vaultUnlocked.value)
        }
    }

    private fun jsonResponse(status: Response.Status, body: String): Response {
        return newFixedLengthResponse(status, "application/json", body)
    }
}
