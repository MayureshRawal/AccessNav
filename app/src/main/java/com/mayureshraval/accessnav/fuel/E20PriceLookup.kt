package com.mayureshraval.accessnav.fuel

import android.content.Context
import android.location.Geocoder
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Looks up the posted regular-petrol pump price for the rider's reverse-geocoded city.
 * E20 is the regular retail petrol blend; it is not a separate surcharge or fixed national rate.
 */
object E20PriceLookup {
    data class Price(
        val city: String,
        val rupeesPerLitre: Double,
        val sourceDate: String?,
        val source: String,
    )

    private data class SourcePrice(val value: Double, val date: String?, val source: String)

    @Suppress("DEPRECATION")
    fun fetch(context: Context, latitude: Double, longitude: Double): Price? {
        val addresses = try {
            Geocoder(context, Locale.getDefault()).getFromLocation(latitude, longitude, 1)
                ?.firstOrNull() ?: return null
        } catch (_: Exception) { return null }

        // A locality may be a neighbourhood (e.g. Waghbil). Try the containing city/district too.
        val cityCandidates = listOfNotNull(
            addresses.locality,
            addresses.subAdminArea,
            addresses.subLocality,
        ).map { it.trim() }
            .filter { it.isNotBlank() && !it.equals("Maharashtra", true) }
            .distinctBy { slug(it) }
        if (cityCandidates.isEmpty()) return null

        for (city in cityCandidates) {
            val key = slug(city)
            if (key.isBlank()) continue
            val results = listOf(
                fetchSource(
                    "https://www.hindustantimes.com/fuel-prices/petrol-city-$key",
                    "Hindustan Times",
                ),
                fetchSource(
                    "https://www.livemint.com/fuel-prices/petrol-city-$key",
                    "Mint",
                ),
            ).filterNotNull()

            if (results.isEmpty()) continue
            // Prefer HT when both pages are available; accept the corroborating value when close.
            val primary = results.firstOrNull { it.source == "Hindustan Times" } ?: results.first()
            val corroborating = results.firstOrNull { it.source != primary.source }
            // If two live city pages disagree materially, do not display a guessed pump rate.
            if (corroborating != null && kotlin.math.abs(primary.value - corroborating.value) > 0.75) {
                continue
            }
            val chosen = primary
            // Thane's posted regular-petrol rate is above ₹111/L; reject stale/bad
            // low values there. Do not apply that floor to other cities nationwide.
            val minExpected = if (city.contains("thane", ignoreCase = true)) 111.0 else 50.0
            if (chosen.value !in minExpected..250.0) continue
            return Price(city, chosen.value, chosen.date, chosen.source)
        }
        return null
    }

    private fun slug(city: String): String = city.lowercase(Locale.US)
        .replace("&", "and")
        .replace(Regex("[^a-z0-9]+"), "-")
        .trim('-')

    private fun fetchSource(url: String, source: String): SourcePrice? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 8_000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
                setRequestProperty("Accept", "text/html,application/xhtml+xml")
                setRequestProperty("Accept-Language", "en-IN,en;q=0.9")
                setRequestProperty("Cache-Control", "no-cache")
            }
            if (connection.responseCode !in 200..299) return null
            val html = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            parsePrice(html, source)
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun parsePrice(html: String, source: String): SourcePrice? {
        val normalized = html
            .replace("&#8377;", "₹", ignoreCase = true)
            .replace("&#x20b9;", "₹", ignoreCase = true)
            .replace("&nbsp;", " ")
            .replace("\\u20b9", "₹")
        // Strip markup first: publishers often put the rupee sign and value in separate spans.
        val plain = normalized.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ")
        val pricePatterns = listOf(
            Regex("(?is)CURRENT\\s+petrol\\s+PRICE.{0,5000}?(?:₹|Rs\\.?\\s*)([0-9]{2,3}(?:\\.[0-9]{2})?)"),
            Regex("(?is)current.{0,160}petrol.{0,160}price.{0,5000}?([0-9]{2,3}\\.[0-9]{2})"),
            Regex("(?is)PETROL\\s*\\(₹/L\\).{0,500}?([0-9]{2,3}\\.[0-9]{2})"),
        )
        var parsedValue: Double? = null
        for (pattern in pricePatterns) {
            parsedValue = pattern.find(plain)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
            if (parsedValue != null) break
        }
        val value = parsedValue?.takeIf { it in 50.0..250.0 } ?: return null

        val datePattern = Regex(
            "(?i)(January|February|March|April|May|June|July|August|September|October|November|December)\\s+(\\d{1,2}),?\\s+(20\\d{2})",
        )
        val date = datePattern.find(plain)?.let { match ->
            runCatching {
                val parsed = SimpleDateFormat("MMMM d yyyy", Locale.US).parse(
                    "${match.groupValues[1]} ${match.groupValues[2]} ${match.groupValues[3]}",
                )
                parsed?.let { SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(it) }
            }.getOrNull()
        }
        return SourcePrice(value, date, source)
    }
}
