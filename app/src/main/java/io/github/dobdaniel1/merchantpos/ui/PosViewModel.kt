package io.github.dobdaniel1.merchantpos.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.dobdaniel1.merchantpos.data.AuthorizationRequest
import io.github.dobdaniel1.merchantpos.data.KeyCheck
import io.github.dobdaniel1.merchantpos.data.PendingReversal
import io.github.dobdaniel1.merchantpos.data.PosStore
import io.github.dobdaniel1.merchantpos.data.Reply
import io.github.dobdaniel1.merchantpos.data.ReversalByOriginal
import io.github.dobdaniel1.merchantpos.data.SwitchApi
import io.github.dobdaniel1.merchantpos.data.TerminalConfig
import io.github.dobdaniel1.merchantpos.data.Transaction
import io.github.dobdaniel1.merchantpos.domain.Card
import io.github.dobdaniel1.merchantpos.domain.Money
import io.github.dobdaniel1.merchantpos.domain.Stan
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneOffset

data class SetupForm(val url: String, val terminalId: String = "", val merchantId: String = "")

sealed interface Screen {
    data class Setup(val form: SetupForm, val error: String? = null, val busy: Boolean = false) : Screen
    data class Sale(
        val amount: Long = 0,
        val refund: Boolean = false,
        val notice: String? = null,
        val pendingReversals: Int = 0,
    ) : Screen
    data class Card(val amount: Long, val refund: Boolean, val error: String? = null) : Screen
    data class Processing(val message: String) : Screen
    data class Receipt(val outcome: Outcome, val fromHistory: Boolean = false, val notice: String? = null) : Screen
    data class History(
        val items: List<Transaction> = emptyList(),
        val loading: Boolean = true,
        val error: String? = null,
        val end: Boolean = false,
        val loadingMore: Boolean = false,
        val moreError: String? = null,
    ) : Screen
}

sealed interface Outcome {
    data class Answered(val txn: Transaction) : Outcome

    /** Sent, but no answer came back. The sale is reversed by terminal and STAN, as with an ISO 8583 0400. */
    data class NoReply(
        val amount: Long,
        val refund: Boolean,
        val stan: String,
        val panMasked: String,
        val reversed: Boolean,
    ) : Outcome
}

class PosViewModel(
    private val store: PosStore,
    private val apiFor: (TerminalConfig) -> SwitchApi,
    private val defaultUrl: String,
    private val today: () -> LocalDate = { LocalDate.now(ZoneOffset.UTC) },
) : ViewModel() {

    private var api: SwitchApi? = store.terminal?.let(apiFor)
    private var shownHistory: Screen.History? = null

    private val _screen = MutableStateFlow(if (api != null) sale() else Screen.Setup(SetupForm(defaultUrl)))
    val screen: StateFlow<Screen> = _screen.asStateFlow()

    fun connect(url: String, terminalId: String, merchantId: String, key: String) {
        val form = SetupForm(url.trim(), terminalId.trim(), merchantId.trim())
        val error = when {
            !form.url.matches(URL) -> "Switch URL must start with http:// or https://"
            !form.terminalId.matches(TERMINAL_ID) -> "Terminal ID is 8 letters or digits"
            !form.merchantId.matches(MERCHANT_ID) -> "Merchant ID is 15 letters or digits"
            key.isBlank() -> "Enter the terminal key"
            else -> null
        }
        if (error != null) {
            _screen.value = Screen.Setup(form, error)
            return
        }
        val candidate = TerminalConfig(form.url, form.terminalId, form.merchantId, key.trim())
        _screen.value = Screen.Setup(form, busy = true)
        viewModelScope.launch {
            val client = apiFor(candidate)
            val problem = when (val check = client.checkKey()) {
                KeyCheck.OperatorKey -> "That is the operator key. Use this terminal's own key."
                is KeyCheck.Failed -> describe(check.reply)
                is KeyCheck.Terminal -> {
                    val other = check.latest?.terminalId?.takeIf { it != candidate.terminalId }
                    if (other != null) {
                        "This key belongs to terminal $other"
                    } else {
                        store.terminal = candidate
                        // Carry on from the switch's last STAN, so a reinstall does not repeat today's numbers.
                        store.lastStan = check.latest?.stan?.toIntOrNull() ?: 0
                        api = client
                        null
                    }
                }
            }
            _screen.value = if (problem == null) sale() else Screen.Setup(form, problem)
        }
    }

    fun press(key: String) = updateSale { it.copy(amount = Money.press(it.amount, key), notice = null) }

    fun setRefund(refund: Boolean) = updateSale { it.copy(refund = refund, notice = null) }

    fun charge() {
        val sale = _screen.value as? Screen.Sale ?: return
        if (sale.amount > 0) _screen.value = Screen.Card(sale.amount, sale.refund)
    }

    fun pay(pan: String, expiryMmYy: String) {
        val card = _screen.value as? Screen.Card ?: return
        Card.check(pan, expiryMmYy)?.let {
            _screen.value = card.copy(error = it)
            return
        }
        val config = store.terminal ?: return signOut()
        val api = api ?: return signOut()
        val stan = Stan.after(store.lastStan)
        // Saved before sending, so a crash mid-request never reuses the number.
        store.lastStan = stan
        val request = AuthorizationRequest(
            type = if (card.refund) "refund" else "purchase",
            pan = pan,
            expiry = Card.toYymm(expiryMmYy)!!,
            amount = card.amount,
            currency = CURRENCY,
            stan = Stan.format(stan),
            terminalId = config.terminalId,
            merchantId = config.merchantId,
        )
        val businessDate = today().toString()
        _screen.value = Screen.Processing("Sending to the switch")
        viewModelScope.launch {
            sendPendingReversals(api, config)
            _screen.value = when (val reply = api.authorize(request)) {
                is Reply.Ok -> Screen.Receipt(Outcome.Answered(reply.value))
                is Reply.Refused -> keyRevoked(reply) ?: sale(card.amount, card.refund, describe(reply))
                Reply.Unreachable -> sale(card.amount, card.refund, "Cannot reach the switch. Nothing was charged.")
                Reply.NoReply -> {
                    _screen.value = Screen.Processing("No reply. Reversing")
                    val reversal = PendingReversal(config.terminalId, request.stan, businessDate)
                    val reversed = send(api, reversal)
                    if (!reversed) store.addPending(reversal)
                    Screen.Receipt(Outcome.NoReply(card.amount, card.refund, request.stan, Card.mask(pan), reversed))
                }
            }
        }
    }

    fun void() {
        val receipt = _screen.value as? Screen.Receipt ?: return
        val txn = (receipt.outcome as? Outcome.Answered)?.txn?.takeIf { it.voidable } ?: return
        val api = api ?: return signOut()
        _screen.value = Screen.Processing("Voiding")
        viewModelScope.launch {
            _screen.value = when (val reply = api.void(txn.id)) {
                is Reply.Ok -> receipt.copy(outcome = Outcome.Answered(reply.value), notice = null)
                is Reply.Refused -> keyRevoked(reply) ?: receipt.copy(notice = describe(reply))
                else -> receipt.copy(notice = describe(reply) + ". It is not voided yet, try again.")
            }
        }
    }

    fun openHistory() {
        val api = api ?: return signOut()
        val config = store.terminal ?: return signOut()
        shownHistory = null
        _screen.value = Screen.History()
        viewModelScope.launch {
            sendPendingReversals(api, config)
            _screen.value = when (val reply = api.transactions(PAGE)) {
                is Reply.Ok -> Screen.History(reply.value, loading = false, end = reply.value.size < PAGE)
                is Reply.Refused -> keyRevoked(reply) ?: Screen.History(loading = false, error = describe(reply))
                else -> Screen.History(loading = false, error = describe(reply))
            }
        }
    }

    /** The next page starts after the last transaction shown, so new sales never repeat a row. */
    fun loadMore() {
        val shown = _screen.value as? Screen.History ?: return
        if (shown.loading || shown.loadingMore || shown.end || shown.items.isEmpty()) return
        val api = api ?: return signOut()
        _screen.value = shown.copy(loadingMore = true, moreError = null)
        viewModelScope.launch {
            val reply = api.transactions(PAGE, before = shown.items.last().id)
            // A refresh or a new screen in the meantime makes this page stale.
            val now = _screen.value as? Screen.History ?: return@launch
            if (!now.loadingMore) return@launch
            _screen.value = when (reply) {
                is Reply.Ok -> now.copy(
                    items = (now.items + reply.value).distinctBy { it.id },
                    loadingMore = false,
                    end = reply.value.size < PAGE,
                )
                is Reply.Refused -> keyRevoked(reply) ?: now.copy(loadingMore = false, moreError = describe(reply))
                else -> now.copy(loadingMore = false, moreError = describe(reply))
            }
        }
    }

    fun openTransaction(txn: Transaction) {
        shownHistory = _screen.value as? Screen.History
        _screen.value = Screen.Receipt(Outcome.Answered(txn), fromHistory = true)
    }

    /** Back to the pages already loaded, with any void made on the receipt. */
    private fun backToHistory(receipt: Screen.Receipt) {
        val saved = shownHistory ?: return openHistory()
        val txn = (receipt.outcome as? Outcome.Answered)?.txn
        _screen.value = saved.copy(items = saved.items.map { if (it.id == txn?.id) txn else it })
    }

    fun back() {
        when (val s = _screen.value) {
            is Screen.Card -> _screen.value = sale(s.amount, s.refund)
            is Screen.Receipt -> if (s.fromHistory) backToHistory(s) else newSale()
            is Screen.History -> newSale()
            else -> Unit
        }
    }

    fun newSale() {
        _screen.value = sale()
    }

    fun signOut() {
        val old = store.terminal
        store.terminal = null
        api = null
        _screen.value = Screen.Setup(SetupForm(old?.url ?: defaultUrl, old?.terminalId.orEmpty(), old?.merchantId.orEmpty()))
    }

    private fun updateSale(change: (Screen.Sale) -> Screen.Sale) {
        (_screen.value as? Screen.Sale)?.let { _screen.value = change(it) }
    }

    private fun sale(amount: Long = 0, refund: Boolean = false, notice: String? = null): Screen.Sale {
        val terminalId = store.terminal?.terminalId
        return Screen.Sale(amount, refund, notice, store.pendingReversals.count { it.terminalId == terminalId })
    }

    private suspend fun sendPendingReversals(api: SwitchApi, config: TerminalConfig) {
        store.pendingReversals.filter { it.terminalId == config.terminalId }.forEach {
            if (send(api, it)) store.removePending(it)
        }
    }

    private suspend fun send(api: SwitchApi, r: PendingReversal) =
        api.reverseByOriginal(ReversalByOriginal(r.terminalId, r.stan, r.businessDate)) is Reply.Ok

    /** A 401 after setup means the key was revoked, so the terminal must be set up again. */
    private fun keyRevoked(reply: Reply.Refused): Screen? {
        if (reply.status != 401) return null
        val old = store.terminal
        signOut()
        return Screen.Setup(
            SetupForm(old?.url ?: defaultUrl, old?.terminalId.orEmpty(), old?.merchantId.orEmpty()),
            "The switch no longer accepts this terminal's key. Enter a new key.",
        )
    }

    companion object {
        const val CURRENCY = "566"
        const val PAGE = 20
        private val URL = Regex("^https?://\\S+$")
        private val TERMINAL_ID = Regex("^[A-Za-z0-9]{8}$")
        private val MERCHANT_ID = Regex("^[A-Za-z0-9]{15}$")

        fun describe(reply: Reply<*>): String = when (reply) {
            is Reply.Refused -> when (reply.status) {
                401 -> "The switch did not accept this key"
                403 -> "This key does not belong to this terminal or merchant"
                else -> reply.detail
            }
            Reply.Unreachable -> "Cannot reach the switch"
            Reply.NoReply -> "The switch did not answer"
            is Reply.Ok -> "OK"
        }
    }
}
