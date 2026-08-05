package co.kevinspizza.server

import java.text.NumberFormat
import java.util.Locale

class OrderBot(
    private val config: AppConfig,
    private val database: Database,
    private val whatsapp: WhatsAppClient,
    private val push: PushNotifier,
) {
    private val currency = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-CO"))

    fun receive(webhook: WhatsAppWebhook) {
        webhook.entry.flatMap { it.changes }.forEach { change ->
            val customerName = change.value.contacts.firstOrNull()?.profile?.name ?: "Cliente WhatsApp"
            change.value.messages.forEach { message ->
                if (database.markMessageReceived(message.id)) handle(message, customerName)
            }
        }
    }

    fun startQuotedPayment(order: Order) {
        val conversation = Conversation(
            phone = order.customerPhone,
            step = "PAYMENT",
            draft = DraftOrder(
                existingOrderId = order.id,
                customerName = order.customerName,
                recipientName = order.recipientName,
                contactPhone = order.contactPhone,
                customerMessages = order.customerMessages,
                lines = order.lines,
                fulfillment = order.fulfillment,
                neighborhood = order.neighborhood,
                address = order.address,
                latitude = order.latitude,
                longitude = order.longitude,
                deliveryFeeCents = order.deliveryFeeCents,
            ),
        )
        database.saveConversation(conversation)
        whatsapp.sendText(
            order.customerPhone,
            "¡Hola, ${firstName(order.customerName)}! 😊 Ya revisamos tu solicitud.\n\n" +
                "*Productos:* ${money(order.subtotalCents)}\n" +
                (if (order.fulfillment == "DELIVERY") "*Domicilio:* ${money(order.deliveryFeeCents)}\n" else "") +
                "*Total:* ${money(order.totalCents)}\n\n" +
                "Elige cómo deseas pagar:",
        )
        askPayment(conversation)
    }

    fun askCustomer(order: Order, message: String): Boolean {
        val current = database.conversation(order.customerPhone)
        val sameChat = current?.step in setOf("ADMIN_CHAT", "ADMIN_REPLY") && current?.draft?.existingOrderId == order.id
        val sameActiveOrder = current?.step == "ACTIVE_ORDER" && current.draft.existingOrderId == order.id
        if (current != null && !sameChat && !sameActiveOrder) return false
        val previous = current
        if (!sameChat) {
            database.saveConversation(
                Conversation(
                    phone = order.customerPhone,
                    step = "ADMIN_CHAT",
                    draft = DraftOrder(existingOrderId = order.id, customerName = order.customerName),
                ),
            )
        }
        return runCatching {
            whatsapp.sendText(
                order.customerPhone,
                "💬 *Mensaje de ${config.botSettings.businessName}:*\n\n$message\n\nResponde directamente a este mensaje.",
            )
            database.addChatMessage(order.id, "ADMIN", message)
        }.onFailure {
            if (previous == null) database.clearConversation(order.customerPhone) else database.saveConversation(previous)
        }.isSuccess
    }

    fun closeCustomerChat(order: Order) {
        val current = database.conversation(order.customerPhone)
        if (current?.step in setOf("ADMIN_CHAT", "ADMIN_REPLY") && current?.draft?.existingOrderId == order.id) {
            if (order.status in setOf("DELIVERED", "CANCELLED")) database.clearConversation(order.customerPhone)
            else database.saveConversation(activeOrderConversation(order))
        }
    }

    fun closeOrderConversation(order: Order) {
        val current = database.conversation(order.customerPhone)
        if (current?.draft?.existingOrderId == order.id) database.clearConversation(order.customerPhone)
    }

    fun notifySellerAddedItems(order: Order, added: List<OrderLine>) {
        whatsapp.sendText(
            order.customerPhone,
            "El vendedor adiciono productos a tu pedido *#${order.publicCode}*:\n\n" +
                itemsSummary(added) +
                "\n*Nuevo total:* ${money(order.totalCents)}\n\nRevisa el chat si necesitas confirmar algun detalle del pago.",
        )
    }

    private fun handle(message: WebhookMessage, customerName: String) {
        val sender = message.from ?: message.fromUserId ?: return
        val acceptedTypes = setOf("text", "interactive", "image", "location")
        if (message.type !in acceptedTypes) {
            System.err.println("WhatsApp entrante ignorado: tipo=${message.type}, remitente=${maskedWhatsAppId(sender)}, id=${message.id}")
            return
        }
        val customerText = message.text?.body
            ?: message.interactive?.button_reply?.title
            ?: message.interactive?.list_reply?.title
        val text = message.text?.body?.trim()
            ?: message.interactive?.button_reply?.id
            ?: message.interactive?.list_reply?.id
        if (!text.isNullOrBlank() && !database.businessOpen()) {
            whatsapp.sendText(
                sender,
                "¡Hola, ${firstName(customerName)}! 👋 Gracias por escribir a *${config.botSettings.businessName}*.\n\n" +
                    "${config.businessHours.closedMessage}\n\n" +
                    "🕐 *Horario de atención:*\n${config.businessHours.displayText}\n\n" +
                    "Escríbenos dentro de este horario y con gusto tomaremos tu pedido 🍕",
            )
            return
        }
        val activeOrder = database.activeOrder(sender)
        var current = database.conversation(sender)
        if (activeOrder != null && (current == null || current.draft.existingOrderId != activeOrder.id)) {
            current = activeOrderConversation(activeOrder)
            database.saveConversation(current)
        }
        if (activeOrder != null && current?.step == "ACTIVE_ORDER") {
            receiveActiveOrder(current, text, customerText)
            return
        }
        if (text.equals("cancelar", true) || text.equals("stop", true)) {
            database.clearConversation(sender)
            whatsapp.sendText(sender, "Pedido cancelado. Cuando quieras comenzar nuevamente, escribe HOLA.")
            return
        }
        if (current == null && text.isNullOrBlank()) {
            System.err.println("WhatsApp entrante ignorado: no inicia pedido, tipo=${message.type}, remitente=${maskedWhatsAppId(sender)}, id=${message.id}")
            return
        }
        if (current == null) {
            val conversation = Conversation(
                sender,
                "ITEMS",
                DraftOrder(
                    customerName = customerName,
                    contactPhone = message.from
                        ?.takeIf(::isWhatsAppPhoneNumber)
                        ?.let { "+${it.removePrefix("+")}" },
                ),
            )
            database.saveConversation(conversation)
            sendWelcome(conversation)
            return
        }

        when (current.step) {
            "ITEMS" -> receiveItems(current, text, customerText)
            "CLARIFY_SIZE", "CLARIFY_FLAVOR", "CLARIFY_ORDER" -> receiveOrderClarification(current, text, customerText)
            "CLARIFY_HALF_SIZE", "CLARIFY_HALF_FLAVORS" -> receiveHalfOrderClarification(current, text, customerText)
            "FULFILLMENT" -> receiveFulfillment(current, text)
            "DELIVERY_NAME" -> receiveDeliveryName(current, text)
            "DELIVERY_PHONE" -> receiveDeliveryPhone(current, text)
            "NEIGHBORHOOD" -> receiveNeighborhood(current, text)
            "ADDRESS" -> receiveAddress(current, text)
            "LOCATION" -> receiveLocation(current, message)
            "PAYMENT" -> receivePayment(current, text)
            "CASH_CHANGE" -> receiveCashChange(current, text)
            "CASH_AMOUNT" -> receiveCashAmount(current, text)
            "RECEIPT" -> receiveReceipt(current, message)
            "ADMIN_CHAT", "ADMIN_REPLY" -> receiveAdminReply(current, customerText)
            "ACTIVE_ORDER" -> receiveActiveOrder(current, text, customerText)
            "ACTIVE_ORDER_ACTION" -> receiveActiveChoice(current, text)
            "ACTIVE_ORDER_ADD" -> receiveActiveAddition(current, customerText ?: text)
            "ACTIVE_ADD_CLARIFY_SIZE", "ACTIVE_ADD_CLARIFY_FLAVOR", "ACTIVE_ADD_CLARIFY_ORDER" ->
                receiveActiveAdditionClarification(current, customerText ?: text)
            "ACTIVE_ADD_CLARIFY_HALF_SIZE", "ACTIVE_ADD_CLARIFY_HALF_FLAVORS" ->
                receiveActiveAdditionClarification(current, customerText ?: text)
            "ACTIVE_ORDER_QUESTION" -> receiveActiveQuestion(current, customerText ?: text)
            else -> database.clearConversation(sender)
        }
    }

    private fun activeOrderConversation(order: Order) = Conversation(
        phone = order.customerPhone,
        step = "ACTIVE_ORDER",
        draft = DraftOrder(existingOrderId = order.id, customerName = order.customerName),
    )

    private fun receiveActiveOrder(conversation: Conversation, text: String?, originalText: String?) {
        val order = conversation.draft.existingOrderId?.let(database::order) ?: return
        val message = originalText?.trim()?.takeIf { it.isNotBlank() } ?: text?.trim().orEmpty()
        if (message.isBlank()) return
        database.saveConversation(
            conversation.copy(
                step = "ACTIVE_ORDER_ACTION",
                draft = conversation.draft.copy(pendingActiveMessage = message),
            ),
        )
        whatsapp.sendText(
            conversation.phone,
            "Tu pedido *#${order.publicCode}* sigue activo. Que deseas hacer?\n\n" +
                "*1.* Adicionar productos al pedido\n" +
                "*2.* Hacer una pregunta al vendedor\n\n" +
                "Responde con *1* o *2*.",
        )
    }

    private fun receiveActiveChoice(conversation: Conversation, text: String?) {
        val order = conversation.draft.existingOrderId?.let(database::order) ?: return
        when (text?.trim()?.lowercase()) {
            "1", "adicionar", "agregar", "producto", "productos" -> {
                if (order.status == "OUT_FOR_DELIVERY") {
                    database.saveConversation(activeOrderConversation(order))
                    whatsapp.sendText(
                        conversation.phone,
                        "El pedido *#${order.publicCode}* ya salio para entrega y no permite adicionar productos. " +
                            "Puedes escribir otro mensaje y elegir la opcion *2* para consultar al vendedor.",
                    )
                    return
                }
                val pending = conversation.draft.pendingActiveMessage.orEmpty()
                if (pending.isUsefulActiveMessage() && !looksLikeCustomerQuestion(pending)) {
                    processActiveAddition(conversation, pending)
                } else {
                    database.saveConversation(conversation.copy(step = "ACTIVE_ORDER_ADD"))
                    whatsapp.sendText(
                        conversation.phone,
                        "Escribe los productos que deseas adicionar, incluyendo sabor, tamano y cantidad.",
                    )
                }
            }
            "2", "pregunta", "preguntar", "vendedor" -> {
                val pending = conversation.draft.pendingActiveMessage.orEmpty()
                if (pending.isUsefulActiveMessage()) receiveActiveQuestion(conversation, pending)
                else {
                    database.saveConversation(conversation.copy(step = "ACTIVE_ORDER_QUESTION"))
                    whatsapp.sendText(conversation.phone, "Escribe la pregunta completa para el vendedor.")
                }
            }
            else -> {
                val answer = text?.trim().orEmpty()
                val hint = incompleteOrderHint(answer, config.catalog)
                when {
                    looksLikeCustomerQuestion(answer) -> receiveActiveQuestion(conversation, answer)
                    parseOrder(answer, config.catalog).isNotEmpty() || hint.flavor != null || hint.size != null ||
                        looksLikeAdditionalItemRequest(answer) -> processActiveAddition(conversation, answer)
                    else -> whatsapp.sendText(
                        conversation.phone,
                        "Responde *1* para adicionar productos o *2* para preguntarle al vendedor. " +
                            "Tambien puedes escribir directamente el producto que deseas adicionar.",
                    )
                }
            }
        }
    }

    private fun receiveActiveAddition(conversation: Conversation, text: String?) {
        if (text?.trim() == "2") {
            database.saveConversation(conversation.copy(step = "ACTIVE_ORDER_QUESTION"))
            whatsapp.sendText(conversation.phone, "Escribe la pregunta completa para el vendedor.")
            return
        }
        processActiveAddition(conversation, text.orEmpty())
    }

    private fun processActiveAddition(conversation: Conversation, rawText: String) {
        val order = conversation.draft.existingOrderId?.let(database::order) ?: return
        if (order.status == "OUT_FOR_DELIVERY") {
            database.saveConversation(activeOrderConversation(order))
            whatsapp.sendText(conversation.phone, "El pedido ya salio para entrega y no permite adicionar productos.")
            return
        }
        val requested = rawText.trim()
        val parsed = parseOrder(requested, config.catalog)
        if (parsed.isNotEmpty()) {
            addActiveItems(conversation, order, parsed)
            return
        }
        val mixed = halfAndHalfHint(requested, config.catalog)
        if (mixed.intent) {
            val nextStep = if (mixed.flavors.size >= 2) "ACTIVE_ADD_CLARIFY_HALF_SIZE" else "ACTIVE_ADD_CLARIFY_HALF_FLAVORS"
            database.saveConversation(
                conversation.copy(
                    step = nextStep,
                    draft = conversation.draft.copy(
                        pendingActiveMessage = requested,
                        clarificationFlavors = mixed.flavors,
                        clarificationSize = mixed.size,
                    ),
                ),
            )
            if (nextStep == "ACTIVE_ADD_CLARIFY_HALF_SIZE") askMixedPizzaSize(conversation.phone)
            else whatsapp.sendText(
                conversation.phone,
                "Escribe los dos sabores que deseas combinar; por ejemplo: _mitad hawaiana y mitad tres carnes_.",
            )
            return
        }
        val hint = incompleteOrderHint(requested, config.catalog)
        val nextStep = when {
            hint.flavor != null -> "ACTIVE_ADD_CLARIFY_SIZE"
            hint.size != null -> "ACTIVE_ADD_CLARIFY_FLAVOR"
            else -> "ACTIVE_ADD_CLARIFY_ORDER"
        }
        database.saveConversation(
            conversation.copy(
                step = nextStep,
                draft = conversation.draft.copy(
                    pendingActiveMessage = requested,
                    clarificationFlavor = hint.flavor,
                    clarificationSize = hint.size,
                ),
            ),
        )
        when (nextStep) {
            "ACTIVE_ADD_CLARIFY_SIZE" -> whatsapp.sendText(
                conversation.phone,
                "Entendi que deseas pizza *${hint.flavor}*. Que tamano prefieres?\n\n" +
                    "*1.* 4 porciones (21 cm) - ${money(1_500_000)}\n" +
                    "*2.* 6 a 8 porciones (35 cm) - ${money(3_500_000)}\n" +
                    "*3.* 8 a 10 porciones (40 cm) - ${money(4_500_000)}",
            )
            "ACTIVE_ADD_CLARIFY_FLAVOR" -> whatsapp.sendText(
                conversation.phone,
                "Ya tengo el tamano *${friendlySize(hint.size)}*. Que sabor deseas?\n\n${availableFlavors()}",
            )
            else -> whatsapp.sendText(
                conversation.phone,
                "Para adicionar el producto necesito sabor, tamano y cantidad. Ejemplo: _2 pizzas hawaianas medianas_.",
            )
        }
    }

    private fun receiveActiveAdditionClarification(conversation: Conversation, text: String?) {
        val order = conversation.draft.existingOrderId?.let(database::order) ?: return
        if (order.status == "OUT_FOR_DELIVERY") {
            database.saveConversation(activeOrderConversation(order))
            whatsapp.sendText(conversation.phone, "El pedido ya salio para entrega y no permite adicionar productos.")
            return
        }
        val answer = text?.trim().orEmpty()
        if (answer.isBlank()) {
            whatsapp.sendText(conversation.phone, "Escribe la informacion que falta para adicionar el producto.")
            return
        }
        val original = conversation.draft.pendingActiveMessage.orEmpty()
        val sizeAnswer = when (answer.lowercase()) {
            "1" -> "4 porciones 21 cm"
            "2" -> "6 8 porciones 35 cm"
            "3" -> "8 10 porciones 40 cm"
            else -> answer
        }
        val candidate = when (conversation.step) {
            "ACTIVE_ADD_CLARIFY_SIZE" ->
                "${extractOrderQuantity(original)} pizza ${conversation.draft.clarificationFlavor.orEmpty()} $sizeAnswer"
            "ACTIVE_ADD_CLARIFY_FLAVOR" ->
                "${extractOrderQuantity(original)} pizza $answer ${conversation.draft.clarificationSize.orEmpty()}"
            "ACTIVE_ADD_CLARIFY_HALF_SIZE" -> "$original $sizeAnswer"
            "ACTIVE_ADD_CLARIFY_HALF_FLAVORS" -> "$original $answer"
            else -> "$original $answer"
        }
        val parsed = parseOrder(candidate, config.catalog)
        if (parsed.isNotEmpty()) {
            addActiveItems(conversation, order, parsed)
        } else {
            database.saveConversation(conversation.copy(step = "ACTIVE_ORDER_ADD"))
            whatsapp.sendText(
                conversation.phone,
                "Aun falta informacion. Escribe nuevamente sabor, tamano y cantidad; por ejemplo: _1 pizza jamon y queso mediana_.",
            )
        }
    }

    private fun addActiveItems(conversation: Conversation, order: Order, parsed: List<OrderLine>) {
        val latest = database.order(order.id) ?: return
        if (latest.status == "OUT_FOR_DELIVERY") {
            database.saveConversation(activeOrderConversation(latest))
            whatsapp.sendText(conversation.phone, "El pedido ya salio para entrega y no permite adicionar productos.")
            return
        }
        val updated = database.addOrderLines(order.id, parsed) ?: return
        database.saveConversation(activeOrderConversation(updated))
        push.additionalItems(updated, parsed)
        whatsapp.sendText(
            conversation.phone,
            "Productos adicionados al pedido *#${order.publicCode}*:\n\n" + itemsSummary(parsed) +
                "\n*Nuevo total:* ${money(updated.totalCents)}\n\nEl vendedor confirmara el ajuste del pago.",
        )
    }

    private fun receiveActiveQuestion(conversation: Conversation, text: String?) {
        val order = conversation.draft.existingOrderId?.let(database::order) ?: return
        val question = text?.trim().orEmpty()
        if (question.isBlank()) {
            whatsapp.sendText(conversation.phone, "Escribe la pregunta completa para el vendedor.")
            return
        }
        database.addChatMessage(order.id, "CUSTOMER", question)
        database.saveConversation(activeOrderConversation(order))
        push.customerReply(order, question)
        whatsapp.sendText(
            conversation.phone,
            "Tu pregunta fue enviada al vendedor del pedido *#${order.publicCode}*. Te respondera por este WhatsApp.",
        )
    }

    private fun String.isUsefulActiveMessage(): Boolean {
        val normalized = trim().lowercase()
        return normalized !in setOf("hola", "buenas", "buenos dias", "1", "2", "menu") && length >= 3
    }

    private fun receiveActiveOrderLegacy(conversation: Conversation, text: String?, originalText: String?) {
        val orderId = conversation.draft.existingOrderId ?: return
        val order = database.order(orderId)
        if (order == null || order.status in setOf("DELIVERED", "CANCELLED")) {
            database.clearConversation(conversation.phone)
            whatsapp.sendText(conversation.phone, "Tu pedido anterior ya finalizÃ³. Escribe cualquier mensaje para comenzar uno nuevo ðŸ˜Š")
            return
        }
        val message = originalText?.trim()?.takeIf { it.isNotBlank() } ?: text?.trim().orEmpty()
        if (message.isBlank()) {
            whatsapp.sendText(conversation.phone, "Escribe tu pregunta o los productos adicionales que deseas agregar, por favor.")
            return
        }
        if (message.lowercase() in setOf("hola", "buenas", "buenos dias", "buenos dÃ­as", "1")) {
            whatsapp.sendText(
                conversation.phone,
                "Escribe tu pregunta completa y la enviaremos al vendedor del pedido *#${order.publicCode}*.",
            )
            return
        }
        if (message.lowercase() in setOf("menu", "menÃº")) {
            config.menuFile?.let { menu ->
                runCatching { whatsapp.sendMedia(conversation.phone, menu, config.botSettings.menuCaption) }
            }
            whatsapp.sendText(
                conversation.phone,
                "Tu pedido *#${order.publicCode}* sigue activo. Si deseas agregar algo, escribe el producto, tamaÃ±o y cantidad.",
            )
            return
        }
        val parsed = parseOrder(message, config.catalog)
        if (parsed.isNotEmpty() && !looksLikeCustomerQuestion(message)) {
            if (order.status == "OUT_FOR_DELIVERY") {
                database.addChatMessage(order.id, "CUSTOMER", message)
                push.customerReply(order, message)
                whatsapp.sendText(
                    conversation.phone,
                    "Tu pedido *#${order.publicCode}* ya saliÃ³ para entrega y no puedo agregar productos. " +
                        "EnviÃ© tu mensaje al vendedor para que pueda ayudarte.",
                )
                return
            }
            val updated = database.addOrderLines(order.id, parsed) ?: return
            push.customerReply(updated, "AgregÃ³: ${parsed.joinToString { "${it.quantity}Ã— ${it.name}" }}")
            whatsapp.sendText(
                conversation.phone,
                "âœ… AgreguÃ© estos productos a tu pedido *#${order.publicCode}*:\n\n" +
                    itemsSummary(parsed) +
                    "\n*Nuevo total:* ${money(updated.totalCents)}\n\n" +
                    "El vendedor revisarÃ¡ el cambio y te confirmarÃ¡ cualquier ajuste del pago.",
            )
            return
        }
        database.addChatMessage(order.id, "CUSTOMER", message)
        push.customerReply(order, message)
        whatsapp.sendText(
            conversation.phone,
            "ðŸ’¬ RecibÃ­ tu mensaje sobre el pedido *#${order.publicCode}*. El vendedor podrÃ¡ verlo y responderte por este WhatsApp.",
        )
    }

    private fun sendWelcome(conversation: Conversation) {
        val settings = config.botSettings
        whatsapp.sendText(
            conversation.phone,
            "¡Hola, ${firstName(conversation.draft.customerName)}! 👋\n" +
                "Bienvenido a *${settings.businessName}*. ${settings.welcomeMessage}\n\n" +
                "📍 ${settings.businessInfo}\n\n" +
                "Aquí tienes nuestro menú. Revísalo y dime qué te gustaría pedir.",
        )
        val menuSent = config.menuFile?.let { menu ->
            runCatching { whatsapp.sendMedia(conversation.phone, menu, settings.menuCaption) }
                .onFailure { System.err.println("No se pudo enviar el menú adjunto: ${it.message}") }
                .isSuccess
        } ?: false
        whatsapp.sendText(conversation.phone, if (menuSent) orderingInstructions() else menuText())
    }

    private fun orderingInstructions() =
        "Escribe tu pedido normalmente, como hablarías con una persona. Por ejemplo:\n" +
            "_*Quiero dos pizzas hawaianas medianas, por favor*_\n\n" +
            "Escribe *MENU* para verlo nuevamente o *CANCELAR* para cancelar."

    private fun menuText(): String = buildString {
        appendLine("🍕 *${config.botSettings.businessName} - MENÚ*")
        config.catalog.forEach { appendLine("• ${it.name} - ${money(it.priceCents)}") }
        appendLine()
        append(orderingInstructions())
    }

    private fun receiveItems(conversation: Conversation, text: String?, originalText: String?) {
        if (text.isNullOrBlank()) {
            whatsapp.sendText(
                conversation.phone,
                "Escríbeme qué deseas pedir. Por ejemplo: _*quiero una pizza de jamón y queso*_ 😊",
            )
            return
        }
        val orderText = originalText?.takeIf { it.isNotBlank() } ?: text
        val recognized = parseOrder(text, config.catalog)
        if (recognized.isNotEmpty()) {
            acceptItems(conversation, recognized, orderText, priced = true)
            return
        }
        val mixed = halfAndHalfHint(text, config.catalog)
        if (mixed.intent) {
            val nextStep = if (mixed.flavors.size >= 2) "CLARIFY_HALF_SIZE" else "CLARIFY_HALF_FLAVORS"
            database.saveConversation(
                conversation.copy(
                    step = nextStep,
                    draft = conversation.draft.copy(
                        customerMessages = listOf(orderText),
                        clarificationFlavors = mixed.flavors,
                        clarificationSize = mixed.size,
                    ),
                ),
            )
            if (nextStep == "CLARIFY_HALF_SIZE") askMixedPizzaSize(conversation.phone)
            else whatsapp.sendText(
                conversation.phone,
                "Entendi que deseas una pizza de dos sabores. Escribe los dos sabores; por ejemplo: _mitad hawaiana y mitad tres carnes_.",
            )
            return
        }
        val hint = incompleteOrderHint(text, config.catalog)
        if (hint.flavor != null && hint.size != null) {
            val canonical = parseOrder("pizza ${hint.flavor} ${hint.size}", config.catalog)
            if (canonical.isNotEmpty()) {
                acceptItems(conversation, canonical, orderText, priced = true)
                return
            }
        }
        val nextStep = when {
            hint.flavor != null -> "CLARIFY_SIZE"
            hint.size != null -> "CLARIFY_FLAVOR"
            else -> "CLARIFY_ORDER"
        }
        val updated = conversation.copy(
            step = nextStep,
            draft = conversation.draft.copy(
                customerMessages = listOf(orderText),
                clarificationFlavor = hint.flavor,
                clarificationSize = hint.size,
            ),
        )
        database.saveConversation(updated)
        when (nextStep) {
            "CLARIFY_SIZE" -> whatsapp.sendText(
                conversation.phone,
                "Entendí que deseas pizza *${hint.flavor}* 😊 ¿Qué tamaño prefieres?\n\n" +
                    "*1.* 4 porciones (21 cm) - ${money(1_500_000)}\n" +
                    "*2.* 6 a 8 porciones (35 cm) - ${money(3_500_000)}\n" +
                    "*3.* 8 a 10 porciones (40 cm) - ${money(4_500_000)}",
            )
            "CLARIFY_FLAVOR" -> whatsapp.sendText(
                conversation.phone,
                "Ya tengo el tamaño *${friendlySize(hint.size)}*. ¿Qué sabor deseas?\n\n${availableFlavors()}",
            )
            else -> whatsapp.sendText(
                conversation.phone,
                "Quiero asegurarme de registrar bien tu pedido 😊 Escribe el *sabor*, el *tamaño* y la *cantidad*.\n" +
                    "Ejemplo: _2 pizzas hawaianas medianas_",
            )
        }
    }

    private fun receiveOrderClarification(conversation: Conversation, text: String?, originalText: String?) {
        val answer = originalText?.takeIf { it.isNotBlank() } ?: text?.takeIf { it.isNotBlank() }
        if (answer == null) {
            whatsapp.sendText(conversation.phone, "Escribe la información que falta para poder continuar, por favor.")
            return
        }
        val original = conversation.draft.customerMessages.firstOrNull().orEmpty()
        val sizeFromChoice = when (text?.trim()?.lowercase()) {
            "1" -> "4 porciones 21 cm"
            "2" -> "6 8 porciones 35 cm"
            "3" -> "8 10 porciones 40 cm"
            else -> incompleteOrderHint(answer, config.catalog).size
        }
        val candidate = when (conversation.step) {
            "CLARIFY_SIZE" -> "pizza ${conversation.draft.clarificationFlavor} ${sizeFromChoice ?: answer}"
            "CLARIFY_FLAVOR" -> "pizza $answer ${conversation.draft.clarificationSize}"
            else -> "$original $answer"
        }
        val recognized = parseOrder(candidate, config.catalog)
        val completeText = "$original | Aclaración: $answer"
        if (recognized.isNotEmpty()) {
            acceptItems(conversation, recognized, completeText, priced = true)
        } else {
            acceptItems(
                conversation,
                listOf(OrderLine("CUSTOM", completeText, 1, 0)),
                completeText,
                priced = false,
            )
        }
    }

    private fun receiveHalfOrderClarification(conversation: Conversation, text: String?, originalText: String?) {
        val answer = originalText?.trim()?.takeIf { it.isNotBlank() } ?: text?.trim().orEmpty()
        if (answer.isBlank()) return
        val original = conversation.draft.customerMessages.firstOrNull().orEmpty()
        val sizeAnswer = when (text?.trim()?.lowercase()) {
            "1" -> "4 porciones 21 cm"
            "2" -> "6 8 porciones 35 cm"
            "3" -> "8 10 porciones 40 cm"
            else -> answer
        }
        val candidate = if (conversation.step == "CLARIFY_HALF_SIZE") "$original $sizeAnswer" else "$original $answer"
        val recognized = parseOrder(candidate, config.catalog)
        if (recognized.isNotEmpty()) acceptItems(conversation, recognized, "$original | Aclaracion: $answer", priced = true)
        else {
            val hint = halfAndHalfHint(candidate, config.catalog)
            if (hint.flavors.size >= 2 && hint.size == null) askMixedPizzaSize(conversation.phone)
            else whatsapp.sendText(
                conversation.phone,
                "Necesito los dos sabores y el tamano. Ejemplo: _mitad hawaiana, mitad tres carnes, mediana_.",
            )
        }
    }

    private fun askMixedPizzaSize(phone: String) = whatsapp.sendText(
        phone,
        "Que tamano deseas para la pizza de dos sabores?\n\n" +
            "*1.* 4 porciones (21 cm) - ${money(1_500_000)}\n" +
            "*2.* 6 a 8 porciones (35 cm) - ${money(3_500_000)}\n" +
            "*3.* 8 a 10 porciones (40 cm) - ${money(4_500_000)}",
    )

    private fun acceptItems(
        conversation: Conversation,
        requested: List<OrderLine>,
        orderText: String,
        priced: Boolean,
    ) {
        val updated = conversation.copy(
            step = "FULFILLMENT",
            draft = conversation.draft.copy(
                lines = requested,
                customerMessages = listOf(orderText),
                clarificationFlavor = null,
                clarificationFlavors = emptyList(),
                clarificationSize = null,
            ),
        )
        database.saveConversation(updated)
        val pricingMessage = if (priced) "*Subtotal:* ${money(subtotal(requested))}\n\n"
        else "Registré tu pedido tal como lo escribiste. El equipo confirmará disponibilidad y precio.\n\n"
        whatsapp.sendText(
            conversation.phone,
            "Excelente elección, ${firstName(conversation.draft.customerName)} 😊\n\n" +
                itemsSummary(requested) +
                "\n$pricingMessage" +
                "¿Cómo deseas recibirlo?\n*1.* Recoger en el sitio\n*2.* Domicilio",
        )
    }

    private fun receiveAdminReply(conversation: Conversation, text: String?) {
        val reply = text?.trim().orEmpty()
        val orderId = conversation.draft.existingOrderId
        if (reply.isBlank() || orderId == null) {
            whatsapp.sendText(conversation.phone, "Escribe tu respuesta en texto para que el vendedor pueda verla, por favor.")
            return
        }
        database.addChatMessage(orderId, "CUSTOMER", reply)
        database.order(orderId)?.let { push.customerReply(it, reply) }
    }

    private fun availableFlavors(): String = config.catalog
        .mapNotNull { Regex("^Pizza (.+?)\\s+-", RegexOption.IGNORE_CASE).find(it.name)?.groupValues?.get(1) }
        .distinct()
        .joinToString("\n") { "• $it" }

    private fun friendlySize(size: String?): String = when {
        size?.contains("21") == true -> "4 porciones (21 cm)"
        size?.contains("35") == true -> "6 a 8 porciones (35 cm)"
        size?.contains("40") == true -> "8 a 10 porciones (40 cm)"
        else -> "indicado"
    }

    private fun receiveFulfillment(conversation: Conversation, text: String?) {
        when (text?.lowercase()) {
            "1", "recoger", "pickup" -> {
                val updated = conversation.copy(
                    step = "PAYMENT",
                    draft = conversation.draft.copy(fulfillment = "PICKUP", address = config.botSettings.pickupAddress),
                )
                database.saveConversation(updated)
                whatsapp.sendText(
                    conversation.phone,
                    "Perfecto 😊 Tu pedido será para recoger en:\n\n" +
                        "📍 *${config.botSettings.pickupAddress}*\n\n" +
                        "Te avisaremos cuando esté listo.",
                )
                continueToPaymentOrFinish(updated)
            }
            "2", "domicilio", "delivery" -> {
                database.saveConversation(conversation.copy(step = "DELIVERY_NAME", draft = conversation.draft.copy(fulfillment = "DELIVERY")))
                whatsapp.sendText(conversation.phone, "Perfecto 🛵 ¿Cuál es el nombre de la persona que recibirá el pedido?")
            }
            else -> whatsapp.sendText(conversation.phone, "Responde *1* para recoger o *2* para domicilio.")
        }
    }

    private fun receiveDeliveryName(conversation: Conversation, text: String?) {
        val name = text?.trim().orEmpty()
        if (name.length < 2) {
            whatsapp.sendText(conversation.phone, "Escribe el nombre de la persona que recibirá el pedido, por favor.")
            return
        }
        val visiblePhone = conversation.draft.contactPhone
        val nextStep = if (visiblePhone == null) "DELIVERY_PHONE" else "NEIGHBORHOOD"
        val updated = conversation.copy(
            step = nextStep,
            draft = conversation.draft.copy(recipientName = name, contactPhone = visiblePhone),
        )
        database.saveConversation(updated)
        if (visiblePhone == null) {
            whatsapp.sendText(
                conversation.phone,
                "WhatsApp mantiene oculto tu número. Escribe un celular de contacto para que el domiciliario pueda llamarte si es necesario 📞\nEjemplo: 3001234567",
            )
        } else askNeighborhood(updated)
    }

    private fun receiveDeliveryPhone(conversation: Conversation, text: String?) {
        val digits = text.orEmpty().filter(Char::isDigit)
        val normalized = when {
            digits.length == 10 && digits.startsWith("3") -> "57$digits"
            digits.length in 10..15 -> digits
            else -> null
        }
        if (normalized == null) {
            whatsapp.sendText(conversation.phone, "El número no parece válido. Escríbelo con 10 dígitos, por ejemplo: 3001234567 📞")
            return
        }
        val updated = conversation.copy(step = "NEIGHBORHOOD", draft = conversation.draft.copy(contactPhone = "+$normalized"))
        database.saveConversation(updated)
        askNeighborhood(updated)
    }

    private fun askNeighborhood(conversation: Conversation) = whatsapp.sendText(conversation.phone, buildString {
        appendLine("Gracias. ¿En qué barrio estás?")
        appendLine("Estas son nuestras tarifas de domicilio:")
        config.deliveryZones.forEach { appendLine("• ${it.neighborhood}: ${money(it.feeCents)}") }
        append("Escribe únicamente el nombre del barrio.")
    })

    private fun receiveNeighborhood(conversation: Conversation, text: String?) {
        val zone = config.deliveryZones.firstOrNull { it.neighborhood.equals(text?.trim(), true) }
        if (zone == null) {
            whatsapp.sendText(conversation.phone, "Ese barrio no está configurado. Escribe uno de esta lista:\n${config.deliveryZones.joinToString("\n") { "• ${it.neighborhood}" }}")
            return
        }
        database.saveConversation(conversation.copy(step = "ADDRESS", draft = conversation.draft.copy(neighborhood = zone.neighborhood, deliveryFeeCents = zone.feeCents)))
        whatsapp.sendText(conversation.phone, "Ahora escribe la dirección completa 🏠\nIncluye número de casa o apartamento, torre, conjunto y una referencia si es necesaria.")
    }

    private fun receiveAddress(conversation: Conversation, text: String?) {
        if (text.isNullOrBlank() || text.length < 5) {
            whatsapp.sendText(conversation.phone, "Necesito una dirección un poco más completa para realizar la entrega.")
            return
        }
        database.saveConversation(conversation.copy(step = "LOCATION", draft = conversation.draft.copy(address = text)))
        whatsapp.sendText(
            conversation.phone,
            "Para confirmar el lugar de entrega, comparte tu ubicación GPS 📍\n" +
                "Toca 📎 → *Ubicación* → *Enviar ubicación actual*.",
        )
    }

    private fun receiveLocation(conversation: Conversation, message: WebhookMessage) {
        val location = message.location
        if (location == null) {
            whatsapp.sendText(conversation.phone, "No recibí una ubicación. Usa el botón de ubicación de WhatsApp 📍")
            return
        }
        val updated = conversation.copy(
            step = "PAYMENT",
            draft = conversation.draft.copy(latitude = location.latitude, longitude = location.longitude),
        )
        database.saveConversation(updated)
        whatsapp.sendText(
            conversation.phone,
            "Excelente 👍 Ya tengo tu dirección y ubicación.\n\n" + orderSummary(updated.draft),
        )
        continueToPaymentOrFinish(updated)
    }

    private fun askPayment(conversation: Conversation) = whatsapp.sendText(
        conversation.phone,
        "*Métodos de pago disponibles:*\n\n*1.* Efectivo 💵\n*2.* Nequi 📱\n\nResponde con el número de tu elección.",
    )

    private fun continueToPaymentOrFinish(conversation: Conversation) {
        if (hasPendingPrice(conversation.draft.lines)) {
            finish(conversation.copy(draft = conversation.draft.copy(paymentMethod = "TO_CONFIRM")), null)
        } else {
            askPayment(conversation)
        }
    }

    private fun receivePayment(conversation: Conversation, text: String?) {
        when (text?.lowercase()) {
            "1", "efectivo", "cash" -> {
                val updated = conversation.copy(
                    step = "CASH_CHANGE",
                    draft = conversation.draft.copy(
                        paymentMethod = "CASH",
                        cashNeedsChange = null,
                        cashPaymentAmountCents = null,
                    ),
                )
                database.saveConversation(updated)
                whatsapp.sendText(
                    conversation.phone,
                    "Perfecto, pagarás en efectivo 💵\n\n¿Necesitas que llevemos devuelta? Responde *SÍ* o *NO*.",
                )
            }
            "2", "nequi" -> {
                val updated = conversation.copy(step = "RECEIPT", draft = conversation.draft.copy(paymentMethod = "NEQUI"))
                database.saveConversation(updated)
                val settings = config.botSettings
                val account = buildString {
                    if (settings.nequiNumber.isNotBlank()) appendLine("*Número Nequi:* ${settings.nequiNumber}")
                    if (settings.nequiHolder.isNotBlank()) append("*Titular:* ${settings.nequiHolder}")
                }.trim()
                whatsapp.sendText(
                    conversation.phone,
                    "Perfecto, ${firstName(conversation.draft.customerName)} 😊\n\n" +
                        "Realiza la transferencia por *${money(total(conversation.draft))}*." +
                        if (account.isBlank()) "\nLuego envía la foto del comprobante 📸" else "\n$account\n\nLuego envía la foto del comprobante 📸",
                )
            }
            else -> askPayment(conversation)
        }
    }

    private fun receiveCashChange(conversation: Conversation, text: String?) {
        when (text?.trim()?.lowercase()) {
            "si", "sí", "s", "yes" -> {
                val updated = conversation.copy(
                    step = "CASH_AMOUNT",
                    draft = conversation.draft.copy(cashNeedsChange = true),
                )
                database.saveConversation(updated)
                whatsapp.sendText(
                    conversation.phone,
                    "Claro 😊 El total es *${money(total(conversation.draft))}*.\n\n¿Con qué valor vas a pagar? Por ejemplo: *50000* o *50 mil*.",
                )
            }
            "no", "n", "exacto", "sin devuelta", "no necesito" -> finish(
                conversation.copy(
                    draft = conversation.draft.copy(
                        paymentMethod = "CASH",
                        cashNeedsChange = false,
                        cashPaymentAmountCents = null,
                    ),
                ),
                null,
            )
            else -> whatsapp.sendText(conversation.phone, "¿Necesitas devuelta? Responde únicamente *SÍ* o *NO*, por favor.")
        }
    }

    private fun receiveCashAmount(conversation: Conversation, text: String?) {
        val amountCents = parseCashAmount(text)
        val totalCents = total(conversation.draft)
        if (amountCents == null || amountCents < totalCents) {
            whatsapp.sendText(
                conversation.phone,
                "Escribe un valor igual o mayor al total de *${money(totalCents)}*. Por ejemplo: *50000* o *50 mil*.",
            )
            return
        }
        val updated = conversation.copy(
            draft = conversation.draft.copy(
                paymentMethod = "CASH",
                cashNeedsChange = amountCents > totalCents,
                cashPaymentAmountCents = amountCents,
            ),
        )
        val change = amountCents - totalCents
        whatsapp.sendText(
            conversation.phone,
            if (change > 0) "Listo 👍 Registré que pagarás con *${money(amountCents)}* y necesitas *${money(change)}* de devuelta."
            else "Listo 👍 Registré que pagarás el valor exacto de *${money(amountCents)}*.",
        )
        finish(updated, null)
    }

    private fun receiveReceipt(conversation: Conversation, message: WebhookMessage) {
        val mediaId = message.image?.id
        if (mediaId == null) {
            whatsapp.sendText(conversation.phone, "Necesito que envíes el comprobante como una imagen 📸")
            return
        }
        val relative = "receipts/${message.id.replace(Regex("[^A-Za-z0-9_-]"), "_")}.jpg"
        if (!whatsapp.downloadMedia(mediaId, config.dataDirectory.resolve(relative))) {
            whatsapp.sendText(conversation.phone, "No pude descargar la imagen. Intenta enviarla nuevamente.")
            return
        }
        finish(conversation, relative)
    }

    private fun finish(conversation: Conversation, receiptPath: String?) {
        val isNewOrder = conversation.draft.existingOrderId == null
        val order = conversation.draft.existingOrderId?.let { id ->
            database.finalizeQuotedOrder(
                id,
                conversation.draft.paymentMethod ?: "CASH",
                receiptPath,
                conversation.draft.cashNeedsChange,
                conversation.draft.cashPaymentAmountCents,
            )
        } ?: database.createOrder(conversation.phone, conversation.draft, receiptPath)
        checkNotNull(order) { "No se encontró el pedido cotizado" }
        if (isNewOrder) {
            if (hasPendingPrice(order.lines)) push.priceToConfirm(order) else push.newOrder(order)
        }
        database.saveConversation(activeOrderConversation(order))
        val paymentMessage = when (order.paymentMethod) {
            "NEQUI" -> "Recibimos tu comprobante y un miembro del equipo verificará el pago."
            "TO_CONFIRM" -> "El equipo confirmará la disponibilidad, el valor y la forma de pago contigo."
            else -> when {
                order.cashNeedsChange == true && order.cashPaymentAmountCents != null ->
                    "El pago será en efectivo con ${money(order.cashPaymentAmountCents)}; llevaremos ${money(order.cashPaymentAmountCents - order.totalCents)} de devuelta."
                order.cashNeedsChange == false -> "El pago se realizará en efectivo y no necesita devuelta."
                else -> "El pago se realizará en efectivo."
            }
        }
        val totals = if (hasPendingPrice(order.lines)) {
            "\n*Precio:* por confirmar\n"
        } else {
            "\n*Subtotal:* ${money(order.subtotalCents)}\n" +
                "*Domicilio:* ${money(order.deliveryFeeCents)}\n" +
                "*Total:* ${money(order.totalCents)}\n"
        }
        whatsapp.sendText(
            conversation.phone,
            "✅ ¡Gracias, ${firstName(order.customerName)}!\n" +
                "Tu pedido *#${order.publicCode}* fue recibido.\n\n" +
                itemsSummary(order.lines) +
                totals + "\n" +
                "$paymentMessage Te avisaremos por este WhatsApp cuando cambie de estado.",
        )
    }

    private fun orderSummary(draft: DraftOrder): String = if (hasPendingPrice(draft.lines)) {
        "*Resumen de tu pedido:*\n${itemsSummary(draft.lines)}\n*Precio:* por confirmar"
    } else {
        "*Resumen de tu pedido:*\n" + itemsSummary(draft.lines) +
            "\n*Subtotal:* ${money(subtotal(draft.lines))}\n" +
            "*Domicilio:* ${money(draft.deliveryFeeCents)}\n" +
            "*Total:* ${money(total(draft))}"
    }

    private fun itemsSummary(lines: List<OrderLine>) = lines.joinToString("\n") {
        if (it.productCode == "CUSTOM") "• *${it.name}* _(precio por confirmar)_"
        else "• ${it.quantity} x *${it.name}* - ${money(it.quantity * it.unitPriceCents)}"
    }

    private fun hasPendingPrice(lines: List<OrderLine>) = lines.any { it.productCode == "CUSTOM" && it.unitPriceCents == 0L }

    private fun subtotal(lines: List<OrderLine>) = lines.sumOf { it.quantity * it.unitPriceCents }
    private fun total(draft: DraftOrder) = subtotal(draft.lines) + draft.deliveryFeeCents
    private fun parseCashAmount(text: String?): Long? {
        val normalized = text?.trim()?.lowercase().orEmpty()
        if (normalized.isBlank()) return null
        val digits = normalized.filter(Char::isDigit).toLongOrNull() ?: return null
        val pesos = if ("mil" in normalized && digits < 1_000) digits * 1_000 else digits
        return pesos.takeIf { it > 0 }?.times(100)
    }
    private fun firstName(name: String) = name.trim().substringBefore(' ').ifBlank { "cliente" }
    private fun money(cents: Long): String = currency.format(cents / 100.0)
}

internal fun looksLikeCustomerQuestion(text: String): Boolean {
    val normalized = text.trim().lowercase()
    if ('?' in normalized || "Â¿" in normalized) return true
    return listOf(
        "cuanto", "cuÃ¡nto", "precio", "tienen", "hay ", "demora", "donde", "dÃ³nde",
        "puedo", "podrian", "podrÃ­an", "pregunta", "duda", "saber", "como va", "cÃ³mo va", "estado", "a que hora", "a quÃ© hora",
    ).any(normalized::contains)
}

internal fun looksLikeAdditionalItemRequest(text: String): Boolean {
    val normalized = text.trim().lowercase()
    return listOf("agreg", "adicion", "anad", "aÃ±ad", "otra pizza", "otro producto").any(normalized::contains)
}
