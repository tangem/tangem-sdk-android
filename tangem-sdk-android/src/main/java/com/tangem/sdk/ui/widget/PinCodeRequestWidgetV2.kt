package com.tangem.sdk.ui.widget

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.core.view.updateLayoutParams
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.textfield.TextInputLayout
import com.tangem.common.CompletionResult
import com.tangem.common.UserCodeType
import com.tangem.common.core.CompletionCallback
import com.tangem.common.core.TangemSdkError
import com.tangem.common.extensions.VoidCallback
import com.tangem.sdk.R
import com.tangem.sdk.SessionViewDelegateState
import com.tangem.sdk.extensions.dpToPx
import com.tangem.sdk.extensions.hideSoftKeyboard
import com.tangem.sdk.extensions.localizedDescription
import com.tangem.sdk.extensions.show
import com.tangem.sdk.extensions.showSoftKeyboard
import com.tangem.sdk.postUI
import com.tangem.sdk.ui.common.NoAutofillTextInputEditText
import com.tangem.sdk.ui.common.setupImeActionDone

class PinCodeRequestWidgetV2(mainView: View) : BaseSessionDelegateStateWidget(mainView) {

    var onContinue: CompletionCallback<String>? = null
    var onClose: VoidCallback? = null

    private val tvTitle = mainView.findViewById<TextView>(R.id.tvTitle)
    private val tvSubtitle = mainView.findViewById<TextView>(R.id.tvSubtitle)
    private val tilPinCode = mainView.findViewById<TextInputLayout>(R.id.tilPinCode)
    private val etPinCode = mainView.findViewById<NoAutofillTextInputEditText>(R.id.etPinCode)
    private val btnForgotCode = mainView.findViewById<View>(R.id.btnForgotCode)
    private val btnContinue = mainView.findViewById<Button>(R.id.btnContinue)
    private val btnClose = mainView.findViewById<View>(R.id.btnClose)

    init {
        etPinCode.setupImeActionDone { if (btnContinue.isEnabled) btnContinue.performClick() }
        etPinCode.doAfterTextChanged { text ->
            btnContinue.isEnabled = !text.isNullOrBlank()
            if (tilPinCode.error != null) showError(null)
        }
        btnClose.setOnClickListener { onClose?.invoke() }
    }

    override fun setState(params: SessionViewDelegateState) {
        if (params !is SessionViewDelegateState.PinRequested) return

        tvTitle.text = getString(
            when (params.type) {
                UserCodeType.AccessCode -> R.string.user_code_request_access_code_title
                UserCodeType.Passcode -> R.string.user_code_request_passcode_title
            },
        )
        tvSubtitle.text = params.cardIdSuffix
            ?.let { getFormattedString(R.string.user_code_request_subtitle_with_card_format, it) }
            ?: getString(R.string.user_code_request_subtitle)
        tilPinCode.hint = getString(
            when (params.type) {
                UserCodeType.AccessCode -> R.string.user_code_request_access_code_label
                UserCodeType.Passcode -> R.string.pin2
            },
        )

        etPinCode.setText("")
        etPinCode.setSavedCodeRequest(params.savedCodeRequest)
        showError(if (params.isFirstAttempt) null else params.type.wrongCodeMessage())
        postUI(msTime = 1000) { etPinCode.showSoftKeyboard() }

        btnContinue.setOnClickListener {
            val pin = etPinCode.text?.toString().orEmpty().trim()
            if (pin.isNotEmpty()) submit(CompletionResult.Success(pin))
        }
        btnForgotCode.show(params.showForgotButton)
        btnForgotCode.setOnClickListener {
            showError(null)
            submit(CompletionResult.Failure(TangemSdkError.UserForgotTheCode()))
        }
    }

    fun submitSavedCode(code: String) {
        etPinCode.setText(code)
        submit(CompletionResult.Success(code))
    }

    private fun submit(result: CompletionResult<String>) {
        mainView.requestFocus()
        etPinCode.hideSoftKeyboard()
        postUI(msTime = 250) { onContinue?.invoke(result) }
    }

    private fun showError(message: String?) {
        val isError = message != null
        tilPinCode.error = message
        tilPinCode.isErrorEnabled = isError
        btnForgotCode.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            topMargin = if (isError) 0 else mainView.dpToPx(FORGOT_BUTTON_TOP_DP).toInt()
        }
    }

    private fun UserCodeType.nameResId(): Int = when (this) {
        UserCodeType.AccessCode -> R.string.pin1
        UserCodeType.Passcode -> R.string.pin2
    }

    private fun UserCodeType.wrongCodeMessage(): String {
        val error = when (this) {
            UserCodeType.AccessCode -> TangemSdkError.WrongAccessCode()
            UserCodeType.Passcode -> TangemSdkError.WrongPasscode()
        }
        return String.format(error.localizedDescription(mainView.context), getString(nameResId()))
    }

    private companion object {
        const val FORGOT_BUTTON_TOP_DP = 4f
    }
}