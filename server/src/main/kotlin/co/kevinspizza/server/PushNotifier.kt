package co.kevinspizza.server

import com.google.auth.oauth2.GoogleCredentials
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.AndroidConfig
import com.google.firebase.messaging.MulticastMessage
import java.nio.file.Files
import java.nio.file.Path

class PushNotifier(private val database: Database) {
    private val ready: Boolean = initializeFirebase()

    fun newOrder(order: Order) = send(
        title = "Nuevo pedido ${order.publicCode}",
        body = "${order.customerName}: ${order.lines.joinToString { "${it.quantity}× ${it.name}" }}",
        order = order,
        eventType = "NEW_ORDER",
    )

    fun priceToConfirm(order: Order) = send(
        title = "Precio por confirmar ${order.publicCode}",
        body = order.customerMessages.firstOrNull() ?: order.lines.joinToString { it.name },
        order = order,
        eventType = "PRICE_TO_CONFIRM",
    )

    fun customerReply(order: Order, reply: String) = send(
        title = "Respuesta del cliente ${order.publicCode}",
        body = "${order.customerName}: $reply",
        order = order,
        eventType = "CUSTOMER_MESSAGE",
    )

    fun additionalItems(order: Order, lines: List<OrderLine>) = send(
        title = "Productos adicionados ${order.publicCode}",
        body = lines.joinToString { "${it.quantity} x ${it.name}" },
        order = order,
        eventType = "ORDER_UPDATED",
    )

    private fun send(title: String, body: String, order: Order, eventType: String) {
        if (!ready) {
            println("Notificaciones push pendientes de configurar: $title")
            return
        }
        database.pushTokens().chunked(500).forEach { tokens ->
            if (tokens.isEmpty()) return@forEach
            val message = MulticastMessage.builder()
                .setAndroidConfig(AndroidConfig.builder().setPriority(AndroidConfig.Priority.HIGH).build())
                .putData("title", title)
                .putData("body", body)
                .putData("orderId", order.id.toString())
                .putData("publicCode", order.publicCode)
                .putData("eventType", eventType)
                .addAllTokens(tokens)
                .build()
            runCatching { FirebaseMessaging.getInstance().sendEachForMulticast(message) }
                .onSuccess { response ->
                    response.responses.forEachIndexed { index, result ->
                        if (!result.isSuccessful) database.deletePushToken(tokens[index])
                    }
                }
                .onFailure { System.err.println("No se pudo enviar la notificación push: ${it.message}") }
        }
    }

    private fun initializeFirebase(): Boolean = runCatching {
        val credentialsPath = System.getenv("GOOGLE_APPLICATION_CREDENTIALS")?.takeIf { it.isNotBlank() }
            ?: return false
        if (!Files.isRegularFile(Path.of(credentialsPath))) return false
        if (FirebaseApp.getApps().isEmpty()) {
            val builder = FirebaseOptions.builder().setCredentials(GoogleCredentials.getApplicationDefault())
            System.getenv("FIREBASE_PROJECT_ID")?.takeIf { it.isNotBlank() }?.let(builder::setProjectId)
            FirebaseApp.initializeApp(builder.build())
        }
        println("Firebase Cloud Messaging configurado para el servidor.")
        true
    }.getOrElse {
        System.err.println("Firebase no está configurado: ${it.message}")
        false
    }
}
