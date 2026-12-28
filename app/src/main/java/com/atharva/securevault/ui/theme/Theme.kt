package com.atharva.securevault.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val WarmCoolColorScheme = darkColorScheme(
    primary = AmberPrimary,
    onPrimary = SlateDeep,
    primaryContainer = AmberSurface,
    onPrimaryContainer = AmberSoft,
    secondary = SlateLight,
    onSecondary = SlateDeep,
    secondaryContainer = SlateElevated,
    onSecondaryContainer = WarmIvory,
    tertiary = AmberLight,
    onTertiary = SlateDeep,
    background = SlateDeep,
    onBackground = WarmIvory,
    surface = SlateSurface,
    onSurface = WarmIvory,
    surfaceVariant = SlateElevated,
    onSurfaceVariant = SlateLight,
    outline = SlateHighlight,
    outlineVariant = OutlineVariantDark,
    error = WarmCoral,
    onError = SlateDeep
)

@Composable
fun SecureVaultTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = WarmCoolColorScheme,
        typography = Typography,
        content = content
    )
}
