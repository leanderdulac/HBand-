package com.example

import android.app.Application
import android.util.Log
import com.example.data.hband.HBandBleManager
import com.example.data.hband.HBandBleService
import com.example.data.hband.VeepooEcgNative
import com.example.data.ingest.recordLiveReadingsWithSync
import com.example.data.local.AppDatabase
import com.example.data.local.localWriteTransaction
import com.example.data.remote.RetrofitClient
import com.example.data.repository.WearableRepository
import com.example.worker.HBandWorkScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.data.local.StorageStartupGate

class HBandHealthSyncApp : Application() {
    /**
     * A stray exception in one BLE/upload coroutine must not kill the process (Android counts
     * each death as an app crash, and the 7-minute watchdog would repeat it). Log and record it.
     */
    val bleScope: CoroutineScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, error ->
            Log.e(TAG, "Falha não tratada numa tarefa do relógio; o app continua.", error)
            com.example.util.AppExitJournal.recordHandled(this, error)
        }
    )
    val storageStartup = StorageStartupGate()
    var startupStopRequested: Boolean = false
        private set

    @Volatile
    private var runtimeBleManager: HBandBleManager? = null

    /**
     * Same contract as the previous `lateinit` getter: throws until [startDataRuntime]
     * installs the manager. UI/receivers must use [readyBleManagerOrNull] or
     * [resolveRuntimeBleManager] so a cold start cannot crash-loop.
     */
    val bleManager: HBandBleManager
        get() = runtimeBleManager
            ?: throw UninitializedPropertyAccessException(
                "lateinit property bleManager has not been initialized"
            )

    override fun onCreate() {
        super.onCreate()
        com.example.util.AppExitJournal.install(this)
        com.example.data.ingest.AppVisibility.install(this)
        bleScope.launch {
            var opened: AppDatabase? = null
            try {
                storageStartup.initialize(
                    openStorage = { opened = withContext(Dispatchers.IO) { AppDatabase.openVerified(this@HBandHealthSyncApp) } },
                    startRuntime = { startDataRuntime(checkNotNull(opened)) },
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e(TAG, "Inicialização do runtime interrompida.", error)
            }
            if (storageStartup.isReady) {
                runCatching { HBandWorkScheduler.schedulePeriodicIngest(this@HBandHealthSyncApp) }
                    .onFailure { Log.e(TAG, "Falha ao agendar envio periódico.", it) }
                runCatching { HBandBleService.startIfPersistedSession(this@HBandHealthSyncApp) }
                    .onFailure { Log.e(TAG, "Falha ao retomar sessão BLE.", it) }
            }
        }
    }

    @Volatile private var uploadNow: (() -> Unit)? = null

    /** Flush the durable queue to the Core now (used by the BLE foreground service). */
    fun requestImmediateUpload() { uploadNow?.invoke() }

    fun readyBleManagerOrNull(): HBandBleManager? =
        runtimeBleManager?.takeIf { storageStartup.isReady }

    internal fun installRuntimeBleManager(manager: HBandBleManager) {
        runtimeBleManager = manager
    }

    fun requestBleSessionStop() {
        val manager = readyBleManagerOrNull()
        if (manager == null) startupStopRequested = true
        manager?.disconnectDevice()
    }

    private fun startDataRuntime(db: AppDatabase) {
        // ECG JNI (`JNIChange` → libnative-lib.so) is missing from vpprotocol AAR.
        VeepooEcgNative.loadOnce()
        com.example.data.hband.VeepooSdkToasts.suppressFunctionNotSupported()
        RetrofitClient.initialize(this)
        val historyRepository = WearableRepository(
            queueDao = db.ingestQueueDao(),
            sensorMetricDao = db.sensorMetricDao(),
            apiService = RetrofitClient.apiService,
            ingestTransportProvider = { RetrofitClient.captureIngestTransport() },
            backoffGate = com.example.data.ingest.IngestBackoffGate.shared(this),
        deviceLabelProvider = { com.example.data.ingest.DeviceLabel.current(this, db.userProfileDao()) },
        patientIdProvider = { db.userProfileDao().getUserProfile()?.patientId },
        uploadContextProvider = { com.example.data.ingest.UploadContextReader.capture(this) },
            localWriteTransaction = db.localWriteTransaction(),
            advancedMeasurementDao = db.advancedMeasurementDao(),
        )
        installRuntimeBleManager(HBandBleManager(
            this,
            bleScope,
            initiallyDisconnectedByUser = startupStopRequested,
            onHistorySamples = { samples ->
                bleScope.launch(Dispatchers.IO) {
                    try {
                        historyRepository.persistHistorySamples(samples, bleManager.currentPatientId)
                    } catch (e: Exception) {
                        Log.e("HBandHealthSyncApp", "Falha ao persistir histórico Veepoo: ${e.message}", e)
                    }
                }
            },
            onAdvancedSample = { sample ->
                bleScope.launch(Dispatchers.IO) {
                    try {
                        historyRepository.persistAdvancedSample(sample, bleManager.currentPatientId)
                    } catch (e: Exception) {
                        Log.e("HBandHealthSyncApp", "Falha ao persistir medição P1: ${e.message}", e)
                    }
                }
            },
            onSportReading = { deviceId, reading ->
                bleScope.launch(Dispatchers.IO) {
                    try {
                        historyRepository.persistSportReading(deviceId, reading)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Log.e("HBandHealthSyncApp", "Falha ao salvar contadores do relógio.", error)
                    }
                }
            },
        ))
        // Patient ID: existing installs with a saved name but PAT-HBAND-001 get their own ID
        // now, and every later profile change reaches the watch runtime (history samples).
        bleScope.launch(Dispatchers.IO) {
            try {
                com.example.data.ingest.PatientIdentity.migrate(db.userProfileDao())
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e(TAG, "Falha ao gerar a identificação do paciente; nova tentativa no próximo início.", error)
            }
            try {
                db.userProfileDao().getUserProfileFlow().collect { profile ->
                    profile?.let { bleManager.setPatientId(it.patientId) }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e(TAG, "Falha ao acompanhar o perfil salvo.", error)
            }
        }
        uploadNow = {
            bleScope.launch(Dispatchers.IO) {
                runCatching { historyRepository.processQueueDetailed() }
                    .onFailure { Log.e(TAG, "Falha no envio imediato pelo serviço BLE.", it) }
            }
        }
        val prefs = getSharedPreferences("hband_settings", MODE_PRIVATE)
        bleScope.recordLiveReadingsWithSync(
            readings = bleManager.latestTelemetry,
            savingEnabled = { prefs.getBoolean("auto_ingest_live", true) },
            save = { telemetry ->
                val patientId = db.userProfileDao().getUserProfile()?.patientId ?: bleManager.currentPatientId
                historyRepository.persistTelemetry(telemetry, patientId)
            },
            sync = { historyRepository.processQueueDetailed() },
            onFailure = { error ->
                Log.e("HBandHealthSyncApp", "Falha ao salvar leitura ao vivo; a coleta de novas leituras continua.", error)
            },
            onSyncFailure = {
                Log.e("HBandHealthSyncApp", "Falha ao processar envios; confira a fila preservada no aparelho.")
            },
        )
    }

    private companion object {
        const val TAG = "HBandHealthSyncApp"
    }
}

/**
 * MainViewModel and other early consumers must not read [HBandHealthSyncApp.bleManager]
 * (the old lateinit getter). That throws [UninitializedPropertyAccessException] on
 * every cold start until storage/runtime finish, which Android then restart-loops.
 */
fun resolveRuntimeBleManager(
    application: Application,
    fallback: () -> HBandBleManager,
): HBandBleManager = (application as? HBandHealthSyncApp)?.readyBleManagerOrNull() ?: fallback()
