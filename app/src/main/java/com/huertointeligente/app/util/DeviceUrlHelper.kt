package com.huertointeligente.app.util

object DeviceUrlHelper {

    /**
     * Normaliza cualquier entrada de QR o texto para obtener un deviceId limpio de 12 caracteres hexadecimales.
     * Ejemplo: "A4:CF:12:98:B1:02", "fieldtech:a4cf1298b102", "https://.../dispositivos/a4cf1298b102/actual" -> "a4cf1298b102"
     */
    fun extractDeviceId(input: String): String? {
        val clean = input.trim()
        if (clean.isEmpty()) return null

        val stripped = clean.replace(":", "").replace("-", "").replace(" ", "").lowercase()
        val macRegex = Regex("([a-f0-9]{12})")
        macRegex.find(stripped)?.let {
            val found = it.groupValues[1]
            if (found != "000000000000" && found != "fffffffff") {
                return found
            }
        }
        return null
    }

    fun buildActualUrl(deviceId: String): String {
        val cleanId = extractDeviceId(deviceId) ?: deviceId
        return "https://huerto-inteligente-cc5bd-default-rtdb.firebaseio.com/dispositivos/$cleanId/actual.json"
    }

    fun buildHistoryUrl(deviceId: String): String {
        val cleanId = extractDeviceId(deviceId) ?: deviceId
        return "https://huerto-inteligente-cc5bd-default-rtdb.firebaseio.com/dispositivos/$cleanId/historial.json?orderBy=\"\$key\"&limitToLast=144"
    }
}
