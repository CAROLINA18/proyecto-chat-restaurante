package co.kevinspizza.server

import kotlin.test.Test
import kotlin.test.assertEquals

class OrderParserTest {
    private val catalog = listOf(
        CatalogItem("1", "Pizza personal", 1_800_000, listOf("pizza personal", "pizzas personales", "personal")),
        CatalogItem("4", "Gaseosa", 500_000, listOf("gaseosa", "gaseosas", "refresco")),
    )

    @Test
    fun `interpreta un pedido escrito naturalmente`() {
        val result = parseOrder("Quiero dos pizzas personales y una gaseosa, por favor", catalog)

        assertEquals(listOf(2, 1), result.map { it.quantity })
        assertEquals(listOf("Pizza personal", "Gaseosa"), result.map { it.name })
    }

    @Test
    fun `tolera errores ortograficos cuando sabor y tamano son claros`() {
        val pizzaCatalog = listOf(
            CatalogItem("HW21", "Pizza hawaiana - 4 porciones (21 cm)", 1_500_000, listOf("pizza pequena hawaiana")),
            CatalogItem("HW35", "Pizza hawaiana - 6 a 8 porciones (35 cm)", 3_500_000, listOf("pizza mediana hawaiana")),
            CatalogItem("HW40", "Pizza hawaiana - 8 a 10 porciones (40 cm)", 4_500_000, listOf("pizza grande hawaiana")),
        )

        val result = parseOrder("Quiero dos pizas hawallanas medianas, por favor", pizzaCatalog)

        assertEquals(1, result.size)
        assertEquals("HW35", result.single().productCode)
        assertEquals(2, result.single().quantity)
    }

    @Test
    fun `no adivina el producto cuando el tamano es ambiguo`() {
        val pizzaCatalog = listOf(
            CatalogItem("HW21", "Pizza hawaiana - 4 porciones (21 cm)", 1_500_000, listOf("pizza pequena hawaiana")),
            CatalogItem("HW35", "Pizza hawaiana - 6 a 8 porciones (35 cm)", 3_500_000, listOf("pizza mediana hawaiana")),
            CatalogItem("HW40", "Pizza hawaiana - 8 a 10 porciones (40 cm)", 4_500_000, listOf("pizza grande hawaiana")),
        )

        assertEquals(emptyList(), parseOrder("Quiero una piza hawallana", pizzaCatalog))
    }

    @Test
    fun `detecta que falta el tamano para pedir aclaracion`() {
        val pizzaCatalog = listOf(
            CatalogItem("HW21", "Pizza hawaiana - 4 porciones (21 cm)", 1_500_000),
            CatalogItem("HW35", "Pizza hawaiana - 6 a 8 porciones (35 cm)", 3_500_000),
            CatalogItem("HW40", "Pizza hawaiana - 8 a 10 porciones (40 cm)", 4_500_000),
            CatalogItem("NP21", "Pizza napolitana - 4 porciones (21 cm)", 1_500_000),
        )

        val hint = incompleteOrderHint("Quiero una piza hawallana", pizzaCatalog)

        assertEquals("hawaiana", hint.flavor)
        assertEquals(null, hint.size)
    }

    @Test
    fun `adicion de jamon sin tilde pide tamano y luego reconoce el producto`() {
        val pizzaCatalog = listOf(
            CatalogItem("JQ21", "Pizza jam\u00f3n y queso - 4 porciones (21 cm)", 1_500_000, listOf("pizza pequena de jamon y queso")),
            CatalogItem("JQ35", "Pizza jam\u00f3n y queso - 6 a 8 porciones (35 cm)", 3_500_000, listOf("pizza mediana de jamon y queso")),
            CatalogItem("JQ40", "Pizza jam\u00f3n y queso - 8 a 10 porciones (40 cm)", 4_500_000, listOf("pizza grande de jamon y queso")),
        )

        val original = "quiero adicionar una pizza de jamon"
        val hint = incompleteOrderHint(original, pizzaCatalog)
        val completed = parseOrder("${extractOrderQuantity(original)} pizza ${hint.flavor} 6 8 porciones 35 cm", pizzaCatalog)

        assertEquals("jam\u00f3n y queso", hint.flavor)
        assertEquals(null, hint.size)
        assertEquals("JQ35", completed.single().productCode)
    }

    @Test
    fun `entiende una adicion escrita sin seleccionar el numero uno`() {
        assertEquals(true, looksLikeAdditionalItemRequest("quiero agregar otra pizza"))
    }

    @Test
    fun `registra mitad hawaiana mitad tres carnes como una sola pizza`() {
        val mixedCatalog = listOf(
            CatalogItem("HW21", "Pizza hawaiana - 4 porciones (21 cm)", 1_500_000),
            CatalogItem("HW35", "Pizza hawaiana - 6 a 8 porciones (35 cm)", 3_500_000),
            CatalogItem("HW40", "Pizza hawaiana - 8 a 10 porciones (40 cm)", 4_500_000),
            CatalogItem("TC21", "Pizza tres carnes - 4 porciones (21 cm)", 1_500_000),
            CatalogItem("TC35", "Pizza tres carnes - 6 a 8 porciones (35 cm)", 3_500_000),
            CatalogItem("TC40", "Pizza tres carnes - 8 a 10 porciones (40 cm)", 4_500_000),
        )

        val result = parseOrder("quiero dos pizzas medianas mitad hawaiana y mitad tres carnes", mixedCatalog)

        assertEquals(1, result.size)
        assertEquals(2, result.single().quantity)
        assertEquals(3_500_000, result.single().unitPriceCents)
        assertEquals(true, result.single().name.contains("mitad hawaiana"))
        assertEquals(true, result.single().name.contains("mitad tres carnes"))
    }

    @Test
    fun `pizza de dos sabores sin tamano solicita aclaracion`() {
        val mixedCatalog = listOf(
            CatalogItem("HW35", "Pizza hawaiana - 6 a 8 porciones (35 cm)", 3_500_000),
            CatalogItem("TC35", "Pizza tres carnes - 6 a 8 porciones (35 cm)", 3_500_000),
        )

        val hint = halfAndHalfHint("mitad hawaiana y mitad tres carnes", mixedCatalog)

        assertEquals(listOf("hawaiana", "tres carnes"), hint.flavors)
        assertEquals(null, hint.size)
    }

}
