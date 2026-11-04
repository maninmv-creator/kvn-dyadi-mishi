import Foundation
import UserNotifications

enum AppNotifications {
    static func requestPermission() async -> Bool {
        (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .badge, .sound])) ?? false
    }
    static func allowed() async -> Bool {
        let settings = await UNUserNotificationCenter.current().notificationSettings()
        return [.authorized, .provisional, .ephemeral].contains(settings.authorizationStatus)
    }
    static func schedule(_ subscriptions: [Subscription], config: ClientConfig.Notifications) async {
        let center = UNUserNotificationCenter.current()
        let previous = await center.pendingNotificationRequests()
        center.removePendingNotificationRequests(withIdentifiers: previous.filter { $0.identifier.hasPrefix("expiry-") }.map(\.identifier))
        guard config.enabled, await allowed() else { return }
        let now = Date()
        var requests: [(Date, UNNotificationRequest)] = []
        for subscription in subscriptions {
            guard let end = subscription.expires else { continue }
            func content(_ text: String, days: Int) -> UNMutableNotificationContent {
                let content = UNMutableNotificationContent()
                content.title = config.title
                content.body = text.replacingOccurrences(of: "{name}", with: subscription.name).replacingOccurrences(of: "{days}", with: String(days))
                content.sound = .default
                return content
            }
            for days in Set(config.daysBefore).filter({ (1...60).contains($0) }) {
                let date = end.addingTimeInterval(-Double(days) * 86400)
                guard date > now else { continue }
                let trigger = UNTimeIntervalNotificationTrigger(timeInterval: max(1, date.timeIntervalSince(now)), repeats: false)
                requests.append((date, UNNotificationRequest(identifier: "expiry-\(subscription.id)-\(days)", content: content(config.expiring, days: days), trigger: trigger)))
            }
            if config.notifyExpired {
                let stamp = "expiry-notified-\(subscription.id)"
                if end > now || UserDefaults.standard.double(forKey: stamp) != end.timeIntervalSince1970 {
                    let date = max(end, now.addingTimeInterval(1))
                    let trigger = UNTimeIntervalNotificationTrigger(timeInterval: max(1, date.timeIntervalSince(now)), repeats: false)
                    requests.append((date, UNNotificationRequest(identifier: "expiry-\(subscription.id)-expired", content: content(config.expired, days: 0), trigger: trigger)))
                    UserDefaults.standard.set(end.timeIntervalSince1970, forKey: stamp)
                }
            }
        }
        for (_, request) in requests.sorted(by: { $0.0 < $1.0 }).prefix(60) { try? await center.add(request) }
    }
    static func notify(_ post: AdminPost) async {
        guard await allowed() else { return }
        let content = UNMutableNotificationContent()
        content.title = post.title; content.body = post.text; content.sound = .default
        try? await UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "post-\(post.id)", content: content, trigger: nil))
    }
}
