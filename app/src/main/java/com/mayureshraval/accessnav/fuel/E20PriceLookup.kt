package com.mayureshraval.accessnav.fuel

import android.content.Context
import android.location.Geocoder
import android.location.Location
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale

/** Best-effort city pump-price lookup. Normal retail petrol in India is E20. */
object E20PriceLookup {
    data class Price(val city: String, val rupeesPerLitre: Double, val sourceDate: String?)

    @Suppress("DEPRECATION")
    fun fetch(context: Context, latitude: Double, longitude: Double): Price? {
        val city = try {
            Geocoder(context, Locale.getDefault()).getFromLocation(latitude, longitude, 1)
                ?.firstOrNull()?.locality
                ?.takeIf { it.isNotBlank() }
                ?: Geocoder(context, Locale.getDefault()).getFromLocation(latitude, longitude, 1)
                    ?.firstOrNull()?.subAdminArea?.takeIf { it.isNotBlank() }
                ?: return null
        } catch (_: Exception) { return null }

        val slug = city.trim().lowercase(Locale.US)
            .replace("&", "and")
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
        if (slug.isBlank()) return null

        return try {
            val connection = (URL("https://www.goodreturns.in/petrol-price-in-$slug.html").openConnection() as HttpURLConnection).apply {
                connectTimeout = 7_000
                readTimeout = 7_000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) AccessNav/1.0")
                setRequestProperty("Accept", "text/html")
            }
            val html = connection.inputStream.bufferedReader().use { it.readText() }
            connection.disconnect()
            val price = Regex("Today's petrol price in\\s+[^<]{1,80}?\\s+stands at\\s*₹\\s*([0-9]+(?:\\.[0-9]{1,2})?)\\s*per litre", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
                ?: Regex("₹\\s*([0-9]{2,3}\\.[0-9]{2})\\s*/\\s*Ltr", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
                ?: return null
            if (price !in 50.0..250.0) return null
            val dateMatch = Regex("(\\d{1,2})(?:st|nd|rd|th),?\\s+(Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:tember)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?),?\\s+(20\\d{2})", RegexOption.IGNORE_CASE)
                .find(html)
            val date = dateMatch?.let {
                runCatching {
                    val parsed = SimpleDateFormat("d MMMM yyyy", Locale.US).parse("${it.groupValues[1]} ${it.groupValues[2]} ${it.groupValues[3]}")
                    parsed?.let { d -> SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(d) }
                }.getOrNull()
            }
            Price(city, price, date)
        } catch (_: Exception) { null }
    }
}
