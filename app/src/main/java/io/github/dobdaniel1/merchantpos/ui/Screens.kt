package io.github.dobdaniel1.merchantpos.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.dobdaniel1.merchantpos.data.Transaction
import io.github.dobdaniel1.merchantpos.domain.Card
import io.github.dobdaniel1.merchantpos.domain.Money
import kotlinx.coroutines.awaitCancellation
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val PAD = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)

@Composable
private fun Message(text: String?, tag: String, color: Color = MaterialTheme.colorScheme.error) {
    if (text == null) return
    Text(
        text,
        color = color,
        modifier = Modifier.testTag(tag).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
fun SetupScreen(screen: Screen.Setup, onConnect: (String, String, String, String) -> Unit) {
    var url by rememberSaveable(screen.form) { mutableStateOf(screen.form.url) }
    var terminalId by rememberSaveable(screen.form) { mutableStateOf(screen.form.terminalId) }
    var merchantId by rememberSaveable(screen.form) { mutableStateOf(screen.form.merchantId) }
    // Not saveable: the key must not be written to the saved instance state.
    var key by remember { mutableStateOf("") }

    Column(PAD.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Enter the switch address and the key issued for this terminal. " +
                "The key is stored encrypted with the Android Keystore.",
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedTextField(
            url, { url = it }, Modifier.fillMaxWidth().testTag("setup_url"),
            label = { Text("Switch URL") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        OutlinedTextField(
            terminalId, { terminalId = it.take(8) }, Modifier.fillMaxWidth().testTag("setup_terminal_id"),
            label = { Text("Terminal ID") }, singleLine = true,
        )
        OutlinedTextField(
            merchantId, { merchantId = it.take(15) }, Modifier.fillMaxWidth().testTag("setup_merchant_id"),
            label = { Text("Merchant ID") }, singleLine = true,
        )
        OutlinedTextField(
            key, { key = it }, Modifier.fillMaxWidth().testTag("setup_key"),
            label = { Text("Terminal key") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        Message(screen.error, "setup_error")
        Button(
            onClick = { onConnect(url, terminalId, merchantId, key) },
            enabled = !screen.busy,
            modifier = Modifier.fillMaxWidth().height(52.dp).testTag("setup_connect"),
        ) {
            if (screen.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Connect")
        }
    }
}

@Composable
fun SaleScreen(
    screen: Screen.Sale,
    onKey: (String) -> Unit,
    onRefund: (Boolean) -> Unit,
    onCharge: () -> Unit,
) {
    Column(PAD.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!screen.refund, { onRefund(false) }, { Text("Sale") }, Modifier.testTag("mode_sale"))
            FilterChip(screen.refund, { onRefund(true) }, { Text("Refund") }, Modifier.testTag("mode_refund"))
        }
        Spacer(Modifier.height(16.dp))
        Text(
            Money.format(screen.amount),
            fontSize = 40.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.testTag("sale_amount").semantics { heading() },
        )
        Message(screen.notice, "sale_notice")
        if (screen.pendingReversals > 0) {
            val n = screen.pendingReversals
            Message("$n reversal${if (n == 1) "" else "s"} waiting to be sent", "sale_pending")
        }
        Spacer(Modifier.weight(1f))
        Keypad(onKey)
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = onCharge,
            enabled = screen.amount > 0,
            modifier = Modifier.fillMaxWidth().height(56.dp).testTag("sale_charge"),
        ) {
            Text((if (screen.refund) "Refund " else "Charge ") + Money.format(screen.amount), fontSize = 18.sp)
        }
    }
}

/** An empty key in [bottomLeft] leaves its place blank. */
@Composable
private fun Keypad(onKey: (String) -> Unit, bottomLeft: String = "00") {
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf(bottomLeft, "0", "back"))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { key ->
                    if (key.isEmpty()) {
                        Spacer(Modifier.weight(1f))
                        return@forEach
                    }
                    FilledTonalButton(
                        onClick = { onKey(key) },
                        modifier = Modifier.weight(1f).height(56.dp).testTag("key_$key"),
                    ) {
                        if (key == "back") {
                            // On the label: set on the button, the description was dropped and only "⌫" was read out.
                            Text("⌫", Modifier.semantics { contentDescription = "Delete" }, fontSize = 22.sp)
                        } else {
                            Text(key, fontSize = 22.sp)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun CardScreen(screen: Screen.Card, debug: Boolean, onPay: (String, String) -> Unit, onCancel: () -> Unit) {
    // Plain remember: card data must never reach the saved instance state.
    var pan by remember { mutableStateOf(TextFieldValue()) }
    var expiry by remember { mutableStateOf(TextFieldValue()) }
    var onExpiry by remember { mutableStateOf(false) }
    val panFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { panFocus.requestFocus() }

    Column(PAD.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            (if (screen.refund) "Refund " else "Charge ") + Money.format(screen.amount),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.testTag("card_amount"),
        )
        // The keypad below replaces the system keyboard: it is faster, and the card number never
        // passes through a keyboard app. Hardware keys and accessibility text entry still work.
        InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    pan, { pan = it.digits(19) },
                    Modifier.fillMaxWidth().testTag("card_pan").focusRequester(panFocus)
                        .onFocusChanged { if (it.isFocused) onExpiry = false },
                    label = { Text("Card number") }, singleLine = true,
                    visualTransformation = CardNumberTransformation,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )
                OutlinedTextField(
                    expiry, { expiry = it.digits(4) },
                    Modifier.fillMaxWidth().testTag("card_expiry").onFocusChanged { if (it.isFocused) onExpiry = true },
                    label = { Text("Expiry (MM/YY)") }, singleLine = true,
                    visualTransformation = ExpiryTransformation,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )
            }
        }
        Message(screen.error, "card_error")
        Keypad(
            onKey = { key ->
                if (onExpiry) expiry = endOf(pressDigit(expiry.text, key, 4))
                else pan = endOf(pressDigit(pan.text, key, 19))
            },
            bottomLeft = "",
        )
        Button(
            onClick = { onPay(pan.text, expiry.text) },
            modifier = Modifier.fillMaxWidth().height(56.dp).testTag("card_pay"),
        ) { Text(if (screen.refund) "Refund" else "Pay", fontSize = 18.sp) }
        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().testTag("card_cancel")) { Text("Cancel") }
        if (debug) {
            TextButton(
                onClick = { pan = endOf("4111111111111111"); expiry = endOf(Card.expiryIn(24)) },
                modifier = Modifier.testTag("card_test_card"),
            ) { Text("Use test card (debug build)") }
        }
    }
}

@Composable
fun ProcessingScreen(screen: Screen.Processing) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(16.dp))
        Text(screen.message, Modifier.testTag("processing"))
    }
}

@Composable
fun ReceiptScreen(screen: Screen.Receipt, onVoid: () -> Unit, onBack: () -> Unit) {
    var confirmVoid by remember { mutableStateOf(false) }
    val good = if (isSystemInDarkTheme()) ApprovedDark else Approved

    Column(PAD.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (val outcome = screen.outcome) {
            is Outcome.Answered -> {
                val txn = outcome.txn
                Text(
                    statusLabel(txn.status),
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (txn.status == "APPROVED") good else MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("receipt_status").semantics { heading() },
                )
                if (txn.duplicate) {
                    Message("Already sent: this is the original result, nothing was charged twice.", "receipt_duplicate")
                }
                HorizontalDivider()
                Line("Type", txn.type.replaceFirstChar(Char::uppercase), "receipt_type")
                Line("Amount", Money.format(txn.amount, txn.currency), "receipt_amount")
                Line("Card", txn.panMasked, "receipt_pan")
                Line("Response", "${txn.responseCode} ${txn.responseMessage}", "receipt_response")
                txn.authCode?.let { Line("Auth code", it, "receipt_auth_code") }
                Line("RRN", txn.rrn, "receipt_rrn")
                Line("STAN", txn.stan, "receipt_stan")
                Line("Time", localTime(txn.createdAt), "receipt_time")
                if (txn.settled) Line("Settlement", "Settled, cannot be voided", "receipt_settled")
                Message(screen.notice, "receipt_notice")
                if (txn.voidable) {
                    OutlinedButton(onClick = { confirmVoid = true }, Modifier.fillMaxWidth().testTag("receipt_void")) {
                        Text(if (txn.type == "refund") "Void refund" else "Void sale")
                    }
                }
            }
            is Outcome.NoReply -> {
                Text(
                    "No reply",
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("receipt_status").semantics { heading() },
                )
                Message(
                    if (outcome.reversed) "The switch did not answer, so the transaction was reversed. Nothing was charged."
                    else "The switch did not answer. A reversal is queued and will be sent before the next transaction.",
                    "receipt_message",
                )
                HorizontalDivider()
                Line("Type", if (outcome.refund) "Refund" else "Purchase", "receipt_type")
                Line("Amount", Money.format(outcome.amount), "receipt_amount")
                Line("Card", outcome.panMasked, "receipt_pan")
                Line("STAN", outcome.stan, "receipt_stan")
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onBack, Modifier.fillMaxWidth().height(52.dp).testTag("receipt_done")) {
            Text(if (screen.fromHistory) "Back to history" else "New sale")
        }
    }

    if (confirmVoid) {
        AlertDialog(
            onDismissRequest = { confirmVoid = false },
            // A dialog is its own window, so it needs its own resource ID switch.
            modifier = Modifier.semantics { testTagsAsResourceId = true },
            title = { Text("Void this transaction?") },
            text = { Text("It is cancelled in full and will not be settled. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = { confirmVoid = false; onVoid() }, Modifier.testTag("void_confirm")) { Text("Void") }
            },
            dismissButton = {
                TextButton(onClick = { confirmVoid = false }, Modifier.testTag("void_dismiss")) { Text("Keep") }
            },
        )
    }
}

@Composable
private fun Line(label: String, value: String, tag: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(0.4f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(0.6f).testTag(tag), fontWeight = FontWeight.Medium)
    }
}

@Composable
fun HistoryScreen(
    screen: Screen.History,
    list: LazyListState,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onOpen: (Transaction) -> Unit,
) {
    // Ask for the next page a few rows before the end, and again if a page did not fill the screen.
    val nearEnd by remember(list) {
        derivedStateOf {
            val info = list.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 5
        }
    }
    LaunchedEffect(nearEnd, screen.items.size, screen.moreError) {
        if (nearEnd && screen.moreError == null) onLoadMore()
    }

    Column(Modifier.fillMaxSize()) {
        Row(PAD.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Newest first", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onRefresh, enabled = !screen.loading, modifier = Modifier.testTag("history_refresh")) {
                Text("Refresh")
            }
        }
        when {
            screen.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.testTag("history_loading"))
            }
            screen.error != null -> Column(PAD) { Message(screen.error, "history_error") }
            screen.items.isEmpty() -> Text("No transactions yet", PAD.testTag("history_empty"))
            else -> LazyColumn(Modifier.fillMaxSize().testTag("history_list"), state = list) {
                items(screen.items, key = { it.id }) { txn ->
                    Column(
                        Modifier.fillMaxWidth()
                            .clickable { onOpen(txn) }
                            .testTag("history_${txn.rrn}")
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                    ) {
                        Row {
                            Text(Money.format(txn.amount, txn.currency), Modifier.weight(1f), fontWeight = FontWeight.Medium)
                            Text(statusLabel(txn.status), Modifier.testTag("history_status"))
                        }
                        Text(
                            "${txn.type.replaceFirstChar(Char::uppercase)} · ${txn.panMasked} · ${localTime(txn.createdAt)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    HorizontalDivider()
                }
                item(key = "footer") {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        when {
                            screen.loadingMore -> CircularProgressIndicator(Modifier.testTag("history_loading_more"))
                            screen.moreError != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Message(screen.moreError, "history_more_error")
                                TextButton(onClick = onLoadMore, Modifier.testTag("history_retry")) { Text("Try again") }
                            }
                            screen.end -> Text(
                                "No older transactions",
                                Modifier.testTag("history_end"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

fun statusLabel(status: String) = when (status) {
    "APPROVED" -> "Approved"
    "DECLINED" -> "Declined"
    "VOIDED" -> "Voided"
    "VOID_PENDING" -> "Void pending"
    "REVERSED" -> "Reversed"
    "REVERSAL_PENDING" -> "Reversal pending"
    else -> status
}

private val TIME = DateTimeFormatter.ofPattern("d MMM HH:mm")

fun localTime(iso: String): String =
    runCatching { OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.systemDefault()).format(TIME) }.getOrDefault(iso)
