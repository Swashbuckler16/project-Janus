package com.atharva.securevault.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atharva.securevault.ui.theme.*

data class KeypadKey(val digit: String, val sublabel: String)

@Composable
fun PinDotsIndicator(
    pinLength: Int,
    maxLength: Int = 4,
    isError: Boolean = false
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(maxLength) { index ->
            val isEntered = index < pinLength
            Box(
                modifier = Modifier
                    .size(15.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            isError -> WarmCoral
                            isEntered -> AmberPrimary
                            else -> SlateSurface
                        }
                    )
                    .border(
                        width = 1.5.dp,
                        color = when {
                            isError -> WarmCoral
                            isEntered -> AmberLight
                            else -> SlateHighlight
                        },
                        shape = CircleShape
                    )
            )
        }
    }
}

@Composable
fun PinKeypad(
    enabled: Boolean = true,
    onKeyClick: (String) -> Unit
) {
    val keypadLayout = listOf(
        listOf(KeypadKey("1", ""), KeypadKey("2", "ABC"), KeypadKey("3", "DEF")),
        listOf(KeypadKey("4", "GHI"), KeypadKey("5", "JKL"), KeypadKey("6", "MNO")),
        listOf(KeypadKey("7", "PQRS"), KeypadKey("8", "TUV"), KeypadKey("9", "WXYZ")),
        listOf(KeypadKey("", ""), KeypadKey("0", "+"), KeypadKey("⌫", ""))
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        keypadLayout.forEach { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                row.forEach { key ->
                    if (key.digit.isEmpty()) {
                        Spacer(modifier = Modifier.size(74.dp))
                    } else {
                        TactileKeycap(
                            digit = key.digit,
                            sublabel = key.sublabel,
                            enabled = enabled,
                            onClick = { onKeyClick(key.digit) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TactileKeycap(
    digit: String,
    sublabel: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(74.dp),
        shape = CircleShape,
        contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = SlateSurface,
            contentColor = WarmIvory,
            disabledContainerColor = SlateDark,
            disabledContentColor = SlateMuted
        ),
        border = BorderStroke(1.dp, if (enabled) SlateHighlight else OutlineVariantDark)
    ) {
        if (digit == "⌫") {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.Backspace,
                contentDescription = "Backspace",
                tint = if (enabled) AmberSoft else SlateMuted,
                modifier = Modifier.size(21.dp)
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = digit,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (enabled) WarmIvory else SlateMuted
                )
                if (sublabel.isNotEmpty()) {
                    Text(
                        text = sublabel,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 1.sp,
                        color = if (enabled) SlateLight else SlateMuted
                    )
                }
            }
        }
    }
}
