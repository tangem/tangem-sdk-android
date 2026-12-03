package com.tangem.sdk.passwordmanager

import android.app.Activity
import android.content.Context
import androidx.credentials.CreatePasswordRequest
import androidx.credentials.CredentialManager
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.tangem.Log
import com.tangem.common.core.ProductType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select

/**
 * Offers to save an access code to the device password manager through the system Credential Manager sheet,
 * as `Tangem ••0042` for a card or `Tangem Ring ••0042` for a ring.
 *
 * Saving is optional: a declined sheet, a device without a provider, a provider failure or a sheet that
 * disappears without an answer is logged and ignored. Call it only after the code has been written to the card.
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
            createUnlessSheetLost(activity, CreatePasswordRequest(id = username(save), password = save.accessCode))
        } catch (e: CreateCredentialCancellationException) {
            Log.view { "The user declined saving the access code" }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // providers without Google services throw their own exception types
            Log.error { "Saving the access code to the password manager failed: ${e.javaClass.simpleName}" }
        }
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

    private fun username(save: AccessCodeSave): String {
        val product = if (save.productType == ProductType.RING) "Tangem Ring" else "Tangem"
        return "$product ••${save.cardId.takeLast(CARD_ID_DIGITS)}"
    }

    private companion object {
        const val CARD_ID_DIGITS = 4
        const val SHEET_ANSWER_GRACE_MS = 1_000L
    }
}