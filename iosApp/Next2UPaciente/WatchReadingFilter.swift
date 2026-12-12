import Foundation

/// Filtro de leitura do relógio antes de qualquer envio ao Core.
///
/// Mesmos critérios do Android (`WatchReadingFilter`, PR #65). Os nomes de status
/// do SDK Android (STATE_HEART_WEAR_ERROR, UNPASS_WEAR, STATE_BP_WEAR_OFF) não
/// existem no VeepooBleSDK iOS 2.2.110.15; aqui entram os `rawValue` reais de
/// `VPPublicDefine.h`:
/// - FC: `VPTestHeartStateNotWear = 2`, `DeviceBusy = 3`, valor só em `Testing = 1`
/// - SpO2: `VPTestOxygenStateNotWear = 2`, `DeviceBusy = 3`, valor só em `Testing = 1`
/// - PA: não há estado "fora do pulso". `Testing = 0` é medição em curso (progresso),
///   `Complete = 4` é o fim, `DeviceBusy = 1` descarta. `TestFail = 2` é medição
///   inválida, sem prova de uso.
/// - Histórico: a chave do dicionário original é `wear` (0 fora, 1/2 em uso).
///   `VPPeripheralModel.wearMonitoringState` é 0 sem função, 1 ligada, 2 desligada.
enum WatchReadingFilter {
    enum Verdict: Equatable {
        case accept, wearOff, notFinal, busy, outOfRange
    }

    /// PA do mesmo ciclo (FC → SpO2 → PA leva cerca de 2,5 min).
    static let bpSameCycleMs: Int64 = 3 * 60 * 1000
    static let bpMethodPublic = "ppg_public"
    static let bpMethodPrivate = "ppg_private"

    /// Confirmação do modo privado (`VPDevicePrivateBloodModel.settingState`).
    enum BpPrivateConfirmation: Equatable {
        case privateOn, publicMode, pending, failed
    }

    struct OriginDecision: Equatable {
        var heartRate: Int
        var spo2: Int
        var systolic: Int
        var diastolic: Int
        var temperatureCelsius: Float
        var steps: Int
        /// Nil quando a detecção de uso não está ligada: `wear` não prova nada.
        var wearStatus: Bool?
        /// False quando não sobra medição nem passos para guardar.
        var keep: Bool
    }

    static func heart(rawState: Int, bpm: Int) -> Verdict {
        switch rawState {
        case 2: return .wearOff
        case 3: return .busy
        case 1: return (30...240).contains(bpm) ? .accept : .outOfRange
        default: return .notFinal
        }
    }

    static func spo2(rawState: Int, value: Int) -> Verdict {
        switch rawState {
        case 2: return .wearOff
        case 3: return .busy
        case 1: return (50...100).contains(value) ? .accept : .outOfRange
        default: return .notFinal
        }
    }

    /// PA só no fim: estado completo, progresso 100 (ou ausente) e sistólica > diastólica.
    static func bloodPressure(rawState: Int, progress: Int, systolic: Int, diastolic: Int) -> Verdict {
        switch rawState {
        case 1: return .busy
        case 0: return .notFinal
        case 4:
            if progress > 0 && progress < 100 { return .notFinal }
            if !(60...240).contains(systolic) || !(30...160).contains(diastolic) || systolic <= diastolic {
                return .outOfRange
            }
            return .accept
        default:
            return .outOfRange
        }
    }

    /// `wear` do histórico: 0 fora; 1/2 em uso; outro = desconhecido.
    static func originWorn(_ wear: Int) -> Bool? {
        switch wear {
        case 0: return false
        case 1, 2: return true
        default: return nil
        }
    }

    /// Modelo do periférico (0/1/2) vence; a leitura explícita só entra se o modelo não souber.
    static func wearDetectActive(modelState: Int, readState: Int?) -> Bool {
        if modelState == 1 || modelState == 2 { return modelState == 1 }
        return readState == 1
    }

    static func filterOrigin(
        heartRate: Int,
        spo2: Int,
        systolic: Int,
        diastolic: Int,
        temperatureCelsius: Float,
        steps: Int,
        wear: Int?,
        wearDetectActive: Bool
    ) -> OriginDecision {
        let worn = wear.flatMap(originWorn)
        let offWrist = wearDetectActive && worn == false
        let heart = offWrist ? 0 : heartRate
        let oxygen = offWrist ? 0 : spo2
        let sys = offWrist ? 0 : systolic
        let dia = offWrist ? 0 : diastolic
        let temp = offWrist ? 0 : temperatureCelsius
        let keptSteps = max(0, steps)
        let status: Bool? = wearDetectActive ? worn : nil
        let keep = heart > 0 || oxygen > 0 || (sys > 0 && dia > 0) || keptSteps > 0 || temp >= 30
        return OriginDecision(
            heartRate: heart,
            spo2: oxygen,
            systolic: sys,
            diastolic: dia,
            temperatureCelsius: temp,
            steps: keptSteps,
            wearStatus: status,
            keep: keep
        )
    }

    static func bpBelongsToSnapshot(snapshotMs: Int64, bpObservedAtMs: Int64) -> Bool {
        if bpObservedAtMs <= 0 { return true }
        if snapshotMs <= 0 { return false }
        let age = snapshotMs - bpObservedAtMs
        return age >= -5_000 && age <= bpSameCycleMs
    }

    static func isValidBpReference(systolic: Int, diastolic: Int) -> Bool {
        (80...200).contains(systolic) && (50...120).contains(diastolic) && systolic > diastolic
    }

    /// `settingState`: 0 falha, 1 sucesso, 6 calibrando, 7 falha, 8 sucesso dinâmico, 9 em uso.
    /// `privateMode`: 0 desligado, 1 ligado. Só conta depois que o relógio confirma.
    static func bpPrivateConfirmation(settingState: Int, privateMode: Int) -> BpPrivateConfirmation {
        switch settingState {
        case 1: return privateMode == 1 ? .privateOn : .publicMode
        case 8: return privateMode == 1 ? .privateOn : .failed
        case 6: return .pending
        default: return .failed
        }
    }

    static func bpMethod(calibrated: Bool) -> String {
        calibrated ? bpMethodPrivate : bpMethodPublic
    }
}
