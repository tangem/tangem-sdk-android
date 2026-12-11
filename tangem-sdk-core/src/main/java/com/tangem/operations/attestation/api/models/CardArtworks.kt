package com.tangem.operations.attestation.api.models

/** Signed artwork links of a card; the small image is optional. */
data class CardArtworks(
    val imageSmallUrl: String?,
    val imageSmallSignature: String?,
    val imageLargeUrl: String,
    val imageLargeSignature: String,
)