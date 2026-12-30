package cn.rijian.daily.weather

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlin.test.*
import kotlin.time.Instant
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class WeatherTest {
    private val zone = TimeZone.of("Asia/Shanghai")
    private val first = WeatherCity(1, "朝阳", "北京市 · 中国", 39.9, 116.4, zone)
    private val other = WeatherCity(2, "朝阳", "辽宁省 · 中国", 41.6, 120.4, zone)
    private val now = Instant.parse("2026-12-29T15:55:00Z") // City time 23:55.
    private val midnight = Instant.parse("2026-12-29T16:00:00Z")
    private val weather = """
        {"latitude":39.91,"longitude":116.38,"timezone":"Asia/Shanghai","utc_offset_seconds":28800,
         "current_units":{"time":"iso8601","temperature_2m":"°C","weather_code":"wmo code"},
         "daily_units":{"time":"iso8601","temperature_2m_min":"°C"},
         "current":{"time":"2026-12-29T23:45","temperature_2m":2.5,"weather_code":0},
         "daily":{"time":["2026-12-29","2026-12-30"],"temperature_2m_min":[1.1,-3.9]}}
    """.trimIndent()
    private val results = """
        {"results":[
          {"id":1,"name":"朝阳","admin1":"北京市","country":"中国","latitude":39.9,"longitude":116.4,"timezone":"Asia/Shanghai"},
          {"id":2,"name":"朝阳","admin1":"辽宁省","country":"中国","latitude":41.6,"longitude":120.4,"timezone":"Asia/Shanghai"},
          {"id":3,"name":"朝阳","latitude":42.2,"longitude":120.8},
          {"id":4,"name":"朝阳","latitude":-91,"longitude":120,"timezone":"Asia/Shanghai"}]}
    """.trimIndent()

    private fun parse(text: String = weather, city: WeatherCity = first, at: Instant = now) =
        parseForecast(city, Json.parseToJsonElement(text).jsonObject, at)

    @Test fun coolingUsesTwoLocalMinimaWithoutRoundingTheDifference() {
        assertTrue(parse().cooler)
        assertFalse(parse(weather.replace("-3.9", "-3.8")).cooler)
        assertTrue(parse(weather.replace("-3.9", "-4.0")).cooler)
        assertEquals("23:45", parse().time)
        assertEquals(300_000L, parse().remainingMillis(now))
        assertFails { parse(at = midnight) }
        // UTC is on the previous day for the city just after midnight.
        val next = weather.replace("2026-12-30", "2026-12-31").replace("2026-12-29", "2026-12-30")
            .replace("23:45", "00:00")
        assertTrue(parse(next, at = midnight).fresh(midnight))
    }

    @Test fun badGridTimeUnitsAndIncompleteResponsesAreRejected() {
        assertFails { parse(city = other) }
        listOf(
            "Asia/Shanghai" to "Asia/Tokyo", "28800" to "0", "39.91" to "40.91",
            "°C" to "°F", "wmo code" to "unknown", "iso8601" to "unixtime",
            "23:45" to "23:56", "23:45" to "22:55", "2026-12-30" to "2026-12-31",
            "temperature_2m_min" to "missing", "[1.1,-3.9]" to "[1.1]",
            "-3.9" to "null", "-3.9" to "\"-3.9\"", "2.5" to "null", "2.5" to "999",
            "\"weather_code\":0" to "\"weather_code\":999"
        ).forEach { (original, broken) ->
            val changed = weather.replace(original, broken)
            assertNotEquals(weather, changed)
            assertFails("Accepted $original -> $broken") { parse(changed) }
        }
    }

    @Test fun cacheExpiresAtFirstOfHourOrCityMidnightAndNeverChangesCity() {
        val choice = WeatherChoice(first, parse())
        val serialized = choice.encode()
        assertEquals(choice, decodeWeather(serialized, now))
        assertEquals(WeatherChoice(first), decodeWeather(serialized, midnight))
        val older = choice.copy(report = parse().copy(timestamp = Instant.parse("2026-12-29T14:55:00Z")))
        assertNull(decodeWeather(older.encode(), now)?.report)
        assertNull(decodeWeather(serialized.replaceFirst("\"id\":1", "\"id\":2"), now)?.report)
        assertNull(decodeWeather(serialized.replace("\"code\":0", "\"code\":999"), now)?.report)
        assertFails { WeatherChoice(other, parse()).encode() }
        assertNull(decodeWeather(null, now))
        assertNull(decodeWeather("{", now))
        assertNull(decodeWeather(serialized.replace("Asia/Shanghai", "No/Such_Zone"), now))
        assertNull(decodeWeather(" ".repeat(4096) + serialized, now))
    }

    // The Ktor engine has its own dispatcher. Avoid advancing virtual time past its timeout.
    @Test fun optInOnlyManualRequestsOfflineCacheAndDisable() = runBlocking {
        var calls = 0
        var offline = false
        val client = HttpClient(MockEngine { req ->
            calls++
            assertEquals(URLProtocol.HTTPS, req.url.protocol)
            assertNull(req.headers[HttpHeaders.Authorization])
            assertNull(req.headers["apikey"])
            val params = req.url.parameters
            when (req.url.host) {
                "geocoding-api.open-meteo.com" -> {
                    assertEquals("/v1/search", req.url.encodedPath)
                    assertEquals(setOf("name", "language", "count"), params.names())
                    assertEquals("朝阳", params["name"])
                    respond(results)
                }
                "api.open-meteo.com" -> {
                    assertEquals("/v1/forecast", req.url.encodedPath)
                    assertEquals(setOf("latitude", "longitude", "timezone", "temperature_unit",
                        "current", "daily", "forecast_days"), params.names())
                    assertEquals(first.latitude, params["latitude"]?.toDouble())
                    assertEquals(first.longitude, params["longitude"]?.toDouble())
                    assertEquals(zone.id, params["timezone"])
                    assertEquals("temperature_2m,weather_code", params["current"])
                    assertEquals("temperature_2m_min", params["daily"])
                    assertEquals("celsius", params["temperature_unit"])
                    assertEquals("2", params["forecast_days"])
                    if (offline) error("offline")
                    respond(weather)
                }
                else -> error("Unexpected host")
            }
        })
        try {
            var raw: String? = null
            val provider = OpenMeteo(client) { now }
            fun session() = WeatherSession(provider, { true }, { raw }, { raw = it }, { now })
            val settings = session()
            assertNull(settings.load())
            assertFails { settings.search("朝阳") }
            assertFails { settings.refresh() }
            settings.select(WeatherChoice())
            assertFails { settings.refresh() }
            assertFails { settings.search(" ") }
            assertEquals(0, calls)
            assertEquals(listOf(first, other), settings.search(" 朝阳 "))
            settings.select(WeatherChoice(first))
            assertEquals(1, calls)
            val fetched = assertNotNull(settings.refresh())
            assertEquals(parse(), fetched.report)
            offline = true
            assertEquals(fetched, session().load())
            assertEquals(2, calls)
            assertFails { settings.refresh() }
            assertEquals(fetched, settings.load())
            settings.select(null)
            assertNull(raw)
            assertNull(session().load())
            assertFails { settings.refresh() }
            assertEquals(3, calls)
        } finally {
            client.close()
        }
    }

    @Test fun oldForecastCannotOverwriteAnotherSelectionOrAnAccountChange() = runTest {
        for (action in listOf("switch", "switchBack", "disable", "account")) {
            val release = CompletableDeferred<Unit>()
            val provider = object : WeatherProvider {
                override suspend fun search(name: String) = error("Not requested")
                override suspend fun forecast(city: WeatherCity): CityWeather {
                    assertEquals(first, city)
                    release.await()
                    return parse()
                }
            }
            var raw: String? = WeatherChoice(first).encode()
            var sameAccount = true
            val session = WeatherSession(provider, { sameAccount }, { raw }, { raw = it }, { now })
            val pending = async(start = CoroutineStart.UNDISPATCHED) { session.refresh() }
            assertFalse(pending.isCompleted)
            when (action) {
                "switch" -> session.select(WeatherChoice(other))
                "switchBack" -> {
                    session.select(WeatherChoice(other))
                    session.select(WeatherChoice(first))
                }
                "disable" -> session.select(null)
                "account" -> sameAccount = false
            }
            val expected = raw
            release.complete(Unit)
            assertNull(pending.await(), action)
            assertEquals(expected, raw, action)
        }
    }

    @Test fun malformedOrOversizeRepliesDoNotReplaceLastValidObservation() = runBlocking {
        var body = " ".repeat(65_536) + weather
        val client = HttpClient(MockEngine { respond(body) })
        try {
            val choice = WeatherChoice(first, parse())
            var raw: String? = choice.encode()
            val session = WeatherSession(OpenMeteo(client) { now }, { true }, { raw }, { raw = it }, { now })
            assertFails { session.refresh() }
            body = "{"
            assertFails { session.refresh() }
            assertEquals(choice, session.load())
        } finally {
            client.close()
        }
    }
}
