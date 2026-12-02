package com.huertointeligente.app.data.remote

import android.util.Log
import com.huertointeligente.app.data.model.Huerto
import com.huertointeligente.app.data.model.SensorReading
import com.huertointeligente.app.util.DeviceUrlHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Origen de las lecturas de sensores. Lanza excepción si no se puede leer. */
interface SensorDataSource {
    suspend fun read(huerto: Huerto): SensorReading
}

/**
 * Lee el JSON del dispositivo (ESP32-S por Firebase Realtime Database o HTTP).
 *
 * Formato ESP32 Firebase:
 * {"adc":2745,"air_humidity":87,"air_temp":26.7,"battery_percent":95,"battery_voltage":4.15,"battery_real":true,
 *  "estado":"Optimo","accion_riego":"NO REGAR (OK)","evaporacion":"MED","clima_estado":"CLIMA SANO","rssi":-54,"soil_moisture":55,"timestamp":1795585290867}
 */
class HttpDataSource : SensorDataSource {

    override suspend fun read(huerto: Huerto): SensorReading = fetch(huerto.deviceUrl, huerto.id)

    suspend fun fetch(url: String, huertoId: Long): SensorReading = withContext(Dispatchers.IO) {
        val targetUrl = if (!url.startsWith("http")) {
            val deviceId = DeviceUrlHelper.extractDeviceId(url) ?: url
            DeviceUrlHelper.buildActualUrl(deviceId)
        } else {
            url.trim()
        }

        Log.d("HuertoDebug", "HttpDataSource: URL consultada -> $targetUrl")
        require(targetUrl.isNotEmpty()) { "El huerto no tiene URL de dispositivo ni ID vinculado" }

        val conn = URL(targetUrl).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            conn.requestMethod = "GET"
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            Log.d("HuertoDebug", "HttpDataSource: Código HTTP recibido -> $code")
            if (code !in 200..299) error("HTTP $code")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            Log.d("HuertoDebug", "HttpDataSource: JSON recibido -> $body")
            parse(body, huertoId)
        } finally {
            conn.disconnect()
        }
    }

    internal fun parse(body: String, huertoId: Long): SensorReading {
        val text = body.trim()
        if (text.isEmpty() || text == "null") error("El dispositivo no devolvió datos")
        val j = JSONObject(text)

        val now = System.currentTimeMillis()
        var ts = j.optLong("timestamp", 0L)
        if (ts in 1 until 100_000_000_000L) {
            ts *= 1000L          // segundos -> milisegundos
        }
        // Conservar el timestamp real enviado por Firebase / ESP32 para calcular la frescura del dato
        if (ts <= 0L) {
            ts = now
        }

        val soilMoisture = j.optDouble("soil_moisture", -1.0).toFloat().takeIf { it >= 0f } ?: 0f
        val airTemp = if (j.has("air_temp") && !j.isNull("air_temp")) j.getDouble("air_temp").toFloat() else Float.NaN
        val airHumidity = if (j.has("air_humidity") && !j.isNull("air_humidity")) j.getDouble("air_humidity").toFloat().coerceIn(0f, 100f) else Float.NaN
        
        val batteryPercent = if (j.has("battery_percent") && !j.isNull("battery_percent")) j.getInt("battery_percent")
            else if (j.has("battery") && !j.isNull("battery")) j.getInt("battery") else -1
            
        val batteryVoltage = if (j.has("battery_voltage") && !j.isNull("battery_voltage")) j.getDouble("battery_voltage").toFloat() else Float.NaN
        val batteryReal = if (j.has("battery_real")) j.getBoolean("battery_real") else null

        val estado = j.optString("estado", "").ifEmpty { null }
        val accionRiego = j.optString("accion_riego", "").ifEmpty { null }
        val evaporacion = j.optString("evaporacion", "").ifEmpty { null }
        val climaEstado = j.optString("clima_estado", "").ifEmpty { null }
        val adc = j.optInt("adc", -1)
        val rssi = j.optInt("rssi", 0)

        val soilTemp = Float.NaN

        Log.d("HuertoDebug", "HttpDataSource Mapped -> soilMoisture=$soilMoisture, airTemp=$airTemp, airHumidity=$airHumidity, bat=$batteryPercent, batV=$batteryVoltage, real=$batteryReal, accion=$accionRiego, clima=$climaEstado, ts=$ts")

        return SensorReading(
            huertoId = huertoId,
            timestamp = ts,
            soilMoisture = soilMoisture,
            soilTemp = soilTemp,
            airTemp = airTemp,
            airHumidity = airHumidity,
            battery = batteryPercent,
            batteryVoltage = batteryVoltage,
            batteryReal = batteryReal,
            estado = estado,
            accionRiego = accionRiego,
            evaporacion = evaporacion,
            climaEstado = climaEstado,
            adc = adc,
            rssi = rssi,
            simulated = false
        )
    }
}

/**
 * Genera datos realistas para el modo demostración. Es determinista:
 * el mismo (huerto, instante) produce siempre la misma lectura.
 */
object SimulatedDataSource : SensorDataSource {

    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR

    override suspend fun read(huerto: Huerto): SensorReading =
        generate(huerto.id, System.currentTimeMillis())

    fun generate(huertoId: Long, t: Long): SensorReading {
        val id = huertoId.coerceAtLeast(0L)
        val variant = (id % 3L).toInt()

        val tzOffset = TimeZone.getDefault().getOffset(t)
        val msOfDay = ((t + tzOffset) % DAY + DAY) % DAY
        val localHour = msOfDay / HOUR.toDouble()

        val airTemp = 20.0 + variant * 0.9 +
            4.5 * sin(2 * PI * (localHour - 9.0) / 24.0) +
            noise(t / 300_000L + id) * 0.4

        val airHum = (86.0 - (airTemp - 16.0) * 2.6 + noise(t / 420_000L + id * 17) * 2.0)
            .coerceIn(35.0, 98.0)

        val soilTemp = 21.0 + variant * 0.5 +
            3.2 * sin(2 * PI * (localHour - 12.0) / 24.0) +
            noise(t / 900_000L + id * 5) * 0.1

        val period = (30 + variant * 6) * HOUR
        val phase = ((t + id * 7 * HOUR) % period).toDouble() / period.toDouble()
        val soil = 80.0 - 44.0 * phase.pow(0.85) + noise(t / 600_000L + id * 31) * 0.8

        val batteryPeriod = 6 * DAY
        val batPhase = ((t + id * 3 * HOUR) % batteryPeriod).toDouble() / batteryPeriod.toDouble()
        val battery = (100.0 - 85.0 * batPhase).roundToInt()

        val rssi = (-58.0 + noise(t / 900_000L + id * 3) * 7.0).roundToInt()

        return SensorReading(
            huertoId = id,
            timestamp = t,
            soilMoisture = soil.toFloat().coerceIn(0f, 100f),
            soilTemp = soilTemp.toFloat(),
            airTemp = airTemp.toFloat(),
            airHumidity = airHum.toFloat(),
            battery = battery,
            batteryVoltage = 4.12f,
            batteryReal = true,
            estado = if (soil < 40) "Seco" else "Optimo",
            accionRiego = if (soil < 40) "REGAR PRONTO" else "NO REGAR (OK)",
            evaporacion = "MED",
            climaEstado = "CLIMA SANO",
            rssi = rssi,
            simulated = true
        )
    }

    private fun noise(seed: Long): Double {
        val x = sin(seed * 12.9898) * 43758.5453
        return (x - floor(x)) * 2.0 - 1.0
    }
}
