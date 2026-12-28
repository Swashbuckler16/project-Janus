# Project Janus / SecureVault 🏛️

> **Zero-Knowledge Android Secrets Vault & Dual-Flavor Mobile Authentication Security Testbed**

[![CI/CD](https://github.com/Swashbuckler16/project-Janus/actions/workflows/ci.yml/badge.svg)](https://github.com/Swashbuckler16/project-Janus/actions/workflows/ci.yml)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Android-green.svg)](https://developer.android.com)
[![Architecture](https://img.shields.io/badge/Architecture-5--Module%20%7C%20prod%20%26%20lab%20Flavors-orange.svg)](#multi-module--product-flavor-architecture)
[![Threat Model](https://img.shields.io/badge/Security-Threat%20Model%20%26%20Benchmarks-red.svg)](THREAT_MODEL.md)
[![Language](https://img.shields.io/badge/Language-Kotlin%202.2%20%7C%20Python%203-blue.svg)](https://kotlinlang.org)
[![UI](https://img.shields.io/badge/UI-Jetpack%20Compose%20M3-purple.svg)](https://developer.android.com/jetpack/compose)

---

## Overview

Named after **Janus**—the Roman god of doors and gates with two faces—this repository ships two cleanly isolated Android build variants from a single 5-module Gradle codebase:

1. **`prod` Flavor (`SecureVault` — `com.atharva.securevault`):** A strictly offline, zero-knowledge Android vault with **zero `INTERNET` permission**, hardware-backed Keystore envelope encryption (AES-256-GCM + AAD), Class 3 biometric `CryptoObject` unlock, monotonic tamper-resistant lockouts, `FLAG_SECURE`, background auto-lock, and an R8-shrunk **2.05 MB** release APK.
2. **`lab` Flavor (`Project Janus Lab` — `com.atharva.securevault.lab`):** An installable side-by-side security research testbed that embeds `:core:network` (NanoHTTPD on `:8080`), a Security Lab configuration console, and real-time compromise detection—paired with a Python adversarial benchmark & PDF forensic audit suite.

---

## Product Flavor Isolation (`prod` vs `lab`)

| Capability | `prod` (`SecureVault`) | `lab` (`Project Janus Lab`) |
| :--- | :--- | :--- |
| **Application ID** | `com.atharva.securevault` | `com.atharva.securevault.lab` |
| **`INTERNET` Permission** | **None** (strictly offline) | Scoped via `src/lab/AndroidManifest.xml` |
| **`:core:network` (NanoHTTPD)** | **Not compiled in** | Included via `labImplementation` |
| **Lab Passkey (`2468`) & Lab UI** | **Not compiled in** | Compiled in `src/lab` only |
| **PIN Storage Mode** | Strictly one-way salted PBKDF2 | Opt-in target display for lab bench |
| **First Launch Flow** | Mandatory Create & Confirm PIN | Auto-seeds lab bench PIN (`1234`) |
| **Release Build Optimization** | R8 code + resource shrinking (`~2.05 MB`) | R8 with NanoHTTPD keep rules |

---

## Multi-Module & Product-Flavor Architecture

```mermaid
graph TD
    AppProd[":app (prod flavor)<br/>Offline Vault UI, ViewModels, Navigation, Biometrics"]
    AppLab[":app (lab flavor)<br/>+ Security Lab UI, Compromise Report"]
    CoreVault[":core:vault<br/>Envelope Encryption (KEK/DEK + AAD),<br/>Zero-Knowledge SQLite, PasswordGenerator"]
    CoreSec[":core:security<br/>KeyStoreManager, BiometricCryptoManager,<br/>CryptoService (PBKDF2/SHA-256), SecurePinStore"]
    CoreDef[":core:defense<br/>Thread-Safe DefenseManager, TokenBucket,<br/>Monotonic Clock Lockout, Sliding Window"]
    CoreNet[":core:network (labImplementation only)<br/>Embedded NanoHTTPD :8080 + HTTP 429"]

    AppProd --> CoreVault
    AppProd --> CoreSec
    AppProd --> CoreDef

    AppLab --> CoreVault
    AppLab --> CoreSec
    AppLab --> CoreDef
    AppLab --> CoreNet

    CoreVault --> CoreSec
    CoreNet --> CoreDef
    CoreNet --> CoreSec
```

---

## Core Security & Engineering Highlights

### 1. Zero-Knowledge Vault with Envelope Encryption (`:core:vault`)
- **KEK / DEK Hierarchy:** Hardware-backed Android Keystore AES-256-GCM Key Encryption Key (`project_janus_master_key`) wraps a random 256-bit Data Encryption Key (DEK).
- **Per-Record Authenticated Encryption + AAD:** Every item across **5 rich categories** (**Logins**, **Payment Cards** with Visa/Mastercard/Amex/Discover/RuPay & ISO 7812 Luhn validation, **Identities**, **Developer API Keys**, and **Secure Notes**) is encrypted with a fresh 96-bit IV and **AAD bound to `recordId|category|v1`**—preventing ciphertext-swapping across SQLite rows.
- **Power-User Vault Capabilities:** Automatic **Password History** (archives previous passwords on update), dual **16-char Random + Diceware Passphrase Generator**, Favorites pinning, Tags, Sorting, and a **30-day encrypted Soft-Delete Trash Bin**.
- **Android System `AutofillService` & Live 2FA Authenticator Hub:** Full `AutofillService` (`API 26+`) with `AssistStructure` domain/package matching gated behind PIN/Biometric unlock, plus a dedicated **2FA Authenticator Hub** supporting live RFC 6238 TOTP codes and **`otpauth://totp/...` URIs** (`SHA1`/`SHA256`/`SHA512`, 6/8 digits).
- **Portable Backups & Migration (Zero Storage Permissions):** Passphrase-encrypted `.janusvault` export/import (**210k PBKDF2-HMAC-SHA256** + AES-256-GCM + header-bound AAD) and an RFC 4180 **Chrome / Bitwarden CSV Importer** via Android Storage Access Framework.
- **Tamper-Evident Security Audit Timeline & Emergency Wipe:** Records auth/lockout/vault events in a **SHA-256 hash-chained log** with live integrity verification (`SHA-256 Verified ✓`), paired with an offline Vault Health Score, opt-in **Self-Destruct on Tier 3 Lockout**, and active DEK + clipboard wiping on configurable `0s / 30s / 1m / 5m` background auto-lock.

### 2. Hardware-Bound Biometric `CryptoObject` (`:core:security`)
- `BiometricCryptoManager` creates a dedicated Keystore AES-256-GCM key with `setUserAuthenticationRequired(true)`, `AUTH_BIOMETRIC_STRONG` (Class 3 per-use hardware auth), and `setInvalidatedByBiometricEnrollment(true)`.
- Every biometric unlock cryptographically decrypts a stored 256-bit verification token through the hardware-authorized `Cipher` and checks its SHA-256 digest in constant time (`MessageDigest.isEqual`), resisting UI-callback hooking and automatically invalidating on new biometric enrollment.

### 3. Tamper-Resistant Multi-Tier Defense Engine (`:core:defense`)
- **Thread-Safe Traffic Shaping & Rate Limiting:** Synchronized `DefenseManager` supporting `ENTERPRISE_TOKEN_BUCKET` (5-token burst, 0.5 tokens/s refill), true `ArrayDeque` `SLIDING_WINDOW` (5 req / 10s), and `NONE` (research baseline).
- **Monotonic Clock + Reboot Rollback Detection:** Lockout deadlines are enforced against `SystemClock.elapsedRealtime()` (immune to advancing wall-clock time) with synchronous `commit()` persistence and cross-reboot wall-clock rollback detection.
- **Progressive Escalation Tiers:**
  - **Tier 0 (0–3 failures):** Normal PBKDF2 verification (~440ms on hardware), 0ms artificial delay.
  - **Tier 1 (4–5 failures):** `+1,500ms` progressive throttle delay.
  - **Tier 2 (6–9 failures):** Exponential hard lockout (`30s → 60s → 120s → 300s`) with HTTP `429` + `Retry-After`.
  - **Tier 3 (10+ failures):** Critical 24-hour (`86,400s`) lockdown.

### 4. Android Lifecycle & Privacy Hygiene (`:app`)
- `WindowManager.LayoutParams.FLAG_SECURE` prevents screenshots, screen recording, and recents-switcher thumbnail leaks.
- `android:allowBackup="false"` with explicit backup/device-transfer exclusion rules.
- `SecureClipboardManager` marks copied secrets with `ClipDescription.EXTRA_IS_SENSITIVE` (Android 13+) and auto-clears the clipboard after 30 seconds.
- Unidirectional Data Flow (UDF) with `ViewModel`s, Jetpack Navigation Compose, off-main-thread crypto coroutines (`Dispatchers.Default`/`IO`), and edge-to-edge Material 3 UI.

---

## Repository Structure

```text
├── app/
│   ├── src/main/                       # Shared offline vault app (ViewModels, Navigation, UI, Session, Biometrics)
│   ├── src/prod/                       # Production flavor (NoOpLabBridge, zero network/lab code)
│   ├── src/lab/                        # Lab flavor (ActiveLabBridge, LabScreens, ResearchAuthenticator, INTERNET)
│   └── src/test/                       # LockViewModelTest, PinSetupViewModelTest, VaultSessionManagerTest
├── core/
│   ├── security/                       # KeyStoreManager, BiometricCryptoManager, CryptoService, SecurePinStore, PinVerifier
│   ├── defense/                        # DefenseManager, TokenBucket, DefenseClock, DefensePersistence, LockoutTier
│   ├── vault/                          # VaultCryptoEngine, EncryptedVaultRepository, SqliteVaultRecordStore, PasswordGenerator
│   └── network/                        # LabServer (NanoHTTPD :8080) + LabServerTest (HTTP 200/400/404/405/429)
├── Python attack controller/
│   └── Attack-Controller/
│       ├── main.py                     # Automated PIN enumerator with HTTP 429 cooldown handling & --pdf flag
│       ├── analyze_results.py          # Benchmark charts & statistical summary suite
│       ├── generate_attack_report.py   # ReportLab forensic PDF audit generator
│       ├── test_pin_generator.py       # PIN keyspace unit tests
│       ├── test_attack_controller.py   # Mock HTTP 200 / 429 integration tests
│       ├── requirements.txt            # Python visualization & PDF dependencies
│       └── Results/                    # Empirical CSV datasets, plots & sample PDF audit reports
├── .github/workflows/ci.yml            # Multi-module tests, prodDebug/labDebug/prodRelease R8 builds & Python tests
├── THREAT_MODEL.md                     # Formal threat model, trust boundaries & empirical findings
└── LICENSE                             # GNU General Public License v3.0
```

---

## Build, Test & Benchmark Guide

### 1. Run the Complete Automated Test Suite

```bash
# Android: run unit tests across all 5 modules & both product flavors
./gradlew :core:security:testDebugUnitTest \
          :core:defense:testDebugUnitTest \
          :core:vault:testDebugUnitTest \
          :core:network:testDebugUnitTest \
          :app:testProdDebugUnitTest \
          :app:testLabDebugUnitTest

# Python: run attack harness unit & mock-server tests
cd "Python attack controller/Attack-Controller"
python -m unittest discover -p "test_*.py" -v
```

### 2. Build & Install APKs (`prod` vs `lab`)

```bash
# Install the offline production vault (SecureVault)
./gradlew :app:installProdDebug

# Build the R8-minified production release APK (~2.05 MB)
./gradlew :app:assembleProdRelease

# Install the adversarial research testbed side-by-side (Project Janus Lab)
./gradlew :app:installLabDebug
```

### 3. Run Adversarial Benchmarks & Timing Analysis (`lab` Flavor Only)

1. Launch **Project Janus Lab**, tap **Security Lab**, and enter lab bench passkey `2468` to view the **Live Attack Monitor** (auto-detected local IPv4, live Token Bucket gauge, HTTP 429 block counters, and real-time probe feed).
2. Connect over local Wi-Fi or `adb forward tcp:8080 tcp:8080` and run any attack mode from the Python controller:

```bash
cd "Python attack controller/Attack-Controller"
pip install -r requirements.txt

# 1. One-command automated 4-scenario benchmark suite (auto-configures device via X-Lab-Pin)
python run_benchmark_suite.py --ip 127.0.0.1 --port 8080 --pdf

# 2. Smart frequency-ranked dictionary attack (Top leaked PINs + birth years)
python main.py --ip 127.0.0.1 --port 8080 --strategy dictionary --max-attempts 50 --pdf

# 3. Multi-threaded concurrent burst flood stress test (TokenBucket verification)
python main.py --ip 127.0.0.1 --port 8080 --strategy concurrent --workers 8 --start 0 --end 19

# 4. Dudect / Welch's t-test timing side-channel evaluation (Legacy SHA-256 vs PBKDF2)
python timing_attack.py --ip 127.0.0.1 --port 8080 --compare-modes --plot
```

---

## Security Case Study: Zero-Persistence Legacy Policy

During an architectural audit of [SecurePinStore.kt](core/security/src/main/java/com/atharva/securevault/security/storage/SecurePinStore.kt), an unconditional migration shim was caught writing an unsalted single-pass SHA-256 hash into unencrypted `SharedPreferences` even when PBKDF2 + Keystore AES-256-GCM was active—allowing instant offline cracking (< 2 ms) via backup or disk access.

The fix enforces a **Zero-Persistence Legacy Policy** (verified by [SecurePinStoreTest.kt](core/security/src/test/java/com/atharva/securevault/security/SecurePinStoreTest.kt)): saving under `PBKDF2_HMAC_SHA256` stores a strictly one-way salted hash in `prod`, actively purges any legacy unsalted hash from disk, and pairs with `android:allowBackup="false"`. See [THREAT_MODEL.md](THREAT_MODEL.md) for the complete threat analysis and empirical results.

---

## Research Disclaimer & License

The `lab` flavor and Python Attack Controller are built strictly for **academic and authorized security research**. Do not run offensive tooling against targets without explicit permission.

### License

Copyright (C) 2026 **Atharva Ghag (SwashBuckler16)**

This program is free software: you can redistribute it and/or modify it under the terms of the **GNU General Public License** as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.

This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the [GNU General Public License v3.0](LICENSE) for full details.
