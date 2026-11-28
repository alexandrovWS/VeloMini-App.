import SwiftUI

/// VeloMini para iPhone: el compañero del ciclocomputador (como la app de Magene o Wahoo).
/// Por ahora le pasa el GPS; después: actividades, Strava, ajustes y entrenamientos.
@main
struct VeloMiniApp: App {
    @StateObject private var link: CycloLink
    @StateObject private var gps: LocationShare

    init() {
        let link = CycloLink()
        let gps = LocationShare()
        gps.onLocation = { [weak link] l in link?.send(LinkFix(location: l)) }
        link.onChange = { [weak link, weak gps] in
            guard let link else { return }
            gps?.update(connected: link.isConnected, status: link.status)
        }
        _link = StateObject(wrappedValue: link)
        _gps = StateObject(wrappedValue: gps)
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(link)
                .environmentObject(gps)
        }
    }
}
