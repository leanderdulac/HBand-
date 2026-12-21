package com.example.data.model

import com.squareup.moshi.JsonClass

data class HBandDevice(
    val deviceId: String = "HBAND-B57-89A4",
    val name: String = "HBand V100 Pro",
    val macAddress: String = "E4:A8:B6:12:89:A4",
    val batteryLevel: Int? = null,
    val batteryIsSimulated: Boolean = false,
    /** Quando [batteryLevel] foi lido do relógio (epoch ms). Nulo = momento desconhecido. */
    val batteryUpdatedAtMillis: Long? = null,
    val rssi: Int = -58,
    val isConnected: Boolean = true,
    val firmwareVersion: String = "v2.4.12-HBand"
) {
    fun withUnknownBattery(connected: Boolean = isConnected): HBandDevice = copy(
        isConnected = connected,
        batteryLevel = null,
        batteryIsSimulated = false,
        batteryUpdatedAtMillis = null,
    )

    /** Desconectado, mas mostrando a última carga que ESTE relógio informou (se houver). */
    fun disconnectedWithBattery(last: RememberedWatchBattery?): HBandDevice = copy(
        isConnected = false,
        batteryLevel = last?.percent,
        batteryIsSimulated = false,
        batteryUpdatedAtMillis = last?.atMillis,
    )
}

/** Última carga lida de um relógio, guardada no aparelho para aparecer mesmo desconectado. */
data class RememberedWatchBattery(val percent: Int, val atMillis: Long)

data class BloodPressure(
    val systolic: Int = 0,
    val diastolic: Int = 0
)

data class SleepSummary(
    val deepSleepMinutes: Int = 0,
    val lightSleepMinutes: Int = 0,
    val awakeMinutes: Int = 0
) {
    val totalSleepMinutes: Int get() = deepSleepMinutes + lightSleepMinutes + awakeMinutes
}

data class HBandTelemetry(
    val deviceId: String = "HBAND-B57-89A4",
    val deviceModel: String = "HBand V100 Pro",
    val timestamp: String,
    val heartRate: Int,
    val bloodPressure: BloodPressure,
    val spO2: Int,
    val temperatureCelsius: Float,
    val steps: Int,
    val calories: Float,
    val distanceMeters: Float,
    val hrvScore: Int,
    val sleepSummary: SleepSummary,
    // true somente quando os valores vieram de um pacote GATT real do dispositivo;
    // false para snapshots gerados por spot-check manual ou pelo simulador de teste.
    val isRealSensorData: Boolean = false,
    // Uso no pulso informado pelo próprio relógio (null = relógio não informou).
    val wearStatus: Boolean? = null,
    // Instante (epoch ms) da última medição nova de FC/SpO2/PA/VFC deste quadro ao vivo.
    // 0 = quadro sem essa marca (histórico ou caminho antigo).
    val measurementObservedAtMs: Long = 0L,
    // Instante em que a PA deste quadro foi medida (0 = a PA é do próprio pacote).
    val bpObservedAtMs: Long = 0L,
    // Modo de PA do relógio: "ppg_public" (modelo geral) ou "ppg_private" (calibrado com manguito).
    val bpMethod: String? = null,
)

@JsonClass(generateAdapter = true)
data class HealthCheckResponse(
    val status: String? = "ok",
    val timestamp: String? = null,
    val service: String? = "healthtech-secure-api",
    val version: String? = "1.0.0"
)

@JsonClass(generateAdapter = true)
data class RedeemLinkCodeRequest(
    val code: String,
    val device_id: String,
)

@JsonClass(generateAdapter = true)
data class RedeemLinkCodeResponse(
    val ok: Boolean = false,
    val status: String = "",
    val patient_id: String? = null,
    val device_id: String? = null,
)

@JsonClass(generateAdapter = true)
data class IngestResponse(
    val success: Boolean = true,
    val message: String? = "Wearable telemetry ingested successfully",
    val id: String? = null,
    val processedAt: String? = null,
    val ingest_status: String? = null,
    val duplicate: Boolean? = null,
    val client_reading_id: String? = null,
    val reading_id: String? = null,
    val patient_id: String? = null,
)
