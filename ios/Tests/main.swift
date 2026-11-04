import Foundation

func check(_ condition: Bool, _ message: String) {
    if !condition { fatalError(message) }
}
let link = "vless://11111111-1111-1111-1111-111111111111@example.com:443?security=reality#Test"
let plain = try SubscriptionProfiles.parse(Data(link.utf8))
check(plain.count == 1 && plain[0].name == "Test", "VLESS parsing")
let encoded = Data(link.utf8).base64EncodedString()
check(try SubscriptionProfiles.parse(Data(encoded.utf8)).count == 1, "Base64 subscription")
check(try SubscriptionProfiles.parse(Data((link + "\n" + link).utf8)).count == 1, "Duplicate profiles")
let json = """
[{"remarks":"Reality","outbounds":[{"protocol":"vless","tag":"proxy"}]}]
"""
check(try SubscriptionProfiles.parse(Data(json.utf8)).first?.name == "Reality", "JSON subscription")
check(try SubscriptionProfiles.normalizeKey("ABCdef123") == "https://subscription.invalid/sub/ABCdef123", "Short subscription key")
do { _ = try SubscriptionProfiles.normalizeKey("http://example.com/sub/key"); fatalError("HTTP accepted") } catch { }
do { _ = try SubscriptionProfiles.normalizeKey("happ://crypt4/x"); fatalError("Encrypted key accepted") } catch { }
check(parseDate("2026-11-04T13:00:00.000Z") != nil, "Fractional date")
check(parseDate("2026-11-04T13:00:00Z") != nil, "ISO date")
let sample: [String: Any] = ["items": [["id":"one", "customName":"Моя подписка", "subscription":["response":["status":"ACTIVE", "subscriptionUrl":"https://example.com/sub/test", "expireAt":"2026-12-01T00:00:00Z"]]]]]
let subscriptions = Subscription.parse(sample)
check(subscriptions.count == 1 && subscriptions[0].name == "Моя подписка" && subscriptions[0].expires != nil, "Subscription API mapping")
let config = try JSONDecoder().decode(ClientConfig.self, from: Data(contentsOf: URL(fileURLWithPath: "ios/Resources/default-config.json")))
check(config.brand.appName == "КВН от дяди Миши" && config.api.botType == "stealthnet", "Bundled brand settings")
print("iOS model checks passed")
