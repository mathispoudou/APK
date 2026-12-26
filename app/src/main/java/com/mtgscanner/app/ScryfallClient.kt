package com.mtgscanner.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

object ScryfallClient {

    private val priceCache = ConcurrentHashMap<String, Double>()

    suspend fun searchCards(query: String): List<CardEntity> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return@withContext emptyList()

        val frResults = fetchFromScryfall("$trimmed lang:fr")
        val baseList = if (frResults.isNotEmpty()) frResults else fetchFromScryfall(trimmed)

        baseList.map { card ->
            if (card.priceEur > 0.0 || card.name.isBlank()) {
                card
            } else {
                val fallbackPrice = fetchFallbackPriceByName(card.name)
                if (fallbackPrice > 0.0) card.copy(priceEur = fallbackPrice) else card
            }
        }
    }

    private fun fetchFallbackPriceByName(name: String): Double {
        val key = name.lowercase()
        priceCache[key]?.let { return it }

        return try {
            val encoded = URLEncoder.encode(name, "UTF-8")
            val url = URL("https://api.scryfall.com/cards/named?fuzzy=$encoded")
            val obj = fetchJsonObject(url) ?: return 0.0
            val price = extractPriceEur(obj.optJSONObject("prices"))
            priceCache[key] = price
            price
        } catch (_: Exception) {
            0.0
        }
    }

    private fun fetchJsonObject(url: URL): JSONObject? {
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("User-Agent", "MTGScannerNative/2.2")
            setRequestProperty("Accept", "application/json")
        }
        return try {
            if (conn.responseCode != 200) return null
            val response = conn.inputStream.bufferedReader().use { it.readText() }
            JSONObject(response)
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchFromScryfall(rawQuery: String): List<CardEntity> {
        return try {
            val encoded = URLEncoder.encode(rawQuery, "UTF-8")
            val url = URL("https://api.scryfall.com/cards/search?q=$encoded&unique=prints")
            val root = fetchJsonObject(url) ?: return emptyList()
            val data = root.optJSONArray("data") ?: return emptyList()
            val list = mutableListOf<CardEntity>()

            val now = System.currentTimeMillis()
            val limit = minOf(data.length(), 15)
            for (i in 0 until limit) {
                val obj = data.getJSONObject(i)
                val id = obj.optString("id")
                val englishName = cleanJsonString(obj.optString("name"))
                val printedName = cleanJsonString(obj.optString("printed_name"))
                    .ifBlank { englishName }
                val manaCost = cleanJsonString(obj.optString("mana_cost"))
                val cmc = obj.optDouble("cmc", 0.0)
                val englishTypeLine = cleanJsonString(obj.optString("type_line"))
                val typeLine = cleanJsonString(obj.optString("printed_type_line"))
                    .ifBlank { englishTypeLine }
                val rarity = cleanJsonString(obj.optString("rarity")).ifBlank { "common" }
                val setCode = cleanJsonString(obj.optString("set")).uppercase()
                val collectorNumber = cleanJsonString(obj.optString("collector_number"))
                val oracleText = cleanJsonString(obj.optString("printed_text"))
                    .ifBlank { cleanJsonString(obj.optString("oracle_text")) }

                val colorsArr = obj.optJSONArray("colors")
                val colors = if (colorsArr != null && colorsArr.length() > 0) {
                    (0 until colorsArr.length()).joinToString(",") { colorsArr.getString(it) }
                } else {
                    "C"
                }

                val power = cleanJsonString(obj.optString("power"))
                val toughness = cleanJsonString(obj.optString("toughness"))
                val loyalty = cleanJsonString(obj.optString("loyalty"))
                val pt = when {
                    power.isNotBlank() && toughness.isNotBlank() -> "$power/$toughness"
                    loyalty.isNotBlank() -> "Loyauté $loyalty"
                    else -> ""
                }

                val imageUrl = extractImageUrl(obj)
                val directPrice = extractPriceEur(obj.optJSONObject("prices"))
                val priceEur = if (directPrice > 0.0) {
                    directPrice
                } else if (englishName.isNotBlank()) {
                    fetchFallbackPriceByName(englishName)
                } else {
                    0.0
                }

                list.add(
                    CardEntity(
                        id = id,
                        name = printedName,
                        manaCost = manaCost,
                        cmc = cmc,
                        colors = colors,
                        typeLine = typeLine,
                        mainType = extractMainType(englishTypeLine),
                        rarity = rarity,
                        setCode = setCode,
                        collectorNumber = collectorNumber,
                        powerToughness = pt,
                        oracleText = oracleText,
                        priceEur = priceEur,
                        imageUrl = imageUrl,
                        addedAt = now + i,
                        quantity = 1
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun cleanJsonString(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.equals("null", ignoreCase = true)) "" else trimmed
    }

    private fun extractImageUrl(obj: JSONObject): String {
        val directUris = obj.optJSONObject("image_uris")
        val direct = cleanJsonString(directUris?.optString("normal").orEmpty())
            .ifBlank { cleanJsonString(directUris?.optString("large").orEmpty()) }
        if (direct.isNotBlank()) return direct

        val faces = obj.optJSONArray("card_faces")
        if (faces != null && faces.length() > 0) {
            val faceUris = faces.getJSONObject(0).optJSONObject("image_uris")
            return cleanJsonString(faceUris?.optString("normal").orEmpty())
                .ifBlank { cleanJsonString(faceUris?.optString("large").orEmpty()) }
        }
        return ""
    }

    private fun extractPriceEur(pricesObj: JSONObject?): Double {
        if (pricesObj == null) return 0.0
        val eur = cleanJsonString(pricesObj.optString("eur")).replace(",", ".").toDoubleOrNull()
        if (eur != null && eur > 0.0) return eur

        val eurFoil = cleanJsonString(pricesObj.optString("eur_foil")).replace(",", ".").toDoubleOrNull()
        if (eurFoil != null && eurFoil > 0.0) return eurFoil

        val usd = cleanJsonString(pricesObj.optString("usd")).replace(",", ".").toDoubleOrNull()
        if (usd != null && usd > 0.0) return usd * 0.92

        val usdFoil = cleanJsonString(pricesObj.optString("usd_foil")).replace(",", ".").toDoubleOrNull()
        if (usdFoil != null && usdFoil > 0.0) return usdFoil * 0.92

        return 0.0
    }

    private fun extractMainType(englishTypeLine: String): String {
        return when {
            englishTypeLine.contains("Creature", true) -> "Créature"
            englishTypeLine.contains("Instant", true) -> "Éphémère"
            englishTypeLine.contains("Sorcery", true) -> "Rituel"
            englishTypeLine.contains("Enchantment", true) -> "Enchantement"
            englishTypeLine.contains("Artifact", true) -> "Artefact"
            englishTypeLine.contains("Planeswalker", true) -> "Planeswalker"
            englishTypeLine.contains("Land", true) -> "Terrain"
            else -> "Autre"
        }
    }
}
