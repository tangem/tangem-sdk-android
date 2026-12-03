package com.tangem.sdk.passwordmanager

import android.content.Context
import com.tangem.common.extensions.calculateSha256
import com.tangem.common.extensions.toHexString

/** Remembers the cards whose access code has been offered for saving, so an entered code is offered only once. */
internal interface AccessCodeSaveOffers {

    fun wasOffered(cardId: String): Boolean

    fun markOffered(cardId: String)
}

internal class SharedPreferencesAccessCodeSaveOffers(context: Context) : AccessCodeSaveOffers {

    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    override fun wasOffered(cardId: String): Boolean = preferences.getBoolean(key(cardId), false)

    override fun markOffered(cardId: String) {
        preferences.edit().putBoolean(key(cardId), true).apply()
    }

    // card ids are not stored in plain text
    private fun key(cardId: String): String = cardId.calculateSha256().toHexString()

    private companion object {
        const val PREFERENCES_NAME = "tangem_sdk_access_code_save_offers"
    }
}