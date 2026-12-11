package com.tangem.operations.attestation.service

import com.tangem.Log
import com.tangem.common.CompletionResult
import com.tangem.common.core.TangemSdkError
import com.tangem.common.extensions.toHexString
import com.tangem.common.json.MoshiJsonConverter
import com.tangem.common.services.CardVerificationInfoStore
import com.tangem.common.services.secure.SecureStorage
import com.tangem.operations.attestation.api.TangemApiResult
import com.tangem.operations.attestation.api.TangemApiService
import com.tangem.operations.attestation.api.models.CardVerificationInfoResponse
import com.tangem.operations.attestation.verification.OnlineAttestationVerifier

internal class CommonOnlineAttestationService(
    private val tangemApiService: TangemApiService,
    private val onlineAttestationVerifier: OnlineAttestationVerifier,
    private val cardVerificationInfoStore: CardVerificationInfoStore,
) : OnlineAttestationService {

    constructor(
        tangemApiService: TangemApiService,
        onlineAttestationVerifier: OnlineAttestationVerifier,
        secureStorage: SecureStorage,
    ) : this(tangemApiService, onlineAttestationVerifier, createDefaultStore(secureStorage))

    override suspend fun attestCard(
        cardId: String,
        cardPublicKey: ByteArray,
    ): CompletionResult<CardVerificationInfoResponse> {
        return when (val result = getAttestationData(cardId, cardPublicKey)) {
            is TangemApiResult.Success -> {
                val isVerified = onlineAttestationVerifier.verify(response = result.data)

                if (isVerified) {
                    cardVerificationInfoStore.store(cardPublicKey = cardPublicKey, response = result.data)
                    CompletionResult.Success(result.data)
                } else {
                    Log.error { "Failed to verify attestation data" }

                    CompletionResult.Failure(TangemSdkError.CardVerificationFailed())
                }
            }
            TangemApiResult.NotFound -> {
                Log.error { "Attestation data not found" }

                CompletionResult.Failure(TangemSdkError.CardVerificationFailed())
            }
            is TangemApiResult.Failure -> {
                Log.error { "Failed to get attestation data: ${result.cause}" }

                val error = result.cause as? TangemSdkError ?: TangemSdkError.ExceptionError(result.cause)
                CompletionResult.Failure(error)
            }
        }
    }

    private suspend fun getAttestationData(
        cardId: String,
        cardPublicKey: ByteArray,
    ): TangemApiResult<CardVerificationInfoResponse> {
        val cache = cardVerificationInfoStore.get(cardPublicKey)

        if (cache != null) return TangemApiResult.Success(data = cache)

        return when (val result = tangemApiService.getCardVerificationInfo(cardId, cardPublicKey.toHexString())) {
            is TangemApiResult.Success -> TangemApiResult.Success(
                data = CardVerificationInfoResponse(
                    manufacturerSignature = result.data.manufacturerSignature,
                    issuerSignature = result.data.issuerSignature,
                ),
            )
            TangemApiResult.NotFound -> TangemApiResult.NotFound
            is TangemApiResult.Failure -> result
        }
    }

    private companion object {

        fun createDefaultStore(secureStorage: SecureStorage): CardVerificationInfoStore {
            return CardVerificationInfoStore(
                storage = secureStorage,
                moshi = MoshiJsonConverter.INSTANCE.moshi,
            )
        }
    }
}