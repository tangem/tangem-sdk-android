package com.tangem.sdk.passwordmanager

import android.app.Activity
import android.content.Context
import androidx.credentials.CreatePasswordRequest
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.GetPasswordOption
import androidx.credentials.PasswordCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import com.tangem.Log
import com.tangem.common.core.ProductType
import kotlinx.coroutines.CancellationException

/**
 * Offers to save an access code to the device password manager through the system Credential Manager sheet,
 * as `Tangem ••0042` for a card or `Tangem Ring ••0042` for a ring.
 *
 * Saving is optional: a declined sheet, a device without a provider or a provider failure is logged and
 * ignored. Call it only after the code has been written to the card.
 */
class AccessCodePasswordSaver internal constructor(
    private val credentialManager: CredentialManager,
    private val offers: AccessCodeSaveOffers,
) {

    constructor(context: Context) : this(
        CredentialManager.create(context),
        SharedPreferencesAccessCodeSaveOffers(context),
    )

    suspend fun offerToSave(activity: Activity, cardId: String, productType: ProductType, accessCode: String) {
        offerToSave(activity, AccessCodeSave(cardId = cardId, productType = productType, accessCode = accessCode))
    }

    @Suppress("TooGenericExceptionCaught")
    internal suspend fun offerToSave(activity: Activity, save: AccessCodeSave) {
        if (!save.isNewCode && offers.wasOffered(save.cardId)) return
        // a declined offer counts too: the user is not asked again for a code they entered
        offers.markOffered(save.cardId)
        try {
            credentialManager.createCredential(
                context = activity,
                request = CreatePasswordRequest(id = username(save), password = save.accessCode),
            )
        } catch (e: CreateCredentialCancellationException) {
            Log.view { "The user declined saving the access code" }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // providers without Google services throw their own exception types
            Log.error { "Saving the access code to the password manager failed: ${e.javaClass.simpleName}" }
        }
    }

    /** Asks the password manager only for the entries of the card, whether it was saved as a card or a ring. */
    internal fun savedCodeRequest(cardId: String): GetCredentialRequest {
        val usernames = setOf(username(cardId, ProductType.CARD), username(cardId, ProductType.RING))
        return GetCredentialRequest(listOf(GetPasswordOption(allowedUserIds = usernames)))
    }

    internal fun savedCode(response: GetCredentialResponse): String? =
        (response.credential as? PasswordCredential)?.password

    internal fun markOffered(cardId: String) {
        offers.markOffered(cardId)
    }

    private fun username(save: AccessCodeSave): String = username(save.cardId, save.productType)

    private fun username(cardId: String, productType: ProductType): String {
        val product = if (productType == ProductType.RING) "Tangem Ring" else "Tangem"
        return "$product ••${cardId.takeLast(CARD_ID_DIGITS)}"
    }

    private companion object {
        const val CARD_ID_DIGITS = 4
    }
}