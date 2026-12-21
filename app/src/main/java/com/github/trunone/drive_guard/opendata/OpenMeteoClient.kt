package com.github.trunone.drive_guard.opendata

import org.json.JSONObject
import java.util.Locale

/** Open-Meteo current weather + hourly forecast (open data, no API key) with road-weather hints. */
object OpenMeteoClient {
    fun buildUrl(lat: Double, lon: Double): String {
        val latS = String.format(Locale.US, "%.4f", lat)
        val lonS = String.format(Locale.US, "%.4f", lon)
        return "https://api.open-meteo.com/v1/forecast?latitude=$latS&longitude=$lonS" +
            "&current=temperature_2m,apparent_temperature,precipitation,weather_code,wind_speed_10m,wind_gusts_10m,wind_direction_10m,visibility,relative_humidity_2m,is_day" +
            "&hourly=precipitation_probability,precipitation,temperature_2m,weather_code&forecast_days=2&timezone=auto"
    }

    fun fetch(lat: Double, lon: Double): WeatherInfo = parse(OpenDataHttp.getText(buildUrl(lat, lon), 15000))

    fun parse(json: String): WeatherInfo {
        val root = JSONObject(json)
        val cur = root.optJSONObject("current") ?: throw IllegalArgumentException("Missing 'current' in Open-Meteo response")
        val code = cur.optInt("weather_code", -1)
        val temp = cur.optDouble("temperature_2m", 0.0)
        val feels = cur.optDouble("apparent_temperature", temp)
        val wind = cur.optDouble("wind_speed_10m", 0.0)
        val gust = cur.optDouble("wind_gusts_10m", 0.0)
        val dir = cur.optDouble("wind_direction_10m", 0.0).toInt()
        val precip = cur.optDouble("precipitation", 0.0)
        val vis = if (cur.has("visibility") && !cur.isNull("visibility")) cur.optDouble("visibility", 0.0) else null
        val humidity = if (cur.has("relative_humidity_2m")) cur.optInt("relative_humidity_2m", -1).takeIf { it >= 0 } else null
        val isDay = cur.optInt("is_day", 1) == 1
        val curTime = cur.optString("time", "")

        val hourly = root.optJSONObject("hourly")
        val times = hourly?.optJSONArray("time")
        val probs = hourly?.optJSONArray("precipitation_probability")
        val precs = hourly?.optJSONArray("precipitation")
        val temps = hourly?.optJSONArray("temperature_2m")
        val codes = hourly?.optJSONArray("weather_code")

        var startIdx = 0
        if (times != null && curTime.isNotBlank()) {
            val prefix = curTime.take(13) // yyyy-MM-ddTHH
            for (i in 0 until times.length()) {
                val t = times.optString(i, "")
                if (t.take(13) >= prefix) { startIdx = i; break }
            }
        }
        val nextHours = ArrayList<WeatherHour>()
        if (times != null) {
            var i = startIdx
            while (i < times.length() && nextHours.size < 8) {
                val t = times.optString(i, "")
                val label = if (t.length >= 16) t.substring(11, 16) else t
                nextHours.add(
                    WeatherHour(
                        timeLabel = label,
                        tempC = temps?.optDouble(i, 0.0) ?: 0.0,
                        precipProbability = probs?.optInt(i, 0) ?: 0,
                        precipMm = precs?.optDouble(i, 0.0) ?: 0.0,
                        weatherCode = codes?.optInt(i, -1) ?: -1
                    )
                )
                i++
            }
        }
        val nextHourProb = probs?.optInt(startIdx + 1, 0) ?: probs?.optInt(startIdx, 0)

        return WeatherInfo(
            temperatureC = temp,
            apparentC = feels,
            weatherCode = code,
            description = describe(code),
            icon = icon(code, isDay),
            windKmh = wind,
            windGustKmh = gust,
            windDirectionDeg = dir,
            precipitationMm = precip,
            precipProbabilityNextHour = nextHourProb,
            visibilityM = vis,
            humidity = humidity,
            isDay = isDay,
            roadRisk = roadRisk(temp, code, gust, vis, precip, nextHourProb),
            hourly = nextHours,
            updatedAtMs = System.currentTimeMillis()
        )
    }

    fun describe(code: Int): String = when (code) {
        0 -> "Clear sky"
        1 -> "Mainly clear"
        2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Fog"
        51, 53, 55 -> "Drizzle"
        56, 57 -> "Freezing drizzle"
        61 -> "Light rain"
        63 -> "Rain"
        65 -> "Heavy rain"
        66, 67 -> "Freezing rain"
        71, 73, 75 -> "Snowfall"
        77 -> "Snow grains"
        80, 81 -> "Rain showers"
        82 -> "Heavy rain showers"
        85, 86 -> "Snow showers"
        95 -> "Thunderstorm"
        96, 99 -> "Thunderstorm with hail"
        else -> "Unknown"
    }

    fun icon(code: Int, isDay: Boolean): String = when (code) {
        0 -> if (isDay) "☀️" else "🌙"
        1, 2 -> if (isDay) "⛅" else "☁️"
        3 -> "☁️"
        45, 48 -> "🌫️"
        51, 53, 55, 56, 57 -> "🌦️"
        61, 63, 65, 66, 67, 80, 81, 82 -> "🌧️"
        71, 73, 75, 77, 85, 86 -> "❄️"
        95, 96, 99 -> "⛈️"
        else -> "🌡️"
    }

    fun roadRisk(tempC: Double, code: Int, gustKmh: Double, visibilityM: Double?, precipMm: Double, nextHourProb: Int?): String? {
        val icyCode = code in listOf(56, 57, 66, 67, 71, 73, 75, 77, 85, 86)
        val rainNow = code in 51..67 || code in 80..82 || precipMm > 0.2
        return when {
            (tempC <= 1.5 && (icyCode || rainNow || (nextHourProb ?: 0) >= 50)) -> "Risk of slippery roads (ice/snow)"
            code in listOf(45, 48) || (visibilityM != null && visibilityM < 1000.0) -> "Fog – reduced visibility"
            code in listOf(95, 96, 99) -> "Thunderstorm – seek shelter"
            code in listOf(65, 82) -> "Heavy rain – poor visibility"
            gustKmh >= 70.0 -> "Strong wind gusts ${gustKmh.toInt()} km/h"
            code in 71..77 || code in 85..86 -> "Snowfall – slippery roads"
            else -> null
        }
    }
}
