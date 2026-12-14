package io.github.dobdaniel1.merchantpos.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.YearMonth
import java.util.Locale

class DomainTest {

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = ["4111111111111111", "5555555555554444", "378282246310005", "4000056655665556"])
    @DisplayName("Check that public test card numbers pass the Luhn check")
    fun luhnPasses(pan: String) = assertTrue(Card.luhnValid(pan))

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = ["4111111111111112", "5555555555554445", "", "4111x11111111111"])
    @DisplayName("Check that a card number with a wrong digit or a non-digit fails the Luhn check")
    fun luhnFails(pan: String) = assertFalse(Card.luhnValid(pan))

    @ParameterizedTest(name = "{0} shows as {1}")
    @CsvSource("4111111111111111, 411111******1111", "4000000000000000002, 400000*********0002", "1234567890, 1234567890")
    @DisplayName("Check that the mask shows only the first six and last four digits")
    fun mask(pan: String, masked: String) = assertEquals(masked, Card.mask(pan))

    @ParameterizedTest(name = "{0} {1}: {2}")
    @CsvSource(
        "41111111111, 1228, Card number must be 12 to 19 digits",
        "4111111111111112, 1228, Card number is not valid",
        "4111111111111111, 1328, Expiry must be MM/YY",
        "4111111111111111, 128, Expiry must be MM/YY",
    )
    @DisplayName("Check that a keyed card is stopped with a message naming the problem")
    fun cardCheck(pan: String, expiry: String, message: String) = assertEquals(message, Card.check(pan, expiry))

    @Test
    @DisplayName("Check that a valid keyed card passes and its MM/YY expiry is sent as YYMM")
    fun expiryOrder() {
        assertNull(Card.check("4111111111111111", "0928"))
        assertEquals("2809", Card.toYymm("0928"))
    }

    @Test
    @DisplayName("Check that the test card expiry is the given number of months ahead")
    fun expiryIn() = assertEquals("0128", Card.expiryIn(2, YearMonth.of(2027, 11)))

    @ParameterizedTest(name = "{0} is {1}")
    @CsvSource("0, NGN 0.00", "5, NGN 0.05", "1250, NGN 12.50", "123456789, 'NGN 1,234,567.89'")
    @DisplayName("Check that amounts in minor units show the currency code and two decimals")
    fun money(minor: Long, shown: String) = assertEquals(shown, Money.format(minor))

    @Test
    @DisplayName("Check that keypad digits shift in from the right and delete removes the last one")
    fun keypad() {
        val keys = listOf("1", "2", "5", "00", "back")
        val amounts = keys.runningFold(0L) { amount, key -> Money.press(amount, key) }.drop(1)
        assertEquals(listOf(1L, 12L, 125L, 12500L, 1250L), amounts)
    }

    @Test
    @DisplayName("Check that keypad entry stops at the switch's largest amount")
    fun keypadLimit() {
        val full = "9999999999".fold(0L) { amount, d -> Money.press(amount, d.toString()) }
        assertEquals(Money.MAX_MINOR, full)
        assertEquals(Money.MAX_MINOR, Money.press(full, "9"))
    }

    @ParameterizedTest(name = "after {0} comes {1}")
    @CsvSource("0, 1", "1, 2", "41, 42", "999998, 999999", "999999, 1", "-5, 1", "1000000, 1")
    @DisplayName("Check that the STAN counts from 1 to 999999 and then wraps back to 1")
    fun stan(last: Int, next: Int) = assertEquals(next, Stan.after(last))

    @Test
    @DisplayName("Check that the STAN and expiry use ASCII digits whatever the device language")
    fun asciiDigits() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))
            assertEquals("000042", Stan.format(42))
            assertEquals("0128", Card.expiryIn(2, YearMonth.of(2027, 11)))
            assertEquals("NGN 12.50", Money.format(1250))
        } finally {
            Locale.setDefault(before)
        }
    }
}
