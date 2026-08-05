package co.kevinspizza.admin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class ApiClient(private val baseUrl: String, private val apiKey: String) {
    private val http = OkHttpClient()
    private val json = Json { ignoreUnknownKeys = true }
    private val mediaType = "application/json".toMediaType()

    suspend fun orders(): List<RemoteOrder> = withContext(Dispatchers.IO) {
        val response = execute(Request.Builder().url(url("api/orders")).get())
        json.decodeFromString<OrdersResponse>(response).orders
    }

    suspend fun catalog(): List<CatalogItem> = withContext(Dispatchers.IO) {
        json.decodeFromString<CatalogResponse>(
            execute(Request.Builder().url(url("api/catalog")).get()),
        ).items
    }

    suspend fun payment(id: Long, approved: Boolean): RemoteOrder = post("api/orders/$id/payment", json.encodeToString(PaymentDecision(approved)))
    suspend fun status(id: Long, status: String): RemoteOrder = post("api/orders/$id/status", json.encodeToString(StatusChange(status)))
    suspend fun quote(id: Long, amountCents: Long): RemoteOrder =
        post("api/orders/$id/quote", json.encodeToString(QuoteRequest(amountCents)))
    suspend fun deleteOrder(id: Long) = withContext(Dispatchers.IO) {
        execute(Request.Builder().url(url("api/orders/$id")).delete())
    }
    suspend fun sendCustomerMessage(id: Long, message: String) = withContext(Dispatchers.IO) {
        execute(
            Request.Builder().url(url("api/orders/$id/message"))
                .post(json.encodeToString(CustomerMessageRequest(message)).toRequestBody(mediaType)),
        )
    }
    suspend fun addItems(id: Long, items: List<AddProductRequest>): RemoteOrder =
        post("api/orders/$id/items", json.encodeToString(AddItemsRequest(items)))
    suspend fun chat(id: Long): List<ChatMessage> = withContext(Dispatchers.IO) {
        json.decodeFromString<ChatResponse>(
            execute(Request.Builder().url(url("api/orders/$id/chat")).get()),
        ).messages
    }
    suspend fun closeChat(id: Long) = withContext(Dispatchers.IO) {
        execute(
            Request.Builder().url(url("api/orders/$id/chat/close"))
                .post("{}".toRequestBody(mediaType)),
        )
    }
    suspend fun businessStatus(): BusinessStatus = withContext(Dispatchers.IO) {
        json.decodeFromString(execute(Request.Builder().url(url("api/business-status")).get()))
    }
    suspend fun setBusinessOpen(open: Boolean): BusinessStatus =
        post("api/business-status", json.encodeToString(BusinessStatusChange(open)))
    suspend fun registerPushToken(token: String) = withContext(Dispatchers.IO) {
        execute(
            Request.Builder().url(url("api/push-tokens"))
                .post(json.encodeToString(PushTokenRequest(token)).toRequestBody(mediaType)),
        )
    }

    suspend fun receipt(fileName: String): ByteArray = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url("api/receipts/$fileName")).header("X-Admin-Key", apiKey).get().build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("No se pudo cargar la captura (${response.code})")
            response.body.bytes()
        }
    }

    private suspend inline fun <reified T> post(path: String, body: String): T = withContext(Dispatchers.IO) {
        json.decodeFromString(execute(Request.Builder().url(url(path)).post(body.toRequestBody(mediaType))))
    }

    private fun execute(builder: Request.Builder): String {
        val request = builder.header("X-Admin-Key", apiKey).build()
        return http.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) error("Servidor respondió ${response.code}: $body")
            body
        }
    }

    private fun url(path: String) = baseUrl.trimEnd('/') + "/" + path.trimStart('/')
}
