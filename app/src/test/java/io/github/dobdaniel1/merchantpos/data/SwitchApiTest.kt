package io.github.dobdaniel1.merchantpos.data

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit

class SwitchApiTest {
    private val server = MockWebServer()
    // The app's own client settings, with a shorter wait for the no-reply tests.
    private val quick = HttpSwitchApi.defaultClient.newBuilder().readTimeout(300, TimeUnit.MILLISECONDS).build()

    @BeforeEach
    fun start() = server.start()

    @AfterEach
    fun stop() = server.close()

    private fun api(url: String = server.url("/").toString()) =
        HttpSwitchApi(TerminalConfig(url, "TERM0001", "MERCHANT0000001", "terminal-key"), quick)

    private fun reply(code: Int, body: String = "") = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    // As the switch sends it, with fields the app does not use.
    private val approved = """
        {"id": "7f1c", "created_at": "2026-12-12T09:30:00.123456Z", "business_date": "2026-12-12",
         "type": "purchase", "stan": "000042", "rrn": "634609000042", "terminal_id": "TERM0001",
         "merchant_id": "MERCHANT0000001", "pan_masked": "411111******1111", "amount": 1250, "currency": "566",
         "host_id": "host-a", "response_code": "00", "auth_code": "A1B2C3", "status": "APPROVED",
         "attempts": [{"host": "host-a", "result": "00"}], "reversed_at": null, "batch_id": null,
         "duplicate": false, "response_message": "Approved"}
    """.trimIndent()

    private val purchase = AuthorizationRequest(
        "purchase", "4111111111111111", "2812", 1250, "566", "000042", "TERM0001", "MERCHANT0000001",
    )

    @Test
    @DisplayName("Check that a purchase is sent with the terminal key and the switch's field names")
    fun purchase() = runTest {
        reply(201, approved)
        val result = api().authorize(purchase)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/transactions", request.target)
        assertEquals("Bearer terminal-key", request.headers["Authorization"])
        assertEquals(
            """{"type":"purchase","pan":"4111111111111111","expiry":"2812","amount":1250,"currency":"566",""" +
                """"stan":"000042","terminal_id":"TERM0001","merchant_id":"MERCHANT0000001"}""",
            request.body?.utf8(),
        )
        val txn = assertInstanceOf(Reply.Ok::class.java, result).value as Transaction
        assertEquals("A1B2C3", txn.authCode)
        assertEquals("411111******1111", txn.panMasked)
    }

    @Test
    @DisplayName("Check that the request's text form leaves out the card number and expiry")
    fun noPanInToString() {
        assertFalse("4111111111111111" in purchase.toString())
        assertFalse("2812" in purchase.toString())
        assertFalse("terminal-key" in TerminalConfig("http://x", "T", "M", "terminal-key").toString())
    }

    @Test
    @DisplayName("Check that a key the operator endpoints accept is identified as the operator key")
    fun operatorKey() = runTest {
        reply(200, "[]")
        assertEquals(KeyCheck.OperatorKey, api().checkKey())
        assertEquals("/v1/hosts", server.takeRequest().target)
    }

    @Test
    @DisplayName("Check that a terminal key passes the setup check and brings back its latest transaction")
    fun terminalKey() = runTest {
        reply(403, """{"detail": "Operator key required"}""")
        reply(200, "[$approved]")
        val check = assertInstanceOf(KeyCheck.Terminal::class.java, api().checkKey())
        assertEquals("000042", check.latest?.stan)
        server.takeRequest()
        assertEquals("/v1/transactions?limit=1", server.takeRequest().target)
    }

    @Test
    @DisplayName("Check that an older page of history asks for the transactions before the last one shown")
    fun olderPage() = runTest {
        reply(200, "[$approved]")
        val page = assertInstanceOf(Reply.Ok::class.java, api().transactions(20, before = "7f1c-9a"))
        assertEquals(1, (page.value as List<*>).size)
        assertEquals("/v1/transactions?limit=20&before=7f1c-9a", server.takeRequest().target)
    }

    @Test
    @DisplayName("Check that a key the switch does not know fails the setup check with 401")
    fun unknownKey() = runTest {
        reply(401, """{"detail": "Missing or invalid API key"}""")
        val check = assertInstanceOf(KeyCheck.Failed::class.java, api().checkKey())
        assertEquals(Reply.Refused(401, "Missing or invalid API key"), check.reply)
    }

    @Test
    @DisplayName("Check that a validation error names each field from the switch's detail list")
    fun validationDetail() = runTest {
        reply(422, """{"detail": [{"loc": ["body", "amount"], "msg": "Input should be greater than 0"}]}""")
        assertEquals(Reply.Refused(422, "amount: Input should be greater than 0"), api().authorize(purchase))
    }

    @Test
    @DisplayName("Check that an error body that is not JSON still gives a message with the status")
    fun plainError() = runTest {
        reply(502, "<html>Bad gateway</html>")
        assertEquals(Reply.Refused(502, "The switch answered 502"), api().authorize(purchase))
    }

    @Test
    @DisplayName("Check that a request sent without an answer in time is no reply, not unreachable")
    fun noReply() = runTest {
        server.enqueue(MockResponse.Builder().code(201).body(approved).headersDelay(2, TimeUnit.SECONDS).build())
        assertEquals(Reply.NoReply, api().authorize(purchase))
        assertEquals("/v1/transactions", server.takeRequest().target, "the request did reach the switch")
    }

    @Test
    @DisplayName("Check that a switch that refuses the connection is unreachable, so nothing was sent")
    fun unreachable() = runTest {
        val url = server.url("/").toString()
        server.close()
        assertEquals(Reply.Unreachable, api(url).authorize(purchase))
    }

    @Test
    @DisplayName("Check that a sale on a kept-alive connection the switch has just closed is resent, not reported as no reply")
    fun staleConnection() = runTest {
        reply(200, "[]")
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket(closeSocket = true)).build())
        reply(201, approved)
        val api = api()
        api.transactions()
        assertInstanceOf(Reply.Ok::class.java, api.authorize(purchase))
        assertEquals(3, server.requestCount)
    }

    @Test
    @DisplayName("Check that a success the app cannot read is treated as no reply")
    fun unreadableSuccess() = runTest {
        reply(201, """{"id": "cut off""")
        assertEquals(Reply.NoReply, api().authorize(purchase))
    }

    @Test
    @DisplayName("Check that a void is sent to the void endpoint, not the reversal endpoint")
    fun void() = runTest {
        reply(200, approved.replace("\"APPROVED\"", "\"VOIDED\""))
        val txn = assertInstanceOf(Reply.Ok::class.java, api().void("7f1c")).value as Transaction
        assertEquals("VOIDED", txn.status)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/transactions/7f1c/void", request.target)
    }

    @Test
    @DisplayName("Check that a reversal by original sends terminal, STAN and business date and accepts 202")
    fun reversalByOriginal() = runTest {
        reply(202, """{"status": "RECORDED"}""")
        val result = api().reverseByOriginal(ReversalByOriginal("TERM0001", "000042", "2026-12-12"))
        assertEquals(Reply.Ok(Unit, 202), result)
        val request = server.takeRequest()
        assertEquals("/v1/reversals", request.target)
        assertEquals("""{"terminal_id":"TERM0001","stan":"000042","business_date":"2026-12-12"}""", request.body?.utf8())
    }
}
