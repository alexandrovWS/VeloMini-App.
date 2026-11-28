import Foundation
import CoreBluetooth

/// Conexión con el ciclocomputador. El iPhone hace de "central"; el ciclo ya se anuncia como
/// accesorio (control de música) y el mismo enlace lleva el servicio VeloMini Link.
final class CycloLink: NSObject, ObservableObject {
    enum State: Equatable { case bluetoothOff, unauthorized, searching, connecting, connected, missingService }

    @Published private(set) var state: State = .searching { didSet { if state != oldValue { onChange?() } } }
    @Published private(set) var status: CycloStatus? { didSet { onChange?() } }
    @Published private(set) var name: String?
    @Published private(set) var sentCount = 0

    /// Cambió la conexión o el estado del ciclo.
    var onChange: (() -> Void)?

    var isConnected: Bool { state == .connected && locationChar != nil }

    private var central: CBCentralManager!
    private var peripheral: CBPeripheral?
    private var locationChar: CBCharacteristic?
    private let savedKey = "velomini.cyclo"

    override init() {
        super.init()
        var options: [String: Any] = [:]
        #if os(iOS)
        // iOS despierta la app cuando el ciclo se reconecta, aunque esté en segundo plano
        options[CBCentralManagerOptionRestoreIdentifierKey] = "mx.velomini.companion.central"
        #endif
        central = CBCentralManager(delegate: self, queue: nil, options: options)
    }

    func send(_ fix: LinkFix) {
        guard let p = peripheral, let c = locationChar, p.state == .connected else { return }
        // Si el enlace va lento no se amontonan posiciones viejas: se salta esta
        guard p.canSendWriteWithoutResponse else { return }
        p.writeValue(fix.encoded(), for: c, type: .withoutResponse)
        sentCount += 1
    }

    /// Olvida el ciclo guardado y busca de nuevo.
    func searchAgain() {
        if let p = peripheral { central.cancelPeripheralConnection(p) }
        peripheral = nil
        locationChar = nil
        status = nil
        UserDefaults.standard.removeObject(forKey: savedKey)
        find()
    }

    private func find() {
        guard central.state == .poweredOn else { return }
        // 1) Ya conectado al iPhone como control de música: basta con abrir el enlace
        if let p = central.retrieveConnectedPeripherals(withServices: [LinkUUID.service]).first {
            use(p)
            return
        }
        // 2) El último ciclo: conexión pendiente que iOS completa sola cuando esté cerca
        if let id = UserDefaults.standard.string(forKey: savedKey).flatMap(UUID.init(uuidString:)),
           let p = central.retrievePeripherals(withIdentifiers: [id]).first {
            use(p)
        }
        // 3) Y escuchar anuncios, por si es otro ciclo o cambió de identidad
        if !central.isScanning { central.scanForPeripherals(withServices: [LinkUUID.service], options: nil) }
        if peripheral == nil { state = .searching }
    }

    private func use(_ p: CBPeripheral) {
        if let old = peripheral, old !== p { central.cancelPeripheralConnection(old) }
        peripheral = p
        p.delegate = self
        name = p.name
        UserDefaults.standard.set(p.identifier.uuidString, forKey: savedKey)
        if p.state == .connected {
            discover(p)
        } else {
            state = .connecting
            central.connect(p, options: nil)
        }
    }

    private func discover(_ p: CBPeripheral) {
        if central.isScanning { central.stopScan() }
        state = .connecting
        p.discoverServices([LinkUUID.service])
    }
}

extension CycloLink: CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ c: CBCentralManager) {
        switch c.state {
        case .poweredOn: find()
        case .unauthorized: state = .unauthorized
        default:
            locationChar = nil
            state = .bluetoothOff
        }
    }

    #if os(iOS)
    func centralManager(_ c: CBCentralManager, willRestoreState dict: [String: Any]) {
        if let p = (dict[CBCentralManagerRestoredStatePeripheralsKey] as? [CBPeripheral])?.first {
            peripheral = p
            p.delegate = self
            name = p.name
        }
    }
    #endif

    func centralManager(_ c: CBCentralManager, didDiscover p: CBPeripheral, advertisementData: [String: Any], rssi: NSNumber) {
        if peripheral?.state == .connected { return }
        use(p)
    }

    func centralManager(_ c: CBCentralManager, didConnect p: CBPeripheral) {
        guard p === peripheral else { return }
        discover(p)
    }

    func centralManager(_ c: CBCentralManager, didFailToConnect p: CBPeripheral, error: Error?) {
        guard p === peripheral else { return }
        c.connect(p, options: nil)
    }

    func centralManager(_ c: CBCentralManager, didDisconnectPeripheral p: CBPeripheral, error: Error?) {
        guard p === peripheral else { return }
        locationChar = nil
        status = nil
        state = .connecting
        c.connect(p, options: nil) // se reconecta solo cuando vuelva a estar cerca
        if !c.isScanning { c.scanForPeripherals(withServices: [LinkUUID.service], options: nil) }
    }
}

extension CycloLink: CBPeripheralDelegate {
    func peripheral(_ p: CBPeripheral, didDiscoverServices error: Error?) {
        guard let s = p.services?.first(where: { $0.uuid == LinkUUID.service }) else {
            // iOS recuerda los servicios de cuando se vinculó: con una versión vieja del ciclo no aparece
            state = .missingService
            return
        }
        p.discoverCharacteristics([LinkUUID.location, LinkUUID.status], for: s)
    }

    func peripheral(_ p: CBPeripheral, didDiscoverCharacteristicsFor s: CBService, error: Error?) {
        for c in s.characteristics ?? [] {
            if c.uuid == LinkUUID.location { locationChar = c }
            if c.uuid == LinkUUID.status {
                p.setNotifyValue(true, for: c)
                p.readValue(for: c)
            }
        }
        name = p.name
        state = locationChar != nil ? .connected : .missingService
    }

    func peripheral(_ p: CBPeripheral, didUpdateValueFor c: CBCharacteristic, error: Error?) {
        guard c.uuid == LinkUUID.status, let v = c.value, let st = CycloStatus(v) else { return }
        if st != status { status = st }
    }

    func peripheral(_ p: CBPeripheral, didModifyServices invalidatedServices: [CBService]) {
        // El ciclo reinició su app: descubrir de nuevo
        if invalidatedServices.contains(where: { $0.uuid == LinkUUID.service }) {
            locationChar = nil
            discover(p)
        }
    }
}
