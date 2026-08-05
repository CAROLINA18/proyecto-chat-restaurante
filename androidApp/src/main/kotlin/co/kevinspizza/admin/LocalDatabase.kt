package co.kevinspizza.admin

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json

@Entity(tableName = "orders")
data class OrderEntity(
    @PrimaryKey val id: Long,
    val publicCode: String,
    val customerPhone: String,
    val customerName: String,
    val recipientName: String?,
    val contactPhone: String?,
    val customerMessagesJson: String,
    val linesJson: String,
    val fulfillment: String,
    val neighborhood: String?,
    val address: String?,
    val latitude: Double?,
    val longitude: Double?,
    val deliveryFeeCents: Long,
    val subtotalCents: Long,
    val totalCents: Long,
    val paymentMethod: String,
    val paymentStatus: String,
    val cashNeedsChange: Boolean?,
    val cashPaymentAmountCents: Long?,
    val receiptPath: String?,
    val status: String,
    val createdAt: String,
    val updatedAt: String,
)

@Dao
interface OrderDao {
    @Query("SELECT * FROM orders ORDER BY id DESC") fun observeAll(): Flow<List<OrderEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(orders: List<OrderEntity>)
    @Query("DELETE FROM orders WHERE status IN ('DELIVERED','CANCELLED') AND updatedAt < :threshold") suspend fun deleteFinishedBefore(threshold: String): Int
    @Query("DELETE FROM orders WHERE id = :id") suspend fun deleteById(id: Long)
}

@Database(entities = [OrderEntity::class], version = 4, exportSchema = true)
abstract class AdminDatabase : RoomDatabase() {
    abstract fun orders(): OrderDao
    companion object {
        @Volatile private var instance: AdminDatabase? = null
        fun get(context: Context): AdminDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AdminDatabase::class.java, "kevins-pizza-admin.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()
                .also { instance = it }
        }

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE orders ADD COLUMN customerMessagesJson TEXT NOT NULL DEFAULT '[]'")
            }
        }
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE orders ADD COLUMN recipientName TEXT")
                db.execSQL("ALTER TABLE orders ADD COLUMN contactPhone TEXT")
            }
        }
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE orders ADD COLUMN cashNeedsChange INTEGER")
                db.execSQL("ALTER TABLE orders ADD COLUMN cashPaymentAmountCents INTEGER")
            }
        }
    }
}

private val json = Json { ignoreUnknownKeys = true }
fun RemoteOrder.toEntity() = OrderEntity(id, publicCode, customerPhone, customerName, recipientName, contactPhone, json.encodeToString(customerMessages), json.encodeToString(lines), fulfillment, neighborhood, address, latitude, longitude, deliveryFeeCents, subtotalCents, totalCents, paymentMethod, paymentStatus, cashNeedsChange, cashPaymentAmountCents, receiptPath, status, createdAt, updatedAt)
fun OrderEntity.lines(): List<OrderLine> = json.decodeFromString(linesJson)
fun OrderEntity.customerMessages(): List<String> = json.decodeFromString(customerMessagesJson)
