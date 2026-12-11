package com.tangem.sdk.passwordmanager

import android.app.Activity
import androidx.credentials.CreateCredentialRequest
import androidx.credentials.CreatePasswordRequest
import androidx.credentials.Credential
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialResponse
import androidx.credentials.GetPasswordOption
import androidx.credentials.PasswordCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialNoCreateOptionException
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.tangem.common.core.CardIdDisplayFormat
import com.tangem.common.core.ProductType
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal class AccessCodePasswordSaverTest {

    private val credentialManager: CredentialManager = mockk()
    private val activity: Activity = mockk()
    private val offers = InMemoryAccessCodeSaveOffers()
    private val saver = AccessCodePasswordSaver(credentialManager, offers, awaitCardRemoved = { true })

    @Test
    fun `card code is saved under the card`() = runTest {
        assertEquals("Tangem ••0042", savedUsername(ProductType.CARD))
    }

    @Test
    fun `ring code is saved under the ring`() = runTest {
        assertEquals("Tangem Ring ••0042", savedUsername(ProductType.RING))
    }

    @Test
    fun `entry name has the digits the screen shows for a number with a check digit`() = runTest {
        assertEquals("Tangem ••0004", savedUsername(ProductType.CARD, CardIdDisplayFormat.LastLuhn(numbers = 4)))
    }

    @Test
    fun `card whose number is not shown is saved without digits`() = runTest {
        assertEquals("Tangem Card", savedUsername(ProductType.CARD, CardIdDisplayFormat.None))
    }

    @Test
    fun `ring whose number is not shown is saved without digits`() = runTest {
        assertEquals("Tangem Ring", savedUsername(ProductType.RING, CardIdDisplayFormat.None))
    }

    @Test
    fun `the access code is the saved password`() = runTest {
        val request = slot<CreateCredentialRequest>()
        coEvery { credentialManager.createCredential(activity, capture(request)) } returns mockk()

        saver.offer(activity, save(ProductType.CARD))

        assertEquals(ACCESS_CODE, (request.captured as CreatePasswordRequest).password)
    }

    @Test
    fun `public entry point saves the given code under the given card`() = runTest {
        val request = slot<CreateCredentialRequest>()
        coEvery { credentialManager.createCredential(activity, capture(request)) } returns mockk()

        saver.offerToSave(
            activity,
            cardId = "AC01000000000042",
            productType = ProductType.RING,
            accessCode = ACCESS_CODE,
        )

        val passwordRequest = request.captured as CreatePasswordRequest
        assertEquals("Tangem Ring ••0042", passwordRequest.id)
        assertEquals(ACCESS_CODE, passwordRequest.password)
    }

    @Test
    fun `declined sheet completes`() = runTest {
        offerFailingWith(CreateCredentialCancellationException())
    }

    @Test
    fun `missing provider completes`() = runTest {
        offerFailingWith(CreateCredentialNoCreateOptionException())
    }

    @Test
    fun `provider failure outside the credentials contract completes`() = runTest {
        offerFailingWith(IllegalStateException("Google services are unavailable"))
    }

    @Test(expected = CancellationException::class)
    fun `coroutine cancellation is not swallowed`() = runTest {
        offerFailingWith(CancellationException("screen closed"))
    }

    @Test
    fun `entered code is offered for a card that has not been offered yet`() = runTest {
        coEvery { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) } returns mockk()

        saver.offer(activity, save(ProductType.CARD, isNewCode = false))

        coVerify(exactly = 1) { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) }
    }

    @Test
    fun `entered code is not offered again after the offer was declined`() = runTest {
        coEvery {
            credentialManager.createCredential(any(), any<CreateCredentialRequest>())
        } throws CreateCredentialCancellationException()
        saver.offer(activity, save(ProductType.CARD, isNewCode = false))

        saver.offer(activity, save(ProductType.CARD, isNewCode = false))

        coVerify(exactly = 1) { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) }
    }

    @Test
    fun `entered code is not offered for a card whose new code has been offered`() = runTest {
        coEvery { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) } returns mockk()
        saver.offerToSave(activity, cardId = CARD_ID, productType = ProductType.CARD, accessCode = ACCESS_CODE)

        saver.offer(activity, save(ProductType.CARD, isNewCode = false))

        coVerify(exactly = 1) { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) }
    }

    @Test
    fun `new code is offered for a card that has been offered before`() = runTest {
        coEvery { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) } returns mockk()
        saver.offer(activity, save(ProductType.CARD, isNewCode = false))

        saver.offer(activity, save(ProductType.CARD, isNewCode = true))

        coVerify(exactly = 2) { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) }
    }

    @Test
    fun `saved code is looked up only among the entries of the card`() {
        val request = saver.savedCodeRequest(CARD_ID, CardIdDisplayFormat.Full)

        val option = request.credentialOptions.single() as GetPasswordOption
        assertEquals(setOf("Tangem ••0042", "Tangem Ring ••0042"), option.allowedUserIds)
    }

    @Test
    fun `saved code of a device whose number is not shown is looked up by the names without digits`() {
        val request = saver.savedCodeRequest(CARD_ID, CardIdDisplayFormat.None)

        val option = request.credentialOptions.single() as GetPasswordOption
        assertEquals(setOf("Tangem Card", "Tangem Ring"), option.allowedUserIds)
    }

    @Test
    fun `picked password entry gives the saved code`() {
        val response = GetCredentialResponse(PasswordCredential(id = "Tangem ••0042", password = ACCESS_CODE))

        assertEquals(ACCESS_CODE, saver.savedCode(response))
    }

    @Test
    fun `picked entry of another credential type gives nothing`() {
        val response = GetCredentialResponse(mockk<Credential>())

        assertNull(saver.savedCode(response))
    }

    @Test
    fun `sheet that disappears without an answer completes once the app is back`() = runTest {
        val (activity, lifecycle) = resumedActivity()
        coEvery { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) } coAnswers {
            awaitCancellation()
        }
        val offer = launch { saver.offer(activity, save(ProductType.CARD)) }
        runCurrent()

        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        runCurrent()
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        advanceTimeBy(SHEET_ANSWER_GRACE_MS + 1)

        assertTrue(offer.isCompleted)
    }

    @Test
    fun `sheet that answers right after the app is back is not treated as lost`() = runTest {
        val (activity, lifecycle) = resumedActivity()
        val answer = CompletableDeferred<Unit>()
        var isAnswered = false
        coEvery { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) } coAnswers {
            answer.await()
            isAnswered = true
            mockk()
        }
        val offer = launch { saver.offer(activity, save(ProductType.CARD)) }
        runCurrent()

        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        runCurrent()
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        advanceTimeBy(SHEET_ANSWER_GRACE_MS / 2)
        answer.complete(Unit)
        runCurrent()

        assertTrue(offer.isCompleted)
        assertTrue(isAnswered)
    }

    @Test
    fun `sheet is shown only after the card leaves the phone`() = runTest {
        val cardRemoved = CompletableDeferred<Unit>()
        val saver = AccessCodePasswordSaver(
            credentialManager,
            offers,
            awaitCardRemoved = {
                cardRemoved.await()
                true
            },
        )
        coEvery { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) } returns mockk()
        val offer = launch { saver.offer(activity, save(ProductType.CARD)) }
        runCurrent()

        coVerify(exactly = 0) { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) }
        cardRemoved.complete(Unit)
        runCurrent()

        coVerify(exactly = 1) { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) }
        assertTrue(offer.isCompleted)
    }

    @Test
    fun `sheet is shown anyway when the card stays at the phone`() = runTest {
        val saver = AccessCodePasswordSaver(credentialManager, offers, awaitCardRemoved = { awaitCancellation() })
        coEvery { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) } returns mockk()
        val offer = launch { saver.offer(activity, save(ProductType.CARD)) }

        advanceTimeBy(CARD_REMOVAL_TIMEOUT_MS + 1)

        coVerify(exactly = 1) { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) }
        assertTrue(offer.isCompleted)
    }

    @Test
    fun `sheet is not shown when a new session starts before the card leaves the phone`() = runTest {
        val saver = AccessCodePasswordSaver(credentialManager, offers, awaitCardRemoved = { false })

        saver.offer(activity, save(ProductType.CARD))

        coVerify(exactly = 0) { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) }
    }

    @Test
    fun `entered code not offered because of a new session is offered next time`() = runTest {
        var isCardRemoved = false
        val saver = AccessCodePasswordSaver(credentialManager, offers, awaitCardRemoved = { isCardRemoved })
        coEvery { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) } returns mockk()
        saver.offer(activity, save(ProductType.CARD, isNewCode = false))

        isCardRemoved = true
        saver.offer(activity, save(ProductType.CARD, isNewCode = false))

        coVerify(exactly = 1) { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) }
    }

    private fun resumedActivity(): Pair<Activity, LifecycleRegistry> {
        val activity = mockk<Activity>(moreInterfaces = arrayOf(LifecycleOwner::class))
        val lifecycle = LifecycleRegistry.createUnsafe(activity as LifecycleOwner)
        lifecycle.currentState = Lifecycle.State.RESUMED
        every { (activity as LifecycleOwner).lifecycle } returns lifecycle
        return activity to lifecycle
    }

    private suspend fun savedUsername(
        productType: ProductType,
        cardIdDisplayFormat: CardIdDisplayFormat = CardIdDisplayFormat.Full,
    ): String {
        val request = slot<CreateCredentialRequest>()
        coEvery { credentialManager.createCredential(activity, capture(request)) } returns mockk()

        saver.offerToSave(activity, save(productType), cardIdDisplayFormat)

        return (request.captured as CreatePasswordRequest).id
    }

    private suspend fun offerFailingWith(error: Exception) {
        coEvery { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) } throws error

        saver.offer(activity, save(ProductType.CARD))
    }

    private suspend fun AccessCodePasswordSaver.offer(activity: Activity, save: AccessCodeSave) {
        offerToSave(activity, save, CardIdDisplayFormat.Full)
    }

    private fun save(productType: ProductType, isNewCode: Boolean = true) = AccessCodeSave(
        cardId = CARD_ID,
        productType = productType,
        accessCode = ACCESS_CODE,
        isNewCode = isNewCode,
    )

    private class InMemoryAccessCodeSaveOffers : AccessCodeSaveOffers {
        private val offeredCardIds = mutableSetOf<String>()

        override fun wasOffered(cardId: String): Boolean = cardId in offeredCardIds

        override fun markOffered(cardId: String) {
            offeredCardIds += cardId
        }
    }

    private companion object {
        const val SHEET_ANSWER_GRACE_MS = 1_000L
        const val CARD_REMOVAL_TIMEOUT_MS = 30_000L
        const val CARD_ID = "AC01000000000042"
        const val ACCESS_CODE = "Str0ng code"
    }
}