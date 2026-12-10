import Foundation

@main
struct WatchBatteryDisplayTests {
    static func main() {
        var failures = 0
        func expect(_ cond: @autoclosure () -> Bool, _ msg: String) {
            if !cond() { fputs("FAIL: \(msg)\n", stderr); failures += 1 }
        }
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        expect(WatchBatteryDisplay.percent(isPercent: true, battery: 63) == 63, "percentual")
        expect(WatchBatteryDisplay.percent(isPercent: true, battery: 0) == 0, "zero é carga válida")
        expect(WatchBatteryDisplay.percent(isPercent: true, battery: 101) == nil, "fora de 0…100")
        expect(WatchBatteryDisplay.percent(isPercent: false, battery: 0) == 0, "grade 0")
        expect(WatchBatteryDisplay.percent(isPercent: false, battery: 1) == 25, "grade 1")
        expect(WatchBatteryDisplay.percent(isPercent: false, battery: 3) == 75, "grade 3")
        expect(WatchBatteryDisplay.percent(isPercent: false, battery: 4) == 100, "grade 4")
        expect(WatchBatteryDisplay.percent(isPercent: false, battery: 250) == nil, "lixo")
        expect(WatchBatteryDisplay.pollDue(lastReadAt: nil, now: now), "sem leitura: ler")
        expect(!WatchBatteryDisplay.pollDue(lastReadAt: now.addingTimeInterval(-299), now: now), "antes de 5 min")
        expect(WatchBatteryDisplay.pollDue(lastReadAt: now.addingTimeInterval(-300), now: now), "aos 5 min")
        expect(WatchBatteryDisplay.ageLabel(updatedAt: nil, now: now) == nil, "sem horário")
        expect(WatchBatteryDisplay.ageLabel(updatedAt: now.addingTimeInterval(-30), now: now) == "agora", "agora")
        expect(WatchBatteryDisplay.ageLabel(updatedAt: now.addingTimeInterval(-300), now: now) == "há 5 min", "min")
        expect(WatchBatteryDisplay.ageLabel(updatedAt: now.addingTimeInterval(-7200), now: now) == "há 2 h", "h")
        expect(WatchBatteryDisplay.ageLabel(updatedAt: now.addingTimeInterval(-90_000), now: now) == "há 1 dia", "dia")
        expect(WatchBatteryDisplay.ageLabel(updatedAt: now.addingTimeInterval(-3 * 86_400), now: now) == "há 3 dias", "dias")
        expect(WatchBatteryDisplay.line(percent: 63, updatedAt: now.addingTimeInterval(-60), connected: true, now: now) == "Bateria: 63%", "conectado")
        expect(WatchBatteryDisplay.line(percent: 18, updatedAt: now.addingTimeInterval(-7200), connected: false, now: now) == "Última carga: 18% · há 2 h", "desconectado")
        expect(WatchBatteryDisplay.line(percent: 40, updatedAt: now.addingTimeInterval(-3600), connected: true, now: now) == "Última carga: 40% · há 60 min".replacingOccurrences(of: "60 min", with: "1 h"), "conectado mas antigo")
        expect(WatchBatteryDisplay.line(percent: nil, updatedAt: nil, connected: true, now: now) == "Bateria: ainda não informada", "sem dado")
        if failures > 0 { exit(1) }
        print("OK: WatchBatteryDisplay")
    }
}
