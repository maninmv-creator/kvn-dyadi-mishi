import Foundation
import NetworkExtension
import Combine

@MainActor
final class VPNController: ObservableObject {
    @Published private(set) var status: NEVPNStatus = .disconnected
    private var manager: NETunnelProviderManager?
    private var observer: NSObjectProtocol?
    var active: Bool { [.connected, .connecting, .reasserting].contains(status) }
    var statusText: String {
        switch status {
        case .connected: return "Подключено"
        case .connecting, .reasserting: return "Подключаемся…"
        case .disconnecting: return "Отключаемся…"
        default: return "Не подключено"
        }
    }
    init() {
        observer = NotificationCenter.default.addObserver(forName: .NEVPNStatusDidChange, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in self?.status = self?.manager?.connection.status ?? .disconnected }
        }
        Task { try? await load() }
    }
    deinit { if let observer { NotificationCenter.default.removeObserver(observer) } }
    private func load() async throws {
        let managers = try await NETunnelProviderManager.loadAllFromPreferences()
        let providerID = (Bundle.main.bundleIdentifier ?? "ru.unclemisha.kvn.ios") + ".PacketTunnel"
        manager = managers.first { ($0.protocolConfiguration as? NETunnelProviderProtocol)?.providerBundleIdentifier == providerID }
        status = manager?.connection.status ?? .disconnected
    }
    func connect(_ payload: TunnelPayload, name: String) async throws {
        guard !active else { return }
        try await load()
        let group = Bundle.main.object(forInfoDictionaryKey: "AppGroupIdentifier") as? String ?? "group.ru.unclemisha.kvn"
        guard let directory = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group) else {
            throw ClientError.message("Для VPN требуется подписанная сборка с настроенным App Group.")
        }
        let file = directory.appendingPathComponent("tunnel-profile.json")
        try JSONEncoder().encode(payload).write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        var values = URLResourceValues(); values.isExcludedFromBackup = true
        var protectedFile = file; try protectedFile.setResourceValues(values)
        let manager = self.manager ?? NETunnelProviderManager()
        let configuration = NETunnelProviderProtocol()
        configuration.providerBundleIdentifier = (Bundle.main.bundleIdentifier ?? "ru.unclemisha.kvn.ios") + ".PacketTunnel"
        configuration.serverAddress = name
        configuration.providerConfiguration = ["profileFile": "tunnel-profile.json"]
        manager.protocolConfiguration = configuration
        manager.localizedDescription = "КВН от дяди Миши"
        manager.isEnabled = true
        try await manager.saveToPreferences()
        try await manager.loadFromPreferences()
        self.manager = manager
        try manager.connection.startVPNTunnel()
        status = manager.connection.status
    }
    func stop() { manager?.connection.stopVPNTunnel() }
    func removeSavedProfile() {
        let group = Bundle.main.object(forInfoDictionaryKey: "AppGroupIdentifier") as? String ?? "group.ru.unclemisha.kvn"
        if let directory = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group) {
            try? FileManager.default.removeItem(at: directory.appendingPathComponent("tunnel-profile.json"))
        }
    }
}
