package co.kevinspizza.server

import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.time.Instant

class Database(private val config: AppConfig) {
    private val json = Json { ignoreUnknownKeys = true }
    private val url: String

    init {
        Files.createDirectories(config.dataDirectory)
        Files.createDirectories(config.dataDirectory.resolve("receipts"))
        url = "jdbc:sqlite:${config.dataDirectory.resolve("orders.db")}"
        connect().use { connection ->
            connection.createStatement().use { it.execute("PRAGMA journal_mode=WAL") }
            connection.createStatement().use { statement ->
                statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS orders (
                      id INTEGER PRIMARY KEY AUTOINCREMENT,
                      public_code TEXT NOT NULL UNIQUE,
                      customer_phone TEXT NOT NULL,
                      customer_name TEXT NOT NULL,
                      recipient_name TEXT,
                      contact_phone TEXT,
                      customer_messages_json TEXT NOT NULL DEFAULT '[]',
                      lines_json TEXT NOT NULL,
                      fulfillment TEXT NOT NULL,
                      neighborhood TEXT,
                      address TEXT,
                      latitude REAL,
                      longitude REAL,
                      delivery_fee_cents INTEGER NOT NULL,
                      subtotal_cents INTEGER NOT NULL,
                      total_cents INTEGER NOT NULL,
                      payment_method TEXT NOT NULL,
                      payment_status TEXT NOT NULL,
                      cash_needs_change INTEGER,
                      cash_payment_amount_cents INTEGER,
                      receipt_path TEXT,
                      status TEXT NOT NULL,
                      created_at TEXT NOT NULL,
                      updated_at TEXT NOT NULL
                    )
                """.trimIndent())
                val orderColumns = statement.executeQuery("PRAGMA table_info(orders)").use { result ->
                    buildSet { while (result.next()) add(result.getString("name")) }
                }
                if ("customer_messages_json" !in orderColumns) {
                    statement.executeUpdate("ALTER TABLE orders ADD COLUMN customer_messages_json TEXT NOT NULL DEFAULT '[]'")
                }
                if ("recipient_name" !in orderColumns) statement.executeUpdate("ALTER TABLE orders ADD COLUMN recipient_name TEXT")
                if ("contact_phone" !in orderColumns) statement.executeUpdate("ALTER TABLE orders ADD COLUMN contact_phone TEXT")
                if ("cash_needs_change" !in orderColumns) statement.executeUpdate("ALTER TABLE orders ADD COLUMN cash_needs_change INTEGER")
                if ("cash_payment_amount_cents" !in orderColumns) statement.executeUpdate("ALTER TABLE orders ADD COLUMN cash_payment_amount_cents INTEGER")
                statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS conversations (
                      phone TEXT PRIMARY KEY,
                      step TEXT NOT NULL,
                      draft_json TEXT NOT NULL,
                      updated_at TEXT NOT NULL
                    )
                """.trimIndent())
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS webhook_messages (id TEXT PRIMARY KEY, received_at TEXT NOT NULL)")
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS app_settings (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS push_tokens (token TEXT PRIMARY KEY, updated_at TEXT NOT NULL)")
                statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS chat_messages (
                      id INTEGER PRIMARY KEY AUTOINCREMENT,
                      order_id INTEGER NOT NULL,
                      direction TEXT NOT NULL,
                      body TEXT NOT NULL,
                      created_at TEXT NOT NULL,
                      FOREIGN KEY(order_id) REFERENCES orders(id) ON DELETE CASCADE
                    )
                """.trimIndent())
                statement.executeUpdate("CREATE INDEX IF NOT EXISTS idx_chat_messages_order_id ON chat_messages(order_id, id)")
                connection.prepareStatement("INSERT OR IGNORE INTO app_settings(key, value) VALUES ('business_open', ?)").use {
                    it.setString(1, if (isBusinessOpen(config.businessHours)) "1" else "0")
                    it.executeUpdate()
                }
            }
        }
    }

    private fun connect(): Connection = DriverManager.getConnection(url)

    fun markMessageReceived(id: String): Boolean = connect().use { connection ->
        connection.prepareStatement("INSERT OR IGNORE INTO webhook_messages(id, received_at) VALUES (?, ?)").use {
            it.setString(1, id); it.setString(2, Instant.now().toString()); it.executeUpdate() == 1
        }
    }

    fun conversation(phone: String): Conversation? = connect().use { connection ->
        connection.prepareStatement("SELECT step, draft_json FROM conversations WHERE phone = ?").use {
            it.setString(1, phone)
            it.executeQuery().use { result ->
                if (!result.next()) null else Conversation(phone, result.getString("step"), json.decodeFromString(result.getString("draft_json")))
            }
        }
    }

    fun saveConversation(conversation: Conversation) = connect().use { connection ->
        connection.prepareStatement("""
            INSERT INTO conversations(phone, step, draft_json, updated_at) VALUES (?, ?, ?, ?)
            ON CONFLICT(phone) DO UPDATE SET step=excluded.step, draft_json=excluded.draft_json, updated_at=excluded.updated_at
        """.trimIndent()).use {
            it.setString(1, conversation.phone); it.setString(2, conversation.step)
            it.setString(3, json.encodeToString(DraftOrder.serializer(), conversation.draft)); it.setString(4, Instant.now().toString())
            it.executeUpdate()
        }
    }

    fun clearConversation(phone: String) = connect().use { connection ->
        connection.prepareStatement("DELETE FROM conversations WHERE phone = ?").use { it.setString(1, phone); it.executeUpdate() }
    }

    fun createOrder(phone: String, draft: DraftOrder, receiptPath: String?): Order {
        val now = Instant.now().toString()
        val subtotal = draft.lines.sumOf { it.unitPriceCents * it.quantity }
        return connect().use { connection ->
            val publicCode = "KP-${System.currentTimeMillis().toString().takeLast(6)}"
            connection.prepareStatement("""
                INSERT INTO orders(public_code,customer_phone,customer_name,recipient_name,contact_phone,customer_messages_json,lines_json,fulfillment,neighborhood,address,latitude,longitude,
                  delivery_fee_cents,subtotal_cents,total_cents,payment_method,payment_status,cash_needs_change,cash_payment_amount_cents,receipt_path,status,created_at,updated_at)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """.trimIndent(), java.sql.Statement.RETURN_GENERATED_KEYS).use { statement ->
                var index = 1
                statement.setString(index++, publicCode); statement.setString(index++, phone); statement.setString(index++, draft.customerName)
                statement.setString(index++, draft.recipientName); statement.setString(index++, draft.contactPhone)
                statement.setString(index++, json.encodeToString(draft.customerMessages))
                statement.setString(index++, json.encodeToString(draft.lines)); statement.setString(index++, draft.fulfillment)
                statement.setString(index++, draft.neighborhood); statement.setString(index++, draft.address)
                statement.setObject(index++, draft.latitude); statement.setObject(index++, draft.longitude)
                statement.setLong(index++, draft.deliveryFeeCents); statement.setLong(index++, subtotal); statement.setLong(index++, subtotal + draft.deliveryFeeCents)
                statement.setString(index++, draft.paymentMethod); statement.setString(index++, if (draft.paymentMethod == "NEQUI") "PENDING" else "NOT_REQUIRED")
                statement.setObject(index++, draft.cashNeedsChange?.let { if (it) 1 else 0 })
                statement.setObject(index++, draft.cashPaymentAmountCents)
                statement.setString(index++, receiptPath); statement.setString(index++, "NEW"); statement.setString(index++, now); statement.setString(index, now)
                statement.executeUpdate()
                statement.generatedKeys.use { keys -> keys.next(); order(keys.getLong(1))!! }
            }
        }
    }

    fun orders(): List<Order> = connect().use { connection ->
        connection.prepareStatement("SELECT * FROM orders ORDER BY id DESC").use { statement ->
            statement.executeQuery().use { result -> buildList { while (result.next()) add(result.toOrder()) } }
        }
    }

    fun order(id: Long): Order? = connect().use { connection ->
        connection.prepareStatement("SELECT * FROM orders WHERE id = ?").use {
            it.setLong(1, id); it.executeQuery().use { result -> if (result.next()) result.toOrder() else null }
        }
    }

    fun activeOrder(phone: String): Order? = connect().use { connection ->
        connection.prepareStatement(
            "SELECT * FROM orders WHERE customer_phone=? AND status NOT IN ('DELIVERED','CANCELLED') ORDER BY id DESC LIMIT 1",
        ).use {
            it.setString(1, phone)
            it.executeQuery().use { result -> if (result.next()) result.toOrder() else null }
        }
    }

    fun addOrderLines(id: Long, additional: List<OrderLine>): Order? {
        val current = order(id) ?: return null
        if (current.status in setOf("OUT_FOR_DELIVERY", "DELIVERED", "CANCELLED")) return null
        val merged = (current.lines + additional)
            .groupBy { Triple(it.productCode, it.name, it.unitPriceCents) }
            .map { (key, lines) -> OrderLine(key.first, key.second, lines.sumOf { it.quantity }, key.third) }
        val subtotal = merged.sumOf { it.unitPriceCents * it.quantity }
        connect().use { connection ->
            connection.prepareStatement(
                """
                UPDATE orders SET lines_json=?, subtotal_cents=?, total_cents=?,
                  payment_status=CASE WHEN payment_method='NEQUI' THEN 'PENDING' ELSE payment_status END,
                  cash_needs_change=CASE WHEN payment_method='CASH' THEN NULL ELSE cash_needs_change END,
                  cash_payment_amount_cents=CASE WHEN payment_method='CASH' THEN NULL ELSE cash_payment_amount_cents END,
                  updated_at=? WHERE id=?
                """.trimIndent(),
            ).use {
                it.setString(1, json.encodeToString(merged))
                it.setLong(2, subtotal)
                it.setLong(3, subtotal + current.deliveryFeeCents)
                it.setString(4, Instant.now().toString())
                it.setLong(5, id)
                it.executeUpdate()
            }
        }
        return order(id)
    }

    fun setPayment(id: Long, approved: Boolean): Order? = update(id, "payment_status", if (approved) "APPROVED" else "REJECTED")
    fun setStatus(id: Long, status: String): Order? = update(id, "status", status)

    fun appendCustomerMessage(id: Long, message: String): Order? {
        val current = order(id) ?: return null
        val updatedMessages = current.customerMessages + message
        connect().use { connection ->
            connection.prepareStatement("UPDATE orders SET customer_messages_json=?, updated_at=? WHERE id=?").use {
                it.setString(1, json.encodeToString(updatedMessages))
                it.setString(2, Instant.now().toString())
                it.setLong(3, id)
                it.executeUpdate()
            }
        }
        return order(id)
    }

    fun addChatMessage(orderId: Long, direction: String, body: String) = connect().use { connection ->
        connection.prepareStatement("INSERT INTO chat_messages(order_id,direction,body,created_at) VALUES(?,?,?,?)").use {
            it.setLong(1, orderId)
            it.setString(2, direction)
            it.setString(3, body)
            it.setString(4, Instant.now().toString())
            it.executeUpdate()
        }
    }

    fun chatMessages(orderId: Long): List<ChatMessage> = connect().use { connection ->
        connection.prepareStatement("SELECT id,order_id,direction,body,created_at FROM chat_messages WHERE order_id=? ORDER BY id").use {
            it.setLong(1, orderId)
            it.executeQuery().use { result ->
                buildList {
                    while (result.next()) add(
                        ChatMessage(
                            id = result.getLong("id"),
                            orderId = result.getLong("order_id"),
                            direction = result.getString("direction"),
                            body = result.getString("body"),
                            createdAt = result.getString("created_at"),
                        ),
                    )
                }
            }
        }
    }

    fun deleteNewOrder(id: Long): Boolean {
        val current = order(id) ?: return false
        if (current.status != "NEW") return false
        val deleted = connect().use { connection ->
            connection.prepareStatement("DELETE FROM chat_messages WHERE order_id=?").use {
                it.setLong(1, id)
                it.executeUpdate()
            }
            connection.prepareStatement("DELETE FROM orders WHERE id=? AND status='NEW'").use {
                it.setLong(1, id)
                it.executeUpdate() == 1
            }
        }
        if (deleted) current.receiptPath?.let { path ->
            Files.deleteIfExists(config.dataDirectory.resolve(path).normalize())
        }
        return deleted
    }

    fun setQuote(id: Long, amountCents: Long): Order? {
        val current = order(id) ?: return null
        val customIndex = current.lines.indexOfFirst { it.productCode == "CUSTOM" && it.unitPriceCents == 0L }
        if (customIndex < 0) return null
        val quantity = current.lines[customIndex].quantity.coerceAtLeast(1)
        val quotedLines = current.lines.toMutableList().also { lines ->
            lines[customIndex] = lines[customIndex].copy(unitPriceCents = amountCents / quantity)
        }
        val subtotal = quotedLines.sumOf { it.unitPriceCents * it.quantity }
        connect().use { connection ->
            connection.prepareStatement("UPDATE orders SET lines_json=?, subtotal_cents=?, total_cents=?, updated_at=? WHERE id=?").use {
                it.setString(1, json.encodeToString(quotedLines))
                it.setLong(2, subtotal)
                it.setLong(3, subtotal + current.deliveryFeeCents)
                it.setString(4, Instant.now().toString())
                it.setLong(5, id)
                it.executeUpdate()
            }
        }
        return order(id)
    }

    fun finalizeQuotedOrder(
        id: Long,
        paymentMethod: String,
        receiptPath: String?,
        cashNeedsChange: Boolean?,
        cashPaymentAmountCents: Long?,
    ): Order? = connect().use { connection ->
        connection.prepareStatement("""
            UPDATE orders SET payment_method=?, payment_status=?, cash_needs_change=?, cash_payment_amount_cents=?, receipt_path=?, updated_at=? WHERE id=?
        """.trimIndent()).use {
            it.setString(1, paymentMethod)
            it.setString(2, if (paymentMethod == "NEQUI") "PENDING" else "NOT_REQUIRED")
            it.setObject(3, cashNeedsChange?.let { value -> if (value) 1 else 0 })
            it.setObject(4, cashPaymentAmountCents)
            it.setString(5, receiptPath)
            it.setString(6, Instant.now().toString())
            it.setLong(7, id)
            it.executeUpdate()
        }
        order(id)
    }

    fun businessOpen(): Boolean = connect().use { connection ->
        connection.prepareStatement("SELECT value FROM app_settings WHERE key='business_open'").use { statement ->
            statement.executeQuery().use { result -> result.next() && result.getString(1) == "1" }
        }
    }

    fun setBusinessOpen(open: Boolean) = connect().use { connection ->
        connection.prepareStatement("""
            INSERT INTO app_settings(key, value) VALUES ('business_open', ?)
            ON CONFLICT(key) DO UPDATE SET value=excluded.value
        """.trimIndent()).use {
            it.setString(1, if (open) "1" else "0")
            it.executeUpdate()
        }
    }

    fun savePushToken(token: String) = connect().use { connection ->
        connection.prepareStatement("""
            INSERT INTO push_tokens(token, updated_at) VALUES (?, ?)
            ON CONFLICT(token) DO UPDATE SET updated_at=excluded.updated_at
        """.trimIndent()).use {
            it.setString(1, token)
            it.setString(2, Instant.now().toString())
            it.executeUpdate()
        }
    }

    fun pushTokens(): List<String> = connect().use { connection ->
        connection.prepareStatement("SELECT token FROM push_tokens").use { statement ->
            statement.executeQuery().use { result -> buildList { while (result.next()) add(result.getString(1)) } }
        }
    }

    fun deletePushToken(token: String) = connect().use { connection ->
        connection.prepareStatement("DELETE FROM push_tokens WHERE token=?").use {
            it.setString(1, token)
            it.executeUpdate()
        }
    }

    private fun update(id: Long, column: String, value: String): Order? = connect().use { connection ->
        connection.prepareStatement("UPDATE orders SET $column = ?, updated_at = ? WHERE id = ?").use {
            it.setString(1, value); it.setString(2, Instant.now().toString()); it.setLong(3, id); it.executeUpdate()
        }
        order(id)
    }

    fun deleteOldCompleted(days: Long): Int = connect().use { connection ->
        val threshold = Instant.now().minusSeconds(days * 86_400).toString()
        val paths = mutableListOf<String>()
        connection.prepareStatement("SELECT receipt_path FROM orders WHERE status='DELIVERED' AND updated_at < ? AND receipt_path IS NOT NULL").use {
            it.setString(1, threshold); it.executeQuery().use { result -> while (result.next()) paths += result.getString(1) }
        }
        connection.prepareStatement("DELETE FROM orders WHERE status='DELIVERED' AND updated_at < ?").use {
            it.setString(1, threshold)
            val count = it.executeUpdate()
            paths.forEach { path -> Files.deleteIfExists(config.dataDirectory.resolve(path).normalize()) }
            count
        }
    }

    private fun ResultSet.toOrder() = Order(
        id=getLong("id"), publicCode=getString("public_code"), customerPhone=getString("customer_phone"), customerName=getString("customer_name"),
        recipientName=getString("recipient_name"), contactPhone=getString("contact_phone"),
        customerMessages=json.decodeFromString(getString("customer_messages_json")),
        lines=json.decodeFromString(getString("lines_json")), fulfillment=getString("fulfillment"), neighborhood=getString("neighborhood"), address=getString("address"),
        latitude=getObject("latitude")?.let { getDouble("latitude") }, longitude=getObject("longitude")?.let { getDouble("longitude") },
        deliveryFeeCents=getLong("delivery_fee_cents"), subtotalCents=getLong("subtotal_cents"), totalCents=getLong("total_cents"),
        paymentMethod=getString("payment_method"), paymentStatus=getString("payment_status"),
        cashNeedsChange=getObject("cash_needs_change")?.let { getInt("cash_needs_change") == 1 },
        cashPaymentAmountCents=getObject("cash_payment_amount_cents")?.let { getLong("cash_payment_amount_cents") },
        receiptPath=getString("receipt_path"), status=getString("status"),
        createdAt=getString("created_at"), updatedAt=getString("updated_at")
    )
}
