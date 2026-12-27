package com.patten.duolauncher

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.roundToInt

data class WeatherLocation(
    val query: String,
    val displayName: String,
    val latitude: Double,
    val longitude: Double
)

data class WeatherSnapshot(
    val cityName: String,
    val tempC: Int,
    val weatherCode: Int,
    val updatedAtMillis: Long
) {
    fun conditionLabel(): String = weatherCodeToLabel(weatherCode)
    fun conditionEmoji(): String = weatherCodeToEmoji(weatherCode)
}

internal fun weatherCodeToLabel(code: Int): String = when (code) {
    0 -> "晴"
    1 -> "晴间多云"
    2 -> "多云"
    3 -> "阴"
    45, 48 -> "雾"
    51, 53, 55 -> "毛毛雨"
    56, 57 -> "冻毛毛雨"
    61 -> "小雨"
    63 -> "中雨"
    65 -> "大雨"
    66, 67 -> "冻雨"
    71 -> "小雪"
    73 -> "中雪"
    75 -> "大雪"
    77 -> "雪粒"
    80, 81, 82 -> "阵雨"
    85, 86 -> "阵雪"
    95 -> "雷阵雨"
    96, 99 -> "雷暴冰雹"
    else -> "多云"
}

internal fun weatherCodeToEmoji(code: Int): String = when (code) {
    0 -> "☀️"
    1, 2 -> "⛅"
    3 -> "☁️"
    45, 48 -> "🌫️"
    51, 53, 55, 56, 57 -> "🌦️"
    61, 63, 65, 66, 67, 80, 81, 82 -> "🌧️"
    71, 73, 75, 77, 85, 86 -> "❄️"
    95, 96, 99 -> "⛈️"
    else -> "🌤️"
}

object WeatherService {
    private fun httpGet(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("User-Agent", "DuoLauncher/1.0")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                reader.readText()
            }
        } finally {
            conn.disconnect()
        }
    }

    fun geocodeCity(cityQuery: String): WeatherLocation? {
        val trimmed = cityQuery.trim()
        if (trimmed.isEmpty()) return null
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=zh&format=json"
        val body = httpGet(url)
        val root = JSONObject(body)
        val results = root.optJSONArray("results") ?: return null
        if (results.length() == 0) return null
        val first = results.getJSONObject(0)
        val name = first.optString("name").ifBlank { trimmed }
        val lat = first.getDouble("latitude")
        val lon = first.getDouble("longitude")
        return WeatherLocation(
            query = trimmed,
            displayName = name,
            latitude = lat,
            longitude = lon
        )
    }

    fun fetchCurrentWeather(location: WeatherLocation): WeatherSnapshot {
        val url =
            "https://api.open-meteo.com/v1/forecast?latitude=${location.latitude}&longitude=${location.longitude}&current=temperature_2m,weather_code&timezone=auto"
        val body = httpGet(url)
        val root = JSONObject(body)
        val current = root.getJSONObject("current")
        val temp = current.getDouble("temperature_2m").roundToInt()
        val code = current.optInt("weather_code", 0)
        return WeatherSnapshot(
            cityName = location.displayName,
            tempC = temp,
            weatherCode = code,
            updatedAtMillis = System.currentTimeMillis()
        )
    }
}
