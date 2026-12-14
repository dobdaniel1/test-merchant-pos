package io.github.dobdaniel1.merchantpos.domain

import java.util.Locale

object Money {
    /** The switch's largest amount in minor units. */
    const val MAX_MINOR = 9_999_999_999L

    private val CODES = mapOf("566" to "NGN", "840" to "USD", "978" to "EUR", "826" to "GBP")

    fun format(minor: Long, currency: String = "566"): String {
        val code = CODES[currency] ?: currency
        val major = "%,d".format(Locale.US, minor / 100)
        return "$code $major.%02d".format(Locale.US, minor % 100)
    }

    /** Keypad entry in minor units: digits shift in from the right, as on a card terminal. */
    fun press(current: Long, key: String): Long {
        if (key == "back") return current / 10
        val next = key.fold(current) { acc, ch -> acc * 10 + ch.digitToInt() }
        return if (next > MAX_MINOR) current else next
    }
}
