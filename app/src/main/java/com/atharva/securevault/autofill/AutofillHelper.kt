package com.atharva.securevault.autofill

import android.app.assist.AssistStructure
import android.content.Context
import android.os.Build
import android.service.autofill.Dataset
import android.service.autofill.FillResponse
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import com.atharva.securevault.R
import com.atharva.securevault.vault.autofill.AutofillMatcher
import com.atharva.securevault.vault.model.VaultCategory
import com.atharva.securevault.vault.model.VaultItem

@RequiresApi(Build.VERSION_CODES.O)
data class ParsedAutofillFields(
    val usernameId: AutofillId? = null,
    val passwordId: AutofillId? = null,
    val webDomain: String? = null,
    val packageName: String? = null
) {
    val autofillIds: Array<AutofillId>
        get() = listOfNotNull(usernameId, passwordId).toTypedArray()

    val hasFillableFields: Boolean
        get() = usernameId != null || passwordId != null
}

@RequiresApi(Build.VERSION_CODES.O)
object AutofillHelper {

    fun parseStructure(structure: AssistStructure): ParsedAutofillFields {
        var usernameId: AutofillId? = null
        var passwordId: AutofillId? = null
        var webDomain: String? = null
        val pkgName = structure.activityComponent?.packageName

        fun traverse(node: AssistStructure.ViewNode) {
            if (webDomain == null && !node.webDomain.isNullOrBlank()) {
                webDomain = node.webDomain
            }

            val autofillId = node.autofillId
            if (autofillId != null && node.autofillType != View.AUTOFILL_TYPE_NONE) {
                val hints = node.autofillHints?.map { it.lowercase() }.orEmpty()
                val idEntry = node.idEntry?.lowercase().orEmpty()
                val hintText = node.hint?.lowercase().orEmpty()
                val htmlAttrs = node.htmlInfo?.attributes?.associate {
                    it.first.lowercase() to it.second.lowercase()
                }.orEmpty()
                val inputType = node.inputType
                val variation = inputType and InputType.TYPE_MASK_VARIATION

                val isPassword = hints.any { it.contains("password") } ||
                    htmlAttrs["type"] == "password" ||
                    htmlAttrs["autocomplete"]?.contains("password") == true ||
                    variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD ||
                    idEntry.contains("pass") || idEntry.contains("pwd") ||
                    hintText.contains("password")

                val isUsername = !isPassword && (
                    hints.any { it.contains("username") || it.contains("email") } ||
                        htmlAttrs["type"] == "email" ||
                        htmlAttrs["autocomplete"]?.contains("username") == true ||
                        htmlAttrs["autocomplete"]?.contains("email") == true ||
                        variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                        variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
                        idEntry.contains("user") || idEntry.contains("email") || idEntry.contains("login") ||
                        hintText.contains("email") || hintText.contains("username")
                    )

                if (isPassword && passwordId == null) {
                    passwordId = autofillId
                } else if (isUsername && usernameId == null) {
                    usernameId = autofillId
                }
            }

            for (i in 0 until node.childCount) {
                traverse(node.getChildAt(i))
            }
        }

        for (i in 0 until structure.windowNodeCount) {
            traverse(structure.getWindowNodeAt(i).rootViewNode)
        }

        return ParsedAutofillFields(
            usernameId = usernameId,
            passwordId = passwordId,
            webDomain = webDomain,
            packageName = pkgName
        )
    }

    fun buildFillResponse(
        context: Context,
        fields: ParsedAutofillFields,
        allItems: List<VaultItem>
    ): FillResponse? {
        if (!fields.hasFillableFields) return null

        val matched = AutofillMatcher.findMatchingLogins(
            items = allItems,
            webDomain = fields.webDomain,
            packageName = fields.packageName
        )

        val candidates = matched.ifEmpty {
            allItems.filter {
                !it.isTrashed && it.category == VaultCategory.PASSWORD &&
                    (it.username.isNotBlank() || it.secret.isNotBlank())
            }.take(5)
        }

        if (candidates.isEmpty()) return null

        val responseBuilder = FillResponse.Builder()
        var addedAny = false

        for (item in candidates.take(8)) {
            val presentation = createPresentation(
                context = context,
                title = item.title,
                subtitle = item.username.ifBlank { "SecureVault Login" }
            )

            @Suppress("DEPRECATION")
            val datasetBuilder = Dataset.Builder(presentation).apply {
                if (fields.usernameId != null && item.username.isNotBlank()) {
                    setValue(fields.usernameId, AutofillValue.forText(item.username))
                }
                if (fields.passwordId != null && item.secret.isNotBlank()) {
                    setValue(fields.passwordId, AutofillValue.forText(item.secret))
                }
            }
            val hasValue = (fields.usernameId != null && item.username.isNotBlank()) ||
                (fields.passwordId != null && item.secret.isNotBlank())

            if (hasValue) {
                responseBuilder.addDataset(datasetBuilder.build())
                addedAny = true
            }
        }

        return if (addedAny) responseBuilder.build() else null
    }

    fun createPresentation(context: Context, title: String, subtitle: String): RemoteViews {
        return RemoteViews(context.packageName, R.layout.autofill_item).apply {
            setTextViewText(R.id.autofill_title, title)
            setTextViewText(R.id.autofill_subtitle, subtitle)
        }
    }
}
