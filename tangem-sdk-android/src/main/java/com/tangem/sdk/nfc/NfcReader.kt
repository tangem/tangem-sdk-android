package com.tangem.sdk.nfc

import android.nfc.Tag
import android.nfc.TagLostException
import android.nfc.tech.IsoDep
import android.nfc.tech.NfcV
import com.tangem.Log
import com.tangem.common.CompletionResult
import com.tangem.common.apdu.CommandApdu
import com.tangem.common.apdu.ResponseApdu
import com.tangem.common.core.CompletionCallback
import com.tangem.common.core.TagType
import com.tangem.common.core.TangemSdkError
import com.tangem.common.nfc.CardReader
import com.tangem.common.nfc.ReadingActiveListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume

data class NfcTag(val type: TagType, val isoDep: IsoDep?, val nfcV: NfcV? = null)

/**
 * Provides NFC communication between an Android application and Tangem card.
 */
class NfcReader : CardReader {
    /**
     * Emission semantics every subscriber must keep in mind:
     * - a non-null value is emitted only from [onTagDiscovered], i.e. it always means a fresh
     *   discovery, which on Android can only happen after the tag left the field (power cycle);
     * - null is emitted only when a transceive fails, or on [startSession]/[stopSession] —
     *   Android has NO tag-left-the-field callback, so removing an idle tag emits nothing.
     *   Never wait for a null emission to detect removal; wait for the next discovery instead.
     * - replay = 1: a new subscriber immediately receives the current (possibly stale) value —
     *   drop(1) it when only future events matter.
     */
    override val tag: MutableSharedFlow<TagType?> = MutableSharedFlow(
        replay = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override var scope: CoroutineScope? = null

    var listener: ReadingActiveListener? = null

    private val readerMutex = Mutex()
    private var nfcTag: NfcTag? = null
        set(value) {
            field = value
            Log.nfc { "received tag: ${value?.type?.name?.uppercase()}" }
            scope?.launchWithLock(readerMutex) { tag.tryEmit(value?.type) }
        }

    override fun startSession() {
        scope?.launchWithLock(readerMutex) {
            Log.nfc { "start NFC session, thread ${Thread.currentThread().id}" }
            nfcTag = null
            listener?.readingIsActive = true
        }
    }

    override fun pauseSession() {
        scope?.launchWithLock(readerMutex) {
            Log.nfc { "pause NFC session, thread ${Thread.currentThread().id}" }
            listener?.readingIsActive = false
        }
    }

    override fun resumeSession() {
        scope?.launchWithLock(readerMutex) {
            Log.nfc { "resume NFC session, thread ${Thread.currentThread().id}" }
            listener?.readingIsActive = true
        }
    }

    fun onTagDiscovered(tag: Tag?) {
        scope?.launchWithLock(readerMutex) {
            NfcV.get(tag)?.let {
                nfcTag = NfcTag(TagType.Slix, null, NfcV.get(tag))
                return@launchWithLock
            }
            IsoDep.get(tag)?.let { isoDep ->
                connect(
                    isoDep = isoDep,
                    onSuccess = {
                        nfcTag = NfcTag(TagType.Nfc, isoDep)
                    },
                ) { }
            }
        }
    }

    private suspend fun connect(isoDep: IsoDep, onSuccess: (IsoDep) -> Unit, onError: () -> Unit) {
        Log.nfc { "connect" }
        if (isoDep.isConnected) {
            Log.nfc { "already connected close and reconnect" }
            isoDep.closeInternal(onError)
            delay(CONNECTION_DELAY)
            isoDep.connectInternal(onError)
        } else {
            isoDep.connectInternal(onError)
            Log.nfc { "connected" }
        }
        isoDep.timeout = ISO_DEP_TIMEOUT_MS
        onSuccess(isoDep)
    }

    override fun stopSession(cancelled: Boolean) {
        // the session cancels the scope right after this call, which may drop the launch below before it runs
        listener?.readingIsActive = false
        scope?.launchWithLock(readerMutex) {
            Log.nfc { "stop NFC session, thread ${Thread.currentThread().id}" }
            listener?.readingIsActive = false
            if (cancelled) {
                val userCancelledException = TangemSdkError.UserCancelled()
                scope?.cancel(
                    CancellationException(
                        message = userCancelledException.customMessage,
                        cause = userCancelledException,
                    ),
                )
            } else {
                nfcTag = null
            }
        }
    }

    override suspend fun transceiveApdu(apdu: CommandApdu): CompletionResult<ResponseApdu> =
        suspendCancellableCoroutine { continuation ->
            transceiveApdu(apdu) { result ->
                if (continuation.isActive) continuation.resume(result)
            }
        }

    private fun transceiveApdu(apdu: CommandApdu, callback: CompletionCallback<ResponseApdu>) {
        transceiveRaw(apdu.apduData) { result ->
            when (result) {
                is CompletionResult.Success -> {
                    result.data?.let {
                        val rApdu = ResponseApdu.fromRawBytes(it)
                        Log.nfc { rApdu.toString() }
                        callback.invoke(CompletionResult.Success(rApdu))
                    }
                }

                is CompletionResult.Failure -> callback.invoke(CompletionResult.Failure(result.error))
            }
        }
    }

    override suspend fun transceiveRaw(apduData: ByteArray): CompletionResult<ByteArray?> =
        suspendCancellableCoroutine { continuation ->
            transceiveRaw(apduData) { result ->
                if (continuation.isActive) continuation.resume(result)
            }
        }

    private fun transceiveRaw(apduData: ByteArray, callback: CompletionCallback<ByteArray?>) {
        val rawResponse: ByteArray? = try {
            transcieveAndLog(apduData)
        } catch (exception: TagLostException) {
            Log.nfc { "ERROR transceiving data TagLostException: $exception" }
            callback.invoke(CompletionResult.Failure(TangemSdkError.TagLost()))
            nfcTag = null
            return
        } catch (exception: Exception) {
            Log.nfc { "ERROR transceiving data Exception: $exception" }
            callback.invoke(CompletionResult.Failure(mapTransceiveError(exception)))
            nfcTag = null
            return
        }
        // A missing tag handle or a response shorter than a status word means the tag
        // died mid-exchange without TagLostException — treat it the same as a lost tag
        if (rawResponse == null || rawResponse.size < MIN_RESPONSE_LENGTH) {
            Log.nfc { "ERROR transceiving data: empty response, treating as tag lost" }
            callback.invoke(CompletionResult.Failure(TangemSdkError.TagLost()))
            nfcTag = null
            return
        }
        callback.invoke(CompletionResult.Success(rawResponse))
    }

    private fun transcieveAndLog(apduData: ByteArray): ByteArray? {
        Log.nfc { "transcieve..." }
        val isExtendedLengthApduSupported = nfcTag?.isoDep?.isExtendedLengthApduSupported
        Log.nfc { "isExtendedLengthApduSupported $isExtendedLengthApduSupported" }
        Log.nfc { "transcieveAndLog: isoDep isConnected = " + nfcTag?.isoDep?.isConnected }
        val rawResponse = nfcTag?.isoDep?.transceive(apduData)
        return rawResponse
    }

    private fun mapTransceiveError(exception: Exception): TangemSdkError {
        return when {
            // The messages of errors can vary on different Android devices,
            // but we try to identify it by parsing the message.
            exception.message?.contains("length") == true -> TangemSdkError.ExtendedLengthNotSupported()
            // The system invalidated the tag handle (SecurityException "Tag is out of date" after
            // the tag left the field or the activity was paused, e.g. behind a user code dialog) —
            // only a re-scan can recover, so treat it as tag lost and let the session wait for it
            exception is SecurityException -> TangemSdkError.TagLost()
            // Removing the tag mid-exchange doesn't always produce TagLostException — the NFC stack
            // may throw a plain IOException ("Transceive failed") instead, which is the same broken
            // link recoverable only by a re-scan. Must stay below the "length" check: the extended
            // length error is an IOException too
            exception is IOException -> TangemSdkError.TagLost()
            else -> TangemSdkError.ExceptionError(exception)
        }
    }

    override fun readSlixTag(callback: CompletionCallback<ResponseApdu>) {
        val nfcV = nfcTag?.nfcV
        if (nfcV == null) {
            callback.invoke(CompletionResult.Failure(TangemSdkError.ErrorProcessingCommand()))
            return
        }
        val response = SlixTagReader().transceive(nfcV)
        when (response) {
            is SlixReadResult.Failure -> {
                Log.nfc { "read Slix tag error: ${response.exception.message}" }
                callback.invoke(CompletionResult.Failure(TangemSdkError.ErrorProcessingCommand()))
            }

            is SlixReadResult.Success -> {
                Log.nfc { "read Slix tag succeed" }
                callback.invoke(CompletionResult.Success(ResponseApdu.fromRawBytes(response.data)))
            }
        }
    }

    override fun forceEnableReaderMode() {
        Log.nfc { "forceEnableReaderMode" }
        Thread.sleep(FORCE_ENABLE_READER_MODE_DELAY)
        listener?.onForceEnableReadingMode()
    }

    override fun forceDisableReaderMode() {
        Log.nfc { "forceDisableReaderMode" }
        listener?.onForceDisableReadingMode()
    }

    private fun CoroutineScope.launchWithLock(mutex: Mutex, action: suspend () -> Unit) {
        this.launch {
            mutex.withLock(null) {
                action()
            }
        }
    }

    private companion object {
        const val ISO_DEP_TIMEOUT_MS = 240_000
        const val CONNECTION_DELAY = 100L
        const val FORCE_ENABLE_READER_MODE_DELAY = 500L
        const val MIN_RESPONSE_LENGTH = 2 // status word
    }
}