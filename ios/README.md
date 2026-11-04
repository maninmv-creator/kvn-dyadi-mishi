# iOS — КВН от дяди Миши

Добавлен исходный iOS-клиент: SwiftUI-интерфейс, вход по email/ключу/Telegram, регистрация через STEALTHNET, кабинет внутри WKWebView, загрузка подписок, выбор серверов, VPN-расширение на Xray, локальные напоминания о сроке подписки и новости редактора.

Это разработка, а не выпущенное приложение. Для признания VPN рабочим нужна подписанная сборка и проверка трафика на настоящем iPhone. Неподписанная сборка CI проверяет компиляцию; установить её на iPhone и подключить VPN нельзя.

## Архитектура

- App — интерфейс, HTTPS-запросы к https://unclemisha.ru/api, Keychain для токенов и ссылки подписки, WKWebView для кабинета.
- Shared — модели API, JSON/base64/ссылки подписки.
- PacketTunnel — NEPacketTunnelProvider и XrayBridge из SwiftyXrayKit 2.0.0 (исходники обёртки закреплены в Vendor вместе с Apache-лицензией; бинарный компонент проверяется SwiftPM по checksum upstream). Для совместимости с Xcode 16.4 выбран режим языка Swift 5; подробнее Vendor/SwiftyXrayKit/UPSTREAM.md.
- Resources — логотип, баннер, фон, Onest и начальная конфигурация.
- Config — Info.plist и entitlements создаются XcodeGen из project.yml.

Трафик передаётся между NEPacketTunnelFlow и Xray через socketpair внутри единого компонента библиотеки. TLS-проверка сертификатов включена, журнал посещений отключён. Токен передаётся только главной странице HTTPS-кабинета того же origin. Внешние ссылки открываются отдельно.

Текущая iOS-интеграция рассчитана на VLESS/VMess, включая поддерживаемые ядром варианты Reality. Поддержка Trojan/Shadowsocks из Android-версии не заявлена. JSON-маршрутизация подписки сохраняется, если выбран источник subscription; иначе применяются правила редактора. Обход отдельных приложений, как на Android, не реализован.

## Сборка

В GitHub Actions добавлен workflow ios-check на macOS. Он проверяет модели и подписки, скачивает geoip/geosite, создаёт Xcode-проект и собирает приложение с расширением без подписи. Он не загружает приложение в TestFlight/App Store.

Локально на Mac с Xcode:

```sh
brew install xcodegen
cd ios
mkdir -p PacketTunnel/Resources
for name in geoip.dat geosite.dat; do
  curl -fsSL --retry 3 -o "PacketTunnel/Resources/$name" "https://github.com/Loyalsoldier/v2ray-rules-dat/releases/latest/download/$name"
done
xcodegen generate
open UncleMishaVPN.xcodeproj
```

Для подписанной сборки задайте свою DEVELOPMENT_TEAM в project.yml, зарегистрируйте App Group group.ru.unclemisha.kvn и два Bundle ID: ru.unclemisha.kvn.ios и ru.unclemisha.kvn.ios.PacketTunnel. Для обоих targets настройте Network Extensions и App Groups. Если эти идентификаторы заняты, замените их согласованно в project.yml и коде значений по умолчанию.

ConfigURL в project.yml уже указывает на отдельный редактор https://app.unclemisha.ru/v1/config. При его недоступности используются встроенные настройки STEALTHNET. После публикации в App Store заполните AppStoreURL. На iOS обновления распространяются средствами Apple, а не установкой APK/MSI.

Публикация VPN-сервиса в App Store требует аккаунта Apple Developer организации и прохождения проверки Apple: https://developer.apple.com/app-store/review/guidelines/#vpn-apps .

## Что обязательно проверить на устройстве

1. Подпись и entitlements, системное разрешение на VPN.
2. Реальный трафик, DNS/IPv6, смена Wi-Fi/мобильной сети, остановка и повторный запуск туннеля, потребление памяти VPN-расширения.
3. Входы email/Telegram/ключ, регистрация с подтверждением почты, окончание JWT и повторный вход.
4. Переходы и оплаты в кабинете, выход и удаление локальной сессии.
5. Напоминания о подписке при закрытом приложении и после её продления.

Объявления редактора проверяются только при активном приложении. Мгновенные уведомления в фоне потребуют APNs и серверной интеграции. Напоминания об окончании подписки планируются локально из последнего полученного срока и могут устареть, если пользователь изменил подписку, не открывая приложение.

Данные сервера STEALTHNET прочитаны для настройки оформления. Сам STEALTHNET не переносился. Редактор приложения размещён отдельно на https://app.unclemisha.ru.
