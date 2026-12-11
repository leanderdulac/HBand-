package com.example.data.hband

import com.example.data.model.BloodPressure
import com.example.data.model.HBandTelemetry

/**
 * Filtro de leitura do relógio antes de qualquer envio ao Core.
 *
 * O firmware do VE30 (SDK Veepoo) informa, junto com cada medição ao vivo,
 * se o sensor perdeu contato com a pele (FC: STATE_HEART_WEAR_ERROR, SpO2:
 * UNPASS_WEAR, PA: STATE_BP_WEAR_OFF) e se a medição ainda está em curso
 * (PA com progresso < 100). No histórico, cada pacote Origin traz `wear`
 * (0 = fora do pulso). Aqui essas marcas viram decisão; nada é inventado.
 *
 * Recebe nomes de enum (String) para ficar testável sem rádio.
 */
object WatchReadingFilter {
    enum class Verdict { ACCEPT, WEAR_OFF, NOT_FINAL, BUSY, OUT_OF_RANGE }

    /** PA de mesmo ciclo de medição (FC → SpO2 → PA → VFC leva ~2,5 min). */
    const val BP_SAME_CYCLE_MS = 3 * 60 * 1000L

    const val BP_METHOD_PUBLIC = "ppg_public"
    const val BP_METHOD_PRIVATE = "ppg_private"

    fun heart(statusName: String?, bpm: Int): Verdict = when (statusName) {
        "STATE_HEART_WEAR_ERROR" -> Verdict.WEAR_OFF
        "STATE_HEART_BUSY", "STATE_LOW_BATTERY" -> Verdict.BUSY
        else -> if (bpm in 30..240) Verdict.ACCEPT else Verdict.OUT_OF_RANGE
    }

    fun spo2(deviceStateName: String?, value: Int): Verdict = when (deviceStateName) {
        "UNPASS_WEAR" -> Verdict.WEAR_OFF
        "CHARGING", "CHARG_LOW" -> Verdict.BUSY
        else -> if (value in 50..100) Verdict.ACCEPT else Verdict.OUT_OF_RANGE
    }

    fun bloodPressure(
        statusName: String?,
        haveProgress: Boolean,
        progress: Int,
        systolic: Int,
        diastolic: Int,
    ): Verdict = when (statusName) {
        "STATE_BP_WEAR_OFF" -> Verdict.WEAR_OFF
        "STATE_BP_BUSY", "STATE_BP_LOW_BATTERY", "STATE_BP_CHARGING" -> Verdict.BUSY
        else -> when {
            // Valor parcial enquanto o relógio ainda mede não é resultado.
            haveProgress && progress < 100 -> Verdict.NOT_FINAL
            systolic !in 60..240 || diastolic !in 30..160 || systolic <= diastolic -> Verdict.OUT_OF_RANGE
            else -> Verdict.ACCEPT
        }
    }

    /** `OriginData.wear` do histórico: 0 = fora do pulso; 1/2 = em uso; outro = desconhecido. */
    fun originWorn(wear: Int): Boolean? = when (wear) {
        0 -> false
        1, 2 -> true
        else -> null
    }

    /**
     * Fora do pulso, FC/PA/SpO2/temperatura não são medição do paciente: ficam zeradas
     * (o app nunca envia zero). Passos, calorias, distância e sono continuam.
     */
    fun withoutOffWristVitals(telemetry: HBandTelemetry): HBandTelemetry {
        if (telemetry.wearStatus != false) return telemetry
        return telemetry.copy(
            heartRate = 0,
            bloodPressure = BloodPressure(0, 0),
            spO2 = 0,
            temperatureCelsius = 0f,
            hrvScore = 0,
            bpObservedAtMs = 0L,
            bpMethod = null,
        )
    }

    /**
     * PA só vai ao Core quando foi medida no mesmo ciclo do quadro enviado. A PA
     * guardada para a tela (até 1 h) não pode voltar ao servidor como medição nova.
     */
    fun bpBelongsToSnapshot(snapshotMs: Long, bpObservedAtMs: Long): Boolean {
        if (bpObservedAtMs <= 0L) return true // quadro do histórico/antigo: PA é do próprio pacote
        if (snapshotMs <= 0L) return false
        val age = snapshotMs - bpObservedAtMs
        return age in -5_000L..BP_SAME_CYCLE_MS
    }
}
