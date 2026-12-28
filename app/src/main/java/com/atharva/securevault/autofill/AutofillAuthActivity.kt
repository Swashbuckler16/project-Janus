package com.atharva.securevault.autofill

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import com.atharva.securevault.SecureVaultApplication
import com.atharva.securevault.ui.lock.LockScreen
import com.atharva.securevault.ui.lock.LockViewModel
import com.atharva.securevault.ui.theme.SecureVaultTheme
import com.atharva.securevault.ui.theme.SlateDeep

/**
 * Authentication gateway launched by Android's Autofill Framework when the vault is locked.
 * Unlocks the vault via PIN or hardware Biometric CryptoObject and returns matched datasets
 * via [AutofillManager.EXTRA_AUTHENTICATION_RESULT].
 */
@RequiresApi(Build.VERSION_CODES.O)
class AutofillAuthActivity : FragmentActivity() {

    companion object {
        const val EXTRA_USERNAME_ID = "extra_username_id"
        const val EXTRA_PASSWORD_ID = "extra_password_id"
        const val EXTRA_WEB_DOMAIN = "extra_web_domain"
        const val EXTRA_PACKAGE_NAME = "extra_package_name"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        val container = (application as SecureVaultApplication).container
        val fields = extractFieldsFromIntent(intent)

        val lockViewModel = ViewModelProvider(
            this,
            LockViewModel.factory(
                defenseManager = container.defenseManager,
                pinAuthenticator = container.pinAuthenticator
            )
        )[LockViewModel::class.java]

        fun completeAutofillAfterAuth() {
            container.vaultRepository.unlockVault()
            container.sessionManager.unlock()

            val response = AutofillHelper.buildFillResponse(
                context = this,
                fields = fields,
                allItems = container.vaultRepository.items.value
            )

            val replyIntent = Intent().apply {
                putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, response)
            }
            setResult(Activity.RESULT_OK, replyIntent)
            finish()
        }

        setContent {
            SecureVaultTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = SlateDeep
                ) {
                    LockScreen(
                        viewModel = lockViewModel,
                        isLabAvailable = false,
                        biometricController = container.biometricController,
                        onUnlocked = { completeAutofillAfterAuth() },
                        onBiometricUnlocked = {
                            container.defenseManager.recordAttemptResult(isSuccess = true)
                            completeAutofillAfterAuth()
                        },
                        onOpenLab = {}
                    )
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun extractFieldsFromIntent(intent: Intent): ParsedAutofillFields {
        val usernameId: AutofillId? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_USERNAME_ID, AutofillId::class.java)
        } else {
            intent.getParcelableExtra(EXTRA_USERNAME_ID)
        }
        val passwordId: AutofillId? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_PASSWORD_ID, AutofillId::class.java)
        } else {
            intent.getParcelableExtra(EXTRA_PASSWORD_ID)
        }
        return ParsedAutofillFields(
            usernameId = usernameId,
            passwordId = passwordId,
            webDomain = intent.getStringExtra(EXTRA_WEB_DOMAIN),
            packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME)
        )
    }
}
