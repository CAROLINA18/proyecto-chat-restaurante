package co.kevinspizza.server

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

class WhatsAppClient(private val config: AppConfig) {
    private val http = HttpClient.newBuilder().build()
    private val json = Json { ignoreUnknownKeys = true }

    val enabled: Boolean get() = config.whatsappToken != null && config.whatsappPhoneNumberId != null

    fun sendText(to: String, body: String) {
        auditOutbound(to, "text")
        send(buildJsonObject {
            val (recipientField, recipientValue) = whatsAppRecipient(to)
            put("messaging_product", "whatsapp"); put("recipient_type", "individual")
            put(recipientField, recipientValue); put("type", "text")
            put("text", buildJsonObject { put("body", body) })
        }.toString())
    }

    fun sendMedia(to: String, source: Path, caption: String) {
        require(Files.isRegularFile(source)) { "No existe el archivo del menú: $source" }
        val extension = source.fileName.toString().substringAfterLast('.', "").lowercase()
        val mimeType = when (extension) {
            "pdf" -> "application/pdf"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            else -> error("El menú debe ser PDF, PNG, JPG o JPEG")
        }
        val mediaId = uploadMedia(source, mimeType)
        val messageType = if (mimeType == "application/pdf") "document" else "image"
        auditOutbound(to, messageType)
        send(buildJsonObject {
            val (recipientField, recipientValue) = whatsAppRecipient(to)
            put("messaging_product", "whatsapp"); put("recipient_type", "individual")
            put(recipientField, recipientValue); put("type", messageType)
            put(messageType, buildJsonObject {
                put("id", mediaId)
                put("caption", caption)
                if (messageType == "document") put("filename", source.fileName.toString())
            })
        }.toString())
    }

    fun sendTemplate(to: String, templateName: String, publicCode: String) {
        auditOutbound(to, "template:$templateName")
        send(buildJsonObject {
            val (recipientField, recipientValue) = whatsAppRecipient(to)
            put("messaging_product", "whatsapp"); put("recipient_type", "individual")
            put(recipientField, recipientValue); put("type", "template")
            put("template", buildJsonObject {
                put("name", templateName)
                put("language", buildJsonObject { put("code", "es_CO") })
                put("components", buildJsonArray {
                    add(buildJsonObject {
                        put("type", "body")
                        put("parameters", buildJsonArray { add(buildJsonObject { put("type", "text"); put("text", publicCode) }) })
                    })
                })
            })
        }.toString())
    }

    fun sendTemplateWithTextFallback(to: String, templateName: String, publicCode: String, fallbackText: String) {
        try {
            sendTemplate(to, templateName, publicCode)
        } catch (templateError: Exception) {
            System.err.println("No se pudo enviar la plantilla $templateName; se usara texto de respaldo: ${templateError.message}")
            sendText(to, fallbackText)
        }
    }

    fun downloadMedia(mediaId: String, destination: Path): Boolean {
        if (!enabled) return false
        val metadata = request("https://graph.facebook.com/${config.whatsappApiVersion}/$mediaId")
        val url = json.parseToJsonElement(metadata).jsonObject["url"]?.jsonPrimitive?.content ?: return false
        val response = http.send(
            HttpRequest.newBuilder(URI.create(url)).header("Authorization", "Bearer ${config.whatsappToken}").GET().build(),
            HttpResponse.BodyHandlers.ofByteArray(),
        )
        if (response.statusCode() !in 200..299) return false
        Files.createDirectories(destination.parent)
        Files.write(destination, response.body())
        return true
    }

    private fun send(payload: String) {
        if (!enabled) {
            println("WhatsApp deshabilitado. Mensaje simulado: $payload")
            return
        }
        val url = "https://graph.facebook.com/${config.whatsappApiVersion}/${config.whatsappPhoneNumberId}/messages"
        val response = http.send(
            HttpRequest.newBuilder(URI.create(url))
                .header("Authorization", "Bearer ${config.whatsappToken}")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload)).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        check(response.statusCode() in 200..299) { "WhatsApp respondió ${response.statusCode()}: ${response.body()}" }
    }

    private fun uploadMedia(source: Path, mimeType: String): String {
        check(enabled) { "WhatsApp está deshabilitado" }
        val boundary = "KevinPizza-${UUID.randomUUID()}"
        fun textPart(name: String, value: String) = (
            "--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n"
        ).toByteArray(Charsets.UTF_8)
        val fileHeader = (
            "--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"${source.fileName}\"\r\n" +
                "Content-Type: $mimeType\r\n\r\n"
        ).toByteArray(Charsets.UTF_8)
        val closing = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
        val body = HttpRequest.BodyPublishers.concat(
            HttpRequest.BodyPublishers.ofByteArray(textPart("messaging_product", "whatsapp")),
            HttpRequest.BodyPublishers.ofByteArray(textPart("type", mimeType)),
            HttpRequest.BodyPublishers.ofByteArray(fileHeader),
            HttpRequest.BodyPublishers.ofFile(source),
            HttpRequest.BodyPublishers.ofByteArray(closing),
        )
        val response = http.send(
            HttpRequest.newBuilder(URI.create("https://graph.facebook.com/${config.whatsappApiVersion}/${config.whatsappPhoneNumberId}/media"))
                .header("Authorization", "Bearer ${config.whatsappToken}")
                .header("Content-Type", "multipart/form-data; boundary=$boundary")
                .POST(body).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        check(response.statusCode() in 200..299) { "WhatsApp no pudo cargar el menú (${response.statusCode()}): ${response.body()}" }
        return json.parseToJsonElement(response.body()).jsonObject["id"]?.jsonPrimitive?.content
            ?: error("WhatsApp no devolvió el identificador del menú")
    }

    private fun request(url: String): String {
        val response = http.send(
            HttpRequest.newBuilder(URI.create(url)).header("Authorization", "Bearer ${config.whatsappToken}").GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        check(response.statusCode() in 200..299) { "No se pudo descargar el medio de WhatsApp" }
        return response.body()
    }

    private fun auditOutbound(to: String, type: String) {
        System.err.println("WhatsApp saliente: tipo=$type, destinatario=${maskedWhatsAppId(to)}")
    }
}

internal fun whatsAppRecipient(value: String): Pair<String, String> =
    if (isWhatsAppPhoneNumber(value)) "to" to value else "recipient" to value

internal fun isWhatsAppPhoneNumber(value: String): Boolean = value.matches(Regex("^\\+?[1-9]\\d{7,14}$"))

internal fun maskedWhatsAppId(value: String): String = when {
    value.length <= 4 -> "****"
    else -> "***${value.takeLast(4)}"
}
