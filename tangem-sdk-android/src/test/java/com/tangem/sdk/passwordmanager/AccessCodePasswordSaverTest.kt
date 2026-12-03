package com.tangem.sdk.passwordmanager

import android.app.Activity
import androidx.credentials.CreateCredentialRequest
import androidx.credentials.CreatePasswordRequest
import androidx.credentials.CredentialManager
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialNoCreateOptionException
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.tangem.common.core.ProductType
import io.mockk.coEvery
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
import org.junit.Assert.assertTrue
import org.junit.Test

internal class AccessCodePasswordSaverTest {

    private val credentialManager: CredentialManager = mockk()
    private val activity: Activity = mockk()
    private val saver = AccessCodePasswordSaver(credentialManager)

    @Test
    fun `card code is saved under the card`() = runTest {
        assertEquals("Tangem ••0042", savedUsername(ProductType.CARD))
    }

    @Test
    fun `ring code is saved under the ring`() = runTest {
        assertEquals("Tangem Ring ••0042", savedUsername(ProductType.RING))
    }

    @Test
    fun `the access code is the saved password`() = runTest {
        val request = slot<CreateCredentialRequest>()
        coEvery { credentialManager.createCredential(activity, capture(request)) } returns mockk()

        saver.offerToSave(activity, save(ProductType.CARD))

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
    fun `sheet that disappears without an answer completes once the app is back`() = runTest {
        val (activity, lifecycle) = resumedActivity()
        coEvery { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) } coAnswers {
            awaitCancellation()
        }
        val offer = launch { saver.offerToSave(activity, save(ProductType.CARD)) }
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
        val offer = launch { saver.offerToSave(activity, save(ProductType.CARD)) }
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

    private fun resumedActivity(): Pair<Activity, LifecycleRegistry> {
        val activity = mockk<Activity>(moreInterfaces = arrayOf(LifecycleOwner::class))
        val lifecycle = LifecycleRegistry.createUnsafe(activity as LifecycleOwner)
        lifecycle.currentState = Lifecycle.State.RESUMED
        every { (activity as LifecycleOwner).lifecycle } returns lifecycle
        return activity to lifecycle
    }

    private suspend fun savedUsername(productType: ProductType): String {
        val request = slot<CreateCredentialRequest>()
        coEvery { credentialManager.createCredential(activity, capture(request)) } returns mockk()

        saver.offerToSave(activity, save(productType))

        return (request.captured as CreatePasswordRequest).id
    }

    private suspend fun offerFailingWith(error: Exception) {
        coEvery { credentialManager.createCredential(any(), any<CreateCredentialRequest>()) } throws error

        saver.offerToSave(activity, save(ProductType.CARD))
    }

    private fun save(productType: ProductType) = AccessCodeSave(
        cardId = "AC01000000000042",
        productType = productType,
        accessCode = ACCESS_CODE,
    )

    private companion object {
        const val SHEET_ANSWER_GRACE_MS = 1_000L
        const val ACCESS_CODE = "Str0ng code"
    }
}