package com.tangem.sdk.passwordmanager

import com.tangem.Log
import com.tangem.common.UserCodeType
import com.tangem.common.core.ProductType

/**
 * @property isNewCode the code has just been set on the card, rather than entered to unlock it. A new code is
 * offered every time, an entered one only if the card has never been offered before.
 */
internal data class AccessCodeSave(
    val cardId: String,
    val productType: ProductType,
    val accessCode: String,
    val isNewCode: Boolean = true,
) {
    override fun toString(): String = "AccessCodeSave(cardId=$cardId, productType=$productType, isNewCode=$isNewCode)"
}

/**
 * Keeps the access code set or entered in the current session until the session ends: it is offered for saving
 * only once the card has accepted it.
 */
internal class AccessCodeSaveTracker(private val isEnabled: Boolean) {

    @Volatile
    private var cardId: String? = null

    @Volatile
    private var productType: ProductType = ProductType.ANY

    @Volatile
    private var newAccessCode: String? = null

    @Volatile
    private var enteredAccessCode: EnteredAccessCode? = null

    // a command may ask for the codes while preparing, before the session starts, so the codes are kept here
    fun onSessionStarted(cardId: String?, productType: ProductType) {
        this.cardId = cardId
        this.productType = productType
    }

    fun onDeviceRead(productType: ProductType) {
        this.productType = productType
    }

    fun onUserCodeChanged(type: UserCodeType, code: String) {
        if (isEnabled && type == UserCodeType.AccessCode) newAccessCode = code
    }

    // a wrong code is requested again, so the last entered one is the code the card accepts
    fun onUserCodeEntered(type: UserCodeType, cardId: String?, code: String) {
        if (isEnabled && type == UserCodeType.AccessCode) enteredAccessCode = EnteredAccessCode(cardId, code)
    }

    fun onSessionFailed() {
        newAccessCode = null
        enteredAccessCode = null
    }

    fun onAccessCodeRestored(cardId: String?, accessCode: String): AccessCodeSave? {
        if (!isEnabled) return null
        // the code entered before the restore is the forgotten one
        enteredAccessCode = null
        if (cardId == null) {
            Log.error { "Cannot offer to save the restored access code: no card id" }
            return null
        }
        return AccessCodeSave(cardId = cardId, productType = productType, accessCode = accessCode)
    }

    fun takeOnSessionSucceeded(): AccessCodeSave? {
        val newCode = newAccessCode
        val entered = enteredAccessCode
        newAccessCode = null
        enteredAccessCode = null

        val code = newCode ?: entered?.code ?: return null
        // a scan session does not know the card in advance, the code request does
        val cardId = cardId ?: entered?.cardId
        if (cardId == null) {
            Log.error { "Cannot offer to save the access code: the session has no card id" }
            return null
        }
        return AccessCodeSave(
            cardId = cardId,
            productType = productType,
            accessCode = code,
            isNewCode = newCode != null,
        )
    }

    private class EnteredAccessCode(val cardId: String?, val code: String)
}