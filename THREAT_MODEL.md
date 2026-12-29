# Project Janus: Threat Model & Empirical Security Findings

> **Abstract:** This document formalizes the threat model, security assumptions, empirical methodology, quantified benchmarks, and architectural case studies evaluated within Project Janus — an adversarial testbed and hardened defense engine for Android authentication systems.

---

## 1. System Architecture & Trust Boundaries

```
┌────────────────────────────────────────────────────────────────────────┐
│                        UNTRUSTED ADVERSARY SPACE                       │
│  - Automated Attack Controller (Python Harness over ADB/Wi-Fi)         │
│  - Malicious Local Apps / Compromised IPC                              │
│  - Physical Attacker with intermittent device access                   │
└───────────────────────────────────┬────────────────────────────────────┘
                                    │
                         HTTP / REST API Request
                         [/lab/verify { "pin": "..." }]
                                    ▼
┌────────────────────────────────────────────────────────────────────────┐
│                        TRUST BOUNDARY: APP PROCESS                     │
│                                                                        │
│  ┌───────────────────────┐             ┌────────────────────────────┐  │
│  │     :core:network     │             │       :core:defense        │  │
│  │   Embedded NanoHTTPD  ├────────────►│  • Token Bucket Engine     │  │
│  │      Test Harness     │◄────────────┤  • Multi-Tier Lockout Store│  │
│  └───────────────────────┘  HTTP 429   │  • Timing-Invariant Gate   │  │
│                                        └─────────────┬──────────────┘  │
│                                                      │                 │
│                                                      ▼                 │
│                                        ┌────────────────────────────┐  │
│                                        │       :core:security       │  │
│                                        │  • ConstantTimeVerifier    │  │
│                                        │  • CryptoService (PBKDF2)  │  │
│                                        │  • SecurePinStore          │  │
│                                        └─────────────┬──────────────┘  │
└──────────────────────────────────────────────────────┼─────────────────┘
                                                       │
                                          Hardware Key │ Encryption
                                          (AES-256-GCM)│
                                                       ▼
┌────────────────────────────────────────────────────────────────────────┐
│                        HARDWARE TRUST BOUNDARY                         │
│  Android Keystore System (TEE / StrongBox Keymaster)                   │
│  Non-exportable master key (master_credential_key)                     │
└────────────────────────────────────────────────────────────────────────┘
```

### Trust Boundary Definitions
1. **Hardware Enclave (TEE / StrongBox Keymaster):**
   - High trust. Stores the non-exportable AES-256-GCM master key. Plaintext key material cannot be extracted even under kernel compromise.
2. **Application Process Sandbox (`:app`, `:core:defense`, `:core:security`):**
   - Medium trust. Executes rate limiting, cryptographic derivation (PBKDF2-HMAC-SHA256), and constant-time memory comparisons. Protected by Linux UID sandboxing.
3. **Local Test Harness / Network Surface (`:core:network`):**
   - Low trust. Embedded HTTP server listening on the local loopback/Wi-Fi interface (`:8080`) to enable controlled black-box adversarial probing.
4. **Adversary Space:**
   - Zero trust. Simulates a remote brute-force botnet or local automated attacker cycling candidate PINs at maximum network throughput.

---

## 2. Adversary Model & Attack Vectors

| Attack Vector | Adversary Capability | Target Component | Defense Mechanism in Project Janus |
| :--- | :--- | :--- | :--- |
| **High-Throughput Online Brute Force** | High request rate over local network or IPC | `/lab/verify` endpoint | Token-Bucket Traffic Shaper + Multi-Tier Exponential Lockout |
| **Offline Dictionary & Rainbow Tables** | Backup extraction or disk acquisition | Credential Store (`/data/data/...`) | Hardware-backed AES-256-GCM Keystore encryption + 100k iteration PBKDF2 with unique cryptographic salt |
| **Timing Side-Channel Analysis** | High-precision network or local clock probes | `PinVerifier` verification loop | Bitwise constant-time verification (`MessageDigest.isEqual`) |
| **Credential Storage Downgrade** | Exploiting migration shims or legacy prefs | Unencrypted SharedPreferences | Active purge policy on upgrade; no unsalted hash fallback; `android:allowBackup="false"` |
| **Reboot & Clock Tamper Bypass** | Power-cycling device or advancing system clock | Rate Limiter state | Synchronous `commit()` persistence with monotonic `SystemClock.elapsedRealtime()` enforcement and cross-reboot rollback detection |

---

## 3. Deliberate Lab-Only Credentials Notice

> [!IMPORTANT]
> **Lab-Only Bench Credential (`ResearchAuthenticator.kt`):**
> The hardcoded PIN `"2468"` inside `ResearchAuthenticator.kt` is a **deliberate, documented lab credential** specifically dedicated to automated attack harness calibration and developer bench testing (see `test_pin_generator.py` and `main.py`).
>
> In production security architecture, user authentication is managed exclusively through hardware-backed credentials persisted via `SecurePinStore` and verified using `PinVerifier` with biometric/PIN binding.

---

## 4. Empirical Security Findings & Quantitative Benchmarks

All online latency and throughput figures below are derived directly from the tracked CSV datasets in `Python attack controller/Attack-Controller/Results/` via `analyze_results.py` (with zero hardcoded tables or synthetic fallbacks). Each row explicitly states its provenance (`[Empirical CSV]`, `[Local CPU Benchmark]`, or `[Policy Ceiling]`).

### 4.1 Cryptographic Latency & Cost Multiplier

| Algorithm Configuration | Iteration Count | Salt | Sample Size (CSV Source) | Mean Device Latency | Mean End-to-End Roundtrip | Device Cost Multiplier |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Legacy Prototype (SHA-256)** | 1 (Single Pass) | None (Unsalted) | `n = 4,817` (`exhaustive_bruteforce_run.csv`) | **0.06 ms** | **33.88 ms** (median `25.07 ms`) | **1.0x** (Baseline) |
| **Hardened Janus (PBKDF2-HMAC-SHA256)** | 100,000 | 128-bit Cryptographic | `n = 10` unthrottled rows (`defended_tiered_lockout.csv` + `hardened_pbkdf2_sample.csv`) | **439.80 ms** | **497.60 ms** | **~7,255x Slower** |

> [!NOTE]
> The separate `n = 100` tagged run in `baseline_sha256_unprotected.csv` recorded `0.00 ms` integer-rounded device time and `59.67 ms` median (`90.06 ms` mean, due to a brief Wi-Fi jitter burst) network roundtrip.

![Cryptographic Latency Comparison](Python%20attack%20controller/Attack-Controller/Results/plots/latency_comparison.png)

### 4.2 Four-Digit PIN Space (10,000 Combinations) Exhaustion Analysis

| Defense Tier Configuration | Provenance | Measured / Enforced Rate | Time to Exhaust 10,000 PIN Space | Practical Risk Level |
| :--- | :--- | :--- | :--- | :--- |
| **Offline Unprotected SHA-256** (Extracted Database) | `[Local CPU Benchmark]` (single-thread Python `hashlib.sha256`) | `~1.4M hashes/sec` (native C/GPU orders of magnitude faster) | **~7 ms** (single-thread Python) | **CRITICAL** (Instant Compromise) |
| **Online SHA-256 (No Defense)** | `[Empirical CSV]` (`exhaustive_bruteforce_run.csv`: 4,817 req in 166.0 s) | **29.02 req/s** | **5.74 minutes** (extrapolated from `n = 4,817`) | **HIGH** (Trivial Network Attack) |
| **Online Hardened PBKDF2 (No Rate Limit)** | `[Empirical CSV]` (`defended_tiered_lockout.csv` + `hardened_pbkdf2_sample.csv`, `n = 10`) | **2.01 req/s** (`497.60 ms` mean roundtrip) | **1.38 hours** (extrapolated from `n = 10`) | **MEDIUM** (Feasible Overnight) |
| **Sliding Window Rate Limiter** (`5 req / 10s`) | `[Policy Ceiling]` (`DefenseManager.kt` deterministic cap) | **0.50 req/s** (max ceiling) | **5.56 hours** (deterministic minimum) | **LOW** (Sustained Throttling) |
| **Project Janus Enterprise Multi-Tier Engine** | `[Empirical CSV + Policy]` (`defended_tiered_lockout.csv` + `DefenseManager.kt`) | **0 req/s after attempt 10** (HTTP 429 `PERMANENT_LOCKOUT`) | **BLOCKED** (86,400s / 24h critical lockdown at 10 failures) | **NEGLIGIBLE** (Persistent Lockout) |

![Keyspace Exhaustion Projections](Python%20attack%20controller/Attack-Controller/Results/plots/keyspace_exhaustion.png)

### 4.3 Multi-Tier Defense Escalation Engine

When an adversary initiates a brute-force attack, the defense engine progresses through four deterministic mitigation tiers:

```
Attempts 1-3   ──► Tier 0 (NORMAL): Standard PBKDF2 processing (~440ms), 0ms penalty
Attempts 4-5   ──► Tier 1 (THROTTLED): +1,500ms artificial delay injected per attempt
Attempts 6-9   ──► Tier 2 (TEMPORARY LOCKOUT): HTTP 429 exponential backoff (30s → 60s → 120s → 300s)
Attempt 10+    ──► Tier 3 (PERMANENT LOCKOUT): HTTP 429 with 86,400s (24h) critical lockdown / lab reset
```

![Multi-Tier Escalation](Python%20attack%20controller/Attack-Controller/Results/plots/progressive_lockout_steep.png)

---

## 5. Security Case Study: The Backward-Compatibility Migration Trap

During architectural review of the migration shim in `SecurePinStore.kt`, an insidious real-world vulnerability was uncovered and eradicated:

### The Vulnerability
To maintain backward compatibility with legacy prototype releases, `SecurePinStore.savePin()` initially contained:
```kotlin
// VULNERABLE CODE:
legacyPrefs.edit()
    .putString(LEGACY_VERIFIER_KEY, cryptoService.toHex(cryptoService.hashSha256(pin)))
    .apply()
```
Even when the user selected `PBKDF2_HMAC_SHA256` with hardware Keystore encryption, this shim executed unconditionally — quietly writing an **unsalted, single-iteration SHA-256 hash** into standard unencrypted `SharedPreferences` (`secure_vault_lab.xml`).

An attacker with read access (via ADB backup, physical storage dump, or root inspection) could bypass the hardware Keystore entirely by cracking the unsalted SHA-256 hash in less than 2 milliseconds.

### The Remediation
The migration logic was redesigned to adhere to a **Zero-Persistence Legacy Policy**:
1. When configuring `PBKDF2_HMAC_SHA256`, the store explicitly calls:
   ```kotlin
   legacyPrefs.edit().remove(LEGACY_VERIFIER_KEY).apply()
   ```
2. Unsalted hashes are only ever persisted if the user explicitly switches the testbed into legacy research simulation mode.
3. Upgrading automatically purges all legacy unencrypted preferences from disk.

---

## 6. Limitations & Future Work

1. **Argon2id Memory-Hard KDF:** While PBKDF2-HMAC-SHA256 provides robust protection against CPU attacks, memory-hard functions like Argon2id provide superior resistance against FPGA and ASIC adversaries. Future work can integrate Argon2id via Android NDK C++.
2. **Master Passphrase & Dual-Layer KEK Binding in `prod`:** While `BiometricCryptoManager` already enforces hardware-bound Class 3 biometric `CryptoObject` unlock and `VaultCryptoEngine` uses Keystore-backed envelope encryption, expanding `prod` beyond a 4-digit PIN to an optional full master passphrase with dual-layer HKDF binding (Keystore + user secret) would further harden offline extraction resilience.
3. **Distributed IP Attack Shaping:** The current token bucket enforces a global device-wide budget. In multi-client network deployments, per-client-IP buckets, client reputation scores, and device attestation (Play Integrity API) should augment global rate limiting.
