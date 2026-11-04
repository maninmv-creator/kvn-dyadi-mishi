import Foundation
import NetworkExtension
import SwiftyXrayKit
import Darwin

final class PacketTunnelProvider: NEPacketTunnelProvider {
    private var bridge: XrayBridge?
    private var finalConfig: URL?

    override func startTunnel(options: [String: NSObject]?, completionHandler: @escaping (Error?) -> Void) {
        do {
            let group = Bundle.main.object(forInfoDictionaryKey: "AppGroupIdentifier") as? String ?? "group.ru.unclemisha.kvn"
            guard let directory = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group) else {
                throw ClientError.message("Не настроена общая группа VPN.")
            }
            let file = directory.appendingPathComponent("tunnel-profile.json")
            let payload = try JSONDecoder().decode(TunnelPayload.self, from: Data(contentsOf: file))
            let geo = directory.appendingPathComponent("geo", isDirectory: true)
            try FileManager.default.createDirectory(at: geo, withIntermediateDirectories: true)
            for name in ["geoip", "geosite"] {
                guard let source = Bundle.main.url(forResource: name, withExtension: "dat") else {
                    throw ClientError.message("В сборке отсутствуют базы маршрутизации.")
                }
                let target = geo.appendingPathComponent(name + ".dat")
                if FileManager.default.fileExists(atPath: target.path) { try FileManager.default.removeItem(at: target) }
                try FileManager.default.copyItem(at: source, to: target)
            }
            let settings = NEPacketTunnelNetworkSettings(tunnelRemoteAddress: "127.0.0.1")
            settings.mtu = 1360
            let ipv4 = NEIPv4Settings(addresses: ["10.10.14.1"], subnetMasks: ["255.255.255.252"])
            ipv4.includedRoutes = [NEIPv4Route.default()]
            settings.ipv4Settings = ipv4
            let ipv6 = NEIPv6Settings(addresses: ["fd00:10:14::1"], networkPrefixLengths: [126])
            ipv6.includedRoutes = [NEIPv6Route.default()]
            settings.ipv6Settings = ipv6
            let dns = payload.dnsServers.filter(Self.isIP)
            settings.dnsSettings = NEDNSSettings(servers: dns.isEmpty ? ["1.1.1.1", "8.8.8.8"] : dns)
            settings.dnsSettings?.matchDomains = [""]
            setTunnelNetworkSettings(settings) { [weak self] error in
                guard let self else { completionHandler(ClientError.message("VPN остановлен.")); return }
                if let error { completionHandler(error); return }
                do {
                    let bridge = XrayBridge(packetFlow: self.packetFlow)
                    let final = directory.appendingPathComponent("xray-runtime.json")
                    self.finalConfig = final
                    let input: XrayIntermediateConfig = payload.profile.kind == "json" ? .json(payload.profile.content) : .url(payload.profile.content)
                    do {
                        try bridge.start(config: input, dataDir: geo, finalConfigPath: final, configTransform: { Self.prepare($0, payload: payload) })
                    } catch { bridge.stop(); throw error }
                    self.bridge = bridge
                    try? FileManager.default.setAttributes([.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication], ofItemAtPath: final.path)
                    completionHandler(nil)
                } catch {
                    if let final = self.finalConfig { try? FileManager.default.removeItem(at: final) }
                    completionHandler(ClientError.message("Не удалось запустить VPN. Проверьте профиль сервера и совместимость ядра."))
                }
            }
        } catch { completionHandler(error) }
    }

    override func stopTunnel(with reason: NEProviderStopReason, completionHandler: @escaping () -> Void) {
        bridge?.stop(); bridge = nil
        if let finalConfig { try? FileManager.default.removeItem(at: finalConfig) }
        completionHandler()
    }

    private static func isIP(_ text: String) -> Bool {
        var v4 = in_addr(); var v6 = in6_addr()
        return text.withCString { inet_pton(AF_INET, $0, &v4) == 1 || inet_pton(AF_INET6, $0, &v6) == 1 }
    }

    private static func prepare(_ original: [String: Any], payload: TunnelPayload) -> [String: Any] {
        var config = original
        config.removeValue(forKey: "api"); config.removeValue(forKey: "metrics"); config.removeValue(forKey: "env")
        config["log"] = ["loglevel": "warning", "access": "none", "dnsLog": false]
        var outbounds = config["outbounds"] as? [[String: Any]] ?? []
        for index in outbounds.indices {
            guard var stream = outbounds[index]["streamSettings"] as? [String: Any] else { continue }
            if stream["security"] as? String == "tls" || stream["tlsSettings"] != nil {
                var tls = stream["tlsSettings"] as? [String: Any] ?? [:]
                tls["allowInsecure"] = false
                if tls["fingerprint"] == nil { tls["fingerprint"] = "chrome" }
                stream["tlsSettings"] = tls
            }
            outbounds[index]["streamSettings"] = stream
        }
        if !(payload.useSubscriptionRouting && payload.profile.kind == "json") {
            if let index = outbounds.firstIndex(where: { ["vless", "vmess"].contains($0["protocol"] as? String ?? "") }) {
                outbounds[index]["tag"] = "proxy"
            }
            outbounds.removeAll { ["direct", "block"].contains($0["tag"] as? String ?? "") }
            outbounds += [["tag": "direct", "protocol": "freedom"], ["tag": "block", "protocol": "blackhole"]]
            let tags = ["proxy": "proxy", "direct": "direct", "block": "block"]
            var rules: [[String: Any]] = payload.rules.filter(\.enabled).compactMap { rule in
                guard let tag = tags[rule.action] else { return nil }
                var item: [String: Any] = ["type": "field", "outboundTag": tag]
                switch rule.type {
                case "domain": item["domain"] = rule.values
                case "geosite": item["domain"] = rule.values.map { "geosite:" + $0 }
                case "ip": item["ip"] = rule.values
                case "geoip": item["ip"] = rule.values.map { "geoip:" + $0 }
                case "port": item["port"] = rule.values.joined(separator: ",")
                case "protocol": item["protocol"] = rule.values
                default: return nil
                }
                return item
            }
            rules.append(["type": "field", "network": "tcp,udp", "outboundTag": tags[payload.defaultAction] ?? "proxy"])
            config["routing"] = ["domainStrategy": payload.domainStrategy, "rules": rules]
            config["dns"] = ["servers": payload.dnsServers]
        }
        config["outbounds"] = outbounds
        return config
    }
}
