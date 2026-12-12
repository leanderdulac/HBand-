import SwiftUI

struct WatchScreen: View {
    @Environment(\.patientPalette) private var palette
    @ObservedObject var session: VeepooSession
    @State private var renameDraft = ""

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: PatientTheme.cardGap) {
                    Next2uBrandLogo()
                    Text("Relógio")
                        .font(.system(size: 28, weight: .bold))
                        .foregroundStyle(palette.onSurface)
                        .accessibilityAddTraits(.isHeader)

                    Text(patientStatusMessage)
                        .font(.system(size: 17))
                        .foregroundStyle(palette.onSurfaceVariant)
                        .fixedSize(horizontal: false, vertical: true)

                    vitalsCard
                    actions
                    if session.connected != nil {
                        renameCard
                    }
                    deviceList
                }
                .frame(maxWidth: 720, alignment: .leading)
                .padding(PatientTheme.margin)
            }
            .background(palette.background.ignoresSafeArea())
            .navigationBarTitleDisplayMode(.inline)
            .patientChrome()
        }
    }

    private var patientStatusMessage: String {
        guard session.connected != nil else {
            return session.isScanning ? "Procurando o relógio…" : "Toque em Buscar relógio para conectar."
        }
        guard session.hardwareReady else { return "Conectando ao relógio…" }
        let msg = session.sessionMessage
        let friendlyPrefixes = ["Batimentos:", "Pressão:", "Medição concluída", "O relógio não está no pulso", "Ligue o Bluetooth", "Medindo a pressão"]
        if friendlyPrefixes.contains(where: { msg.hasPrefix($0) }) { return msg }
        return "Relógio conectado. As medições são feitas automaticamente."
    }

    private var vitalsCard: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(session.connected?.name ?? "Nenhum relógio conectado")
                .font(.system(size: 17, weight: .semibold))
            Text("Batimentos: \(session.heartRate > 0 ? "\(session.heartRate) bpm" : "—")")
                .font(.system(size: 40, weight: .bold))
                .foregroundStyle(palette.heart)
                .accessibilityLabel("Batimentos \(session.heartRate > 0 ? "\(session.heartRate) por minuto" : "sem medição")")
            Text("Oxigênio: \(session.spo2 > 0 ? "\(session.spo2) %" : "—")")
                .font(.system(size: 22, weight: .semibold))
            if session.hardwareReady && session.offWrist {
                Text("O relógio não está no pulso.")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(palette.onSurfaceVariant)
                    .accessibilityIdentifier("watch_off_wrist")
            }
            WatchBatteryRow(session: session)
            Text(session.hardwareReady
                 ? "Relógio conectado."
                 : (session.connected == nil ? "Relógio desconectado." : "Conectando ao relógio…"))
                .font(.system(size: 15))
                .foregroundStyle(palette.onSurfaceVariant)
        }
        .foregroundStyle(palette.onSurface)
        .padding(PatientTheme.margin)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private var renameCard: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Nome do relógio")
                .font(.system(size: 22, weight: .semibold))
            TextField("Nome do relógio", text: $renameDraft)
                .font(.system(size: 17))
                .patientFieldInk(palette)
                .frame(minHeight: PatientTheme.minTouch)
                .accessibilityIdentifier("watch_tab_input_name")
            Button("Renomear relógio") { session.renameWatch(renameDraft) }
                .buttonStyle(PatientPrimaryButton())
            if !session.renameStatus.isEmpty {
                Text(session.renameStatus)
                    .font(.system(size: 15))
                    .foregroundStyle(palette.onSurfaceVariant)
            }
        }
        .foregroundStyle(palette.onSurface)
        .padding(PatientTheme.margin)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .onAppear { renameDraft = session.displayWatchName }
    }

    private var actions: some View {
        VStack(spacing: 8) {
            Button(session.isScanning ? "Parar busca" : "Buscar relógio") {
                session.isScanning ? session.stopScan() : session.startScan()
            }
            .buttonStyle(PatientPrimaryButton())
            if session.connected != nil {
                Button("Desligar relógio") { session.disconnect() }
                    .buttonStyle(PatientPrimaryButton())
            }
        }
    }

    private var deviceList: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(WatchScanFilter.patientHint)
                .font(.system(size: 15))
                .foregroundStyle(palette.onSurfaceVariant)
                .fixedSize(horizontal: false, vertical: true)
            ForEach(session.devices) { watch in
                Button {
                    session.connect(watch)
                } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(watch.name).font(.system(size: 20, weight: .semibold))
                            Text(watch.isOsConnected ? "Já neste iPhone — toque para usar" : "Toque para conectar")
                                .font(.system(size: 15))
                        }
                        Spacer()
                    }
                    .foregroundStyle(palette.onSurface)
                    .frame(minHeight: PatientTheme.primaryButton)
                }
                .buttonStyle(.plain)
            }
        }
    }
}

struct PatientPrimaryButton: ButtonStyle {
    @Environment(\.patientPalette) private var palette

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(size: 17, weight: .semibold))
            .frame(maxWidth: .infinity, minHeight: PatientTheme.primaryButton)
            .foregroundStyle(palette.onPrimary)
            .background(palette.primary.opacity(configuration.isPressed ? 0.7 : 1))
            .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }
}

/// Telas técnicas (URL/chave do Core, IDs, HTTP, diagnóstico BLE)
/// só existem em builds Debug, e só no ecrã escondido de desenvolvimento.
enum DeveloperFlags {
    static var showTechnicalUI: Bool {
        #if DEBUG
        return true
        #else
        return false
        #endif
    }
}


/// Bateria do relógio, visível para todos os pacientes (Início e Relógio): "Bateria: 63%"
/// quando conectado, "Última carga: 63% · há 2 h" quando desconectado ou sem leitura recente.
struct WatchBatteryRow: View {
    @ObservedObject var session: VeepooSession
    @Environment(\.patientPalette) private var palette

    var body: some View {
        let pct = session.rememberedBatteryPercent
        let text = WatchBatteryDisplay.line(
            percent: pct,
            updatedAt: session.rememberedBatteryAt,
            connected: session.hardwareReady,
            now: Date()
        )
        HStack(spacing: 8) {
            Image(systemName: Self.symbol(pct))
                .font(.system(size: 18, weight: .semibold))
                .foregroundStyle(palette.onSurface)
                .accessibilityHidden(true)
            Text(text)
                .font(.system(size: 17))
                .foregroundStyle(palette.onSurface)
                .accessibilityIdentifier("device_battery_level")
        }
        .accessibilityElement(children: .combine)
    }

    static func symbol(_ pct: Int?) -> String {
        guard let pct else { return "battery.0percent" }
        switch pct {
        case ..<13: return "battery.0percent"
        case ..<38: return "battery.25percent"
        case ..<63: return "battery.50percent"
        case ..<88: return "battery.75percent"
        default: return "battery.100percent"
        }
    }
}
