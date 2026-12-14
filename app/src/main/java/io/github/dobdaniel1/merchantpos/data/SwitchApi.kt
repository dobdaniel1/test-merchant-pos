package io.github.dobdaniel1.merchantpos.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

interface SwitchApi {
    suspend fun checkKey(): KeyCheck
    suspend fun authorize(request: AuthorizationRequest): Reply<Transaction>
    suspend fun void(transactionId: String): Reply<Transaction>
    suspend fun reverseByOriginal(reversal: ReversalByOriginal): Reply<Unit>
    /** Newest first. [before] is the id of the last transaction already shown. */
    suspend fun transactions(limit: Int = 20, before: String? = null): Reply<List<Transaction>>
}

class HttpSwitchApi(
    private val config: TerminalConfig,
    private val http: OkHttpClient = defaultClient,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : SwitchApi {

    override suspend fun checkKey(): KeyCheck {
        // A merchant device must never hold the operator key, which can act for every terminal.
        val hosts = send("/v1/hosts") { }
        if (hosts is Reply.Ok) return KeyCheck.OperatorKey
        if (hosts !is Reply.Refused || hosts.status == 401) return KeyCheck.Failed(hosts)
        return when (val latest = transactions(limit = 1)) {
            is Reply.Ok -> KeyCheck.Terminal(latest.value.firstOrNull())
            else -> KeyCheck.Failed(latest)
        }
    }

    override suspend fun authorize(request: AuthorizationRequest) =
        send("/v1/transactions", json.encodeToString(request)) { json.decodeFromString<Transaction>(it) }

    override suspend fun void(transactionId: String) =
        send("/v1/transactions/$transactionId/void", "") { json.decodeFromString<Transaction>(it) }

    override suspend fun reverseByOriginal(reversal: ReversalByOriginal) =
        send("/v1/reversals", json.encodeToString(reversal)) { }

    override suspend fun transactions(limit: Int, before: String?): Reply<List<Transaction>> {
        val after = before?.let { "&before=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
        return send("/v1/transactions?limit=$limit$after") { json.decodeFromString<List<Transaction>>(it) }
    }

    /** GET without a body, POST with one. */
    private suspend fun <T> send(path: String, body: String? = null, parse: (String) -> T): Reply<T> = withContext(io) {
        val url = runCatching { (config.url.trimEnd('/') + path).toHttpUrl() }.getOrNull()
            ?: return@withContext Reply.Unreachable
        val request = Request.Builder()
            .url(url)
            .apply { if (body != null) post(body.toRequestBody(JSON)) }
            .header("Authorization", "Bearer ${config.key}")
            .build()
        val sent = SentFlag()
        try {
            http.newBuilder().eventListener(sent).build().newCall(request).execute().use { response ->
                val text = response.body.string()
                if (response.isSuccessful) Reply.Ok(parse(text), response.code)
                else Reply.Refused(response.code, detail(text, response.code))
            }
        } catch (_: IOException) {
            if (sent.value) Reply.NoReply else Reply.Unreachable
        } catch (_: SerializationException) {
            // A success that cannot be read is as good as no reply: the outcome is unknown.
            Reply.NoReply
        }
    }

    private class SentFlag : EventListener() {
        @Volatile var value = false

        override fun requestHeadersStart(call: Call) {
            value = true
        }
    }

    companion object {
        private val JSON = "application/json".toMediaType()
        private val json = Json { ignoreUnknownKeys = true }

        val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            // The switch gives up on a host after 4 seconds, so 10 seconds of silence means the reply was lost.
            .readTimeout(10, TimeUnit.SECONDS)
            // Uvicorn closes idle connections after 5 seconds; ours are dropped after 4. OkHttp's retry on a
            // connection the switch has just closed stays on: a resent sale is safe, because the switch
            // answers a repeated terminal and STAN with the original result. Read timeouts are not retried.
            .connectionPool(ConnectionPool(5, 4, TimeUnit.SECONDS))
            .build()

        /** FastAPI sends {"detail": "..."} or, for validation errors, a list of {loc, msg}. */
        fun detail(body: String, status: Int): String = runCatching {
            when (val detail = json.parseToJsonElement(body).jsonObject["detail"]) {
                is JsonPrimitive -> detail.content
                is JsonArray -> detail.joinToString("; ") { item ->
                    val obj = item.jsonObject
                    val field = obj["loc"]?.jsonArray?.lastOrNull()?.jsonPrimitive?.content
                    val msg = obj["msg"]?.jsonPrimitive?.content ?: "invalid"
                    if (field != null) "$field: $msg" else msg
                }
                is JsonObject, null -> null
            }
        }.getOrNull() ?: "The switch answered $status"
    }
}
