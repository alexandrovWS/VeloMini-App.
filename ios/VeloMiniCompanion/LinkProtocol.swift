import Foundation
import CoreBluetooth
import CoreLocation

/// "VeloMini Link": el mismo formato que `PhoneLink.kt` en el ciclo (Android).
enum LinkUUID {
    static let service = CBUUID(string: "7E1A0001-5E1B-4C3A-9D2F-56656C6F4D69")
    static let location = CBUUID(string: "7E1A0002-5E1B-4C3A-9D2F-56656C6F4D69")
    static let status = CBUUID(string: "7E1A0003-5E1B-4C3A-9D2F-56656C6F4D69")
}

/// Una posición para el ciclo: 20 bytes little-endian, cabe en un paquete BLE sin negociar nada.
struct LinkFix: Equatable {
    var latitude: Double
    var longitude: Double
    var horizontalAccuracy: Double      // m
    var altitude: Double? = nil         // m sobre el nivel del mar
    var speed: Double? = nil            // m/s
    var course: Double? = nil           // grados
    var verticalAccuracy: Double = 0    // m
    var ageMs: Int = 0                  // antigüedad del fix al enviarlo

    func encoded() -> Data {
        var d = Data(capacity: 20)
        var flags: UInt8 = 0
        if altitude != nil { flags |= 1 }
        if speed != nil { flags |= 2 }
        if course != nil { flags |= 4 }
        d.append(flags)
        d.appendLE(Int32((latitude * 1e7).rounded()))
        d.appendLE(Int32((longitude * 1e7).rounded()))
        d.appendLE(u16(horizontalAccuracy * 10))
        d.appendLE(u16(((altitude ?? 0) + 500) * 10))
        d.appendLE(u16((speed ?? 0) * 100))
        d.appendLE(u16((course ?? 0) * 100))
        d.append(UInt8(max(0, min(255, verticalAccuracy.isFinite ? verticalAccuracy.rounded() : 0))))
        d.appendLE(UInt16(max(0, min(65_535, ageMs))))
        return d
    }

    private func u16(_ v: Double) -> UInt16 {
        guard v.isFinite else { return 0 }
        return UInt16(max(0, min(65_535, v.rounded())))
    }
}

extension LinkFix {
    /// Desde CoreLocation; los valores negativos de iOS significan "no disponible".
    init(location l: CLLocation, now: Date = Date()) {
        latitude = l.coordinate.latitude
        longitude = l.coordinate.longitude
        horizontalAccuracy = max(0, l.horizontalAccuracy)
        altitude = l.verticalAccuracy > 0 ? l.altitude : nil
        verticalAccuracy = max(0, l.verticalAccuracy)
        speed = l.speed >= 0 ? l.speed : nil
        course = l.course >= 0 ? l.course : nil
        ageMs = Int(max(0, min(60_000, now.timeIntervalSince(l.timestamp) * 1000)))
    }
}

/// Lo que el ciclo cuenta de sí mismo cada 2 s (12 bytes).
struct CycloStatus: Equatable {
    enum Ride { case idle, recording, paused }

    var battery: Int?
    var ride: Ride
    /** El ciclo está usando la ubicación (pantallas abiertas o grabando). */
    var wantsLocation: Bool
    /** Grabando: máxima precisión. */
    var wantsBest: Bool
    var ownGpsFix: Bool
    var movingSeconds: Int
    var distanceMeters: Int

    init?(_ data: Data) {
        let b = [UInt8](data)
        guard b.count >= 12 else { return nil }
        battery = b[1] == 255 ? nil : Int(b[1])
        ride = b[2] == 1 ? .recording : b[2] == 2 ? .paused : .idle
        wantsLocation = b[3] & 1 != 0
        wantsBest = b[3] & 2 != 0
        ownGpsFix = b[3] & 4 != 0
        movingSeconds = Int(Self.u32(b, 4))
        distanceMeters = Int(Self.u32(b, 8))
    }

    private static func u32(_ b: [UInt8], _ i: Int) -> UInt32 {
        UInt32(b[i]) | UInt32(b[i + 1]) << 8 | UInt32(b[i + 2]) << 16 | UInt32(b[i + 3]) << 24
    }
}

private extension Data {
    mutating func appendLE<T: FixedWidthInteger>(_ v: T) {
        Swift.withUnsafeBytes(of: v.littleEndian) { append(contentsOf: $0) }
    }
}
