package co.kevinspizza.server

import io.ktor.http.HttpStatusCode
import io.ktor.http.ContentType
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.receive
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondText
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.text.NumberFormat
import java.util.Timer
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.scheduleAtFixedRate

private val webhookJson = Json { ignoreUnknownKeys = true }

fun main() {
    val config = AppConfig.load()
    val database = Database(config)
    val whatsapp = WhatsAppClient(config)
    val push = PushNotifier(database)
    val bot = OrderBot(config, database, whatsapp, push)
    Timer("monthly-cleanup", true).scheduleAtFixedRate(60_000, 86_400_000) { database.deleteOldCompleted(30) }
    embeddedServer(Netty, host = config.host, port = config.port) { module(config, database, whatsapp, bot) }.start(wait = true)
}

fun Application.module(config: AppConfig, database: Database, whatsapp: WhatsAppClient, bot: OrderBot) {
    install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; encodeDefaults = true }) }
    install(StatusPages) {
        exception<Throwable> { call, cause ->
            cause.printStackTrace()
            call.respond(HttpStatusCode.InternalServerError, ApiMessage(cause.message ?: "Error interno"))
        }
    }
    routing {
        get("/health") { call.respond(HealthResponse()) }
        get("/privacy") {
            call.respondText(
                contentType = ContentType.Text.Html,
                text = """
                    <!doctype html>
                    <html lang="es">
                    <head>
                      <meta charset="utf-8">
                      <meta name="viewport" content="width=device-width, initial-scale=1">
                      <title>Política de privacidad - KevinPizza</title>
                      <style>
                        body { font-family: system-ui, sans-serif; line-height: 1.6; max-width: 760px; margin: 0 auto; padding: 32px 20px; color: #242424; }
                        h1, h2 { line-height: 1.25; } h1 { color: #b42318; }
                      </style>
                    </head>
                    <body>
                      <h1>Política de privacidad de KevinPizza</h1>
                      <p>Última actualización: 4 de agosto de 2026.</p>
                      <p>KevinPizza utiliza WhatsApp para recibir cotizaciones y pedidos solicitados voluntariamente por sus clientes.</p>
                      <h2>Datos que tratamos</h2>
                      <p>Podemos tratar nombre, número de teléfono, productos solicitados, modalidad de entrega, barrio, dirección, ubicación compartida y comprobante de pago enviado por el cliente.</p>
                      <h2>Finalidad</h2>
                      <p>Usamos estos datos exclusivamente para cotizar, preparar, entregar y confirmar pedidos, verificar pagos y atender solicitudes relacionadas con la compra.</p>
                      <h2>Conservación y eliminación</h2>
                      <p>Los pedidos completados y sus archivos asociados se eliminan automáticamente después de 30 días. El cliente puede solicitar antes la consulta o eliminación de sus datos escribiendo al mismo número de WhatsApp de KevinPizza.</p>
                      <h2>Proveedores</h2>
                      <p>WhatsApp y Meta procesan los mensajes conforme a sus propias condiciones y políticas. KevinPizza no vende ni utiliza los datos de sus clientes para publicidad de terceros.</p>
                      <h2>Contacto</h2>
                      <p>Para ejercer derechos de acceso, corrección o eliminación, comuníquese mediante el número oficial de WhatsApp de KevinPizza.</p>
                    </body>
                    </html>
                """.trimIndent(),
            )
        }
        get("/webhooks/whatsapp") {
            val mode = call.request.queryParameters["hub.mode"]
            val token = call.request.queryParameters["hub.verify_token"]
            val challenge = call.request.queryParameters["hub.challenge"]
            if (mode == "subscribe" && token == config.whatsappVerifyToken && challenge != null) call.respondText(challenge)
            else call.respond(HttpStatusCode.Forbidden, ApiMessage("Verificación inválida"))
        }
        post("/webhooks/whatsapp") {
            val rawBody = call.receiveText()
            val signature = call.request.headers["X-Hub-Signature-256"]
            if (config.whatsappAppSecret != null && !validWhatsAppSignature(rawBody, signature, config.whatsappAppSecret)) {
                return@post call.respond(HttpStatusCode.Unauthorized, ApiMessage("Firma de webhook inválida"))
            }
            bot.receive(webhookJson.decodeFromString<WhatsAppWebhook>(rawBody))
            call.respond(ApiMessage("EVENT_RECEIVED"))
        }
        route("/api") {
            get("/business-status") {
                if (!call.requireAdmin(config)) return@get
                call.respond(BusinessStatus(database.businessOpen(), config.businessHours.displayText))
            }
            post("/push-tokens") {
                if (!call.requireAdmin(config)) return@post
                val token = call.receive<PushTokenRequest>().token.trim()
                if (token.length < 20) return@post call.respond(HttpStatusCode.BadRequest, ApiMessage("Token push inválido"))
                database.savePushToken(token)
                call.respond(ApiMessage("Token push registrado"))
            }
            post("/business-status") {
                if (!call.requireAdmin(config)) return@post
                val requested = call.receive<BusinessStatusChange>()
                database.setBusinessOpen(requested.open)
                call.respond(BusinessStatus(database.businessOpen(), config.businessHours.displayText))
            }
            get("/orders") {
                if (!call.requireAdmin(config)) return@get
                call.respond(OrdersResponse(database.orders()))
            }
            get("/catalog") {
                if (!call.requireAdmin(config)) return@get
                call.respond(CatalogResponse(config.catalog))
            }
            get("/orders/{id}") {
                if (!call.requireAdmin(config)) return@get
                val order = call.parameters["id"]?.toLongOrNull()?.let(database::order)
                if (order == null) call.respond(HttpStatusCode.NotFound, ApiMessage("Pedido no encontrado")) else call.respond(order)
            }
            post("/orders/{id}/message") {
                if (!call.requireAdmin(config)) return@post
                val id = call.parameters["id"]?.toLongOrNull()
                val order = id?.let(database::order)
                    ?: return@post call.respond(HttpStatusCode.NotFound, ApiMessage("Pedido no encontrado"))
                val message = call.receive<CustomerMessageRequest>().message.trim()
                if (message.length !in 2..1000) {
                    return@post call.respond(HttpStatusCode.BadRequest, ApiMessage("El mensaje debe tener entre 2 y 1000 caracteres"))
                }
                if (!bot.askCustomer(order, message)) {
                    return@post call.respond(
                        HttpStatusCode.Conflict,
                        ApiMessage("El cliente tiene otro paso del pedido pendiente; espera su respuesta antes de enviar otra pregunta"),
                    )
                }
                call.respond(ApiMessage("Mensaje enviado al cliente"))
            }
            post("/orders/{id}/items") {
                if (!call.requireAdmin(config)) return@post
                val id = call.parameters["id"]?.toLongOrNull()
                    ?: return@post call.respond(HttpStatusCode.BadRequest, ApiMessage("Pedido invalido"))
                val current = database.order(id)
                    ?: return@post call.respond(HttpStatusCode.NotFound, ApiMessage("Pedido no encontrado"))
                if (current.status in setOf("OUT_FOR_DELIVERY", "DELIVERED", "CANCELLED")) {
                    return@post call.respond(HttpStatusCode.Conflict, ApiMessage("El pedido ya no permite adicionar productos"))
                }
                val requested = call.receive<AddItemsRequest>()
                val lines = requested.items.mapNotNull { item ->
                    val product = config.catalog.firstOrNull { it.code == item.productCode }
                    product?.takeIf { item.quantity in 1..20 }?.let {
                        OrderLine(it.code, it.name, item.quantity, it.priceCents)
                    }
                }
                if (lines.isEmpty() || lines.size != requested.items.size) {
                    return@post call.respond(HttpStatusCode.BadRequest, ApiMessage("Seleccion de productos invalida"))
                }
                val updated = database.addOrderLines(id, lines)
                    ?: return@post call.respond(HttpStatusCode.Conflict, ApiMessage("El pedido ya no permite adicionar productos"))
                runCatching { bot.notifySellerAddedItems(updated, lines) }
                    .onFailure { System.err.println("No se pudo avisar la adicion de productos: ${it.message}") }
                call.respond(updated)
            }
            get("/orders/{id}/chat") {
                if (!call.requireAdmin(config)) return@get
                val id = call.parameters["id"]?.toLongOrNull()
                if (id == null || database.order(id) == null) {
                    return@get call.respond(HttpStatusCode.NotFound, ApiMessage("Pedido no encontrado"))
                }
                call.respond(ChatResponse(database.chatMessages(id)))
            }
            post("/orders/{id}/chat/close") {
                if (!call.requireAdmin(config)) return@post
                val id = call.parameters["id"]?.toLongOrNull()
                val order = id?.let(database::order)
                    ?: return@post call.respond(HttpStatusCode.NotFound, ApiMessage("Pedido no encontrado"))
                bot.closeCustomerChat(order)
                call.respond(ApiMessage("Chat finalizado"))
            }
            delete("/orders/{id}") {
                if (!call.requireAdmin(config)) return@delete
                val id = call.parameters["id"]?.toLongOrNull()
                val order = id?.let(database::order)
                if (id == null || !database.deleteNewOrder(id)) {
                    return@delete call.respond(HttpStatusCode.BadRequest, ApiMessage("Solo se pueden eliminar pedidos en estado Nuevo"))
                }
                order?.let(bot::closeOrderConversation)
                call.respond(ApiMessage("Pedido eliminado"))
            }
            post("/orders/{id}/payment") {
                if (!call.requireAdmin(config)) return@post
                val id = call.parameters["id"]?.toLongOrNull()
                val order = id?.let { database.setPayment(it, call.receive<PaymentDecision>().approved) }
                if (order == null) call.respond(HttpStatusCode.NotFound, ApiMessage("Pedido no encontrado")) else call.respond(order)
            }
            post("/orders/{id}/quote") {
                if (!call.requireAdmin(config)) return@post
                val id = call.parameters["id"]?.toLongOrNull()
                val requested = call.receive<QuoteRequest>()
                if (requested.amountCents <= 0) return@post call.respond(HttpStatusCode.BadRequest, ApiMessage("El precio debe ser mayor que cero"))
                val order = id?.let { database.setQuote(it, requested.amountCents) }
                if (order == null) return@post call.respond(HttpStatusCode.BadRequest, ApiMessage("El pedido no tiene un precio pendiente"))
                bot.startQuotedPayment(order)
                call.respond(order)
            }
            post("/orders/{id}/status") {
                if (!call.requireAdmin(config)) return@post
                val id = call.parameters["id"]?.toLongOrNull()
                val requested = call.receive<StatusChange>().status.uppercase()
                val allowed = setOf("NEW", "CONFIRMED", "PREPARING", "READY_FOR_PICKUP", "OUT_FOR_DELIVERY", "DELIVERED", "CANCELLED")
                if (requested !in allowed) return@post call.respond(HttpStatusCode.BadRequest, ApiMessage("Estado inválido"))
                val order = id?.let { database.setStatus(it, requested) }
                if (order == null) return@post call.respond(HttpStatusCode.NotFound, ApiMessage("Pedido no encontrado"))
                if (requested in setOf("DELIVERED", "CANCELLED")) bot.closeOrderConversation(order)
                when (requested) {
                    "PREPARING" -> runCatching {
                        whatsapp.sendText(
                            order.customerPhone,
                            "🍕 ¡${order.customerName}, tu pedido #${order.publicCode} se está preparando! " +
                                "Te avisaremos cuando esté listo.",
                        )
                    }.onFailure { System.err.println("No se pudo avisar que el pedido está en preparación: ${it.message}") }
                    "READY_FOR_PICKUP" -> whatsapp.sendTemplateWithTextFallback(
                        order.customerPhone,
                        config.readyTemplate,
                        order.publicCode,
                        "✅ ¡${order.customerName}, tu pedido #${order.publicCode} está listo! Puedes pasar a recogerlo 🍕",
                    )
                    "OUT_FOR_DELIVERY" -> whatsapp.sendTemplateWithTextFallback(
                        order.customerPhone,
                        config.deliveryTemplate,
                        order.publicCode,
                        "🛵 ¡${order.customerName}, tu pedido #${order.publicCode} va en camino!",
                    )
                    "DELIVERED" -> whatsapp.sendTemplateWithTextFallback(
                        order.customerPhone,
                        config.deliveredTemplate,
                        order.publicCode,
                        "✅ ${order.customerName}, tu pedido #${order.publicCode} fue entregado.\n\n" +
                            "¡Gracias por comprar en ${config.botSettings.businessName}! Esperamos que lo disfrutes 🍕✨",
                    )
                }
                call.respond(order)
            }
            get("/receipts/{file}") {
                if (!call.requireAdmin(config)) return@get
                val fileName = call.parameters["file"]?.takeIf { !it.contains("..") && !it.contains('/') && !it.contains('\\') }
                val file = fileName?.let { config.dataDirectory.resolve("receipts").resolve(it).normalize().toFile() }
                if (file == null || !file.isFile) call.respond(HttpStatusCode.NotFound, ApiMessage("Captura no encontrada"))
                else call.respondFile(file)
            }
            delete("/cleanup") {
                if (!call.requireAdmin(config)) return@delete
                call.respond(ApiMessage("${database.deleteOldCompleted(30)} pedidos eliminados"))
            }
        }
    }
}

private fun formatMoney(cents: Long): String =
    NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-CO")).format(cents / 100.0)

internal fun validWhatsAppSignature(payload: String, received: String?, secret: String): Boolean {
    if (received == null || !received.startsWith("sha256=")) return false
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
    val expected = "sha256=" + mac.doFinal(payload.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    return MessageDigest.isEqual(expected.toByteArray(Charsets.US_ASCII), received.toByteArray(Charsets.US_ASCII))
}

private suspend fun ApplicationCall.requireAdmin(config: AppConfig): Boolean {
    if (request.headers["X-Admin-Key"] == config.adminApiKey) return true
    respond(HttpStatusCode.Unauthorized, ApiMessage("Clave administrativa inválida"))
    return false
}
