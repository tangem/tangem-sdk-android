package com.tangem.operations.attestation.api.models

/**
 * Card certificates for online attestation
 *
 * @property manufacturerSignature issuer certificate
 * @property issuerSignature       card certificate
 */
data class CardVerificationInfo(
    val manufacturerSignature: String?,
    val issuerSignature: String?,
)