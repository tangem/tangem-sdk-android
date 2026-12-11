package com.tangem.sdk.ui.widget

import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.tangem.common.extensions.VoidCallback
import com.tangem.sdk.R
import com.tangem.sdk.SessionViewDelegateState
import com.tangem.sdk.extensions.hideSoftKeyboard
import com.tangem.sdk.extensions.showSoftKeyboard
import com.tangem.sdk.postUI
import com.tangem.sdk.ui.common.setupImeActionDone

class PinCodeModificationWidgetV2(mainView: View) : BaseSessionDelegateStateWidget(mainView) {

    var onSave: ((String) -> Unit)? = null
    var onClose: VoidCallback? = null

    private val tvSubtitle = mainView.findViewById<TextView>(R.id.tvSubtitle)
    private val tilPinCodeConfirm = mainView.findViewById<TextInputLayout>(R.id.tilPinCodeConfirm)
    private val etPinCode = mainView.findViewById<TextInputEditText>(R.id.etPinCode)
    private val etPinCodeConfirm = mainView.findViewById<TextInputEditText>(R.id.etPinCodeConfirm)
    private val btnContinue = mainView.findViewById<Button>(R.id.btnContinue)

    private val showValidationError = Runnable { showError(validate()) }

    init {
        etPinCode.doAfterTextChanged { onCodesChanged() }
        etPinCodeConfirm.doAfterTextChanged { onCodesChanged() }
        etPinCodeConfirm.setupImeActionDone { if (btnContinue.isEnabled) btnContinue.performClick() }
        mainView.findViewById<View>(R.id.btnClose).setOnClickListener { onClose?.invoke() }
        btnContinue.setOnClickListener {
            // guards against performClick() calls that bypass the isEnabled check
            if (validate() != CodesState.MATCH) return@setOnClickListener
            mainView.requestFocus()
            mainView.hideSoftKeyboard()
            val code = etPinCodeConfirm.text?.toString().orEmpty().trim()
            onSave?.let { save -> postUI(msTime = 250) { save(code) } }
        }
    }

    override fun setState(params: SessionViewDelegateState) {
        if (params !is SessionViewDelegateState.PinChangeRequested) return

        tvSubtitle.text = params.cardIdSuffix
            ?.let { getFormattedString(R.string.user_code_change_subtitle_with_card_format, it) }
            ?: getString(R.string.user_code_change_subtitle)
        etPinCode.setText("")
        etPinCodeConfirm.setText("")
        showError(CodesState.UNDEFINED)
        etPinCode.requestFocus()
        postUI(msTime = 1000) { etPinCode.showSoftKeyboard() }
    }

    private fun onCodesChanged() {
        val state = validate()
        btnContinue.isEnabled = state == CodesState.MATCH
        mainView.removeCallbacks(showValidationError)
        if (state == CodesState.MATCH || state == CodesState.UNDEFINED) {
            showError(state)
        } else {
            mainView.postDelayed(showValidationError, VALIDATION_ERROR_DELAY_MS)
        }
    }

    private fun showError(state: CodesState) {
        val message = when (state) {
            CodesState.TOO_SHORT -> getFormattedString(
                R.string.error_pin_too_short_format,
                getString(R.string.pin1),
                PIN_CODE_MIN_LENGTH,
            )
            CodesState.NOT_MATCH -> getString(R.string.pin_confirm_error_format)
            CodesState.UNDEFINED, CodesState.MATCH -> null
        }
        tilPinCodeConfirm.error = message
        tilPinCodeConfirm.isErrorEnabled = message != null
    }

    private fun validate(): CodesState {
        val code = etPinCode.text?.toString().orEmpty().trim()
        val confirmation = etPinCodeConfirm.text?.toString().orEmpty().trim()
        return when {
            code.isEmpty() || confirmation.isEmpty() -> CodesState.UNDEFINED
            code.length < PIN_CODE_MIN_LENGTH || confirmation.length < PIN_CODE_MIN_LENGTH -> CodesState.TOO_SHORT
            code == confirmation -> CodesState.MATCH
            else -> CodesState.NOT_MATCH
        }
    }

    private enum class CodesState { UNDEFINED, TOO_SHORT, NOT_MATCH, MATCH }

    private companion object {
        const val PIN_CODE_MIN_LENGTH = 4
        const val VALIDATION_ERROR_DELAY_MS = 400L
    }
}