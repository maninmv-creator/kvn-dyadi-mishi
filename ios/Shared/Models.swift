import Foundation
import CryptoKit

struct ClientConfig: Decodable {
    struct Brand: Decodable {
        let appName: String
        let colors: [String: String]
        let supportUrl: String
    }
    struct API: Decodable { let botType: String; let cabinetBaseUrl: String }
    struct Login: Decodable {
        let telegram: Bool; let email: Bool; let registration: Bool
        let subscriptionKey: Bool?
    }
    struct Notifications: Decodable {
        let enabled: Bool; let daysBefore: [Int]; let notifyExpired: Bool
        let title: String; let expiring: String; let expired: String
    }
    struct Routing: Decodable {
        let source: String; let domainStrategy: String; let defaultAction: String
        let rules: [RoutingRule]
    }
    struct Xray: Decodable {
        struct DNS: Decodable { let servers: [String] }
        let dns: DNS
    }
    let version: Int
    let brand: Brand
    let api: API
    let login: Login
    let notifications: Notifications
    let routing: Routing
    let xray: Xray
}

struct RoutingRule: Codable {
    let enabled: Bool
    let type: String
    let values: [String]
    let action: String
}

struct ServerProfile: Codable, Identifiable, Equatable {
    let id: String
    let name: String
    let kind: String
    let content: String
    init(name: String, kind: String, content: String) {
        self.name = name
        self.kind = kind
        self.content = content
        self.id = SHA256.hash(data: Data(content.utf8)).map { String(format: "%02x", $0) }.joined()
    }
}

struct TunnelPayload: Codable {
    let profile: ServerProfile
    let dnsServers: [String]
    let rules: [RoutingRule]
    let domainStrategy: String
    let defaultAction: String
    let useSubscriptionRouting: Bool
}

struct Subscription: Identifiable {
    let id: String
    let name: String
    let status: String
    let url: URL?
    let expires: Date?
    static func parse(_ data: [String: Any]) -> [Subscription] {
        let items = data["items"] as? [[String: Any]] ?? []
        return items.compactMap { item in
            guard let id = item["id"] as? String else { return nil }
            let wrapped = item["subscription"] as? [String: Any] ?? [:]
            let user = wrapped["response"] as? [String: Any] ?? wrapped
            return Subscription(
                id: id,
                name: (item["customName"] as? String).flatMap { $0.isEmpty ? nil : $0 }
                    ?? item["tariffDisplayName"] as? String ?? "Подписка",
                status: item["isBanned"] as? Bool == true ? "BANNED" : user["status"] as? String ?? "UNKNOWN",
                url: (user["subscriptionUrl"] as? String).flatMap(URL.init(string:)),
                expires: parseDate(user["expireAt"] as? String)
            )
        }
    }
}

struct AdminPost: Identifiable, Decodable {
    let id: Int
    let title: String
    let text: String
    let notify: Bool
    let news: Bool
}

func parseDate(_ text: String?) -> Date? {
    guard let text else { return nil }
    let formatter = ISO8601DateFormatter()
    formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
    if let date = formatter.date(from: text) { return date }
    formatter.formatOptions = [.withInternetDateTime]
    return formatter.date(from: text)
}

enum ClientError: LocalizedError {
    case message(String)
    var errorDescription: String? {
        switch self { case .message(let message): return message }
    }
}

enum SubscriptionProfiles {
    static func normalizeKey(_ raw: String) throws -> String {
        let key = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard key.count <= 2048 else { throw ClientError.message("Ключ подписки слишком длинный.") }
        if let url = URL(string: key), url.scheme == "https", url.host != nil, url.path.count > 1 { return key }
        if key.range(of: "^[A-Za-z0-9_-]{6,128}$", options: .regularExpression) != nil {
            return "https://subscription.invalid/sub/\(key)"
        }
        throw ClientError.message("Вставь HTTPS-ссылку подписки или её короткий ключ.")
    }

    static func parse(_ data: Data) throws -> [ServerProfile] {
        guard data.count <= 8 * 1024 * 1024 else { throw ClientError.message("Подписка слишком большая.") }
        var text = String(decoding: data, as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines)
        if !text.hasPrefix("{") && !text.hasPrefix("[") && !text.contains("://") {
            let clean = text.filter { !$0.isWhitespace }.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
            let padded = clean + String(repeating: "=", count: (4 - clean.count % 4) % 4)
            if let decoded = Data(base64Encoded: padded), let result = String(data: decoded, encoding: .utf8) {
                text = result.trimmingCharacters(in: .whitespacesAndNewlines)
            }
        }
        var profiles: [ServerProfile] = []
        if text.hasPrefix("{") || text.hasPrefix("[") {
            let json = try JSONSerialization.jsonObject(with: Data(text.utf8))
            let list = json as? [[String: Any]] ?? (json as? [String: Any]).map { [$0] } ?? []
            for (index, item) in list.enumerated() {
                let outbounds = item["outbounds"] as? [[String: Any]] ?? []
                guard outbounds.contains(where: { ["vless", "vmess"].contains($0["protocol"] as? String ?? "") }) else { continue }
                let encoded = try JSONSerialization.data(withJSONObject: item, options: [.sortedKeys])
                profiles.append(ServerProfile(name: item["remarks"] as? String ?? item["name"] as? String ?? "Сервер \(index + 1)", kind: "json", content: String(decoding: encoded, as: UTF8.self)))
            }
        } else {
            for line in text.components(separatedBy: .newlines) {
                let link = line.trimmingCharacters(in: .whitespacesAndNewlines)
                guard link.hasPrefix("vless://") || link.hasPrefix("vmess://") else { continue }
                let name = URLComponents(string: link)?.fragment ?? "Сервер \(profiles.count + 1)"
                profiles.append(ServerProfile(name: name, kind: "url", content: link))
            }
        }
        var seen = Set<String>()
        return profiles.filter { seen.insert($0.id).inserted }
    }
}
