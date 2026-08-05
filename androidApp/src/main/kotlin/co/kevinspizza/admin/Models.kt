package co.kevinspizza.admin

import kotlinx.serialization.Serializable

@Serializable data class OrderLine(val productCode: String, val name: String, val quantity: Int, val unitPriceCents: Long)

@Serializable
data class RemoteOrder(
    val id: Long,
    val publicCode: String,
    val customerPhone: String,
    val customerName: String,
    val recipientName: String? = null,
    val contactPhone: String? = null,
    val customerMessages: List<String> = emptyList(),
    val lines: List<OrderLine>,
    val fulfillment: String,
    val neighborhood: String? = null,
    val address: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val deliveryFeeCents: Long,
    val subtotalCents: Long,
    val totalCents: Long,
    val paymentMethod: String,
    val paymentStatus: String,
    val cashNeedsChange: Boolean? = null,
    val cashPaymentAmountCents: Long? = null,
    val receiptPath: String? = null,
    val status: String,
    val createdAt: String,
    val updatedAt: String,
)

@Serializable data class OrdersResponse(val orders: List<RemoteOrder>)
@Serializable data class PaymentDecision(val approved: Boolean)
@Serializable data class StatusChange(val status: String)
@Serializable data class BusinessStatus(val open: Boolean, val hours: String)
@Serializable data class BusinessStatusChange(val open: Boolean)
@Serializable data class QuoteRequest(val amountCents: Long)
@Serializable data class PushTokenRequest(val token: String)
@Serializable data class CustomerMessageRequest(val message: String)
@Serializable data class ChatMessage(val id: Long, val orderId: Long, val direction: String, val body: String, val createdAt: String)
@Serializable data class ChatResponse(val messages: List<ChatMessage>)
@Serializable data class CatalogItem(val code: String, val name: String, val priceCents: Long, val aliases: List<String> = emptyList())
@Serializable data class CatalogResponse(val items: List<CatalogItem>)
@Serializable data class AddProductRequest(val productCode: String, val quantity: Int)
@Serializable data class AddItemsRequest(val items: List<AddProductRequest>)
