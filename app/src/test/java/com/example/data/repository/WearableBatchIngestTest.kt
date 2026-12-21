package com.example.data.repository

import android.app.Application
import androidx.room.Room
import com.example.data.ingest.QueueAuthorization
import com.example.data.local.*
import com.example.data.model.*
import com.example.data.remote.HealthTechApiService
import kotlinx.coroutines.*
import okhttp3.RequestBody
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import retrofit2.Response
import java.io.IOException

/** Real local Room with synthetic transport receipts; does not assert real backend deduplication. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class WearableBatchIngestTest {
    private lateinit var db: AppDatabase
    private val requests = mutableListOf<Pair<String?, String>>()
    private val stored = mutableSetOf<String>()
    private var singles = 0
    private var batchCalls = 0
    private var batchHandler: suspend (JSONObject) -> Response<ResponseBody> = { success(it) }
    private val api = object : HealthTechApiService {
        override suspend fun checkHealth() = Response.success(HealthCheckResponse())
        override suspend fun ingestWearableData(body: RequestBody, idempotencyKey: String?): Response<IngestResponse> {
            assertFalse(db.inTransaction())
            singles++
            error("Repository must use the correlated batch envelope even for one reading")
        }
        override suspend fun redeemLinkCode(body: com.example.data.model.RedeemLinkCodeRequest) =
            throw AssertionError("No clinic link redeem expected")
        override suspend fun batchIngestWearableData(body: RequestBody, idempotencyKey: String?): Response<ResponseBody> {
            assertFalse(db.inTransaction())
            batchCalls++
            val text = Buffer().also { body.writeTo(it) }.readUtf8()
            requests += idempotencyKey to text
            return batchHandler(JSONObject(text))
        }
    }

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
    }
    @After fun close() { db.close() }
    private fun repo(queue: IngestQueueDao = db.ingestQueueDao(), batchSize: Int = 50) =
        WearableRepository(queue, db.sensorMetricDao(), api, db.localWriteTransaction(),
            db.advancedMeasurementDao(), maxBatchItems = batchSize)

    private suspend fun insert(id: Int, patient: String = "PATIENT-A", raw: String? = null) {
        val payload = raw ?: JSONObject().put("patient_id", patient).put("device_id", "WATCH-A")
            .put("timestamp", "2026-09-24T12:00:00Z").put("heart_rate", 72).toString()
        db.ingestQueueDao().insertItem(IngestQueueEntity(id = id.toLong(), payloadJson = payload,
            createdAt = id.toLong(), clientReadingId = "synthetic-$id"))
    }
    private fun receipt(request: JSONObject): JSONObject {
        val readings = request.getJSONArray("readings")
        val results = JSONArray()
        for (i in 0 until readings.length()) {
            val row = readings.getJSONObject(i)
            assertEquals(request.getString("patient_id"), row.getString("patient_id"))
            val id = row.getString("client_reading_id")
            val status = if (stored.add(id)) "accepted" else "duplicate"
            results.put(JSONObject().put("index", i).put("client_reading_id", id).put("status", status)
                .put("result", JSONObject().put("patient_id", row.getString("patient_id"))
                    .put("ingest_status", status).put("reading_id", "stored-$id")))
        }
        return JSONObject().put("patient_id", request.getString("patient_id"))
            .put("status", "success").put("results", results)
    }
    private fun success(request: JSONObject) = Response.success(receipt(request).toString().toResponseBody())

    private fun sourcePayload(source: Any?, legacy: Boolean): String = JSONObject()
        .put("patient_id", "PATIENT-A").put(if (legacy) "deviceId" else "device_id", "WATCH-A")
        .put("timestamp", "2026-09-24T12:00:00Z")
        .apply {
            if (legacy) put("metrics", JSONObject().put("heartRate", 72)) else put("heart_rate", 72)
            if (source != null) put("ingest_source", source) // Kotlin null means absent; JSONObject.NULL is explicit.
        }.toString()

    private fun sourceContractResponse(request: JSONObject): Response<ResponseBody> {
        // Synthetic transport mirrors only Core 75e5e02 schemas.py source validation, not its full schema.
        val readings = request.getJSONArray("readings")
        val compatible = (0 until readings.length()).all { index ->
            val row = readings.getJSONObject(index)
            val value = row.opt("ingest_source")
            !row.has("ingest_source") || value == JSONObject.NULL ||
                (value is String && value in listOf("", "companion_manual", "ble_sim", "ble_hband", "http"))
        }
        return if (compatible) success(request)
            else Response.error(422, "synthetic-whole-batch-source-validation".toResponseBody())
    }

    @Test fun queued_default_patient_readings_are_sent_and_confirmed_under_the_current_id() = runBlocking {
        val default = com.example.data.ingest.IngestPayloadMapper.DEFAULT_PATIENT_ID
        val repository = WearableRepository(db.ingestQueueDao(), db.sensorMetricDao(), api, db.localWriteTransaction(),
            db.advancedMeasurementDao(), patientIdProvider = { "PAT-ANA-1B2C" })
        insert(1, patient = default); insert(2, patient = default); insert(3, patient = "OTHER-PATIENT")
        repository.processQueueDetailed()
        val patients = requests.map { JSONObject(it.second).getString("patient_id") }.sorted()
        assertEquals(listOf("OTHER-PATIENT", "PAT-ANA-1B2C"), patients)
        val ana = requests.map { JSONObject(it.second) }.first { it.getString("patient_id") == "PAT-ANA-1B2C" }
        val rows = ana.getJSONArray("readings")
        assertEquals(2, rows.length())
        for (i in 0 until rows.length()) assertEquals("PAT-ANA-1B2C", rows.getJSONObject(i).getString("patient_id"))
        // Receipts echo the new patient, so both readings are confirmed, not left pending.
        assertTrue(db.ingestQueueDao().getAllItemsSync().all { it.status == QueueStatus.SYNCED.name })
    }

    @Test fun every_reading_carries_the_current_device_label_at_send_time() = runBlocking {
        var label: String? = "Pulseira da Ana"
        val repository = WearableRepository(db.ingestQueueDao(), db.sensorMetricDao(), api, db.localWriteTransaction(),
            db.advancedMeasurementDao(), deviceLabelProvider = { label })
        insert(1); insert(2)
        repository.processQueueDetailed()
        val first = JSONObject(requests.last().second).getJSONArray("readings")
        assertEquals(2, first.length())
        for (i in 0 until first.length()) assertEquals("Pulseira da Ana", first.getJSONObject(i).getString("device_label"))
        // A queued reading sent after a rename carries the new name; no label sends none.
        label = "Pulseira do Bruno"
        insert(3)
        repository.processQueueDetailed()
        assertEquals("Pulseira do Bruno", JSONObject(requests.last().second).getJSONArray("readings")
            .getJSONObject(0).getString("device_label"))
        label = null
        insert(4)
        repository.processQueueDetailed()
        assertFalse(JSONObject(requests.last().second).getJSONArray("readings").getJSONObject(0).has("device_label"))
    }

    @Test fun incompatible_sources_stay_local_while_flat_and_legacy_neighbors_sync() = runBlocking {
        val allowed = listOf(null, JSONObject.NULL, "", "companion_manual", "ble_sim", "ble_hband", "http")
        val incompatible = listOf("wifi_watch", " ble_hband", "BLE_HBAND", " ", 32, true,
            JSONObject().put("source", "http"), JSONArray().put("http"))
        val validIds = mutableSetOf<Long>()
        var id = 0
        for (legacy in listOf(false, true)) {
            for (source in allowed) {
                insert(++id, raw = sourcePayload(source, legacy))
                validIds += id.toLong()
            }
            for (source in incompatible) insert(++id, raw = sourcePayload(source, legacy))
        }
        val before = db.ingestQueueDao().getAllItemsSync().associateBy { it.id }
        batchHandler = ::sourceContractResponse
        val result = repo().processQueueDetailed()
        assertEquals(validIds.size, result.syncedCount)
        assertEquals(incompatible.size * 2, result.failedCount)
        assertEquals(incompatible.size * 2, result.skippedCount)
        val sent = JSONObject(requests.single().second).getJSONArray("readings")
        assertEquals(validIds.size, sent.length())
        for (i in 0 until sent.length()) {
            val row = sent.getJSONObject(i)
            val original = JSONObject(before.values.single { it.clientReadingId == row.getString("client_reading_id") }.payloadJson)
            assertEquals(original.has("ingest_source"), row.has("ingest_source"))
            if (original.has("ingest_source")) assertEquals(original.get("ingest_source"), row.get("ingest_source"))
        }
        repo().retryAllFailed()
        assertEquals(1, batchCalls)
        assertEquals(0, singles)
        val after = db.ingestQueueDao().getAllItemsSync().associateBy { it.id }
        assertEquals(before.keys, after.keys)
        for ((rowId, original) in before) {
            val row = after.getValue(rowId)
            assertEquals(original.payloadJson, row.payloadJson)
            assertEquals(original.clientReadingId, row.clientReadingId)
            assertEquals(original.createdAt, row.createdAt)
            assertEquals(if (rowId in validIds) "SYNCED" else "FAILED", row.status)
            if (rowId !in validIds) {
                assertEquals(0, row.retries)
                assertTrue(row.errorMessage!!.contains("Origem"))
            }
        }
    }

    @Test fun source_guard_keeps_valid_replay_body_and_key_after_lost_receipt() = runBlocking {
        insert(1, raw = sourcePayload("ble_hband", false))
        insert(2, raw = sourcePayload("wifi_watch", true))
        insert(3, raw = sourcePayload(JSONObject.NULL, true))
        val before = db.ingestQueueDao().getAllItemsSync()
        batchHandler = { request ->
            val response = sourceContractResponse(request)
            if (response.isSuccessful) throw IOException("Synthetic lost source receipt")
            response
        }
        assertEquals(0, repo().processQueueDetailed().syncedCount)
        assertEquals(setOf("synthetic-1", "synthetic-3"), stored)
        val held = db.ingestQueueDao().getAllItemsSync().single { it.id == 2L }
        batchHandler = ::sourceContractResponse
        assertEquals(2, repo().processQueueDetailed().syncedCount)
        assertEquals(requests[0], requests[1])
        assertEquals(held, db.ingestQueueDao().getAllItemsSync().single { it.id == 2L })
        for (original in before) {
            val row = db.ingestQueueDao().getAllItemsSync().single { it.id == original.id }
            assertEquals(original.payloadJson, row.payloadJson)
            assertEquals(original.clientReadingId, row.clientReadingId)
            assertEquals(original.createdAt, row.createdAt)
        }
        repo().retryFailedItem(2L)
        assertEquals(2, batchCalls)
    }

    @Test fun manual_retry_recovers_valid_neighbor_from_previous_whole_batch_422() = runBlocking {
        insert(1, raw = sourcePayload("http", true))
        insert(2, raw = sourcePayload("wifi_watch", false))
        for (row in db.ingestQueueDao().getAllItemsSync()) {
            db.ingestQueueDao().updateItem(row.copy(status = "FAILED", retries = 1,
                errorMessage = "HTTP 422. Registro preservado para revisão."))
        }
        batchHandler = ::sourceContractResponse
        assertEquals(1, repo().retryAllFailed().syncedCount)
        assertEquals(setOf("synthetic-1"), stored)
        assertEquals("FAILED", db.ingestQueueDao().getAllItemsSync().single { it.id == 2L }.status)
    }

    @Test fun incompatible_source_does_not_erase_existing_authorization_pause() = runBlocking {
        insert(1, raw = sourcePayload("wifi_watch", true))
        val row = db.ingestQueueDao().getAllItemsSync().single()
        val pause = "Falha de autenticação na API HealthTech (HTTP 403). Verifique a chave em Ajustes."
        db.ingestQueueDao().updateItem(row.copy(status = "FAILED", errorMessage = pause))
        batchHandler = ::sourceContractResponse
        repo().retryAllFailed()
        assertEquals(0, batchCalls)
        val held = db.ingestQueueDao().getAllItemsSync().single()
        assertEquals(pause, held.errorMessage)
        assertEquals(row.payloadJson, held.payloadJson)
        assertTrue(QueueAuthorization.isBlocked(held))
        insert(2)
        assertNotNull(repo().processQueueDetailed().authError)
        assertEquals(0, batchCalls)
    }

    @Test fun explicit_sources_survive_lost_receipt_and_retry_without_rewriting_durable_rows() = runBlocking {
        val sources = listOf("companion_manual", "ble_sim", "ble_hband", "http")
        for ((index, source) in sources.withIndex()) {
            val payload = JSONObject().put("patient_id", "PATIENT-A")
                .put("timestamp", "2026-09-24T12:00:00Z").put("ingest_source", source)
            if (index % 2 == 0) payload.put("deviceId", "WATCH-A")
                .put("metrics", JSONObject().put("heartRate", 72))
            else payload.put("device_id", "WATCH-A").put("heart_rate", 72)
            insert(index + 1, raw = payload.toString())
        }
        val original = db.ingestQueueDao().getAllItemsSync().associateBy { it.clientReadingId }
        batchHandler = { request -> receipt(request); throw IOException("Synthetic lost source receipt") }
        assertEquals(0, repo().processQueueDetailed().syncedCount)
        assertTrue(db.ingestQueueDao().getAllItemsSync().all { it.status == "PENDING" })
        val firstRequest = JSONObject(requests.single().second).getJSONArray("readings")
        assertEquals(sources.size, firstRequest.length())
        for (index in 0 until firstRequest.length()) {
            val sent = firstRequest.getJSONObject(index)
            val durable = original.getValue(sent.getString("client_reading_id"))
            assertEquals(JSONObject(durable.payloadJson).getString("ingest_source"), sent.getString("ingest_source"))
        }
        batchHandler = { success(it) }
        assertEquals(4, repo().processQueueDetailed().syncedCount)
        assertEquals(requests[0], requests[1])
        assertEquals(4, stored.size)
        val after = db.ingestQueueDao().getAllItemsSync()
        assertEquals(original.keys, after.map { it.clientReadingId }.toSet())
        for (row in after) {
            val before = original.getValue(row.clientReadingId)
            assertEquals("SYNCED", row.status)
            assertEquals(before.id, row.id)
            assertEquals(before.payloadJson, row.payloadJson)
            assertEquals(before.createdAt, row.createdAt)
        }
    }

    @Test fun invalid_heart_rate_is_kept_locally_without_rejecting_valid_batch_neighbors() = runBlocking {
        insert(1)
        val invalid = JSONObject().put("patient_id", "PATIENT-A").put("device_id", "WATCH-A")
            .put("timestamp", "2026-09-24T12:00:00Z").put("heart_rate", 999).toString()
        insert(2, raw = invalid)
        val before = db.ingestQueueDao().getAllItemsSync().associateBy { it.id }
        batchHandler = { request ->
            // Confirmed Core schema rejects the entire request before any item is stored.
            val readings = request.getJSONArray("readings")
            if ((0 until readings.length()).any { readings.getJSONObject(it).getDouble("heart_rate") !in 20.0..250.0 })
                Response.error(422, "synthetic-whole-batch-validation".toResponseBody())
            else success(request)
        }
        assertEquals(1, repo().processQueueDetailed().syncedCount)
        val after = db.ingestQueueDao().getAllItemsSync().associateBy { it.id }
        assertEquals("SYNCED", after[1L]!!.status)
        assertEquals("FAILED", after[2L]!!.status)
        for (id in before.keys) {
            assertEquals(before[id]!!.payloadJson, after[id]!!.payloadJson)
            assertEquals(before[id]!!.clientReadingId, after[id]!!.clientReadingId)
            assertEquals(before[id]!!.createdAt, after[id]!!.createdAt)
        }
        assertEquals(0, after[2L]!!.retries)
        assertEquals(1, batchCalls)
        val sent = JSONObject(requests.single().second).getJSONArray("readings")
        assertEquals(1, sent.length())
        assertEquals("synthetic-1", sent.getJSONObject(0).getString("client_reading_id"))
        repo().retryAllFailed()
        assertEquals(1, batchCalls) // Invalid record remains local even on explicit retry.
        assertEquals(invalid, db.ingestQueueDao().getAllItemsSync().single { it.id == 2L }.payloadJson)
    }

    @Test fun mixed_patients_are_sent_in_separate_batches_with_exact_original_ids() = runBlocking {
        insert(1); insert(2, "PATIENT-B"); insert(3); insert(4, "PATIENT-B")
        val original = db.ingestQueueDao().getAllItemsSync().associate { it.id to it.payloadJson }
        assertEquals(4, repo().processQueueDetailed().syncedCount)
        assertEquals(2, batchCalls)
        assertEquals(0, singles)
        assertEquals(setOf("PATIENT-A", "PATIENT-B"), requests.map { JSONObject(it.second).getString("patient_id") }.toSet())
        assertEquals(original, db.ingestQueueDao().getAllItemsSync().associate { it.id to it.payloadJson })
    }

    @Test fun legacy_fraction_above_contract_limit_is_not_truncated_and_sent() = runBlocking {
        insert(1)
        val legacy = JSONObject().put("patient_id", "PATIENT-A").put("deviceId", "WATCH-A")
            .put("timestamp", "2026-09-24T12:00:00Z")
            .put("metrics", JSONObject().put("heartRate", 250.1)).toString()
        insert(2, raw = legacy)
        assertEquals(1, repo().processQueueDetailed().syncedCount)
        val row = db.ingestQueueDao().getAllItemsSync().single { it.id == 2L }
        assertEquals("FAILED", row.status)
        assertEquals(legacy, row.payloadJson)
        assertEquals("synthetic-2", row.clientReadingId)
        assertEquals(1, JSONObject(requests.single().second).getJSONArray("readings").length())
    }

    @Test fun partial_receipt_does_not_confirm_neighbor_and_retry_recovers_duplicate() = runBlocking {
        insert(1); insert(2)
        batchHandler = { request ->
            val body = receipt(request)
            val second = body.getJSONArray("results").getJSONObject(1)
            Response.success(body.put("results", JSONArray().put(second)).toString().toResponseBody())
        }
        val result = repo().processQueueDetailed()
        assertEquals(1, result.syncedCount)
        assertEquals(1, result.pendingCount)
        val rows = db.ingestQueueDao().getAllItemsSync().associateBy { it.id }
        assertEquals("PENDING", rows[1L]!!.status)
        assertEquals("SYNCED", rows[2L]!!.status)
        batchHandler = { success(it) }
        assertEquals(1, repo().processQueueDetailed().syncedCount)
        assertEquals(2, stored.size)
    }

    @Test fun lost_response_replays_same_payload_and_key_without_new_fixture_readings() = runBlocking {
        insert(1); insert(2)
        batchHandler = { request -> receipt(request); throw IOException("Synthetic lost receipt") }
        assertEquals(0, repo().processQueueDetailed().syncedCount)
        val before = db.ingestQueueDao().getAllItemsSync()
        assertTrue(before.all { it.status == "PENDING" })
        batchHandler = { success(it) }
        assertEquals(2, repo().processQueueDetailed().syncedCount)
        assertEquals(requests[0], requests[1])
        assertEquals(2, stored.size)
        assertEquals(before.map { it.clientReadingId }, db.ingestQueueDao().getAllItemsSync().map { it.clientReadingId })
    }

    @Test fun batch_auth_pause_survives_new_repository_and_inconclusive_manual_retry() = runBlocking {
        insert(1); insert(2)
        batchHandler = { Response.error(403, "synthetic-private-response".toResponseBody()) }
        assertNotNull(repo().processQueueDetailed().authError)
        assertTrue(db.ingestQueueDao().getAllItemsSync().all(QueueAuthorization::isBlocked))
        insert(3)
        assertNotNull(repo().processQueueDetailed().authError)
        assertEquals(1, batchCalls)
        batchHandler = { Response.error(503, "synthetic-failure".toResponseBody()) }
        repo().retryAllFailed()
        assertEquals(2, batchCalls)
        assertNotNull(repo().processQueueDetailed().authError)
        assertEquals(2, batchCalls)
        assertFalse(db.ingestQueueDao().getAllItemsSync().any { it.errorMessage?.contains("private-response") == true })
    }

    @Test fun cancellation_during_batch_preserves_queue_and_releases_shared_gate() = runBlocking {
        insert(1); insert(2)
        val entered = CompletableDeferred<Unit>()
        batchHandler = { entered.complete(Unit); awaitCancellation() }
        val before = db.ingestQueueDao().getAllItemsSync()
        val job = launch(Dispatchers.IO) { repo().processQueueDetailed() }
        withTimeout(5000) { entered.await() }
        job.cancelAndJoin()
        assertEquals(before, db.ingestQueueDao().getAllItemsSync())
        batchHandler = { success(it) }
        assertEquals(2, repo().processQueueDetailed().syncedCount)
    }

    @Test fun local_receipt_write_failure_aborts_before_next_chunk_and_can_recover() = runBlocking {
        insert(1); insert(2); insert(3)
        val failing = object : IngestQueueDao by db.ingestQueueDao() {
            override suspend fun updateItem(item: IngestQueueEntity) { error("Synthetic local write failure") }
        }
        val failure = runCatching { repo(failing, 2).processQueueDetailed() }.exceptionOrNull()
        assertTrue(failure is QueuePersistenceException)
        assertEquals(1, batchCalls)
        assertEquals(0, singles)
        assertTrue(db.ingestQueueDao().getAllItemsSync().all { it.status == "PENDING" })
        assertEquals(3, repo(batchSize = 2).processQueueDetailed().syncedCount)
        assertEquals(3, stored.size)
    }

    @Test fun partial_receipt_write_reopens_safely() = runBlocking {
        // File-backed synthetic SQLite; closing/reopening Room is not process death or SQLCipher.
        db.close()
        // Each Robolectric case has its own sandbox; keep the Windows SQLite path short.
        val name = "receipt.db"
        fun reopen() = Room.databaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java, name)
            .allowMainThreadQueries().build()
        db = reopen()
        insert(1); insert(2); insert(3)
        val before = db.ingestQueueDao().getAllItemsSync().associateBy { it.id }
        val dao = db.ingestQueueDao()
        val failing = object : IngestQueueDao by dao {
            override suspend fun updateItem(item: IngestQueueEntity) {
                if (item.id == 2L) throw IOException("Synthetic receipt storage interruption")
                dao.updateItem(item)
            }
        }
        assertTrue(runCatching { repo(failing, 2).processQueueDetailed() }.exceptionOrNull() is QueuePersistenceException)
        assertEquals(1, batchCalls)
        assertEquals(setOf("synthetic-1", "synthetic-2"), stored)
        db.close()
        db = reopen()
        val partial = db.ingestQueueDao().getAllItemsSync().associateBy { it.id }
        assertEquals("SYNCED", partial[1L]!!.status)
        assertEquals(before[2L], partial[2L])
        assertEquals(before[3L], partial[3L])
        assertFalse(repo().isSyncing.value)
        assertEquals(2, repo(batchSize = 2).processQueueDetailed().syncedCount)
        val replay = JSONObject(requests[1].second).getJSONArray("readings")
        assertEquals(listOf("synthetic-2", "synthetic-3"),
            (0 until replay.length()).map { replay.getJSONObject(it).getString("client_reading_id") })
        val first = JSONObject(requests[0].second).getJSONArray("readings").getJSONObject(1)
        assertEquals(first.toString(), replay.getJSONObject(0).toString())
        val after = db.ingestQueueDao().getAllItemsSync().associateBy { it.id }
        assertEquals(partial[1L], after[1L]) // Already persisted receipt is not rewritten.
        assertEquals(before.mapValues { it.value.payloadJson }, after.mapValues { it.value.payloadJson })
        assertEquals(before.mapValues { it.value.clientReadingId }, after.mapValues { it.value.clientReadingId })
        assertTrue(after.values.all { it.status == "SYNCED" })
        assertEquals(3, stored.size) // Synthetic receiver only, not proof of backend deduplication.
    }

    @Test fun cancellation_between_receipt_writes_keeps_remaining_rows_and_releases_gate() = runBlocking {
        insert(1); insert(2)
        val before = db.ingestQueueDao().getAllItemsSync().associateBy { it.id }
        val committed = CompletableDeferred<Unit>()
        val dao = db.ingestQueueDao()
        val pausing = object : IngestQueueDao by dao {
            override suspend fun updateItem(item: IngestQueueEntity) {
                dao.updateItem(item)
                committed.complete(Unit)
                awaitCancellation()
            }
        }
        val job = launch(Dispatchers.IO) { repo(pausing).processQueueDetailed() }
        try {
            withTimeout(5000) { committed.await() }
        } finally { job.cancelAndJoin() }
        val partial = db.ingestQueueDao().getAllItemsSync().associateBy { it.id }
        assertEquals("SYNCED", partial[1L]!!.status)
        assertEquals(before[2L], partial[2L])
        assertFalse(repo().isSyncing.value)
        assertEquals(1, repo().processQueueDetailed().syncedCount)
        assertEquals(partial[1L], db.ingestQueueDao().getAllItemsSync().single { it.id == 1L })
        assertEquals("synthetic-2", JSONObject(requests[1].second).getJSONArray("readings")
            .getJSONObject(0).getString("client_reading_id"))
        assertEquals(2, stored.size)
    }

    @Test fun second_repository_cannot_reset_failed_rows_while_batch_is_in_flight() = runBlocking {
        insert(1); insert(2); insert(3)
        val failed = db.ingestQueueDao().getAllItemsSync().single { it.id == 3L }.copy(
            status = "FAILED", retries = 4, lastAttemptAt = 1234L, errorMessage = "Synthetic client rejection")
        db.ingestQueueDao().updateItem(failed)
        val before = db.ingestQueueDao().getAllItemsSync()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        batchHandler = { request -> entered.complete(Unit); release.await(); success(request) }
        val first = repo()
        val second = repo()
        val job = async(Dispatchers.IO) { first.processQueueDetailed() }
        try {
            withTimeout(5000) { entered.await() }
            assertTrue(second.isSyncing.value)
            assertEquals("Outra operação da fila está em andamento. Aguarde e tente novamente.", second.retryAllFailed().message)
            assertEquals(before, db.ingestQueueDao().getAllItemsSync())
            assertEquals(1, batchCalls)
            release.complete(Unit)
            assertEquals(2, withTimeout(5000) { job.await() }.syncedCount)
        } finally { job.cancelAndJoin() }
        assertFalse(second.isSyncing.value)
        assertEquals(failed, db.ingestQueueDao().getAllItemsSync().single { it.id == 3L })
        batchHandler = { success(it) }
        assertEquals(1, second.retryAllFailed().syncedCount)
        assertEquals(2, batchCalls)
    }

    @Test fun unavailable_batch_endpoint_does_not_fallback_or_claim_success() = runBlocking {
        insert(1); insert(2)
        batchHandler = { Response.error(404, "missing".toResponseBody()) }
        assertEquals(0, repo().processQueueDetailed().syncedCount)
        assertEquals(1, batchCalls)
        assertEquals(0, singles)
        assertEquals(2, db.ingestQueueDao().getAllItemsSync().size)
    }

    @Test fun missing_identity_time_or_conflicting_id_stays_local_unchanged() = runBlocking {
        insert(1, raw = """{"heart_rate":72}""")
        insert(2, raw = """{"patient_id":"A","device_id":"D","heart_rate":72}""")
        insert(3, raw = """{"patient_id":"A","device_id":"D","timestamp":"T","heart_rate":72,"client_reading_id":"conflict"}""")
        insert(4, raw = """{"patient_id":"A","device_id":"D","timestamp":"T","heart_rate":72}""")
        val original = db.ingestQueueDao().getAllItemsSync().map { it.payloadJson }
        assertEquals(0, repo().processQueueDetailed().syncedCount)
        assertEquals(0, batchCalls + singles)
        assertEquals(original, db.ingestQueueDao().getAllItemsSync().map { it.payloadJson })
    }

    @Test fun batch_limit_is_fifty_and_remaining_item_keeps_batch_correlation() = runBlocking {
        for (i in 1..51) insert(i)
        assertEquals(51, repo().processQueueDetailed().syncedCount)
        assertEquals(2, batchCalls)
        assertEquals(0, singles)
        assertEquals(50, JSONObject(requests[0].second).getJSONArray("readings").length())
        assertEquals("synthetic-51", JSONObject(requests[1].second).getJSONArray("readings")
            .getJSONObject(0).getString("client_reading_id"))
    }

    @Test fun empty_receipt_for_one_item_is_not_success() = runBlocking {
        insert(1)
        batchHandler = { Response.success(null) }
        assertEquals(0, repo().processQueueDetailed().syncedCount)
        assertEquals("PENDING", db.ingestQueueDao().getAllItemsSync().single().status)
    }

    @Test fun natural_duplicate_with_older_frame_identity_uses_current_envelope_identity() = runBlocking {
        insert(1)
        batchHandler = { request ->
            stored.add("synthetic-1")
            val body = receipt(request)
            val entry = body.getJSONArray("results").getJSONObject(0)
            entry.getJSONObject("result").put("client_reading_id", "older-client-id")
            Response.success(body.toString().toResponseBody())
        }
        assertEquals(1, repo().processQueueDetailed().syncedCount)
        assertEquals(0, singles)
        assertEquals(1, batchCalls)
    }
}
