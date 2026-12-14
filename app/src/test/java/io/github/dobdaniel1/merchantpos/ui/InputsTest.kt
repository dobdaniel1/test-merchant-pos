package io.github.dobdaniel1.merchantpos.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class InputsTest {
    @Test
    @DisplayName("Check that the card keypad adds digits up to the field's length and deletes the last one")
    fun keypad() {
        assertEquals("41", pressDigit("4", "1", 19))
        assertEquals("1228", pressDigit("1228", "9", 4))
        assertEquals("122", pressDigit("1228", "back", 4))
        assertEquals("", pressDigit("", "back", 4))
    }

    @Test
    @DisplayName("Check that text set on a card field keeps only digits and puts the cursor after them")
    fun setText() {
        assertEquals(TextFieldValue("4111111111111111", TextRange(16)), TextFieldValue("4111 1111 1111 1111").digits(19))
        val typed = TextFieldValue("4111", TextRange(2))
        assertEquals(typed, typed.digits(19))
    }
}
