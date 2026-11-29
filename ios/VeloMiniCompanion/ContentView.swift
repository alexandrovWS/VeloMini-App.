import SwiftUI
import CoreLocation
#if canImport(UIKit)
import UIKit
#endif

struct ContentView: View {
    @EnvironmentObject private var link: CycloLink
    @EnvironmentObject private var gps: LocationShare

    var body: some View {
        NavigationStack {
            List {
                Section { cycloCard }

                Section {
                    Toggle(isOn: $gps.sharing) {
                        Label("Mandar mi GPS al ciclo", systemImage: "location.fill")
                    }
                    gpsRows
                } header: {
                    Text("GPS")
                } footer: {
                    Text("El GPS del iPhone es mucho más preciso que el del ciclo. Mientras lo recibe, el ciclo apaga el suyo y ahorra batería. Deja esta app abierta en segundo plano (no la cierres deslizando).")
                }

                if link.state == .missingService {
                    Section {
                        Text("El ciclo no muestra el enlace. En Ajustes › Bluetooth toca ⓘ junto al ciclo › Omitir este dispositivo, y vuelve a vincularlo.")
                            .font(.footnote)
                        Button("Buscar de nuevo") { link.searchAgain() }
                    }
                }

                Section("Próximamente") {
                    Label("Actividades con gráficas y mapa", systemImage: "chart.xyaxis.line")
                    Label("Subir a Strava desde el iPhone", systemImage: "arrow.up.circle")
                    Label("Pantallas, zonas y alertas del ciclo", systemImage: "slider.horizontal.3")
                    Label("Mandar entrenamientos al ciclo", systemImage: "figure.outdoor.cycle")
                }
                .foregroundStyle(.secondary)

                Section {
                } footer: {
                    VStack(spacing: 6) {
                        Image("ArcayLogo")
                            .resizable()
                            .scaledToFit()
                            .frame(height: 28)
                        Text("Designed by ARCAY LABS · software libre (Apache 2.0)")
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.top, 8)
                }
            }
            .navigationTitle("VeloMini")
        }
    }

    // MARK: - Ciclo

    private var cycloCard: some View {
        HStack(spacing: 14) {
            Image(systemName: "bicycle")
                .font(.title2)
                .foregroundStyle(.white)
                .frame(width: 48, height: 48)
                .background(link.state == .connected ? Color.accentColor : Color.gray,
                            in: RoundedRectangle(cornerRadius: 12))
            VStack(alignment: .leading, spacing: 3) {
                Text(link.name ?? "Ciclocomputador").font(.headline)
                Text(stateText).font(.subheadline).foregroundStyle(.secondary)
            }
            Spacer()
            if let b = link.status?.battery {
                Label("\(b)%", systemImage: batteryIcon(b))
                    .font(.subheadline)
                    .foregroundStyle(b <= 15 ? Color.red : Color.secondary)
            }
        }
        .padding(.vertical, 4)
    }

    private var stateText: String {
        switch link.state {
        case .bluetoothOff: return "Bluetooth apagado"
        case .unauthorized: return "Falta permiso de Bluetooth"
        case .searching: return "Buscando… abre VeloMini en el ciclo"
        case .connecting: return "Conectando…"
        case .missingService: return "Conectado, sin enlace"
        case .connected:
            guard let s = link.status else { return "Conectado" }
            switch s.ride {
            case .recording: return "Grabando · \(km(s.distanceMeters)) · \(hms(s.movingSeconds))"
            case .paused: return "En pausa · \(km(s.distanceMeters))"
            case .idle: return "Conectado · listo para rodar"
            }
        }
    }

    // MARK: - GPS

    @ViewBuilder private var gpsRows: some View {
        if !gps.authorized {
            if gps.authorization == .notDetermined {
                Button("Permitir ubicación") { gps.requestPermission() }
            } else {
                Text("Sin permiso de ubicación").foregroundStyle(.red)
                #if os(iOS)
                Button("Abrir Ajustes") {
                    if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                }
                #endif
            }
        } else if gps.sharing {
            LabeledContent("Precisión", value: gps.lastLocation.map { "±\(Int($0.horizontalAccuracy.rounded())) m" } ?? "--")
            LabeledContent("Modo", value: precisionText)
            LabeledContent("Enviadas al ciclo", value: "\(link.sentCount)")
            if gps.onlyWhenInUse {
                Button("Permitir siempre (recomendado)") { gps.requestAlways() }
            }
        }
    }

    private var precisionText: String {
        switch gps.precision {
        case .best: return "Máxima · grabando"
        case .normal: return "Normal · pantallas abiertas"
        case .saver: return link.isConnected ? "Ahorro · ciclo sin usar" : "Ahorro · sin ciclo"
        }
    }

    // MARK: - Formato

    private func km(_ m: Int) -> String { String(format: "%.1f km", Double(m) / 1000) }

    private func hms(_ s: Int) -> String {
        s >= 3600 ? String(format: "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String(format: "%d:%02d", s / 60, s % 60)
    }

    private func batteryIcon(_ b: Int) -> String {
        switch b {
        case ..<13: return "battery.0"
        case ..<38: return "battery.25"
        case ..<63: return "battery.50"
        case ..<88: return "battery.75"
        default: return "battery.100"
        }
    }
}
