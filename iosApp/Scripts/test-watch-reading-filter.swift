import Foundation

@main
struct WatchReadingFilterTests {
    static func main() throws {
        var failures = 0
        func expect(_ cond: @autoclosure () -> Bool, _ msg: String) {
            if !cond() { fputs("FAIL: \(msg)\n", stderr); failures += 1 }
        }
        let f = WatchReadingFilter.self

        expect(f.heart(rawState: 2, bpm: 72) == .wearOff, "FC fora do pulso")
        expect(f.heart(rawState: 3, bpm: 72) == .busy, "FC ocupada")
        expect(f.heart(rawState: 1, bpm: 72) == .accept, "FC em teste com valor")
        expect(f.heart(rawState: 1, bpm: 0) == .outOfRange, "FC zero não entra")
        expect(f.heart(rawState: 0, bpm: 72) == .notFinal, "FC ainda sem resultado")
        expect(f.heart(rawState: 4, bpm: 72) == .notFinal, "FC encerrada não é amostra nova")

        expect(f.spo2(rawState: 2, value: 97) == .wearOff, "SpO2 fora do pulso")
        expect(f.spo2(rawState: 1, value: 97) == .accept, "SpO2 em teste")
        expect(f.spo2(rawState: 1, value: 0) == .outOfRange, "SpO2 zero")
        expect(f.spo2(rawState: 6, value: 80) == .notFinal, "SpO2 calibrando não é valor")

        expect(f.bloodPressure(rawState: 0, progress: 60, systolic: 120, diastolic: 80) == .notFinal, "PA parcial")
        expect(f.bloodPressure(rawState: 4, progress: 60, systolic: 120, diastolic: 80) == .notFinal, "PA completa com progresso incompleto")
        expect(f.bloodPressure(rawState: 4, progress: 100, systolic: 120, diastolic: 80) == .accept, "PA final")
        expect(f.bloodPressure(rawState: 4, progress: 0, systolic: 120, diastolic: 80) == .accept, "PA final sem progresso informado")
        expect(f.bloodPressure(rawState: 4, progress: 100, systolic: 80, diastolic: 90) == .outOfRange, "sistólica menor que diastólica")
        expect(f.bloodPressure(rawState: 1, progress: 0, systolic: 120, diastolic: 80) == .busy, "PA ocupada")
        expect(f.bloodPressure(rawState: 2, progress: 100, systolic: 120, diastolic: 80) == .outOfRange, "PA inválida não entra")

        let off = f.filterOrigin(
            heartRate: 118, spo2: 97, systolic: 165, diastolic: 100,
            temperatureCelsius: 36.5, steps: 40, wear: 0, wearDetectActive: true
        )
        expect(off.wearStatus == false, "histórico fora do pulso")
        expect(off.heartRate == 0 && off.spo2 == 0 && off.systolic == 0 && off.temperatureCelsius == 0, "sinais zerados")
        expect(off.steps == 40 && off.keep, "passos permanecem")

        let unknown = f.filterOrigin(
            heartRate: 118, spo2: 0, systolic: 0, diastolic: 0,
            temperatureCelsius: 0, steps: 40, wear: 0, wearDetectActive: false
        )
        expect(unknown.wearStatus == nil && unknown.heartRate == 118, "sem detecção, wear=0 não prova")

        let worn = f.filterOrigin(
            heartRate: 118, spo2: 0, systolic: 165, diastolic: 100,
            temperatureCelsius: 0, steps: 40, wear: 1, wearDetectActive: true
        )
        expect(worn.wearStatus == true && worn.heartRate == 118 && worn.systolic == 165, "em uso mantém a leitura")

        let empty = f.filterOrigin(
            heartRate: 90, spo2: 0, systolic: 0, diastolic: 0,
            temperatureCelsius: 36, steps: 0, wear: 0, wearDetectActive: true
        )
        expect(!empty.keep, "fora do pulso sem passos não se guarda")

        expect(f.wearDetectActive(modelState: 1, readState: 2), "modelo ligado vence")
        expect(!f.wearDetectActive(modelState: 2, readState: 1), "modelo desligado vence")
        expect(f.wearDetectActive(modelState: 0, readState: 1), "leitura explícita quando o modelo não sabe")
        expect(!f.wearDetectActive(modelState: 0, readState: nil), "desconhecido não filtra")

        let t0: Int64 = 1_796_904_000_000
        expect(f.bpBelongsToSnapshot(snapshotMs: t0 + 90_000, bpObservedAtMs: t0), "PA do mesmo ciclo")
        expect(!f.bpBelongsToSnapshot(snapshotMs: t0 + 20 * 60_000, bpObservedAtMs: t0), "PA da tela não volta")
        expect(f.bpBelongsToSnapshot(snapshotMs: t0, bpObservedAtMs: 0), "histórico: PA é do pacote")

        expect(f.isValidBpReference(systolic: 120, diastolic: 80), "referência válida")
        expect(!f.isValidBpReference(systolic: 80, diastolic: 90), "referência invertida")
        expect(!f.isValidBpReference(systolic: 70, diastolic: 50), "sistólica abaixo de 80")
        expect(f.bpPrivateConfirmation(settingState: 1, privateMode: 1) == .privateOn, "modo privado confirmado")
        expect(f.bpPrivateConfirmation(settingState: 1, privateMode: 0) == .publicMode, "voltou ao modelo geral")
        expect(f.bpPrivateConfirmation(settingState: 8, privateMode: 1) == .privateOn, "calibração dinâmica confirmada")
        expect(f.bpPrivateConfirmation(settingState: 6, privateMode: 1) == .pending, "ainda calibrando")
        expect(f.bpPrivateConfirmation(settingState: 0, privateMode: 1) == .failed, "falha não calibra")
        expect(f.bpPrivateConfirmation(settingState: 9, privateMode: 1) == .failed, "relógio em uso não calibra")
        expect(f.bpMethod(calibrated: false) == "ppg_public", "modelo geral")
        expect(f.bpMethod(calibrated: true) == "ppg_private", "modelo privado")

        let session = try String(contentsOfFile: "iosApp/Next2UPaciente/VeepooSession.swift", encoding: .utf8)
        expect(session.contains("WatchReadingFilter.heart"), "FC ao vivo passa pelo filtro")
        expect(session.contains("WatchReadingFilter.spo2"), "SpO2 ao vivo passa pelo filtro")
        expect(session.contains("WatchReadingFilter.bloodPressure"), "PA ao vivo passa pelo filtro")
        expect(session.contains("bloodTestModeInFlight"), "PA usa o modo calibrado")
        expect(!session.contains("testMode: 0"), "não força mais o modelo geral")
        expect(session.contains("veepooSDKSettingPersonalBlood"), "calibração usa o modo privado do SDK")
        expect(session.contains("measurementObservedAtMs:"), "dedup por medição nova")
        expect(session.contains("bpObservedAtMs:"), "carry de PA não reenvia")
        expect(session.contains("let offWristNow = liveWearKnown && !liveWearOn"), "flush não reenvia a tela fora do pulso")
        let history = try String(contentsOfFile: "iosApp/Next2UPaciente/VeepooHistoryIngest.swift", encoding: .utf8)
        expect(history.contains("WatchReadingFilter.filterOrigin"), "histórico aplica o wear")
        let config = try String(contentsOfFile: "iosApp/Config/Next2UPaciente.xcconfig", encoding: .utf8)
        expect(config.contains("MARKETING_VERSION = 0.1.3"), "versão 0.1.3")
        expect(config.contains("CURRENT_PROJECT_VERSION = 28"), "build 28")
        expect(config.contains("NEXT2U_AI_INSIGHT_ENABLED = YES"), "consentimento de IA intacto")

        if failures > 0 { exit(1) }
        print("OK: WatchReadingFilter")
    }
}
