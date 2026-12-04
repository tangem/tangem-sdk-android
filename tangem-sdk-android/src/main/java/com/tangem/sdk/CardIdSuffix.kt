package com.tangem.sdk

import com.tangem.common.CardIdFormatter
import com.tangem.common.core.CardIdDisplayFormat

private const val CARD_ID_SUFFIX_LENGTH = 4

/** The last digits of the device number as the user sees them, or `null` if the number is not shown. */
internal fun formatCardIdSuffix(cardId: String, format: CardIdDisplayFormat): String? {
    val suffixFormat = when (format) {
        CardIdDisplayFormat.None -> return null
        is CardIdDisplayFormat.LastLuhn -> CardIdDisplayFormat.LastLuhn(CARD_ID_SUFFIX_LENGTH)
        else -> CardIdDisplayFormat.Last(CARD_ID_SUFFIX_LENGTH)
    }
    return CardIdFormatter(suffixFormat).getFormattedCardId(cardId)
}