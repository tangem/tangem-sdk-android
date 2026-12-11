package com.tangem.sdk.passwordmanager

import com.tangem.common.UserCodeType
import com.tangem.common.core.ProductType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal class AccessCodeSaveTrackerTest {

    private val tracker = AccessCodeSaveTracker(isEnabled = true)

    @Test
    fun `access code set in a succeeded session is offered for that card`() {
        tracker.onSessionStarted(CARD_ID, ProductType.RING)
        tracker.onUserCodeChanged(UserCodeType.AccessCode, ACCESS_CODE)

        val save = tracker.takeOnSessionSucceeded()

        assertEquals(AccessCodeSave(CARD_ID, ProductType.RING, ACCESS_CODE), save)
    }

    @Test
    fun `access code is named by the device read in the session`() {
        tracker.onSessionStarted(CARD_ID, ProductType.ANY)
        tracker.onDeviceRead(ProductType.RING)
        tracker.onUserCodeEntered(UserCodeType.AccessCode, CARD_ID, ACCESS_CODE)

        val save = tracker.takeOnSessionSucceeded()

        assertEquals(AccessCodeSave(CARD_ID, ProductType.RING, ACCESS_CODE, isNewCode = false), save)
    }

    @Test
    fun `device read in the previous session does not name the code of the next one`() {
        tracker.onSessionStarted(CARD_ID, ProductType.ANY)
        tracker.onDeviceRead(ProductType.RING)
        tracker.onSessionFailed()
        tracker.onSessionStarted(CARD_ID, ProductType.CARD)
        tracker.onUserCodeChanged(UserCodeType.AccessCode, ACCESS_CODE)

        val save = tracker.takeOnSessionSucceeded()

        assertEquals(AccessCodeSave(CARD_ID, ProductType.CARD, ACCESS_CODE), save)
    }

    @Test
    fun `access code is offered only once`() {
        tracker.onSessionStarted(CARD_ID, ProductType.CARD)
        tracker.onUserCodeChanged(UserCodeType.AccessCode, ACCESS_CODE)
        tracker.takeOnSessionSucceeded()

        assertNull(tracker.takeOnSessionSucceeded())
    }

    @Test
    fun `failed session offers nothing`() {
        tracker.onSessionStarted(CARD_ID, ProductType.CARD)
        tracker.onUserCodeChanged(UserCodeType.AccessCode, ACCESS_CODE)
        tracker.onSessionFailed()

        assertNull(tracker.takeOnSessionSucceeded())
    }

    @Test
    fun `code requested while the command prepares, before the session starts, is offered`() {
        tracker.onUserCodeChanged(UserCodeType.AccessCode, ACCESS_CODE)
        tracker.onSessionStarted(CARD_ID, ProductType.CARD)

        val save = tracker.takeOnSessionSucceeded()

        assertEquals(AccessCodeSave(CARD_ID, ProductType.CARD, ACCESS_CODE), save)
    }

    @Test
    fun `code of a failed session is not offered after the next session`() {
        tracker.onUserCodeChanged(UserCodeType.AccessCode, ACCESS_CODE)
        tracker.onSessionFailed()
        tracker.onSessionStarted(CARD_ID, ProductType.CARD)

        assertNull(tracker.takeOnSessionSucceeded())
    }

    @Test
    fun `passcode is never offered`() {
        tracker.onSessionStarted(CARD_ID, ProductType.CARD)
        tracker.onUserCodeChanged(UserCodeType.Passcode, ACCESS_CODE)

        assertNull(tracker.takeOnSessionSucceeded())
    }

    @Test
    fun `session without a card id offers nothing`() {
        tracker.onSessionStarted(cardId = null, productType = ProductType.CARD)
        tracker.onUserCodeChanged(UserCodeType.AccessCode, ACCESS_CODE)

        assertNull(tracker.takeOnSessionSucceeded())
    }

    @Test
    fun `disabled tracker offers nothing`() {
        val disabledTracker = AccessCodeSaveTracker(isEnabled = false)
        disabledTracker.onSessionStarted(CARD_ID, ProductType.CARD)
        disabledTracker.onUserCodeChanged(UserCodeType.AccessCode, ACCESS_CODE)

        assertNull(disabledTracker.takeOnSessionSucceeded())
    }

    @Test
    fun `entered access code is offered for the card it was requested for once the session succeeds`() {
        tracker.onSessionStarted(cardId = null, productType = ProductType.RING)
        tracker.onUserCodeEntered(UserCodeType.AccessCode, CARD_ID, ACCESS_CODE)

        val save = tracker.takeOnSessionSucceeded()

        assertEquals(AccessCodeSave(CARD_ID, ProductType.RING, ACCESS_CODE, isNewCode = false), save)
    }

    @Test
    fun `last entered access code is offered after a wrong one`() {
        tracker.onSessionStarted(CARD_ID, ProductType.CARD)
        tracker.onUserCodeEntered(UserCodeType.AccessCode, CARD_ID, "wrong code")
        tracker.onUserCodeEntered(UserCodeType.AccessCode, CARD_ID, ACCESS_CODE)

        assertEquals(ACCESS_CODE, tracker.takeOnSessionSucceeded()?.accessCode)
    }

    @Test
    fun `new access code is offered instead of the entered one`() {
        tracker.onSessionStarted(CARD_ID, ProductType.CARD)
        tracker.onUserCodeEntered(UserCodeType.AccessCode, CARD_ID, "current code")
        tracker.onUserCodeChanged(UserCodeType.AccessCode, ACCESS_CODE)

        val save = tracker.takeOnSessionSucceeded()

        assertEquals(AccessCodeSave(CARD_ID, ProductType.CARD, ACCESS_CODE, isNewCode = true), save)
    }

    @Test
    fun `entered access code of a failed session is not offered`() {
        tracker.onSessionStarted(CARD_ID, ProductType.CARD)
        tracker.onUserCodeEntered(UserCodeType.AccessCode, CARD_ID, ACCESS_CODE)
        tracker.onSessionFailed()

        assertNull(tracker.takeOnSessionSucceeded())
    }

    @Test
    fun `restored access code is offered with the product type of the session that wrote it`() {
        tracker.onSessionStarted(CARD_ID, ProductType.RING)

        val save = tracker.onAccessCodeRestored(CARD_ID, ACCESS_CODE)

        assertEquals(AccessCodeSave(CARD_ID, ProductType.RING, ACCESS_CODE), save)
    }

    @Test
    fun `restored access code is not offered again when the session ends`() {
        tracker.onSessionStarted(CARD_ID, ProductType.CARD)
        tracker.onAccessCodeRestored(CARD_ID, ACCESS_CODE)

        assertNull(tracker.takeOnSessionSucceeded())
    }

    @Test
    fun `code entered before the restore is not offered when the session ends`() {
        tracker.onSessionStarted(CARD_ID, ProductType.CARD)
        tracker.onUserCodeEntered(UserCodeType.AccessCode, CARD_ID, "forgotten code")
        tracker.onAccessCodeRestored(CARD_ID, ACCESS_CODE)

        assertNull(tracker.takeOnSessionSucceeded())
    }

    @Test
    fun `entered passcode is never offered`() {
        tracker.onSessionStarted(CARD_ID, ProductType.CARD)
        tracker.onUserCodeEntered(UserCodeType.Passcode, CARD_ID, ACCESS_CODE)

        assertNull(tracker.takeOnSessionSucceeded())
    }

    @Test
    fun `disabled tracker does not offer an entered access code`() {
        val disabledTracker = AccessCodeSaveTracker(isEnabled = false)
        disabledTracker.onSessionStarted(CARD_ID, ProductType.CARD)
        disabledTracker.onUserCodeEntered(UserCodeType.AccessCode, CARD_ID, ACCESS_CODE)

        assertNull(disabledTracker.takeOnSessionSucceeded())
    }

    @Test
    fun `restored access code without a card id is not offered`() {
        tracker.onSessionStarted(CARD_ID, ProductType.CARD)

        assertNull(tracker.onAccessCodeRestored(cardId = null, accessCode = ACCESS_CODE))
    }

    @Test
    fun `disabled tracker does not offer a restored access code`() {
        val disabledTracker = AccessCodeSaveTracker(isEnabled = false)
        disabledTracker.onSessionStarted(CARD_ID, ProductType.CARD)

        assertNull(disabledTracker.onAccessCodeRestored(CARD_ID, ACCESS_CODE))
    }

    private companion object {
        const val CARD_ID = "AC01000000000042"
        const val ACCESS_CODE = "Str0ng code"
    }
}