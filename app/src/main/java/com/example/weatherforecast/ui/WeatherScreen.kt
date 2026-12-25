package com.example.weatherforecast.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.weatherforecast.data.Condition
import com.example.weatherforecast.data.CurrentWeather
import com.example.weatherforecast.data.DailyForecast
import com.example.weatherforecast.data.Place
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeatherScreen(
    state: WeatherUiState,
    onRefresh: () -> Unit,
    onUseMyLocation: () -> Unit,
    onChoosePlace: (Place) -> Unit,
    onChangePlace: () -> Unit,
    onOpenDay: (LocalDate?) -> Unit,
) {
    val openDay = state.selectedDay.takeIf { !state.needsPlaceChoice }
    BackHandler(enabled = openDay != null) { onOpenDay(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (openDay != null) TextButton(onClick = { onOpenDay(null) }) { Text("‹ Back") }
                },
                title = {
                    Column {
                        Text(state.place?.name ?: "5-day forecast")
                        Text(
                            openDay?.let { dayLabel(it.date) + " · hour by hour" } ?: "Deutscher Wetterdienst",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    TextButton(onClick = onChangePlace) { Text("Place") }
                    TextButton(onClick = onRefresh, enabled = !state.loading) { Text("Refresh") }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.needsPlaceChoice -> PlacePicker(state.error, onUseMyLocation, onChoosePlace)
                state.loading && state.days.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                openDay != null -> HourlyList(openDay)
                else -> ForecastList(state, onOpenDay)
            }
        }
    }
}

@Composable
private fun ForecastList(state: WeatherUiState, onOpenDay: (LocalDate) -> Unit) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.loading) item { Text("Updating…", style = MaterialTheme.typography.bodySmall) }
        state.error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
        state.current?.let { now -> item(key = "now") { NowCard(now) } }
        items(state.days, key = { it.date.toString() }) { day -> DayCard(day) { onOpenDay(day.date) } }
        item {
            Text(
                buildString {
                    append("Source: Deutscher Wetterdienst (DWD) MOSMIX forecast via Bright Sky")
                    state.stationName?.let { append(", station ").append(it) }
                    append(".")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DayCard(day: DailyForecast, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(day.condition.emoji, fontSize = 40.sp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(dayLabel(day.date), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(day.condition.label + "  ·  tap for hours", style = MaterialTheme.typography.bodyMedium)
                Text(
                    buildString {
                        append(String.format(Locale.getDefault(), "%.1f mm", day.precipitationMm))
                        day.maxPrecipitationProbability?.let { append(" · $it% rain") }
                        day.maxWindKmh?.let { append(" · wind ${it.roundToInt()} km/h") }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(temp(day.maxTempC), style = MaterialTheme.typography.titleLarge)
                Text(temp(day.minTempC), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun NowCard(now: CurrentWeather) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(now.emoji, fontSize = 48.sp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text("Right now", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(now.precipitationText, style = MaterialTheme.typography.bodyLarge)
                Text(
                    buildString {
                        now.precipitationLastHourMm?.takeIf { it > 0 }?.let {
                            append(String.format(Locale.getDefault(), "%.1f mm last hour · ", it))
                        }
                        now.windSpeedKmh?.let { append("wind ${it.roundToInt()} km/h · ") }
                        append("measured ")
                        append(now.timestamp.atZoneSameInstant(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm")))
                        now.stationName?.let { append(", ").append(it) }
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(temp(now.temperatureC), fontSize = 40.sp, fontWeight = FontWeight.Light)
        }
    }
}

@Composable
private fun HourlyList(day: DailyForecast, now: ZonedDateTime = ZonedDateTime.now()) {
    val zone = now.zone
    // For today, start at the current hour instead of showing hours that have already passed.
    val hours = day.hours.filter {
        day.date != now.toLocalDate() || !it.timestamp.atZoneSameInstant(zone).isBefore(now.truncatedTo(ChronoUnit.HOURS))
    }.ifEmpty { day.hours }
    val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        items(hours, key = { it.timestamp.toString() }) { hour ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    hour.timestamp.atZoneSameInstant(zone).format(timeFormat),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.width(64.dp),
                )
                Text(Condition.hourEmoji(hour.icon), fontSize = 26.sp, modifier = Modifier.width(48.dp))
                Column(Modifier.weight(1f)) {
                    Text(Condition.fromIcon(hour.icon).label, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        buildString {
                            append(String.format(Locale.getDefault(), "%.1f mm", hour.precipitationMm ?: 0.0))
                            hour.precipitationProbability?.let { append(" · $it% rain") }
                            hour.windSpeedKmh?.let { append(" · ${it.roundToInt()} km/h") }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(temp(hour.temperatureC), style = MaterialTheme.typography.titleLarge)
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun PlacePicker(message: String?, onUseMyLocation: () -> Unit, onChoosePlace: (Place) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(16.dp)) {
        item {
            Text(
                message ?: "Allow location to see the forecast where you are, or pick a city.",
                textAlign = TextAlign.Start,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            TextButton(onClick = onUseMyLocation) { Text("Use my location") }
            HorizontalDivider()
        }
        items(WeatherViewModel.CITIES, key = { it.name }) { place ->
            Text(
                place.name,
                Modifier.fillMaxWidth().clickable { onChoosePlace(place) }.padding(vertical = 14.dp),
                style = MaterialTheme.typography.bodyLarge,
            )
            HorizontalDivider()
        }
    }
}

private fun temp(value: Double?): String = value?.let { "${it.roundToInt()}°" } ?: "–"

private fun dayLabel(date: LocalDate, today: LocalDate = LocalDate.now()): String = when (date) {
    today -> "Today"
    today.plusDays(1) -> "Tomorrow"
    else -> date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()) +
        ", " + date.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
}

@Preview(showBackground = true)
@Composable
private fun WeatherScreenPreview() {
    val today = LocalDate.now()
    val sample = Condition.entries.filter { it != Condition.UNKNOWN }.take(5).mapIndexed { i, c ->
        DailyForecast(today.plusDays(i.toLong()), 1.0 + i, 7.0 + i, i * 1.5, i * 20, 10.0 + i * 5, c)
    }
    MaterialTheme {
        WeatherScreen(
            WeatherUiState(place = Place("Berlin", 52.52, 13.40), days = sample, stationName = "BERLIN-TEMPELHOF"),
            {}, {}, {}, {}, {},
        )
    }
}
