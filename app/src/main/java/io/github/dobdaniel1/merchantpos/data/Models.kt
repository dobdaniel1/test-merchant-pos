package io.github.dobdaniel1.merchantpos.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AuthorizationRequest(
    val type: String,
    val pan: String,
    val expiry: String,
    val amount: Long,
    val currency: String,
    val stan: String,
    @SerialName("terminal_id") val terminalId: String,
    @SerialName("merchant_id") val merchantId: String,
) {
    override fun toString() = "AuthorizationRequest($type, stan=$stan, amount=$amount)"
}

@Serializable
data class ReversalByOriginal(
    @SerialName("terminal_id") val terminalId: String,
    val stan: String,
    @SerialName("business_date") val businessDate: String,
)

@Serializable
data class Transaction(
    val id: String,
    @SerialName("created_at") val createdAt: String,
    @SerialName("business_date") val businessDate: String,
    val type: String,
    val stan: String,
    val rrn: String,
    @SerialName("terminal_id") val terminalId: String,
    @SerialName("pan_masked") val panMasked: String,
    val amount: Long,
    val currency: String,
    @SerialName("response_code") val responseCode: String,
    @SerialName("response_message") val responseMessage: String,
    @SerialName("auth_code") val authCode: String? = null,
    val status: String,
    @SerialName("batch_id") val batchId: String? = null,
    val duplicate: Boolean = false,
) {
    val settled get() = batchId != null

    /** The merchant can cancel an approved sale or refund until its batch is settled. */
    val voidable get() = status == "APPROVED" && !settled
}

data class TerminalConfig(
    val url: String,
    val terminalId: String,
    val merchantId: String,
    val key: String,
) {
    override fun toString() = "TerminalConfig($url, $terminalId, $merchantId)"
}

data class PendingReversal(val terminalId: String, val stan: String, val businessDate: String)

sealed interface Reply<out T> {
    data class Ok<T>(val value: T, val status: Int) : Reply<T>

    /** The switch answered with an error status. */
    data class Refused(val status: Int, val detail: String) : Reply<Nothing>

    /** The request never left the device, so nothing can have been charged. */
    data object Unreachable : Reply<Nothing>

    /** The request was sent but no answer came back in time: the outcome is unknown. */
    data object NoReply : Reply<Nothing>
}

sealed interface KeyCheck {
    data class Terminal(val latest: Transaction?) : KeyCheck
    data object OperatorKey : KeyCheck
    data class Failed(val reply: Reply<*>) : KeyCheck
}
