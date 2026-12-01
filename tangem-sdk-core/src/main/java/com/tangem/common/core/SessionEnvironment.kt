package com.tangem.common.core

import com.tangem.common.KeyPair
import com.tangem.common.UserCode
import com.tangem.common.UserCodeType
import com.tangem.common.card.Card
import com.tangem.common.encryption.EncryptionMode
import com.tangem.common.card.WalletData
import com.tangem.common.services.secure.SecureStorage
import com.tangem.common.services.secure.TerminalKeysService
import com.tangem.common.services.secure.TerminalKeysStorage
import com.tangem.common.v8.CardAccessTokens
import com.tangem.operations.attestation.api.TangemApiService
import java.lang.ref.WeakReference

/**
 * Contains data relating to a Tangem card. It is used in constructing all the commands,
 * and commands can return modified `SessionEnvironment`.
 */
class SessionEnvironment(
    val config: Config,
    val secureStorage: SecureStorage,
    val tangemApiService: TangemApiService,
) {
    /**
     * Current card, read by preflight `Read` command
     */
    var card: Card? = null
    var walletData: WalletData? = null

    var terminalKeysService: WeakReference<TerminalKeysService> = WeakReference(TerminalKeysStorage(secureStorage))
    var encryptionMode: EncryptionMode = EncryptionMode.None
    var encryptionKey: ByteArray? = null
    var cvc: ByteArray? = null
    // / COS v8+
    var cardAccessTokens: CardAccessTokens? = null
    var accessCode: UserCode = UserCode(UserCodeType.AccessCode)
    var passcode: UserCode = UserCode(UserCodeType.Passcode)
    var legacyMode: Boolean = config.legacyMode ?: false

    /**
     * Keys for Linked Terminal feature
     */
    var terminalKeys: KeyPair? = if (config.linkedTerminal == true) {
        terminalKeysService.get()?.getKeys()
    } else {
        null
    }

    @Deprecated("Used to fix lack of security delay on cards with firmware version below 1.21")
    var enableMissingSecurityDelay: Boolean = false

    var currentSecurityDelay: Float? = null

    fun isUserCodeSet(type: UserCodeType): Boolean {
        return when (type) {
            UserCodeType.AccessCode -> !accessCode.isDefault() && accessCode.value != null
            UserCodeType.Passcode -> !passcode.isDefault() && passcode.value != null
        }
    }

    fun reset() {
        card = null
        walletData = null
        encryptionMode = EncryptionMode.None
        encryptionKey = null
        cvc = null
        cardAccessTokens = null
        accessCode = UserCode(UserCodeType.AccessCode)
        passcode = UserCode(UserCodeType.Passcode)
        currentSecurityDelay = null
    }

    companion object {
        @Deprecated("Used to fix lack of security delay on cards with firmware version below 1.21")
        val missingSecurityDelayCode = -100100
    }
}