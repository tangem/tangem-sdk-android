package com.tangem.demo

import com.tangem.operations.attestation.api.TangemApiResult
import com.tangem.operations.attestation.api.TangemApiService
import com.tangem.operations.attestation.api.models.CardArtworks
import com.tangem.operations.attestation.api.models.CardVerificationInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Minimal [TangemApiService] for the demo app: plain requests to the production Tangem API. */
internal class DemoTangemApiService : TangemApiService {

    override suspend fun getCardVerificationInfo(
        cardId: String,
        cardPublicKey: String,
    ): TangemApiResult<CardVerificationInfo> {
        return getCardJson(path = "card", cardId = cardId, cardPublicKey = cardPublicKey) { json ->
            CardVerificationInfo(
                manufacturerSignature = json.optStringOrNull("manufacturer_signature"),
                issuerSignature = json.optStringOrNull("issuer_signature"),
            )
        }
    }

    override suspend fun getCardArtworks(cardId: String, cardPublicKey: String): TangemApiResult<CardArtworks> {
        return getCardJson(path = "card/artworks", cardId = cardId, cardPublicKey = cardPublicKey) { json ->
            CardArtworks(
                imageSmallUrl = json.optStringOrNull("image_small_url"),
                imageSmallSignature = json.optStringOrNull("image_small_signature"),
                imageLargeUrl = json.getString("image_large_url"),
                imageLargeSignature = json.getString("image_large_signature"),
            )
        }
    }

    override suspend fun downloadArtwork(url: String): TangemApiResult<ByteArray> {
        return request(url = url, headers = emptyMap()) { it }
    }

    private suspend fun <T> getCardJson(
        path: String,
        cardId: String,
        cardPublicKey: String,
        parse: (JSONObject) -> T,
    ): TangemApiResult<T> {
        return request(
            url = BASE_URL + path,
            headers = mapOf("card_id" to cardId, "card_public_key" to cardPublicKey),
        ) { body -> parse(JSONObject(body.decodeToString())) }
    }

    private suspend fun <T> request(
        url: String,
        headers: Map<String, String>,
        parse: (ByteArray) -> T,
    ): TangemApiResult<T> = withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        try {
            headers.forEach(connection::setRequestProperty)
            when (val code = connection.responseCode) {
                in SUCCESS_CODES -> {
                    val body = connection.inputStream.use { it.readBytes() }
                    if (body.isEmpty()) TangemApiResult.NotFound else TangemApiResult.Success(parse(body))
                }
                in NOT_FOUND_CODES -> TangemApiResult.NotFound
                else -> TangemApiResult.Failure(IllegalStateException("HTTP $code"))
            }
        } catch (e: Exception) {
            TangemApiResult.Failure(e)
        } finally {
            connection.disconnect()
        }
    }

    private fun JSONObject.optStringOrNull(name: String): String? = if (isNull(name)) null else optString(name)

    private companion object {
        const val BASE_URL = "https://api.tangem.org/"
        const val TIMEOUT_MS = 30_000
        val SUCCESS_CODES = 200..299
        val NOT_FOUND_CODES = setOf(403, 404)
    }
}