package com.atharva.securevault.autofill

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import androidx.annotation.RequiresApi
import com.atharva.securevault.SecureVaultApplication

/**
 * Android System AutofillService for SecureVault.
 *
 * - When the vault is unlocked in memory, directly serves matched login datasets.
 * - When locked, returns an authentication-gated FillResponse pointing to [AutofillAuthActivity],
 *   requiring PIN or hardware BiometricPrompt CryptoObject verification before decrypting any credential.
 */
@RequiresApi(Build.VERSION_CODES.O)
class SecureVaultAutofillService : AutofillService() {

    override fun onFillRequest(
        request: FillRequest,
        cancellationSignal: CancellationSignal,
        callback: FillCallback
    ) {
        val structure = request.fillContexts.lastOrNull()?.structure
        if (structure == null) {
            callback.onSuccess(null)
            return
        }

        // Never autofill into SecureVault itself
        if (structure.activityComponent?.packageName == packageName) {
            callback.onSuccess(null)
            return
        }

        val fields = AutofillHelper.parseStructure(structure)
        if (!fields.hasFillableFields) {
            callback.onSuccess(null)
            return
        }

        val container = (application as SecureVaultApplication).container
        if (!container.pinStore.isConfigured()) {
            callback.onSuccess(null)
            return
        }

        // If vault is already unlocked, serve matched datasets immediately
        if (container.sessionManager.isUnlocked.value && container.vaultRepository.isUnlocked.value) {
            val response = AutofillHelper.buildFillResponse(
                context = this,
                fields = fields,
                allItems = container.vaultRepository.items.value
            )
            callback.onSuccess(response)
            return
        }

        // Vault is locked: require hardware-backed PIN/Biometric authentication before decrypting
        val authIntent = Intent(this, AutofillAuthActivity::class.java).apply {
            putExtra(AutofillAuthActivity.EXTRA_USERNAME_ID, fields.usernameId)
            putExtra(AutofillAuthActivity.EXTRA_PASSWORD_ID, fields.passwordId)
            putExtra(AutofillAuthActivity.EXTRA_WEB_DOMAIN, fields.webDomain)
            putExtra(AutofillAuthActivity.EXTRA_PACKAGE_NAME, fields.packageName)
        }

        val flags = PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_MUTABLE
        val pendingIntent = PendingIntent.getActivity(this, 1001, authIntent, flags)

        val presentation = AutofillHelper.createPresentation(
            context = this,
            title = "Unlock SecureVault",
            subtitle = "Authenticate to autofill credentials"
        )

        @Suppress("DEPRECATION")
        val gatedResponse = FillResponse.Builder()
            .setAuthentication(fields.autofillIds, pendingIntent.intentSender, presentation)
            .build()

        callback.onSuccess(gatedResponse)
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        callback.onSuccess()
    }
}
