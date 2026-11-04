import Foundation

@MainActor
final class CabinetAPI {
    var baseURL: String
    private let http = URLSession(configuration: .ephemeral)
    var token: String? { SecureStore.get("access-token") }
    init(baseURL: String) { self.baseURL = baseURL }

    func request(_ method: String, _ path: String, body: [String: Any]? = nil, authenticated: Bool = true, retry: Bool = true) async throws -> [String: Any] {
        guard let url = URL(string: baseURL.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + path), url.scheme == "https" else {
            throw ClientError.message("Не задан HTTPS-адрес кабинета.")
        }
        var request = URLRequest(url: url, timeoutInterval: 30)
        request.httpMethod = method
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if authenticated, let token { request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        if let body {
            request.httpBody = try JSONSerialization.data(withJSONObject: body)
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }
        let (data, response) = try await http.data(for: request)
        guard let response = response as? HTTPURLResponse else { throw ClientError.message("Кабинет не ответил.") }
        if response.statusCode == 401 && authenticated && retry, let subscription = SecureStore.get("subscription-url") {
            let auth = try await self.request("POST", "/client/auth/by-subscription", body: ["subscriptionUrl": subscription], authenticated: false)
            try saveAuth(auth)
            return try await self.request(method, path, body: body, authenticated: true, retry: false)
        }
        let result = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? [:]
        guard (200...299).contains(response.statusCode) else {
            if response.statusCode == 401 { throw ClientError.message("Сессия завершилась. Войди в аккаунт снова.") }
            throw ClientError.message(result["message"] as? String ?? result["error"] as? String ?? "Кабинет вернул ошибку \(response.statusCode).")
        }
        return result
    }
    func saveAuth(_ response: [String: Any]) throws {
        if response["requires2FA"] as? Bool == true { throw ClientError.message("Вход с двухфакторной защитой пока не поддерживается в этом клиенте.") }
        guard let token = response["token"] as? String, !token.isEmpty else { throw ClientError.message("Кабинет не вернул данные входа.") }
        try SecureStore.set("access-token", token)
    }
}
