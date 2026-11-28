import Foundation
import CoreLocation

/// El GPS del iPhone para el ciclo. La precisión sigue lo que pide el ciclo: máxima grabando,
/// normal con sus pantallas abiertas y en ahorro (casi sin batería) cuando no se usa.
final class LocationShare: NSObject, ObservableObject {
    enum Precision: Equatable { case best, normal, saver }

    @Published private(set) var authorization: CLAuthorizationStatus = .notDetermined
    @Published private(set) var lastLocation: CLLocation?
    @Published private(set) var precision: Precision = .saver
    @Published var sharing: Bool {
        didSet {
            UserDefaults.standard.set(sharing, forKey: Self.key)
            apply()
        }
    }

    var onLocation: ((CLLocation) -> Void)?

    private let manager = CLLocationManager()
    private static let key = "velomini.shareGps"

    override init() {
        sharing = UserDefaults.standard.object(forKey: Self.key) as? Bool ?? true
        super.init()
        manager.delegate = self
        #if os(iOS)
        manager.activityType = .fitness
        // Si iOS pausara el GPS al detenerte en un semáforo, en segundo plano ya no podría reanudarlo
        manager.pausesLocationUpdatesAutomatically = false
        #endif
        authorization = manager.authorizationStatus
        apply()
    }

    var authorized: Bool {
        #if os(iOS)
        return authorization == .authorizedWhenInUse || authorization == .authorizedAlways
        #else
        return authorization == .authorizedAlways
        #endif
    }

    /// Solo "al usar la app": conviene pedir "siempre".
    var onlyWhenInUse: Bool {
        #if os(iOS)
        return authorization == .authorizedWhenInUse
        #else
        return false
        #endif
    }

    func requestPermission() { manager.requestWhenInUseAuthorization() }

    /// "Siempre": así iOS deja reanudar el GPS aunque la app se haya cerrado.
    func requestAlways() { manager.requestAlwaysAuthorization() }

    /// Lo que pide el ciclo; sin conexión, ahorro.
    func update(connected: Bool, status: CycloStatus?) {
        let p: Precision
        if !connected {
            p = .saver
        } else if let s = status {
            p = !s.wantsLocation ? .saver : s.wantsBest ? .best : .normal
        } else {
            p = .normal // recién conectado, aún sin estado
        }
        if p != precision {
            precision = p
            apply()
        }
    }

    private func apply() {
        guard sharing, authorized else {
            manager.stopUpdatingLocation()
            return
        }
        // Sin filtro de distancia: el ciclo espera una posición por segundo aunque estés parado
        manager.distanceFilter = precision == .saver ? 500 : kCLDistanceFilterNone
        switch precision {
        case .best: manager.desiredAccuracy = kCLLocationAccuracyBest
        case .normal: manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
        case .saver: manager.desiredAccuracy = kCLLocationAccuracyThreeKilometers
        }
        #if os(iOS)
        // Sigue mandando con la pantalla apagada o el iPhone en la bolsa (la barra azul lo indica)
        manager.allowsBackgroundLocationUpdates = true
        manager.showsBackgroundLocationIndicator = true
        #endif
        manager.startUpdatingLocation()
    }
}

extension LocationShare: CLLocationManagerDelegate {
    func locationManagerDidChangeAuthorization(_ m: CLLocationManager) {
        authorization = m.authorizationStatus
        apply()
    }

    func locationManager(_ m: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let l = locations.last, l.horizontalAccuracy >= 0 else { return }
        lastLocation = l
        if precision != .saver { onLocation?(l) }
    }

    func locationManager(_ m: CLLocationManager, didFailWithError error: Error) {}
}
