package com.example.data.hband

import com.example.data.ingest.IngestDeduper
import com.example.data.ingest.IngestPayloadMapper
import com.example.data.model.BloodPressure
import com.example.data.model.HBandTelemetry
import com.example.data.model.SleepSummary
import com.veepoo.protocol.model.datas.OriginData
import com.veepoo.protocol.model.datas.TimeData
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.example.data.hband.WatchReadingFilter.Verdict as v

/** Dados sintéticos. Filtro do relógio → app → payload do Core, sem rádio. */
class WatchReadingFilterTest {


    @Test fun `heart wear error from firmware is off wrist, not a reading`() {
        assertEquals(v.WEAR_OFF, WatchReadingFilter.heart("STATE_HEART_WEAR_ERROR", 72))
        assertEquals(v.BUSY, WatchReadingFilter.heart("STATE_HEART_BUSY", 72))
        assertEquals(v.ACCEPT, WatchReadingFilter.heart("STATE_HEART_NORMAL", 72))
        assertEquals(v.ACCEPT, WatchReadingFilter.heart(null, 72))
        assertEquals(v.OUT_OF_RANGE, WatchReadingFilter.heart("STATE_HEART_NORMAL", 0))
    }

    @Test fun `spo2 unpass wear is off wrist`() {
        assertEquals(v.WEAR_OFF, WatchReadingFilter.spo2("UNPASS_WEAR", 97))
        assertEquals(v.ACCEPT, WatchReadingFilter.spo2("DETECT_SP", 97))
        assertEquals(v.OUT_OF_RANGE, WatchReadingFilter.spo2("DETECT_SP", 0))
    }

    @Test fun `bp only counts when final, worn and coherent`() {
        assertEquals(v.WEAR_OFF, WatchReadingFilter.bloodPressure("STATE_BP_WEAR_OFF", true, 100, 120, 80))
        assertEquals(v.NOT_FINAL, WatchReadingFilter.bloodPressure("STATE_BP_NORMAL", true, 60, 120, 80))
        assertEquals(v.ACCEPT, WatchReadingFilter.bloodPressure("STATE_BP_NORMAL", true, 100, 120, 80))
        assertEquals(v.ACCEPT, WatchReadingFilter.bloodPressure("STATE_BP_NORMAL", false, 0, 120, 80))
        assertEquals(v.OUT_OF_RANGE, WatchReadingFilter.bloodPressure("STATE_BP_NORMAL", false, 0, 80, 90))
        assertEquals(v.BUSY, WatchReadingFilter.bloodPressure("STATE_BP_CHARGING", false, 0, 120, 80))
    }

    @Test fun `off wrist history packet keeps steps and drops vitals only with wear detection on`() {
        val origin = OriginData().apply {
            date = "2026-12-10"
            setmTime(TimeData(2026, 12, 10, 8, 15, 0))
            rateValue = 118
            highValue = 165
            lowValue = 100
            stepValue = 40
            wear = 0
        }
        val off = VeepooHistoryMapper.fromOrigin(origin, "AA:BB", "VE30", "ppg_public", wearDetectActive = true)!!
        assertEquals(false, off.telemetry.wearStatus)
        assertEquals(0, off.telemetry.heartRate)
        assertEquals(0, off.telemetry.bloodPressure.systolic)
        assertEquals(40, off.telemetry.steps)
        assertFalse(IngestPayloadMapper.isIngestible(off.telemetry))

        // Sem a detecção ligada, wear = 0 não prova nada: o pacote segue como antes.
        val unknown = VeepooHistoryMapper.fromOrigin(origin, "AA:BB", "VE30", wearDetectActive = false)!!
        assertNull(unknown.telemetry.wearStatus)
        assertEquals(118, unknown.telemetry.heartRate)

        origin.wear = 1
        val worn = VeepooHistoryMapper.fromOrigin(origin, "AA:BB", "VE30", "ppg_public", wearDetectActive = true)!!
        assertEquals(true, worn.telemetry.wearStatus)
        assertEquals(118, worn.telemetry.heartRate)
        val payload = JSONObject(IngestPayloadMapper.telemetryToJson(worn.telemetry, "SYNTH"))
        assertTrue(payload.getBoolean("wear_status"))
        assertEquals("ppg_public", payload.getString("bp_method"))
        assertEquals(165, payload.getJSONObject("blood_pressure").getInt("systolic"))
    }

    @Test fun `watch payload declares its source and no app-side filter`() {
        val payload = JSONObject(IngestPayloadMapper.telemetryToJson(live(), "SYNTH"))
        assertEquals("ble_hband", payload.getString("ingest_source"))
        assertEquals("Raw", payload.getString("filter_type"))
        assertTrue(IngestPayloadMapper.isCompatibleIngestSourceJson(payload.toString()))
        assertTrue(IngestPayloadMapper.isCompatibleFilterTypeJson(payload.toString()))
        val demo = JSONObject(IngestPayloadMapper.telemetryToJson(live().copy(isRealSensorData = false), "SYNTH"))
        assertFalse(demo.has("ingest_source"))
    }

    @Test fun `bp held for the screen is not resent to the core as a new measurement`() {
        val t0 = VeepooHistoryMapper.parseIsoToMillis("2026-12-10T12:00:00Z")
        val sameCycle = live(timestamp = "2026-12-10T12:01:30Z", bpAt = t0, bp = BloodPressure(150, 95))
        assertTrue(JSONObject(IngestPayloadMapper.telemetryToJson(sameCycle, "SYNTH")).has("blood_pressure"))
        val nextCycle = live(timestamp = "2026-12-10T12:20:00Z", bpAt = t0, bp = BloodPressure(150, 95))
        val json = JSONObject(IngestPayloadMapper.telemetryToJson(nextCycle, "SYNTH"))
        assertFalse(json.has("blood_pressure"))
        assertFalse(json.has("bp_method"))
        assertEquals(72, json.getInt("heart_rate"))
    }

    @Test fun `live frame without a new measurement is not enqueued again`() {
        val deduper = IngestDeduper(minIntervalMs = 30_000L)
        val first = live(measuredAt = 1_000L)
        assertTrue(deduper.shouldEnqueue(first, nowMs = 1_000L))
        // Passos mudaram 2 min depois, FC é a mesma medição: não reenvia.
        assertFalse(deduper.shouldEnqueue(first.copy(steps = 900, timestamp = "2026-12-10T12:02:00Z"), nowMs = 121_000L))
        // Mesmo com o mesmo valor, uma medição nova sai.
        assertTrue(deduper.shouldEnqueue(first.copy(measurementObservedAtMs = 400_000L), nowMs = 400_000L))
        // O relógio disse fora do pulso: não sai.
        assertFalse(deduper.shouldEnqueue(first.copy(measurementObservedAtMs = 500_000L, wearStatus = false), nowMs = 500_000L))
    }

    @Test fun `failed save releases the measurement slot`() = kotlinx.coroutines.runBlocking {
        val deduper = IngestDeduper(elapsedMs = { 1_000L })
        val reading = live(measuredAt = 10L)
        try { deduper.saveIfNeeded(reading) { throw IllegalStateException("sintético") } } catch (_: IllegalStateException) {}
        val saved = mutableListOf<HBandTelemetry>()
        deduper.saveIfNeeded(reading) { saved += it }
        assertEquals(listOf(reading), saved)
    }

    private fun live(
        timestamp: String = "2026-12-10T12:00:00Z",
        measuredAt: Long = 0L,
        bpAt: Long = 0L,
        bp: BloodPressure = BloodPressure(0, 0),
    ) = HBandTelemetry(
        deviceId = "AA:BB:CC:DD:EE:FF",
        deviceModel = "VE30",
        timestamp = timestamp,
        heartRate = 72,
        bloodPressure = bp,
        spO2 = 97,
        temperatureCelsius = 0f,
        steps = 100,
        calories = 0f,
        distanceMeters = 0f,
        hrvScore = 0,
        sleepSummary = SleepSummary(0, 0, 0),
        isRealSensorData = true,
        wearStatus = true,
        measurementObservedAtMs = measuredAt,
        bpObservedAtMs = bpAt,
        bpMethod = if (bp.systolic > 0) "ppg_public" else null,
    )
}
