package com.next2u.healthsync.shared.ingest

import com.next2u.healthsync.shared.model.BloodPressure
import com.next2u.healthsync.shared.model.HBandTelemetry
import com.next2u.healthsync.shared.model.SleepSummary
import com.next2u.healthsync.shared.store.PatientStore
import com.next2u.healthsync.shared.store.StoreStatus
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Contrato do PR #65 no caminho iOS (`shared`): filtro de payload, deduplicação
 * por medição nova, carry de PA e proveniência. Sem rádio.
 */
class WatchIngestFilterTest {
    @BeforeTest
    fun reset() {
        PatientStore.resetForTests()
        IngestRuntime.useStore(MemoryQueueStore())
        IngestRuntime.useEngine(null)
        IngestRuntime.configure("https://service.invalid/", "synthetic-key", "")
    }

    @Test
    fun iso_utc_millis_matches_the_watch_timestamp() {
        assertEquals(1_796_904_000_000L, IngestPayload.parseIsoUtcMillis("2026-12-10T12:00:00Z"))
        assertEquals(1_796_904_090_000L, IngestPayload.parseIsoUtcMillis("2026-12-10T12:01:30Z"))
        assertEquals(0L, IngestPayload.parseIsoUtcMillis("não é hora"))
    }

    @Test
    fun watch_payload_declares_source_wear_and_raw_filter() {
        val raw = IngestPayload.telemetryToJson(live(), "SYNTH")
        val payload = Json.parseToJsonElement(raw).jsonObject
        assertEquals("ble_hband", (payload.getValue("ingest_source") as JsonPrimitive).content)
        assertEquals("Raw", (payload.getValue("filter_type") as JsonPrimitive).content)
        assertEquals(true, (payload.getValue("wear_status") as JsonPrimitive).content.toBoolean())
        assertEquals("ppg_public", (payload.getValue("bp_method") as JsonPrimitive).content)
        assertTrue(IngestPayload.isCompatibleIngestSourceJson(raw))
        assertTrue(IngestPayload.isCompatibleFilterTypeJson(raw))
        val demo = Json.parseToJsonElement(
            IngestPayload.telemetryToJson(live().copy(isRealSensorData = false, bpObservedAtMs = 0L), "SYNTH"),
        ).jsonObject
        assertFalse(demo.containsKey("ingest_source"))
        assertFalse(demo.containsKey("filter_type"))
    }

    @Test
    fun bp_held_for_the_screen_is_not_resent_as_a_new_measurement() {
        val t0 = IngestPayload.parseIsoUtcMillis("2026-12-10T12:00:00Z")
        val sameCycle = live(timestamp = "2026-12-10T12:01:30Z", bpAt = t0)
        assertTrue(Json.parseToJsonElement(IngestPayload.telemetryToJson(sameCycle, "SYNTH")).jsonObject.containsKey("blood_pressure"))
        val nextCycle = live(timestamp = "2026-12-10T12:20:00Z", bpAt = t0)
        val json = Json.parseToJsonElement(IngestPayload.telemetryToJson(nextCycle, "SYNTH")).jsonObject
        assertFalse(json.containsKey("blood_pressure"))
        assertFalse(json.containsKey("bp_method"))
        assertEquals(72, (json.getValue("heart_rate") as JsonPrimitive).content.toInt())
    }

    @Test
    fun live_frame_without_a_new_measurement_is_not_enqueued_again() {
        val deduper = IngestDeduper(minIntervalMs = 30_000L)
        val first = live(measuredAt = 1_000L)
        assertTrue(deduper.shouldEnqueue(first, nowMs = 1_000L))
        assertFalse(
            deduper.shouldEnqueue(
                first.copy(steps = 900, timestamp = "2026-12-10T12:02:00Z"),
                nowMs = 121_000L,
            ),
        )
        assertTrue(deduper.shouldEnqueue(first.copy(measurementObservedAtMs = 400_000L), nowMs = 400_000L))
        assertFalse(
            deduper.shouldEnqueue(
                first.copy(measurementObservedAtMs = 500_000L, wearStatus = false),
                nowMs = 500_000L,
            ),
        )
    }

    @Test
    fun failed_save_releases_the_measurement_slot() = runTest {
        val deduper = IngestDeduper(elapsedMs = { 1_000L })
        val reading = live(measuredAt = 10L)
        try {
            deduper.saveIfNeeded(reading) { throw IllegalStateException("sintético") }
        } catch (_: IllegalStateException) {
        }
        val saved = mutableListOf<HBandTelemetry>()
        deduper.saveIfNeeded(reading) { saved += it }
        assertEquals(listOf(reading), saved)
    }

    @Test
    fun off_wrist_history_is_stored_locally_but_not_queued() = runTest {
        assertEquals(StoreStatus.READY, PatientStore.open())
        val recorded = IngestRuntime.recordHistorySample(
            deviceId = "C4:E3:42:AA:30:A4",
            deviceModel = "VE30",
            timestampIso = "2026-12-10T08:15:00Z",
            timestampMillis = 1_796_890_500_000L,
            metricType = "origin",
            heartRate = 0,
            spo2 = 0,
            systolic = 0,
            diastolic = 0,
            temperatureCelsius = 0f,
            steps = 40,
            calories = 0f,
            distanceMeters = 0f,
            hrvScore = 0,
            deepSleepMinutes = 0,
            lightSleepMinutes = 0,
            awakeMinutes = 0,
            patientId = "PAT-1",
            wearKnown = true,
            wearOn = false,
        )
        assertFalse(recorded.queued)
        assertEquals(0, IngestRuntime.pendingCount())
        assertEquals(1, PatientStore.metricCount())
        assertEquals(40, PatientStore.metrics().single().steps)
        assertEquals(0, PatientStore.metrics().single().heartRate)
    }

    @Test
    fun worn_history_sends_wear_status_and_bp_method() = runTest {
        val recorded = IngestRuntime.recordHistorySample(
            deviceId = "C4:E3:42:AA:30:A4",
            deviceModel = "VE30",
            timestampIso = "2026-12-10T08:15:00Z",
            timestampMillis = 1_796_890_500_000L,
            metricType = "origin",
            heartRate = 118,
            spo2 = 0,
            systolic = 165,
            diastolic = 100,
            temperatureCelsius = 0f,
            steps = 40,
            calories = 0f,
            distanceMeters = 0f,
            hrvScore = 0,
            deepSleepMinutes = 0,
            lightSleepMinutes = 0,
            awakeMinutes = 0,
            patientId = "PAT-1",
            wearKnown = true,
            wearOn = true,
            bpMethod = "ppg_public",
        )
        assertTrue(recorded.queued)
        val json = Json.parseToJsonElement(IngestRuntime.items().single().payloadJson).jsonObject
        assertEquals(true, (json.getValue("wear_status") as JsonPrimitive).content.toBoolean())
        assertEquals("ppg_public", (json.getValue("bp_method") as JsonPrimitive).content)
        assertEquals(165, (json.getValue("blood_pressure").jsonObject.getValue("systolic") as JsonPrimitive).content.toInt())
        assertEquals("ble_hband", (json.getValue("ingest_source") as JsonPrimitive).content)
        assertEquals("Raw", (json.getValue("filter_type") as JsonPrimitive).content)
    }

    private fun live(
        timestamp: String = "2026-12-10T12:00:00Z",
        measuredAt: Long = 0L,
        bpAt: Long = 0L,
    ) = HBandTelemetry(
        deviceId = "AA:BB:CC:DD:EE:FF",
        deviceModel = "VE30",
        timestamp = timestamp,
        heartRate = 72,
        bloodPressure = BloodPressure(150, 95),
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
        bpObservedAtMs = if (bpAt > 0L) bpAt else IngestPayload.parseIsoUtcMillis(timestamp),
        bpMethod = "ppg_public",
    )
}
