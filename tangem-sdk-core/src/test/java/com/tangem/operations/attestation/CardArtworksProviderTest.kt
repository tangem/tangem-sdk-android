package com.tangem.operations.attestation

import com.google.common.truth.Truth
import com.tangem.common.card.FirmwareVersion
import com.tangem.common.core.TangemSdkError
import com.tangem.common.services.ArtworksStorage
import com.tangem.common.services.Result
import com.tangem.crypto.CryptoUtils
import com.tangem.operations.attestation.api.TangemApiResult
import com.tangem.operations.attestation.api.TangemApiService
import com.tangem.operations.attestation.api.models.CardArtworks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.nio.file.Files

internal class CardArtworksProviderTest {

    private val tangemApiService: TangemApiService = mockk()
    private val artworksDirectory = Files.createTempDirectory("artworks").toFile()

    init {
        CryptoUtils.initCrypto()
    }

    @Test
    fun `GIVEN cached artwork WHEN getArtwork THEN returns it without API calls`() = runTest {
        // Arrange
        val cached = byteArrayOf(9, 9, 9)
        ArtworksStorage(artworksDirectory).store(CARD_ID, cardPublicKey, ArtworkSize.LARGE, cached)

        // Act
        val actual = getArtwork()

        // Assert
        Truth.assertThat((actual as Result.Success).data).isEqualTo(cached)
        coVerify(exactly = 0) { tangemApiService.getCardArtworks(any(), any()) }
    }

    @Test
    fun `GIVEN artworks not found WHEN getArtwork THEN fails with network error`() = runTest {
        // Arrange
        coEvery { tangemApiService.getCardArtworks(CARD_ID, CARD_PUBLIC_KEY_HEX) } returns TangemApiResult.NotFound

        // Act
        val actual = getArtwork()

        // Assert
        Truth.assertThat((actual as Result.Failure).error).isInstanceOf(TangemSdkError.NetworkError::class.java)
    }

    @Test
    fun `GIVEN artworks request fails WHEN getArtwork THEN fails with network error`() = runTest {
        // Arrange
        coEvery { tangemApiService.getCardArtworks(CARD_ID, CARD_PUBLIC_KEY_HEX) } returns
            TangemApiResult.Failure(IllegalStateException("HTTP 500"))

        // Act
        val actual = getArtwork()

        // Assert
        Truth.assertThat((actual as Result.Failure).error).isInstanceOf(TangemSdkError.NetworkError::class.java)
    }

    @Test
    fun `GIVEN image download fails WHEN getArtwork THEN fails verification`() = runTest {
        // Arrange
        coEvery { tangemApiService.getCardArtworks(CARD_ID, CARD_PUBLIC_KEY_HEX) } returns
            TangemApiResult.Success(artworks)
        coEvery { tangemApiService.downloadArtwork(LARGE_URL) } returns TangemApiResult.NotFound

        // Act
        val actual = getArtwork()

        // Assert
        Truth.assertThat((actual as Result.Failure).error).isInstanceOf(TangemSdkError.VerificationFailed::class.java)
        coVerify(exactly = 1) { tangemApiService.downloadArtwork(LARGE_URL) }
    }

    @Test
    fun `GIVEN downloaded image with a wrong signature WHEN getArtwork THEN fails verification`() = runTest {
        // Arrange
        coEvery { tangemApiService.getCardArtworks(CARD_ID, CARD_PUBLIC_KEY_HEX) } returns
            TangemApiResult.Success(artworks)
        coEvery { tangemApiService.downloadArtwork(LARGE_URL) } returns TangemApiResult.Success(byteArrayOf(1, 2))

        // Act
        val actual = getArtwork()

        // Assert
        Truth.assertThat((actual as Result.Failure).error).isInstanceOf(TangemSdkError.VerificationFailed::class.java)
    }

    private suspend fun getArtwork(): Result<ByteArray> = CardArtworksProvider(
        tangemApiService = tangemApiService,
        artworksDirectory = artworksDirectory,
    ).getArtwork(
        cardId = CARD_ID,
        manufacturerName = "TANGEM",
        firmwareVersion = FirmwareVersion(version = "4.52r"),
        cardPublicKey = cardPublicKey,
        size = ArtworkSize.LARGE,
    )

    private companion object {
        const val CARD_ID = "card_id"
        const val CARD_PUBLIC_KEY_HEX = "010203"
        const val LARGE_URL = "https://example.com/large.png"
        val cardPublicKey = byteArrayOf(1, 2, 3)

        val artworks = CardArtworks(
            imageSmallUrl = null,
            imageSmallSignature = null,
            imageLargeUrl = LARGE_URL,
            imageLargeSignature = "00".repeat(64),
        )
    }
}