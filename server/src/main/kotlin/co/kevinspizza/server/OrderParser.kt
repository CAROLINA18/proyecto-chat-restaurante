package co.kevinspizza.server

import java.text.Normalizer

internal fun parseOrder(text: String, catalog: List<CatalogItem>): List<OrderLine> {
    val mixed = halfAndHalfHint(text, catalog)
    if (mixed.intent) {
        if (mixed.flavors.size < 2 || mixed.size == null) return emptyList()
        val products = mixed.flavors.take(2).mapNotNull { flavor -> catalogProductFor(flavor, mixed.size, catalog) }
        if (products.size != 2) return emptyList()
        val sizeLabel = when {
            mixed.size.contains("21") -> "4 porciones (21 cm)"
            mixed.size.contains("35") -> "6 a 8 porciones (35 cm)"
            else -> "8 a 10 porciones (40 cm)"
        }
        return listOf(
            OrderLine(
                productCode = "MIX-${products[0].code}-${products[1].code}",
                name = "Pizza mitad ${mixed.flavors[0]} / mitad ${mixed.flavors[1]} - $sizeLabel",
                quantity = extractOrderQuantity(text),
                unitPriceCents = products.maxOf(CatalogItem::priceCents),
            ),
        )
    }
    val normalizedText = normalizeOrderText(text)
    val writtenQuantities = mapOf(
        "un" to 1, "uno" to 1, "una" to 1,
        "dos" to 2, "tres" to 3, "cuatro" to 4, "cinco" to 5,
        "seis" to 6, "siete" to 7, "ocho" to 8, "nueve" to 9, "diez" to 10,
    )
    val exactMatches = catalog.mapNotNull { product ->
        val aliases = (product.aliases + product.name)
            .map(::normalizeOrderText)
            .distinct()
            .sortedByDescending(String::length)
        val match = aliases.firstNotNullOfOrNull { alias ->
            val quantity = "(\\d+|un|uno|una|dos|tres|cuatro|cinco|seis|siete|ocho|nueve|diez)"
            Regex("(?:^|\\b)(?:$quantity\\s+)?${Regex.escape(alias)}(?:\\b|$)").find(normalizedText)
        } ?: return@mapNotNull null
        val writtenQuantity = match.groupValues.getOrNull(1).orEmpty()
        val quantity = (writtenQuantity.toIntOrNull() ?: writtenQuantities[writtenQuantity] ?: 1).coerceIn(1, 20)
        OrderLine(product.code, product.name, quantity, product.priceCents)
    }
    if (exactMatches.isNotEmpty()) return exactMatches

    val textTokens = normalizedText.split(' ').filter(String::isNotBlank)
    val fuzzyCandidates = catalog.mapNotNull { product ->
        val best = (product.aliases + product.name)
            .mapNotNull { fuzzyAliasMatch(normalizeOrderText(it), textTokens) }
            .maxByOrNull(FuzzyAliasMatch::score)
            ?: return@mapNotNull null
        FuzzyProductMatch(product, best)
    }

    return fuzzyCandidates
        .groupBy { productFamily(it.product) }
        .mapNotNull { (_, familyMatches) ->
            val ranked = familyMatches.sortedByDescending { it.match.score }
            val winner = ranked.firstOrNull() ?: return@mapNotNull null
            val secondScore = ranked.getOrNull(1)?.match?.score ?: 0.0
            if (winner.match.score < 0.78 || winner.match.score - secondScore < 0.07) return@mapNotNull null
            OrderLine(
                productCode = winner.product.code,
                name = winner.product.name,
                quantity = fuzzyQuantity(textTokens, winner.match.positions, writtenQuantities),
                unitPriceCents = winner.product.priceCents,
            )
        }
}

private data class FuzzyAliasMatch(val score: Double, val positions: List<Int>)
private data class FuzzyProductMatch(val product: CatalogItem, val match: FuzzyAliasMatch)

private val ignoredProductWords = setOf(
    "pizza", "pizzas", "piza", "pizas", "de", "del", "la", "el", "para", "porciones", "porcion", "cm", "a", "y",
)

private fun fuzzyAliasMatch(alias: String, textTokens: List<String>): FuzzyAliasMatch? {
    val aliasTokens = alias.split(' ').filter { it.isNotBlank() && it !in ignoredProductWords }
    if (aliasTokens.size < 2) return null
    val available = textTokens.indices.toMutableSet()
    val similarities = mutableListOf<Double>()
    val positions = mutableListOf<Int>()
    for (aliasToken in aliasTokens) {
        val best = available
            .map { index -> index to tokenSimilarity(aliasToken, textTokens[index]) }
            .maxByOrNull { it.second }
            ?: return null
        val minimum = if (aliasToken.all(Char::isDigit) || aliasToken.length <= 3) 1.0 else 0.66
        if (best.second < minimum) return null
        available.remove(best.first)
        positions += best.first
        similarities += best.second
    }
    return FuzzyAliasMatch(similarities.average(), positions.sorted())
}

private fun fuzzyQuantity(
    textTokens: List<String>,
    matchedPositions: List<Int>,
    writtenQuantities: Map<String, Int>,
): Int {
    val firstProductToken = matchedPositions.minOrNull() ?: return 1
    val start = (firstProductToken - 4).coerceAtLeast(0)
    for (index in firstProductToken - 1 downTo start) {
        val token = textTokens[index]
        val value = token.toIntOrNull() ?: writtenQuantities[token]
        if (value != null && value !in setOf(4, 6, 8, 10, 21, 35, 40)) return value.coerceIn(1, 20)
    }
    return 1
}

private fun productFamily(product: CatalogItem): String = product.name
    .replace(Regex("\\s+-\\s+.*$"), "")
    .replace(Regex("\\s+\\d+.*$"), "")
    .trim()

private fun tokenSimilarity(left: String, right: String): Double {
    if (left == right) return 1.0
    if (left.all(Char::isDigit) || right.all(Char::isDigit)) return 0.0
    val distance = levenshtein(left, right)
    return 1.0 - distance.toDouble() / maxOf(left.length, right.length)
}

private fun levenshtein(left: String, right: String): Int {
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

internal data class IncompleteOrderHint(val flavor: String?, val size: String?)
internal data class HalfAndHalfHint(val intent: Boolean, val flavors: List<String>, val size: String?)

internal fun halfAndHalfHint(text: String, catalog: List<CatalogItem>): HalfAndHalfHint {
    val normalized = normalizeOrderText(text)
    val intent = "mitad" in normalized || "dos sabores" in normalized || "2 sabores" in normalized
    if (!intent) return HalfAndHalfHint(false, emptyList(), null)
    val tokens = normalized.split(' ').filter(String::isNotBlank)
    val flavors = catalog.mapNotNull { product ->
        Regex("^Pizza (.+?)\\s+-", RegexOption.IGNORE_CASE).find(product.name)?.groupValues?.get(1)
    }.distinct()
    val detected = flavors
        .map { flavor -> flavor to phraseTokenScore(normalizeOrderText(flavor), tokens) }
        .filter { it.second >= 0.70 }
        .sortedByDescending { it.second }
        .map { it.first }
        .take(2)
    return HalfAndHalfHint(true, detected, detectPizzaSize(normalized))
}

internal fun incompleteOrderHint(text: String, catalog: List<CatalogItem>): IncompleteOrderHint {
    val normalized = normalizeOrderText(text)
    val tokens = normalized.split(' ').filter(String::isNotBlank)
    val flavors = catalog.mapNotNull { product ->
        Regex("^Pizza (.+?)\\s+-", RegexOption.IGNORE_CASE).find(product.name)?.groupValues?.get(1)
    }.distinct()
    val rankedFlavors = flavors.map { flavor ->
        flavor to phraseTokenScore(normalizeOrderText(flavor), tokens)
    }.sortedByDescending { it.second }
    val flavor = rankedFlavors.firstOrNull()?.takeIf { best ->
        best.second >= 0.70 && best.second - (rankedFlavors.getOrNull(1)?.second ?: 0.0) >= 0.10
    }?.first
    val size = detectPizzaSize(normalized)
    return IncompleteOrderHint(flavor, size)
}

private fun detectPizzaSize(normalized: String): String? = when {
        Regex("\\b(21|4\\s+porciones?|pequenas?|pequenos?)\\b").containsMatchIn(normalized) -> "4 porciones 21 cm"
        Regex("\\b(35|6\\s+8|medianas?|medianos?)\\b").containsMatchIn(normalized) -> "6 8 porciones 35 cm"
        Regex("\\b(40|8\\s+10|grandes?|familiares?)\\b").containsMatchIn(normalized) -> "8 10 porciones 40 cm"
        else -> null
    }

private fun catalogProductFor(flavor: String, size: String, catalog: List<CatalogItem>): CatalogItem? {
    val normalizedFlavor = normalizeOrderText(flavor)
    val sizeNumber = when {
        size.contains("21") -> "21"
        size.contains("35") -> "35"
        else -> "40"
    }
    return catalog.firstOrNull { product ->
        val match = Regex("^Pizza (.+?)\\s+-", RegexOption.IGNORE_CASE).find(product.name)
        val productFlavor = match?.groupValues?.get(1)?.let(::normalizeOrderText)
        productFlavor == normalizedFlavor && Regex("\\b$sizeNumber\\b").containsMatchIn(normalizeOrderText(product.name))
    }
}

internal fun extractOrderQuantity(text: String): Int {
    val normalized = normalizeOrderText(text)
    val written = mapOf(
        "un" to 1, "uno" to 1, "una" to 1, "dos" to 2, "tres" to 3, "cuatro" to 4,
        "cinco" to 5, "seis" to 6, "siete" to 7, "ocho" to 8, "nueve" to 9, "diez" to 10,
    )
    val value = Regex("\\b(\\d+|un|uno|una|dos|tres|cuatro|cinco|seis|siete|ocho|nueve|diez)\\s+(?:pizzas?|pizas?)\\b")
        .find(normalized)
        ?.groupValues
        ?.getOrNull(1)
        ?: return 1
    return (value.toIntOrNull() ?: written[value] ?: 1).coerceIn(1, 20)
}

private fun phraseTokenScore(phrase: String, textTokens: List<String>): Double {
    val phraseTokens = phrase.split(' ').filter { it.isNotBlank() && it !in ignoredProductWords }
    if (phraseTokens.isEmpty()) return 0.0
    val available = textTokens.indices.toMutableSet()
    val similarities = phraseTokens.map { expected ->
        val best = available.map { index -> index to tokenSimilarity(expected, textTokens[index]) }.maxByOrNull { it.second }
            ?: return@map 0.0
        available.remove(best.first)
        best.second
    }
    val average = similarities.average()
    val strongest = similarities.maxOrNull() ?: 0.0
    return if (strongest >= 0.88) maxOf(average, strongest * 0.82) else average
}

private fun normalizeOrderText(value: String): String = Normalizer.normalize(value.lowercase(), Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "")
    .replace(Regex("[^a-z0-9 ]"), " ")
    .replace(Regex("\\s+"), " ")
    .trim()
