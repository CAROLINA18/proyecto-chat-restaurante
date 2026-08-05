package co.kevinspizza.admin

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val CHANNEL_ID = "orders"
private const val SESSION_PREFERENCES = "app-session"

object AppSessionState {
    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(SESSION_PREFERENCES, Context.MODE_PRIVATE)
            .edit().putBoolean("background-updates", enabled).apply()
    }

    fun isEnabled(context: Context): Boolean = context
        .getSharedPreferences(SESSION_PREFERENCES, Context.MODE_PRIVATE)
        .getBoolean("background-updates", false)
}

data class NotificationTarget(val orderId: Long, val eventType: String)

object NotificationNavigation {
    private val mutableTarget = MutableStateFlow<NotificationTarget?>(null)
    val target = mutableTarget.asStateFlow()

    fun open(orderId: Long, eventType: String) {
        mutableTarget.value = NotificationTarget(orderId, eventType)
    }

    fun consumed() {
        mutableTarget.value = null
    }
}

class AppSessionService : Service() {
    override fun onCreate() {
        super.onCreate()
        AppSessionState.setEnabled(this, true)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AppSessionState.setEnabled(this, true)
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        AppSessionState.setEnabled(this, false)
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

object PushRegistration {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun register(context: Context) {
        createChannel(context)
        if (FirebaseApp.getApps(context).isEmpty()) return
        FirebaseMessaging.getInstance().token.addOnSuccessListener { token -> sendToken(context, token) }
    }

    fun sendToken(context: Context, token: String) {
        val preferences = context.getSharedPreferences("server", Context.MODE_PRIVATE)
        val url = preferences.getString("url", "").orEmpty()
        val key = preferences.getString("key", "").orEmpty()
        if (url.isBlank() || key.isBlank()) return
        scope.launch { runCatching { ApiClient(url, key).registerPushToken(token) } }
    }
}

class KevinPizzaMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) = PushRegistration.sendToken(this, token)

    override fun onMessageReceived(message: RemoteMessage) {
        if (!AppSessionState.isEnabled(this)) return
        synchronizeOrders()
        createChannel(this)
        val title = message.notification?.title ?: "Kevin's Pizza"
        val body = message.notification?.body ?: "Tienes una actualización de pedido"
        val orderId = message.data["orderId"]?.toLongOrNull()
        val eventType = message.data["eventType"].orEmpty()
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("notificationOrderId", orderId ?: -1L)
            .putExtra("notificationEventType", eventType)
        val requestCode = orderId?.hashCode() ?: System.currentTimeMillis().toInt()
        val pending = PendingIntent.getActivity(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(message.data["title"] ?: title)
            .setContentText(message.data["body"] ?: body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message.data["body"] ?: body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        getSystemService(NotificationManager::class.java).notify(System.currentTimeMillis().toInt(), notification)
    }

    private fun synchronizeOrders() {
        val preferences = getSharedPreferences("server", Context.MODE_PRIVATE)
        val url = preferences.getString("url", "").orEmpty()
        val key = preferences.getString("key", "").orEmpty()
        if (url.isBlank() || key.isBlank()) return
        runBlocking(Dispatchers.IO) {
            runCatching {
                val remote = ApiClient(url, key).orders()
                AdminDatabase.get(this@KevinPizzaMessagingService).orders()
                    .upsertAll(remote.map(RemoteOrder::toEntity))
            }
        }
    }
}

private fun createChannel(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val channel = NotificationChannel(CHANNEL_ID, "Pedidos y cotizaciones", NotificationManager.IMPORTANCE_HIGH)
        channel.description = "Avisos de nuevos pedidos y precios por confirmar"
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}
