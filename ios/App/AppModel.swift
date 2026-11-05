import Foundation
import Combine
import UIKit
import WebKit
import UserNotifications

@MainActor
final class AppModel: ObservableObject {
    @Published private(set) var config: ClientConfig
    @Published private(set) var loggedIn: Bool
    @Published private(set) var busy = false
    @Published private(set) var telegramWaiting = false
    @Published private(set) var subscriptions: [Subscription] = []
    @Published private(set) var profiles: [ServerProfile] = []
    @Published private(set) var posts: [AdminPost] = []
    @Published private(set) var selectedSubscriptionID = ""
    @Published var selectedServerID = ""
    @Published var alert: String?
    @Published var notificationsAllowed = false
    let vpn = VPNController()
    private let api: CabinetAPI
    private let http = URLSession(configuration: .ephemeral)
    private var telegramTask: Task<Void, Never>?
    private var refreshGeneration = 0

    var token: String? { api.token }
    var subscription: Subscription? { subscriptions.first { $0.id == selectedSubscriptionID } }
    var selectedServer: ServerProfile? { profiles.first { $0.id == selectedServerID } }
    var configURL: URL? {
        guard let text = Bundle.main.object(forInfoDictionaryKey: "ConfigURL") as? String,
              let url = URL(string: text), url.scheme == "https" else { return nil }
        return url
    }
    init() {
        guard let url = Bundle.main.url(forResource: "default-config", withExtension: "json"),
              let data = try? Data(contentsOf: url), let config = try? JSONDecoder().decode(ClientConfig.self, from: data) else {
            fatalError("Bundled client configuration missing")
        }
        self.config = config
        self.api = CabinetAPI(baseURL: config.api.cabinetBaseUrl)
        self.loggedIn = SecureStore.get("access-token") != nil
    }
    func run(_ operation: () async throws -> Void) async {
        guard !busy else { return }
        busy = true
        defer { busy = false }
        do { try await operation() }
        catch is CancellationError { }
        catch { alert = error.localizedDescription }
    }
    func activate() async {
        notificationsAllowed = await AppNotifications.allowed()
        if let configURL {
            do {
                let (data, response) = try await http.data(for: URLRequest(url: configURL, timeoutInterval: 15))
                if (response as? HTTPURLResponse)?.statusCode == 200,
                   let next = try? JSONDecoder().decode(ClientConfig.self, from: data), next.version > 0,
                   next.api.botType == "stealthnet", URL(string: next.api.cabinetBaseUrl)?.scheme == "https" {
                    if next.api.cabinetBaseUrl != config.api.cabinetBaseUrl { logout() }
                    config = next; api.baseURL = next.api.cabinetBaseUrl
                }
            } catch { /* Сохраняем встроенные настройки при недоступном редакторе. */ }
        }
        if loggedIn { await refresh() }
        await refreshPosts()
    }
    func loginEmail(_ email: String, password: String) async {
        await run {
            let auth = try await api.request("POST", "/client/auth/login", body: ["email": email.trimmingCharacters(in: .whitespacesAndNewlines), "password": password], authenticated: false)
            try api.saveAuth(auth); loggedIn = true
            try await refreshAccount()
        }
    }
    func register(_ email: String, password: String) async {
        await run {
            let auth = try await api.request("POST", "/client/auth/register", body: ["email": email.trimmingCharacters(in: .whitespacesAndNewlines), "password": password, "preferredLang": "ru", "preferredCurrency": "rub"], authenticated: false)
            if auth["requiresVerification"] as? Bool == true {
                alert = "Проверь почту: кабинет отправил письмо для подтверждения адреса. После подтверждения войди в аккаунт."
                return
            }
            try api.saveAuth(auth); loggedIn = true
            try await refreshAccount()
        }
    }
    func loginKey(_ key: String) async {
        await run {
            let url = try SubscriptionProfiles.normalizeKey(key)
            let auth = try await api.request("POST", "/client/auth/by-subscription", body: ["subscriptionUrl": url], authenticated: false)
            try api.saveAuth(auth)
            try SecureStore.set("subscription-url", url)
            loggedIn = true
            try await refreshAccount()
        }
    }
    func loginTelegram() {
        guard !telegramWaiting else { return }
        telegramWaiting = true
        telegramTask = Task {
            defer { telegramWaiting = false }
            do {
                let response = try await api.request("POST", "/client/auth/telegram-login-token", body: [:], authenticated: false)
                guard let token = response["token"] as? String,
                      let bot = Bundle.main.object(forInfoDictionaryKey: "TelegramBotUsername") as? String,
                      let link = URL(string: "https://t.me/\(bot)?start=auth_\(token)") else {
                    throw ClientError.message("Не удалось получить ссылку входа через Telegram.")
                }
                await UIApplication.shared.open(link)
                let end = Date().addingTimeInterval(300)
                while Date() < end {
                    try Task.checkCancellation()
                    var query = URLComponents(); query.queryItems = [URLQueryItem(name: "token", value: token)]
                    let result = try await api.request("GET", "/client/auth/telegram-login-check?" + (query.percentEncodedQuery ?? ""), authenticated: false)
                    if result["confirmed"] as? Bool == true {
                        try api.saveAuth(result); loggedIn = true
                        try await refreshAccount(); return
                    }
                    try await Task.sleep(nanoseconds: 2_500_000_000)
                }
                throw ClientError.message("Время входа через Telegram истекло. Попробуй ещё раз.")
            } catch is CancellationError { }
            catch { alert = error.localizedDescription }
        }
    }
    func cancelTelegram() { telegramTask?.cancel(); telegramTask = nil; telegramWaiting = false }
    func logout() {
        cancelTelegram(); refreshGeneration += 1
        vpn.stop(); vpn.removeSavedProfile()
        try? SecureStore.set("access-token", nil)
        try? SecureStore.set("subscription-url", nil)
        loggedIn = false; subscriptions = []; profiles = []
        selectedSubscriptionID = ""; selectedServerID = ""
        WKWebsiteDataStore.default().removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast) { }
        UNUserNotificationCenter.current().removeAllPendingNotificationRequests()
    }
    func refresh() async { await run { try await refreshAccount() } }
    private func refreshAccount() async throws {
        let generation = refreshGeneration
        let result = try await api.request("GET", "/client/subscription/all")
        guard generation == refreshGeneration, loggedIn else { return }
        subscriptions = Subscription.parse(result)
        if !subscriptions.contains(where: { $0.id == selectedSubscriptionID }) { selectedSubscriptionID = subscriptions.first?.id ?? "" }
        if let url = subscriptions.compactMap(\.url).first, url.scheme == "https" { try SecureStore.set("subscription-url", url.absoluteString) }
        await AppNotifications.schedule(subscriptions, config: config.notifications)
        try await loadServers()
    }
    func selectSubscription(_ id: String) async {
        await run {
            if vpn.active { vpn.stop() }
            selectedSubscriptionID = id
            try await loadServers()
        }
    }
    private func loadServers() async throws {
        refreshGeneration += 1
        let generation = refreshGeneration
        profiles = []
        guard let url = subscription?.url, url.scheme == "https" else { selectedServerID = ""; return }
        var request = URLRequest(url: url, timeoutInterval: 40)
        request.setValue("v2rayNG/2.0.9", forHTTPHeaderField: "User-Agent")
        var hwid = SecureStore.get("device-id")
        if hwid == nil { hwid = UUID().uuidString; try SecureStore.set("device-id", hwid) }
        request.setValue(hwid, forHTTPHeaderField: "x-hwid")
        request.setValue("iOS", forHTTPHeaderField: "x-device-os")
        request.setValue(UIDevice.current.systemVersion, forHTTPHeaderField: "x-ver-os")
        request.setValue(UIDevice.current.model, forHTTPHeaderField: "x-device-model")
        let (data, response) = try await http.data(for: request)
        guard generation == refreshGeneration, loggedIn else { return }
        guard let status = (response as? HTTPURLResponse)?.statusCode, (200...299).contains(status) else {
            throw ClientError.message("Не удалось получить серверы подписки. Проверь её срок и лимит устройств.")
        }
        profiles = try SubscriptionProfiles.parse(data)
        if !profiles.contains(where: { $0.id == selectedServerID }) { selectedServerID = profiles.first?.id ?? "" }
        if profiles.isEmpty { throw ClientError.message("Подписка не содержит совместимых серверов VLESS/VMess. Проверь формат ответа панели.") }
    }
    func toggleVPN() async {
        if vpn.active { vpn.stop(); return }
        await run {
            guard let server = selectedServer else { throw ClientError.message("Выбери сервер из подписки.") }
            if let end = subscription?.expires, end <= Date() { throw ClientError.message("Срок подписки закончился. Продли её в кабинете.") }
            let payload = TunnelPayload(profile: server, dnsServers: config.xray.dns.servers,
                rules: config.routing.rules, domainStrategy: config.routing.domainStrategy,
                defaultAction: config.routing.defaultAction, useSubscriptionRouting: config.routing.source == "subscription")
            try await vpn.connect(payload, name: server.name)
        }
    }
    func chooseServer(_ id: String) {
        if vpn.active { vpn.stop() }
        selectedServerID = id
    }
    func enableNotifications() async {
        notificationsAllowed = await AppNotifications.requestPermission()
        await AppNotifications.schedule(subscriptions, config: config.notifications)
    }
    func refreshPosts() async {
        guard let configURL, let url = URL(string: "/v1/posts", relativeTo: configURL)?.absoluteURL else { return }
        do {
            let (data, response) = try await http.data(for: URLRequest(url: url, timeoutInterval: 15))
            guard (response as? HTTPURLResponse)?.statusCode == 200 else { return }
            struct Feed: Decodable { let items: [AdminPost] }
            let list = try JSONDecoder().decode(Feed.self, from: data).items
            posts = list.filter(\.news)
            let key = "last-admin-post"
            let previous = UserDefaults.standard.object(forKey: key) as? Int
            if let previous { for post in list where post.notify && post.id > previous { await AppNotifications.notify(post) } }
            UserDefaults.standard.set(max(previous ?? 0, list.map(\.id).max() ?? 0), forKey: key)
        } catch { /* Следующая проверка выполняется при активном приложении. */ }
    }
}
