package com.my.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class SportsEvent(
    val id: String,
    val dateKey: String,
    val dateLabel: String,
    val sport: String,
    val league: String,
    val title: String,
    val home: String,
    val away: String,
    val time: String
)

private object SportsData {
    private val sports = listOf(
        "Soccer", "Basketball", "Ice Hockey", "American Football",
        "Rugby", "Cricket", "Motorsport", "Tennis", "Golf", "Boxing"
    )

    fun nextThreeDays(): List<SportsEvent> {
        val dayFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val labelFormat = SimpleDateFormat("EEEE d MMMM", Locale.UK)
        val out = LinkedHashMap<String, SportsEvent>()
        for (offset in 0..2) {
            val date = Date(System.currentTimeMillis() + offset * 24L * 60L * 60L * 1000L)
            val day = dayFormat.format(date)
            val dateLabel = labelFormat.format(date)
            sports.forEach { sport ->
                runCatching {
                    val url = URL("https://www.thesportsdb.com/api/v1/json/123/eventsday.php?d=$day&s=" +
                    java.net.URLEncoder.encode(sport, "UTF-8"))
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4000
                    readTimeout = 5000
                    setRequestProperty("User-Agent", "Vexora IPTV/1.0")
                }
                try {
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    val events = JSONObject(body).optJSONArray("events") ?: return@runCatching
                    for (i in 0 until events.length()) {
                        val e = events.optJSONObject(i) ?: continue
                        val id = e.optString("idEvent").ifBlank { "$sport-$i" }
                        val home = e.optString("strHomeTeam").trim()
                        val away = e.optString("strAwayTeam").trim()
                        val eventName = e.optString("strEvent").trim()
                        val title = eventName.ifBlank { listOf(home, away).filter { it.isNotBlank() }.joinToString(" vs ") }
                        if (title.isBlank()) continue
                        val timestamp = e.optString("strTimestamp")
                        val time = runCatching {
                            if (timestamp.isNotBlank()) {
                                val utc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
                                    timeZone = java.util.TimeZone.getTimeZone("UTC")
                                }
                                val parsed = utc.parse(timestamp.take(19))
                                if (parsed != null) SimpleDateFormat("HH:mm", Locale.UK).format(parsed) else "Time TBC"
                            } else e.optString("strTime").take(5).ifBlank { "Time TBC" }
                        }.getOrDefault("Time TBC")
                        out["$day-$id"] = SportsEvent("$day-$id", day, dateLabel, sport, e.optString("strLeague"), title, home, away, time)
                    }
                } finally {
                    connection.disconnect()
                }
            }
            }
        }
        return out.values.sortedWith(compareBy<SportsEvent>({ it.dateKey }, { it.time == "Time TBC" }, { it.time }, { it.sport }, { it.title }))
    }
}

private fun playlistMatches(event: SportsEvent): List<Item> {
    val channels = Repo.items.filter { it.type == "live" }
    val sportTerms = when (event.sport.lowercase(Locale.ROOT)) {
        "soccer" -> listOf("football", "soccer", "premier league", "champions league", "europa league")
        "basketball" -> listOf("basketball", "nba", "wnba")
        "ice hockey" -> listOf("hockey", "nhl", "ice")
        "american football" -> listOf("nfl", "american football", "college football")
        "rugby" -> listOf("rugby", "union", "league")
        "cricket" -> listOf("cricket", "t20", "test match")
        "motorsport" -> listOf("motorsport", "formula 1", "formula one", "f1", "motogp", "racing")
        "tennis" -> listOf("tennis", "atp", "wta")
        "golf" -> listOf("golf", "pga", "lpga")
        "boxing" -> listOf("boxing", "fight", "dazn")
        else -> listOf(event.sport.lowercase(Locale.ROOT))
    }
    val broadcasterTerms = listOf(
        "sky sports", "tnt sports", "premier sports", "dazn", "espn",
        "bein sports", "sport tv", "sportsnet", "fox sports", "supersport",
        "eurosport", "arena sport", "astro super sport"
    )
    fun score(item: Item): Int {
        val name = (item.name + " " + item.cat).lowercase(Locale.ROOT)
        var value = 0
        sportTerms.forEach { if (name.contains(it)) value += 4 }
        broadcasterTerms.forEach { if (name.contains(it)) value += 2 }
        listOf(event.league, event.home, event.away).filter { it.length >= 4 }.forEach {
            if (name.contains(it.lowercase(Locale.ROOT))) value += 8
        }
        return value
    }
    return channels.map { it to score(it) }.filter { it.second > 0 }
        .sortedByDescending { it.second }.take(6).map { it.first }
}

@Composable
fun SportsScreen(onPlay: (Item) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var events by remember { mutableStateOf<List<SportsEvent>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }

    LaunchedEffect(refresh) {
        loading = true
        error = ""
        val result = withContext(Dispatchers.IO) { runCatching { SportsData.nextThreeDays() } }
        result.onSuccess { events = it }
            .onFailure { error = it.message ?: "Unable to load the sports schedule." }
        if (events.isEmpty() && error.isBlank()) error = "No fixtures were returned for the next three days."
        loading = false
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Sports – next 3 days", color = cs.onSurface, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Text("Today and the following two days · Local time",
                    color = cs.onSurfaceVariant, fontSize = 13.sp)
            }
            TextButton(onClick = { refresh++ }) { Text("Refresh") }
        }
        Spacer(Modifier.height(12.dp))
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(10.dp))
                    Text("Finding fixtures for the next three days…", color = cs.onSurfaceVariant)
                }
            }
            error.isNotBlank() -> Text(error, color = cs.onSurfaceVariant, modifier = Modifier.padding(12.dp))
            else -> {
                val groupedEvents = events.groupBy { it.dateKey }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    groupedEvents.forEach { (dateKey, dayEvents) ->
                        item(key = "date-$dateKey") {
                            Text(dayEvents.first().dateLabel, color = cs.primary, fontSize = 18.sp,
                                fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                        }
                        items(dayEvents, key = { it.id }) { event ->
                            val matches = remember(event.id, Repo.tick) { playlistMatches(event) }
                            Column(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                    .background(cs.surfaceVariant).padding(14.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(event.time, color = cs.primary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.width(10.dp))
                                    Text(event.sport, color = cs.onSurfaceVariant, fontSize = 12.sp)
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(event.title, color = cs.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                if (event.league.isNotBlank()) Text(event.league, color = cs.onSurfaceVariant, fontSize = 12.sp)
                                Spacer(Modifier.height(10.dp))
                                Text("Possible channels in your playlist", color = cs.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                if (matches.isEmpty()) {
                                    Text("No likely channel-name match found.", color = cs.onSurfaceVariant, fontSize = 12.sp)
                                } else {
                                    matches.forEach { channel ->
                                        TextButton(onClick = { onPlay(channel) }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)) {
                                            Text("▶  " + Repo.label(channel), maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
