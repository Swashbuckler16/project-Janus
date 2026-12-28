package com.atharva.securevault.lab

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atharva.securevault.DefenseMode
import com.atharva.securevault.authentication.ResearchAuthenticator
import com.atharva.securevault.network.LabRequestEvent
import com.atharva.securevault.network.LabServer
import com.atharva.securevault.security.LabPinStore
import com.atharva.securevault.security.crypto.HashAlgorithm
import com.atharva.securevault.ui.components.PinDotsIndicator
import com.atharva.securevault.ui.components.PinKeypad
import com.atharva.securevault.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ResearchModeScreen(
    onBack: () -> Unit,
    onAuthenticated: () -> Unit
) {
    var pin by remember { mutableStateOf("") }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    val authenticator = remember { ResearchAuthenticator() }

    fun onKeyClick(digit: String) {
        if (digit == "⌫") {
            if (pin.isNotEmpty()) {
                pin = pin.dropLast(1)
                isError = false
                feedbackMessage = null
            }
        } else if (pin.length < 4) {
            val newPin = pin + digit
            pin = newPin
            isError = false
            feedbackMessage = null

            if (newPin.length == 4) {
                if (authenticator.verify(newPin)) {
                    feedbackMessage = null
                    onAuthenticated()
                } else {
                    isError = true
                    feedbackMessage = "Incorrect passkey, please try again"
                    pin = ""
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SlateDeep)
            .systemBarsPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(SlateSurface)
                    .border(1.dp, SlateHighlight, CircleShape)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "Back",
                    tint = WarmIvory
                )
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(AmberSurface)
                    .border(1.dp, AmberBorder, RoundedCornerShape(20.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.VpnKey,
                    contentDescription = null,
                    tint = AmberLight,
                    modifier = Modifier.size(28.dp)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Security Lab Access",
                color = WarmIvory,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = feedbackMessage ?: "Enter the 4-digit lab passkey",
                color = if (isError) WarmCoral else SlateLight,
                fontSize = 14.sp
            )

            Spacer(modifier = Modifier.height(26.dp))

            PinDotsIndicator(pinLength = pin.length, isError = isError)
        }

        PinKeypad(onKeyClick = ::onKeyClick)

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
fun SecurityLabScreen(
    onBack: () -> Unit,
    labServer: LabServer
) {
    val context = LocalContext.current
    val pinStore = remember { LabPinStore(context) }
    val scope = rememberCoroutineScope()

    var targetPin by remember { mutableStateOf(pinStore.getConfiguredPin() ?: "") }
    var saveMessage by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    var selectedAlgorithm by remember { mutableStateOf(pinStore.getActiveAlgorithm()) }
    val attempts by labServer.attempts.collectAsState()
    val blockedAttempts by labServer.blockedAttempts.collectAsState()
    val lastResponseMs by labServer.lastResponseTime.collectAsState()
    val recentEvents by labServer.recentEvents.collectAsState()
    val defenseMode by labServer.defenseMode.collectAsState()
    val defenseState by labServer.defenseManager.defenseState.collectAsState()
    val deviceIp = remember { resolveLocalIpv4() }
    val scrollState = rememberScrollState()

    fun persistPinAsync(pinToSave: String, algorithm: HashAlgorithm, successText: String) {
        isSaving = true
        saveMessage = "Updating..."
        scope.launch {
            withContext(Dispatchers.Default) {
                pinStore.savePin(pinToSave, algorithm, persistPlaintextForLab = true)
            }
            labServer.resetAttempts()
            isSaving = false
            saveMessage = successText
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SlateDeep)
            .systemBarsPadding()
            .verticalScroll(scrollState)
            .padding(horizontal = 20.dp, vertical = 20.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(SlateSurface)
                    .border(1.dp, SlateHighlight, CircleShape)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "Back",
                    tint = WarmIvory
                )
            }

            Text(
                text = "Security Lab",
                color = WarmIvory,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )

            IconButton(
                onClick = {
                    labServer.resetAttempts()
                    saveMessage = "Activity & lockouts reset"
                },
                modifier = Modifier
                    .clip(CircleShape)
                    .background(SlateSurface)
                    .border(1.dp, SlateHighlight, CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = "Reset",
                    tint = AmberLight
                )
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Live Daemon Endpoint Banner
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(AmberDeep, shape = RoundedCornerShape(14.dp))
                .border(1.dp, AmberBorder, RoundedCornerShape(14.dp))
                .padding(14.dp)
        ) {
            Column {
                Text(
                    text = "EMBEDDED LAB DAEMON • ONLINE",
                    color = AmberLight,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "http://$deviceIp:8080/lab/verify",
                    color = WarmIvory,
                    fontSize = 14.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "USB tip: adb forward tcp:8080 tcp:8080 • Control: X-Lab-Pin: 2468",
                    color = SlateLight,
                    fontSize = 11.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = "Vault Target PIN",
            color = WarmCream,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Set the 4-digit passcode used for benchmark evaluation (port 8080)",
            color = SlateLight,
            fontSize = 12.sp
        )

        Spacer(modifier = Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(SlateSurface, shape = RoundedCornerShape(14.dp))
                .border(1.dp, SlateHighlight, RoundedCornerShape(14.dp))
                .padding(16.dp)
        ) {
            Column {
                OutlinedTextField(
                    value = targetPin,
                    onValueChange = { value ->
                        if (value.length <= 4 && value.all { it.isDigit() }) {
                            targetPin = value
                            saveMessage = null
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Enter 4-digit PIN", color = SlateMuted) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = WarmIvory,
                        unfocusedTextColor = WarmIvory,
                        focusedBorderColor = AmberPrimary,
                        unfocusedBorderColor = SlateHighlight,
                        focusedContainerColor = SlateDark,
                        unfocusedContainerColor = SlateDark
                    ),
                    textStyle = LocalTextStyle.current.copy(
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 3.sp
                    )
                )

                Spacer(modifier = Modifier.height(12.dp))

                Button(
                    onClick = {
                        if (targetPin.length == 4) {
                            persistPinAsync(targetPin, selectedAlgorithm, "PIN updated successfully")
                        } else {
                            saveMessage = "Please enter 4 digits"
                        }
                    },
                    enabled = !isSaving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AmberPrimary,
                        contentColor = SlateDeep
                    )
                ) {
                    Text(
                        text = if (isSaving) "Saving..." else "Save PIN",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (saveMessage != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = saveMessage!!,
                        color = AmberSoft,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "Key Derivation Algorithm",
            color = WarmCream,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AlgoChip(
                modifier = Modifier.weight(1f),
                title = "PBKDF2",
                subtitle = "100k • Salted",
                isSelected = selectedAlgorithm == HashAlgorithm.PBKDF2_HMAC_SHA256,
                onClick = {
                    selectedAlgorithm = HashAlgorithm.PBKDF2_HMAC_SHA256
                    if (targetPin.length == 4 && !isSaving) {
                        persistPinAsync(targetPin, HashAlgorithm.PBKDF2_HMAC_SHA256, "Switched to PBKDF2")
                    }
                }
            )

            AlgoChip(
                modifier = Modifier.weight(1f),
                title = "SHA-256",
                subtitle = "Legacy • Baseline",
                isSelected = selectedAlgorithm == HashAlgorithm.LEGACY_SHA256,
                onClick = {
                    selectedAlgorithm = HashAlgorithm.LEGACY_SHA256
                    if (targetPin.length == 4 && !isSaving) {
                        persistPinAsync(targetPin, HashAlgorithm.LEGACY_SHA256, "Switched to Legacy SHA-256")
                    }
                }
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "Defense Policy",
            color = WarmCream,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(modifier = Modifier.height(10.dp))

        DefenseModeRow(
            title = "Enterprise Token Bucket",
            subtitle = "Multi-tier throttle & exponential lockout",
            isSelected = defenseMode == DefenseMode.ENTERPRISE_TOKEN_BUCKET,
            onClick = { labServer.setDefenseMode(DefenseMode.ENTERPRISE_TOKEN_BUCKET) }
        )

        Spacer(modifier = Modifier.height(8.dp))

        DefenseModeRow(
            title = "Sliding Window",
            subtitle = "Limits attempts to 5 req / 10s",
            isSelected = defenseMode == DefenseMode.SLIDING_WINDOW,
            onClick = { labServer.setDefenseMode(DefenseMode.SLIDING_WINDOW) }
        )

        Spacer(modifier = Modifier.height(8.dp))

        DefenseModeRow(
            title = "Off (Baseline)",
            subtitle = "No rate limiting for throughput benchmarks",
            isSelected = defenseMode == DefenseMode.NONE,
            onClick = { labServer.setDefenseMode(DefenseMode.NONE) }
        )

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "Live Attack Monitor",
            color = WarmCream,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(modifier = Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(SlateSurface, shape = RoundedCornerShape(14.dp))
                .border(1.dp, SlateHighlight, RoundedCornerShape(14.dp))
                .padding(16.dp)
        ) {
            Column {
                // Live 4-metric grid
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    LiveStatCell(label = "Verified", value = "$attempts", highlight = false)
                    LiveStatCell(label = "429 Blocked", value = "$blockedAttempts", highlight = blockedAttempts > 0)
                    LiveStatCell(label = "Failed", value = "${defenseState.failedAttempts}", highlight = defenseState.failedAttempts >= 4)
                    LiveStatCell(label = "Last ms", value = "$lastResponseMs", highlight = false)
                }

                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = OutlineVariantDark)
                Spacer(modifier = Modifier.height(12.dp))

                DiagRow(label = "Active Tier", value = defenseState.tier.displayName)
                Spacer(modifier = Modifier.height(8.dp))

                val tokenFraction = (defenseState.remainingTokens / 5.0).toFloat().coerceIn(0f, 1f)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = "Token Bucket Capacity", color = SlateLight, fontSize = 12.sp)
                    Text(
                        text = String.format(Locale.US, "%.1f / 5.0", defenseState.remainingTokens),
                        color = AmberSoft,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { tokenFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = if (tokenFraction < 0.25f) WarmCoral else AmberPrimary,
                    trackColor = SlateDark
                )

                if (recentEvents.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(14.dp))
                    HorizontalDivider(color = OutlineVariantDark)
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Recent Incoming Probes",
                        color = SlateIce,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
                    recentEvents.take(8).forEach { ev ->
                        LiveEventRow(event = ev, timeLabel = fmt.format(Date(ev.timestampMs)))
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                OutlinedButton(
                    onClick = {
                        labServer.resetAttempts()
                        saveMessage = "Activity & lockouts reset"
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = SlateElevated,
                        contentColor = WarmIvory
                    ),
                    border = BorderStroke(1.dp, SlateHighlight)
                ) {
                    Text(text = "Reset Activity & Lockouts", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun AlgoChip(
    modifier: Modifier = Modifier,
    title: String,
    subtitle: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (isSelected) AmberSurface else SlateSurface)
            .border(
                1.dp,
                if (isSelected) AmberPrimary else SlateHighlight,
                RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        Column {
            Text(
                text = title,
                color = if (isSelected) AmberSoft else WarmIvory,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = subtitle,
                color = if (isSelected) WarmCream else SlateLight,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun DefenseModeRow(
    title: String,
    subtitle: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (isSelected) AmberSurface else SlateSurface)
            .border(
                1.dp,
                if (isSelected) AmberPrimary else SlateHighlight,
                RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(
                selected = isSelected,
                onClick = onClick,
                colors = RadioButtonDefaults.colors(
                    selectedColor = AmberPrimary,
                    unselectedColor = SlateLight
                )
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column {
                Text(
                    text = title,
                    color = if (isSelected) AmberSoft else WarmIvory,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = subtitle,
                    color = SlateLight,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun DiagRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = SlateLight, fontSize = 13.sp)
        Text(text = value, color = WarmIvory, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun LiveStatCell(label: String, value: String, highlight: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            color = if (highlight) WarmCoral else WarmIvory,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold
        )
        Text(text = label, color = SlateMuted, fontSize = 10.sp)
    }
}

@Composable
private fun LiveEventRow(event: LabRequestEvent, timeLabel: String) {
    val statusText = when {
        event.httpStatus == 429 -> "429 BLOCKED"
        event.isSuccess -> "200 CRACKED"
        else -> "200 FAIL"
    }
    val statusColor = when {
        event.httpStatus == 429 -> WarmCoral
        event.isSuccess -> AmberPrimary
        else -> SlateLight
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$timeLabel  PIN ${event.candidatePin}",
            color = WarmIvory,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace
        )
        Text(
            text = "$statusText (${event.responseTimeMs}ms)",
            color = statusColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace
        )
    }
}

private fun resolveLocalIpv4(): String {
    return runCatching {
        val interfaces = NetworkInterface.getNetworkInterfaces()
        while (interfaces != null && interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            if (iface.isLoopback || !iface.isUp) continue
            val addrs = iface.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    return addr.hostAddress ?: "127.0.0.1"
                }
            }
        }
        "127.0.0.1"
    }.getOrDefault("127.0.0.1")
}
