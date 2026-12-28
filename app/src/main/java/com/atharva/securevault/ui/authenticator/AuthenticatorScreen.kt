package com.atharva.securevault.ui.authenticator

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atharva.securevault.ui.theme.*
import com.atharva.securevault.ui.vault.VaultViewModel
import com.atharva.securevault.vault.crypto.OtpAuthUriParser
import com.atharva.securevault.vault.model.VaultCategory
import com.atharva.securevault.vault.model.VaultItem
import kotlinx.coroutines.delay

@Composable
fun AuthenticatorScreen(
    viewModel: VaultViewModel,
    onBack: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var showAddTokenDialog by remember { mutableStateOf(false) }

    // Tick every second to keep all live TOTP codes & progress bars synchronized
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val totpItems = remember(uiState.items) {
        uiState.items.filter { item ->
            item.secondarySecret.isNotBlank() && viewModel.isTotpSecret(item.secondarySecret)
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
                onClick = { showAddTokenDialog = true },
                containerColor = AmberPrimary,
                contentColor = SlateDeep,
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(imageVector = Icons.Outlined.Add, contentDescription = "Add 2FA Token")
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

            // Top Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(SlateSurface)
                        .border(1.dp, SlateHighlight, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = WarmIvory,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "2FA Authenticator",
                        color = WarmIvory,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "RFC 6238 Live TOTP • ${totpItems.size} active",
                        color = SlateLight,
                        fontSize = 11.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            if (totpItems.isEmpty()) {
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
                                imageVector = Icons.Outlined.QrCode2,
                                contentDescription = null,
                                tint = AmberLight,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "No 2FA Tokens Yet",
                            color = WarmIvory,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Tap + to paste an otpauth://totp/... URI or a Base32 secret key.",
                            color = SlateLight,
                            fontSize = 13.sp
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 88.dp)
                ) {
                    items(totpItems, key = { it.id }) { item ->
                        val totp = viewModel.generateTotp(item.secondarySecret, nowMs)
                        if (totp != null) {
                            val formattedCode = when (totp.code.length) {
                                6 -> "${totp.code.substring(0, 3)} ${totp.code.substring(3)}"
                                8 -> "${totp.code.substring(0, 4)} ${totp.code.substring(4)}"
                                else -> totp.code
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(SlateSurface)
                                    .border(1.dp, SlateHighlight, RoundedCornerShape(16.dp))
                                    .clickable { viewModel.copySecret("${item.title} 2FA", totp.code) }
                                    .padding(16.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.title,
                                            color = WarmIvory,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (item.username.isNotBlank()) {
                                            Text(
                                                text = item.username,
                                                color = SlateLight,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(AmberDeep)
                                            .border(1.dp, AmberBorder, RoundedCornerShape(8.dp))
                                            .padding(horizontal = 8.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = "${totp.algorithmLabel} • ${totp.remainingSeconds}s",
                                            color = if (totp.remainingSeconds <= 5) WarmCoral else AmberSoft,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = formattedCode,
                                        color = WarmIvory,
                                        fontSize = 28.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        letterSpacing = 3.sp
                                    )
                                    Icon(
                                        imageVector = Icons.Outlined.ContentCopy,
                                        contentDescription = "Copy Code",
                                        tint = AmberLight,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                LinearProgressIndicator(
                                    progress = { totp.remainingSeconds.toFloat() / totp.periodSeconds.toFloat() },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(5.dp)
                                        .clip(RoundedCornerShape(3.dp)),
                                    color = if (totp.remainingSeconds <= 5) WarmCoral else AmberPrimary,
                                    trackColor = SlateDark
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddTokenDialog) {
        AddTotpTokenDialog(
            isValidTotp = viewModel::isTotpSecret,
            onDismiss = { showAddTokenDialog = false },
            onSave = { title, account, secretOrUri ->
                viewModel.saveItem(
                    VaultItem(
                        category = VaultCategory.PASSWORD,
                        title = title,
                        username = account,
                        secondarySecret = secretOrUri.trim(),
                        tags = listOf("2fa")
                    )
                )
                showAddTokenDialog = false
            }
        )
    }
}

@Composable
private fun AddTotpTokenDialog(
    isValidTotp: (String) -> Boolean,
    onDismiss: () -> Unit,
    onSave: (title: String, account: String, secretOrUri: String) -> Unit
) {
    var secretOrUri by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var account by remember { mutableStateOf("") }

    val parsedUri = remember(secretOrUri) { OtpAuthUriParser.parse(secretOrUri) }
    val valid = remember(secretOrUri) { isValidTotp(secretOrUri) }

    LaunchedEffect(parsedUri) {
        if (parsedUri != null) {
            if (title.isBlank() && parsedUri.issuer.isNotBlank()) {
                title = parsedUri.issuer
            }
            if (account.isBlank() && parsedUri.account.isNotBlank()) {
                account = parsedUri.account
            }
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
                text = "Add 2FA Authenticator",
                color = WarmIvory,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = secretOrUri,
                    onValueChange = { secretOrUri = it },
                    label = { Text("otpauth:// URI or Base32 Secret *") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                if (parsedUri != null) {
                    Text(
                        text = "Detected ${parsedUri.algorithmLabel} • ${parsedUri.digits} digits • ${parsedUri.periodSeconds}s",
                        color = AmberSoft,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                } else if (secretOrUri.isNotBlank() && !valid) {
                    Text(
                        text = "Enter a valid otpauth://totp/... URI or 16+ char Base32 secret",
                        color = WarmCoral,
                        fontSize = 11.sp
                    )
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Service / Issuer *") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = account,
                    onValueChange = { account = it },
                    label = { Text("Account / Email (optional)") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title.trim(), account.trim(), secretOrUri.trim()) },
                enabled = valid && title.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberPrimary,
                    contentColor = SlateDeep
                )
            ) {
                Text("Save Token", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = SlateLight)
            }
        }
    )
}
