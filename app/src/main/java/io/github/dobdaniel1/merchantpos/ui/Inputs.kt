package io.github.dobdaniel1.merchantpos.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

/** Shows 4111111111111111 as 4111 1111 1111 1111. The field value stays digits only. */
object CardNumberTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val shown = text.text.chunked(4).joinToString(" ")
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int) =
                (offset + if (offset > 0) (offset - 1) / 4 else 0).coerceAtMost(shown.length)

            override fun transformedToOriginal(offset: Int) = (offset - offset / 5).coerceAtMost(text.length)
        }
        return TransformedText(AnnotatedString(shown), mapping)
    }
}

/** Shows 1228 as 12/28. */
object ExpiryTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val shown = if (raw.length > 2) raw.take(2) + "/" + raw.drop(2) else raw
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = if (offset <= 2) offset else offset + 1

            override fun transformedToOriginal(offset: Int) =
                (if (offset <= 2) offset else offset - 1).coerceAtMost(raw.length)
        }
        return TransformedText(AnnotatedString(shown), mapping)
    }
}

fun digitsOnly(value: String, max: Int) = value.filter(Char::isDigit).take(max)

fun endOf(text: String) = TextFieldValue(text, TextRange(text.length))

/** Typed or set text, cut to digits. The cursor stays put unless the text had to change. */
fun TextFieldValue.digits(max: Int): TextFieldValue {
    val clean = digitsOnly(text, max)
    return if (clean == text) this else endOf(clean)
}

/** A key from the in-app keypad: a digit is added up to [max], "back" deletes the last one. */
fun pressDigit(value: String, key: String, max: Int) =
    if (key == "back") value.dropLast(1) else digitsOnly(value + key, max)
