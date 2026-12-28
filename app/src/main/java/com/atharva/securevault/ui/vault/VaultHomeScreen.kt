package com.atharva.securevault.ui.vault

import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.autofill.AutofillManager
import androidx.core.net.toUri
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
import androidx.compose.material.icons.filled.Star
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
import com.atharva.securevault.vault.crypto.CardUtils
import com.atharva.securevault.vault.crypto.PasswordStrength
import com.atharva.securevault.vault.crypto.TotpCode
import com.atharva.securevault.vault.model.VaultCategory
import com.atharva.securevault.vault.model.VaultItem
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun VaultHomeScreen(
    viewModel: VaultViewModel,
    biometricController: BiometricPromptController,
    onOpenAuthenticator: () -> Unit,
    onChangePin: () -> Unit,
    onLock: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val biometricEnabled by biometricController.isEnabled.collectAsState()
    val biometricAvailable = remember { biometricController.isStrongBiometricAvailable() }
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val snackbarHostState = remember { SnackbarHostState() }
    val autofillSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    val autofillEnabled = remember(context, uiState.totalCount) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = context.getSystemService(AutofillManager::class.java)
            mgr?.hasEnabledAutofillServices() == true
        } else {
            false
        }
    }

    var inspectingItem by remember { mutableStateOf<VaultItem?>(null) }
    var editingItem by remember { mutableStateOf<VaultItem?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var showHealthDialog by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showAuditTimelineDialog by remember { mutableStateOf(false) }
    var showTrashDialog by remember { mutableStateOf(false) }
    var showExportPassphraseDialog by remember { mutableStateOf(false) }
    var pendingExportJson by remember { mutableStateOf<String?>(null) }
    var pendingImportJson by remember { mutableStateOf<String?>(null) }

    val openCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.onSuccess { content ->
                if (!content.isNullOrBlank()) {
                    viewModel.importCsvCredentials(content)
                } else {
                    viewModel.notifyMessage("Selected CSV file is empty")
                }
            }.onFailure {
                viewModel.notifyMessage("Unable to read CSV file")
            }
        }
    }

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
                    // 2FA Authenticator Hub Quick Button
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(SlateSurface)
                            .border(1.dp, SlateHighlight, RoundedCornerShape(20.dp))
                            .clickable { onOpenAuthenticator() }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.QrCode2,
                            contentDescription = "2FA Authenticator",
                            tint = AmberLight,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (uiState.totpCount > 0) "2FA (${uiState.totpCount})" else "2FA",
                            color = WarmIvory,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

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

            Spacer(modifier = Modifier.height(14.dp))

            // Search Box + Sort Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = uiState.searchQuery,
                    onValueChange = viewModel::onSearchQueryChange,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Search items or tags...", color = SlateMuted, fontSize = 14.sp) },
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

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(SlateSurface)
                        .border(1.dp, SlateHighlight, RoundedCornerShape(12.dp))
                        .clickable { viewModel.cycleSortOrder() }
                        .padding(horizontal = 10.dp, vertical = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = uiState.sortOrder.label,
                        color = AmberSoft,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Category, Favorites & Trash Filter Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CategoryFilterChip(
                    label = "All (${uiState.totalCount})",
                    selected = uiState.selectedCategory == null && !uiState.favoritesOnly,
                    onClick = { viewModel.onCategorySelected(null) }
                )
                if (uiState.favoriteCount > 0) {
                    CategoryFilterChip(
                        label = "★ Favorites (${uiState.favoriteCount})",
                        selected = uiState.favoritesOnly,
                        onClick = { viewModel.toggleFavoritesFilter() }
                    )
                }
                VaultCategory.entries.forEach { category ->
                    val count = uiState.countsByCategory[category] ?: 0
                    CategoryFilterChip(
                        label = "${category.displayName} ($count)",
                        selected = uiState.selectedCategory == category,
                        onClick = { viewModel.onCategorySelected(category) }
                    )
                }
                if (uiState.trashedItems.isNotEmpty()) {
                    CategoryFilterChip(
                        label = "Trash (${uiState.trashedItems.size})",
                        selected = false,
                        onClick = { showTrashDialog = true }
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
                            text = if (uiState.totalCount == 0) "Your Vault Is Empty" else "No Matching Items",
                            color = WarmIvory,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (uiState.totalCount == 0) {
                                "Tap + to encrypt logins, cards, IDs, API keys, or notes with AES-256-GCM."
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
                                viewModel.copySecret(primarySecretLabel(item.category), item.secret)
                            }
                        )
                    }
                }
            }
        }
    }

    // Detail Viewer Dialog
    inspectingItem?.let { current ->
        val latest = uiState.items.firstOrNull { it.id == current.id } ?: current
        VaultItemDetailDialog(
            item = latest,
            isTotpSecret = viewModel::isTotpSecret,
            generateTotp = { secret, now -> viewModel.generateTotp(secret, now) },
            onToggleFavorite = { viewModel.toggleFavorite(latest) },
            onDismiss = { inspectingItem = null },
            onCopy = { label, value -> viewModel.copySecret(label, value) },
            onEdit = {
                inspectingItem = null
                editingItem = latest
                showCreateDialog = true
            },
            onMoveToTrash = {
                inspectingItem = null
                viewModel.moveToTrash(latest)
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
            autofillSupported = autofillSupported,
            autofillEnabled = autofillEnabled,
            selfDestructEnabled = uiState.selfDestructEnabled,
            auditChainIntact = uiState.auditChainStatus.isIntact,
            auditEntryCount = uiState.auditChainStatus.totalEntries,
            isBackupBusy = uiState.isBackupBusy,
            trashCount = uiState.trashedItems.size,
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
            onToggleSelfDestruct = viewModel::setSelfDestructEnabled,
            onOpenAuditTimeline = {
                showSettingsDialog = false
                viewModel.verifyAuditChain()
                showAuditTimelineDialog = true
            },
            onOpenAutofillSettings = {
                showSettingsDialog = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val intent = Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE).apply {
                        data = "package:${context.packageName}".toUri()
                    }
                    runCatching { context.startActivity(intent) }
                        .onFailure { viewModel.notifyMessage("Open Android Settings → Passwords & Autofill") }
                }
            },
            onOpenTrash = {
                showSettingsDialog = false
                showTrashDialog = true
            },
            onExportBackup = {
                showSettingsDialog = false
                showExportPassphraseDialog = true
            },
            onImportBackup = {
                showSettingsDialog = false
                openBackupLauncher.launch(arrayOf("application/json", "*/*"))
            },
            onImportCsv = {
                showSettingsDialog = false
                openCsvLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "text/*", "*/*"))
            },
            onEmergencyWipe = {
                showSettingsDialog = false
                viewModel.emergencyWipeVault {
                    onLock()
                }
            },
            onChangePin = {
                showSettingsDialog = false
                onChangePin()
            },
            onDismiss = { showSettingsDialog = false }
        )
    }

    if (showAuditTimelineDialog) {
        SecurityAuditTimelineDialog(
            entries = uiState.auditEntries,
            chainStatus = uiState.auditChainStatus,
            onDismiss = { showAuditTimelineDialog = false }
        )
    }

    if (showTrashDialog) {
        VaultTrashDialog(
            trashedItems = uiState.trashedItems,
            onRestore = viewModel::restoreFromTrash,
            onPermanentDelete = viewModel::permanentlyDelete,
            onEmptyTrash = {
                viewModel.emptyTrash()
                showTrashDialog = false
            },
            onDismiss = { showTrashDialog = false }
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
            onGeneratePassphrase = { viewModel.generatePassphrase(4) },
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

private fun primarySecretLabel(category: VaultCategory): String = when (category) {
    VaultCategory.PASSWORD -> "Password"
    VaultCategory.CARD -> "Card Number"
    VaultCategory.IDENTITY -> "Document Number"
    VaultCategory.API_KEY -> "API Key / Token"
    VaultCategory.NOTE -> "Secret Note"
}

private fun categoryIcon(category: VaultCategory): ImageVector = when (category) {
    VaultCategory.PASSWORD -> Icons.Outlined.VpnKey
    VaultCategory.CARD -> Icons.Outlined.CreditCard
    VaultCategory.IDENTITY -> Icons.Outlined.Badge
    VaultCategory.API_KEY -> Icons.Outlined.Code
    VaultCategory.NOTE -> Icons.Outlined.Description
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
    val subtitle = when (item.category) {
        VaultCategory.PASSWORD -> item.username.ifBlank { item.extraInfo.ifBlank { "Encrypted login" } }
        VaultCategory.CARD -> CardUtils.formatMaskedSummary(item.secret)
        VaultCategory.IDENTITY -> item.username.ifBlank { item.extraInfo.ifBlank { "Encrypted ID" } }
        VaultCategory.API_KEY -> item.extraInfo.ifBlank { item.username.ifBlank { "Developer secret" } }
        VaultCategory.NOTE -> item.extraInfo.ifBlank { "Encrypted note" }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SlateSurface)
            .border(
                1.dp,
                if (item.isFavorite) AmberBorder else SlateHighlight,
                RoundedCornerShape(14.dp)
            )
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
                    imageVector = categoryIcon(item.category),
                    contentDescription = null,
                    tint = AmberLight,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (item.isFavorite) {
                        Icon(
                            imageVector = Icons.Filled.Star,
                            contentDescription = "Favorite",
                            tint = AmberPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    Text(
                        text = item.title,
                        color = WarmIvory,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = SlateLight,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (item.tags.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = item.tags.joinToString(" • ") { "#$it" },
                        color = SlateMuted,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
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
    onToggleFavorite: () -> Unit,
    onDismiss: () -> Unit,
    onCopy: (String, String) -> Unit,
    onEdit: () -> Unit,
    onMoveToTrash: () -> Unit
) {
    var revealSecret by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }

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

    val usernameLabel = when (item.category) {
        VaultCategory.PASSWORD -> "Username / Email"
        VaultCategory.CARD -> "Cardholder Name"
        VaultCategory.IDENTITY -> "Full Name / Holder"
        VaultCategory.API_KEY -> "Provider / Account"
        VaultCategory.NOTE -> "Label"
    }
    val secretLabel = primarySecretLabel(item.category)
    val secondaryLabel = when (item.category) {
        VaultCategory.PASSWORD -> "Recovery / 2FA Code"
        VaultCategory.CARD -> "CVV / PIN"
        VaultCategory.IDENTITY -> "Issue / Expiry Date"
        VaultCategory.API_KEY -> "Secret Key"
        VaultCategory.NOTE -> "Key / Passphrase"
    }
    val extraLabel = when (item.category) {
        VaultCategory.PASSWORD -> "Website / Notes"
        VaultCategory.CARD -> "Expiry / Bank"
        VaultCategory.IDENTITY -> "Issuing Country / Notes"
        VaultCategory.API_KEY -> "Environment / Endpoint"
        VaultCategory.NOTE -> "Context"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SlateSurface,
        titleContentColor = WarmIvory,
        textContentColor = SlateIce,
        shape = RoundedCornerShape(18.dp),
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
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
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        imageVector = if (item.isFavorite) Icons.Filled.Star else Icons.Outlined.StarOutline,
                        contentDescription = "Toggle Favorite",
                        tint = if (item.isFavorite) AmberPrimary else SlateLight
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (item.category == VaultCategory.CARD && item.secret.isNotBlank()) {
                    val network = CardUtils.detectNetwork(item.secret)
                    val luhnValid = CardUtils.isValidLuhn(item.secret)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = network.displayName,
                            color = AmberSoft,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(AmberDeep)
                                .border(1.dp, AmberBorder, RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                        Text(
                            text = if (luhnValid) "Luhn Valid" else "Luhn Unverified",
                            color = if (luhnValid) AmberSoft else WarmCoral,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(SlateDark)
                                .border(1.dp, SlateHighlight, RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                if (item.username.isNotBlank()) {
                    DetailField(
                        label = usernameLabel,
                        value = item.username,
                        onCopy = { onCopy(usernameLabel, item.username) }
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

                if (item.tags.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        item.tags.forEach { tag ->
                            Text(
                                text = "#$tag",
                                color = SlateIce,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(SlateDark)
                                    .border(1.dp, SlateHighlight, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                if (item.passwordHistory.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(SlateDark)
                            .border(1.dp, SlateHighlight, RoundedCornerShape(10.dp))
                            .clickable { showHistory = !showHistory }
                            .padding(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Password History (${item.passwordHistory.size})",
                                color = AmberSoft,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Icon(
                                imageVector = if (showHistory) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                contentDescription = null,
                                tint = SlateLight,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        if (showHistory) {
                            Spacer(modifier = Modifier.height(8.dp))
                            val fmt = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.US) }
                            item.passwordHistory.forEach { entry ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (revealSecret) entry.password else "••••••••",
                                            color = WarmIvory,
                                            fontSize = 12.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                        Text(
                                            text = "Changed ${fmt.format(Date(entry.changedAtMs))}",
                                            color = SlateMuted,
                                            fontSize = 10.sp
                                        )
                                    }
                                    IconButton(
                                        onClick = { onCopy("Previous Password", entry.password) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.ContentCopy,
                                            contentDescription = "Copy historical password",
                                            tint = AmberLight,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onEdit,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberPrimary,
                    contentColor = SlateDeep
                )
            ) {
                Text("Edit", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onMoveToTrash) {
                    Text("Trash", color = WarmCoral)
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
    onGeneratePassphrase: () -> String,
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
    var tagsInput by remember { mutableStateOf(existingItem?.tags?.joinToString(", ") ?: "") }
    var isFavorite by remember { mutableStateOf(existingItem?.isFavorite ?: false) }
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (existingItem == null) "New Encrypted Item" else "Edit Vault Item",
                    color = WarmIvory,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
                IconButton(onClick = { isFavorite = !isFavorite }) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Filled.Star else Icons.Outlined.StarOutline,
                        contentDescription = "Favorite",
                        tint = if (isFavorite) AmberPrimary else SlateLight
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    VaultCategory.entries.forEach { cat ->
                        val selected = category == cat
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) AmberSurface else SlateDark)
                                .border(
                                    1.dp,
                                    if (selected) AmberPrimary else SlateHighlight,
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable { category = cat }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = cat.shortLabel,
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
                            Text(
                                when (category) {
                                    VaultCategory.CARD -> "Cardholder Name"
                                    VaultCategory.IDENTITY -> "Full Name / Holder"
                                    VaultCategory.API_KEY -> "Provider (AWS, OpenAI, Stripe...)"
                                    else -> "Username / Email"
                                }
                            )
                        },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = { Text(primarySecretLabel(category)) },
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

                if (category == VaultCategory.CARD && secret.length >= 4) {
                    val network = CardUtils.detectNetwork(secret)
                    val luhn = CardUtils.isValidLuhn(secret)
                    Text(
                        text = "${network.displayName} • ${if (luhn) "Valid Luhn checksum" else "Enter full valid card number"}",
                        color = if (luhn) AmberSoft else SlateLight,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                if (category == VaultCategory.PASSWORD) {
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
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                secret = onGeneratePassword()
                                showSecret = true
                            },
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(1.dp, AmberBorder),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = AmberDeep,
                                contentColor = AmberSoft
                            ),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text("16-char Random", fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                secret = onGeneratePassphrase()
                                showSecret = true
                            },
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(1.dp, SlateHighlight),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = SlateDark,
                                contentColor = SlateIce
                            ),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text("Diceware Words", fontSize = 11.sp)
                        }
                    }
                }

                OutlinedTextField(
                    value = secondarySecret,
                    onValueChange = { secondarySecret = it },
                    label = {
                        Text(
                            when (category) {
                                VaultCategory.PASSWORD -> "2FA TOTP Base32 Secret / Recovery"
                                VaultCategory.CARD -> "CVV / PIN"
                                VaultCategory.IDENTITY -> "Issue / Expiry Date"
                                VaultCategory.API_KEY -> "Secret Key (optional)"
                                VaultCategory.NOTE -> "Passphrase / Key (optional)"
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
                                VaultCategory.CARD -> "Expiry (MM/YY) / Bank"
                                VaultCategory.IDENTITY -> "Issuing Country / Authority"
                                VaultCategory.API_KEY -> "Environment (Prod/Dev) & Endpoint"
                                VaultCategory.NOTE -> "Context / Summary"
                            }
                        )
                    },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = tagsInput,
                    onValueChange = { tagsInput = it },
                    label = { Text("Tags (comma separated, e.g. work, finance)") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsedTags = tagsInput.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                    val item = existingItem?.copy(
                        category = category,
                        title = title,
                        username = username,
                        secret = secret,
                        secondarySecret = secondarySecret,
                        extraInfo = extraInfo,
                        isFavorite = isFavorite,
                        tags = parsedTags
                    ) ?: VaultItem(
                        category = category,
                        title = title,
                        username = username,
                        secret = secret,
                        secondarySecret = secondarySecret,
                        extraInfo = extraInfo,
                        isFavorite = isFavorite,
                        tags = parsedTags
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
