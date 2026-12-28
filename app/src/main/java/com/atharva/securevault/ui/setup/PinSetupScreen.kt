package com.atharva.securevault.ui.setup

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atharva.securevault.ui.components.PinDotsIndicator
import com.atharva.securevault.ui.components.PinKeypad
import com.atharva.securevault.ui.theme.*

@Composable
fun PinSetupScreen(
    viewModel: PinSetupViewModel,
    isChangeFlow: Boolean = false,
    onBack: (() -> Unit)? = null,
    onCompleted: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()

    LaunchedEffect(viewModel) {
        viewModel.setupCompleted.collect {
            onCompleted()
        }
    }

    val title = when {
        uiState.step == SetupStep.CONFIRM -> "Confirm Vault PIN"
        isChangeFlow -> "Set New Vault PIN"
        else -> "Create Vault PIN"
    }

    val subtitle = when {
        uiState.isSaving -> "Securing PIN with hardware Keystore..."
        uiState.errorMessage != null -> uiState.errorMessage!!
        uiState.step == SetupStep.CONFIRM -> "Re-enter your 4-digit PIN to confirm"
        else -> "Protected with PBKDF2 (100k rounds) & AES-256-GCM"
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
            if (onBack != null) {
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
            } else {
                Spacer(modifier = Modifier.height(48.dp))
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
                    imageVector = Icons.Outlined.Key,
                    contentDescription = null,
                    tint = AmberLight,
                    modifier = Modifier.size(28.dp)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = title,
                color = WarmIvory,
                fontSize = 23.sp,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = subtitle,
                color = if (uiState.isError) WarmCoral else SlateLight,
                fontSize = 13.sp
            )

            Spacer(modifier = Modifier.height(26.dp))

            PinDotsIndicator(
                pinLength = uiState.enteredPin.length,
                isError = uiState.isError
            )
        }

        PinKeypad(
            enabled = !uiState.isSaving,
            onKeyClick = viewModel::onKeyPress
        )

        Spacer(modifier = Modifier.height(4.dp))
    }
}
