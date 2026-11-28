import Foundation

// Prueba de VeloMini Link desde la Mac: hace de iPhone y le manda al ciclo un recorrido falso
// por San Felipe, con el mismo código de Bluetooth que la app de iPhone (CycloLink.swift).
//   ./correr.sh [segundos]       ./correr.sh --solo-formato
// Corre como mini app (VeloMiniPrueba.app) para que macOS pida el permiso de Bluetooth.

// Abierta con doble clic (sin argumentos): escribe en salida.txt junto a la app y corre 60 s
if CommandLine.arguments.count == 1, Bundle.main.bundleURL.pathExtension == "app" {
    let log = Bundle.main.bundleURL.deletingLastPathComponent().appendingPathComponent("salida.txt").path
    freopen(log, "w", stdout)
}
setvbuf(stdout, nil, _IOLBF, 0) // que cada línea llegue al registro aunque algo falle

// 1) El formato debe ser idéntico al del ciclo (mismo paquete que PhoneLinkTest.kt)
let vector = LinkFix(latitude: 21.4786123, longitude: -101.2156456, horizontalAccuracy: 4.5, altitude: 2050.3,
                     speed: 7.25, course: 123.45, verticalAccuracy: 6, ageMs: 250)
let hex = vector.encoded().map { String(format: "%02x", $0) }.joined()
guard hex == "074b60cd0cd8b7abc32d009f63d502393006fa00" else {
    print("✗ formato distinto al del ciclo: \(hex)")
    exit(1)
}
print("✓ formato igual al del ciclo")
if CommandLine.arguments.contains("--solo-formato") { exit(0) }

let seconds = CommandLine.arguments.dropFirst().compactMap { Int($0) }.first ?? 60
let link = CycloLink()
var lastState: CycloLink.State?
var lastStatus: CycloStatus?
link.onChange = {
    if link.state != lastState {
        lastState = link.state
        print("Ciclo: \(link.state) \(link.name ?? "")")
    }
    if let s = link.status, s != lastStatus {
        lastStatus = s
        print("  estado del ciclo: \(s.ride) · batería \(s.battery.map(String.init) ?? "?")% · pide ubicación: \(s.wantsLocation) · máxima: \(s.wantsBest) · GPS propio: \(s.ownGpsFix)")
    }
}

// Recorrido: hacia el este a ~25 km/h con ruido de ±3 m
var lat = 21.4786, lon = -101.2156
let timer = Timer(timeInterval: 1, repeats: true) { _ in
    guard link.isConnected else { return }
    lon += 7.0 / (111_320 * cos(lat * .pi / 180))
    link.send(LinkFix(latitude: lat + Double.random(in: -3...3) / 110_540, longitude: lon, horizontalAccuracy: 4,
                      altitude: 2050, speed: 7, course: 90, verticalAccuracy: 5, ageMs: 80))
    if link.sentCount % 10 == 0 { print("  enviadas \(link.sentCount) posiciones") }
}
RunLoop.main.add(timer, forMode: .common)
RunLoop.main.run(until: Date().addingTimeInterval(TimeInterval(seconds)))
print("Listo: \(link.sentCount) posiciones enviadas")
