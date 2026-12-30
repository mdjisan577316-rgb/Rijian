package cn.rijian.daily.weather

import io.ktor.client.HttpClient
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.readRemaining
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.*
import kotlinx.io.readByteArray
import kotlinx.serialization.json.*

internal data class WeatherCity(
    val id: Long, val name: String, val region: String,
    val latitude: Double, val longitude: Double, val zone: TimeZone
) {
    init {
        require(id > 0 && name.isNotBlank() && name.length <= 100 && region.length <= 250)
        require((name + region).none { it.isISOControl() })
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
    }

    fun encode() = buildJsonObject {
        put("id", id)
        put("name", name)
        put("region", region)
        put("latitude", latitude)
        put("longitude", longitude)
        put("timezone", zone.id)
    }
}

private fun JsonObject.text(field: String) = getValue(field).jsonPrimitive.also { require(it.isString) }.content
private fun JsonElement.number() = jsonPrimitive.also { require(!it.isString) }
private fun JsonObject.numeric(field: String) = getValue(field).number()

private fun JsonObject.city(): WeatherCity {
    val region = if ("region" in this) text("region") else listOf("admin2", "admin1", "country")
        .filter { it in this }.map { text(it) }.filter { it.isNotBlank() }.distinct().joinToString(" · ")
    return WeatherCity(numeric("id").long, text("name"), region, numeric("latitude").double,
        numeric("longitude").double, TimeZone.of(text("timezone")))
}

private fun condition(code: Int): String = when (code) {
    0 -> "晴"
    1, 2 -> "多云"
    3 -> "阴"
    45, 48 -> "雾"
    51, 53, 55 -> "小雨"
    56, 57, 66, 67 -> "冻雨"
    61, 63, 65 -> "雨"
    71, 73, 75, 77 -> "雪"
    80, 81, 82 -> "阵雨"
    85, 86 -> "阵雪"
    95, 96, 99 -> "雷雨"
    else -> error("未知天气")
}

internal data class CityWeather(
    val city: WeatherCity, val timestamp: Instant, val temperature: Double, val code: Int,
    val todayLow: Double, val tomorrowLow: Double
) {
    private val date = timestamp.toLocalDateTime(city.zone).date
    val time = timestamp.toLocalDateTime(city.zone).time.toString().take(5)
    val summary = "${condition(code)} ${temperature.roundToInt()}°C"
    val cooler = todayLow - tomorrowLow >= 5.0 - 1e-9 // Allow floating-point subtraction of decimal tenths.

    init {
        require(listOf(temperature, todayLow, tomorrowLow).all { it in -100.0..70.0 })
    }

    // Age from observation time, never extended by reloading or refreshing cached data.
    private val expires = minOf(timestamp.epochSeconds + 3600L,
        date.plus(1, DateTimeUnit.DAY).atStartOfDayIn(city.zone).epochSeconds)
    fun fresh(now: Instant) = now >= timestamp && now.epochSeconds < expires &&
        now.toLocalDateTime(city.zone).date == date
    fun remainingMillis(now: Instant) = expires * 1000 - now.toEpochMilliseconds()

    fun encode() = buildJsonObject {
        put("id", city.id)
        put("timezone", city.zone.id)
        put("observed", timestamp.toString())
        put("celsius", temperature)
        put("code", code)
        put("todayLow", todayLow)
        put("tomorrowLow", tomorrowLow)
    }
}

internal data class WeatherChoice(val city: WeatherCity? = null, val report: CityWeather? = null) {
    // A null preference means disabled. An empty object is enabled but has no city yet.
    fun encode() = buildJsonObject {
        city?.let { put("city", it.encode()) }
        report?.let { require(it.city == city); put("weather", it.encode()) }
    }.toString()
}

internal fun decodeWeather(raw: String?, now: Instant): WeatherChoice? {
    if (raw == null || raw.length > 4096) return null
    val data = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
    if (data.isEmpty()) return WeatherChoice()
    val city = runCatching { data.getValue("city").jsonObject.city() }.getOrNull() ?: return null
    val cached = data["weather"]?.let {
        runCatching {
            val w = it.jsonObject
            require(w.numeric("id").long == city.id && w.text("timezone") == city.zone.id)
            CityWeather(city, Instant.parse(w.text("observed")), w.numeric("celsius").double,
                w.numeric("code").int, w.numeric("todayLow").double, w.numeric("tomorrowLow").double)
        }.getOrNull()?.takeIf { reading -> reading.fresh(now) }
    }
    return WeatherChoice(city, cached)
}

internal fun parseForecast(city: WeatherCity, data: JsonObject, now: Instant): CityWeather {
    // The provider returns the nearest grid point, not necessarily the exact city centre.
    val latitude = data.numeric("latitude").double
    val longitude = data.numeric("longitude").double
    require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
    require(abs(city.latitude - latitude) <= .5 && abs(city.longitude - longitude) <= .5)
    require(data.text("timezone") == city.zone.id)
    require(data.numeric("utc_offset_seconds").int == city.zone.offsetAt(now).totalSeconds)
    val units = data.getValue("current_units").jsonObject
    val dailyUnits = data.getValue("daily_units").jsonObject
    require(units.text("time") == "iso8601" && dailyUnits.text("time") == "iso8601")
    require(units.text("temperature_2m") == "°C" && dailyUnits.text("temperature_2m_min") == "°C")
    require(units.text("weather_code").lowercase() == "wmo code")
    val current = data.getValue("current").jsonObject
    val daily = data.getValue("daily").jsonObject
    val dates = daily.getValue("time").jsonArray
    val lows = daily.getValue("temperature_2m_min").jsonArray
    val today = now.toLocalDateTime(city.zone).date
    require(dates.size == 2 && lows.size == 2)
    require(LocalDate.parse(dates[0].jsonPrimitive.content) == today)
    require(LocalDate.parse(dates[1].jsonPrimitive.content) == today.plus(1, DateTimeUnit.DAY))
    val moment = LocalDateTime.parse(current.text("time"))
    val stamp = moment.toInstant(city.zone)
    require(stamp.toLocalDateTime(city.zone) == moment)
    return CityWeather(city, stamp, current.numeric("temperature_2m").double,
        current.numeric("weather_code").int, lows[0].number().double, lows[1].number().double)
        .also { require(it.fresh(now)) }
}

internal interface WeatherProvider {
    suspend fun search(name: String): List<WeatherCity>
    suspend fun forecast(city: WeatherCity): CityWeather
}

/** The host client rejects redirects. Only explicit actions in settings use these endpoints. */
internal class OpenMeteo(
    private val client: HttpClient,
    private val now: () -> Instant = { Clock.System.now() }
) : WeatherProvider {
    private suspend fun request(url: String, query: HttpRequestBuilder.() -> Unit): JsonObject =
        withTimeoutOrNull(10_000) {
            client.prepareGet(url, query).execute { response ->
                check(response.status.isSuccess())
                val body = response.bodyAsChannel().readRemaining(65_537L).readByteArray()
                require(body.size <= 65_536)
                Json.parseToJsonElement(body.decodeToString(throwOnInvalidSequence = true)).jsonObject
            }
        } ?: error("天气请求超时")

    override suspend fun search(name: String): List<WeatherCity> {
        val term = name.trim()
        require(term.length in 2..60 && term.none { it.isISOControl() })
        val data = request("https://geocoding-api.open-meteo.com/v1/search") {
            parameter("name", term)
            parameter("count", 5)
            parameter("language", "zh")
        }
        return data["results"]?.jsonArray.orEmpty().take(5).mapNotNull {
            runCatching { it.jsonObject.city() }.getOrNull()
        }.distinctBy { it.id }
    }

    override suspend fun forecast(city: WeatherCity): CityWeather {
        val data = request("https://api.open-meteo.com/v1/forecast") {
            parameter("latitude", city.latitude)
            parameter("longitude", city.longitude)
            parameter("timezone", city.zone.id)
            parameter("temperature_unit", "celsius")
            parameter("current", "temperature_2m,weather_code")
            parameter("daily", "temperature_2m_min")
            parameter("forecast_days", 2)
        }
        return parseForecast(city, data, now())
    }
}

/** One settings session. In-flight requests must still own the current selection at commit. */
internal class WeatherSession(
    private val provider: WeatherProvider,
    private val currentAccount: () -> Boolean,
    private val read: suspend () -> String?,
    private val save: suspend (String?) -> Unit,
    private val now: () -> Instant = { Clock.System.now() }
) {
    private val lock = Mutex()
    private var revision = 0L

    suspend fun load(): WeatherChoice? {
        check(currentAccount())
        val state = decodeWeather(read(), now())
        check(currentAccount())
        return state
    }

    suspend fun select(choice: WeatherChoice?) = lock.withLock {
        check(currentAccount())
        currentCoroutineContext().ensureActive()
        revision++
        save(choice?.encode())
    }

    suspend fun search(term: String): List<WeatherCity> {
        val ticket = lock.withLock {
            checkNotNull(load())
            revision += 1
            revision
        }
        val cities = provider.search(term)
        return lock.withLock {
            currentCoroutineContext().ensureActive()
            if (ticket == revision && currentAccount() && load() != null) cities else emptyList()
        }
    }

    suspend fun refresh(): WeatherChoice? {
        val (ticket, city) = lock.withLock {
            revision += 1
            revision to checkNotNull(load()?.city)
        }
        val result = provider.forecast(city)
        return lock.withLock {
            currentCoroutineContext().ensureActive()
            if (ticket != revision || !currentAccount() || load()?.city != city) return@withLock null
            check(result.city == city && result.fresh(now()))
            val updated = WeatherChoice(city, result)
            save(updated.encode())
            updated
        }
    }
}
