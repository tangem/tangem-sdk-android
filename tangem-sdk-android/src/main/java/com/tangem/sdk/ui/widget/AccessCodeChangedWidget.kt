package com.tangem.sdk.ui.widget

import android.view.View
import android.widget.TextView
import com.tangem.common.extensions.VoidCallback
import com.tangem.sdk.R
import com.tangem.sdk.SessionViewDelegateState

class AccessCodeChangedWidget(mainView: View) : BaseSessionDelegateStateWidget(mainView) {

    var onFinish: VoidCallback? = null

    private val tvMessage = mainView.findViewById<TextView>(R.id.tvMessage)

    init {
        mainView.findViewById<View>(R.id.btnFinish).setOnClickListener { onFinish?.invoke() }
    }

    override fun setState(params: SessionViewDelegateState) {
        if (params !is SessionViewDelegateState.AccessCodeChanged) return

        tvMessage.text = params.cardIdSuffix
            ?.let { getFormattedString(R.string.reset_codes_success_body_format, "$CARD_ID_SUFFIX_PREFIX$it") }
            ?: getString(R.string.reset_codes_success_body)
    }

    private companion object {
        const val CARD_ID_SUFFIX_PREFIX = "••"
    }
}