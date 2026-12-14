package io.github.dobdaniel1.merchantpos.domain

import java.util.Locale

/** System trace audit number: six digits, 000001 to 999999, then back to 000001. */
object Stan {
    fun after(last: Int): Int = if (last !in 1..999_999) 1 else last % 999_999 + 1

    // Locale.ROOT: in some device languages %d gives non-ASCII digits, which the switch rejects.
    fun format(stan: Int): String = "%06d".format(Locale.ROOT, stan)
}
