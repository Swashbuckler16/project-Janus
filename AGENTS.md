# AGENTS.md — Project Janus / SecureVault

This file is read automatically by agentic coding tools (Google Antigravity, Claude Code,
Cursor, Codex) at the start of a session. It exists so an agent can act correctly on this
repo without re-discovering architecture, conventions, and known issues from scratch.

## What this project actually is

Two things live in one repo, and an agent should not blur them:

1. **`prod` flavor — "SecureVault."** An offline, zero-knowledge Android password vault.
   No `INTERNET` permission, no attack-surface code compiled in. This is the
   "deliverable app" half.
2. **`lab` flavor — "Project Janus Lab."** A security-research testbed: the same vault
   app plus an embedded HTTP server (`:core:network`, NanoHTTPD on `:8080`) that a
   separate Python attack harness (`Python attack controller/Attack-Controller/`) brute-
   forces, to empirically measure how well the defense engine (`:core:defense`) resists
   PIN brute force.

The `lab` flavor's entire reason to exist is to generate real measurements for
`THREAT_MODEL.md`. When working on `lab`-only code, the goal is always "produce a number
backed by a real logged attempt," not "look plausible."

**Do not add features to either half that don't serve one of these two purposes.** This
project has a documented history of scope creep (autofill, TOTP, CSV import, backups,
etc. were all added to the vault after the original brief, which was just "simulate and
defend against 4-digit PIN brute force"). If asked to add a new feature, prefer deepening
the brute-force/defense/measurement story over adding more vault functionality.

## Module map

```
app/src/main/   shared vault UI, ViewModels, navigation, session/biometric glue
app/src/prod/   prod-only: NoOpLabBridge, zero network code, zero lab PIN
app/src/lab/    lab-only: ActiveLabBridge, LabScreens, ResearchAuthenticator, INTERNET perm
core/security/  KeyStoreManager, BiometricCryptoManager, CryptoService (PBKDF2/SHA-256),
                SecurePinStore, PinVerifier — the hardware-backed crypto layer
core/defense/   DefenseManager, TokenBucket, DefenseClock, DefensePersistence, LockoutTier —
                rate limiting / lockout engine, consumed by both flavors
core/vault/     VaultCryptoEngine (KEK/DEK envelope encryption), EncryptedVaultRepository,
                SqliteVaultRecordStore, PasswordGenerator, SecurityAuditLog (hash chain)
core/network/   LabServer (NanoHTTPD :8080) — labImplementation ONLY, never in prod
Python attack controller/Attack-Controller/
                main.py (attacker), analyze_results.py (charts), timing_attack.py
                (Welch's t-test side-channel eval), generate_attack_report.py (PDF),
                Results/ (empirical CSVs + plots — treat as real data, see below)
THREAT_MODEL.md formal threat model + the empirical findings that Results/ must back up
```

## Build & test commands

```bash
# Unit tests across all modules + both flavors
./gradlew :core:security:testDebugUnitTest :core:defense:testDebugUnitTest \
          :core:vault:testDebugUnitTest :core:network:testDebugUnitTest \
          :app:testProdDebugUnitTest :app:testLabDebugUnitTest

# Install either flavor
./gradlew :app:installProdDebug   # offline vault, no network code
./gradlew :app:installLabDebug    # vault + embedded lab server

# R8-minified prod release
./gradlew :app:assembleProdRelease

# Python attacker/analysis suite
cd "Python attack controller/Attack-Controller"
pip install -r requirements.txt
python -m unittest discover -p "test_*.py" -v
```

## Hard security rules (do not regress these)

These were real bugs found and fixed during development. An agent must not reintroduce
them, including via a "backward compatibility" or "migration" shim — that was the exact
shape of the original bug.

- **Zero-Persistence Legacy Policy** (`SecurePinStore.kt`): an unsalted SHA-256 copy of
  the PIN may be written to legacy `SharedPreferences` **only** when `LEGACY_SHA256` is
  explicitly the active algorithm. Switching to `PBKDF2_HMAC_SHA256` must actively purge
  any existing legacy hash, not just stop writing new ones. See `THREAT_MODEL.md` §5 for
  the full case study before touching this file.
- `:core:network` must never be referenced by anything compiled into the `prod` flavor.
  If a change makes `prod` depend on `:core:network`, that's a regression, not a refactor.
- The lab bench PIN (`ResearchAuthenticator`, currently `"2468"`) is a deliberate,
  documented lab-only credential. Keep it documented in code comments if changed; don't
  "clean it up" by deleting the explanation.
- Vault crypto (`VaultCryptoEngine`) uses envelope encryption: Keystore-backed KEK wraps a
  random DEK, AES-256-GCM with a fresh 96-bit IV per record, AAD bound to
  `recordId|category|v1`. Don't reuse IVs, don't drop AAD, don't add a path that encrypts
  without going through this class.

## Empirical integrity rules for `analyze_results.py` and `Results/plots/`

Previously, `analyze_results.py` contained hardcoded `durations_hours` arrays and silent
synthetic fallbacks when CSVs were empty/missing. Those have been removed and are now
guarded by `test_analyze_results.py`. Do **not** reintroduce them:

- Never hardcode latency or keyspace-exhaustion numbers in `analyze_results.py` or
  `THREAT_MODEL.md` §4. All online rates must be derived directly from the real CSVs in
  `Results/` (e.g., `exhaustive_bruteforce_run.csv`, `defended_tiered_lockout.csv`,
  `hardened_pbkdf2_sample.csv`).
- Clearly separate and label provenance on every chart and table: `[Empirical CSV]`,
  `[Local CPU Benchmark]`, and `[Policy Ceiling]`.
- If a required CSV is missing or contains no valid rows, `analyze_results.py` must fail
  loudly (`FileNotFoundError` / `ValueError`) — never silently substitute placeholder data.

## Conventions

- Kotlin 2.2, Jetpack Compose M3, unidirectional data flow with `ViewModel`s.
- Crypto on `Dispatchers.Default`/`IO`, never on the main thread.
- License is GPL v3.0 (`LICENSE`) — don't add dependencies with incompatible licenses.
- CSV/report filenames in `Results/` should be descriptive of the scenario
  (`baseline_sha256_unprotected.csv`, not `experiment_20261024_170842.csv`) — pass
  `scenario_name` to `logger.create_log_file()` and don't regress to timestamp-named dumps.
- Document files to read before making non-trivial changes: `THREAT_MODEL.md` (security
  rationale + empirical claims), `README.md` (architecture diagram + flavor matrix),
  `Python attack controller/Attack-Controller/Results/README.md` (CSV schema).
