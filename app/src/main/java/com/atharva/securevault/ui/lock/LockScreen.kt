package com.atharva.securevault.ui.lock

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import com.atharva.securevault.auth.BiometricPromptController
import com.atharva.securevault.ui.components.PinDotsIndicator
import com.atharva.securevault.ui.components.PinKeypad
import com.atharva.securevault.ui.theme.*

@Composable
fun LockScreen(
    viewModel: LockViewModel,
    isLabAvailable: Boolean,
    biometricController: BiometricPromptController,
    onUnlocked: () -> Unit,
    onBiometricUnlocked: () -> Unit,
    onOpenLab: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val biometricEnabled by biometricController.isEnabled.collectAsState()
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    var biometricMessage by remember { mutableStateOf<String?>(null) }

    val showBiometricButton = biometricEnabled &&
        biometricController.isStrongBiometricAvailable() &&
        uiState.isKeypadEnabled &&
        activity != null

    LaunchedEffect(viewModel) {
        viewModel.unlockEvents.collect {
            onUnlocked()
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
        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(AmberPrimary)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isLabAvailable) "Project Janus Lab" else "SecureVault",
                    color = WarmIvory,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (isLabAvailable) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(SlateSurface)
                        .border(1.dp, SlateHighlight, RoundedCornerShape(20.dp))
                        .clickable { onOpenLab() }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = "Security Lab",
                        tint = AmberLight,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Security Lab",
                        color = SlateIce,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(SlateSurface)
                        .border(1.dp, SlateHighlight, RoundedCornerShape(20.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Shield,
                        contentDescription = null,
                        tint = AmberLight,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Offline Vault",
                        color = SlateIce,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // Center Greeting & PIN Indicators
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
                    imageVector = Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = AmberLight,
                    modifier = Modifier.size(28.dp)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Welcome Back",
                color = WarmIvory,
                fontSize = 23.sp,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = biometricMessage ?: uiState.statusText,
                color = if (uiState.isError || uiState.isLockedOut || biometricMessage != null) WarmCoral else SlateLight,
                fontSize = 14.sp,
                fontWeight = FontWeight.Normal
            )

            Spacer(modifier = Modifier.height(26.dp))

            PinDotsIndicator(
                pinLength = uiState.enteredPin.length,
                isError = uiState.isError
            )

            if (showBiometricButton) {
                Spacer(modifier = Modifier.height(20.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .background(AmberSurface)
                        .border(1.dp, AmberBorder, RoundedCornerShape(22.dp))
                        .clickable {
                            biometricMessage = null
                            activity?.let { host ->
                                biometricController.promptToUnlock(
                                    activity = host,
                                    onSuccess = onBiometricUnlocked,
                                    onError = { msg -> biometricMessage = msg }
                                )
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Fingerprint,
                        contentDescription = "Unlock with Biometrics",
                        tint = AmberLight,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Unlock with Biometrics",
                        color = AmberSoft,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        PinKeypad(
            enabled = uiState.isKeypadEnabled,
            onKeyClick = { digit ->
                biometricMessage = null
                viewModel.onKeyPress(digit)
            }
        )

        Spacer(modifier = Modifier.height(4.dp))
    }
}
