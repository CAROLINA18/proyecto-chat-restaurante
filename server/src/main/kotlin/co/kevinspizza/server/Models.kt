package co.kevinspizza.server

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName

@Serializable data class CatalogItem(
    val code: String,
    val name: String,
    val priceCents: Long,
    val aliases: List<String> = emptyList(),
)
@Serializable data class DeliveryZone(val neighborhood: String, val feeCents: Long)
@Serializable
data class BotSettings(
    val businessName: String = "KEVIN'S PIZZA",
    val welcomeMessage: String = "Soy tu asistente virtual de pedidos y estoy aquí para ayudarte 😊",
    val businessInfo: String = "Atendemos pedidos para recoger y a domicilio.",
    val menuFile: String = "menu-kevins-pizza.pdf",
    val menuCaption: String = "🍕 Menú de Kevin's Pizza",
    val pickupAddress: String = "KR 42 B # 40-66",
    val nequiNumber: String = "",
    val nequiHolder: String = "",
)
@Serializable data class OpeningPeriod(val open: String, val close: String)
@Serializable
data class BusinessHoursConfig(
    val timezone: String = "America/Bogota",
    val schedule: Map<String, List<OpeningPeriod>> = emptyMap(),
    val holidaySchedule: List<OpeningPeriod> = emptyList(),
    val displayText: String = "Sábados, domingos y festivos: 6:00 p. m. a 11:00 p. m.\nDe lunes a viernes no abrimos.",
    val closedMessage: String = "En este momento estamos cerrados, pero estaremos felices de atenderte cuando volvamos a abrir.",
)
@Serializable data class OrderLine(val productCode: String, val name: String, val quantity: Int, val unitPriceCents: Long)

@Serializable
data class Order(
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

@Serializable data class OrdersResponse(val orders: List<Order>)
@Serializable data class HealthResponse(val status: String = "ok")
@Serializable data class ApiMessage(val message: String)
@Serializable data class PaymentDecision(val approved: Boolean)
@Serializable data class StatusChange(val status: String)
@Serializable data class BusinessStatus(val open: Boolean, val hours: String)
@Serializable data class BusinessStatusChange(val open: Boolean)
@Serializable data class QuoteRequest(val amountCents: Long)
@Serializable data class PushTokenRequest(val token: String)
@Serializable data class CustomerMessageRequest(val message: String)
@Serializable data class ChatMessage(val id: Long, val orderId: Long, val direction: String, val body: String, val createdAt: String)
@Serializable data class ChatResponse(val messages: List<ChatMessage>)
@Serializable data class CatalogResponse(val items: List<CatalogItem>)
@Serializable data class AddProductRequest(val productCode: String, val quantity: Int)
@Serializable data class AddItemsRequest(val items: List<AddProductRequest>)

@Serializable
data class DraftOrder(
    val existingOrderId: Long? = null,
    val customerName: String = "Cliente WhatsApp",
    val recipientName: String? = null,
    val contactPhone: String? = null,
    val customerMessages: List<String> = emptyList(),
    val lines: List<OrderLine> = emptyList(),
    val fulfillment: String? = null,
    val neighborhood: String? = null,
    val address: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val deliveryFeeCents: Long = 0,
    val paymentMethod: String? = null,
    val cashNeedsChange: Boolean? = null,
    val cashPaymentAmountCents: Long? = null,
    val clarificationFlavor: String? = null,
    val clarificationFlavors: List<String> = emptyList(),
    val clarificationSize: String? = null,
    val pendingActiveMessage: String? = null,
)

data class Conversation(val phone: String, val step: String, val draft: DraftOrder)

@Serializable
data class WhatsAppWebhook(
    val entry: List<WebhookEntry> = emptyList(),
)

@Serializable data class WebhookEntry(val changes: List<WebhookChange> = emptyList())
@Serializable data class WebhookChange(val value: WebhookValue = WebhookValue())
@Serializable data class WebhookValue(val contacts: List<WebhookContact> = emptyList(), val messages: List<WebhookMessage> = emptyList())
@Serializable data class WebhookContact(val wa_id: String = "", val profile: WebhookProfile = WebhookProfile())
@Serializable data class WebhookProfile(val name: String = "Cliente WhatsApp")

@Serializable
data class WebhookMessage(
    val from: String? = null,
    @SerialName("from_user_id") val fromUserId: String? = null,
    val id: String,
    val type: String,
    val text: TextPayload? = null,
    val image: MediaPayload? = null,
    val location: LocationPayload? = null,
    val interactive: InteractivePayload? = null,
)

@Serializable data class TextPayload(val body: String)
@Serializable data class MediaPayload(val id: String)
@Serializable data class LocationPayload(val latitude: Double, val longitude: Double, val name: String? = null, val address: String? = null)
@Serializable data class InteractivePayload(val button_reply: ReplyPayload? = null, val list_reply: ReplyPayload? = null)
@Serializable data class ReplyPayload(val id: String, val title: String)
