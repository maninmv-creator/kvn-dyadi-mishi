import SwiftUI
import UserNotifications

@main
struct UncleMishaApp: App {
    @StateObject private var model = AppModel()
    @Environment(\.scenePhase) private var scenePhase
    var body: some Scene {
        WindowGroup {
            RootView(model: model)
                .preferredColorScheme(.dark)
                .font(.custom("Onest-Regular", size: 16, relativeTo: .body))
                .tint(Color(hex: model.config.brand.colors["primary"] ?? "#d6a363"))
                .task(id: scenePhase) {
                    guard scenePhase == .active else { return }
                    await model.activate()
                    while !Task.isCancelled {
                        do { try await Task.sleep(nanoseconds: 60_000_000_000) }
                        catch { return }
                        await model.refreshPosts()
                    }
                }
        }
    }
}

extension Color {
    init(hex: String) {
        let value = UInt64(hex.trimmingCharacters(in: CharacterSet(charactersIn: "#")), radix: 16) ?? 0
        self.init(red: Double((value >> 16) & 255) / 255, green: Double((value >> 8) & 255) / 255, blue: Double(value & 255) / 255)
    }
}

struct RootView: View {
    @ObservedObject var model: AppModel
    var body: some View {
        ZStack {
            Color(hex: model.config.brand.colors["background"] ?? "#100d0a").ignoresSafeArea()
            if model.loggedIn {
                TabView {
                    NavigationStack { HomeView(model: model, vpn: model.vpn) }
                        .tabItem { Label("Главная", systemImage: "house.fill") }
                    if let token = model.token {
                        WebCabinet(apiBaseURL: model.config.api.cabinetBaseUrl, token: token, onLogout: model.logout)
                            .id(token)
                            .tabItem { Label("Кабинет", systemImage: "person.crop.circle.fill") }
                    }
                    NavigationStack { NewsView(model: model) }
                        .tabItem { Label("Новости", systemImage: "newspaper") }
                    NavigationStack { MoreView(model: model) }
                        .tabItem { Label("Ещё", systemImage: "line.3.horizontal") }
                }
            } else { LoginView(model: model) }
        }
        .alert(model.config.brand.appName, isPresented: Binding(get: { model.alert != nil }, set: { if !$0 { model.alert = nil } })) {
            Button("Хорошо", role: .cancel) { model.alert = nil }
        } message: { Text(model.alert ?? "") }
    }
}

struct LoginView: View {
    @ObservedObject var model: AppModel
    @State private var email = ""
    @State private var password = ""
    @State private var confirmation = ""
    @State private var key = ""
    @State private var method = 0
    @State private var registration = false
    var body: some View {
        ScrollView {
            VStack(spacing: 20) {
                Image("BrandBanner").resizable().scaledToFit().clipShape(RoundedRectangle(cornerRadius: 18))
                Text(model.config.brand.appName).font(.custom("Onest-Regular", size: 26, relativeTo: .title)).bold().multilineTextAlignment(.center)
                if model.config.login.email && model.config.login.subscriptionKey != false {
                    Picker("Способ входа", selection: $method) {
                        Text("Email").tag(0); Text("Ключ подписки").tag(1)
                    }.pickerStyle(.segmented)
                }
                if model.config.login.email && method == 0 {
                    TextField("Email", text: $email).textContentType(.emailAddress).keyboardType(.emailAddress).textInputAutocapitalization(.never).autocorrectionDisabled()
                    SecureField("Пароль", text: $password).textContentType(registration ? .newPassword : .password)
                    if registration { SecureField("Повтори пароль", text: $confirmation).textContentType(.newPassword) }
                    Button {
                        Task {
                            if registration { await model.register(email, password: password) }
                            else { await model.loginEmail(email, password: password) }
                            password = ""; confirmation = ""
                        }
                    } label: { Text(registration ? "Создать аккаунт" : "Войти").frame(maxWidth: .infinity) }
                    .buttonStyle(.borderedProminent)
                    .disabled(model.busy || model.telegramWaiting || email.isEmpty || password.isEmpty || (registration && password != confirmation))
                    if model.config.login.registration {
                        Button(registration ? "Уже есть аккаунт? Войти" : "Зарегистрироваться") { registration.toggle() }
                    }
                } else if model.config.login.subscriptionKey != false {
                    TextField("Ссылка или ключ подписки", text: $key, axis: .vertical).textInputAutocapitalization(.never).autocorrectionDisabled().privacySensitive()
                    Button { Task { await model.loginKey(key); key = "" } } label: { Text("Войти по ключу").frame(maxWidth: .infinity) }
                        .buttonStyle(.borderedProminent).disabled(model.busy || model.telegramWaiting || key.isEmpty)
                }
                if model.config.login.telegram {
                    Button { model.loginTelegram() } label: { Label("Войти через Telegram", systemImage: "paperplane.fill").frame(maxWidth: .infinity) }
                        .buttonStyle(.bordered).disabled(model.busy || model.telegramWaiting)
                }
                if model.telegramWaiting {
                    ProgressView("Подтверди вход в Telegram")
                    Button("Отменить ожидание") { model.cancelTelegram() }
                } else if model.busy { ProgressView() }
                if let support = URL(string: model.config.brand.supportUrl) { Link("Нужна помощь?", destination: support) }
            }
            .textFieldStyle(.roundedBorder)
            .padding(24).frame(maxWidth: 500)
            .frame(maxWidth: .infinity)
        }
    }
}

struct HomeView: View {
    @ObservedObject var model: AppModel
    @ObservedObject var vpn: VPNController
    var body: some View {
        ZStack {
            GeometryReader { geometry in
                Image("BrandBackground").resizable().scaledToFill().frame(width: geometry.size.width, height: geometry.size.height).clipped().opacity(0.5)
            }.ignoresSafeArea()
            ScrollView {
                VStack(spacing: 20) {
                    Image("BrandLogo").resizable().scaledToFit().frame(width: 112, height: 112).clipShape(RoundedRectangle(cornerRadius: 22))
                    Text(vpn.statusText).font(.title2).bold()
                    Button { Task { await model.toggleVPN() } } label: {
                        Label(vpn.active ? "Отключить" : "Подключить", systemImage: "power").font(.title3).bold().frame(maxWidth: .infinity).padding(.vertical, 12)
                    }.buttonStyle(.borderedProminent).disabled(model.busy || (!vpn.active && model.selectedServer == nil))
                    if model.subscriptions.count > 1 {
                        Picker("Подписка", selection: Binding(get: { model.selectedSubscriptionID }, set: { id in Task { await model.selectSubscription(id) } })) {
                            ForEach(model.subscriptions) { subscription in Text(subscription.name).tag(subscription.id) }
                        }.pickerStyle(.menu)
                    }
                    if let subscription = model.subscription {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(subscription.name).font(.headline)
                            if let end = subscription.expires { Text("Действует до \(end.formatted(date: .abbreviated, time: .omitted))") }
                        }.frame(maxWidth: .infinity, alignment: .leading).cardStyle(model)
                    } else if !model.busy {
                        Text("Подписки пока нет. Открой кабинет, чтобы оформить доступ.").cardStyle(model)
                    }
                    HStack {
                        Text("Серверы").font(.title2).bold()
                        Spacer()
                        Button { Task { await model.refresh() } } label: { Image(systemName: "arrow.clockwise") }.disabled(model.busy)
                    }
                    if model.busy { ProgressView() }
                    ForEach(model.profiles) { server in
                        Button { model.chooseServer(server.id) } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(server.name).fontWeight(.semibold)
                                    Text(server.kind == "json" ? "Профиль подписки" : "VPN-сервер").font(.caption).foregroundStyle(.secondary)
                                }
                                Spacer()
                                if server.id == model.selectedServerID { Image(systemName: "checkmark.circle.fill") }
                            }.frame(maxWidth: .infinity, alignment: .leading)
                        }.buttonStyle(.plain).cardStyle(model)
                    }
                    if !model.notificationsAllowed {
                        Button("Включить напоминания о подписке") { Task { await model.enableNotifications() } }.buttonStyle(.bordered)
                    }
                }.padding(20).frame(maxWidth: 700).frame(maxWidth: .infinity)
            }
        }
        .navigationTitle(model.config.brand.appName)
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await model.refresh() }
    }
}

struct NewsView: View {
    @ObservedObject var model: AppModel
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if model.posts.isEmpty { Text("Пока нет новостей.").foregroundStyle(.secondary) }
                ForEach(model.posts) { post in
                    VStack(alignment: .leading, spacing: 10) {
                        Text(post.title).font(.headline)
                        Text(post.text)
                    }.frame(maxWidth: .infinity, alignment: .leading).cardStyle(model)
                }
            }.padding(20).frame(maxWidth: 700).frame(maxWidth: .infinity)
        }.navigationTitle("Новости").refreshable { await model.refreshPosts() }
    }
}

struct MoreView: View {
    @ObservedObject var model: AppModel
    var body: some View {
        List {
            Section("КВН от дяди Миши") {
                Link("Наш сайт", destination: URL(string: "https://unclemisha.ru")!)
                if let support = URL(string: model.config.brand.supportUrl) { Link("Поддержка", destination: support) }
                Text("Версия \(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "1.0.0")")
            }
            Section("Уведомления") {
                Button("Разрешить напоминания о подписке") { Task { await model.enableNotifications() } }
                Text("После обновления данных приложение планирует напоминания о сроке подписки. Новые объявления проверяются, пока приложение открыто.").font(.footnote).foregroundStyle(.secondary)
            }
            Section("Обновления") {
                if let text = Bundle.main.object(forInfoDictionaryKey: "AppStoreURL") as? String, let url = URL(string: text), url.scheme == "https" {
                    Link("Открыть страницу обновления", destination: url)
                } else { Text("Обновления появятся после первого выпуска iOS-приложения.").foregroundStyle(.secondary) }
            }
            Section { Button("Выйти из аккаунта", role: .destructive) { model.logout() } }
        }.navigationTitle("Ещё")
    }
}

private extension View {
    func cardStyle(_ model: AppModel) -> some View {
        padding(16).background(Color(hex: model.config.brand.colors["surface"] ?? "#1b140e"), in: RoundedRectangle(cornerRadius: 18))
    }
}
