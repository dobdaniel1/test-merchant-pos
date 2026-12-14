package io.github.dobdaniel1.merchantpos.domain

import java.time.YearMonth
import java.util.Locale

object Card {
    fun luhnValid(pan: String): Boolean {
        if (!pan.all(Char::isDigit) || pan.isEmpty()) return false
        val sum = pan.reversed().mapIndexed { i, ch ->
            val d = ch.digitToInt()
            if (i % 2 == 1) (d * 2).let { if (it > 9) it - 9 else it } else d
        }.sum()
        return sum % 10 == 0
    }

    /** First six and last four, as on a receipt. */
    fun mask(pan: String): String =
        if (pan.length < 13) pan else pan.take(6) + "*".repeat(pan.length - 10) + pan.takeLast(4)

    /** Returns an error to show, or null if the keyed card can be sent. */
    fun check(pan: String, expiryMmYy: String): String? = when {
        pan.length !in 12..19 || !pan.all(Char::isDigit) -> "Card number must be 12 to 19 digits"
        !luhnValid(pan) -> "Card number is not valid"
        toYymm(expiryMmYy) == null -> "Expiry must be MM/YY"
        else -> null
    }

    /** The switch takes expiry as YYMM; the card shows MM/YY. Expired cards go to the issuer, which declines them. */
    fun toYymm(expiryMmYy: String): String? {
        if (expiryMmYy.length != 4 || !expiryMmYy.all(Char::isDigit)) return null
        val month = expiryMmYy.take(2).toInt()
        if (month !in 1..12) return null
        return expiryMmYy.takeLast(2) + expiryMmYy.take(2)
    }

    fun expiryIn(months: Long, from: YearMonth = YearMonth.now()): String =
        from.plusMonths(months).let { "%02d%02d".format(Locale.ROOT, it.monthValue, it.year % 100) }
}
