package com.tangem.operations.attestation.api

import com.tangem.operations.attestation.api.models.CardArtworks
import com.tangem.operations.attestation.api.models.CardVerificationInfo

/**
 * Tangem API calls the SDK needs for online attestation and card artworks. The host app implements it on top
 * of its own HTTP stack, so environments, headers and authorization stay in the app.
 */
interface TangemApiService {

    /** Card certificates for online attestation. [cardPublicKey] is hex-encoded. */
    suspend fun getCardVerificationInfo(cardId: String, cardPublicKey: String): TangemApiResult<CardVerificationInfo>

    /** Signed artwork links of the card. [cardPublicKey] is hex-encoded. */
    suspend fun getCardArtworks(cardId: String, cardPublicKey: String): TangemApiResult<CardArtworks>

    /** Raw bytes of an artwork image from a link returned by [getCardArtworks]. */
    suspend fun downloadArtwork(url: String): TangemApiResult<ByteArray>
}

sealed interface TangemApiResult<out T> {

    data class Success<T>(val data: T) : TangemApiResult<T>

    /** The backend has no data for the card: 403, 404 or an empty body. */
    data object NotFound : TangemApiResult<Nothing>

    data class Failure(val cause: Throwable) : TangemApiResult<Nothing>
}