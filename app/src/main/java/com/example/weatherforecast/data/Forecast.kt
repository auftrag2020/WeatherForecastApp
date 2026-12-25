package com.example.weatherforecast.data

import java.time.LocalDate
import java.time.OffsetDateTime

/** One hourly record as delivered by Bright Sky (DWD MOSMIX forecast or observation). */
data class HourlyRecord(
    val timestamp: OffsetDateTime,
    val temperatureC: Double?,
    val precipitationMm: Double?,
    val precipitationProbability: Int?,
    val windSpeedKmh: Double?,
    val icon: String?,
)

/** Summary of one calendar day, built from that day's hourly records. */
data class DailyForecast(
    val date: LocalDate,
    val minTempC: Double?,
    val maxTempC: Double?,
    val precipitationMm: Double,
    val maxPrecipitationProbability: Int?,
    val maxWindKmh: Double?,
    val condition: Condition,
    /** The day's hourly records, oldest first, for the hour-by-hour view. */
    val hours: List<HourlyRecord> = emptyList(),
)

/** Latest observed conditions from the nearest DWD weather station (Bright Sky `/current_weather`). */
data class CurrentWeather(
    val timestamp: OffsetDateTime,
    val temperatureC: Double?,
    /** DWD precipitation state: dry, fog, rain, sleet, snow, hail, thunderstorm, or null if unknown. */
    val precipitationState: String?,
    val icon: String?,
    val precipitationLastHourMm: Double?,
    val windSpeedKmh: Double?,
    val stationName: String?,
) {
    /**
     * Symbol for right now. The station's measured precipitation wins over the cloud-based icon,
     * so a rainy but "cloudy" observation still shows rain.
     */
    val emoji: String
        get() = when (precipitationState) {
            "rain", "sleet", "snow", "hail", "thunderstorm", "fog" -> Condition.fromIcon(precipitationState).emoji
            else -> Condition.hourEmoji(icon)
        }

    /** Short answer to "is it raining or snowing right now?". */
    val precipitationText: String
        get() = when (precipitationState) {
            "rain" -> "🌧️ Raining"
            "snow" -> "❄️ Snowing"
            "sleet" -> "🌨️ Sleet (rain and snow)"
            "hail" -> "🧊 Hail"
            "thunderstorm" -> "⛈️ Thunderstorm"
            "fog" -> "🌫️ Foggy, no rain or snow"
            "dry" -> "No rain or snow"
            else -> Condition.fromIcon(icon).label
        }
}

data class ForecastResult(
    val days: List<DailyForecast>,
    val stationName: String?,
)

/** Weather condition, derived from Bright Sky's `icon` field. */
enum class Condition(val emoji: String, val label: String, val severity: Int) {
    CLEAR("☀️", "Clear", 0),
    PARTLY_CLOUDY("⛅", "Partly cloudy", 1),
    CLOUDY("☁️", "Cloudy", 2),
    WIND("💨", "Windy", 3),
    FOG("🌫️", "Fog", 4),
    RAIN("🌧️", "Rain", 5),
    SLEET("🌨️", "Sleet", 6),
    SNOW("❄️", "Snow", 7),
    HAIL("🧊", "Hail", 8),
    THUNDERSTORM("⛈️", "Thunderstorm", 9),
    UNKNOWN("❔", "Unknown", -1);

    companion object {
        /** Symbol for a single hour: like [Condition.emoji], but with a moon for clear nights. */
        fun hourEmoji(icon: String?): String = when (icon) {
            "clear-night" -> "🌙"
            "partly-cloudy-night" -> "☁️"
            else -> fromIcon(icon).emoji
        }

        fun fromIcon(icon: String?): Condition = when (icon) {
            "clear-day", "clear-night" -> CLEAR
            "partly-cloudy-day", "partly-cloudy-night" -> PARTLY_CLOUDY
            "cloudy" -> CLOUDY
            "fog" -> FOG
            "wind" -> WIND
            "rain" -> RAIN
            "sleet" -> SLEET
            "snow" -> SNOW
            "hail" -> HAIL
            "thunderstorm" -> THUNDERSTORM
            else -> UNKNOWN
        }
    }
}
