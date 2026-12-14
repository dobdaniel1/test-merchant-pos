package io.github.dobdaniel1.merchantpos.ui

import io.github.dobdaniel1.merchantpos.data.AuthorizationRequest
import io.github.dobdaniel1.merchantpos.data.KeyCheck
import io.github.dobdaniel1.merchantpos.data.MemoryPosStore
import io.github.dobdaniel1.merchantpos.data.PendingReversal
import io.github.dobdaniel1.merchantpos.data.Reply
import io.github.dobdaniel1.merchantpos.data.ReversalByOriginal
import io.github.dobdaniel1.merchantpos.data.SwitchApi
import io.github.dobdaniel1.merchantpos.data.TerminalConfig
import io.github.dobdaniel1.merchantpos.data.Transaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class PosViewModelTest {
    private val config = TerminalConfig("http://switch", "TERM0001", "MERCHANT0000001", "terminal-key")
    private val store = MemoryPosStore()
    private val api = FakeSwitch()

    @BeforeEach
    fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun reset() = Dispatchers.resetMain()

    private fun vm() = PosViewModel(store, { api }, "http://10.0.2.2:8000") { LocalDate.of(2026, 12, 12) }

    private fun signedIn(): PosViewModel {
        store.terminal = config
        return vm()
    }

    private fun PosViewModel.sale(amount: String, pan: String = "4111111111111111", expiry: String = "1228") {
        newSale()
        amount.forEach { press(it.toString()) }
        charge()
        pay(pan, expiry)
    }

    private val PosViewModel.now get() = screen.value

    @Test
    @DisplayName("Check that setup refuses the operator key, which can act for every terminal")
    fun operatorKey() {
        api.keyCheck = KeyCheck.OperatorKey
        val vm = vm()
        vm.connect(config.url, config.terminalId, config.merchantId, "local-operator-key")
        val setup = assertInstanceOf(Screen.Setup::class.java, vm.now)
        assertEquals("That is the operator key. Use this terminal's own key.", setup.error)
        assertNull(store.terminal)
    }

    @Test
    @DisplayName("Check that setup refuses a key that belongs to another terminal")
    fun otherTerminal() {
        api.keyCheck = KeyCheck.Terminal(txn(stan = "000007", terminalId = "TERM0002"))
        val vm = vm()
        vm.connect(config.url, config.terminalId, config.merchantId, config.key)
        assertEquals("This key belongs to terminal TERM0002", (vm.now as Screen.Setup).error)
        assertNull(store.terminal)
    }

    @Test
    @DisplayName("Check that setup checks each field before calling the switch")
    fun setupFields() {
        val vm = vm()
        vm.connect("10.0.2.2:8000", config.terminalId, config.merchantId, config.key)
        assertEquals("Switch URL must start with http:// or https://", (vm.now as Screen.Setup).error)
        vm.connect(config.url, "TERM1", config.merchantId, config.key)
        assertEquals("Terminal ID is 8 letters or digits", (vm.now as Screen.Setup).error)
        vm.connect(config.url, config.terminalId, "MERCHANT", config.key)
        assertEquals("Merchant ID is 15 letters or digits", (vm.now as Screen.Setup).error)
        vm.connect(config.url, config.terminalId, config.merchantId, " ")
        assertEquals("Enter the terminal key", (vm.now as Screen.Setup).error)
        assertEquals(0, api.calls)
    }

    @Test
    @DisplayName("Check that setup carries on from the switch's last STAN so a reinstall does not repeat it")
    fun stanFromSwitch() {
        api.keyCheck = KeyCheck.Terminal(txn(stan = "000041"))
        val vm = vm()
        vm.connect(config.url, config.terminalId, config.merchantId, config.key)
        assertInstanceOf(Screen.Sale::class.java, vm.now)
        assertEquals(config, store.terminal)
        vm.sale("1000")
        assertEquals("000042", api.authorized.single().stan)
    }

    @Test
    @DisplayName("Check that each sale gets the next STAN, saved before the request is sent")
    fun stanSavedFirst() {
        store.lastStan = 99
        val vm = signedIn()
        val savedWhenSent = mutableListOf<Int>()
        api.onAuthorize = { savedWhenSent += store.lastStan }
        vm.sale("1000")
        vm.sale("2000")
        assertEquals(listOf("000100", "000101"), api.authorized.map { it.stan })
        assertEquals(listOf(100, 101), savedWhenSent)
    }

    @Test
    @DisplayName("Check that an approved purchase shows its receipt with the switch's reply")
    fun approved() {
        val vm = signedIn()
        vm.sale("1250")
        val request = api.authorized.single()
        assertEquals(AuthorizationRequest("purchase", "4111111111111111", "2812", 1250, "566", "000001", "TERM0001", "MERCHANT0000001"), request)
        val receipt = assertInstanceOf(Screen.Receipt::class.java, vm.now)
        assertEquals("APPROVED", (receipt.outcome as Outcome.Answered).txn.status)
    }

    @Test
    @DisplayName("Check that a refund is sent as a refund")
    fun refund() {
        val vm = signedIn()
        vm.newSale()
        vm.setRefund(true)
        vm.press("5"); vm.press("00")
        vm.charge()
        vm.pay("4111111111111111", "1228")
        assertEquals("refund", api.authorized.single().type)
    }

    @Test
    @DisplayName("Check that an invalid card is stopped before anything is sent")
    fun invalidCard() {
        val vm = signedIn()
        vm.sale("1000", pan = "4111111111111112")
        assertEquals("Card number is not valid", (vm.now as Screen.Card).error)
        assertEquals(0, store.lastStan)
        assertEquals(0, api.calls)
    }

    @Test
    @DisplayName("Check that a sale with no reply is reversed by terminal, STAN and business date")
    fun noReplyReversed() {
        api.authorizeReply = Reply.NoReply
        val vm = signedIn()
        vm.sale("1000")
        assertEquals(listOf(ReversalByOriginal("TERM0001", "000001", "2026-12-12")), api.reversals)
        val outcome = (vm.now as Screen.Receipt).outcome as Outcome.NoReply
        assertTrue(outcome.reversed)
        assertEquals("411111******1111", outcome.panMasked)
        assertTrue(store.pendingReversals.isEmpty())
    }

    @Test
    @DisplayName("Check that a reversal that cannot be sent is kept and sent before the next sale")
    fun reversalQueued() {
        api.authorizeReply = Reply.NoReply
        api.reversalReply = Reply.Unreachable
        val vm = signedIn()
        vm.sale("1000")
        assertEquals(false, ((vm.now as Screen.Receipt).outcome as Outcome.NoReply).reversed)
        assertEquals(listOf(PendingReversal("TERM0001", "000001", "2026-12-12")), store.pendingReversals)
        vm.newSale()
        assertEquals(1, (vm.now as Screen.Sale).pendingReversals)

        api.authorizeReply = null
        api.reversalReply = Reply.Ok(Unit, 200)
        api.onAuthorize = { assertEquals(2, api.reversals.size, "the queued reversal goes first") }
        vm.sale("2000")
        assertTrue(store.pendingReversals.isEmpty())
        assertEquals(listOf("000001", "000002"), api.authorized.map { it.stan })
    }

    @Test
    @DisplayName("Check that an unreachable switch charges nothing and keeps the amount for another try")
    fun unreachable() {
        api.authorizeReply = Reply.Unreachable
        val vm = signedIn()
        vm.sale("1000")
        val sale = assertInstanceOf(Screen.Sale::class.java, vm.now)
        assertEquals(1000, sale.amount)
        assertEquals("Cannot reach the switch. Nothing was charged.", sale.notice)
        assertTrue(api.reversals.isEmpty(), "nothing left the device, so there is nothing to reverse")
    }

    @Test
    @DisplayName("Check that a revoked key sends the terminal back to setup and forgets the key")
    fun revoked() {
        api.authorizeReply = Reply.Refused(401, "Missing or invalid API key")
        val vm = signedIn()
        vm.sale("1000")
        val setup = assertInstanceOf(Screen.Setup::class.java, vm.now)
        assertEquals("The switch no longer accepts this terminal's key. Enter a new key.", setup.error)
        assertEquals("TERM0001", setup.form.terminalId)
        assertNull(store.terminal)
    }

    @Test
    @DisplayName("Check that a key for another merchant is reported on the sale screen")
    fun forbidden() {
        api.authorizeReply = Reply.Refused(403, "Forbidden")
        val vm = signedIn()
        vm.sale("1000")
        assertEquals("This key does not belong to this terminal or merchant", (vm.now as Screen.Sale).notice)
    }

    @Test
    @DisplayName("Check that voiding an approved sale sends a void, not a reversal, and the receipt shows it voided")
    fun void() {
        val vm = signedIn()
        vm.sale("1000")
        vm.void()
        assertEquals(listOf("txn-000001"), api.voided)
        assertTrue(api.reversals.isEmpty())
        assertEquals("VOIDED", ((vm.now as Screen.Receipt).outcome as Outcome.Answered).txn.status)
    }

    @Test
    @DisplayName("Check that only an approved sale or refund that is not settled yet offers a void")
    fun noVoid() {
        assertEquals(true, txn().voidable)
        assertEquals(true, txn(type = "refund").voidable)
        assertEquals(false, txn(batchId = "batch-1").voidable, "settled")
        listOf("DECLINED", "REVERSED", "REVERSAL_PENDING", "VOIDED", "VOID_PENDING").forEach {
            assertEquals(false, txn(status = it).voidable, it)
        }
    }

    @Test
    @DisplayName("Check that a void and a reversal are labelled apart")
    fun labels() {
        assertEquals("Voided", statusLabel("VOIDED"))
        assertEquals("Void pending", statusLabel("VOID_PENDING"))
        assertEquals("Reversed", statusLabel("REVERSED"))
        assertEquals("Reversal pending", statusLabel("REVERSAL_PENDING"))
    }

    @Test
    @DisplayName("Check that history lists the switch's transactions and back returns to it from a receipt")
    fun history() {
        val vm = signedIn()
        api.history = listOf(txn(stan = "000002"), txn(stan = "000001"))
        vm.openHistory()
        val history = assertInstanceOf(Screen.History::class.java, vm.now)
        assertEquals(listOf("000002", "000001"), history.items.map { it.stan })
        vm.openTransaction(history.items.first())
        vm.back()
        assertInstanceOf(Screen.History::class.java, vm.now)
        vm.back()
        assertInstanceOf(Screen.Sale::class.java, vm.now)
    }

    private fun stans(n: Int) = (n downTo 1).map { txn(stan = "%06d".format(it)) }

    private val PosViewModel.history get() = now as Screen.History

    @Test
    @DisplayName("Check that history loads older pages after the last transaction shown until the switch has no more")
    fun historyPages() {
        val vm = signedIn()
        api.history = stans(45)
        vm.openHistory()
        assertEquals(20, vm.history.items.size)
        vm.loadMore()
        vm.loadMore()
        assertEquals(api.history, vm.history.items)
        assertTrue(vm.history.end)
        assertEquals(listOf(null, "txn-000026", "txn-000006"), api.pagesAsked)
        vm.loadMore()
        assertEquals(3, api.pagesAsked.size, "no page is asked for after the last one")
    }

    @Test
    @DisplayName("Check that a full last page is followed by one empty page, then history ends")
    fun historyExactPages() {
        val vm = signedIn()
        api.history = stans(20)
        vm.openHistory()
        assertEquals(false, vm.history.end)
        vm.loadMore()
        assertEquals(20, vm.history.items.size)
        assertTrue(vm.history.end)
    }

    @Test
    @DisplayName("Check that an older page that fails keeps the rows shown and can be tried again")
    fun historyPageFails() {
        val vm = signedIn()
        api.history = stans(30)
        vm.openHistory()
        api.historyReply = Reply.Unreachable
        vm.loadMore()
        assertEquals(20, vm.history.items.size)
        assertEquals("Cannot reach the switch", vm.history.moreError)
        api.historyReply = null
        vm.loadMore()
        assertEquals(30, vm.history.items.size)
        assertNull(vm.history.moreError)
    }

    @Test
    @DisplayName("Check that back from a receipt returns to the pages already loaded, with the void made there")
    fun historyKeepsPages() {
        val vm = signedIn()
        api.history = stans(30)
        vm.openHistory()
        vm.loadMore()
        val asked = api.pagesAsked.size
        vm.openTransaction(vm.history.items[25])
        vm.void()
        vm.back()
        assertEquals(30, vm.history.items.size)
        assertEquals("VOIDED", vm.history.items[25].status)
        assertEquals(asked, api.pagesAsked.size, "nothing is loaded again")
    }

    @Test
    @DisplayName("Check that a revoked key while loading an older page sends the terminal back to setup")
    fun historyPageRevoked() {
        val vm = signedIn()
        api.history = stans(30)
        vm.openHistory()
        api.historyReply = Reply.Refused(401, "Missing or invalid API key")
        vm.loadMore()
        assertInstanceOf(Screen.Setup::class.java, vm.now)
        assertNull(store.terminal)
    }

    @Test
    @DisplayName("Check that sign out forgets the key but keeps the terminal and merchant IDs to fill in")
    fun signOut() {
        val vm = signedIn()
        vm.signOut()
        val setup = assertInstanceOf(Screen.Setup::class.java, vm.now)
        assertEquals(SetupForm("http://switch", "TERM0001", "MERCHANT0000001"), setup.form)
        assertNull(store.terminal)
    }

    private class FakeSwitch : SwitchApi {
        var calls = 0
        var keyCheck: KeyCheck = KeyCheck.Terminal(null)
        var authorizeReply: Reply<Transaction>? = null
        var reversalReply: Reply<Unit> = Reply.Ok(Unit, 200)
        var history = emptyList<Transaction>()
        var historyReply: Reply<List<Transaction>>? = null
        val pagesAsked = mutableListOf<String?>()
        var onAuthorize: () -> Unit = {}
        val authorized = mutableListOf<AuthorizationRequest>()
        val reversals = mutableListOf<ReversalByOriginal>()
        val voided = mutableListOf<String>()

        override suspend fun checkKey(): KeyCheck = keyCheck.also { calls++ }

        override suspend fun authorize(request: AuthorizationRequest): Reply<Transaction> {
            calls++
            onAuthorize()
            authorized += request
            return authorizeReply ?: Reply.Ok(txn(stan = request.stan, type = request.type), 201)
        }

        override suspend fun void(transactionId: String): Reply<Transaction> {
            calls++
            voided += transactionId
            return Reply.Ok(txn(stan = transactionId.removePrefix("txn-"), status = "VOIDED"), 200)
        }

        override suspend fun reverseByOriginal(reversal: ReversalByOriginal): Reply<Unit> {
            calls++
            reversals += reversal
            return reversalReply
        }

        override suspend fun transactions(limit: Int, before: String?): Reply<List<Transaction>> {
            calls++
            pagesAsked += before
            historyReply?.let { return it }
            val start = before?.let { id -> history.indexOfFirst { it.id == id } + 1 } ?: 0
            return Reply.Ok(history.drop(start).take(limit), 200)
        }
    }
}

fun txn(
    stan: String = "000001",
    status: String = "APPROVED",
    type: String = "purchase",
    terminalId: String = "TERM0001",
    batchId: String? = null,
) = Transaction(
    id = "txn-$stan",
    createdAt = "2026-12-12T09:30:00Z",
    businessDate = "2026-12-12",
    type = type,
    stan = stan,
    rrn = "634609$stan",
    terminalId = terminalId,
    panMasked = "411111******1111",
    amount = 1000,
    currency = "566",
    responseCode = if (status == "DECLINED") "05" else "00",
    responseMessage = if (status == "DECLINED") "Do not honour" else "Approved",
    authCode = if (status == "DECLINED") null else "A1B2C3",
    status = status,
    batchId = batchId,
)
