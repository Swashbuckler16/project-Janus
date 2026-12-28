package com.atharva.securevault.util

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Copies vault secrets with Android's EXTRA_IS_SENSITIVE flag (hiding them from
 * Android 13+ clipboard preview popups) and automatically clears the clipboard after 30s.
 */
class SecureClipboardManager(context: Context) {

    companion object {
        const val AUTO_CLEAR_DELAY_MS = 30_000L
        private const val CLIP_LABEL = "SecureVault Secret"
    }

    private val clipboard = context.applicationContext
        .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var clearJob: Job? = null

    fun copySecret(value: String, autoClearMs: Long = AUTO_CLEAR_DELAY_MS) {
        val clip = ClipData.newPlainText(CLIP_LABEL, value).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                description.extras = PersistableBundle().apply {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
            }
        }
        clipboard.setPrimaryClip(clip)

        clearJob?.cancel()
        clearJob = scope.launch {
            delay(autoClearMs)
            clearIfStillOwned()
        }
    }

    fun clearIfStillOwned() {
        clearJob?.cancel()
        clearJob = null
        val currentLabel = clipboard.primaryClipDescription?.label
        if (currentLabel == CLIP_LABEL) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                clipboard.clearPrimaryClip()
            } else {
                clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        }
    }
}
