package com.example.weatherforecast.data

import org.json.JSONObject
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/** Parses Bright Sky `/weather` responses and turns hourly records into daily summaries. */
object BrightSkyParser {

    fun parse(json: String, zone: ZoneId, firstDay: LocalDate, dayCount: Int): ForecastResult {
        val root = JSONObject(json)
        val records = parseHourly(root)
        val sources = root.optJSONArray("sources")
        // Prefer the MOSMIX forecast station; past hours of today come from observation stations.
        val sourceList = (0 until (sources?.length() ?: 0)).mapNotNull { sources?.optJSONObject(it) }
        val stationName = (sourceList.firstOrNull { it.optString("observation_type") == "forecast" } ?: sourceList.firstOrNull())
            ?.optStringOrNull("station_name")
        return ForecastResult(
            days = summarizeDays(records, zone, firstDay, dayCount),
            stationName = stationName,
        )
    }

    /** Parses a `/current_weather` response. */
    fun parseCurrent(json: String): CurrentWeather {
        val root = JSONObject(json)
        val w = root.getJSONObject("weather")
        val sources = root.optJSONArray("sources")
        val sourceId = w.optLong("source_id")
        val station = (0 until (sources?.length() ?: 0)).mapNotNull { sources?.optJSONObject(it) }
            .let { list -> list.firstOrNull { it.optLong("id") == sourceId } ?: list.firstOrNull() }
            ?.optStringOrNull("station_name")
        return CurrentWeather(
            timestamp = OffsetDateTime.parse(w.getString("timestamp")),
            temperatureC = w.optDoubleOrNull("temperature"),
            precipitationState = w.optStringOrNull("condition"),
            icon = w.optStringOrNull("icon"),
            precipitationLastHourMm = w.optDoubleOrNull("precipitation_60"),
            windSpeedKmh = w.optDoubleOrNull("wind_speed_10"),
            stationName = station,
        )
    }

    fun parseHourly(root: JSONObject): List<HourlyRecord> {
        val weather = root.optJSONArray("weather") ?: return emptyList()
        return (0 until weather.length()).mapNotNull { i ->
            val item = weather.optJSONObject(i) ?: return@mapNotNull null
            val ts = item.optStringOrNull("timestamp") ?: return@mapNotNull null
            HourlyRecord(
                timestamp = OffsetDateTime.parse(ts),
                temperatureC = item.optDoubleOrNull("temperature"),
                precipitationMm = item.optDoubleOrNull("precipitation"),
                precipitationProbability = item.optDoubleOrNull("precipitation_probability")?.toInt(),
                windSpeedKmh = item.optDoubleOrNull("wind_speed"),
                icon = item.optStringOrNull("icon"),
            )
        }
    }

    fun summarizeDays(
        records: List<HourlyRecord>,
        zone: ZoneId,
        firstDay: LocalDate,
        dayCount: Int,
    ): List<DailyForecast> {
        val byDay = records.groupBy { it.timestamp.atZoneSameInstant(zone).toLocalDate() }
        return (0 until dayCount).mapNotNull { offset ->
            val date = firstDay.plusDays(offset.toLong())
            val hours = byDay[date].orEmpty()
            if (hours.isEmpty()) return@mapNotNull null
            val temps = hours.mapNotNull { it.temperatureC }
            DailyForecast(
                date = date,
                minTempC = temps.minOrNull(),
                maxTempC = temps.maxOrNull(),
                precipitationMm = hours.sumOf { it.precipitationMm ?: 0.0 },
                maxPrecipitationProbability = hours.mapNotNull { it.precipitationProbability }.maxOrNull(),
                maxWindKmh = hours.mapNotNull { it.windSpeedKmh }.maxOrNull(),
                condition = dayCondition(hours, zone),
                hours = hours.sortedBy { it.timestamp },
            )
        }
    }

    /**
     * Picks one condition for the day, looking at daytime hours (6:00 to 21:59) when there are any.
     * The most severe condition that lasts at least [MIN_SIGNIFICANT_HOURS] hours wins
     * (e.g. three hours of rain make it a rainy day); otherwise the most common condition is used.
     */
    fun dayCondition(hours: List<HourlyRecord>, zone: ZoneId): Condition {
        val daytime = hours.filter { it.timestamp.atZoneSameInstant(zone).hour in 6..21 }
        val conditions = (daytime.ifEmpty { hours })
            .map { Condition.fromIcon(it.icon) }
            .filter { it != Condition.UNKNOWN }
        if (conditions.isEmpty()) return Condition.UNKNOWN
        val counts = conditions.groupingBy { it }.eachCount()
        val significant = counts.filter { it.value >= MIN_SIGNIFICANT_HOURS }.keys
            .filter { it.severity >= Condition.FOG.severity }
            .maxByOrNull { it.severity }
        return significant ?: counts.maxWith(compareBy({ it.value }, { it.key.severity })).key
    }

    private const val MIN_SIGNIFICANT_HOURS = 3

    private fun JSONObject.optDoubleOrNull(name: String): Double? =
        if (isNull(name)) null else optDouble(name).takeUnless { it.isNaN() }

    private fun JSONObject.optStringOrNull(name: String): String? =
        if (isNull(name)) null else optString(name)
}
