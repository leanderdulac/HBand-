import CoreBluetooth
import Foundation
import os
import SwiftUI
import UIKit
import VeepooBleSDK
import shared

private let bleLog = Logger(subsystem: "br.com.next2u.saude.paciente", category: "ble")

/// P0 Veepoo session: scan, connect, senha 0000, FC ao vivo, SpO₂, passos, pressão e bateria.
///
/// VeepooBleSDK owns the real `CBCentralManager`. A dummy sidecar with a restore
/// id never saw the VE30, so iOS did not relaunch this process after suspend.
/// We replace the SDK manager (same restore id, our forwarder) at launch.
///
/// Enum cases use `rawValue` from `VPPublicDefine.h`. Swift strips ObjC prefixes
/// (`BleConnectSuccess` → `.connectSuccess`), so matching header names fails.
@MainActor
final class VeepooSession: NSObject, ObservableObject {
    static let shared = VeepooSession()
    static let defaultPassword = "0000"
    static let restoreId = "br.com.next2u.saude.paciente.ble"

    @Published var isScanning = false
    @Published var devices: [ScannedWatch] = []
    @Published var connected: ScannedWatch?
    @Published var sessionMessage = "Toque em Buscar relógio. Use só este app — não abra o H Band oficial ao mesmo tempo."
    @Published var hardwareReady = false
    @Published var heartRate: Int = 0
    @Published var spo2: Int = 0
    @Published var steps: Int = 0
    @Published var systolic: Int = 0
    @Published var diastolic: Int = 0
    @Published private(set) var stepsUpdatedAt: Date?
    @Published private(set) var bloodUpdatedAt: Date?
    /// O firmware avisou que o sensor perdeu o pulso. A leitura daquele instante não entra.
    @Published var offWrist = false
    /// Modo privado da PA, só depois que o relógio confirma.
    @Published var bpCalibrated = false
    @Published var bpReferenceSystolic = 0
    @Published var bpReferenceDiastolic = 0
    @Published var bpCalibrationMessage = ""
    @Published var bpCalibrationPending = false
    @Published var batteryPercent: Int?
    /// Última carga REAL lida do relógio (guardada no aparelho): a tela mostra mesmo desconectado.
    @Published private(set) var rememberedBatteryPercent: Int?
    @Published private(set) var rememberedBatteryAt: Date?
    private var lastBatteryReadAt: Date?
    private static let batteryPctKey = "last_watch_battery_pct"
    private static let batteryAtKey = "last_watch_battery_at"
    @Published var lastClientReadingId: String?
    @Published var lastFlushMessage = ""
    @Published var lastHttpCode: Int = 0
    @Published var pendingCount: Int = 0
    @Published var failedCount: Int = 0
    @Published var isFlushing = false
    @Published var lastFlushSyncedCount: Int = 0
    @Published var localMetricCount: Int = 0
    @Published var localSummary = ""
    @Published var ingestUrl = VeepooSession.bundledString("Next2UCoreBaseUrl")
        ?? "https://healthtech-secure-api-5794833455.us-central1.run.app/"
    @Published var ingestKey = ""
    @Published var lastBleEvent = "Nenhum evento BLE ainda"
    @Published var lastBleEventAt: Date?
    @Published var bleConnectionLabel = "Sem ligação"
    @Published var lastUploadLabel = "Nenhum envio ainda"
    @Published var profileRevision = 0
    @Published var watchAlias = UserDefaults.standard.string(forKey: "last_veepoo_name") ?? ""
    @Published var renameStatus = ""
    /// Nome da pulseira enviado ao Core (`device_label`) em todo envio. Ver `resolvedDeviceLabel`.
    @Published var deviceLabel: String = VeepooSession.initialDeviceLabel()
    @Published var watchTimeSyncing = false
    @Published var watchTimeStatus = ""
    @Published var watchTimeLastSync: Date? = UserDefaults.standard.object(forKey: "watch_time_sync_at") as? Date
    /// Medição automática de batimentos configurada no relógio (nil = não informado).
    @Published var watchAutoHeartOn: Bool?
    private var watchTimeAttempt: UUID?
    private static var is24HourClock: Bool {
        let f = DateFormatter.dateFormat(fromTemplate: "j", options: 0, locale: .current) ?? "HH"
        return !f.contains("a")
    }

    private let manager = VPBleCentralManage.sharedBleManager()!
    private let forwarder = VeepooCentralForwarder()
    private var lastAddress: String? {
        get { UserDefaults.standard.string(forKey: "last_veepoo_address") }
        set { UserDefaults.standard.set(newValue, forKey: "last_veepoo_address") }
    }
    private var lastName: String? {
        get { UserDefaults.standard.string(forKey: "last_veepoo_name") }
        set {
            UserDefaults.standard.set(newValue, forKey: "last_veepoo_name")
            watchAlias = newValue ?? ""
        }
    }

    var displayWatchName: String {
        if !watchAlias.isEmpty { return watchAlias }
        return connected?.name ?? ""
    }

    /// Relógio já pareado neste iPhone (sessão atual ou endereço salvo).
    var hasPairedWatch: Bool {
        if connected != nil || hardwareReady { return true }
        let saved = lastAddress?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return !saved.isEmpty
    }
    private var lastPeripheralUUID: String? {
        get { UserDefaults.standard.string(forKey: "last_veepoo_uuid") }
        set { UserDefaults.standard.set(newValue, forKey: "last_veepoo_uuid") }
    }
    private var autoReconnectEnabled: Bool {
        UserDefaults.standard.object(forKey: "auto_reconnect_ble") as? Bool ?? true
    }
    private var userRequestedDisconnect = false
    /// One pending backoff retry at a time (503/429 from the Core).
    private var scheduledRetry: Task<Void, Never>?
    private var heartRunning = false
    private var spo2Running = false
    private var bloodRunning = false
    /// Modo da PA que está em curso (0 geral, 1 privado). O stop usa o mesmo.
    private var bloodTestModeInFlight: UInt = 0
    private var liveWearKnown = false
    private var liveWearOn = true
    private var lastMeasurementAtMs: Int64 = 0
    private var bpObservedAtMs: Int64 = 0
    /// Leitura explícita da detecção de uso: 1 ligada, 2 desligada. Nil = ainda não leu.
    private var wearDetectRead: Int?
    private var bpCalibrationAttempt: UUID?
    private static let bpPrivateKey = "bp_private_calibrated"
    private static let bpRefSysKey = "bp_ref_sys"
    private static let bpRefDiaKey = "bp_ref_dia"
    private var bloodUnsupported = false
    private var bloodWaiter: CheckedContinuation<Void, Never>?
    private var lastStepPullAt = Date.distantPast
    private var lastStepsCalories: Float = 0
    private var lastStepsDistanceMeters: Float = 0
    private var heartSamplesThisBurst = 0
    private var cycleGotReading = false
    private var sensorBusy: Bool { heartRunning || spo2Running || bloodRunning }
    private var consecutiveEmptyCycles = 0
    private var nextCycleAt = Date.distantPast
    /// Segundo plano: o app só lê o histórico gravado. Um teste ao vivo (FC/SpO₂/PA)
    /// é parado ao ir para o fundo — deixá-lo ligado era o que descarregava o relógio.
    private var backgroundStreaming = false
    /// Service-UUID scan kept by iOS after suspend. Not the user-facing scan.
    private var backgroundWakeScan = false
    /// Closed-set label for `sync_wake`. Not clinical data.
    private var syncWake = "foreground"
    /// Set when a background history read must win over an in-flight policy write.
    private var abandonPolicyWrites = false
    private var lastStallCheckAt = Date()
    static let batteryPolicyUUIDKey = "veepoo_battery_policy_uuid"
    private var lastRecordAt = Date.distantPast
    private var lastFlushAt = Date.distantPast
    private var deferredFlush: Task<Void, Never>?
    private var lastHistoryPullAt = Date.distantPast
    static let minUploadInterval: TimeInterval = 60
    static let historyPullMinInterval: TimeInterval = 5 * 60
    /// Liveness of the measurement loop. The FC/SpO₂ rotation is driven only by BLE
    /// callbacks, so one missed callback used to freeze it forever (no readings, no POSTs).
    private var lastSampleAt = Date()
    private var measureStartedAt = Date()
    private var gattUpSince: Date?
    private var stallTimer: DispatchSourceTimer?
    /// Single in-flight Veepoo connect. Without it every didConnect (the SDK itself calls
    /// connect) re-entered veepooSDKConnectDevice, producing a storm of parallel sessions,
    /// "pairing fail" / "check result fail", and an FC test that never returned values.
    private var sessionAttemptAt: Date?
    /// One auto-connect to the last known watch per user scan.
    private var autoConnectAttemptedThisScan = false

    /// Services the Veepoo SDK itself scans for, plus the Nordic UART.
    /// A peripheral already connected on one of these is a compatible watch
    /// even when the patient renamed it. 180A/180D are intentionally absent:
    /// almost every headphone and phone exposes them.
    private static let trustedConnectedServiceUUIDs: [CBUUID] = [
        CBUUID(string: "FEE7"),
        CBUUID(string: "FFFF"),
        CBUUID(string: "0001"),
        CBUUID(string: "6E400001-B5A3-F393-E0A9-E50E24DCCA9E"),
    ]

    /// Other services VE30-class bands expose. Listed only when the name also
    /// matches, so a connected serial dongle does not fill the patient list.
    private static let namedOnlyConnectedServiceUUIDs: [CBUUID] = [
        CBUUID(string: "FFF0"),
        CBUUID(string: "FFF6"),
        CBUUID(string: "FFE0"),
        CBUUID(string: "5554"),
    ]

    private func beginSessionAttempt(_ origin: String) -> Bool {
        if let at = sessionAttemptAt, Date().timeIntervalSince(at) < Self.handshakeAttemptTimeout {
            return false
        }
        sessionAttemptAt = Date()
        return true
    }

    struct ScannedWatch: Identifiable, Equatable {
        var id: String { uuid.isEmpty ? address : uuid }
        var name: String
        var address: String
        let uuid: String
        let rssi: Int
        let isOsConnected: Bool
        let model: VPPeripheralModel

        static func == (lhs: ScannedWatch, rhs: ScannedWatch) -> Bool {
            if !lhs.uuid.isEmpty, !rhs.uuid.isEmpty { return lhs.uuid == rhs.uuid }
            return !lhs.address.isEmpty && lhs.address == rhs.address
        }
    }

    /// Info.plist only; safe off the main actor.
    nonisolated static func bundledString(_ key: String) -> String? {
        guard let v = Bundle.main.object(forInfoDictionaryKey: key) as? String else { return nil }
        let t = v.trimmingCharacters(in: .whitespacesAndNewlines)
        return (t.isEmpty || t.hasPrefix("$(")) ? nil : t
    }

    /// Must run on the main thread before `didFinishLaunching` returns so iOS
    /// can deliver `willRestoreState` (TN3115).
    static func installAtLaunch() {
        _ = shared
        IngestURLSession.shared.prepare()
        if UIApplication.shared.applicationState != .active {
            shared.handleColdBackgroundLaunch()
        }
    }

    override init() {
        super.init()
        if let at = UserDefaults.standard.object(forKey: Self.batteryAtKey) as? Date,
           UserDefaults.standard.object(forKey: Self.batteryPctKey) != nil {
            let pct = UserDefaults.standard.integer(forKey: Self.batteryPctKey)
            if (0...100).contains(pct) { rememberedBatteryPercent = pct; rememberedBatteryAt = at }
        }
        if UserDefaults.standard.bool(forKey: Self.bpPrivateKey) {
            let sys = UserDefaults.standard.integer(forKey: Self.bpRefSysKey)
            let dia = UserDefaults.standard.integer(forKey: Self.bpRefDiaKey)
            if WatchReadingFilter.isValidBpReference(systolic: sys, diastolic: dia) {
                bpCalibrated = true
                bpReferenceSystolic = sys
                bpReferenceDiastolic = dia
            }
        }
        manager.isLogEnable = true
        manager.is24HourFormat = true
        // O reconectar automático do SDK fazia, com o relógio fora de alcance, um scan e duas
        // buscas de periféricos ligados POR SEGUNDO (dreno de bateria). Fica sempre desligado:
        // a reconexão é um único connect pendente do iOS (sem timeout, baixo consumo) +
        // scan ocasional com backoff só quando o periférico é desconhecido (ver backoffScan).
        manager.automaticConnection = false
        // Default rrisLimit is -85: the SDK drops weaker ads, so a VE30 on the
        // wrist (phone in pocket / other hand) never appears. -127 is the BLE floor.
        manager.manufacturerIDFilter = false
        manager.rrisLimit = -127
        // Veepoo's 30s timer cancelled pending iOS connects. Keep the system
        // pending-connect until the VE30 advertises again.
        manager.connectionTimeout = .max
        manager.deviceConfirmTimeout = 30
        attachRestorableCentral()
        configureIngest()
        refreshLocalStore()
        note("Sessão BLE criada. Restore id \(Self.restoreId).")
        startStallWatchdog()
        let nc = NotificationCenter.default
        nc.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.handleEnteredBackground() }
        }
        nc.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.handleWillEnterForeground() }
        }
        nc.addObserver(forName: UIApplication.protectedDataDidBecomeAvailableNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated {
                guard PatientStoreBootstrap.prepare() else { return }
                self?.flushQueueOnly()
            }
        }
        // Fuso ou hora do iPhone mudou: reacerta o relógio se houver sessão.
        for name in [Notification.Name.NSSystemTimeZoneDidChange, UIApplication.significantTimeChangeNotification] {
            nc.addObserver(forName: name, object: nil, queue: .main) { [weak self] n in
                MainActor.assumeIsolated {
                    guard let self, self.hardwareReady else { return }
                    self.note("Hora: \(n.name.rawValue) — reacertando relógio.")
                    self.syncWatchTime(manual: false)
                }
            }
        }
    }

    /// Tempo máximo de uma tentativa de senha 0000. 8 s derrubava o link em RSSI fraco
    /// (relógio no pulso, iPhone no bolso) e o cancelamento virava um loop de
    /// desconexão. O watchdog só religa o link no primeiro plano, e nunca por tempo
    /// que passou com o processo suspenso.
    static let handshakeAttemptTimeout: TimeInterval = BackgroundSyncPolicy.handshakeTimeout
    static let watchdogInterval: TimeInterval = 3
    private var handshakeRetries = 0
    private var passwordSentAt: Date?

    /// Runs whenever the process is awake (foreground, or the ~10 s windows iOS grants on
    /// each GATT indication in background) and restarts a stuck handshake/measurement.
    private func startStallWatchdog() {
        let timer = DispatchSource.makeTimerSource(queue: .main)
        timer.schedule(deadline: .now() + Self.watchdogInterval, repeating: Self.watchdogInterval, leeway: .seconds(1))
        timer.setEventHandler { [weak self] in
            MainActor.assumeIsolated { self?.checkStall() }
        }
        timer.resume()
        stallTimer = timer
    }

    private func checkStall() {
        let now = Date()
        let sinceLastCheck = now.timeIntervalSince(lastStallCheckAt)
        lastStallCheckAt = now
        guard autoReconnectEnabled, !userRequestedDisconnect else { return }
        if Self.isInBackground {
            _ = PatientStoreBootstrap.prepare()
        }
        if !hardwareReady {
            // GATT up but the Veepoo password handshake never finished (e.g. "bluetooth pairing
            // fail" from the SDK, or a connect issued before poweredOn that the SDK dropped).
            guard manager.centralManager.state == .poweredOn,
                  let since = gattUpSince,
                  let uuid = lastPeripheralUUID.flatMap(UUID.init(uuidString:)),
                  let peripheral = manager.centralManager.retrievePeripherals(withIdentifiers: [uuid]).first,
                  peripheral.state == .connected else {
                if Self.isInBackground { startBackgroundWakeScan(reason: "watchdog") }
                return
            }
            let attemptAge = now.timeIntervalSince(sessionAttemptAt ?? since)
            let action = BackgroundSyncPolicy.handshakeAction(
                attemptAge: attemptAge,
                retriesSoFar: handshakeRetries,
                sinceLastCheck: sinceLastCheck,
                inBackground: Self.isInBackground
            )
            if action.resetClock {
                sessionAttemptAt = now
                note("Watchdog: o app ficou suspenso. A senha ganha uma nova janela, sem derrubar o link.")
                return
            }
            if action.resetLink {
                note("Watchdog: handshake sem resposta após \(handshakeRetries) tentativas (\(Int(now.timeIntervalSince(since))) s). Religando o link com o relógio.")
                handshakeRetries = 0
                gattUpSince = nil
                sessionAttemptAt = nil
                passwordSentAt = nil
                // didDisconnect → keepPendingConnect → didConnect → resumeSession.
                manager.centralManager.cancelPeripheralConnection(peripheral)
                return
            }
            if action.retryPassword {
                handshakeRetries += 1
                sessionAttemptAt = nil
                passwordSentAt = nil
                note("Watchdog: handshake parado há \(Int(attemptAge)) s (tentativa \(handshakeRetries)). Repondo a senha sem derrubar o link.")
                resumeSession(peripheral)
            }
            return
        }
        advanceMeasurementCycle(now: now)
    }

    // MARK: - Ciclo de medição pontual (FC → SpO₂ → PA se devida → pausa)

    /// Pausa e cadência: ver `MeasurementCyclePolicy` (5 min FC/SpO₂, 30 min PA).
    static let cycleIdleSeconds: TimeInterval = MeasurementCyclePolicy.cycleIdleSeconds
    static let maxIdleSeconds: TimeInterval = MeasurementCyclePolicy.maxIdleSeconds
    static let heartStageTimeout: TimeInterval = 45
    static let oxygenStageTimeout: TimeInterval = 40
    /// O teste Veepoo de pressão leva ~50–55 s; um pouco de folga para o callback.
    static let bloodStageTimeout: TimeInterval = 70
    static let bloodCadence: TimeInterval = MeasurementCyclePolicy.bloodCadence
    /// Leitura do total de passos do dia, sem coincidir com testes longos.
    static let stepPullInterval: TimeInterval = WatchBatteryPolicy.stepPullSeconds
    static let heartSamplesPerCycle = 2
    private var consecutiveStageFailures = 0
    private var bloodIsDue: Bool {
        MeasurementCyclePolicy.bloodIsDue(
            unsupported: bloodUnsupported,
            lastSuccessAt: bloodUpdatedAt,
            now: Date()
        )
    }

    /// Primeira tentativa após ciclo vazio (fora do pulso/ocupado) em 2 min; depois 4, 8, 16, 30.
    static let emptyRetrySeconds: TimeInterval = MeasurementCyclePolicy.emptyRetrySeconds
    /// Relógio ocupado no teste de FC: espera curta, sem loop de 1 s.
    static let backgroundBusyRetry: TimeInterval = 15
    /// Sem amostra nova neste intervalo: puxa o histórico gravado no relógio.
    static let staleHistoryPull: TimeInterval = 12 * 60

    static func idleSeconds(afterEmptyCycles empty: Int) -> TimeInterval {
        MeasurementCyclePolicy.idleSeconds(afterEmptyCycles: empty)
    }

    /// Chamado pelo watchdog (3 s) e por eventos BLE: encerra estágio vencido e inicia o
    /// próximo ciclo só quando a pausa terminou.
    private func advanceMeasurementCycle(now: Date = Date()) {
        guard hardwareReady else { return }
        pullTodayStepsIfDue(now: now)
        if bloodRunning {
            if now.timeIntervalSince(measureStartedAt) > Self.bloodStageTimeout {
                note("Ciclo: pressão sem resultado em \(Int(Self.bloodStageTimeout)) s.")
                endBlood(reason: "pressão sem resultado", failed: true)
            }
            return
        }
        if heartRunning, now.timeIntervalSince(measureStartedAt) > Self.heartStageTimeout {
            note("Ciclo: FC sem resultado completo em \(Int(Self.heartStageTimeout)) s.")
            stopHeart()
            if cycleGotReading { startOxygen() } else { finishCycle(reason: "FC sem leitura", failed: true) }
            return
        }
        if spo2Running, now.timeIntervalSince(measureStartedAt) > Self.oxygenStageTimeout {
            note("Ciclo: SpO₂ sem resultado em \(Int(Self.oxygenStageTimeout)) s.")
            continueAfterOxygen(reason: "SpO₂ sem resultado", failed: true)
            return
        }
        if WatchBatteryPolicy.automaticLiveLoop, !sensorBusy, now >= nextCycleAt {
            startCycle(reason: "pausa concluída")
            return
        }
        // Build 19: o relógio mede sozinho (medição automática do firmware); o app só lê o
        // histórico gravado a cada 30 min, sem ligar sensor óptico.
        if !sensorBusy, WatchBatteryPolicy.historyPollDue(lastPullAt: lastHistoryPullAt, now: now) {
            pullWatchHistory(reason: "leitura periódica do histórico")
        }
        // Bateria a cada 5 min com o relógio pronto: um comando BLE curto, sem sensor óptico.
        if hardwareReady, !sensorBusy, WatchBatteryDisplay.pollDue(lastReadAt: lastBatteryReadAt, now: now) {
            readBattery()
        }
    }

    private var lastManualMeasureAt: Date?

    /// Toque do paciente em "Medir agora" (primeiro plano): um ciclo FC → SpO₂ → PA (se
    /// devida), sem reagendar. Único caminho que liga o teste óptico ao vivo no build 19.
    func measureNow() {
        let now = Date()
        guard hardwareReady else {
            sessionMessage = "Conecte o relógio para medir."
            return
        }
        guard WatchBatteryPolicy.manualAllowed(lastManualAt: lastManualMeasureAt, now: now, foreground: !Self.isInBackground) else {
            sessionMessage = "Medição recente. Aguarde um minuto para medir de novo."
            return
        }
        guard !sensorBusy else {
            sessionMessage = "O relógio já está medindo."
            return
        }
        lastManualMeasureAt = now
        sessionMessage = "Medindo no relógio… mantenha a pulseira no pulso."
        startCycle(reason: "medição manual", force: true)
    }

    /// Deixa no relógio a medição automática econômica (FC 30 min, PA 60 min, resto desligado).
    private func applyBatterySafeAutoMonitor() {
        guard hardwareReady, let pm = manager.peripheralManage else {
            startHistoryReadAfterPolicy()
            return
        }
        pm.veepooSDKReadAutoMonitSwitchInfo { [weak self] models in
            BleMain.run {
                guard let self, self.hardwareReady, !self.abandonPolicyWrites else { return }
                guard let models else {
                    self.closeLegacyContinuousSwitches()
                    return
                }
                var changes: [VPAutoMonitTestModel] = []
                for model in models {
                    let slot = WatchBatteryPolicy.Slot(
                        kind: Int(model.type.rawValue),
                        on: model.on,
                        intervalMinutes: Int(model.timeInterval),
                        minStep: Int(model.minStepValue)
                    )
                    guard let target = WatchBatteryPolicy.desired(slot) else { continue }
                    model.on = target.on
                    model.timeInterval = UInt16(clamping: target.intervalMinutes)
                    changes.append(model)
                }
                NSLog("[Next2U] Medição automática: %d ajuste(s) pela política de bateria", changes.count)
                self.writeAutoMonitSequentially(changes)
            }
        }
    }

    /// Interruptores antigos (PPG contínuo, SpO₂ noturno, temperatura, ECG sempre
    /// ligado, etc.) ficam na memória do relógio. Um app anterior pode tê-los
    /// deixado abertos; cada conexão os fecha, um comando por vez.
    private func closeLegacyContinuousSwitches() {
        writeLegacySwitches(WatchBatteryPolicy.legacySwitchesToClose)
    }

    private func writeLegacySwitches(_ kinds: [WatchBatteryPolicy.LegacySwitch]) {
        guard let kind = kinds.first else {
            if let uuid = connected?.uuid, !uuid.isEmpty {
                UserDefaults.standard.set(uuid, forKey: Self.batteryPolicyUUIDKey)
            }
            readWatchAutoMeasure()
            startHistoryReadAfterPolicy()
            return
        }
        guard hardwareReady, let pm = manager.peripheralManage,
              let type = VPSettingBaseFunctionSwitchType(rawValue: kind.rawValue),
              let close = VPSettingFunctionState(rawValue: 2) else {
            writeLegacySwitches(Array(kinds.dropFirst()))
            return
        }
        let rest = Array(kinds.dropFirst())
        pm.veepooSDKSettingBaseFunctionType(type, settingState: close) { [weak self] state in
            BleMain.run {
                guard let self, !self.abandonPolicyWrites else { return }
                NSLog("[Next2U] Interruptor contínuo %d fechado: estado %d", kind.rawValue, state.rawValue)
                self.writeLegacySwitches(rest)
            }
        }
    }

    /// Uma escrita por vez: o firmware descarta comandos sobrepostos.
    private func writeAutoMonitSequentially(_ models: [VPAutoMonitTestModel]) {
        guard let model = models.first else {
            closeLegacyContinuousSwitches()
            return
        }
        guard hardwareReady, let pm = manager.peripheralManage else {
            closeLegacyContinuousSwitches()
            return
        }
        let rest = Array(models.dropFirst())
        pm.veepooSDKSetAutoMonitSwitch(with: model) { [weak self] success, _ in
            BleMain.run {
                guard let self, !self.abandonPolicyWrites else { return }
                NSLog("[Next2U] Medição automática tipo %d → %@ a cada %d min: %@",
                      Int(model.type.rawValue), model.on ? "ligada" : "desligada",
                      Int(model.timeInterval), success ? "ok" : "falhou")
                self.writeAutoMonitSequentially(rest)
            }
        }
    }

    private func startCycle(reason: String, force: Bool = false) {
        guard MeasurementCyclePolicy.shouldStartCycle(
            hardwareReady: hardwareReady,
            sensorBusy: sensorBusy,
            now: Date(),
            nextCycleAt: nextCycleAt,
            force: force
        ) else { return }
        cycleGotReading = false
        note("Ciclo de medição: início (\(reason)).")
        NSLog("[Next2U] Ciclo de medição: início (%@)", reason)
        startHeart()
    }

    /// Encerra todos os testes ao vivo e agenda a próxima janela. Nunca religa a FC aqui:
    /// religar imediatamente (build 16/17 em segundo plano) deixava o PPG do VE30
    /// ligado até acabar a bateria.
    private func finishCycle(reason: String, failed: Bool = false) {
        stopSensors()
        if failed {
            consecutiveStageFailures += 1
        } else if cycleGotReading {
            consecutiveStageFailures = 0
        }
        consecutiveEmptyCycles = cycleGotReading ? 0 : consecutiveEmptyCycles + 1
        var idle = Self.idleSeconds(afterEmptyCycles: consecutiveEmptyCycles)
        if failed {
            idle = max(idle, MeasurementCyclePolicy.failureBackoff(afterConsecutiveFailures: consecutiveStageFailures))
        }
        nextCycleAt = Date().addingTimeInterval(idle)
        let msg = "Ciclo de medição: fim (\(reason)); leitura=\(cycleGotReading ? "sim" : "não"); próxima em \(Int(idle / 60)) min."
        note(msg)
        NSLog("[Next2U] %@", msg)
        if cycleGotReading {
            sessionMessage = "Medição concluída. Próxima em \(Int(idle / 60)) min."
        }
    }

    func configureIngest() {
        let key = ingestKey.trimmingCharacters(in: .whitespacesAndNewlines)
        if !Self.loggedIngestConfig {
            Self.loggedIngestConfig = true
            // Só presença/tamanho — nunca o valor.
            let builtIn = VeepooSession.bundledString("Next2UIngestApiKey") ?? ""
            NSLog("[Next2U] Configuração de envio: URL embutida=%@ chave embutida=%@ (len %d) aparelho=%@",
                  VeepooSession.bundledString("Next2UCoreBaseUrl") == nil ? "não" : "sim",
                  builtIn.isEmpty ? "não" : "sim", builtIn.count, deviceLabel)
        }
        IngestRuntime.shared.setDeviceLabel(raw: deviceLabel)
        IngestRuntime.shared.setAppVersion(raw: Self.appVersionString)
        publishUploadContext()
        IngestRuntime.shared.configure(
            baseUrl: ingestUrl,
            overrideKey: key.isEmpty ? nil : key,
            builtInKey: VeepooSession.bundledString("Next2UIngestApiKey") ?? ""
        )
        pendingCount = Int(IngestRuntime.shared.pendingCount())
        failedCount = Int(IngestRuntime.shared.failedCount())
        refreshLocalStore()
    }

    private static var loggedIngestConfig = false
    /// "ios-<marketing>+<build>" (CFBundleShortVersionString+CFBundleVersion).
    /// Both the Ktor client and the background URLSession send this as X-App-Version.
    /// An unexpanded xcconfig placeholder is not a version.
    static let appVersionString: String = {
        let info = Bundle.main.infoDictionary
        func expanded(_ key: String, fallback: String) -> String {
            let raw = (info?[key] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if raw.isEmpty || raw.hasPrefix("$(") { return fallback }
            return raw
        }
        return "ios-\(expanded("CFBundleShortVersionString", fallback: "0.1.0"))+\(expanded("CFBundleVersion", fallback: "0"))"
    }()

    /// Send-time snapshot. `screen_locked` is the inverse of protected-data
    /// availability (no location). Battery is the last SDK percent, or -1 when
    /// the SDK has not reported one (the shared client sends JSON null).
    func publishUploadContext() {
        let state = UIApplication.shared.applicationState == .background ? "background" : "foreground"
        let locked = !UIApplication.shared.isProtectedDataAvailable
        let percent = batteryPercent ?? -1
        IngestRuntime.shared.setUploadContext(
            appState: state,
            screenLocked: locked,
            watchBatteryPct: Int32(percent)
        )
        IngestRuntime.shared.setSyncWake(raw: syncWake)
    }

    func publishSyncWake(_ wake: String) {
        syncWake = wake
        publishUploadContext()
    }

    /// Nome da pulseira escolhido pelo paciente em Meu perfil (vazio = segue o nome do perfil).
    static let wristbandNameKey = "wristband_name"
    /// Último `device_label` efetivo (cache para envios antes de o perfil abrir).
    static let deviceLabelCacheKey = "device_label_effective"
    /// Chave antiga (build 6-10, ex.: "iPhone de LFM" fixo); não é mais usada.
    static let legacyDeviceLabelKey = "device_label"

    /// Sugestão a partir do nome do perfil: "Pulseira de <nome>".
    static func defaultWristbandName(profileName: String) -> String? {
        let name = profileName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty else { return nil }
        return IngestRuntime.shared.sanitizeDeviceLabel(raw: "Pulseira de \(name)")
    }

    /// Nome salvo pelo paciente > "Pulseira de <nome do perfil>" > modelo do aparelho.
    static func resolvedDeviceLabel(profileName: String?) -> String {
        let defaults = UserDefaults.standard
        if let saved = IngestRuntime.shared.sanitizeDeviceLabel(raw: defaults.string(forKey: wristbandNameKey)) {
            return saved
        }
        if let profileName, let suggested = defaultWristbandName(profileName: profileName) {
            return suggested
        }
        return IngestRuntime.shared.sanitizeDeviceLabel(raw: UIDevice.current.model) ?? "iPhone"
    }

    static func initialDeviceLabel() -> String {
        let defaults = UserDefaults.standard
        defaults.removeObject(forKey: legacyDeviceLabelKey)
        // Teste (devicectl/Xcode): `-Next2UDeviceLabel "…"` define o nome da pulseira.
        if let arg = defaults.volatileDomain(forName: UserDefaults.argumentDomain)["Next2UDeviceLabel"] as? String,
           let clean = IngestRuntime.shared.sanitizeDeviceLabel(raw: arg) {
            defaults.set(clean, forKey: wristbandNameKey)
        }
        if defaults.string(forKey: wristbandNameKey) == nil,
           let cached = IngestRuntime.shared.sanitizeDeviceLabel(raw: defaults.string(forKey: deviceLabelCacheKey)) {
            return cached
        }
        return resolvedDeviceLabel(profileName: nil)
    }

    /// Salva o nome da pulseira (vazio ou igual à sugestão = segue o nome do perfil).
    func saveWristbandName(_ proposed: String, profileName: String) {
        let clean = IngestRuntime.shared.sanitizeDeviceLabel(raw: proposed)
        if clean == nil || clean == Self.defaultWristbandName(profileName: profileName) {
            UserDefaults.standard.removeObject(forKey: Self.wristbandNameKey)
        } else {
            UserDefaults.standard.set(clean, forKey: Self.wristbandNameKey)
        }
        refreshDeviceLabel(profileName: profileName)
    }

    /// Instalações com nome salvo e identificação padrão (PAT-HBAND-001) ganham uma identificação
    /// própria uma única vez. Também aplica a identificação aos envios (inclusive à fila).
    @discardableResult
    func ensurePatientId() -> String {
        let p = PatientStore.shared.profile()
        var current = p.patientId
        let resolved = PatientIdentity.resolved(current: current, fullName: p.fullName)
        if resolved != current {
            let saved = PatientStore.shared.saveProfile(
                profile: UserProfile(
                    id: p.id, patientId: resolved, fullName: p.fullName, age: p.age, gender: p.gender,
                    heightCm: p.heightCm, weightKg: p.weightKg, dailyStepGoal: p.dailyStepGoal,
                    targetWaterMl: p.targetWaterMl, emergencyContact: p.emergencyContact,
                    medicalNotes: p.medicalNotes
                )
            )
            if saved {
                current = resolved
                note("Identificação do paciente criada: \(resolved)")
            }
        }
        IngestRuntime.shared.setPatientId(raw: current)
        return current
    }

    /// Recalcula o `device_label` (perfil aberto) e aplica nos próximos envios.
    func refreshDeviceLabel(profileName: String? = nil) {
        let name = profileName ?? PatientStore.shared.profile().fullName
        let label = Self.resolvedDeviceLabel(profileName: name)
        UserDefaults.standard.set(label, forKey: Self.deviceLabelCacheKey)
        IngestRuntime.shared.setDeviceLabel(raw: label)
        if label != deviceLabel {
            deviceLabel = label
            note("Nome da pulseira atualizado.")
        }
    }

    func refreshLocalStore() {
        localMetricCount = Int(PatientStore.shared.metricCount())
        localSummary = PatientStore.shared.localSummary()
    }

    func onStoreReady() {
        note("Store cifrado pronto.")
        ensurePatientId()
        refreshDeviceLabel()
        reconnectLastKnown(reason: "store pronto")
        flushNow()
    }

    func handleBecameActive() {
        note("App em primeiro plano.")
        publishSyncWake("foreground")
        _ = PatientStoreBootstrap.prepare()
        configureIngest()
        if hardwareReady {
            pullWatchHistory(reason: "primeiro plano")
        }
        advanceMeasurementCycle()
        reconnectLastKnown(reason: "primeiro plano")
        flushQueueOnly()
    }

    private static var isInBackground: Bool {
        UIApplication.shared.applicationState == .background
    }

    /// Envia o que está na fila (com beginBackgroundTask) e passa a FC contínua para que
    /// as notificações do relógio continuem acordando o app com o iPhone bloqueado.
    func handleEnteredBackground() {
        BleWakeLock.shared.ping()
        note("App em segundo plano.")
        publishSyncWake("background_entry")
        _ = PatientStoreBootstrap.prepare()
        Task { await self.performFlush() }
        scheduleBackgroundUpload()
        IngestBackground.schedule()
        guard hardwareReady else {
            startBackgroundWakeScan(reason: "entrada em segundo plano")
            return
        }
        backgroundStreaming = true
        // Não manter um teste óptico ligado em segundo plano: os timers congelam e o PPG
        // ficava ligado até acabar a bateria. Parar o teste também corta o notify GATT,
        // e o iOS suspende o processo em ~25 s: o timer de 30 min não dispara até o
        // paciente abrir o app. A leitura do histórico tem de caber nesta janela.
        let plan = BackgroundSyncPolicy.onEnteredBackground(lastHistoryPullAt: lastHistoryPullAt, now: Date())
        if plan.stopLiveSensors {
            stopSensors(force: true)
            finishCycle(reason: "segundo plano")
        }
        if plan.pullHistory {
            pullWatchHistory(reason: "entrada em segundo plano", force: true)
        }
    }

    /// Restore / BGTask / GATT notify can relaunch into `.background` without
    /// `didEnterBackground` (the observer never fires on a cold start).
    func handleColdBackgroundLaunch() {
        BleWakeLock.shared.ping()
        note("Lançamento em segundo plano (restore, BLE ou BGTask).")
        publishSyncWake("cold_background")
        // SwiftUI `.task` often does not run on a BLE/BG relaunch. Without the
        // store, history read here is dropped until the patient opens the app.
        _ = PatientStoreBootstrap.prepare()
        reconnectLastKnown(reason: "lançamento em background")
        if !hardwareReady {
            startBackgroundWakeScan(reason: "lançamento em background")
        }
        flushQueueOnly()
        scheduleBackgroundUpload()
        IngestBackground.schedule()
    }

    func handleWillEnterForeground() {
        guard backgroundStreaming else { return }
        backgroundStreaming = false
        note("Primeiro plano: FC contínua encerrada, volta ao ciclo pontual.")
        if heartRunning {
            stopHeart()
            finishCycle(reason: "volta ao primeiro plano")
        }
    }

    /// Histórico gravado no relógio → fila (client_reading_id estável) → envio.
    private func pullWatchHistory(reason: String, force: Bool = false) {
        guard hardwareReady else { return }
        if !force, Date().timeIntervalSince(lastHistoryPullAt) < Self.historyPullMinInterval { return }
        lastHistoryPullAt = Date()
        let resumeHeart = heartRunning
        if resumeHeart { stopHeart() }
        stopOxygen()
        abortBlood(reason: "histórico")
        note("Lendo histórico do relógio (\(reason)).")
        manager.peripheralManage.veepooSdkStartReadDeviceAllData { [weak self] state, _, _, _ in
            BleMain.run {
                guard let self, state.rawValue == 2 else { return }
                if let current = self.connected { self.adoptSdkMac(from: current) }
                Task { @MainActor in
                    await self.enqueueWatchHistoryThenFlush()
                    self.advanceMeasurementCycle()
                }
            }
        }
    }

    func startScan(automatic: Bool = false) {
        backgroundWakeScan = false
        if !automatic {
            userRequestedDisconnect = false
            backoffScanTask?.cancel()
            backoffScanTask = nil
        }
        devices = []
        autoConnectAttemptedThisScan = false
        isScanning = true
        sessionMessage = "Procurando o relógio…"
        note(automatic ? "Scan Veepoo automático (10 s)." : "Scan Veepoo iniciado.")
        manager.manufacturerIDFilter = false
        manager.rrisLimit = -127
        guard manager.centralManager.state == .poweredOn else {
            sessionMessage = "Ligue o Bluetooth do iPhone."
            note("Scan adiado: Bluetooth ainda não está pronto.")
            return
        }
        // Relógios já ligados ao iOS (H Band oficial, Ajustes, restore) não anunciam.
        seedKnownAndConnectedWatches()
        // Scan amplo, como no Android (`startScan(null)`): sem UUID de serviço,
        // para um VE30 fraco ou só com nome ainda chegar. A lista do paciente é
        // filtrada em onDidDiscover. O scan do SDK sozinho aplica rrisLimit -85
        // e ignora periféricos já ligados.
        // One scan only: a second `scanForPeripherals` from the SDK would replace this one.
        manager.centralManager.scanForPeripherals(
            withServices: nil,
            options: [CBCentralManagerScanOptionAllowDuplicatesKey: true]
        )
    }

    func stopScan() {
        backgroundWakeScan = false
        manager.veepooSDKStopScanDevice()
        manager.centralManager.stopScan()
        isScanning = false
        autoScanStopTask?.cancel()
        autoScanStopTask = nil
    }

    /// iOS does not advertise already-connected BLE devices. Pull them from CoreBluetooth.
    private func seedKnownAndConnectedWatches() {
        if let uuid = lastPeripheralUUID.flatMap(UUID.init(uuidString:)) {
            for peripheral in manager.centralManager.retrievePeripherals(withIdentifiers: [uuid]) {
                offerRetrieved(peripheral, alreadyConnectedOnVeepooService: true)
            }
        }
        for peripheral in manager.centralManager.retrieveConnectedPeripherals(withServices: Self.trustedConnectedServiceUUIDs) {
            offerRetrieved(peripheral, alreadyConnectedOnVeepooService: true)
        }
        for peripheral in manager.centralManager.retrieveConnectedPeripherals(withServices: Self.namedOnlyConnectedServiceUUIDs) {
            offerRetrieved(peripheral, alreadyConnectedOnVeepooService: false)
        }
    }

    private func savedWatchAddresses() -> [String] {
        [lastAddress].compactMap { $0 }
    }

    private func savedPeripheralUuids() -> [String] {
        [lastPeripheralUUID].compactMap { $0 }
    }

    private func advertisedServiceUuids(_ advertisementData: [String: Any]) -> [String] {
        var ids: [String] = []
        let keys = [
            CBAdvertisementDataServiceUUIDsKey,
            CBAdvertisementDataOverflowServiceUUIDsKey,
        ]
        for key in keys {
            if let list = advertisementData[key] as? [CBUUID] {
                ids.append(contentsOf: list.map(\.uuidString))
            }
        }
        if let serviceData = advertisementData[CBAdvertisementDataServiceDataKey] as? [CBUUID: Data] {
            ids.append(contentsOf: serviceData.keys.map(\.uuidString))
        }
        return ids
    }

    private func offerRetrieved(_ peripheral: CBPeripheral, alreadyConnectedOnVeepooService: Bool) {
        let uuid = peripheral.identifier.uuidString
        guard WatchScanFilter.shouldList(
            name: peripheral.name,
            knownAddresses: savedWatchAddresses(),
            uuid: uuid,
            knownUuids: savedPeripheralUuids(),
            alreadyConnectedOnVeepooService: alreadyConnectedOnVeepooService
        ) else { return }
        guard let model = VPPeripheralModel(peripher: peripheral) else { return }
        upsertScanned(
            model: model,
            fallbackName: peripheral.name ?? lastName,
            rssi: 0,
            uuid: uuid,
            isOsConnected: peripheral.state == .connected || peripheral.state == .connecting
        )
    }

    func onDidDiscover(
        peripheral: CBPeripheral,
        advertisementData: [String: Any],
        rssi: NSNumber
    ) {
        guard isScanning || backgroundWakeScan else { return }
        let localName = advertisementData[CBAdvertisementDataLocalNameKey] as? String
        let manufacturer = advertisementData[CBAdvertisementDataManufacturerDataKey] as? Data
        let uuid = peripheral.identifier.uuidString
        let osConnected = peripheral.state == .connected || peripheral.state == .connecting
        let advertised: VPPeripheralModel? = VPPeripheralModel(
            peripher: peripheral,
            advertisementData: advertisementData,
            rssi: rssi
        )
        guard let model = advertised ?? VPPeripheralModel(peripher: peripheral) else { return }
        let mac = (model.deviceAddress ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let matchesKnown = BackgroundSyncPolicy.matchesKnownWatch(
            uuid: uuid,
            address: mac,
            knownUuids: savedPeripheralUuids(),
            knownAddresses: savedWatchAddresses()
        )
        // A background service scan must not list every nearby Veepoo band.
        guard isScanning || matchesKnown else { return }
        guard WatchScanFilter.shouldList(
            name: localName ?? peripheral.name ?? model.deviceName,
            serviceUuids: advertisedServiceUuids(advertisementData),
            manufacturerData: manufacturer,
            address: mac,
            knownAddresses: savedWatchAddresses(),
            uuid: uuid,
            knownUuids: savedPeripheralUuids()
        ) else { return }
        let rssiValue = rssi.intValue == 127 ? 0 : rssi.intValue
        upsertScanned(
            model: model,
            fallbackName: localName ?? peripheral.name ?? lastName,
            rssi: rssiValue,
            uuid: uuid,
            isOsConnected: osConnected
        )
    }

    private func upsertScanned(
        model: VPPeripheralModel,
        fallbackName: String?,
        rssi: Int,
        uuid: String,
        isOsConnected: Bool
    ) {
        let mac = (model.deviceAddress ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let ident = uuid.isEmpty ? mac : uuid
        guard !ident.isEmpty else { return }
        let resolvedName = [model.deviceName, fallbackName, lastName]
            .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
            .first { !$0.isEmpty } ?? WatchScanFilter.unnamedWatchLabel
        let watch = ScannedWatch(
            name: resolvedName,
            address: mac.isEmpty ? ident : mac,
            uuid: uuid.isEmpty ? ident : uuid,
            rssi: rssi,
            isOsConnected: isOsConnected,
            model: model
        )
        if let index = devices.firstIndex(where: {
            $0.uuid == watch.uuid || (!$0.address.isEmpty && $0.address == watch.address)
        }) {
            let previous = devices[index]
            devices[index] = ScannedWatch(
                name: watch.name,
                address: watch.address,
                uuid: watch.uuid,
                rssi: rssi != 0 ? rssi : previous.rssi,
                isOsConnected: watch.isOsConnected || previous.isOsConnected,
                model: watch.model
            )
        } else {
            devices.append(watch)
        }
        devices.sort {
            if $0.isOsConnected != $1.isOsConnected { return $0.isOsConnected && !$1.isOsConnected }
            return $0.rssi > $1.rssi
        }
        let matchesLast = (!watch.address.isEmpty && watch.address == lastAddress)
            || (!watch.uuid.isEmpty && watch.uuid == lastPeripheralUUID)
        if matchesLast, connected == nil, !userRequestedDisconnect, !autoConnectAttemptedThisScan {
            autoConnectAttemptedThisScan = true
            if backgroundWakeScan && !isScanning {
                backgroundWakeScan = false
                manager.centralManager.stopScan()
                lastName = watch.name
                rememberLastAddress(watch.address)
                if let peripheral = watch.model.peripheral, peripheral.state == .connected {
                    resumeSession(peripheral)
                } else {
                    keepPendingConnect(watch.model.peripheral)
                }
                note("Relógio conhecido visto em segundo plano. Ligação pendente.")
            } else {
                connect(watch)
            }
        }
    }

    func connect(_ watch: ScannedWatch) {
        userRequestedDisconnect = false
        stopScan()
        sessionMessage = "Conectando a \(watch.name)…"
        connected = watch
        rememberLastAddress(watch.address)
        lastName = watch.name
        rememberPeripheral(watch.model.peripheral)
        keepPendingConnect(watch.model.peripheral)
        manager.deviceShowConfirm = true
        manager.automaticConnection = false
        note("Connect Veepoo \(watch.name)")
        manager.veepooSDKConnectDevice(watch.model, deviceConnect: { [weak self] state in
            BleMain.run {
                self?.handleConnect(state, watch: watch)
            }
        })
    }

    func notifyProfileChanged() {
        profileRevision += 1
        ensurePatientId()
        refreshDeviceLabel()
        refreshLocalStore()
    }

    /// Local alias plus Veepoo `veepooSDKSettingDeviceNameWithString:resultBlock:` (state 0 ok).
    func renameWatch(_ proposed: String) {
        let trimmed = proposed.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            renameStatus = "Digite um nome para o relógio."
            return
        }
        lastName = trimmed
        if var watch = connected {
            watch.name = trimmed
            connected = watch
        }
        guard hardwareReady else {
            renameStatus = "Nome atualizado neste iPhone. Conecte o relógio para gravar no aparelho."
            return
        }
        manager.peripheralManage.veepooSDKSettingDeviceName(with: trimmed) { [weak self] state in
            Task { @MainActor in
                switch state {
                case 0:
                    self?.renameStatus = "Nome do relógio atualizado."
                    self?.note("Nome do relógio: \(trimmed)")
                case 2:
                    self?.renameStatus = "O nome do relógio é longo demais."
                case 3:
                    self?.renameStatus = "O nome do relógio é curto demais."
                default:
                    self?.renameStatus = "Não foi possível gravar o nome no relógio. O apelido ficou neste iPhone."
                }
            }
        }
    }

    func setAutoReconnect(_ enabled: Bool) {
        manager.automaticConnection = false
        note("Reconectar automático: \(enabled ? "ligado" : "desligado")")
        if enabled { reconnectLastKnown(reason: "ajuste") }
    }

    func disconnect() {
        userRequestedDisconnect = true
        if backgroundWakeScan {
            backgroundWakeScan = false
            manager.centralManager.stopScan()
        }
        stopSensors()
        manager.automaticConnection = false
        manager.veepooSDKDisconnectDevice()
        hardwareReady = false
        offWrist = false
        connected = nil
        bleConnectionLabel = "Desligado pelo usuário"
        sessionMessage = "Desconexão solicitada."
        note("Desconexão pedida pelo usuário. Sem ligação pendente.")
    }

    func reconnectLastIfPossible() {
        reconnectLastKnown(reason: "pedido")
    }

    /// `DeviceConnectState` in VPPublicDefine.h (BlePoweredOff = 0 … BleConfirmTimeout = 7).
    private func handleConnect(_ state: DeviceConnectState, watch: ScannedWatch) {
        switch state.rawValue {
        case 0:
            bleConnectionLabel = "Bluetooth desligado"
            sessionMessage = "Ligue o Bluetooth do iPhone."
            note("Bluetooth desligado.")
        case 1:
            bleConnectionLabel = "Ligando…"
            sessionMessage = "Conectando…"
            note("Ligando ao relógio.")
        case 2:
            bleConnectionLabel = "Ligado, senha"
            sessionMessage = "Ligação feita. Confirmando a senha 0000…"
            note("GATT ligado. Senha 0000.")
            // Vários callbacks de "GATT ligado" chegam juntos; uma senha por vez basta.
            if let at = passwordSentAt, Date().timeIntervalSince(at) < 5 { return }
            passwordSentAt = Date()
            verifyPassword(watch)
        case 3, 6, 7:
            hardwareReady = false
            bleConnectionLabel = "Falha ou tempo esgotado"
            sessionMessage = "Falha ou tempo esgotado na ligação. Mantendo ligação pendente."
            note("Falha/timeout Veepoo (\(state.rawValue)). Pending connect iOS.")
            sessionAttemptAt = nil
            keepPendingConnect(watch.model.peripheral)
            reconnectLastKnown(reason: "falha \(state.rawValue)")
        case 4:
            note("Senha ok (callback de ligação).")
            onHandshake(watch)
        case 5:
            hardwareReady = false
            bleConnectionLabel = "Senha recusada"
            sessionMessage = "A senha padrão 0000 foi recusada. Confira o relógio."
            note("Senha 0000 recusada.")
        default:
            sessionMessage = "Estado de ligação desconhecido (\(state.rawValue))."
            note("Estado de ligação \(state.rawValue).")
        }
    }

    private func verifyPassword(_ watch: ScannedWatch) {
        manager.veepooSDKSynchronousPassword(
            with: SynchronousPasswordType(rawValue: 0)!,
            password: Self.defaultPassword,
            synchronizationResult: { [weak self] result in
                BleMain.run {
                    guard let self else { return }
                    switch result.rawValue {
                    case 1, 5, 6:
                        self.note("Senha confirmada (\(result.rawValue)).")
                        self.onHandshake(watch)
                    case 0, 4:
                        self.sessionMessage = "A senha padrão 0000 foi recusada."
                        self.hardwareReady = false
                        self.note("Senha recusada (\(result.rawValue)).")
                    default:
                        self.sessionMessage = "Confirmação de senha: código \(result.rawValue)."
                        self.note("Senha código \(result.rawValue).")
                    }
                }
            }
        )
    }

    private func onHandshake(_ watch: ScannedWatch) {
        adoptSdkMac(from: watch)
        if hardwareReady {
            advanceMeasurementCycle()
            return
        }
        hardwareReady = true
        sessionAttemptAt = nil
        handshakeRetries = 0
        if let since = gattUpSince {
            NSLog("[Next2U] Relógio pronto %.1f s após o GATT.", Date().timeIntervalSince(since))
        }
        gattUpSince = nil
        lastSampleAt = Date()
        bleConnectionLabel = "Relógio pronto"
        sessionMessage = "Relógio pronto. Lendo os dados gravados no relógio."
        note("Handshake. Para sensores ao vivo, ajusta a medição automática e lê o histórico.")
        refreshWearDetection()
        refreshBloodPressureMode()
        // Link (re)established, e.g. after state restoration: push what queued meanwhile.
        flushQueueOnly()
        IngestBackground.schedule()
        // Um teste que o SDK ou um app antigo deixou aberto não depende das flags locais.
        stopSensors(force: true)
        readBattery()
        // A política tem de ser escrita mesmo se a leitura do histórico não terminar.
        // No primeiro plano o histórico espera o fim de `writeLegacySwitches`, com
        // fallback de 25 s. Em fundo esses 25 s são a janela inteira do iOS: se a
        // política já foi gravada neste relógio, o histórico começa agora.
        abandonPolicyWrites = false
        pendingHistoryReadAfterPolicy = true
        let inBackground = Self.isInBackground
        let applied = BackgroundSyncPolicy.batteryPolicyCovers(
            storedUuid: UserDefaults.standard.string(forKey: Self.batteryPolicyUUIDKey),
            currentUuid: watch.uuid
        )
        if BackgroundSyncPolicy.shouldSkipBatteryRewrite(inBackground: inBackground, policyCoversThisWatch: applied) {
            note("Segundo plano: política de bateria já está neste relógio. Lendo o histórico agora.")
            startHistoryReadAfterPolicy()
        } else {
            applyBatterySafeAutoMonitor()
            let delay = BackgroundSyncPolicy.historyFallbackDelay(inBackground: inBackground)
            DispatchQueue.main.asyncAfter(deadline: .now() + delay) { [weak self] in
                self?.startHistoryReadAfterPolicy()
            }
        }
    }

    /// Liga a leitura completa do relógio só depois de a política de bateria ter
    /// sido enviada (ou de ela falhar), para o firmware não descartar os ajustes.
    private var pendingHistoryReadAfterPolicy = false

    private func startHistoryReadAfterPolicy() {
        guard pendingHistoryReadAfterPolicy else { return }
        pendingHistoryReadAfterPolicy = false
        guard hardwareReady else { return }
        if Self.isInBackground { abandonPolicyWrites = true }
        BleWakeLock.shared.ping()
        manager.peripheralManage.veepooSdkStartReadDeviceAllData { [weak self] state, _, _, _ in
            BleMain.run {
                guard let self else { return }
                if state.rawValue == 2 {
                    self.sessionMessage = "Histórico do relógio lido."
                    self.note("Histórico do band lido.")
                    // Acerta a hora depois do histórico (como no Android): no handshake o VE30 ignora o comando.
                    self.syncWatchTime(manual: false)
                    // Em fundo a janela já foi gasta na leitura. Regravar a política aqui
                    // empurrava o envio para depois da suspensão.
                    if !Self.isInBackground {
                        self.applyBatterySafeAutoMonitor()
                    }
                    if let current = self.connected {
                        self.adoptSdkMac(from: current)
                    }
                    self.lastHistoryPullAt = Date()
                    Task { @MainActor in
                        await self.enqueueWatchHistoryThenFlush()
                        self.advanceMeasurementCycle()
                    }
                }
            }
        }
        if Self.isInBackground { backgroundStreaming = true }
        // Build 19: sem ciclo forçado a cada (re)conexão — era um dos gatilhos do consumo.
    }

    /// After password verification the SDK fills `deviceAddress` with the radio MAC
    /// (`VPPeripheralModel.h`: "password verification may change after successful verification").
    private func adoptSdkMac(from watch: ScannedWatch) {
        let uuid = watch.model.peripheral?.identifier.uuidString ?? watch.uuid
        let sources: [(String, String?)] = [
            ("peripheralManage.peripheralModel.deviceAddress", manager.peripheralManage?.peripheralModel?.deviceAddress),
            ("peripheralModel.deviceAddress", manager.peripheralModel?.deviceAddress),
            ("connected VPPeripheralModel.deviceAddress", watch.model.deviceAddress),
        ]
        var mac: String?
        var source = ""
        for (name, raw) in sources {
            if let normalized = DeviceIdentity.shared.normalizeMac(raw: raw) {
                mac = normalized
                source = name
                break
            }
        }
        let deviceId = DeviceIdentity.shared.ingestDeviceId(sdkAddress: mac, coreBluetoothUuid: uuid)
        guard !deviceId.isEmpty else { return }
        applyIngestDeviceId(deviceId, watch: watch)
        if mac != nil {
            NSLog("[Next2U] device_id MAC via %@ = %@", source, deviceId)
            note("device_id: MAC do SDK (\(source)).")
        } else {
            NSLog("[Next2U] device_id fallback UUID CoreBluetooth (SDK sem MAC)")
            note("device_id: UUID (SDK não informou MAC).")
        }
    }

    /// Keep a stored MAC; do not replace it with a CoreBluetooth UUID before handshake.
    private func rememberLastAddress(_ candidate: String) {
        if DeviceIdentity.shared.normalizeMac(raw: candidate) != nil {
            lastAddress = candidate
            return
        }
        if DeviceIdentity.shared.normalizeMac(raw: lastAddress) != nil { return }
        lastAddress = candidate
    }

    private func applyIngestDeviceId(_ deviceId: String, watch: ScannedWatch) {
        lastAddress = deviceId
        var updated = watch
        updated.address = deviceId
        connected = updated
        if let index = devices.firstIndex(where: { $0.uuid == watch.uuid && !watch.uuid.isEmpty }) {
            devices[index].address = deviceId
        }
    }

    /// MAC after handshake; CoreBluetooth UUID only if the SDK still has no address.
    private func ingestDeviceId() -> String {
        DeviceIdentity.shared.ingestDeviceId(
            sdkAddress: manager.peripheralManage?.peripheralModel?.deviceAddress
                ?? manager.peripheralModel?.deviceAddress
                ?? connected?.model.deviceAddress
                ?? lastAddress,
            coreBluetoothUuid: lastPeripheralUUID ?? connected?.uuid
        )
    }

    /// Envia a hora do iPhone ao relógio (automático a cada handshake e pelo botão em Ajustes).
    /// O SDK enfileira a escrita com os demais comandos BLE; não interrompe a medição em curso.
    func syncWatchTime(manual: Bool = true) {
        guard hardwareReady else {
            watchTimeStatus = "Conecte o relógio para sincronizar a hora."
            return
        }
        guard !watchTimeSyncing else { return }
        watchTimeSyncing = true
        note("Hora: enviando hora do iPhone ao relógio (manual=\(manual)).")
        let attempt = UUID()
        watchTimeAttempt = attempt
        // Alguns firmwares não respondem: libera o botão e registra falha após 10 s.
        Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 10_000_000_000)
            guard let self, self.watchTimeAttempt == attempt, self.watchTimeSyncing else { return }
            self.watchTimeSyncing = false
            self.watchTimeAttempt = nil
            self.watchTimeStatus = "O relógio não confirmou o acerto da hora."
            NSLog("[Next2U] Hora: sem resposta do relógio em 10 s (manual=%@)", manual ? "sim" : "não")
        }
        let c = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute, .second], from: Date())
        manager.peripheralManage.veepooSDKSettingTime(
            withYear: Int32(c.year ?? 2026), month: Int32(c.month ?? 1), day: Int32(c.day ?? 1),
            hour: Int32(c.hour ?? 0), minute: Int32(c.minute ?? 0), second: Int32(c.second ?? 0),
            timeSystem: Self.is24HourClock ? 2 : 1
        ) { [weak self] success in
            Task { @MainActor in
                guard let self, self.watchTimeAttempt == attempt else { return }
                self.watchTimeAttempt = nil
                self.watchTimeSyncing = false
                if success {
                    let now = Date()
                    self.watchTimeLastSync = now
                    UserDefaults.standard.set(now, forKey: "watch_time_sync_at")
                    self.watchTimeStatus = WatchClockText.success(now)
                    self.note("Hora do relógio sincronizada.")
                    NSLog("[Next2U] Hora do relógio sincronizada (manual=%@)", manual ? "sim" : "não")
                } else {
                    self.watchTimeStatus = "Não foi possível acertar a hora do relógio."
                    self.note("Hora: falha ao sincronizar.")
                    NSLog("[Next2U] Hora: falha ao sincronizar (manual=%@)", manual ? "sim" : "não")
                }
            }
        }
    }

    /// Lê se o relógio está medindo os batimentos sozinho (veepooSDKReadAutoMonitSwitchInfo).
    func readWatchAutoMeasure() {
        guard hardwareReady, let pm = manager.peripheralManage else { return }
        pm.veepooSDKReadAutoMonitSwitchInfo { [weak self] models in
            Task { @MainActor in
                guard let self else { return }
                let heart = models?.first { $0.type == .heartRate }
                self.watchAutoHeartOn = heart?.on
                NSLog("[Next2U] Medição automática FC: %@ (intervalo %d min)",
                      heart.map { $0.on ? "ligada" : "desligada" } ?? "n/d", Int(heart?.timeInterval ?? 0))
            }
        }
    }

    private func readBattery() {
        lastBatteryReadAt = Date()
        manager.peripheralManage.veepooSDKReadDeviceBatteryInfo { [weak self] isPercent, _, battery in
            Task { @MainActor in
                // Relógios que informam grades (0…4) em vez de % também mostram a carga.
                guard let self,
                      let pct = WatchBatteryDisplay.percent(isPercent: isPercent, battery: Int(battery)) else { return }
                let now = Date()
                self.batteryPercent = pct
                self.rememberedBatteryPercent = pct
                self.rememberedBatteryAt = now
                UserDefaults.standard.set(pct, forKey: Self.batteryPctKey)
                UserDefaults.standard.set(now, forKey: Self.batteryAtKey)
            }
        }
    }

    /// Rotate FC / SpO₂ / PA from BLE callbacks only — `asyncAfter` is frozen in background.
    private func startHeart() {
        guard hardwareReady, !heartRunning else { return }
        stopOxygen()
        abortBlood(reason: "início da FC")
        heartRunning = true
        heartSamplesThisBurst = 0
        measureStartedAt = Date()
        // Prazo do watchdog conta a partir deste início. Sem isso, depois do primeiro
        // "sem amostras" o lastSampleAt antigo fazia o watchdog parar/reiniciar a FC a cada
        // 3 s, e o relógio nunca completava uma medição (syslog 30/10 01:45–01:50).
        lastSampleAt = Date()
        manager.peripheralManage.veepooSDKTestHeartStart(true) { [weak self] state, value in
            BleMain.run {
                guard let self else { return }
                switch WatchReadingFilter.heart(rawState: Int(state.rawValue), bpm: Int(value)) {
                case .accept:
                    self.markWorn()
                    self.heartRate = Int(value)
                    self.lastSampleAt = Date()
                    self.noteMeasurement()
                    self.sessionMessage = "Batimentos: \(value) bpm (leitura do relógio)."
                    HeartAlertDelivery.evaluate(heartRate: Int(value))
                    guard self.heartRunning else { return }
                    self.heartSamplesThisBurst += 1
                    self.note("FC: amostra \(self.heartSamplesThisBurst) recebida.")
                    self.cycleGotReading = true
                    self.recordAndFlush()
                    self.scheduleBackgroundUpload()
                    if self.heartSamplesThisBurst >= Self.heartSamplesPerCycle {
                        self.stopHeart()
                        self.startOxygen()
                    }
                    return
                case .wearOff:
                    self.markOffWrist()
                case .busy, .notFinal, .outOfRange:
                    break
                }
                // 2 = não está no pulso, 3 = relógio ocupado, 4 = encerrado: o teste já acabou.
                if state.rawValue >= 2, self.heartRunning {
                    // stopHeart envia o comando enquanto a flag ainda é true.
                    self.stopHeart()
                    let reason = state.rawValue == 2 ? "fora do pulso" : state.rawValue == 3 ? "relógio ocupado" : "FC encerrada pelo relógio"
                    if state.rawValue == 2 || state.rawValue == 3 {
                        self.finishCycle(reason: reason, failed: true)
                        return
                    }
                    if self.cycleGotReading { self.startOxygen() } else { self.finishCycle(reason: reason) }
                }
            }
        }
    }

    private func startOxygen() {
        guard hardwareReady else { return }
        stopHeart()
        abortBlood(reason: "início do SpO₂")
        spo2Running = true
        measureStartedAt = Date()
        manager.peripheralManage.veepooSDKTestOxygenStart(true) { [weak self] state, value in
            BleMain.run {
                guard let self else { return }
                guard self.spo2Running else { return }
                switch WatchReadingFilter.spo2(rawState: Int(state.rawValue), value: Int(value)) {
                case .accept:
                    self.markWorn()
                    self.spo2 = Int(value)
                    self.lastSampleAt = Date()
                    self.noteMeasurement()
                    self.cycleGotReading = true
                    self.recordAndFlush()
                    self.continueAfterOxygen(reason: "SpO₂ lido")
                case .wearOff:
                    self.markOffWrist()
                    self.continueAfterOxygen(reason: "SpO₂ fora do pulso")
                case .busy:
                    self.continueAfterOxygen(reason: "SpO₂ relógio ocupado")
                case .notFinal, .outOfRange:
                    // 4 encerrado, 5 sem SpO₂, 6 calibrando: sem valor novo.
                    if state.rawValue >= 2 {
                        self.continueAfterOxygen(reason: "SpO₂ encerrado pelo relógio (\(state.rawValue))")
                    }
                }
            }
        }
    }

    private func continueAfterOxygen(reason: String, failed: Bool = false) {
        stopOxygen()
        if failed, !cycleGotReading {
            finishCycle(reason: reason, failed: true)
            return
        }
        if bloodIsDue {
            startBlood()
            return
        }
        finishCycle(reason: reason, failed: failed)
    }

    /// Pressão ao vivo: um teste de ~50–55 s, nunca em paralelo com FC/SpO₂.
    /// Só entra pelo ciclo manual (`measureNow`). `measureBloodOnce` não tem chamador.
    private func startBlood() {
        guard hardwareReady, !bloodUnsupported else {
            resumeBloodWaiter()
            if !backgroundStreaming, !Self.isInBackground { finishCycle(reason: "pressão indisponível") }
            return
        }
        guard !bloodRunning else { return }
        stopHeart()
        stopOxygen()
        bloodRunning = true
        measureStartedAt = Date()
        lastSampleAt = Date()
        sessionMessage = "Medindo a pressão…"
        note("Ciclo: medição de pressão.")
        // 0 = modelo geral, 1 = modo privado (só depois da confirmação do relógio).
        bloodTestModeInFlight = bpCalibrated ? 1 : 0
        manager.peripheralManage.veepooSDKTestBloodStart(true, testMode: bloodTestModeInFlight) { [weak self] state, progress, high, low in
            BleMain.run {
                guard let self else { return }
                guard self.bloodRunning else { return }
                let verdict = WatchReadingFilter.bloodPressure(
                    rawState: Int(state.rawValue),
                    progress: Int(progress),
                    systolic: Int(high),
                    diastolic: Int(low)
                )
                switch verdict {
                case .notFinal:
                    self.lastSampleAt = Date()
                    return
                case .accept:
                    let sys = Int(high)
                    let dia = Int(low)
                    let now = Date()
                    self.markWorn()
                    self.systolic = sys
                    self.diastolic = dia
                    self.bloodUpdatedAt = now
                    self.bpObservedAtMs = self.epochMs(now)
                    self.noteMeasurement(at: now)
                    self.lastSampleAt = now
                    self.cycleGotReading = true
                    self.sessionMessage = "Pressão: \(sys)/\(dia) mmHg (leitura do relógio)."
                    self.note("Pressão: \(sys)/\(dia) mmHg.")
                    self.recordAndFlush()
                    self.endBlood(reason: "pressão encerrada (\(state.rawValue))", failed: false)
                case .busy:
                    self.note("Pressão: relógio ocupado.")
                    self.endBlood(reason: "pressão ocupada", failed: true)
                case .wearOff, .outOfRange:
                    if state.rawValue == 5 {
                        self.bloodUnsupported = true
                        self.note("Pressão: o relógio não tem esta medição.")
                        self.endBlood(reason: "pressão encerrada (\(state.rawValue))", failed: false)
                    } else {
                        self.note("Pressão: teste encerrado sem resultado (\(state.rawValue), \(high)/\(low)).")
                        self.endBlood(reason: "pressão encerrada (\(state.rawValue))", failed: true)
                    }
                }
            }
        }
    }

    private func measureBloodOnce() async {
        guard hardwareReady, bloodIsDue, !bloodUnsupported, !bloodRunning else { return }
        await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
            bloodWaiter = cont
            startBlood()
            if !bloodRunning {
                resumeBloodWaiter()
                return
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + Self.bloodStageTimeout) { [weak self] in
                guard let self, self.bloodRunning else { return }
                self.note("Pressão: tempo esgotado na oportunidade em segundo plano.")
                self.endBlood(reason: "pressão tempo esgotado", failed: true)
            }
        }
    }

    private func endBlood(reason: String, failed: Bool = false) {
        stopBlood()
        let waiter = bloodWaiter
        bloodWaiter = nil
        finishCycle(reason: reason, failed: failed)
        waiter?.resume()
    }

    private func resumeBloodWaiter() {
        let waiter = bloodWaiter
        bloodWaiter = nil
        waiter?.resume()
    }

    private func stopHeart(force: Bool = false) {
        if WatchBatteryPolicy.shouldSendStop(force: force, locallyRunning: heartRunning) {
            manager.peripheralManage.veepooSDKTestHeartStart(false, testResult: nil)
        }
        heartRunning = false
    }

    private func stopOxygen(force: Bool = false) {
        if WatchBatteryPolicy.shouldSendStop(force: force, locallyRunning: spo2Running) {
            manager.peripheralManage.veepooSDKTestOxygenStart(false, testResult: nil)
        }
        spo2Running = false
    }

    private func stopBlood(force: Bool = false) {
        if WatchBatteryPolicy.shouldSendStop(force: force, locallyRunning: bloodRunning) {
            manager.peripheralManage.veepooSDKTestBloodStart(false, testMode: bloodTestModeInFlight, testResult: nil)
        }
        bloodRunning = false
    }

    private func stopTemperature(force: Bool = false) {
        if !force { return }
        manager.peripheralManage.veepooSDK_temperatureTestStart(false, result: nil)
    }

    /// Interrompe a PA em curso e libera quem estava à espera, sem fechar o ciclo.
    private func abortBlood(reason: String) {
        guard bloodRunning || bloodWaiter != nil else { return }
        stopBlood()
        resumeBloodWaiter()
        note("Pressão interrompida (\(reason)).")
    }

    private func stopSensors(force: Bool = false) {
        stopHeart(force: force)
        stopOxygen(force: force)
        if force {
            stopBlood(force: true)
        } else {
            abortBlood(reason: "sensores parados")
        }
        stopTemperature(force: force)
    }

    private func pullTodayStepsIfDue(now: Date = Date(), force: Bool = false) {
        guard hardwareReady else { return }
        guard !sensorBusy else { return }
        if !force, now.timeIntervalSince(lastStepPullAt) < Self.stepPullInterval { return }
        lastStepPullAt = now
        manager.peripheralManage.veepooSDK_readStepData(withDayNumber: 0) { [weak self] dict in
            BleMain.run {
                self?.applyStepDict(dict)
            }
        }
    }

    private func refreshDailyStepsFromDatabase() {
        let tableId = ingestDeviceId().trimmingCharacters(in: .whitespacesAndNewlines)
        guard !tableId.isEmpty else { return }
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.calendar = Calendar.current
        formatter.timeZone = Calendar.current.timeZone
        formatter.dateFormat = "yyyy-MM-dd"
        let day = formatter.string(from: Date())
        let height = Int(PatientStore.shared.profile().heightCm)
        let stature = (100...230).contains(height) ? height : 175
        VPDataBaseOperation.veepooSDKGetStepData(
            withDate: day,
            andTableID: tableId,
            changeUserStature: UInt(stature)
        ) { [weak self] dict in
            BleMain.run {
                self?.applyStepDict(dict)
            }
        }
    }

    private func applyStepDict(_ raw: Any?) {
        guard let dict = Self.stringKeyed(raw) else { return }
        guard let value = Self.dictInt(dict, keys: ["Step", "step", "stepValue", "StepValue", "steps"]) else { return }
        guard (0...200_000).contains(value) else { return }
        steps = value
        stepsUpdatedAt = Date()
        if let calories = Self.dictFloat(dict, keys: ["Cal", "cal", "calValue"]), calories >= 0, calories.isFinite {
            lastStepsCalories = calories
        }
        if let km = Self.dictFloat(dict, keys: ["Dis", "dis", "disValue"]), km >= 0, km.isFinite {
            lastStepsDistanceMeters = km * 1000
        }
        note("Passos do dia: \(value).")
    }

    private func adoptLatestBlood(from samples: [VeepooHistoryIngest.Sample]) {
        guard let latest = samples
            .filter({ (60...240).contains($0.systolic) && (30...160).contains($0.diastolic) })
            .max(by: { $0.timestamp < $1.timestamp }) else { return }
        if let at = bloodUpdatedAt, at >= latest.timestamp { return }
        systolic = latest.systolic
        diastolic = latest.diastolic
        bloodUpdatedAt = latest.timestamp
    }

    private static func stringKeyed(_ raw: Any?) -> [String: Any]? {
        if let dict = raw as? [String: Any] { return dict }
        if let dict = raw as? NSDictionary {
            var out: [String: Any] = [:]
            for (key, value) in dict {
                if let name = key as? String { out[name] = value }
            }
            return out.isEmpty ? nil : out
        }
        return nil
    }

    private static func dictInt(_ dict: [String: Any], keys: [String]) -> Int? {
        for key in keys {
            if let number = dict[key] as? NSNumber { return number.intValue }
            if let text = dict[key] as? String {
                let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
                if let value = Int(trimmed) { return value }
            }
        }
        return nil
    }

    private static func dictFloat(_ dict: [String: Any], keys: [String]) -> Float? {
        for key in keys {
            if let number = dict[key] as? NSNumber { return number.floatValue }
            if let text = dict[key] as? String {
                let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
                if let value = Float(trimmed) { return value }
            }
        }
        return nil
    }

    private func epochMs(_ date: Date) -> Int64 {
        Int64((date.timeIntervalSince1970 * 1000).rounded())
    }

    private func noteMeasurement(at date: Date = Date()) {
        lastMeasurementAtMs = epochMs(date)
    }

    private func markWorn() {
        liveWearKnown = true
        liveWearOn = true
        offWrist = false
    }

    private func markOffWrist() {
        liveWearKnown = true
        liveWearOn = false
        offWrist = true
        sessionMessage = "O relógio não está no pulso."
        note("Relógio fora do pulso.")
    }

    private func currentWearDetectActive() -> Bool {
        let model = Int(manager.peripheralModel?.wearMonitoringState ?? 0)
        return WatchReadingFilter.wearDetectActive(modelState: model, readState: wearDetectRead)
    }

    /// `VPSettingWearDetection` (raw 2). 1 = ligada, 2 = desligada.
    private func refreshWearDetection() {
        guard hardwareReady, let pm = manager.peripheralManage else { return }
        guard let kind = VPSettingBaseFunctionSwitchType(rawValue: 2),
              let read = VPSettingFunctionState(rawValue: 0) else { return }
        pm.veepooSDKSettingBaseFunctionType(kind, settingState: read) { [weak self] state in
            BleMain.run {
                let raw = Int(state.rawValue)
                if raw == 1 || raw == 2 { self?.wearDetectRead = raw }
            }
        }
    }

    /// Lê o modo privado já gravado no relógio. Uma falha não apaga a calibração local.
    private func refreshBloodPressureMode() {
        guard hardwareReady, let pm = manager.peripheralManage, !bpCalibrationPending else { return }
        let model = VPDevicePrivateBloodModel()
        model.systolicPressure = 0
        model.diastolicPressure = 0
        guard let read = VPSettingFunctionState(rawValue: 0) else { return }
        pm.veepooSDKSettingPersonalBlood(with: model, settingMode: read, successResult: { [weak self] result in
            BleMain.run {
                // O header Obj-C não marca o bloco como nonnull: result é opcional.
                // Uma leitura vazia não apaga a calibração já gravada neste aparelho.
                guard let self, let result, !self.bpCalibrationPending else { return }
                self.applyBloodPressureResult(result, requestedOpen: false, systolic: 0, diastolic: 0, isRead: true, attempt: nil)
            }
        }, failureResult: { })
    }

    /// Calibra a PA com uma medição de aparelho de braço. `nil` não é usado aqui.
    func calibrateBloodPressure(systolic: Int, diastolic: Int) {
        guard !bpCalibrationPending else { return }
        guard WatchReadingFilter.isValidBpReference(systolic: systolic, diastolic: diastolic) else {
            bpCalibrationMessage = "Valores de referência fora da faixa (sistólica 80–200, diastólica 50–120, sistólica maior)."
            return
        }
        guard hardwareReady, let pm = manager.peripheralManage else {
            bpCalibrationMessage = "Conecte o relógio para calibrar a pressão."
            return
        }
        sendBloodPressureMode(open: true, systolic: systolic, diastolic: diastolic, manage: pm)
    }

    func clearBloodPressureCalibration() {
        guard !bpCalibrationPending else { return }
        guard hardwareReady, let pm = manager.peripheralManage else {
            bpCalibrationMessage = "Conecte o relógio para calibrar a pressão."
            return
        }
        sendBloodPressureMode(
            open: false,
            systolic: max(bpReferenceSystolic, 1),
            diastolic: max(bpReferenceDiastolic, 1),
            manage: pm
        )
    }

    private func sendBloodPressureMode(open: Bool, systolic: Int, diastolic: Int, manage: VPPeripheralBaseManage) {
        let attempt = UUID()
        bpCalibrationAttempt = attempt
        bpCalibrationPending = true
        bpCalibrationMessage = ""
        let model = VPDevicePrivateBloodModel()
        model.systolicPressure = UInt(max(systolic, 0))
        model.diastolicPressure = UInt(max(diastolic, 0))
        model.privateMode = open ? 1 : 0
        let rawMode: Int = open ? 1 : 2
        guard let mode = VPSettingFunctionState(rawValue: rawMode) else {
            failBloodPressureCalibration(attempt: attempt)
            return
        }
        manage.veepooSDKSettingPersonalBlood(with: model, settingMode: mode, successResult: { [weak self] result in
            BleMain.run {
                guard let self, self.bpCalibrationAttempt == attempt else { return }
                guard let result else {
                    self.failBloodPressureCalibration(attempt: attempt)
                    return
                }
                self.applyBloodPressureResult(
                    result, requestedOpen: open, systolic: systolic, diastolic: diastolic, isRead: false, attempt: attempt
                )
            }
        }, failureResult: { [weak self] in
            BleMain.run {
                guard let self, self.bpCalibrationAttempt == attempt else { return }
                self.failBloodPressureCalibration(attempt: attempt)
            }
        })
        Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 15_000_000_000)
            guard let self, self.bpCalibrationAttempt == attempt, self.bpCalibrationPending else { return }
            self.failBloodPressureCalibration(attempt: attempt)
        }
    }

    private func applyBloodPressureResult(
        _ model: VPDevicePrivateBloodModel,
        requestedOpen: Bool,
        systolic: Int,
        diastolic: Int,
        isRead: Bool,
        attempt: UUID?
    ) {
        if isRead && bpCalibrationPending { return }
        if let attempt, bpCalibrationAttempt != attempt { return }
        let decision = WatchReadingFilter.bpPrivateConfirmation(
            settingState: Int(model.settingState),
            privateMode: Int(model.privateMode)
        )
        switch decision {
        case .pending:
            return
        case .privateOn:
            let reportedSys = Int(model.systolicPressure)
            let reportedDia = Int(model.diastolicPressure)
            let sys = WatchReadingFilter.isValidBpReference(systolic: reportedSys, diastolic: reportedDia) ? reportedSys : systolic
            let dia = WatchReadingFilter.isValidBpReference(systolic: reportedSys, diastolic: reportedDia) ? reportedDia : diastolic
            if WatchReadingFilter.isValidBpReference(systolic: sys, diastolic: dia) {
                storeBloodPressureCalibration(calibrated: true, systolic: sys, diastolic: dia)
            } else if bpCalibrated || !isRead {
                bpCalibrated = true
                UserDefaults.standard.set(true, forKey: Self.bpPrivateKey)
            }
            bpCalibrationPending = false
            bpCalibrationAttempt = nil
            if !isRead {
                bpCalibrationMessage = "Pressão calibrada no relógio com \(bpReferenceSystolic)/\(bpReferenceDiastolic) mmHg."
            }
        case .publicMode:
            if isRead || !requestedOpen {
                storeBloodPressureCalibration(calibrated: false, systolic: 0, diastolic: 0)
                bpCalibrationPending = false
                bpCalibrationAttempt = nil
                if !isRead {
                    bpCalibrationMessage = "Calibração removida. O relógio voltou ao modelo geral."
                }
            } else {
                failBloodPressureCalibration(attempt: attempt)
            }
        case .failed:
            if isRead { return }
            failBloodPressureCalibration(attempt: attempt)
        }
    }

    private func storeBloodPressureCalibration(calibrated: Bool, systolic: Int, diastolic: Int) {
        bpCalibrated = calibrated
        bpReferenceSystolic = calibrated ? systolic : 0
        bpReferenceDiastolic = calibrated ? diastolic : 0
        let defaults = UserDefaults.standard
        defaults.set(calibrated, forKey: Self.bpPrivateKey)
        defaults.set(bpReferenceSystolic, forKey: Self.bpRefSysKey)
        defaults.set(bpReferenceDiastolic, forKey: Self.bpRefDiaKey)
    }

    private func failBloodPressureCalibration(attempt: UUID?) {
        if let attempt, bpCalibrationAttempt != attempt { return }
        bpCalibrationPending = false
        bpCalibrationAttempt = nil
        bpCalibrationMessage = "O relógio não confirmou a calibração. Tente de novo com ele perto do celular."
    }

    func flushNow() {
        // Fora do pulso a FC/SpO2 da tela é a última leitura válida: não vira amostra nova.
        let offWristNow = liveWearKnown && !liveWearOn
        if (heartRate > 0 || spo2 > 0) && !offWristNow {
            recordAndFlush()
            return
        }
        configureIngest()
        isFlushing = true
        let task = beginIngestTask()
        Task {
            defer {
                self.isFlushing = false
                self.endIngestTask(task)
            }
            self.publishUploadContext()
            guard let flush = try? await IngestRuntime.shared.flush() else { return }
            applyFlush(flush)
        }
    }

    /// Flush the durable queue without recording a new reading.
    func flushQueueOnly() {
        Task { await self.performFlush() }
    }

    /// Used by BGTask after `configureIngest()` / store open.
    func noteBackgroundFlush(_ flush: FlushOutcome) {
        applyFlush(flush)
    }

    /// History from the Veepoo SDK database, then one flush. Same IDs on reconnect.
    private func enqueueWatchHistoryThenFlush() async {
        guard PatientStore.shared.status == .ready else {
            note("Histórico lido; store ainda não abriu.")
            return
        }
        configureIngest()
        let watch = connected
        let deviceId = ingestDeviceId()
        let deviceModel = watch?.name ?? lastName ?? "VE30"
        let days = Int(manager.peripheralModel?.saveDays ?? 3)
        let wearActive = currentWearDetectActive()
        let method = WatchReadingFilter.bpMethod(calibrated: bpCalibrated)
        var samples = VeepooHistoryIngest.samples(
            deviceId: deviceId, days: days, wearDetectActive: wearActive, bpMethod: method
        )
        if samples.isEmpty, let uuid = lastPeripheralUUID, uuid != deviceId {
            samples = VeepooHistoryIngest.samples(
                deviceId: uuid, days: days, wearDetectActive: wearActive, bpMethod: method
            )
        }
        adoptLatestBlood(from: samples)
        refreshDailyStepsFromDatabase()
        let queued = await VeepooHistoryIngest.enqueue(
            samples: samples,
            deviceId: deviceId,
            deviceModel: deviceModel,
            patientId: PatientStore.shared.profile().patientId
        )
        NSLog("[Next2U] Histórico do relógio: amostras=%d novas na fila=%d", samples.count, queued)
        note("Histórico do relógio enfileirado.")
        await performFlush()
    }

    @discardableResult
    func performFlush() async -> Bool {
        guard PatientStore.shared.status == .ready else { return false }
        BleWakeLock.shared.ping()
        configureIngest()
        publishUploadContext()
        let task = beginIngestTask()
        defer { endIngestTask(task) }
        do {
            let flush = try await IngestRuntime.shared.flush()
            applyFlush(flush)
            return flush.failedCount == 0
        } catch {
            return false
        }
    }

    /// BGAppRefresh / BGProcessing: religa, lê o histórico do relógio, reabre a FC
    /// e envia. Um flush da fila vazia não tira o painel do Offline.
    @discardableResult
    func performBackgroundOpportunity(reason: String) async -> Bool {
        BleWakeLock.shared.ping()
        publishSyncWake("bgtask")
        _ = PatientStoreBootstrap.prepare()
        note("Oportunidade em segundo plano (\(reason)).")
        reconnectLastKnown(reason: reason)
        if !hardwareReady {
            await waitForHardwareReady()
        }
        if hardwareReady {
            backgroundStreaming = true
            await pullWatchHistoryAndWait(reason: reason)
            pullTodayStepsIfDue(now: Date(), force: true)
            // Build 19: nenhuma PA ao vivo em segundo plano; a PA vem da medição automática.
            advanceMeasurementCycle()
        } else {
            startBackgroundWakeScan(reason: reason)
        }
        let ok = await performFlush()
        scheduleBackgroundUpload()
        IngestBackground.schedule()
        return ok
    }

    /// BGAppRefresh is short. Wait out one slow password instead of flushing an
    /// empty queue and suspending before `didConnect` finishes the handshake.
    private func waitForHardwareReady() async {
        let deadline = Date().addingTimeInterval(BackgroundSyncPolicy.backgroundConnectWait)
        while !hardwareReady && Date() < deadline {
            if Task.isCancelled { return }
            try? await Task.sleep(nanoseconds: 300_000_000)
        }
    }

    private func pullWatchHistoryAndWait(reason: String) async {
        guard hardwareReady else { return }
        if Date().timeIntervalSince(lastHistoryPullAt) < Self.historyPullMinInterval,
           Date().timeIntervalSince(lastRecordAt) < Self.staleHistoryPull {
            return
        }
        await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
            var resumed = false
            let finish = {
                guard !resumed else { return }
                resumed = true
                cont.resume()
            }
            lastHistoryPullAt = Date()
            if heartRunning { stopHeart() }
            stopOxygen()
            abortBlood(reason: "histórico")
            note("Lendo histórico do relógio (\(reason)).")
            manager.peripheralManage.veepooSdkStartReadDeviceAllData { [weak self] state, _, _, _ in
                BleMain.run {
                    guard let self, state.rawValue == 2 else {
                        finish()
                        return
                    }
                    if let current = self.connected { self.adoptSdkMac(from: current) }
                    Task { @MainActor in
                        await self.enqueueWatchHistoryThenFlush()
                        finish()
                    }
                }
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + 20) { finish() }
        }
        advanceMeasurementCycle()
    }

    private func scheduleBackgroundUpload() {
        publishUploadContext()
        let override = ingestKey.trimmingCharacters(in: .whitespacesAndNewlines)
        let apiKey = override.isEmpty ? (Self.bundledString("Next2UIngestApiKey") ?? "") : override
        let patientId = PatientStore.shared.status == .ready
            ? PatientStore.shared.profile().patientId
            : ""
        IngestURLSession.shared.uploadPending(
            baseUrl: ingestUrl,
            apiKey: apiKey,
            appVersion: Self.appVersionString,
            patientId: patientId
        )
    }

    /// Honors the shared backoff (exponential + jitter, Retry-After floor).
    private func scheduleBackoffRetry(after ms: Int64) {
        scheduledRetry?.cancel()
        scheduledRetry = nil
        guard ms > 0 else { return }
        // If iOS suspends us first, the next BLE wake-up or BGTask flushes instead.
        scheduledRetry = Task { [weak self] in
            try? await Task.sleep(nanoseconds: UInt64(ms) * 1_000_000)
            guard !Task.isCancelled, let self else { return }
            self.scheduledRetry = nil
            self.flushQueueOnly()
        }
    }

    func retryFailed(_ clientReadingId: String) {
        IngestRuntime.shared.retryFailed(clientReadingId: clientReadingId)
        configureIngest()
        flushNow()
    }

    func retryAllFailed() {
        IngestRuntime.shared.retryAllFailed()
        configureIngest()
        flushNow()
    }

    func deleteQueueItem(_ clientReadingId: String) {
        IngestRuntime.shared.deleteItem(clientReadingId: clientReadingId)
        configureIngest()
    }

    func clearQueue() {
        IngestRuntime.shared.clearAll()
        configureIngest()
    }

    private func applyFlush(_ flush: FlushOutcome) {
        lastFlushMessage = flush.message
        lastHttpCode = Int(flush.lastHttpCode)
        pendingCount = Int(flush.pendingCount)
        failedCount = Int(IngestRuntime.shared.failedCount())
        lastFlushSyncedCount = Int(flush.syncedCount)
        lastUploadLabel = "HTTP \(flush.lastHttpCode) · \(flush.message)"
        refreshLocalStore()
        IngestBackground.schedule()
        scheduleBackoffRetry(after: flush.pendingCount > 0 ? flush.retryInMs : 0)
        bleLog.notice("upload http=\(flush.lastHttpCode, privacy: .public) pending=\(flush.pendingCount, privacy: .public)")
        NSLog("[Next2U] Envio ao Core: HTTP %d concluídos=%d fila=%d falhas=%d", Int(flush.lastHttpCode),
              Int(flush.syncedCount), pendingCount, failedCount)
    }

    private func recordAndFlush() {
        // No máximo uma leitura por minuto na fila quando o app está em segundo plano.
        if backgroundStreaming, Date().timeIntervalSince(lastRecordAt) < Self.minUploadInterval { return }
        lastRecordAt = Date()
        guard PatientStore.shared.status == .ready else {
            note("Leitura recebida; store ainda não abriu.")
            NSLog("[Next2U] Leitura NÃO gravada: store %@", "\(PatientStore.shared.status)")
            return
        }
        configureIngest()
        let watch = connected
        let task = beginIngestTask()
        let liveSys = systolic
        let liveDia = diastolic
        let hasBlood = liveSys >= 60 && liveSys <= 240 && liveDia >= 30 && liveDia <= 160 && liveSys > liveDia
        let hasSteps = stepsUpdatedAt != nil && steps > 0
        let measuredAt = lastMeasurementAtMs
        let bpAt = bpObservedAtMs
        let wearKnown = liveWearKnown
        let wearOn = liveWearOn
        let method = hasBlood ? WatchReadingFilter.bpMethod(calibrated: bpCalibrated) : nil
        let hr = heartRate
        let oxygen = spo2
        let stepCount = steps
        let calories = lastStepsCalories
        let distance = lastStepsDistanceMeters
        let deviceId = ingestDeviceId()
        let deviceModel = watch?.name ?? "VE30"
        let patientId = PatientStore.shared.profile().patientId
        Task {
            defer { self.endIngestTask(task) }
            guard let recorded = try? await IngestRuntime.shared.recordLive(
                deviceId: deviceId,
                deviceModel: deviceModel,
                heartRate: Int32(hr),
                spo2: Int32(oxygen),
                systolic: hasBlood ? Int32(liveSys) : 0,
                diastolic: hasBlood ? Int32(liveDia) : 0,
                temperatureCelsius: 0,
                steps: hasSteps ? Int32(stepCount) : 0,
                calories: hasSteps ? calories : 0,
                distanceMeters: hasSteps ? distance : 0,
                hrvScore: 0,
                patientId: patientId,
                wearKnown: wearKnown,
                wearOn: wearOn,
                measurementObservedAtMs: measuredAt,
                bpObservedAtMs: hasBlood ? bpAt : 0,
                bpMethod: method
            ) else {
                NSLog("[Next2U] Leitura: recordLive lançou erro")
                return
            }
            NSLog("[Next2U] Leitura gravada: fc=%d spo2=%d pa=%d/%d passos=%d enfileirada=%@ medições=%d fila=%d falhas=%d",
                  self.heartRate, self.spo2, hasBlood ? liveSys : 0, hasBlood ? liveDia : 0,
                  hasSteps ? self.steps : 0, recorded.queued ? "sim" : "não",
                  Int(PatientStore.shared.metricCount()), Int(IngestRuntime.shared.pendingCount()),
                  Int(IngestRuntime.shared.failedCount()))
            if !recorded.queued { note("Leitura não enfileirada: \(recorded.message)") }
            lastClientReadingId = recorded.clientReadingId
            pendingCount = Int(IngestRuntime.shared.pendingCount())
            failedCount = Int(IngestRuntime.shared.failedCount())
            refreshLocalStore()
            if recorded.queued { await self.throttledFlush() }
        }
    }

    /// Envia no máximo 1x/min; leituras intermediárias ficam na fila durável e saem no
    /// próximo envio (adiado ou acordado pela próxima notificação do relógio).
    /// Em segundo plano o `Task.sleep` morre com a suspensão: envia já, nesta janela.
    private func throttledFlush() async {
        if backgroundStreaming || Self.isInBackground {
            lastFlushAt = Date()
            deferredFlush?.cancel()
            deferredFlush = nil
            await performFlush()
            scheduleBackgroundUpload()
            return
        }
        let wait = Self.minUploadInterval - Date().timeIntervalSince(lastFlushAt)
        if wait <= 0 {
            lastFlushAt = Date()
            deferredFlush?.cancel()
            deferredFlush = nil
            await performFlush()
            return
        }
        guard deferredFlush == nil else { return }
        deferredFlush = Task { [weak self] in
            try? await Task.sleep(nanoseconds: UInt64(wait * 1_000_000_000))
            guard let self, !Task.isCancelled else { return }
            self.deferredFlush = nil
            self.lastFlushAt = Date()
            await self.performFlush()
        }
    }

    private func beginIngestTask() -> UIBackgroundTaskIdentifier {
        var id = UIBackgroundTaskIdentifier.invalid
        id = UIApplication.shared.beginBackgroundTask(withName: "next2u.ingest") { [weak self] in
            self?.endIngestTask(id)
        }
        return id
    }

    private func endIngestTask(_ id: UIBackgroundTaskIdentifier) {
        if id != .invalid {
            UIApplication.shared.endBackgroundTask(id)
        }
    }

    /// N2UBleRestore.m injeta o restore id no CBCentralManager criado pelo próprio SDK
    /// (evita o "API MISUSE: has no restore identifier" e um segundo gerenciador).
    private static func sdkCentralHasRestoreId() -> Bool {
        guard let cls = NSClassFromString("N2UBleRestore") as? NSObject.Type else { return false }
        let sel = NSSelectorFromString("injectedFlag")
        guard cls.responds(to: sel),
              let flag = cls.perform(sel)?.takeUnretainedValue() as? NSNumber else { return false }
        return flag.boolValue
    }

    private func attachRestorableCentral() {
        forwarder.sdk = manager
        forwarder.session = self
        if Self.sdkCentralHasRestoreId() {
            // Mesmo gerenciador, mesma fila principal: willRestoreState chega depois deste init.
            manager.centralManager.delegate = forwarder
            note("CBCentralManager do Veepoo já criado com restore id.")
            return
        }
        // Fallback: substitui o gerenciador do SDK e impede injeção posterior (restore id único).
        if let cls = NSClassFromString("N2UBleRestore") as? NSObject.Type,
           cls.responds(to: NSSelectorFromString("disableInjection")) {
            _ = cls.perform(NSSelectorFromString("disableInjection"))
        }
        manager.centralManager.delegate = nil
        let restored = CBCentralManager(
            delegate: forwarder,
            queue: .main,
            options: [
                CBCentralManagerOptionRestoreIdentifierKey: Self.restoreId,
                CBCentralManagerOptionShowPowerAlertKey: false,
            ]
        )
        manager.centralManager = restored
        note("CBCentralManager do Veepoo com restore id.")
    }

    func onCentralState(_ state: CBManagerState) {
        switch state {
        case .poweredOn:
            bleConnectionLabel = hardwareReady ? "Relógio pronto" : "Bluetooth ligado"
            note("Bluetooth ligado.")
            if isScanning {
                seedKnownAndConnectedWatches()
                manager.manufacturerIDFilter = false
                manager.rrisLimit = -127
                manager.centralManager.scanForPeripherals(
                    withServices: nil,
                    options: [CBCentralManagerScanOptionAllowDuplicatesKey: true]
                )
            }
            reconnectLastKnown(reason: "poweredOn")
        case .poweredOff:
            hardwareReady = false
            bleConnectionLabel = "Bluetooth desligado"
            sessionMessage = "Ligue o Bluetooth do iPhone."
            note("Bluetooth desligado. Sem pending connect.")
        case .unauthorized:
            bleConnectionLabel = "Bluetooth sem permissão"
            note("Bluetooth sem permissão.")
        case .resetting:
            note("Bluetooth a reiniciar.")
        default:
            note("Estado do Bluetooth \(state.rawValue).")
        }
    }

    func onWillRestoreState(_ dict: [String: Any]) {
        publishSyncWake("ble_restore")
        _ = PatientStoreBootstrap.prepare()
        let peripherals = (dict[CBCentralManagerRestoredStatePeripheralsKey] as? [CBPeripheral]) ?? []
        note("willRestoreState: \(peripherals.count) periférico(s).")
        scheduleBackgroundUpload()
        sessionMessage = "O iOS restaurou o Bluetooth. Repondo a sessão do relógio."
        for peripheral in peripherals {
            rememberPeripheral(peripheral)
            if peripheral.state == .connected, gattUpSince == nil { gattUpSince = Date() }
        }
        // willRestoreState chega antes de poweredOn; comandos agora seriam descartados
        // ("can only accept this command while in the powered on state"). poweredOn repõe.
        guard manager.centralManager.state == .poweredOn else {
            note("willRestoreState: aguardando Bluetooth ligado para repor a sessão.")
            return
        }
        if peripherals.isEmpty {
            reconnectLastKnown(reason: "restore vazio")
            return
        }
        for peripheral in peripherals {
            lastPeripheralUUID = peripheral.identifier.uuidString
            rememberPeripheral(peripheral)
            if peripheral.state == .connected {
                resumeSession(peripheral)
            } else {
                keepPendingConnect(peripheral)
                connectRetrieved(peripheral)
            }
        }
    }

    func onDidConnect(_ peripheral: CBPeripheral) {
        lastPeripheralUUID = peripheral.identifier.uuidString
        rememberPeripheral(peripheral)
        bleConnectionLabel = "GATT ligado"
        resetBackoffScan()
        if gattUpSince == nil { gattUpSince = Date() }
        note("didConnect \(peripheral.identifier.uuidString)")
        if Self.isInBackground { backgroundStreaming = true }
        if !hardwareReady {
            resumeSession(peripheral)
        } else {
            scheduleBackgroundUpload()
            advanceMeasurementCycle()
        }
    }

    func onDidDisconnect(_ peripheral: CBPeripheral, reason: String) {
        // Para os testes no relógio mesmo se a flag local já foi baixada.
        stopSensors(force: true)
        resumeBloodWaiter()
        deferredFlush?.cancel()
        deferredFlush = nil
        hardwareReady = false
        // `connected` left set made the UI say "Conectando" and blocked the
        // known-watch auto-connect (`connected == nil`) after the link dropped.
        connected = nil
        autoConnectAttemptedThisScan = false
        heartRunning = false
        spo2Running = false
        bloodRunning = false
        bleConnectionLabel = "Desligado"
        gattUpSince = nil
        sessionAttemptAt = nil
        handshakeRetries = 0
        passwordSentAt = nil
        pendingHistoryReadAfterPolicy = false
        abandonPolicyWrites = false
        note("didDisconnect \(reason)")
        stopSdkScanIfIdle()
        keepPendingConnect(peripheral)
        if Self.isInBackground {
            startBackgroundWakeScan(reason: "desconexão")
        }
    }

    private func resumeSession(_ peripheral: CBPeripheral) {
        guard let model = VPPeripheralModel(peripher: peripheral) else { return }
        let watch = ScannedWatch(
            name: lastName ?? peripheral.name ?? "VE30",
            address: lastAddress ?? peripheral.identifier.uuidString,
            uuid: peripheral.identifier.uuidString,
            rssi: 0,
            isOsConnected: true,
            model: model
        )
        connected = watch
        rememberLastAddress(watch.address)
        lastName = watch.name
        lastPeripheralUUID = peripheral.identifier.uuidString
        if gattUpSince == nil { gattUpSince = Date() }
        guard beginSessionAttempt("resume") else { return }
        note("Reposiciona sessão Veepoo (senha + FC).")
        manager.deviceShowConfirm = false
        manager.veepooSDKConnectDevice(model, deviceConnect: { [weak self] state in
            BleMain.run {
                self?.handleConnect(state, watch: watch)
            }
        })
    }

    private func connectRetrieved(_ peripheral: CBPeripheral) {
        guard peripheral.state == .connected else {
            // veepooSDKConnectDevice num relógio desligado/fora de alcance faz o SDK escanear
            // 1x/s indefinidamente (connectionTimeout = .max). Basta o connect pendente do iOS;
            // quando o relógio voltar, didConnect → resumeSession abre a sessão Veepoo.
            stopSdkScanIfIdle()
            keepPendingConnect(peripheral)
            return
        }
        guard let model = VPPeripheralModel(peripher: peripheral) else { return }
        guard beginSessionAttempt("retrieve") else { return }
        let watch = ScannedWatch(
            name: lastName ?? peripheral.name ?? "VE30",
            address: lastAddress ?? peripheral.identifier.uuidString,
            uuid: peripheral.identifier.uuidString,
            rssi: 0,
            isOsConnected: true,
            model: model
        )
        connected = watch
        rememberLastAddress(watch.address)
        lastName = watch.name
        lastPeripheralUUID = peripheral.identifier.uuidString
        manager.deviceShowConfirm = false
        manager.automaticConnection = false
        note("Reconnect UUID \(peripheral.identifier.uuidString)")
        manager.veepooSDKConnectDevice(model, deviceConnect: { [weak self] state in
            BleMain.run {
                self?.handleConnect(state, watch: watch)
            }
        })
    }

    private func reconnectLastKnown(reason: String) {
        guard autoReconnectEnabled, !userRequestedDisconnect else { return }
        if hardwareReady, manager.isConnected { return }
        guard manager.centralManager.state == .poweredOn else {
            // Um connect antes de poweredOn era descartado e a sessão só voltava pelo watchdog.
            note("Reconnect (\(reason)) adiado: Bluetooth ainda não está pronto.")
            return
        }
        note("Reconnect (\(reason)).")
        if let uuid = lastPeripheralUUID.flatMap(UUID.init(uuidString:)) {
            let found = manager.centralManager.retrievePeripherals(withIdentifiers: [uuid])
            if let peripheral = found.first {
                if peripheral.state == .connected {
                    // Já ligado: um novo connect fazia o SDK redescobrir serviços e repetir a
                    // senha várias vezes no meio do handshake/medição. Só repõe a sessão
                    // (beginSessionAttempt ignora se já há uma tentativa em curso).
                    if !hardwareReady { resumeSession(peripheral) }
                    return
                }
                keepPendingConnect(peripheral)
                connectRetrieved(peripheral)
                return
            }
        }
        if lastAddress != nil {
            scheduleBackoffScan(reason: reason)
        }
    }

    // MARK: - Scan ocasional (só sem periférico conhecido, só em primeiro plano)

    /// Espera antes de cada scan automático: 10 s, 30 s, 60 s, 2 min, depois 5 min.
    static let backoffScanDelays: [TimeInterval] = [10, 30, 60, 120, 300]
    static let backoffScanWindow: TimeInterval = 10
    private var backoffScanStep = 0
    private var backoffScanTask: Task<Void, Never>?
    private var autoScanStopTask: Task<Void, Never>?

    private func scheduleBackoffScan(reason: String) {
        if Self.isInBackground {
            startBackgroundWakeScan(reason: reason)
            return
        }
        guard backoffScanTask == nil, !isScanning else { return }
        let delay = Self.backoffScanDelays[min(backoffScanStep, Self.backoffScanDelays.count - 1)]
        backoffScanStep += 1
        note("Scan automático em \(Int(delay)) s (\(reason)).")
        backoffScanTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: UInt64(delay * 1_000_000_000))
            guard let self, !Task.isCancelled else { return }
            self.backoffScanTask = nil
            guard self.autoReconnectEnabled, !self.userRequestedDisconnect,
                  self.connected == nil || !self.hardwareReady,
                  self.manager.centralManager.state == .poweredOn,
                  UIApplication.shared.applicationState == .active else { return }
            // Periférico apareceu entretanto (restore/retrieve): basta o connect pendente.
            if let uuid = self.lastPeripheralUUID.flatMap(UUID.init(uuidString:)),
               let p = self.manager.centralManager.retrievePeripherals(withIdentifiers: [uuid]).first {
                self.keepPendingConnect(p)
                return
            }
            self.startScan(automatic: true)
            self.autoScanStopTask = Task { @MainActor [weak self] in
                try? await Task.sleep(nanoseconds: UInt64(Self.backoffScanWindow * 1_000_000_000))
                guard let self, !Task.isCancelled, self.isScanning else { return }
                self.stopScan()
                self.note("Scan automático encerrado sem achar o relógio.")
                self.scheduleBackoffScan(reason: "backoff")
            }
        }
    }

    /// iOS keeps a scan that names service UUIDs after suspend and wakes the app
    /// when the VE30 advertises. A `withServices: nil` scan does not.
    /// Skipped when `retrievePeripherals` still finds the last UUID: the pending
    /// connect is the lower-power wake.
    private func startBackgroundWakeScan(reason: String) {
        guard Self.isInBackground else { return }
        guard autoReconnectEnabled, !userRequestedDisconnect, !hardwareReady else { return }
        guard manager.centralManager.state == .poweredOn else { return }
        var canRetrieve = false
        if let uuid = lastPeripheralUUID.flatMap(UUID.init(uuidString:)),
           let peripheral = manager.centralManager.retrievePeripherals(withIdentifiers: [uuid]).first {
            canRetrieve = true
            keepPendingConnect(peripheral)
        }
        guard BackgroundSyncPolicy.shouldStartBackgroundServiceScan(
            inBackground: true,
            hardwareReady: hardwareReady,
            canRetrievePeripheral: canRetrieve
        ) else { return }
        guard !backgroundWakeScan, !isScanning else { return }
        backgroundWakeScan = true
        autoConnectAttemptedThisScan = false
        note("Scan BLE por serviço em segundo plano (\(reason)).")
        manager.manufacturerIDFilter = false
        manager.rrisLimit = -127
        manager.centralManager.scanForPeripherals(
            withServices: Self.trustedConnectedServiceUUIDs,
            options: nil
        )
    }

    /// Encerra qualquer scan interno do SDK quando nem o usuário nem o backoff pediram scan.
    private func stopSdkScanIfIdle() {
        guard !isScanning else { return }
        manager.veepooSDKStopScanDevice()
    }

    private func resetBackoffScan() {
        backoffScanTask?.cancel()
        backoffScanTask = nil
        autoScanStopTask?.cancel()
        autoScanStopTask = nil
        backoffScanStep = 0
        if isScanning { stopScan() }
    }

    private func rememberPeripheral(_ peripheral: CBPeripheral?) {
        guard let peripheral else { return }
        lastPeripheralUUID = peripheral.identifier.uuidString
    }

    /// iOS keeps this connect pending with no app-side timeout until the VE30
    /// advertises again. Veepoo's 30s timer is disabled (`connectionTimeout = .max`).
    private func keepPendingConnect(_ peripheral: CBPeripheral?) {
        guard let peripheral else { return }
        guard autoReconnectEnabled, !userRequestedDisconnect else { return }
        lastPeripheralUUID = peripheral.identifier.uuidString
        guard manager.centralManager.state == .poweredOn else { return }
        // connect num periférico já ligado/ligando gera didConnect extra → SDK reinicia o handshake.
        guard peripheral.state != .connected, peripheral.state != .connecting else { return }
        manager.centralManager.connect(
            peripheral,
            options: [
                CBConnectPeripheralOptionNotifyOnConnectionKey: true,
                CBConnectPeripheralOptionNotifyOnDisconnectionKey: true,
                CBConnectPeripheralOptionNotifyOnNotificationKey: true,
            ]
        )
        note("Pending connect iOS \(peripheral.identifier.uuidString)")
    }

    func note(_ message: String) {
        lastBleEvent = message
        lastBleEventAt = Date()
        bleLog.notice("\(message, privacy: .public)")
    }

    var diagnosticsLines: [String] {
        let when = lastBleEventAt.map(Self.stamp) ?? "—"
        return [
            "Último evento BLE: \(lastBleEvent) (\(when))",
            "Ligação: \(bleConnectionLabel)",
            "Último envio: \(lastUploadLabel)",
            "device_id: \(ingestDeviceId())",
        ]
    }

    private static func stamp(_ date: Date) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "pt-BR")
        formatter.dateFormat = "dd/MM HH:mm:ss"
        return formatter.string(from: date)
    }
}

/// Forwards Core Bluetooth to Veepoo and intercepts restore / disconnect.
final class VeepooCentralForwarder: NSObject, CBCentralManagerDelegate {
    weak var sdk: VPBleCentralManage?
    nonisolated(unsafe) weak var session: VeepooSession?

    private var sdkDelegate: CBCentralManagerDelegate? { sdk }

    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        sdkDelegate?.centralManagerDidUpdateState(central)
        BleMain.run {
            self.session?.onCentralState(central.state)
        }
    }

    func centralManager(_ central: CBCentralManager, willRestoreState dict: [String: Any]) {
        sdkDelegate?.centralManager?(central, willRestoreState: dict)
        BleMain.run {
            self.session?.onWillRestoreState(dict)
        }
    }

    func centralManager(
        _ central: CBCentralManager,
        didDiscover peripheral: CBPeripheral,
        advertisementData: [String: Any],
        rssi RSSI: NSNumber
    ) {
        sdkDelegate?.centralManager?(
            central,
            didDiscover: peripheral,
            advertisementData: advertisementData,
            rssi: RSSI
        )
        BleMain.run {
            self.session?.onDidDiscover(
                peripheral: peripheral,
                advertisementData: advertisementData,
                rssi: RSSI
            )
        }
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        sdkDelegate?.centralManager?(central, didConnect: peripheral)
        BleMain.run {
            self.session?.onDidConnect(peripheral)
        }
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        sdkDelegate?.centralManager?(central, didFailToConnect: peripheral, error: error)
        BleMain.run {
            self.session?.onDidDisconnect(peripheral, reason: error?.localizedDescription ?? "falha ao ligar")
        }
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        sdkDelegate?.centralManager?(central, didDisconnectPeripheral: peripheral, error: error)
        BleMain.run {
            self.session?.onDidDisconnect(peripheral, reason: error?.localizedDescription ?? "desconectado")
        }
    }

    func centralManager(
        _ central: CBCentralManager,
        connectionEventDidOccur event: CBConnectionEvent,
        for peripheral: CBPeripheral
    ) {
        sdkDelegate?.centralManager?(central, connectionEventDidOccur: event, for: peripheral)
        BleMain.run {
            if event == .peerConnected {
                self.session?.onDidConnect(peripheral)
            } else {
                self.session?.onDidDisconnect(peripheral, reason: "connectionEvent")
            }
        }
    }
}

#if DEBUG
struct BleDiagnosticsCard: View {
    @Environment(\.patientPalette) private var palette
    @ObservedObject var session: VeepooSession

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Diagnóstico BLE")
                .font(.system(size: 17, weight: .semibold))
            ForEach(session.diagnosticsLines, id: \.self) { line in
                Text(line).font(.system(size: 15))
            }
            Text("Force-quit e Bluetooth desligado param o envio. Isto não confirma o Core.")
                .font(.system(size: 15))
                .foregroundStyle(palette.onSurfaceVariant)
        }
        .foregroundStyle(palette.onSurface)
        .padding(20)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface)
        .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(palette.outlineVariant, lineWidth: 1))
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .accessibilityIdentifier("ble_diagnostics_card")
    }
}
#endif
