package com.tangem.sdk.nfc

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.os.Bundle
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.tangem.Log
import com.tangem.common.apdu.Apdu
import com.tangem.common.extensions.VoidCallback
import com.tangem.common.nfc.ReadingActiveListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Helps use NFC, leveraging Android NFC functionality.
 * Launches [NfcAdapter], manages it with [Activity] lifecycle,
 * enables and disables Nfc Reading Mode, receives NFC [Tag].
 */
class NfcManager : NfcAdapter.ReaderCallback, ReadingActiveListener, DefaultLifecycleObserver {

    @Volatile
    override var readingIsActive: Boolean = false
        set(value) {
            Log.nfc { "set readingIsActive $value" }
            field = value
        }

    val reader = NfcReader()

    val isNfcEnabled: Boolean
        get() = runNfcCatching { it.isEnabled } == true

    /**
     * Whether the last attempt to turn reader mode on was rejected by the platform.
     *
     * [isNfcEnabled] alone is not enough to tell the user that scanning will not work: the adapter can
     * report itself enabled while reader mode is unusable, because the NFC service may die between the
     * two calls. Cleared as soon as reader mode is enabled again.
     */
    var readerModeFailed: Boolean = false
        private set

    private val onTagDiscoveredListeners: MutableList<VoidCallback> = mutableListOf()
    private var activity: Activity? = null
    var nfcAdapter: NfcAdapter? = null
        private set
    private var isReaderModeEnabled: Boolean = false
    private var isActivityResumed: Boolean = false

    @Volatile
    private var lastTag: Tag? = null

    @Volatile
    private var isAwaitingTagRemoval: Boolean = false

    // Survives pause/resume and adapter restarts: a host that turned reader mode off (e.g. while the camera
    // scans a QR code) must get it back only by asking.
    private var isForceDisabled: Boolean = false

    private val mBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action ?: return
            if (action == NfcAdapter.ACTION_ADAPTER_STATE_CHANGED &&
                intent.getIntExtra(NfcAdapter.EXTRA_ADAPTER_STATE, NfcAdapter.STATE_ON) == NfcAdapter.STATE_ON
            ) {
                enableReaderMode()
            }
        }
    }

    override fun onTagDiscovered(tag: Tag?) {
        Log.info { "NFC tag is discovered readingIsActive $readingIsActive" }
        lastTag = tag
        onTagDiscoveredListeners.forEach { it.invoke() }
        when {
            readingIsActive -> reader.onTagDiscovered(tag)
            // an ignored card is powered off and found again, which is no longer a sign that it is still here
            isAwaitingTagRemoval -> Unit
            else -> ignoreTag(tag)
        }
    }

    /**
     * Suspends until the last discovered card leaves the phone or a new session starts, and tells which came first:
     * `true` if the card has left.
     *
     * The card is asked to select the Tangem applet until it stops answering. Android has no reliable callback for
     * this: [NfcAdapter.ignore] reports the removal while a Tangem card is still at the phone, because the card
     * answers with a new UID every time it is powered.
     */
    suspend fun awaitTagRemoved(): Boolean {
        isAwaitingTagRemoval = true
        Log.nfc { "Waiting for the NFC tag to be removed" }
        try {
            withContext(Dispatchers.IO) {
                while (!readingIsActive && isTagAtPhone()) delay(TAG_PROBE_INTERVAL_MS)
            }
        } finally {
            isAwaitingTagRemoval = false
        }
        val isRemoved = !readingIsActive
        if (isRemoved) {
            Log.nfc { "NFC tag is removed" }
            lastTag = null
        } else {
            Log.nfc { "NFC session has started before the tag was removed" }
            // the probes keep the card powered, so it is not discovered again for the new session until it is reset
            lastTag?.let(::ignoreTag)
        }
        return isRemoved
    }

    private suspend fun isTagAtPhone(): Boolean {
        val tag = lastTag ?: return false
        if (tag.answers()) return true
        // a card that has just been powered again is discovered as a new tag
        delay(TAG_REDISCOVERY_MS)
        return lastTag !== tag
    }

    @Suppress("SwallowedException")
    private fun Tag.answers(): Boolean {
        val isoDep = IsoDep.get(this) ?: return false
        return try {
            isoDep.probe()
            true
        } catch (e: IOException) {
            Log.nfc { "NFC tag does not answer: ${e.javaClass.simpleName}" }
            false
        } catch (e: RuntimeException) {
            // a tag object of a card that has left is out of date
            Log.nfc { "NFC tag does not answer: ${e.javaClass.simpleName}" }
            false
        }
    }

    // The session leaves the card connected, and connecting it again fails as if the card had left. A new IsoDep of
    // the same tag goes over that connection, so it connects only if the tag has no connection.
    @Suppress("SwallowedException")
    private fun IsoDep.probe() {
        try {
            // the session sets a long timeout for slow commands: a card that has left would block the probe for it
            timeout = TAG_PROBE_TIMEOUT_MS
            transceive(TAG_PROBE_APDU)
        } catch (e: IllegalStateException) {
            connect()
            timeout = TAG_PROBE_TIMEOUT_MS
            transceive(TAG_PROBE_APDU)
        }
    }

    fun addTagDiscoveredListener(listener: VoidCallback) {
        onTagDiscoveredListeners.add(listener)
    }

    fun removeTagDiscoveredListener(listener: VoidCallback) {
        onTagDiscoveredListeners.remove(listener)
    }

    override fun onForceEnableReadingMode() {
        isForceDisabled = false
        enableReaderModeIfNfcEnabled()
    }

    override fun onForceDisableReadingMode() {
        isForceDisabled = true
        disableReaderMode()
    }

    fun setCurrentActivity(activity: Activity) {
        this.activity = activity
        nfcAdapter = NfcAdapter.getDefaultAdapter(activity)
    }

    override fun onCreate(owner: LifecycleOwner) {
        super.onCreate(owner)
        val filter = IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
        activity?.registerReceiver(mBroadcastReceiver, filter)
    }

    override fun onStart(owner: LifecycleOwner) {
        reader.listener = this
    }

    // Reader mode left requested across a pause is re-applied by the platform from its own activity
    // callbacks, where a dead NFC service crashes the app since Android 16. `ON_RESUME` runs after and
    // `ON_PAUSE` before those callbacks, so holding it only while resumed leaves them nothing to re-apply.
    override fun onResume(owner: LifecycleOwner) {
        isActivityResumed = true
        enableReaderModeIfNfcEnabled()
    }

    override fun onPause(owner: LifecycleOwner) {
        isActivityResumed = false
        disableReaderMode()
    }

    override fun onStop(owner: LifecycleOwner) {
        reader.stopSession(true)
        reader.listener = null
    }

    override fun onDestroy(owner: LifecycleOwner) {
        activity?.unregisterReceiver(mBroadcastReceiver)
        activity = null
        nfcAdapter = null
    }

    private fun enableReaderModeIfNfcEnabled() {
        if (isNfcEnabled) {
            enableReaderMode()
        }
    }

    private fun enableReaderMode() {
        Log.nfc { "enableReaderMode isReaderModeEnabled $isReaderModeEnabled" }
        if (activity?.isDestroyed == false && isActivityResumed && !isForceDisabled) {
            if (isReaderModeEnabled) {
                disableReaderMode()
                Thread.sleep(DELAY_BEFORE_ENABLE)
            }
            isReaderModeEnabled = runNfcCatching {
                it.enableReaderMode(activity, this, READER_FLAGS, Bundle())
                true
            } == true
            readerModeFailed = !isReaderModeEnabled
        }
    }

    private fun disableReaderMode() {
        Log.nfc { "disableReaderMode $isReaderModeEnabled" }
        if (activity?.isDestroyed == false && isReaderModeEnabled) {
            runNfcCatching { it.disableReaderMode(activity) }
            // Cleared even when the call failed: reader mode state is then unknown, and keeping it `true`
            // would make every later enable attempt start with a disable that fails the same way.
            isReaderModeEnabled = false
        }
    }

    private fun ignoreTag(tag: Tag?) {
        Log.nfc { "NFC tag is ignored" }
        runNfcCatching { it.ignore(tag, IGNORE_DEBOUNCE_MS, null, null) }
        IsoDep.get(tag)?.closeInternal(
            onError = {
                Log.nfc { "ignoreTag close failure" }
            },
        )
    }

    /**
     * Every [NfcAdapter] method here is a binder call into the system NFC service, and the platform
     * surfaces its failures as unchecked exceptions on the calling thread — which for this class is
     * always the main one: `RuntimeException(DeadObjectException)` once the NFC service process dies,
     * `IllegalStateException` when the host activity is not resumed.
     *
     * Reader mode is best-effort — losing it degrades card scanning until the next adapter state change,
     * whereas letting the throwable escape kills the host app. So a failure is logged and swallowed.
     */
    private fun <T> runNfcCatching(block: (NfcAdapter) -> T): T? {
        val adapter = nfcAdapter ?: return null

        return try {
            block(adapter)
        } catch (e: RuntimeException) {
            Log.error { "NFC call failed: ${e.stackTraceToString()}" }
            null
        }
    }

    private companion object {
        // reader mode flags: listen for type A (not B), skipping ndef check
        const val READER_FLAGS = NfcAdapter.FLAG_READER_NFC_A or
            NfcAdapter.FLAG_READER_NFC_V or
            NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK or
            NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS

        const val IGNORE_DEBOUNCE_MS = 1_500
        const val TAG_PROBE_INTERVAL_MS = 300L
        const val TAG_REDISCOVERY_MS = 300L
        const val TAG_PROBE_TIMEOUT_MS = 300
        val TAG_PROBE_APDU = Apdu.build(Apdu.SELECT, Apdu.TANGEM_WALLET_AID)
        private const val DELAY_BEFORE_ENABLE = 300L
    }
}