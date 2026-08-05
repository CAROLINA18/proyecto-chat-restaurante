package co.kevinspizza.server

import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path

data class AppConfig(
    val port: Int,
    val host: String,
    val dataDirectory: Path,
    val adminApiKey: String,
    val whatsappToken: String?,
    val whatsappAppSecret: String?,
    val whatsappPhoneNumberId: String?,
    val whatsappVerifyToken: String?,
    val whatsappApiVersion: String,
    val readyTemplate: String,
    val deliveryTemplate: String,
    val deliveredTemplate: String,
    val catalog: List<CatalogItem>,
    val deliveryZones: List<DeliveryZone>,
    val botSettings: BotSettings,
    val menuFile: Path?,
    val businessHours: BusinessHoursConfig,
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun load(): AppConfig {
            val root = Path.of(System.getenv("APP_ROOT") ?: ".").toAbsolutePath().normalize()
            val configDirectory = root.resolve(System.getenv("CONFIG_DIR") ?: "server/config")
            fun read(name: String) = Files.readString(configDirectory.resolve(name))
            val botSettings = json.decodeFromString<BotSettings>(read("bot-settings.json"))
            return AppConfig(
                port = System.getenv("PORT")?.toIntOrNull() ?: 8080,
                host = System.getenv("HOST") ?: "0.0.0.0",
                dataDirectory = root.resolve(System.getenv("DATA_DIR") ?: "data").normalize(),
                adminApiKey = System.getenv("ADMIN_API_KEY") ?: "change-this-admin-key",
                whatsappToken = System.getenv("WHATSAPP_ACCESS_TOKEN")?.takeIf { it.isNotBlank() },
                whatsappAppSecret = System.getenv("WHATSAPP_APP_SECRET")?.takeIf { it.isNotBlank() },
                whatsappPhoneNumberId = System.getenv("WHATSAPP_PHONE_NUMBER_ID")?.takeIf { it.isNotBlank() },
                whatsappVerifyToken = System.getenv("WHATSAPP_VERIFY_TOKEN")?.takeIf { it.isNotBlank() },
                whatsappApiVersion = System.getenv("WHATSAPP_API_VERSION") ?: "v24.0",
                readyTemplate = System.getenv("WHATSAPP_READY_TEMPLATE") ?: "pedido_listo_recoger",
                deliveryTemplate = System.getenv("WHATSAPP_DELIVERY_TEMPLATE") ?: "pedido_en_domicilio",
                deliveredTemplate = System.getenv("WHATSAPP_DELIVERED_TEMPLATE") ?: "pedido_entregado",
                catalog = json.decodeFromString(read("catalog.json")),
                deliveryZones = json.decodeFromString(read("delivery-zones.json")),
                botSettings = botSettings,
                menuFile = botSettings.menuFile
                    .takeIf { it.isNotBlank() }
                    ?.let(configDirectory::resolve)
                    ?.normalize(),
                businessHours = json.decodeFromString(read("business-hours.json")),
            )
        }
    }
}
