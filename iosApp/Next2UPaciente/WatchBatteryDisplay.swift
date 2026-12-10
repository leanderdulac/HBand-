import Foundation

/// Bateria do relógio para o paciente: leitura do SDK → porcentagem, idade da leitura e
/// cadência de nova leitura. Puro (sem UIKit/BLE) para ser testado sem Xcode.
enum WatchBatteryDisplay {
    /// Nova leitura enquanto conectado e o app está aberto.
    static let pollSeconds: TimeInterval = 5 * 60
    /// Leitura mais velha que isso não é "a carga de agora".
    static let freshSeconds: TimeInterval = 20 * 60

    /// `isPercent` true → `battery` é 0…100. Falso → `battery` é 0…4 grades (0 = quase sem
    /// carga). Mesmo mapeamento do Android: 0→0, 1→25, 2→50, 3→75, 4→100.
    static func percent(isPercent: Bool, battery: Int) -> Int? {
        if isPercent { return (0...100).contains(battery) ? battery : nil }
        switch battery {
        case 0: return 0
        case 1: return 25
        case 2: return 50
        case 3: return 75
        case 4: return 100
        case 5...100: return battery
        default: return nil
        }
    }

    static func pollDue(lastReadAt: Date?, now: Date) -> Bool {
        guard let last = lastReadAt else { return true }
        return now.timeIntervalSince(last) >= pollSeconds
    }

    static func ageLabel(updatedAt: Date?, now: Date) -> String? {
        guard let at = updatedAt else { return nil }
        let minutes = max(0, Int(now.timeIntervalSince(at) / 60))
        switch minutes {
        case ..<2: return "agora"
        case ..<60: return "há \(minutes) min"
        case ..<(24 * 60): return "há \(minutes / 60) h"
        default:
            let days = minutes / (24 * 60)
            return "há \(days) \(days == 1 ? "dia" : "dias")"
        }
    }

    /// Texto da linha de bateria. Conectado e recente: "Bateria: 63%". Desconectado ou
    /// leitura antiga: "Última carga: 63% · há 2 h". Sem leitura: "Bateria: ainda não informada".
    static func line(percent: Int?, updatedAt: Date?, connected: Bool, now: Date) -> String {
        guard let percent else { return "Bateria: ainda não informada" }
        let stale = updatedAt.map { now.timeIntervalSince($0) > freshSeconds } ?? !connected
        if connected && !stale { return "Bateria: \(percent)%" }
        if let age = ageLabel(updatedAt: updatedAt, now: now) { return "Última carga: \(percent)% · \(age)" }
        return "Última carga: \(percent)%"
    }
}
