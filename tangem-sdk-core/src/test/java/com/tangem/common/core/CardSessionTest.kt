package com.tangem.common.core

import com.google.common.truth.Truth.assertThat
import com.tangem.common.CompletionResult
import com.tangem.common.json.JSONRPCConverter
import com.tangem.common.services.secure.RuntimeAccessDataCache
import io.mockk.mockk
import org.junit.Test

internal class CardSessionTest {

    private val session = CardSession(
        viewDelegate = mockk(relaxed = true),
        environment = SessionEnvironment(
            config = Config(),
            secureStorage = mockk(relaxed = true),
            tangemApiService = mockk(),
        ),
        userCodeRepository = null,
        preflightReadFilter = null,
        cardAccessTokensRepository = null,
        reader = mockk(relaxed = true),
        jsonRpcConverter = JSONRPCConverter(),
        secureStorage = mockk(relaxed = true),
        runtimeAccessDataCache = RuntimeAccessDataCache(),
    )

    @Test
    fun `session is preparing while the runnable prepare is pending`() {
        session.startWithRunnable(runnable = PendingPrepareRunnable()) {}

        assertThat(session.state).isEqualTo(CardSession.CardSessionState.Preparing)
    }

    @Test
    fun `second start while prepare is pending fails with Busy`() {
        session.startWithRunnable(runnable = PendingPrepareRunnable()) {}
        var secondResult: CompletionResult<Unit>? = null

        session.startWithRunnable(runnable = PendingPrepareRunnable()) { secondResult = it }

        val failure = secondResult as CompletionResult.Failure
        assertThat(failure.error).isInstanceOf(TangemSdkError.Busy::class.java)
    }

    @Test
    fun `failed prepare returns the session to inactive`() {
        val runnable = PendingPrepareRunnable()
        var result: CompletionResult<Unit>? = null
        session.startWithRunnable(runnable = runnable) { result = it }

        runnable.completePrepare(CompletionResult.Failure(TangemSdkError.UserCancelled()))

        assertThat(session.state).isEqualTo(CardSession.CardSessionState.Inactive)
        val failure = result as CompletionResult.Failure
        assertThat(failure.error).isInstanceOf(TangemSdkError.UserCancelled::class.java)
    }

    private class PendingPrepareRunnable : CardSessionRunnable<Unit> {

        override val allowsRequestAccessCodeFromRepository: Boolean = false

        private var prepareCallback: CompletionCallback<Unit>? = null

        override fun prepare(session: CardSession, callback: CompletionCallback<Unit>) {
            prepareCallback = callback
        }

        fun completePrepare(result: CompletionResult<Unit>) {
            checkNotNull(prepareCallback) { "prepare was not called" }(result)
        }

        override fun run(session: CardSession, callback: CompletionCallback<Unit>) {
            error("run is not expected while prepare is pending")
        }
    }
}