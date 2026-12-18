package com.mayureshraval.accessnav.fuel

import android.content.Context
import android.location.Geocoder
import android.util.Log
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Fetches published regular-petrol retail price for the rider's actual city.
 * E20 is the regular petrol blend at the pump, not a separately priced fuel grade.
 */
object E20PriceLookup {
    private const val TAG = "E20PriceLookup"

    data class Price(
        val city: String,
        val rupeesPerLitre: Double,
        val sourceDate: String?,
        val source: String,
    )

    private data class SourcePrice(val value: Double, val date: String?, val source: String)

    @Suppress("DEPRECATION")
    fun fetch(context: Context, latitude: Double, longitude: Double): Price? {
        val address = try {
            Geocoder(context, Locale.getDefault()).getFromLocation(latitude, longitude, 5)
                ?.firstOrNull { !it.locality.isNullOrBlank() || !it.subAdminArea.isNullOrBlank() }
        } catch (error: Exception) {
            Log.w(TAG, "Reverse geocoding failed", error)
            null
        }

        val candidates = linkedSetOf<String>()
        address?.locality?.let(candidates::add)
        address?.subAdminArea?.let(candidates::add)
        address?.subLocality?.let(candidates::add)
        address?.featureName?.let { name ->
            if (name.contains("thane", ignoreCase = true)) candidates.add("Thane")
        }
        // Geocoder providers sometimes return only the neighbourhood or district. For this
        // well-defined Thane urban bounding area, use Thane city rather than returning no rate.
        if (latitude in 19.15..19.45 && longitude in 72.85..73.10) candidates.add("Thane")

        val cities = candidates.map { it.trim() }
            .filter { it.isNotBlank() && !it.equals("Maharashtra", true) && !it.equals("India", true) }
            .distinctBy(::slug)
        if (cities.isEmpty()) {
            Log.w(TAG, "No city returned by reverse geocoder for $latitude,$longitude")
            return null
        }

        for (city in cities) {
            val key = slug(city)
            if (key.isBlank()) continue
            val sources = listOf(
                fetchSource("https://www.hindustantimes.com/fuel-prices/petrol-city-$key", "Hindustan Times"),
                fetchSource("https://www.businesstoday.in/fuel-price/petrol-price-in-$key-today", "Business Today"),
                fetchSource("https://www.livemint.com/fuel-prices/petrol-city-$key", "Mint"),
            ).filterNotNull()

            if (sources.isEmpty()) {
                Log.w(TAG, "No published petrol price parsed for $city")
                continue
            }
            // Prefer a two-source consensus instead of rejecting the entire lookup because
            // one publisher is stale. A lone source is still usable but is clearly attributed.
            val consensus = sources.firstOrNull { first ->
                sources.count { kotlin.math.abs(it.value - first.value) <= 0.75 } >= 2
            }
            val primary = consensus ?: sources.firstOrNull { it.source == "Hindustan Times" } ?: sources.first()
            if (consensus == null && sources.size > 1) {
                Log.w(TAG, "No source consensus for $city: " +
                    sources.joinToString { "${it.source}=${it.value}" })
                continue
            }
            val minimum = if (city.contains("thane", ignoreCase = true)) 111.0 else 50.0
            if (primary.value !in minimum..250.0) {
                Log.w(TAG, "Rejected implausible retail price for $city: ${primary.value}")
                continue
            }
            Log.i(TAG, "Using ${primary.source} price for $city: ₹${primary.value}/L (${primary.date ?: "date unavailable"})")
            return Price(city, primary.value, primary.date, primary.source)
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
                connectTimeout = 10_000
                readTimeout = 10_000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
                setRequestProperty("Accept", "text/html,application/xhtml+xml,application/json")
                setRequestProperty("Accept-Language", "en-IN,en;q=0.9")
                setRequestProperty("Referer", "https://www.google.com/")
                setRequestProperty("Cache-Control", "no-cache")
            }
            val status = connection.responseCode
            if (status !in 200..299) {
                Log.w(TAG, "$source returned HTTP $status for $url")
                return null
            }
            val html = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            parsePrice(html, source).also {
                if (it == null) Log.w(TAG, "$source page loaded but price parser found no value: $url")
            }
        } catch (error: Exception) {
            Log.w(TAG, "$source request failed: $url", error)
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun parsePrice(html: String, source: String): SourcePrice? {
        val decoded = html
            .replace("&#8377;", "₹", ignoreCase = true)
            .replace("&#x20b9;", "₹", ignoreCase = true)
            .replace("&nbsp;", " ")
            .replace("\\u20b9", "₹")
            .replace("&amp;", "&")
        val plain = decoded.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ")

        // Publisher page structures differ. Prefer the explicitly labelled current petrol
        // price, then the dedicated PETROL (₹/L) block, never an arbitrary number on the page.
        val labelled = listOf(
            Regex("(?is)CURRENT\\s+petrol\\s+PRICE.{0,1800}?(?:₹|Rs\\.?\\s*)([0-9]{2,3}\\.[0-9]{2})"),
            Regex("(?is)PETROL\\s*\\(₹/L\\).{0,500}?(?:₹|Rs\\.?\\s*)?([0-9]{2,3}\\.[0-9]{2})"),
            Regex("(?is)petrol\\s+price\\s+(?:in|of)\\s+[A-Za-z .-]+.{0,500}?(?:₹|Rs\\.?\\s*)([0-9]{2,3}\\.[0-9]{2})"),
        )
        var value: Double? = null
        for (pattern in labelled) {
            value = pattern.find(plain)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
            if (value != null) break
        }
        // Structured metadata is a fallback only when it clearly names a petrol price.
        if (value == null) {
            val jsonPrice = Regex("""(?is)(?:petrol|fuel)[^{}]{0,180}?["']price["']\s*:\s*["']?([0-9]{2,3}\.[0-9]{2})""")
                .find(decoded)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
            value = jsonPrice
        }
        val valid = value?.takeIf { it in 50.0..250.0 } ?: return null

        val datePattern = Regex("(?i)(January|February|March|April|May|June|July|August|September|October|November|December)\\s+(\\d{1,2}),?\\s+(20\\d{2})")
        val date = datePattern.find(plain)?.let { match ->
            runCatching {
                val parsed = SimpleDateFormat("MMMM d yyyy", Locale.US).parse(
                    "${match.groupValues[1]} ${match.groupValues[2]} ${match.groupValues[3]}",
                )
                parsed?.let { SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(it) }
            }.getOrNull()
        }
        return SourcePrice(valid, date, source)
    }
}
