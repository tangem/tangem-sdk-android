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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.tangem.Log
import com.tangem.common.core.CardIdDisplayFormat
import com.tangem.common.core.ProductType
import com.tangem.sdk.formatCardIdSuffix
import com.tangem.sdk.nfc.NfcManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Offers to save an access code to the device password manager through the system Credential Manager sheet,
 * as `Tangem ••0042` for a card or `Tangem Ring ••0042` for a ring, with the last digits of the device number as
 * the access code screens show them. A device whose number is not shown is saved as `Tangem Card` or `Tangem Ring`.
 *
 * Saving is optional: a declined sheet, a device without a provider, a provider failure or a sheet that
 * disappears without an answer is logged and ignored. Call it only after the code has been written to the card.
 */
class AccessCodePasswordSaver internal constructor(
    private val credentialManager: CredentialManager,
    private val offers: AccessCodeSaveOffers,
    private val awaitCardRemoved: suspend () -> Boolean,
) {

    constructor(context: Context) : this(context, nfcManager = null)

    /**
     * With [nfcManager] the sheet is shown once the card has left the phone: the sheet pauses the app, NFC reader
     * mode goes off and the system opens a card left at the phone in another app on top of the sheet.
     */
    constructor(context: Context, nfcManager: NfcManager?) : this(
        credentialManager = CredentialManager.create(context),
        offers = SharedPreferencesAccessCodeSaveOffers(context),
        awaitCardRemoved = { nfcManager?.awaitTagRemoved() ?: true },
    )

    suspend fun offerToSave(
        activity: Activity,
        cardId: String,
        productType: ProductType,
        accessCode: String,
        cardIdDisplayFormat: CardIdDisplayFormat = CardIdDisplayFormat.Full,
    ) {
        offerToSave(
            activity = activity,
            save = AccessCodeSave(cardId = cardId, productType = productType, accessCode = accessCode),
            cardIdDisplayFormat = cardIdDisplayFormat,
        )
    }

    @Suppress("TooGenericExceptionCaught")
    internal suspend fun offerToSave(
        activity: Activity,
        save: AccessCodeSave,
        cardIdDisplayFormat: CardIdDisplayFormat,
    ) {
        if (!save.isNewCode && offers.wasOffered(save.cardId)) return
        // if the card is held longer, the sheet is shown anyway: a covered sheet does not block the flow
        when (withTimeoutOrNull(CARD_REMOVAL_TIMEOUT_MS) { awaitCardRemoved() }) {
            null -> Log.view { "The card is still at the phone, offering to save the access code anyway" }
            // the sheet would pause the app in the middle of the session and turn NFC reader mode off
            false -> {
                Log.view { "A new session has started, saving the access code is not offered" }
                return
            }
            true -> Unit
        }
        // a declined offer counts too: the user is not asked again for a code they entered
        offers.markOffered(save.cardId)
        try {
            val request = CreatePasswordRequest(
                id = username(save.cardId, save.productType, cardIdDisplayFormat),
                password = save.accessCode,
            )
            createUnlessSheetLost(activity, request)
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
    internal fun savedCodeRequest(cardId: String, cardIdDisplayFormat: CardIdDisplayFormat): GetCredentialRequest {
        val usernames = setOf(
            username(cardId, ProductType.CARD, cardIdDisplayFormat),
            username(cardId, ProductType.RING, cardIdDisplayFormat),
        )
        return GetCredentialRequest(listOf(GetPasswordOption(allowedUserIds = usernames)))
    }

    internal fun savedCode(response: GetCredentialResponse): String? =
        (response.credential as? PasswordCredential)?.password

    internal fun markOffered(cardId: String) {
        offers.markOffered(cardId)
    }

    // Credential Manager never answers if its sheet is closed by another app opened on top, e.g. the one the system
    // opens for the card left at the phone once the sheet has paused the app and turned NFC reader mode off
    private suspend fun createUnlessSheetLost(activity: Activity, request: CreatePasswordRequest) {
        val lifecycle = (activity as? LifecycleOwner)?.lifecycle
        if (lifecycle == null) {
            credentialManager.createCredential(context = activity, request = request)
            return
        }
        coroutineScope {
            val creation = async { credentialManager.createCredential(context = activity, request = request) }
            val sheetLost = async { awaitSheetLost(lifecycle) }
            select {
                creation.onAwait { sheetLost.cancel() }
                sheetLost.onAwait {
                    Log.view { "The save access code sheet closed without an answer" }
                    creation.cancel()
                }
            }
        }
    }

    // the sheet pauses the app: the app resumed with no answer from the sheet means the sheet is gone
    private suspend fun awaitSheetLost(lifecycle: Lifecycle) {
        lifecycle.currentStateFlow.first { !it.isAtLeast(Lifecycle.State.RESUMED) }
        lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
        // a closed sheet answers right around the moment the app resumes
        delay(SHEET_ANSWER_GRACE_MS)
    }

    private fun username(cardId: String, productType: ProductType, cardIdDisplayFormat: CardIdDisplayFormat): String {
        val isRing = productType == ProductType.RING
        val suffix = formatCardIdSuffix(cardId, cardIdDisplayFormat)
            ?: return if (isRing) "Tangem Ring" else "Tangem Card"
        return if (isRing) "Tangem Ring ••$suffix" else "Tangem ••$suffix"
    }

    private companion object {
        const val SHEET_ANSWER_GRACE_MS = 1_000L
        const val CARD_REMOVAL_TIMEOUT_MS = 30_000L
    }
}