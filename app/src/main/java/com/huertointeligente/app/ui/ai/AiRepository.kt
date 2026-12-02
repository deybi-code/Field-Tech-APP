package com.huertointeligente.app.ui.ai

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Base64
import android.util.Log
import com.huertointeligente.app.data.model.Huerto
import com.huertointeligente.app.data.model.SensorReading
import com.huertointeligente.app.domain.Analyzer
import com.huertointeligente.app.domain.Crops
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

data class AiMessage(
    val sender: Sender,
    val text: String,
    val imageBitmap: Bitmap? = null,
    val timestamp: Long = System.currentTimeMillis()
) {
    enum class Sender { USER, AI }
}

/**
 * Repositorio de la IA Agrónoma Multimodal FieldTech.
 * Conectado a la API de Groq Cloud para responder de forma abierta, directa y humana a cualquier consulta del usuario.
 */
class AiRepository {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    private val chatHistory = mutableListOf<JSONObject>()

    fun clearChat() {
        synchronized(chatHistory) {
            chatHistory.clear()
        }
    }

    suspend fun sendMessage(
        userText: String,
        imageBitmap: Bitmap?,
        huerto: Huerto?,
        reading: SensorReading?,
        cropName: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val key = AiConfig.GROQ_API_KEY.trim()
        val hasRealKey = key.isNotEmpty() &&
                !key.contains("PON_TU_API_KEY_AQUI") &&
                !key.contains("PEGA_TU_CLAVE")

        if (hasRealKey) {
            Log.d("HuertoDebug", "AiRepository: Enviando consulta a API Groq Cloud...")
            val apiResult = try {
                callCloudVisionApi(userText, imageBitmap, huerto, reading, cropName, key)
            } catch (e: Exception) {
                val reason = if (e is java.io.IOException) "Sin conexión a internet" else (e.message ?: "Error desconocido")
                Log.d("HuertoDebug", "AiRepository: Error en llamada API Cloud -> $reason")
                Result.failure<String>(Exception(reason))
            }
            if (apiResult.isSuccess) {
                val reply = cleanAsterisks(apiResult.getOrThrow())
                return@withContext Result.success(reply)
            } else {
                val err = apiResult.exceptionOrNull()?.message ?: "Error de red"
                val localReply = generateLocalAgronomicResponse(userText, imageBitmap, huerto, reading, cropName)
                return@withContext Result.success("🤖 [Modo local - Fallback red: $err]\n\n$localReply")
            }
        }

        Log.d("HuertoDebug", "AiRepository: No hay API Key configurada en local.properties. Ejecutando Modo Local.")
        kotlinx.coroutines.delay(300)
        val localReply = generateLocalAgronomicResponse(userText, imageBitmap, huerto, reading, cropName)
        val notice = "🤖 [Modo local activo]\n\n"
        Result.success(notice + localReply)
    }

    private fun callCloudVisionApi(
        userText: String,
        imageBitmap: Bitmap?,
        huerto: Huerto?,
        reading: SensorReading?,
        cropName: String,
        key: String,
        overrideModel: String? = null
    ): Result<String> {
        val targetModel = overrideModel ?: if (imageBitmap != null) AiConfig.VISION_MODEL else AiConfig.TEXT_MODEL
        val huertoName = huerto?.name ?: "Lote 1"
        val location = huerto?.location ?: "La Libertad, Perú"
        val sm = reading?.soilMoisture?.let { "%.1f%%".format(it) } ?: "Sin datos"
        val at = reading?.airTemp?.let { "%.1f°C".format(it) } ?: "Sin datos"
        val ah = reading?.airHumidity?.let { "%.1f%%".format(it) } ?: "Sin datos"
        val vpdVal = reading?.let { Analyzer.vpd(it.airTemp, it.airHumidity) }?.let { "%.2f kPa".format(it) } ?: "Sin datos"

        val systemPrompt = """
            Eres un ingeniero agrónomo experto, cercano y respetuoso llamado "Asesor FieldTech".
            Atiendes cualquier consulta del usuario (cultivos, siembra, floración, fructificación, tiempos de cosecha, riego, fotos de plantas/frutas y preguntas generales de agricultura o del dispositivo).

            [REGLAS DE RESPUESTA]
            1. Directo y al grano: Ve directo a la respuesta sin rodeos ni textos de relleno innecesariamente largos.
            2. Tono humano, experto y cordial: Saluda amablemente y usa un trato cercano (ej. "Con gusto, mira...", "Te comento...").
            3. Estimaciones realistas con fundamento: Cuando pregunten por tiempos (ej. siembra, fructificación, germinación o cosecha), NUNCA digas "no sé". Entrega siempre una estimación agronómica realista fundamentada en datos, explicando brevemente los factores clave (clima, tipo de semilla, riego, luz).
            4. Contexto del lote: Incorpora los datos de los sensores si aplican.

            [DATOS EN TIEMPO REAL DEL HUERTO]
            - Lote: $huertoName ($location)
            - Cultivo: $cropName
            - Humedad de Suelo: $sm | Temp. Aire: $at | Humedad Aire: $ah | Estrés Hídrico (VPD): $vpdVal
        """.trimIndent()

        val promptFinal = userText.ifEmpty { "Analiza detalladamente esta imagen de mi cultivo o planta y dime qué observas y qué me recomiendas." }

        val jsonBody = JSONObject().apply {
            val messagesArray = JSONArray()

            messagesArray.put(JSONObject().apply {
                put("role", "system")
                put("content", systemPrompt)
            })

            if (imageBitmap != null) {
                put("model", targetModel)
                val base64Img = bitmapToBase64(imageBitmap)
                val userContentArray = JSONArray().apply {
                    put(JSONObject().apply {
                        put("type", "text")
                        put("text", promptFinal)
                    })
                    if (base64Img.isNotEmpty()) {
                        put(JSONObject().apply {
                            put("type", "image_url")
                            put("image_url", JSONObject().apply {
                                put("url", "data:image/jpeg;base64,$base64Img")
                            })
                        })
                    }
                }
                messagesArray.put(JSONObject().apply {
                    put("role", "user")
                    put("content", userContentArray)
                })
            } else {
                put("model", targetModel)
                synchronized(chatHistory) {
                    for (msg in chatHistory) {
                        messagesArray.put(msg)
                    }
                }
                messagesArray.put(JSONObject().apply {
                    put("role", "user")
                    put("content", promptFinal)
                })
            }
            put("messages", messagesArray)
            put("temperature", 0.5)
        }

        val requestBody = jsonBody.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder()
            .url("https://api.groq.com/openai/v1/chat/completions")
            .addHeader("Authorization", "Bearer $key")
            .addHeader("Content-Type", "application/json")
            .post(requestBody)
            .build()

        client.newCall(request).execute().use { response ->
            val responseString = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                if (response.code in listOf(404, 400) && overrideModel == null) {
                    Log.d("HuertoDebug", "Modelo $targetModel devolvió ${response.code}. Reintentando automáticamente con ${AiConfig.FALLBACK_TEXT_MODEL}...")
                    return callCloudVisionApi(userText, imageBitmap, huerto, reading, cropName, key, AiConfig.FALLBACK_TEXT_MODEL)
                }
                val reason = when (response.code) {
                    401 -> "Error 401: API Key de Groq inválida o revocada"
                    403 -> "Error 403: Acceso denegado a Groq API"
                    400, 404 -> "Error ${response.code}: Modelo $targetModel no disponible"
                    429 -> "Error 429: Límite de cuota alcanzado en Groq"
                    else -> "HTTP ${response.code}"
                }
                return Result.failure(Exception(reason))
            }

            val jsonResponse = JSONObject(responseString)
            val choices = jsonResponse.getJSONArray("choices")
            val replyText = choices.getJSONObject(0).getJSONObject("message").getString("content").trim()

            if (imageBitmap == null) {
                synchronized(chatHistory) {
                    chatHistory.add(JSONObject().apply {
                        put("role", "user")
                        put("content", promptFinal)
                    })
                    chatHistory.add(JSONObject().apply {
                        put("role", "assistant")
                        put("content", replyText)
                    })
                    while (chatHistory.size > 20) {
                        chatHistory.removeAt(0)
                        chatHistory.removeAt(0)
                    }
                }
            }

            return Result.success(replyText)
        }
    }

    private fun bitmapToBase64(rawBitmap: Bitmap): String {
        return try {
            val softwareBitmap = if (rawBitmap.config == Bitmap.Config.HARDWARE) {
                rawBitmap.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                rawBitmap
            } ?: rawBitmap

            val stream = ByteArrayOutputStream()
            val maxDim = 800
            val scaled = if (softwareBitmap.width > maxDim || softwareBitmap.height > maxDim) {
                val ratio = Math.min(maxDim.toFloat() / softwareBitmap.width, maxDim.toFloat() / softwareBitmap.height)
                Bitmap.createScaledBitmap(softwareBitmap, (softwareBitmap.width * ratio).toInt(), (softwareBitmap.height * ratio).toInt(), true)
            } else {
                softwareBitmap
            }
            scaled.compress(Bitmap.CompressFormat.JPEG, 80, stream)
            Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
        } catch (_: Exception) {
            ""
        }
    }

    /**
     * Respuesta agronómica local basada en datos reales del sensor y estimaciones agrícolas.
     */
    private fun generateLocalAgronomicResponse(
        prompt: String,
        bitmap: Bitmap?,
        huerto: Huerto?,
        reading: SensorReading?,
        cropName: String
    ): String {
        val sm = reading?.soilMoisture ?: -1f
        val at = reading?.airTemp ?: -1f
        val ah = reading?.airHumidity ?: -1f
        val vpd = reading?.let { Analyzer.vpd(it.airTemp, it.airHumidity) } ?: -1f
        val huertoName = huerto?.name ?: "tu lote"
        val lowerPrompt = prompt.lowercase()
        val crop = Crops.forHuerto(huerto)

        if (bitmap != null) {
            val analysis = analyzeBitmapPixels(bitmap)
            return when {
                analysis.brightness < 40 -> {
                    "📷 Con gusto te comento: La fotografía tiene muy baja iluminación (brillo: ${analysis.brightness}/255). Te sugiero capturar la foto con buena luz solar para evaluar detalladamente el estado del follaje o fruto de $cropName."
                }
                analysis.greenRatio > 0.35 -> {
                    "🌿 Te comento: En la imagen se aprecia vegetación verde saludable en tu cultivo de $cropName (cobertura clorofílica del %.1f%%). El nivel hídrico del suelo es de ${if (sm >= 0) "%.1f%%".format(sm) else "normal"}. El cultivo muestra un desarrollo foliar óptimo.".format(analysis.greenRatio * 100)
                }
                else -> {
                    "📷 Con gusto: Analicé la fotografía. La muestra presenta tonos estables. Si deseas un diagnóstico de floración, frutos o plagas, por favor toma una foto en primer plano de las hojas o ramas."
                }
            }
        }

        val reply = when {
            lowerPrompt.contains("semilla") || lowerPrompt.contains("planto") || lowerPrompt.contains("fruto") || lowerPrompt.contains("cuanto tiempo") || lowerPrompt.contains("cuánto tiempo") || lowerPrompt.contains("cosecha") -> {
                "🌱 Te comento: La mayoría de hortalizas y frutales germinan entre 7 y 14 días. Para dar frutos, el tiempo estimado varía según la especie:\n" +
                        "• Hortalizas pequeñas (tomate, pimiento): 60 a 90 días desde la siembra.\n" +
                        "• Cultivos como $cropName: La cosecha principal suele iniciar entre 3 a 5 meses en condiciones óptimas.\n" +
                        "Mantén la humedad del suelo entre ${crop.soil.min}% y ${crop.soil.max}% y asegúrate de que reciban al menos 6 horas de sol diario."
            }
            lowerPrompt.contains("regar") || lowerPrompt.contains("riego") || lowerPrompt.contains("agua") || lowerPrompt.contains("debo regar") -> {
                val advice = when {
                    sm < crop.soil.min -> "⚠️ La humedad de tu suelo está en %.1f%% (por debajo del mínimo recomendado de ${crop.soil.min}%%). Sí, te sugiero regar ahora para evitar estrés en tus $cropName.".format(sm)
                    sm > crop.soil.max -> "💧 La humedad está elevada (%.1f%%, superior a ${crop.soil.max}%%). Conviene esperar a que se filtre el agua antes de regar nuevamente.".format(sm)
                    else -> "✅ La humedad del suelo está perfecta (%.1f%%, dentro del rango ideal ${crop.soil.min}%% - ${crop.soil.max}%%). Tus $cropName están en excelente estado.".format(sm)
                }
                "💧 Con gusto, revisé el riego en $huertoName:\n\n$advice"
            }
            lowerPrompt.contains("cultivo") || lowerPrompt.contains("como esta") || lowerPrompt.contains("estado") || lowerPrompt.contains("resumen") -> {
                val vpdStr = if (vpd >= 0f) "%.2f kPa".format(vpd) else "--"
                "📊 Resumen de tu lote $huertoName ($cropName):\n\n" +
                        "• Humedad Suelo: ${if (sm >= 0) "%.1f%%".format(sm) else "--"} (Ideal: ${crop.soil.min}-${crop.soil.max}%)\n" +
                        "• Temp. Ambiente: ${if (at >= -50f) "%.1f°C".format(at) else "--"}\n" +
                        "• Humedad Aire: ${if (ah >= 0f) "%.1f%%".format(ah) else "--"}\n" +
                        "• Estrés Hídrico (VPD): $vpdStr\n\n" +
                        "Tus sensores están funcionando correctamente."
            }
            lowerPrompt.contains("vpd") || lowerPrompt.contains("estres") || lowerPrompt.contains("hidrico") -> {
                val vpdStr = if (vpd >= 0f) "%.2f kPa".format(vpd) else "Calculando..."
                "🌡️ Te comento sobre el Estrés Hídrico (VPD):\n\n" +
                        "El valor actual es de $vpdStr. Indica la demanda de transpiración del ambiente:\n" +
                        "• < 0.4 kPa: Ambiente muy húmedo.\n" +
                        "• 0.4 a 1.6 kPa: Rango ideal para desarrollo foliar y fotosíntesis.\n" +
                        "• > 1.6 kPa: Ambiente seco; requiere vigilancia del riego."
            }
            else -> {
                "🌾 Con gusto te ayudo con tu consulta para $cropName en $huertoName:\n\n" +
                        "• Humedad Suelo actual: ${if (sm >= 0) "%.1f%%".format(sm) else "--"}\n" +
                        "• Temp. Ambiente actual: ${if (at >= -50f) "%.1f°C".format(at) else "--"}\n\n" +
                        "Puedes preguntarme sobre tiempos de siembra, germinación, riego, fertilización o enviarme una foto de tus plantas."
            }
        }
        return cleanAsterisks(reply)
    }

    private fun cleanAsterisks(text: String): String {
        return text.replace("**", "").replace("__", "").trim()
    }

    private data class ImageAnalysisResult(
        val brightness: Int,
        val greenRatio: Float,
        val redRatio: Float
    )

    private fun analyzeBitmapPixels(rawBitmap: Bitmap): ImageAnalysisResult {
        val bitmap = try {
            if (rawBitmap.config == Bitmap.Config.HARDWARE) {
                rawBitmap.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                rawBitmap
            }
        } catch (_: Exception) {
            rawBitmap
        } ?: return ImageAnalysisResult(120, 0.5f, 0.1f)

        val scaled = try {
            Bitmap.createScaledBitmap(bitmap, 80, 80, false)
        } catch (_: Exception) {
            bitmap
        }

        var totalR = 0L
        var totalG = 0L
        var totalB = 0L
        var greenPixels = 0
        var redPixels = 0
        val total = scaled.width * scaled.height

        try {
            for (y in 0 until scaled.height) {
                for (x in 0 until scaled.width) {
                    val pixel = scaled.getPixel(x, y)
                    val r = Color.red(pixel)
                    val g = Color.green(pixel)
                    val b = Color.blue(pixel)

                    totalR += r
                    totalG += g
                    totalB += b

                    if (g > r + 15 && g > b + 15) {
                        greenPixels++
                    } else if (r > g + 20 && r > b + 20) {
                        redPixels++
                    }
                }
            }
        } catch (_: Exception) {
            return ImageAnalysisResult(120, 0.5f, 0.1f)
        }

        val avgBrightness = ((totalR + totalG + totalB) / (3 * total).coerceAtLeast(1)).toInt()
        val gRatio = greenPixels.toFloat() / total.coerceAtLeast(1)
        val rRatio = redPixels.toFloat() / total.coerceAtLeast(1)

        return ImageAnalysisResult(avgBrightness, gRatio, rRatio)
    }
}
