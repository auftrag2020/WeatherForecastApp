package com.example.weatherforecast.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class BrightSkyParserTest {

    private val berlin = ZoneId.of("Europe/Berlin")

    private fun hour(ts: String, temp: Double?, rain: Double?, icon: String?, prob: Int? = null, wind: Double? = null) =
        """{"timestamp":"$ts","source_id":1,"temperature":${temp ?: "null"},"precipitation":${rain ?: "null"},
           "precipitation_probability":${prob ?: "null"},"wind_speed":${wind ?: "null"},
           "icon":${icon?.let { "\"$it\"" } ?: "null"},"condition":"dry"}"""

    @Test
    fun parsesAndSummarizesDays() {
        val json = """
            {"weather":[
              ${hour("2026-12-21T08:00:00+01:00", 2.0, 0.0, "cloudy", 10, 12.0)},
              ${hour("2026-12-21T12:00:00+01:00", 6.5, 0.4, "rain", 70, 20.0)},
              ${hour("2026-12-21T15:00:00+01:00", 5.0, 1.1, "rain", 80, 18.0)},
              ${hour("2026-12-21T18:00:00+01:00", 3.0, 0.5, "rain", 60, null)},
              ${hour("2026-12-22T10:00:00+01:00", -1.0, 0.0, "clear-day")},
              ${hour("2026-12-22T23:00:00+01:00", -4.0, null, "clear-night")}
            ],
            "sources":[{"id":1,"station_name":"BERLIN-TEMPELHOF","observation_type":"forecast"}]}
        """.trimIndent()

        val result = BrightSkyParser.parse(json, berlin, LocalDate.of(2026, 12, 21), 5)

        assertEquals("BERLIN-TEMPELHOF", result.stationName)
        assertEquals(2, result.days.size)
        val first = result.days[0]
        assertEquals(2.0, first.minTempC!!, 0.001)
        assertEquals(6.5, first.maxTempC!!, 0.001)
        assertEquals(2.0, first.precipitationMm, 0.001)
        assertEquals(80, first.maxPrecipitationProbability)
        assertEquals(20.0, first.maxWindKmh!!, 0.001)
        assertEquals(Condition.RAIN, first.condition)
        assertEquals(4, first.hours.size)
        assertEquals(6.5, first.hours[1].temperatureC!!, 0.001)

        val second = result.days[1]
        assertEquals(Condition.CLEAR, second.condition)
        assertNull(second.maxPrecipitationProbability)
        assertEquals("🌙", Condition.hourEmoji(second.hours.last().icon))
    }

    @Test
    fun groupsByLocalDateNotUtc() {
        // 23:30 UTC on the 21st is already the 22nd in Berlin.
        val json = """{"weather":[${hour("2026-12-21T23:30:00+00:00", 1.0, 0.0, "cloudy")}],"sources":[]}"""
        val result = BrightSkyParser.parse(json, berlin, LocalDate.of(2026, 12, 21), 5)
        assertEquals(LocalDate.of(2026, 12, 22), result.days.single().date)
    }

    @Test
    fun brieflyRainyDayKeepsMostCommonCondition() {
        val records = BrightSkyParser.parseHourly(
            org.json.JSONObject(
                """{"weather":[
                  ${hour("2026-12-21T09:00:00+01:00", 1.0, 0.0, "partly-cloudy-day")},
                  ${hour("2026-12-21T10:00:00+01:00", 1.0, 0.0, "partly-cloudy-day")},
                  ${hour("2026-12-21T11:00:00+01:00", 1.0, 0.0, "partly-cloudy-day")},
                  ${hour("2026-12-21T12:00:00+01:00", 1.0, 0.2, "rain")},
                  ${hour("2026-12-21T03:00:00+01:00", 1.0, 0.0, "thunderstorm")}
                ]}""",
            ),
        )
        // One hour of rain and a night-time storm don't make it a rainy/stormy day.
        assertEquals(Condition.PARTLY_CLOUDY, BrightSkyParser.dayCondition(records, berlin))
    }

    @Test
    fun emptyResponseGivesNoDays() {
        val result = BrightSkyParser.parse("""{"weather":[],"sources":[]}""", berlin, LocalDate.of(2026, 12, 21), 5)
        assertEquals(0, result.days.size)
        assertNull(result.stationName)
    }

    @Test
    fun parsesCurrentWeather() {
        val json = """
            {"weather":{"source_id":303711,"timestamp":"2026-12-25T19:30:00+01:00","condition":"snow",
              "precipitation_60":0.8,"wind_speed_10":6.5,"temperature":-0.4,"icon":"snow"},
             "sources":[{"id":254907,"station_name":"Potsdam"},{"id":303711,"station_name":"Berlin-Tempelhof"}]}
        """.trimIndent()
        val now = BrightSkyParser.parseCurrent(json)
        assertEquals(-0.4, now.temperatureC!!, 0.001)
        assertEquals("❄️ Snowing", now.precipitationText)
        assertEquals(0.8, now.precipitationLastHourMm!!, 0.001)
        assertEquals("Berlin-Tempelhof", now.stationName)
        // Measured rain beats a "cloudy" icon.
        assertEquals("🌧️", now.copy(precipitationState = "rain", icon = "cloudy").emoji)
    }

    @Test
    fun dryCurrentWeatherSaysNoRain() {
        val json = """{"weather":{"timestamp":"2026-12-25T19:30:00+01:00","condition":"dry","temperature":6.3,"icon":"cloudy"},"sources":[]}"""
        val now = BrightSkyParser.parseCurrent(json)
        assertEquals("No rain or snow", now.precipitationText)
        assertEquals("☁️", now.emoji)
        assertNull(now.stationName)
    }
}
