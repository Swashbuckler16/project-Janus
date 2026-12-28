package com.atharva.securevault.ui.vault

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import com.atharva.securevault.auth.BiometricPromptController
import com.atharva.securevault.ui.theme.*
import com.atharva.securevault.vault.crypto.PasswordStrength
import com.atharva.securevault.vault.crypto.TotpCode
import com.atharva.securevault.vault.model.VaultCategory
import com.atharva.securevault.vault.model.VaultItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun VaultHomeScreen(
    viewModel: VaultViewModel,
    biometricController: BiometricPromptController,
    onChangePin: () -> Unit,
    onLock: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val biometricEnabled by biometricController.isEnabled.collectAsState()
    val biometricAvailable = remember { biometricController.isStrongBiometricAvailable() }
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var inspectingItem by remember { mutableStateOf<VaultItem?>(null) }
    var editingItem by remember { mutableStateOf<VaultItem?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var showHealthDialog by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showExportPassphraseDialog by remember { mutableStateOf(false) }
    var pendingExportJson by remember { mutableStateOf<String?>(null) }
    var pendingImportJson by remember { mutableStateOf<String?>(null) }

    val createBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val json = pendingExportJson
        pendingExportJson = null
        if (uri != null && json != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                viewModel.notifyMessage("Encrypted .janusvault backup exported")
            }.onFailure {
                viewModel.notifyMessage("Failed to write backup file")
            }
        }
    }

    val openBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.onSuccess { content ->
                if (!content.isNullOrBlank()) {
                    pendingImportJson = content
                } else {
                    viewModel.notifyMessage("Selected backup file is empty")
                }
            }.onFailure {
                viewModel.notifyMessage("Unable to read backup file")
            }
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(SlateDeep)
            .systemBarsPadding(),
        containerColor = SlateDeep,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = SlateElevated,
                    contentColor = WarmIvory,
                    shape = RoundedCornerShape(12.dp)
                )
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingItem = null
                    showCreateDialog = true
                },
                containerColor = AmberPrimary,
                contentColor = SlateDeep,
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = "Add Vault Item"
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 20.dp)
        ) {
            Spacer(modifier = Modifier.height(14.dp))

            // Top Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(AmberSurface)
                            .border(1.dp, AmberBorder, RoundedCornerShape(13.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.LockOpen,
                            contentDescription = null,
                            tint = AmberLight,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "My Vault",
                            color = WarmIvory,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (uiState.isHardwareBacked) {
                                "TEE AES-256-GCM • ${uiState.totalCount} encrypted"
                            } else {
                                "AES-256-GCM • ${uiState.totalCount} encrypted"
                            },
                            color = SlateLight,
                            fontSize = 11.sp
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Vault Health Score Pill
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(SlateSurface)
                            .border(1.dp, SlateHighlight, RoundedCornerShape(20.dp))
                            .clickable { showHealthDialog = true }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.HealthAndSafety,
                            contentDescription = "Security Audit",
                            tint = if (uiState.securityReport.score >= 80) AmberLight else WarmCoral,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "${uiState.securityReport.score}",
                            color = WarmIvory,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    // Unified Security & Backup Settings
                    IconButton(
                        onClick = { showSettingsDialog = true },
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(SlateSurface)
                            .border(1.dp, SlateHighlight, CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = "Security Settings",
                            tint = SlateIce,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    IconButton(
                        onClick = onLock,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(AmberSurface)
                            .border(1.dp, AmberBorder, CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = "Lock Vault",
                            tint = AmberLight,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Search Box
            OutlinedTextField(
                value = uiState.searchQuery,
                onValueChange = viewModel::onSearchQueryChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search encrypted items...", color = SlateMuted, fontSize = 14.sp) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        tint = SlateLight,
                        modifier = Modifier.size(19.dp)
                    )
                },
                trailingIcon = {
                    if (uiState.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onSearchQueryChange("") }) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Clear search",
                                tint = SlateLight,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = WarmIvory,
                    unfocusedTextColor = WarmIvory,
                    focusedBorderColor = AmberPrimary,
                    unfocusedBorderColor = SlateHighlight,
                    focusedContainerColor = SlateSurface,
                    unfocusedContainerColor = SlateSurface
                )
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Category Filter Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CategoryFilterChip(
                    label = "All (${uiState.totalCount})",
                    selected = uiState.selectedCategory == null,
                    onClick = { viewModel.onCategorySelected(null) }
                )
                VaultCategory.entries.forEach { category ->
                    val count = uiState.countsByCategory[category] ?: 0
                    CategoryFilterChip(
                        label = "${category.displayName} ($count)",
                        selected = uiState.selectedCategory == category,
                        onClick = { viewModel.onCategorySelected(category) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Items List or Empty State
            if (uiState.items.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(60.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(SlateSurface)
                                .border(1.dp, SlateHighlight, RoundedCornerShape(18.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.EnhancedEncryption,
                                contentDescription = null,
                                tint = AmberLight,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = if (uiState.totalCount == 0) {
                                "Your Vault Is Empty"
                            } else {
                                "No Matching Items"
                            },
                            color = WarmIvory,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (uiState.totalCount == 0) {
                                "Tap + to encrypt a password, secure note, or card with AES-256-GCM."
                            } else {
                                "Try a different search query or category filter."
                            },
                            color = SlateLight,
                            fontSize = 13.sp
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 88.dp)
                ) {
                    items(uiState.items, key = { it.id }) { item ->
                        VaultEntryCard(
                            item = item,
                            onClick = { inspectingItem = item },
                            onQuickCopy = {
                                val label = when (item.category) {
                                    VaultCategory.PASSWORD -> "Password"
                                    VaultCategory.NOTE -> "Note"
                                    VaultCategory.CARD -> "Card number"
                                }
                                viewModel.copySecret(label, item.secret)
                            }
                        )
                    }
                }
            }
        }
    }

    // Detail Viewer Dialog
    inspectingItem?.let { item ->
        VaultItemDetailDialog(
            item = item,
            isTotpSecret = viewModel::isTotpSecret,
            generateTotp = { secret, now -> viewModel.generateTotp(secret, now) },
            onDismiss = { inspectingItem = null },
            onCopy = { label, value -> viewModel.copySecret(label, value) },
            onEdit = {
                inspectingItem = null
                editingItem = item
                showCreateDialog = true
            },
            onDelete = {
                inspectingItem = null
                viewModel.deleteItem(item)
            }
        )
    }

    // Security Health Audit Dialog
    if (showHealthDialog) {
        VaultHealthAuditDialog(
            report = uiState.securityReport,
            isHardwareBacked = uiState.isHardwareBacked,
            biometricEnabled = biometricEnabled,
            onDismiss = { showHealthDialog = false },
            onFixItem = { item ->
                showHealthDialog = false
                editingItem = item
                showCreateDialog = true
            }
        )
    }

    // Unified Security & Backup Settings Dialog
    if (showSettingsDialog) {
        VaultSettingsDialog(
            autoLockOption = uiState.autoLockOption,
            biometricAvailable = biometricAvailable && activity != null,
            biometricEnabled = biometricEnabled,
            isBackupBusy = uiState.isBackupBusy,
            onSelectAutoLock = viewModel::setAutoLockOption,
            onToggleBiometrics = {
                if (biometricEnabled) {
                    biometricController.disableBiometrics()
                    viewModel.notifyMessage("Biometric unlock disabled")
                } else {
                    activity?.let { host ->
                        biometricController.promptToEnroll(host) { _, msg ->
                            viewModel.notifyMessage(msg)
                        }
                    }
                }
            },
            onExportBackup = {
                showSettingsDialog = false
                showExportPassphraseDialog = true
            },
            onImportBackup = {
                showSettingsDialog = false
                openBackupLauncher.launch(arrayOf("application/json", "*/*"))
            },
            onChangePin = {
                showSettingsDialog = false
                onChangePin()
            },
            onDismiss = { showSettingsDialog = false }
        )
    }

    if (showExportPassphraseDialog) {
        BackupPassphraseDialog(
            isExport = true,
            onDismiss = { showExportPassphraseDialog = false },
            onConfirm = { passphrase ->
                showExportPassphraseDialog = false
                viewModel.prepareEncryptedExport(passphrase) { encryptedJson ->
                    pendingExportJson = encryptedJson
                    createBackupLauncher.launch("securevault_backup.janusvault")
                }
            }
        )
    }

    pendingImportJson?.let { rawBackup ->
        BackupPassphraseDialog(
            isExport = false,
            onDismiss = { pendingImportJson = null },
            onConfirm = { passphrase ->
                pendingImportJson = null
                viewModel.importEncryptedBackup(rawBackup, passphrase)
            }
        )
    }

    // Add / Edit Item Dialog
    if (showCreateDialog) {
        VaultItemEditorDialog(
            existingItem = editingItem,
            defaultCategory = uiState.selectedCategory ?: VaultCategory.PASSWORD,
            onGeneratePassword = { viewModel.generatePassword(16) },
            onEvaluateStrength = { viewModel.evaluatePasswordStrength(it) },
            onDismiss = {
                showCreateDialog = false
                editingItem = null
            },
            onSave = { item ->
                viewModel.saveItem(item)
                showCreateDialog = false
                editingItem = null
            }
        )
    }
}

@Composable
private fun CategoryFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) AmberSurface else SlateSurface)
            .border(
                1.dp,
                if (selected) AmberPrimary else SlateHighlight,
                RoundedCornerShape(20.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 7.dp)
    ) {
        Text(
            text = label,
            color = if (selected) AmberSoft else SlateIce,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}

@Composable
private fun VaultEntryCard(
    item: VaultItem,
    onClick: () -> Unit,
    onQuickCopy: () -> Unit
) {
    val icon: ImageVector = when (item.category) {
        VaultCategory.PASSWORD -> Icons.Outlined.VpnKey
        VaultCategory.NOTE -> Icons.Outlined.Description
        VaultCategory.CARD -> Icons.Outlined.CreditCard
    }

    val subtitle = when (item.category) {
        VaultCategory.PASSWORD -> item.username.ifBlank { item.extraInfo.ifBlank { "Encrypted login" } }
        VaultCategory.NOTE -> item.extraInfo.ifBlank { "Encrypted note" }
        VaultCategory.CARD -> {
            val digits = item.secret.filter { it.isDigit() }
            if (digits.length >= 4) "•••• ${digits.takeLast(4)}" else item.username.ifBlank { "Encrypted card" }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SlateSurface)
            .border(1.dp, SlateHighlight, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(SlateElevated)
                    .border(1.dp, SlateHighlight, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = AmberLight,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    color = WarmIvory,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = SlateLight,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (item.secret.isNotBlank()) {
                IconButton(onClick = onQuickCopy) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = "Copy Secret",
                        tint = AmberSoft,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun VaultItemDetailDialog(
    item: VaultItem,
    isTotpSecret: (String) -> Boolean,
    generateTotp: (String, Long) -> TotpCode?,
    onDismiss: () -> Unit,
    onCopy: (String, String) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    var revealSecret by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val hasLiveTotp = item.category == VaultCategory.PASSWORD && isTotpSecret(item.secondarySecret)
    var liveTotp by remember(item.id, item.secondarySecret) {
        mutableStateOf(if (hasLiveTotp) generateTotp(item.secondarySecret, System.currentTimeMillis()) else null)
    }

    LaunchedEffect(hasLiveTotp, item.secondarySecret) {
        if (hasLiveTotp) {
            while (true) {
                liveTotp = generateTotp(item.secondarySecret, System.currentTimeMillis())
                delay(1000L)
            }
        }
    }

    val secretLabel = when (item.category) {
        VaultCategory.PASSWORD -> "Password"
        VaultCategory.NOTE -> "Secret Note"
        VaultCategory.CARD -> "Card Number"
    }
    val secondaryLabel = when (item.category) {
        VaultCategory.PASSWORD -> "Recovery / 2FA Code"
        VaultCategory.NOTE -> "Key / Passphrase"
        VaultCategory.CARD -> "CVV / PIN"
    }
    val extraLabel = when (item.category) {
        VaultCategory.PASSWORD -> "Website / Notes"
        VaultCategory.NOTE -> "Tag / Context"
        VaultCategory.CARD -> "Expiry / Bank"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SlateSurface,
        titleContentColor = WarmIvory,
        textContentColor = SlateIce,
        shape = RoundedCornerShape(18.dp),
        title = {
            Column {
                Text(
                    text = item.category.displayName.uppercase(),
                    color = AmberLight,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = item.title,
                    color = WarmIvory,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (item.username.isNotBlank()) {
                    DetailField(
                        label = if (item.category == VaultCategory.CARD) "Cardholder" else "Username / Email",
                        value = item.username,
                        onCopy = { onCopy("Username", item.username) }
                    )
                }

                if (item.secret.isNotBlank()) {
                    DetailField(
                        label = secretLabel,
                        value = if (revealSecret) item.secret else "••••••••••••",
                        isMonospace = true,
                        trailingExtra = {
                            IconButton(
                                onClick = { revealSecret = !revealSecret },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = if (revealSecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = "Toggle visibility",
                                    tint = SlateLight,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        },
                        onCopy = { onCopy(secretLabel, item.secret) }
                    )
                }

                if (liveTotp != null) {
                    val totp = liveTotp!!
                    val formattedCode = if (totp.code.length == 6) {
                        "${totp.code.substring(0, 3)} ${totp.code.substring(3)}"
                    } else {
                        totp.code
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(AmberDeep)
                            .border(1.dp, AmberBorder, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "TOTP 2FA CODE • ${totp.remainingSeconds}s",
                                color = AmberLight,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp
                            )
                            IconButton(
                                onClick = { onCopy("2FA Code", totp.code) },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ContentCopy,
                                    contentDescription = "Copy 2FA Code",
                                    tint = AmberSoft,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Text(
                            text = formattedCode,
                            color = WarmIvory,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 3.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { totp.remainingSeconds.toFloat() / totp.periodSeconds.toFloat() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp)),
                            color = if (totp.remainingSeconds <= 5) WarmCoral else AmberPrimary,
                            trackColor = SlateDark
                        )
                    }
                } else if (item.secondarySecret.isNotBlank()) {
                    DetailField(
                        label = secondaryLabel,
                        value = if (revealSecret) item.secondarySecret else "••••••",
                        isMonospace = true,
                        onCopy = { onCopy(secondaryLabel, item.secondarySecret) }
                    )
                }

                if (item.extraInfo.isNotBlank()) {
                    DetailField(
                        label = extraLabel,
                        value = item.extraInfo,
                        onCopy = { onCopy(extraLabel, item.extraInfo) }
                    )
                }

                if (confirmDelete) {
                    Text(
                        text = "Permanently wipe this encrypted record?",
                        color = WarmCoral,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        },
        confirmButton = {
            if (confirmDelete) {
                Button(
                    onClick = onDelete,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WarmCoral,
                        contentColor = SlateDeep
                    )
                ) {
                    Text("Confirm Delete", fontWeight = FontWeight.SemiBold)
                }
            } else {
                Button(
                    onClick = onEdit,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AmberPrimary,
                        contentColor = SlateDeep
                    )
                ) {
                    Text("Edit", fontWeight = FontWeight.SemiBold)
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!confirmDelete) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Text("Delete", color = WarmCoral)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Close", color = SlateLight)
                }
            }
        }
    )
}

@Composable
private fun DetailField(
    label: String,
    value: String,
    isMonospace: Boolean = false,
    trailingExtra: (@Composable () -> Unit)? = null,
    onCopy: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(SlateDark)
            .border(1.dp, SlateHighlight, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(text = label, color = SlateMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = value,
                color = WarmIvory,
                fontSize = 14.sp,
                fontFamily = if (isMonospace) FontFamily.Monospace else FontFamily.Default,
                modifier = Modifier.weight(1f)
            )
            trailingExtra?.invoke()
            IconButton(
                onClick = onCopy,
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = "Copy",
                    tint = AmberLight,
                    modifier = Modifier.size(17.dp)
                )
            }
        }
    }
}

@Composable
private fun VaultItemEditorDialog(
    existingItem: VaultItem?,
    defaultCategory: VaultCategory,
    onGeneratePassword: () -> String,
    onEvaluateStrength: (String) -> Pair<PasswordStrength, Double>,
    onDismiss: () -> Unit,
    onSave: (VaultItem) -> Unit
) {
    var category by remember { mutableStateOf(existingItem?.category ?: defaultCategory) }
    var title by remember { mutableStateOf(existingItem?.title ?: "") }
    var username by remember { mutableStateOf(existingItem?.username ?: "") }
    var secret by remember { mutableStateOf(existingItem?.secret ?: "") }
    var secondarySecret by remember { mutableStateOf(existingItem?.secondarySecret ?: "") }
    var extraInfo by remember { mutableStateOf(existingItem?.extraInfo ?: "") }
    var showSecret by remember { mutableStateOf(false) }

    val (strength, entropyBits) = remember(secret, category) {
        if (category == VaultCategory.PASSWORD && secret.isNotEmpty()) {
            onEvaluateStrength(secret)
        } else {
            null to 0.0
        }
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
                text = if (existingItem == null) "New Encrypted Item" else "Edit Vault Item",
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
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Category selector
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    VaultCategory.entries.forEach { cat ->
                        val selected = category == cat
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) AmberSurface else SlateDark)
                                .border(
                                    1.dp,
                                    if (selected) AmberPrimary else SlateHighlight,
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable { category = cat }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = when (cat) {
                                    VaultCategory.PASSWORD -> "Login"
                                    VaultCategory.NOTE -> "Note"
                                    VaultCategory.CARD -> "Card"
                                },
                                color = if (selected) AmberSoft else SlateLight,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title *") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )

                if (category != VaultCategory.NOTE) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = {
                            Text(if (category == VaultCategory.CARD) "Cardholder Name" else "Username / Email")
                        },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = {
                        Text(
                            when (category) {
                                VaultCategory.PASSWORD -> "Password"
                                VaultCategory.NOTE -> "Secret Note Content"
                                VaultCategory.CARD -> "Card Number"
                            }
                        )
                    },
                    singleLine = category != VaultCategory.NOTE,
                    maxLines = if (category == VaultCategory.NOTE) 5 else 1,
                    visualTransformation = if (showSecret || category == VaultCategory.NOTE) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        if (category != VaultCategory.NOTE) {
                            IconButton(onClick = { showSecret = !showSecret }) {
                                Icon(
                                    imageVector = if (showSecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = "Toggle secret",
                                    tint = SlateLight
                                )
                            }
                        }
                    },
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )

                if (category == VaultCategory.PASSWORD) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (strength != null) {
                            Text(
                                text = "${strength.label} (${entropyBits.toInt()} bits)",
                                color = when (strength) {
                                    PasswordStrength.WEAK -> WarmCoral
                                    PasswordStrength.FAIR -> AmberLight
                                    PasswordStrength.STRONG, PasswordStrength.VERY_STRONG -> AmberSoft
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        } else {
                            Spacer(modifier = Modifier.width(1.dp))
                        }

                        OutlinedButton(
                            onClick = {
                                secret = onGeneratePassword()
                                showSecret = true
                            },
                            border = BorderStroke(1.dp, AmberBorder),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = AmberDeep,
                                contentColor = AmberSoft
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Generate 16-char", fontSize = 11.sp)
                        }
                    }
                }

                OutlinedTextField(
                    value = secondarySecret,
                    onValueChange = { secondarySecret = it },
                    label = {
                        Text(
                            when (category) {
                                VaultCategory.PASSWORD -> "2FA / Recovery Code (optional)"
                                VaultCategory.NOTE -> "Passphrase / Key (optional)"
                                VaultCategory.CARD -> "CVV / PIN"
                            }
                        )
                    },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = extraInfo,
                    onValueChange = { extraInfo = it },
                    label = {
                        Text(
                            when (category) {
                                VaultCategory.PASSWORD -> "Website URL / Notes"
                                VaultCategory.NOTE -> "Tag / Category"
                                VaultCategory.CARD -> "Expiry (MM/YY) / Bank"
                            }
                        )
                    },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val item = existingItem?.copy(
                        category = category,
                        title = title,
                        username = username,
                        secret = secret,
                        secondarySecret = secondarySecret,
                        extraInfo = extraInfo
                    ) ?: VaultItem(
                        category = category,
                        title = title,
                        username = username,
                        secret = secret,
                        secondarySecret = secondarySecret,
                        extraInfo = extraInfo
                    )
                    onSave(item)
                },
                enabled = title.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberPrimary,
                    contentColor = SlateDeep
                )
            ) {
                Text("Encrypt & Save", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = SlateLight)
            }
        }
    )
}
