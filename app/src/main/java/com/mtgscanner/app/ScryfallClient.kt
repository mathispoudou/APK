package com.mtgscanner.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object ScryfallClient {

    suspend fun searchCards(query: String): List<CardEntity> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return@withContext emptyList()

        // 1. Priorité au français (lang:fr)
        val frResults = fetchFromScryfall("$trimmed lang:fr")
        if (frResults.isNotEmpty()) return@withContext frResults

        // 2. Repli en anglais si la carte n'existe pas en VF
        fetchFromScryfall(trimmed)
    }

    private fun fetchFromScryfall(rawQuery: String): List<CardEntity> {
        return try {
            val encoded = URLEncoder.encode(rawQuery, "UTF-8")
            val url = URL("https://api.scryfall.com/cards/search?q=$encoded&unique=prints")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("User-Agent", "MTGScannerNative/1.1")
                setRequestProperty("Accept", "application/json")
            }

            if (conn.responseCode != 200) {
                conn.disconnect()
                return emptyList()
            }

            val response = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val root = JSONObject(response)
            val data = root.optJSONArray("data") ?: return emptyList()
            val list = mutableListOf<CardEntity>()

            val limit = minOf(data.length(), 15)
            for (i in 0 until limit) {
                val obj = data.getJSONObject(i)
                val id = obj.optString("id")
                val printedName = obj.optString("printed_name").ifBlank { obj.optString("name") }
                val manaCost = obj.optString("mana_cost", "")
                val cmc = obj.optDouble("cmc", 0.0)
                val typeLine = obj.optString("printed_type_line").ifBlank { obj.optString("type_line") }
                val rarity = obj.optString("rarity", "common")
                val setCode = obj.optString("set", "").uppercase()
                val collectorNumber = obj.optString("collector_number", "")
                val oracleText = obj.optString("printed_text").ifBlank { obj.optString("oracle_text") }

                val colorsArr = obj.optJSONArray("colors")
                val colors = if (colorsArr != null && colorsArr.length() > 0) {
                    (0 until colorsArr.length()).joinToString(",") { colorsArr.getString(it) }
                } else {
                    "C"
                }

                val power = obj.optString("power", "")
                val toughness = obj.optString("toughness", "")
                val loyalty = obj.optString("loyalty", "")
                val pt = when {
                    power.isNotBlank() && toughness.isNotBlank() -> "$power/$toughness"
                    loyalty.isNotBlank() -> "Loyauté $loyalty"
                    else -> ""
                }

                val pricesObj = obj.optJSONObject("prices")
                val priceEur = pricesObj?.optString("eur")?.toDoubleOrNull()
                    ?: pricesObj?.optString("eur_foil")?.toDoubleOrNull()
                    ?: 0.0

                list.add(
                    CardEntity(
                        id = id,
                        name = printedName,
                        manaCost = manaCost,
                        cmc = cmc,
                        colors = colors,
                        typeLine = typeLine,
                        mainType = extractMainType(obj.optString("type_line")),
                        rarity = rarity,
                        setCode = setCode,
                        collectorNumber = collectorNumber,
                        powerToughness = pt,
                        oracleText = oracleText,
                        priceEur = priceEur,
                        quantity = 1
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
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
