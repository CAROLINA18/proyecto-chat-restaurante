package co.kevinspizza.admin

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

class AdminViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AdminDatabase.get(application)
    private val preferences = application.getSharedPreferences("server", Context.MODE_PRIVATE)
    val orders: StateFlow<List<OrderEntity>> = database.orders().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val loading = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    val configured = MutableStateFlow(serverUrl().isNotBlank() && apiKey().isNotBlank())
    val businessStatus = MutableStateFlow<BusinessStatus?>(null)
    val chatMessages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val catalog = MutableStateFlow<List<CatalogItem>>(emptyList())
    private val automaticSync = Mutex()

    fun serverUrl(): String = preferences.getString("url", "http://10.0.2.2:8080").orEmpty()
    fun apiKey(): String = preferences.getString("key", "").orEmpty()

    fun configure(url: String, key: String) {
        preferences.edit().putString("url", url.trimEnd('/')).putString("key", key).apply()
        configured.value = url.isNotBlank() && key.isNotBlank()
        PushRegistration.register(getApplication())
        refresh()
    }

    fun refresh() = launchAction {
        businessStatus.value = client().businessStatus()
        val remote = client().orders()
        database.orders().upsertAll(remote.map(RemoteOrder::toEntity))
        if (catalog.value.isEmpty()) catalog.value = client().catalog()
    }

    fun autoRefresh(chatOrderId: Long?) {
        if (!configured.value || !automaticSync.tryLock()) return
        viewModelScope.launch {
            try {
                val remote = client().orders()
                database.orders().upsertAll(remote.map(RemoteOrder::toEntity))
                businessStatus.value = client().businessStatus()
                if (catalog.value.isEmpty()) catalog.value = client().catalog()
                if (chatOrderId != null) chatMessages.value = client().chat(chatOrderId)
            } catch (_: Exception) {
                // La sincronizaciÃ³n silenciosa volverÃ¡ a intentarlo automÃ¡ticamente.
            } finally {
                automaticSync.unlock()
            }
        }
    }

    fun setBusinessOpen(open: Boolean) = launchAction {
        businessStatus.value = client().setBusinessOpen(open)
    }

    fun payment(id: Long, approved: Boolean) = launchAction {
        database.orders().upsertAll(listOf(client().payment(id, approved).toEntity()))
    }

    fun status(id: Long, status: String) = launchAction {
        database.orders().upsertAll(listOf(client().status(id, status).toEntity()))
    }

    fun quote(id: Long, amountCents: Long) = launchAction {
        database.orders().upsertAll(listOf(client().quote(id, amountCents).toEntity()))
    }

    fun deleteOrder(id: Long) = launchAction {
        client().deleteOrder(id)
        database.orders().deleteById(id)
    }

    fun addItems(id: Long, items: List<AddProductRequest>) = launchAction {
        database.orders().upsertAll(listOf(client().addItems(id, items).toEntity()))
    }

    fun sendCustomerMessage(id: Long, message: String) = launchAction {
        client().sendCustomerMessage(id, message)
        chatMessages.value = client().chat(id)
    }

    fun loadChat(id: Long) {
        chatMessages.value = emptyList()
        refreshChat(id)
    }

    fun refreshChat(id: Long) = launchAction {
        chatMessages.value = client().chat(id)
    }

    fun closeChat(id: Long) = launchAction {
        client().closeChat(id)
    }

    suspend fun receipt(fileName: String): ByteArray = client().receipt(fileName)

    private fun launchAction(block: suspend () -> Unit) {
        if (!configured.value) return
        viewModelScope.launch {
            loading.value = true; error.value = null
            runCatching { block() }.onFailure { error.value = it.message ?: "Error de conexión" }
            loading.value = false
        }
    }

    private fun client() = ApiClient(serverUrl(), apiKey())
}
