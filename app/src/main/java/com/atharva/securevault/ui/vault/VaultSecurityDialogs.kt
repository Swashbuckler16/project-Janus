package com.atharva.securevault.ui.vault

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atharva.securevault.session.AutoLockOption
import com.atharva.securevault.ui.theme.*
import com.atharva.securevault.vault.audit.AuditChainStatus
import com.atharva.securevault.vault.audit.AuditSeverity
import com.atharva.securevault.vault.audit.SecurityAuditEntry
import com.atharva.securevault.vault.audit.VaultSecurityReport
import com.atharva.securevault.vault.model.VaultItem
import androidx.compose.ui.text.font.FontFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun VaultHealthAuditDialog(
    report: VaultSecurityReport,
    isHardwareBacked: Boolean,
    biometricEnabled: Boolean,
    onDismiss: () -> Unit,
    onFixItem: (VaultItem) -> Unit
) {
    val scoreColor = when {
        report.score >= 85 -> AmberSoft
        report.score >= 60 -> AmberLight
        else -> WarmCoral
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SlateSurface,
        shape = RoundedCornerShape(18.dp),
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "OFFLINE SECURITY AUDIT",
                        color = AmberLight,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = "Vault Health",
                        color = WarmIvory,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(AmberDeep)
                        .border(1.dp, AmberBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "${report.score}/100",
                        color = scoreColor,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Hardware posture strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(SlateDark)
                        .border(1.dp, SlateHighlight, RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    AuditMiniStat(
                        label = "Weak",
                        value = "${report.weakPasswordCount}",
                        highlight = report.weakPasswordCount > 0
                    )
                    AuditMiniStat(
                        label = "Reused",
                        value = "${report.reusedPasswordCount}",
                        highlight = report.reusedPasswordCount > 0
                    )
                    AuditMiniStat(
                        label = "No 2FA",
                        value = "${report.missing2faCount}",
                        highlight = false
                    )
                    AuditMiniStat(
                        label = "Keystore",
                        value = if (isHardwareBacked) "TEE" else "SW",
                        highlight = false
                    )
                }

                Text(
                    text = if (biometricEnabled) {
                        "Hardware biometric CryptoObject: Active"
                    } else {
                        "Hardware biometric CryptoObject: Off (enable in Settings)"
                    },
                    color = SlateLight,
                    fontSize = 12.sp
                )

                if (report.findings.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(SlateDark)
                            .border(1.dp, SlateHighlight, RoundedCornerShape(12.dp))
                            .padding(14.dp)
                    ) {
                        Text(
                            text = if (report.totalPasswords == 0) {
                                "Add passwords to evaluate entropy, reuse, and 2FA coverage."
                            } else {
                                "All ${report.totalPasswords} stored passwords passed offline audit checks."
                            },
                            color = AmberSoft,
                            fontSize = 13.sp
                        )
                    }
                } else {
                    report.findings.take(12).forEach { finding ->
                        val accent = when (finding.severity) {
                            AuditSeverity.CRITICAL -> WarmCoral
                            AuditSeverity.WARNING -> AmberPrimary
                            AuditSeverity.INFO -> SlateLight
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(SlateDark)
                                .border(1.dp, SlateHighlight, RoundedCornerShape(10.dp))
                                .clickable { onFixItem(finding.item) }
                                .padding(10.dp)
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = finding.item.title,
                                        color = WarmIvory,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = finding.severity.name,
                                        color = accent,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = finding.title,
                                    color = accent,
                                    fontSize = 12.sp
                                )
                                Text(
                                    text = finding.detail,
                                    color = SlateMuted,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberPrimary,
                    contentColor = SlateDeep
                )
            ) {
                Text("Done", fontWeight = FontWeight.SemiBold)
            }
        }
    )
}

@Composable
private fun AuditMiniStat(label: String, value: String, highlight: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            color = if (highlight) WarmCoral else WarmIvory,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = label,
            color = SlateMuted,
            fontSize = 10.sp
        )
    }
}

@Composable
fun VaultSettingsDialog(
    autoLockOption: AutoLockOption,
    biometricAvailable: Boolean,
    biometricEnabled: Boolean,
    autofillSupported: Boolean,
    autofillEnabled: Boolean,
    selfDestructEnabled: Boolean,
    auditChainIntact: Boolean,
    auditEntryCount: Int,
    isBackupBusy: Boolean,
    trashCount: Int,
    onSelectAutoLock: (AutoLockOption) -> Unit,
    onToggleBiometrics: () -> Unit,
    onToggleSelfDestruct: (Boolean) -> Unit,
    onOpenAuditTimeline: () -> Unit,
    onOpenAutofillSettings: () -> Unit,
    onOpenTrash: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onImportCsv: () -> Unit,
    onEmergencyWipe: () -> Unit,
    onChangePin: () -> Unit,
    onDismiss: () -> Unit
) {
    var confirmEmergencyWipe by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SlateSurface,
        shape = RoundedCornerShape(18.dp),
        title = {
            Text(
                text = "Vault Security & Backup",
                color = WarmIvory,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Auto-Lock Timeout
                Text(
                    text = "Background Auto-Lock",
                    color = WarmCream,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AutoLockOption.entries.forEach { opt ->
                        val selected = opt == autoLockOption
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) AmberSurface else SlateDark)
                                .border(
                                    1.dp,
                                    if (selected) AmberPrimary else SlateHighlight,
                                    RoundedCornerShape(8.dp)
                                )
                                .clickable { onSelectAutoLock(opt) }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = when (opt) {
                                    AutoLockOption.IMMEDIATE -> "0s"
                                    AutoLockOption.SECONDS_30 -> "30s"
                                    AutoLockOption.MINUTE_1 -> "1m"
                                    AutoLockOption.MINUTES_5 -> "5m"
                                },
                                color = if (selected) AmberSoft else SlateLight,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                HorizontalDivider(color = OutlineVariantDark)

                // Hardware Biometrics
                if (biometricAvailable) {
                    SettingsActionRow(
                        icon = Icons.Outlined.Fingerprint,
                        title = if (biometricEnabled) "Biometric Unlock: Enabled" else "Enable Biometric Unlock",
                        subtitle = "Keystore CryptoObject (Class 3 Strong)",
                        onClick = onToggleBiometrics
                    )
                }

                // Android System Autofill Service
                if (autofillSupported) {
                    SettingsActionRow(
                        icon = Icons.Outlined.AutoFixHigh,
                        title = if (autofillEnabled) "System Autofill: Active" else "Enable System Autofill",
                        subtitle = "Autofill saved logins in apps & browsers",
                        onClick = onOpenAutofillSettings
                    )
                }

                // Change PIN
                SettingsActionRow(
                    icon = Icons.Outlined.Key,
                    title = "Change Vault PIN",
                    subtitle = "Re-derive PBKDF2-HMAC-SHA256 (100k rounds)",
                    onClick = onChangePin
                )

                // Encrypted Trash Bin
                SettingsActionRow(
                    icon = Icons.Outlined.DeleteOutline,
                    title = "Trash Bin ($trashCount)",
                    subtitle = "Recover deleted items within 30 days or wipe",
                    onClick = onOpenTrash
                )

                // Hash-Chained Security Audit Timeline
                SettingsActionRow(
                    icon = Icons.Outlined.VerifiedUser,
                    title = if (auditChainIntact) "Audit Timeline ($auditEntryCount) • Verified" else "Audit Timeline • TAMPER ALERT",
                    subtitle = "SHA-256 hash-chained security event log",
                    onClick = onOpenAuditTimeline
                )

                HorizontalDivider(color = OutlineVariantDark)

                // Zero-Knowledge Portable Backups (.janusvault) & CSV Migration
                Text(
                    text = "Backups & Migration",
                    color = WarmCream,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                SettingsActionRow(
                    icon = Icons.Outlined.UploadFile,
                    title = if (isBackupBusy) "Processing..." else "Export Encrypted Backup",
                    subtitle = "210k PBKDF2 + AES-256-GCM (.janusvault)",
                    enabled = !isBackupBusy,
                    onClick = onExportBackup
                )
                SettingsActionRow(
                    icon = Icons.Outlined.Download,
                    title = "Import Encrypted Backup",
                    subtitle = "Decrypt & merge a .janusvault file",
                    enabled = !isBackupBusy,
                    onClick = onImportBackup
                )
                SettingsActionRow(
                    icon = Icons.Outlined.TableChart,
                    title = "Import Chrome / Bitwarden CSV",
                    subtitle = "RFC 4180 parser with duplicate skipping",
                    enabled = !isBackupBusy,
                    onClick = onImportCsv
                )

                HorizontalDivider(color = OutlineVariantDark)

                // Emergency Defense Policy
                Text(
                    text = "Emergency Protection",
                    color = WarmCream,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(SlateDark)
                        .border(1.dp, SlateHighlight, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Self-Destruct on Tier 3 Lockout",
                            color = WarmIvory,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Auto-wipe vault & DEK after 10 consecutive failures",
                            color = SlateLight,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = selfDestructEnabled,
                        onCheckedChange = onToggleSelfDestruct,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = SlateDeep,
                            checkedTrackColor = WarmCoral
                        )
                    )
                }

                if (confirmEmergencyWipe) {
                    Button(
                        onClick = onEmergencyWipe,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = WarmCoral,
                            contentColor = SlateDeep
                        )
                    ) {
                        Text("Confirm Destroy All Vault Data", fontWeight = FontWeight.Bold)
                    }
                } else {
                    OutlinedButton(
                        onClick = { confirmEmergencyWipe = true },
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, WarmCoral),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = WarmCoral)
                    ) {
                        Text("Emergency Wipe Vault", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = AmberLight, fontWeight = FontWeight.SemiBold)
            }
        }
    )
}

@Composable
private fun SettingsActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(SlateDark)
            .border(1.dp, SlateHighlight, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = AmberLight,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = WarmIvory,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = subtitle,
                color = SlateLight,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
fun BackupPassphraseDialog(
    isExport: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var passphrase by remember { mutableStateOf("") }
    var confirmPassphrase by remember { mutableStateOf("") }
    var showPassphrase by remember { mutableStateOf(false) }

    val error = when {
        isExport && passphrase.isNotEmpty() && passphrase.length < 6 -> "Use at least 6 characters"
        isExport && confirmPassphrase.isNotEmpty() && passphrase != confirmPassphrase -> "Passphrases do not match"
        else -> null
    }
    val canSubmit = if (isExport) {
        passphrase.length >= 6 && passphrase == confirmPassphrase
    } else {
        passphrase.isNotEmpty()
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = WarmIvory,
        unfocusedTextColor = WarmIvory,
        focusedBorderColor = AmberPrimary,
        unfocusedBorderColor = SlateHighlight,
        focusedContainerColor = SlateDark,
        unfocusedContainerColor = SlateDark,
        focusedLabelColor = AmberLight,
        unfocusedLabelColor = SlateLight
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SlateSurface,
        shape = RoundedCornerShape(18.dp),
        title = {
            Text(
                text = if (isExport) "Encrypt Backup File" else "Decrypt Backup File",
                color = WarmIvory,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (isExport) {
                        "Choose a strong passphrase to derive a 256-bit AES-GCM key (210,000 PBKDF2 rounds)."
                    } else {
                        "Enter the passphrase used when this .janusvault backup was exported."
                    },
                    color = SlateLight,
                    fontSize = 12.sp
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("Backup Passphrase") },
                    singleLine = true,
                    visualTransformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassphrase = !showPassphrase }) {
                            Icon(
                                imageVector = if (showPassphrase) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = "Toggle visibility",
                                tint = SlateLight
                            )
                        }
                    },
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                if (isExport) {
                    OutlinedTextField(
                        value = confirmPassphrase,
                        onValueChange = { confirmPassphrase = it },
                        label = { Text("Confirm Passphrase") },
                        singleLine = true,
                        visualTransformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (error != null) {
                    Text(text = error, color = WarmCoral, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(passphrase) },
                enabled = canSubmit,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberPrimary,
                    contentColor = SlateDeep
                )
            ) {
                Text(if (isExport) "Export" else "Decrypt & Import", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = SlateLight)
            }
        }
    )
}

@Composable
fun VaultTrashDialog(
    trashedItems: List<VaultItem>,
    onRestore: (VaultItem) -> Unit,
    onPermanentDelete: (VaultItem) -> Unit,
    onEmptyTrash: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SlateSurface,
        shape = RoundedCornerShape(18.dp),
        title = {
            Column {
                Text(
                    text = "30-DAY RECOVERY BIN",
                    color = AmberLight,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp
                )
                Text(
                    text = "Trash (${trashedItems.size})",
                    color = WarmIvory,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        text = {
            if (trashedItems.isEmpty()) {
                Text(
                    text = "Trash is empty. Deleted vault items stay encrypted here for 30 days before auto-purge.",
                    color = SlateLight,
                    fontSize = 13.sp
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    trashedItems.forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(SlateDark)
                                .border(1.dp, SlateHighlight, RoundedCornerShape(10.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    color = WarmIvory,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = item.category.displayName,
                                    color = SlateMuted,
                                    fontSize = 11.sp
                                )
                            }
                            IconButton(
                                onClick = { onRestore(item) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.RestoreFromTrash,
                                    contentDescription = "Restore",
                                    tint = AmberLight,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            IconButton(
                                onClick = { onPermanentDelete(item) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteForever,
                                    contentDescription = "Delete Forever",
                                    tint = WarmCoral,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (trashedItems.isNotEmpty()) {
                Button(
                    onClick = onEmptyTrash,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WarmCoral,
                        contentColor = SlateDeep
                    )
                ) {
                    Text("Empty Trash", fontWeight = FontWeight.SemiBold)
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text("Close", color = AmberLight, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        dismissButton = {
            if (trashedItems.isNotEmpty()) {
                TextButton(onClick = onDismiss) {
                    Text("Close", color = SlateLight)
                }
            }
        }
    )
}

@Composable
fun SecurityAuditTimelineDialog(
    entries: List<SecurityAuditEntry>,
    chainStatus: AuditChainStatus,
    onDismiss: () -> Unit
) {
    val fmt = remember { SimpleDateFormat("MMM dd, HH:mm:ss", Locale.US) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SlateSurface,
        shape = RoundedCornerShape(18.dp),
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "TAMPER-EVIDENT LOG",
                        color = AmberLight,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = "Security Timeline",
                        color = WarmIvory,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (chainStatus.isIntact) AmberDeep else SlateDark)
                        .border(
                            1.dp,
                            if (chainStatus.isIntact) AmberBorder else WarmCoral,
                            RoundedCornerShape(8.dp)
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (chainStatus.isIntact) "SHA-256 Verified ✓" else "TAMPERED #${chainStatus.brokenAtSequence}",
                        color = if (chainStatus.isIntact) AmberSoft else WarmCoral,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        text = {
            if (entries.isEmpty()) {
                Text(
                    text = "No security events recorded yet.",
                    color = SlateLight,
                    fontSize = 13.sp
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    entries.take(30).forEach { entry ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(SlateDark)
                                .border(1.dp, SlateHighlight, RoundedCornerShape(10.dp))
                                .padding(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "#${entry.sequence} • ${entry.type.label}",
                                    color = WarmIvory,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = fmt.format(Date(entry.timestampMs)),
                                    color = SlateMuted,
                                    fontSize = 10.sp
                                )
                            }
                            if (entry.detail.isNotBlank()) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = entry.detail,
                                    color = SlateLight,
                                    fontSize = 11.sp
                                )
                            }
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "hash: ${entry.entryHash.take(16)}…",
                                color = AmberSoft,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberPrimary,
                    contentColor = SlateDeep
                )
            ) {
                Text("Close", fontWeight = FontWeight.SemiBold)
            }
        }
    )
}
