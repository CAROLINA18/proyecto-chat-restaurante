package co.kevinspizza.admin

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.content.pm.PackageManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.text.NumberFormat
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
        PushRegistration.register(this)
        startService(Intent(this, AppSessionService::class.java))
        handleNotificationIntent(intent)
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "monthly-local-cleanup",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<CleanupWorker>(1, TimeUnit.DAYS).build(),
        )
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF9D231B))) {
                Surface(modifier = Modifier.fillMaxSize()) { AdminApp() }
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing && !isChangingConfigurations) {
            AppSessionState.setEnabled(this, false)
            stopService(Intent(this, AppSessionService::class.java))
        }
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationIntent(intent)
    }

    private fun handleNotificationIntent(intent: Intent?) {
        val orderId = intent?.getLongExtra("notificationOrderId", -1L) ?: -1L
        if (orderId > 0) {
            NotificationNavigation.open(
                orderId,
                intent?.getStringExtra("notificationEventType").orEmpty(),
            )
            intent?.removeExtra("notificationOrderId")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdminApp(vm: AdminViewModel = viewModel()) {
    val orders by vm.orders.collectAsState()
    val loading by vm.loading.collectAsState()
    val error by vm.error.collectAsState()
    val configured by vm.configured.collectAsState()
    val businessStatus by vm.businessStatus.collectAsState()
    val notificationTarget by NotificationNavigation.target.collectAsState()
    var settings by remember { mutableStateOf(!configured) }
    var selected by remember { mutableStateOf<OrderEntity?>(null) }
    var chatOnly by remember { mutableStateOf<OrderEntity?>(null) }
    val statusTabs = remember {
        listOf(
            "NEW" to "Nuevos",
            "CONFIRMED" to "Confirmados",
            "PREPARING" to "Preparando",
            "READY_FOR_PICKUP" to "Listos para recoger",
            "OUT_FOR_DELIVERY" to "En domicilio",
            "DELIVERED" to "Entregados",
            "CANCELLED" to "Cancelados",
        )
    }
    var selectedStatus by remember { mutableStateOf("NEW") }
    val selectedTabIndex = statusTabs.indexOfFirst { it.first == selectedStatus }.coerceAtLeast(0)
    val visibleOrders = orders.filter { it.status == selectedStatus }

    LaunchedEffect(notificationTarget, orders) {
        val target = notificationTarget ?: return@LaunchedEffect
        val order = orders.firstOrNull { it.id == target.orderId } ?: return@LaunchedEffect
        selectedStatus = order.status
        if (target.eventType == "CUSTOMER_MESSAGE") {
            selected = null
            chatOnly = order
            vm.refreshChat(order.id)
        } else {
            chatOnly = null
            selected = order
        }
        NotificationNavigation.consumed()
    }

    LaunchedEffect(configured) { if (configured) vm.refresh() }
    LaunchedEffect(configured, selected?.id, chatOnly?.id) {
        while (configured) {
            delay(8_000)
            vm.autoRefresh(selected?.id ?: chatOnly?.id)
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Column { Text("KEVIN'S PIZZA", fontWeight = FontWeight.Bold); Text("Pedidos", style = MaterialTheme.typography.labelMedium) } },
            actions = {
                TextButton(onClick = vm::refresh, enabled = !loading && configured) { Text("Actualizar") }
                TextButton(onClick = { settings = true }) { Text("Configurar") }
            },
        )
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            BusinessControl(
                status = businessStatus,
                enabled = configured && !loading,
                onChange = vm::setBusinessOpen,
            )
            ScrollableTabRow(selectedTabIndex = selectedTabIndex, edgePadding = 8.dp) {
                statusTabs.forEach { (status, label) ->
                    val count = orders.count { it.status == status }
                    Tab(
                        selected = status == selectedStatus,
                        onClick = { selectedStatus = status },
                        text = { Text("$label ($count)") },
                    )
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                if (visibleOrders.isEmpty()) {
                    val selectedLabel = statusTabs[selectedTabIndex].second.lowercase()
                    Text(
                        if (configured) "No hay pedidos $selectedLabel." else "Configura la conexión al servicio.",
                        Modifier.align(Alignment.Center),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(visibleOrders, key = { it.id }) { order -> OrderCard(order) { selected = order } }
                    }
                }
                if (loading) CircularProgressIndicator(Modifier.align(Alignment.TopCenter).padding(12.dp))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp)) }
            }
        }
    }
    if (settings) SettingsDialog(vm, onDismiss = { if (configured) settings = false })
    selected?.let { order -> OrderDialog(order, vm, onDismiss = { selected = null }) }
    chatOnly?.let { order -> CustomerChatDialog(order, vm, onDismiss = { chatOnly = null }) }
}

@Composable
private fun BusinessControl(status: BusinessStatus?, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val open = status?.open
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    when (open) { true -> "Negocio abierto"; false -> "Negocio cerrado"; null -> "Consultando estado..." },
                    fontWeight = FontWeight.Bold,
                    color = if (open == true) androidx.compose.ui.graphics.Color(0xFF217A36) else MaterialTheme.colorScheme.primary,
                )
                status?.hours?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            Spacer(Modifier.width(12.dp))
            Button(onClick = { onChange(open != true) }, enabled = enabled && open != null) {
                Text(if (open == true) "Cerrar negocio" else "Abrir negocio")
            }
        }
    }
}

@Composable
private fun OrderCard(order: OrderEntity, onClick: () -> Unit) {
    Card(onClick = onClick, shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(order.publicCode, fontWeight = FontWeight.Bold)
                Text(statusLabel(order.status), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            }
            Text(order.customerName)
            Text(order.lines().joinToString(" · ") { "${it.quantity}× ${it.name}" }, style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (order.fulfillment == "DELIVERY") "Domicilio · ${order.neighborhood}" else "Recoge en local")
                Text(if (order.hasPendingPrice()) "Precio por confirmar" else money(order.totalCents), fontWeight = FontWeight.Bold)
            }
            if (order.paymentMethod == "NEQUI") Text("Nequi: ${paymentLabel(order.paymentStatus)}", color = if (order.paymentStatus == "APPROVED") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            if (order.paymentMethod == "CASH" && order.cashNeedsChange == true && order.cashPaymentAmountCents != null) {
                Text("Efectivo: paga con ${money(order.cashPaymentAmountCents)}", color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun SettingsDialog(vm: AdminViewModel, onDismiss: () -> Unit) {
    var url by remember { mutableStateOf(vm.serverUrl()) }
    var key by remember { mutableStateOf(vm.apiKey()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Conexión al servicio") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(url, { url = it }, label = { Text("URL, por ejemplo http://192.168.1.20:8080") })
            OutlinedTextField(key, { key = it }, label = { Text("Clave administrativa") })
        } },
        confirmButton = { Button(onClick = { vm.configure(url, key); onDismiss() }, enabled = url.isNotBlank() && key.isNotBlank()) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun CustomerChatDialog(order: OrderEntity, vm: AdminViewModel, onDismiss: () -> Unit) {
    val messages by vm.chatMessages.collectAsState()
    var reply by remember(order.id) { mutableStateOf("") }
    LaunchedEffect(order.id) { vm.loadChat(order.id) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Chat ${order.publicCode}") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(order.customerName, fontWeight = FontWeight.SemiBold)
                if (messages.isEmpty()) Text("Aun no hay mensajes guardados en este chat.")
                messages.forEach { message ->
                    Surface(
                        color = if (message.direction == "ADMIN") MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            Text(
                                if (message.direction == "ADMIN") "Vendedor" else "Cliente",
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Text(message.body)
                        }
                    }
                }
                OutlinedTextField(
                    value = reply,
                    onValueChange = { if (it.length <= 1000) reply = it },
                    label = { Text("Responder al cliente") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                )
                Button(
                    onClick = { vm.sendCustomerMessage(order.id, reply.trim()); reply = "" },
                    enabled = reply.trim().length >= 2,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Enviar por WhatsApp") }
                OutlinedButton(onClick = { vm.refreshChat(order.id) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Actualizar chat")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.closeChat(order.id); onDismiss() }) { Text("Finalizar chat") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

@Composable
private fun OrderDialog(order: OrderEntity, vm: AdminViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val chatMessages by vm.chatMessages.collectAsState()
    val catalog by vm.catalog.collectAsState()
    var receipt by remember(order.id) { mutableStateOf<ByteArray?>(null) }
    var receiptError by remember(order.id) { mutableStateOf<String?>(null) }
    var quoteText by remember(order.id) { mutableStateOf("") }
    var customerQuestion by remember(order.id) { mutableStateOf("") }
    var confirmCancel by remember(order.id) { mutableStateOf(false) }
    var confirmDelete by remember(order.id) { mutableStateOf(false) }
    var showAddProducts by remember(order.id) { mutableStateOf(false) }
    LaunchedEffect(order.id) { vm.loadChat(order.id) }
    LaunchedEffect(order.receiptPath) {
        order.receiptPath?.substringAfterLast('/')?.let { file ->
            runCatching { vm.receipt(file) }.onSuccess { receipt = it }.onFailure { receiptError = it.message }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(order.publicCode) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Nombre de WhatsApp: ${order.customerName}", fontWeight = FontWeight.SemiBold)
                Text(
                    if (order.customerPhone.isPhoneNumber()) "WhatsApp del cliente: ${order.customerPhone}"
                    else "ID protegido de WhatsApp: ${order.customerPhone}",
                )
                if (order.fulfillment == "DELIVERY") {
                    Text("Recibe: ${order.recipientName ?: "No registrado"}", fontWeight = FontWeight.SemiBold)
                    Text("Celular para el domiciliario: ${order.contactPhone ?: "No disponible"}")
                    order.contactPhone?.takeIf(String::isPhoneNumber)?.let { phone ->
                        Button(
                            onClick = { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone"))) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Llamar a quien recibe") }
                    }
                }
                HorizontalDivider()
                order.lines().forEach {
                    Text(if (it.productCode == "CUSTOM") it.name else "${it.quantity} × ${it.name} — ${money(it.quantity * it.unitPriceCents)}")
                }
                if (order.status !in setOf("OUT_FOR_DELIVERY", "DELIVERED", "CANCELLED")) {
                    OutlinedButton(
                        onClick = { showAddProducts = true },
                        enabled = catalog.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Adicionar productos") }
                }
                if (order.hasPendingPrice()) {
                    Text("Precio: por confirmar", fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = quoteText,
                        onValueChange = { quoteText = it.filter(Char::isDigit) },
                        label = { Text("Precio de los productos en pesos") },
                        placeholder = { Text("Ejemplo: 28000") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val quoteCents = quoteText.toLongOrNull()?.times(100)
                    Button(
                        onClick = { quoteCents?.let { vm.quote(order.id, it) }; onDismiss() },
                        enabled = quoteCents != null && quoteCents > 0,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Enviar cotización por WhatsApp") }
                } else Text("Subtotal: ${money(order.subtotalCents)}")
                if (order.fulfillment == "DELIVERY") {
                    Text("Domicilio: ${money(order.deliveryFeeCents)}")
                    Text("${order.neighborhood} — ${order.address}")
                    if (order.latitude != null && order.longitude != null) {
                        Text("Ubicación de entrega", fontWeight = FontWeight.SemiBold)
                        OrderLocationMap(order.latitude, order.longitude)
                        OutlinedButton(onClick = {
                            val uri = Uri.parse("geo:${order.latitude},${order.longitude}?q=${order.latitude},${order.longitude}(${Uri.encode(order.address ?: order.publicCode)})")
                            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                        }) { Text("Abrir ubicación en mapa") }
                    }
                } else {
                    Text("Recoger en: ${order.address ?: "KR 42 B # 40-66"}")
                }
                if (!order.hasPendingPrice()) Text("TOTAL: ${money(order.totalCents)}", fontWeight = FontWeight.Bold)
                if (order.customerMessages().isNotEmpty()) {
                    HorizontalDivider()
                    Text("Información enviada por el cliente", fontWeight = FontWeight.SemiBold)
                    order.customerMessages().forEach { message -> Text(message) }
                }
                HorizontalDivider()
                Text("Chat con el cliente", fontWeight = FontWeight.SemiBold)
                Text(
                    "La pregunta se enviará por la API de WhatsApp, incluso si Meta protege el número con un ID.",
                    style = MaterialTheme.typography.bodySmall,
                )
                chatMessages.forEach { message ->
                    Surface(
                        color = if (message.direction == "ADMIN") MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            Text(
                                if (message.direction == "ADMIN") "Vendedor" else "Cliente",
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Text(message.body)
                        }
                    }
                }
                OutlinedTextField(
                    value = customerQuestion,
                    onValueChange = { if (it.length <= 1000) customerQuestion = it },
                    label = { Text("Pregunta o mensaje") },
                    placeholder = { Text("Ejemplo: ¿Deseas la pizza con alguna adición?") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                )
                Button(
                    onClick = {
                        vm.sendCustomerMessage(order.id, customerQuestion.trim())
                        customerQuestion = ""
                    },
                    enabled = customerQuestion.trim().length >= 2,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Enviar por WhatsApp") }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { vm.refreshChat(order.id) },
                        modifier = Modifier.weight(1f),
                    ) { Text("Actualizar chat") }
                    OutlinedButton(
                        onClick = { vm.closeChat(order.id) },
                        modifier = Modifier.weight(1f),
                    ) { Text("Finalizar chat") }
                }
                HorizontalDivider()
                Text(if (order.paymentMethod == "TO_CONFIRM") "Pago: por confirmar" else "Pago: ${order.paymentMethod} · ${paymentLabel(order.paymentStatus)}")
                if (order.paymentMethod == "CASH") {
                    when {
                        order.cashNeedsChange == true && order.cashPaymentAmountCents != null -> {
                            Text("El cliente paga con: ${money(order.cashPaymentAmountCents)}", fontWeight = FontWeight.SemiBold)
                            Text("Llevar devuelta: ${money((order.cashPaymentAmountCents - order.totalCents).coerceAtLeast(0))}", color = MaterialTheme.colorScheme.primary)
                        }
                        order.cashNeedsChange == false -> Text("No necesita devuelta")
                        else -> Text("Devuelta: no informada")
                    }
                }
                receipt?.let { bytes ->
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { bitmap ->
                        Image(bitmap.asImageBitmap(), "Captura de pago Nequi", Modifier.fillMaxWidth().height(220.dp), contentScale = ContentScale.Fit)
                    }
                }
                receiptError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (order.paymentMethod == "NEQUI" && order.paymentStatus == "PENDING") {
                    Row { Button(onClick = { vm.payment(order.id, true); onDismiss() }) { Text("Aprobar pago") }; Spacer(Modifier.width(8.dp)); OutlinedButton(onClick = { vm.payment(order.id, false); onDismiss() }) { Text("Rechazar") } }
                }
                HorizontalDivider()
                Text("Cambiar estado", fontWeight = FontWeight.SemiBold)
                StatusButtons(order, vm, onDismiss)
                if (order.status != "CANCELLED") {
                    OutlinedButton(
                        onClick = { confirmCancel = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Cancelar pedido", color = MaterialTheme.colorScheme.error) }
                }
                if (order.status == "NEW") {
                    TextButton(
                        onClick = { confirmDelete = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Eliminar pedido nuevo permanentemente", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
    if (confirmCancel) {
        AlertDialog(
            onDismissRequest = { confirmCancel = false },
            title = { Text("¿Cancelar ${order.publicCode}?") },
            text = { Text("El pedido se conservará y pasará a la pestaña Cancelados.") },
            confirmButton = {
                Button(onClick = { vm.status(order.id, "CANCELLED"); confirmCancel = false; onDismiss() }) {
                    Text("Sí, cancelar")
                }
            },
            dismissButton = { TextButton(onClick = { confirmCancel = false }) { Text("Volver") } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("¿Eliminar ${order.publicCode}?") },
            text = { Text("Esta acción es permanente y solo se permite mientras el pedido esté en estado Nuevo.") },
            confirmButton = {
                Button(onClick = { vm.deleteOrder(order.id); confirmDelete = false; onDismiss() }) {
                    Text("Eliminar permanentemente")
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Volver") } },
        )
    }
    if (showAddProducts) {
        ProductAdditionDialog(
            catalog = catalog,
            onDismiss = { showAddProducts = false },
            onConfirm = { items ->
                vm.addItems(order.id, items)
                showAddProducts = false
                onDismiss()
            },
        )
    }
}

@Composable
private fun ProductAdditionDialog(
    catalog: List<CatalogItem>,
    onDismiss: () -> Unit,
    onConfirm: (List<AddProductRequest>) -> Unit,
) {
    val quantities = remember { mutableStateMapOf<String, Int>() }
    var search by remember { mutableStateOf("") }
    val visible = catalog.filter { product -> catalogMatchesSearch(product, search) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Adicionar productos") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text("Buscar sabor o tamano") },
                    modifier = Modifier.fillMaxWidth(),
                )
                visible.forEach { product ->
                    val quantity = quantities[product.code] ?: 0
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(product.name, fontWeight = FontWeight.SemiBold)
                            Text(money(product.priceCents))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedButton(
                                    onClick = {
                                        if (quantity <= 1) quantities.remove(product.code)
                                        else quantities[product.code] = quantity - 1
                                    },
                                    enabled = quantity > 0,
                                ) { Text("-") }
                                Text(quantity.toString(), fontWeight = FontWeight.Bold)
                                Button(
                                    onClick = { quantities[product.code] = (quantity + 1).coerceAtMost(20) },
                                ) { Text("+") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(quantities.map { AddProductRequest(it.key, it.value) }.filter { it.quantity > 0 })
                },
                enabled = quantities.values.any { it > 0 },
            ) { Text("Confirmar adicion") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun OrderLocationMap(latitude: Double, longitude: Double) {
    val mapKey = "$latitude,$longitude"
    val mapHtml = remember(latitude, longitude) { offlineFriendlyMapHtml(latitude, longitude) }
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                webViewClient = WebViewClient()
                settings.loadsImagesAutomatically = true
                setBackgroundColor(android.graphics.Color.rgb(226, 229, 222))
                tag = mapKey
                loadDataWithBaseURL("https://tile.openstreetmap.org/", mapHtml, "text/html", "UTF-8", null)
            }
        },
        update = { webView ->
            if (webView.tag != mapKey) {
                webView.tag = mapKey
                webView.loadDataWithBaseURL("https://tile.openstreetmap.org/", mapHtml, "text/html", "UTF-8", null)
            }
        },
        modifier = Modifier.fillMaxWidth().height(220.dp),
    )
}

private fun offlineFriendlyMapHtml(latitude: Double, longitude: Double): String {
    val zoom = 16
    val tileCount = (1 shl zoom).toDouble()
    val latitudeRadians = latitude.coerceIn(-85.0, 85.0) * PI / 180.0
    val x = (longitude + 180.0) / 360.0 * tileCount
    val y = (1.0 - ln(tan(latitudeRadians) + 1.0 / cos(latitudeRadians)) / PI) / 2.0 * tileCount
    val centerX = floor(x).toInt()
    val centerY = floor(y).toInt()
    val tiles = buildString {
        for (tileY in centerY - 2..centerY + 2) {
            for (tileX in centerX - 2..centerX + 2) {
                val left = (tileX - x) * 256.0
                val top = (tileY - y) * 256.0
                append("<img class='tile' src='https://tile.openstreetmap.org/$zoom/$tileX/$tileY.png' style='left:calc(50% + ${left}px);top:calc(50% + ${top}px)'>")
            }
        }
    }
    return """
        <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
        <style>
        html,body{margin:0;width:100%;height:100%;overflow:hidden;background:#e2e5de;font-family:sans-serif}
        .tile{position:absolute;width:256px;height:256px;max-width:none}
        .pin{position:absolute;left:50%;top:50%;width:22px;height:22px;background:#b42318;border:3px solid white;border-radius:50% 50% 50% 0;transform:translate(-50%,-100%) rotate(-45deg);box-shadow:0 2px 5px #555}
        .pin:after{content:'';position:absolute;width:7px;height:7px;background:white;border-radius:50%;left:7px;top:7px}
        .coords{position:absolute;left:8px;bottom:7px;background:rgba(255,255,255,.9);padding:4px 7px;border-radius:5px;font-size:11px;color:#333}
        .credit{position:absolute;right:5px;bottom:4px;background:rgba(255,255,255,.85);font-size:9px;color:#555;padding:2px}
        </style></head><body>$tiles<div class="pin"></div>
        <div class="coords">Ubicacion de entrega: $latitude, $longitude</div><div class="credit">OpenStreetMap</div>
        </body></html>
    """.trimIndent()
}

@Composable
private fun StatusButtons(order: OrderEntity, vm: AdminViewModel, close: () -> Unit) {
    val next = when (order.status) {
        "NEW" -> listOf("CONFIRMED" to "Confirmar pedido")
        "CONFIRMED" -> listOf("PREPARING" to "Iniciar preparación")
        "PREPARING" -> if (order.fulfillment == "PICKUP") listOf("READY_FOR_PICKUP" to "Listo para recoger") else listOf("OUT_FOR_DELIVERY" to "Salió a domicilio")
        "READY_FOR_PICKUP", "OUT_FOR_DELIVERY" -> listOf("DELIVERED" to "Marcar entregado")
        else -> emptyList()
    }
    next.forEach { (status, label) -> Button(onClick = { vm.status(order.id, status); close() }, modifier = Modifier.fillMaxWidth()) { Text(label) } }
}

private fun money(cents: Long): String = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-CO")).format(cents / 100.0)

private fun catalogMatchesSearch(product: CatalogItem, query: String): Boolean {
    val terms = normalizeCatalogSearch(query).split(' ').filter { it.length >= 2 }
    if (terms.isEmpty()) return true
    val searchable = normalizeCatalogSearch((listOf(product.name) + product.aliases).joinToString(" "))
    val words = searchable.split(' ').filter(String::isNotBlank)
    return terms.all { term ->
        term in searchable || words.any { word ->
            val allowedDistance = if (term.length >= 7) 2 else 1
            kotlin.math.abs(word.length - term.length) <= allowedDistance &&
                catalogEditDistance(word, term) <= allowedDistance
        }
    }
}

private fun normalizeCatalogSearch(value: String): String = Normalizer
    .normalize(value.lowercase(Locale.forLanguageTag("es-CO")), Normalizer.Form.NFD)
    .replace(Regex("\\p{Mn}+"), "")
    .replace(Regex("[^a-z0-9]+"), " ")
    .trim()

private fun catalogEditDistance(left: String, right: String): Int {
    if (left == right) return 0
    var previous = IntArray(right.length + 1) { it }
    left.forEachIndexed { leftIndex, leftChar ->
        val current = IntArray(right.length + 1)
        current[0] = leftIndex + 1
        right.forEachIndexed { rightIndex, rightChar ->
            current[rightIndex + 1] = minOf(
                current[rightIndex] + 1,
                previous[rightIndex + 1] + 1,
                previous[rightIndex] + if (leftChar == rightChar) 0 else 1,
            )
        }
        previous = current
    }
    return previous[right.length]
}
private fun OrderEntity.hasPendingPrice() = lines().any { it.productCode == "CUSTOM" && it.unitPriceCents == 0L }
private fun String.isPhoneNumber() = matches(Regex("^\\+?[1-9]\\d{7,14}$"))
private fun paymentLabel(value: String) = when (value) { "PENDING" -> "Pendiente"; "APPROVED" -> "Aprobado"; "REJECTED" -> "Rechazado"; else -> "Efectivo" }
private fun statusLabel(value: String) = when (value) {
    "NEW" -> "Nuevo"; "CONFIRMED" -> "Confirmado"; "PREPARING" -> "Preparando"; "READY_FOR_PICKUP" -> "Listo"; "OUT_FOR_DELIVERY" -> "En domicilio"; "DELIVERED" -> "Entregado"; "CANCELLED" -> "Cancelado"; else -> value
}
