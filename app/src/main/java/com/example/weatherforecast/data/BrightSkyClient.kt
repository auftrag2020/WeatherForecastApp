package com.example.weatherforecast.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Fetches forecasts from Bright Sky (https://brightsky.dev), a free, key-less JSON API
 * for open data from Deutscher Wetterdienst (DWD), Germany's national weather service.
 * Forecasts come from DWD's MOSMIX station forecasts, so coverage is best in Germany.
 */
class BrightSkyClient(private val baseUrl: String = "https://api.brightsky.dev") {

    suspend fun fetchForecast(
        latitude: Double,
        longitude: Double,
        days: Int = 5,
        zone: ZoneId = ZoneId.systemDefault(),
        today: LocalDate = LocalDate.now(zone),
    ): ForecastResult = withContext(Dispatchers.IO) {
        val url = buildUrl(latitude, longitude, today, today.plusDays(days.toLong()), zone)
        val body = get(url)
        BrightSkyParser.parse(body, zone, today, days)
    }

    /** Latest observation from the nearest DWD station. */
    suspend fun fetchCurrent(
        latitude: Double,
        longitude: Double,
        zone: ZoneId = ZoneId.systemDefault(),
    ): CurrentWeather = withContext(Dispatchers.IO) {
        val tz = URLEncoder.encode(zone.id, "UTF-8")
        val url = String.format(Locale.US, "%s/current_weather?lat=%.4f&lon=%.4f&tz=%s", baseUrl, latitude, longitude, tz)
        BrightSkyParser.parseCurrent(get(url))
    }

    internal fun buildUrl(lat: Double, lon: Double, from: LocalDate, until: LocalDate, zone: ZoneId): String {
        val tz = URLEncoder.encode(zone.id, "UTF-8")
        return String.format(
            Locale.US,
            "%s/weather?lat=%.4f&lon=%.4f&date=%s&last_date=%s&tz=%s",
            baseUrl, lat, lon, from, until, tz,
        )
    }

    private fun get(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                val detail = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw IOException("Weather service answered HTTP $code ${detail.take(200)}")
            }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
